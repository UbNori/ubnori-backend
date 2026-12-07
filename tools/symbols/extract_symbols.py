#!/usr/bin/env python3
"""'대학교 심볼 모음' 문서에서 학교 심볼을 꺼낸다.

    python3 extract_symbols.py <문서.docx> <출력 폴더> [--sql <마이그레이션 파일>]

출력 폴더에는 <학교 공식 이름>.png(256×256, 투명 바탕, 256색), 눈으로 대조할 _check.png, 이름·약칭·색을 적은
_schools.tsv가 생긴다. 심볼 파일은 레포에 커밋하지 않으므로 출력 폴더는 Git 작업 폴더 밖이어야 한다.

문서에 없거나 새것으로 바꿀 심볼은 문서와 같은 폴더에 '<학교 공식 이름> 심볼.svg'(또는 .png)로 두면 그 파일을
쓴다. SVG를 읽으려면 rsvg-convert가 필요하다(brew install librsvg).

--sql은 처음 등록 마이그레이션을 만들 때만 쓴다. 이미 적용된 마이그레이션 파일은 다시 만들지 않는다.
"""

import argparse
import colorsys
import io
import shutil
import subprocess
import sys
import unicodedata
import zipfile
from collections import Counter, defaultdict
from pathlib import Path
from xml.etree import ElementTree as ET

from PIL import Image, ImageDraw, ImageFont

W = "{http://schemas.openxmlformats.org/wordprocessingml/2006/main}"
A = "{http://schemas.openxmlformats.org/drawingml/2006/main}"
R = "{http://schemas.openxmlformats.org/officeDocument/2006/relationships}"

HEADINGS = {"대한민국", "대학교 로고", "국내 주요 대학교", "심볼 140set"}
EXPECTED_PAIRS = 140
SIDE = 256

# 이름은 '2026년 고등교육기관 주소록(2026.4.1.)'을 따른다.
TYPOS = {"이회여자대학교": "이화여자대학교", "인재대학교": "인제대학교"}
NATIONAL = {"공주", "군산", "금오공과", "목포", "목포해양", "부경", "순천", "창원", "한국교통", "한국해양", "한밭"}
CLOSED = {"강릉원주대학교"}
RENAMED = {"안동대학교": "국립경국대학교"}

SHORT_NAMES = {
    "한국외국어대학교": "한국외대",
    "부산외국어대학교": "부산외대",
    "서울과학기술대학교": "서울과기대",
    "이화여자대학교": "이화여대",
    "서울여자대학교": "서울여대",
    "포항공과대학교": "포스텍",
    "한국방송통신대학교": "방송대",
    "국립한국교통대학교": "교통대",
    "국립한국해양대학교": "해양대",
    "국립금오공과대학교": "금오공대",
    "한국공학대학교": "한국공대",
    "청강문화산업대학교": "청강대",
    "한국항공대학교": "항공대",
    "한국체육대학교": "한체대",
    "차의과학대학교": "차의과대",
    "화성의과학대학교": "화성의과대",
}

DEFAULT_COLOR = "#1F2A44"


def pair(document_xml, rels_xml):
    """문서의 나열 순서(그림 몇 개, 그다음 같은 수의 이름)대로 (이름, 그림 경로)를 짝짓는다."""
    targets = {r.get("Id"): r.get("Target") for r in ET.fromstring(rels_xml)}
    pairs, images, names = [], [], []

    def close_group():
        if len(images) != len(names):
            raise ValueError(f"그림 {len(images)}개와 이름 {len(names)}개의 묶음이 맞지 않습니다: {names}")
        pairs.extend(zip(names, images))
        images.clear()
        names.clear()

    for element in ET.fromstring(document_xml).iter():
        if element.tag == A + "blip":
            if names:
                close_group()
            images.append("word/" + targets[element.get(R + "embed")])
        elif element.tag == W + "p":
            # 글상자를 감싼 바깥 문단의 글이 섞이지 않게, 이 문단에 바로 달린 글만 읽는다.
            value = "".join(t.text or "" for r in element.findall(W + "r") for t in r.findall(W + "t")).strip()
            # 글상자의 호환용 사본 때문에 같은 이름이 연달아 나온다.
            if value and value not in HEADINGS and value != (names[-1] if names else None):
                names.append(value)
    close_group()
    return pairs


def official_name(name):
    """공식 이름. 등록하지 않는 학교면 None."""
    name = TYPOS.get(name, name)
    if name in CLOSED:
        return None
    if name in RENAMED:
        return RENAMED[name]
    if name.removesuffix("대학교") in NATIONAL:
        return "국립" + name
    return name


