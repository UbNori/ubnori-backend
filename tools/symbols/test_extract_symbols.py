"""extract_symbols의 단위 테스트. 문서와 그림은 테스트가 만든다(실제 심볼은 레포에 두지 않는다)."""

import contextlib
import io
import random
import shutil
import subprocess
import tempfile
import unicodedata
import unittest
import zipfile
from pathlib import Path
from unittest import mock

from PIL import Image, ImageDraw

import extract_symbols as tool

W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
A = "http://schemas.openxmlformats.org/drawingml/2006/main"
R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"


def image(rid):
    return f'<w:p><w:r><w:drawing><a:blip r:embed="{rid}"/></w:drawing></w:r></w:p>'


def text(value):
    # 실제 문서처럼 글상자 안의 문단이고, 호환용 사본 때문에 같은 글이 두 번 나온다.
    box = f"<w:p><w:r><w:txbxContent><w:p><w:r><w:t>{value}</w:t></w:r></w:p></w:txbxContent></w:r></w:p>"
    return box + box


def document(*parts):
    body = "".join(parts)
    return f'<w:document xmlns:w="{W}" xmlns:a="{A}" xmlns:r="{R}"><w:body>{body}</w:body></w:document>'.encode()


def rels(count):
    items = "".join(f'<Relationship Id="r{i}" Target="media/image{i}.png"/>' for i in range(count))
    return f'<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">{items}</Relationships>'.encode()


class PairTest(unittest.TestCase):
    def test_pairs_groups_in_order_ignoring_headings(self):
        parts = [text("대한민국"), text("대학교 로고")]
        parts += [image(f"r{i}") for i in range(5)]
        parts += [text(f"{n}대학교") for n in "가나다라마"]
        parts += [text("국내 주요 대학교"), text("심볼 140set")]
        parts += [image(f"r{i}") for i in range(5, 10)]
        parts += [text(f"{n}대학교") for n in "바사아자차"]

        pairs = tool.pair(document(*parts), rels(10))

        self.assertEqual(
            pairs,
            [(f"{n}대학교", f"word/media/image{i}.png") for i, n in enumerate("가나다라마바사아자차")],
        )

    def test_group_size_mismatch_fails(self):
        parts = [image("r0"), image("r1"), text("가대학교")]
        with self.assertRaises(ValueError):
            tool.pair(document(*parts), rels(2))


