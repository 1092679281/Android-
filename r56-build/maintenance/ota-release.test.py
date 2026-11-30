"""Regression tests for the OTA publication gate."""

from contextlib import redirect_stdout
from io import StringIO
from pathlib import Path
import runpy
import unittest


previous_release = runpy.run_path(str(Path(__file__).with_name("ota-release.py")))["previous_release"]


def release(tag, *, draft=False):
    base = tag.removeprefix("v").split("-")[0]
    return {
        "tag_name": tag,
        "draft": draft,
        "assets": [{"name": f"mcarplay-{base}.apk", "state": "uploaded"}],
    }


class PreviousReleaseTest(unittest.TestCase):
    def test_same_base_tag_changes_do_not_advance_version_code(self):
        pages = [[release("v0.1.48-test.1")]]
        for tag in ["v0.1.47", "v0.1.48-test.2", "v0.1.48"]:
            with self.subTest(tag=tag), self.assertRaisesRegex(ValueError, "versionCode.*must exceed"):
                previous_release(pages, tag)

    def test_higher_base_uses_latest_published_apk(self):
        pages = [
            [release("v0.1.49", draft=True), release("v0.1.47")],
            [release("v0.1.48-test.1"), release("v0.1.48-test.2")],
        ]
        output = StringIO()
        with redirect_stdout(output):
            previous_release(pages, "v0.1.49-test.1")
        self.assertEqual(output.getvalue(), "v0.1.48-test.2\tmcarplay-0.1.48.apk\n")


if __name__ == "__main__":
    unittest.main()