def short_name(official):
    if official in SHORT_NAMES:
        return SHORT_NAMES[official]
    return official.removeprefix("국립").removesuffix("대학교") + "대"


def _contrast_with_white(rgb):
    linear = [c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4 for c in (v / 255 for v in rgb)]
    luminance = 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]
    return 1.05 / (luminance + 0.05)


def school_color(picture):
    """심볼에서 가장 많이 쓰인 색(흰색·검정·회색 제외). 흰 글자가 읽히도록 대비 4.5 이상까지 어둡게 한다."""
    small = picture.convert("RGBA")
    small.thumbnail((SIDE, SIDE), Image.Resampling.NEAREST)  # 색이 섞이지 않게 줄인다
    buckets = defaultdict(list)
    for red, green, blue, alpha in small.getdata():
        _, saturation, value = colorsys.rgb_to_hsv(red / 255, green / 255, blue / 255)
        if alpha >= 128 and saturation >= 0.25 and value >= 0.2:
            buckets[(red >> 5, green >> 5, blue >> 5)].append((red, green, blue))
    if not buckets:
        return DEFAULT_COLOR
    largest = max(buckets.values(), key=len)
    rgb = [round(sum(channel) / len(largest)) for channel in zip(*largest)]
    while _contrast_with_white(rgb) < 4.5:
        rgb = [int(v * 0.95) for v in rgb]
    return "#" + "".join(f"{v:02X}" for v in rgb)