class NameTest(unittest.TestCase):
    def test_official_name(self):
        self.assertEqual(tool.official_name("이회여자대학교"), "이화여자대학교")
        self.assertEqual(tool.official_name("인재대학교"), "인제대학교")
        for old in ["공주", "군산", "금오공과", "목포", "목포해양", "부경", "순천", "창원", "한국교통", "한국해양", "한밭"]:
            self.assertEqual(tool.official_name(f"{old}대학교"), f"국립{old}대학교")
        self.assertIsNone(tool.official_name("강릉원주대학교"))
        self.assertEqual(tool.official_name("안동대학교"), "국립경국대학교")
        self.assertEqual(tool.official_name("순천향대학교"), "순천향대학교")

    def test_short_name(self):
        expected = {
            "서울대학교": "서울대",
            "국립공주대학교": "공주대",
            "경상국립대학교": "경상국립대",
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
        for name, short in expected.items():
            self.assertEqual(tool.short_name(name), short, name)


def canvas(*blocks):
    """흰 바탕 100×100에 (색, 너비) 세로띠를 왼쪽부터 칠한다."""
    picture = Image.new("RGBA", (100, 100), (255, 255, 255, 255))
    draw = ImageDraw.Draw(picture)
    x = 0
    for color, width in blocks:
        draw.rectangle([x, 0, x + width - 1, 99], fill=color)
        x += width
    return picture


def contrast_with_white(color):
    channels = [int(color[i : i + 2], 16) / 255 for i in (1, 3, 5)]
    linear = [c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4 for c in channels]
    luminance = 0.2126 * linear[0] + 0.7152 * linear[1] + 0.0722 * linear[2]
    return 1.05 / (luminance + 0.05)


class ColorTest(unittest.TestCase):
    def test_most_used_color_wins_over_white_background(self):
        self.assertEqual(tool.school_color(canvas(((0, 51, 153), 30), ((200, 0, 0), 10))), "#003399")

    def test_bright_color_is_darkened_until_white_text_is_readable(self):
        color = tool.school_color(canvas(((255, 220, 0), 50)))
        self.assertRegex(color, r"^#[0-9A-F]{6}$")
        self.assertGreaterEqual(contrast_with_white(color), 4.5)
        red, green, blue = (int(color[i : i + 2], 16) for i in (1, 3, 5))
        self.assertGreater(red, blue)
        self.assertGreater(green, blue)

    def test_black_gray_and_transparent_only_falls_back_to_navy(self):
        picture = canvas(((0, 0, 0), 30), ((128, 128, 128), 30))
        picture.paste((255, 0, 0, 0), (60, 0, 100, 100))  # 투명한 빨강은 보이지 않으므로 세지 않는다
        self.assertEqual(tool.school_color(picture), "#1F2A44")


def png_bytes(color):
    out = io.BytesIO()
    Image.new("RGBA", (40, 40), color).save(out, "PNG")
    return out.getvalue()


def synthetic_docx(folder):
    """학교 140곳(안동대·강릉원주대 포함)이 든 문서. 그림은 모두 빨간 네모다."""
    names = ["안동대학교", "강릉원주대학교"] + [f"학교{i}대학교" for i in range(138)]
    parts = []
    for i, name in enumerate(names):
        parts += [image(f"r{i}"), text(name)]
    path = Path(folder) / "문서.docx"
    with zipfile.ZipFile(path, "w") as archive:
        archive.writestr("word/document.xml", document(*parts))
        archive.writestr("word/_rels/document.xml.rels", rels(len(names)))
        for i in range(len(names)):
            archive.writestr(f"word/media/image{i}.png", png_bytes((200, 0, 0, 255)))
    return path


class ExtraSymbolTest(unittest.TestCase):
    """문서 옆에 '<학교 이름> 심볼.svg|png'를 두면 그 학교는 그 파일을 쓴다."""

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.folder = Path(folder.name)
        self.docx = synthetic_docx(self.folder)

    def school(self, name):
        return next(s for s in tool.read_schools(self.docx) if s["name"] == name)

    def put(self, file_name, color=(0, 120, 0, 255)):
        (self.folder / file_name).write_bytes(png_bytes(color))

    def test_renamed_school_never_gets_the_old_symbol_from_the_document(self):
        school = self.school("국립경국대학교")
        self.assertIsNone(school["image"])
        self.assertEqual(school["color"], "#1F2A44")

    def test_file_beside_the_document_supplies_symbol_and_color(self):
        self.put("국립경국대학교 심볼.png")
        school = self.school("국립경국대학교")
        self.assertEqual(school["image"].getpixel((128, 128)), (0, 120, 0, 255))
        self.assertEqual(school["color"], "#007800")

    def test_file_name_with_decomposed_letters_is_recognised(self):
        self.put(unicodedata.normalize("NFD", "국립경국대학교 심볼.png"))
        self.assertIsNotNone(self.school("국립경국대학교")["image"])

    def test_file_replaces_the_symbol_of_the_document(self):
        self.put("학교0대학교 심볼.png")
        self.assertEqual(self.school("학교0대학교")["color"], "#007800")

    def test_unknown_school_name_fails(self):
        self.put("국립경국대 심볼.png")
        with self.assertRaises(ValueError):
            tool.read_schools(self.docx)

    def test_two_files_for_one_school_fail(self):
        self.put("국립경국대학교 심볼.png")
        (self.folder / "국립경국대학교 심볼.svg").write_text("<svg/>")
        with self.assertRaises(ValueError):
            tool.read_schools(self.docx)

    @unittest.skipUnless(shutil.which("rsvg-convert"), "rsvg-convert 없음")
    def test_svg_is_rendered(self):
        (self.folder / "국립경국대학교 심볼.svg").write_text(
            '<svg xmlns="http://www.w3.org/2000/svg" width="10" height="10">'
            '<rect width="10" height="10" fill="#007800"/></svg>'
        )
        school = self.school("국립경국대학교")
        self.assertEqual(school["image"].getpixel((128, 128)), (0, 120, 0, 255))


class OutputTest(unittest.TestCase):
    def test_refuses_output_inside_a_git_work_tree(self):
        with tempfile.TemporaryDirectory() as tmp:
            subprocess.run(["git", "init", "-q", tmp], check=True)
            with self.assertRaises(ValueError):
                tool.ensure_outside_git(Path(tmp) / "out" / "deeper")

    def test_refuses_a_folder_that_already_has_files(self):
        with tempfile.TemporaryDirectory() as tmp:
            (Path(tmp) / "old.png").write_bytes(b"x")
            with self.assertRaises(ValueError):
                tool.ensure_empty(Path(tmp))
            tool.ensure_empty(Path(tmp) / "new")

    def test_main_writes_palette_pngs(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / "out"
            sheet = Image.new("RGB", (1, 1))  # 대조 그림의 글꼴은 macOS에만 있다
            with mock.patch.object(tool, "check_sheet", return_value=sheet), contextlib.redirect_stdout(io.StringIO()):
                tool.main([str(synthetic_docx(tmp)), str(out)])
            with Image.open(out / "학교0대학교.png") as symbol:
                self.assertEqual((symbol.mode, symbol.size), ("P", (256, 256)))

    def test_allows_output_outside_git(self):
        with tempfile.TemporaryDirectory() as tmp:
            tool.ensure_outside_git(Path(tmp) / "out")


def saved_png(picture):
    out = io.BytesIO()
    picture.save(out, "PNG", optimize=True)
    return out.getvalue()


def noise(seed):
    """점마다 색이 다른 256×256 그림."""
    values = random.Random(seed)
    return Image.frombytes("RGBA", (256, 256), values.randbytes(256 * 256 * 4))


class CompactTest(unittest.TestCase):
    def test_result_is_a_palette_image_with_at_most_256_colors(self):
        picture = noise(1)

        small = tool.compact(picture)

        self.assertEqual((small.mode, small.size), ("P", (256, 256)))
        self.assertLessEqual(len(small.convert("RGBA").getcolors(70000)), 256)
        self.assertLess(len(saved_png(small)), len(saved_png(picture)) / 2)

    def test_wide_flat_colors_stay_exact(self):
        # 팔레트로 바꾸면 비슷한 색이 평균 나므로, 넓은 순백 면이 옅은 회색이 되기 쉽다.
        picture = Image.new("RGBA", (256, 256), (255, 255, 255, 0))
        draw = ImageDraw.Draw(picture)
        draw.rectangle([64, 0, 191, 255], fill=(255, 255, 255, 255))
        draw.rectangle([192, 0, 255, 255], fill=(0, 51, 153, 255))
        for i in range(2000):  # 순백·남색에 아주 가까운 가장자리 점들
            shade = i % 5
            draw.point((64 + i % 128, i // 128), fill=(250 + shade, 250 + shade, 250 + shade, 255))
            draw.point((192 + i % 64, i // 64), fill=(1 + shade, 52 + shade, 154 + shade, 255))

        small = tool.compact(picture).convert("RGBA")

        self.assertEqual(small.getpixel((128, 200)), (255, 255, 255, 255))
        self.assertEqual(small.getpixel((220, 200)), (0, 51, 153, 255))
        self.assertEqual(small.getpixel((10, 200))[3], 0)

    def test_few_colors_are_unchanged(self):
        picture = Image.new("RGBA", (256, 256), (0, 0, 0, 0))
        picture.paste((200, 0, 0, 255), (0, 0, 128, 256))
        picture.paste((0, 120, 0, 128), (128, 0, 192, 256))

        self.assertEqual(tool.compact(picture).convert("RGBA").tobytes(), picture.tobytes())

    def test_same_picture_gives_the_same_bytes(self):
        self.assertEqual(saved_png(tool.compact(noise(2))), saved_png(tool.compact(noise(2))))


class FitTest(unittest.TestCase):
    def test_trims_margins_and_centers_on_transparent_256(self):
        picture = Image.new("RGBA", (400, 200), (255, 255, 255, 0))
        ImageDraw.Draw(picture).rectangle([100, 50, 299, 149], fill=(0, 51, 153, 255))

        fitted = tool.fit(picture)

        self.assertEqual(fitted.size, (256, 256))
        self.assertEqual(fitted.getchannel("A").getbbox(), (0, 64, 256, 192))


if __name__ == "__main__":
    unittest.main()
