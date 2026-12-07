"""extract_symbols의 단위 테스트. 문서와 그림은 테스트가 만든다(실제 심볼은 레포에 두지 않는다)."""

import subprocess
import tempfile
import unittest
from pathlib import Path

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
        self.assertFalse(tool.has_symbol("국립경국대학교"))
        self.assertTrue(tool.has_symbol("서울대학교"))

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

    def test_allows_output_outside_git(self):
        with tempfile.TemporaryDirectory() as tmp:
            tool.ensure_outside_git(Path(tmp) / "out")


class FitTest(unittest.TestCase):
    def test_trims_margins_and_centers_on_transparent_256(self):
        picture = Image.new("RGBA", (400, 200), (255, 255, 255, 0))
        ImageDraw.Draw(picture).rectangle([100, 50, 299, 149], fill=(0, 51, 153, 255))

        fitted = tool.fit(picture)

        self.assertEqual(fitted.size, (256, 256))
        self.assertEqual(fitted.getchannel("A").getbbox(), (0, 64, 256, 192))


if __name__ == "__main__":
    unittest.main()
