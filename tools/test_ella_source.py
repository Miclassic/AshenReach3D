import unittest
from pathlib import Path
from tempfile import TemporaryDirectory

from ella_source import BundleError, command_extract, parse_bundle, serialize_bundle, validate_path


class EllaSourceBundleTests(unittest.TestCase):
    def test_round_trip_unicode_delimiters_and_backslashes(self):
        files = {
            "app/src/main/java/Example.kt": (
                "package example\n"
                "val first = \"Элла\"\n"
                "@@@END\n"
                "@@@FILE {not a header}\n"
                "\\leading slash\n"
                "\\\\two slashes\n"
            ),
            "README.md": "No final newline",
            "empty.txt": "",
        }
        encoded = serialize_bundle(files)
        self.assertEqual(parse_bundle(encoded), files)
        self.assertEqual(serialize_bundle(parse_bundle(encoded)), encoded)

    def test_preserves_multiple_trailing_newlines(self):
        content = "line one\n\n"
        self.assertEqual(parse_bundle(serialize_bundle({"a.txt": content}))["a.txt"], content)

    def test_sorts_paths_deterministically(self):
        first = serialize_bundle({"z.txt": "z\n", "a.txt": "a\n"})
        second = serialize_bundle({"a.txt": "a\n", "z.txt": "z\n"})
        self.assertEqual(first, second)
        self.assertLess(first.index('"a.txt"'), first.index('"z.txt"'))

    def test_rejects_parent_traversal_and_absolute_paths(self):
        for path in ("../outside.txt", "/tmp/outside.txt", "a/../../b", "a\\b"):
            with self.subTest(path=path):
                with self.assertRaises(BundleError):
                    validate_path(path)

    def test_rejects_bundle_self_reference(self):
        with self.assertRaises(BundleError):
            validate_path("ELLA_ENGINE.ella")

    def test_rejects_duplicate_paths(self):
        duplicate = (
            "ELLA-SOURCE-BUNDLE/1\n"
            '@@@FILE {"path":"a.txt","final_newline":true}\n'
            "a\n@@@END\n"
            '@@@FILE {"path":"a.txt","final_newline":true}\n'
            "b\n@@@END\n"
        )
        with self.assertRaises(BundleError):
            parse_bundle(duplicate)

    def test_extract_writes_nested_files_and_preserves_no_final_newline(self):
        files = {
            "app/src/main/Example.kt": "val greeting = \"Привет\"\n",
            "README.md": "last line without newline",
            "empty.txt": "",
        }
        with TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / "ELLA_ENGINE.ella").write_text(
                serialize_bundle(files), encoding="utf-8"
            )
            command_extract(root)
            for relative, expected in files.items():
                self.assertEqual((root / relative).read_text(encoding="utf-8"), expected)

    def test_rejects_unknown_format(self):
        with self.assertRaises(BundleError):
            parse_bundle("not a bundle\n")


if __name__ == "__main__":
    unittest.main()
