import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from prepare_ella_multiview import build_command


class MultiViewCommandTests(unittest.TestCase):
    def test_builds_isolated_blender_background_command(self):
        command = build_command(
            "/usr/bin/blender", Path("/repo/blender_multiview_worker.py"),
            Path("/data/chair.glb"), Path("/out/chair"), 8, 512
        )
        self.assertEqual(command[:4], [
            "/usr/bin/blender", "--background", "--factory-startup", "--python"
        ])
        self.assertIn("--input", command)
        self.assertIn("/data/chair.glb", command)
        self.assertIn("--views", command)
        self.assertIn("8", command)
        self.assertIn("512", command)

    def test_arguments_are_passed_after_blender_separator(self):
        command = build_command(
            "blender", Path("worker.py"), Path("a.glb"), Path("out"), 12, 768
        )
        self.assertIn("--", command)
        self.assertEqual(command[command.index("--") + 1], "--input")


if __name__ == "__main__":
    unittest.main()