def fit(picture):
    """투명한 여백을 잘라 내고 비율을 지켜 256×256 투명 바탕 가운데에 놓는다."""
    picture = picture.convert("RGBA")
    box = picture.getchannel("A").point(lambda a: 255 if a > 8 else 0).getbbox()
    if box is None:
        raise ValueError("그림이 완전히 투명합니다.")
    picture = picture.crop(box)
    scale = SIDE / max(picture.size)
    size = tuple(max(1, round(side * scale)) for side in picture.size)
    canvas = Image.new("RGBA", (SIDE, SIDE), (0, 0, 0, 0))
    canvas.paste(picture.resize(size, Image.Resampling.LANCZOS), ((SIDE - size[0]) // 2, (SIDE - size[1]) // 2))
    return canvas


def compact(picture):
    """용량을 줄이려고 RGBA 그림을 256색 팔레트로 바꾼다.

    팔레트의 한 칸은 비슷한 색들의 평균이라 순백 바탕이 옅은 회색이 된다. 칸의 절반 이상이 한 색이면 그 색을 그대로 쓴다.
    """
    small = picture.quantize(256, method=Image.Quantize.FASTOCTREE)
    originals = defaultdict(Counter)
    for index, color in zip(small.getdata(), picture.getdata()):
        originals[index][color] += 1
    palette = small.getpalette("RGBA")
    for index, colors in originals.items():
        color, count = colors.most_common(1)[0]
        if count * 2 >= colors.total():
            palette[index * 4 : index * 4 + 4] = color
    small.putpalette(palette, "RGBA")
    return small


def extra_symbols(folder):
    """폴더의 '<학교 이름> 심볼.svg|png' 파일. {학교 이름: 파일}."""
    found = {}
    for path in sorted(folder.iterdir()):
        stem = unicodedata.normalize("NFC", path.stem)  # macOS의 파일 이름은 자모가 풀려 있을 수 있다
        if path.suffix.lower() not in (".svg", ".png") or not stem.endswith(" 심볼"):
            continue
        name = stem.removesuffix(" 심볼")
        if name in found:
            raise ValueError(f"한 학교의 심볼 파일이 둘입니다: {found[name].name}, {path.name}")
        found[name] = path
    return found


def load_picture(path):
    if path.suffix.lower() != ".svg":
        picture = Image.open(path)
    else:
        if shutil.which("rsvg-convert") is None:
            raise ValueError(f"SVG를 읽으려면 rsvg-convert가 필요합니다(brew install librsvg): {path.name}")
        command = ["rsvg-convert", "--width=1024", "--height=1024", "--keep-aspect-ratio", str(path)]
        picture = Image.open(io.BytesIO(subprocess.run(command, check=True, capture_output=True).stdout))
    picture.load()
    return picture


def ensure_outside_git(path):
    for folder in [path.resolve(), *path.resolve().parents]:
        if (folder / ".git").exists():
            raise ValueError(f"심볼 파일은 Git 작업 폴더 밖에 만들어야 합니다: {folder}")


def ensure_empty(path):
    """예전에 꺼낸 파일이 남아 있으면, 심볼을 끈 학교가 다시 올라갈 수 있다."""
    if path.exists() and any(path.iterdir()):
        raise ValueError(f"비어 있는 폴더를 지정하세요: {path}")


def check_sheet(schools):
    """번호·심볼·이름을 7칸씩 늘어놓은 대조용 그림."""
    columns, width, height = 7, 220, 230
    rows = (len(schools) + columns - 1) // columns
    sheet = Image.new("RGB", (columns * width, rows * height), (255, 255, 255))
    draw = ImageDraw.Draw(sheet)
    font = ImageFont.truetype("/System/Library/Fonts/AppleSDGothicNeo.ttc", 18)
    for index, school in enumerate(schools):
        x, y = index % columns * width, index // columns * height
        draw.rectangle([x, y, x + width - 1, y + height - 1], outline=(210, 210, 210))
        if school["image"] is not None:
            symbol = school["image"].resize((170, 170), Image.Resampling.LANCZOS)
            sheet.paste(symbol, (x + 25, y + 10), symbol)
        else:
            draw.text((x + 65, y + 85), "심볼 없음", fill=(120, 120, 120), font=font)
        draw.rectangle([x + 8, y + 190, x + 26, y + 208], fill=school["color"])
        draw.text((x + 32, y + 188), f"{index + 1}. {school['name']}"[:16], fill=(0, 0, 0), font=font)
        draw.text((x + 32, y + 208), school["short"], fill=(90, 90, 90), font=font)
    return sheet


def migration(schools):
    rows = ",\n".join(f"    ('{s['name']}', '{s['short']}', '{s['color']}', TRUE)" for s in schools)
    return (
        "-- 참여 학교. 이름은 '2026년 고등교육기관 주소록(2026.4.1.)'을 따른다.\n"
        "-- tools/symbols/extract_symbols.py가 만들었다. 적용된 뒤에는 고치지 않고 새 마이그레이션을 더한다.\n"
        "-- 같은 이름의 학교가 이미 있으면 그대로 둔다.\n"
        "INSERT INTO university (name, short_name, primary_color, active) VALUES\n"
        f"{rows}\n"
        "ON DUPLICATE KEY UPDATE name = name;\n"
    )


def read_schools(docx):
    extras = extra_symbols(docx.resolve().parent)
    with zipfile.ZipFile(docx) as archive:
        pairs = pair(archive.read("word/document.xml"), archive.read("word/_rels/document.xml.rels"))
        if len(pairs) != EXPECTED_PAIRS:
            raise ValueError(f"심볼이 {EXPECTED_PAIRS}개여야 하는데 {len(pairs)}개입니다.")
        schools = []
        for raw, path in pairs:
            name = official_name(raw)
            if name is None:
                continue
            if name in extras:
                picture = load_picture(extras[name])
            elif raw in RENAMED:
                picture = None  # 문서의 것은 이름이 바뀌기 전의 심볼이라 그림도 색도 쓰지 않는다
            else:
                picture = Image.open(io.BytesIO(archive.read(path)))
                picture.load()
            schools.append(
                {
                    "name": name,
                    "short": short_name(name),
                    "color": DEFAULT_COLOR if picture is None else school_color(picture),
                    "image": None if picture is None else fit(picture),
                    "extra": name in extras,
                }
            )
    names = {s["name"] for s in schools}
    if len(names) != len(schools):
        raise ValueError("같은 이름의 학교가 두 번 있습니다.")
    if unknown := sorted(set(extras) - names):
        raise ValueError(f"심볼 파일의 학교가 목록에 없습니다: {unknown}")
    return sorted(schools, key=lambda s: s["name"])


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("docx", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--sql", type=Path)
    args = parser.parse_args(argv)

    ensure_outside_git(args.out)
    ensure_empty(args.out)
    schools = read_schools(args.docx)
    args.out.mkdir(parents=True, exist_ok=True)
    for school in schools:
        if school["image"] is not None:
            compact(school["image"]).save(args.out / f"{school['name']}.png", optimize=True)
    check_sheet(schools).save(args.out / "_check.png")
    (args.out / "_schools.tsv").write_text(
        "이름\t약칭\t색\t심볼\n"
        + "".join(
            f"{s['name']}\t{s['short']}\t{s['color']}\t{'O' if s['image'] is not None else 'X'}\n" for s in schools
        ),
        encoding="utf-8",
    )
    if args.sql:
        args.sql.parent.mkdir(parents=True, exist_ok=True)
        args.sql.write_text(migration(schools), encoding="utf-8")
    print(f"학교 {len(schools)}곳, 심볼 {sum(s['image'] is not None for s in schools)}개 → {args.out}")
    if extras := [s["name"] for s in schools if s["extra"]]:
        print(f"따로 둔 파일을 쓴 학교: {', '.join(extras)}")


if __name__ == "__main__":
    try:
        main()
    except ValueError as error:
        sys.exit(str(error))
