import json
import struct
import tempfile
import unittest
from pathlib import Path
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from mobile_budget import analyze_mobile_budget

def make_glb(path, document):
    payload = json.dumps(document, separators=(",", ":")).encode("utf-8")
    payload += b" " * ((4 - len(payload) % 4) % 4)
    total = 12 + 8 + len(payload)
    path.write_bytes(struct.pack("<4sII", b"glTF", 2, total) + struct.pack("<II", len(payload), 0x4E4F534A) + payload)

class MobileBudgetTests(unittest.TestCase):
    def test_counts_triangles_from_index_accessor(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "chair.glb"
            make_glb(path, {"asset":{"version":"2.0"},"meshes":[{"primitives":[{"attributes":{"POSITION":0},"indices":1,"material":0}]}],"accessors":[{"count":100},{"count":36}],"materials":[{}]})
            report = analyze_mobile_budget(path)
            self.assertEqual(report["estimated_triangles"], 12)
            self.assertEqual(report["estimated_vertex_references"], 100)
            self.assertEqual(report["geometry_band"], "mobile_standard_candidate")
            self.assertFalse(report["source_modified"])

    def test_counts_triangle_strip(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "strip.glb"
            make_glb(path, {"asset":{"version":"2.0"},"meshes":[{"primitives":[{"attributes":{"POSITION":0},"mode":5}]}],"accessors":[{"count":9}]})
            self.assertEqual(analyze_mobile_budget(path)["estimated_triangles"], 7)

    def test_recommends_lod_review_above_heuristic_threshold(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "dense.glb"
            make_glb(path, {"asset":{"version":"2.0"},"meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],"accessors":[{"count":60003}]})
            report = analyze_mobile_budget(path)
            self.assertEqual(report["estimated_triangles"], 20001)
            self.assertEqual(report["geometry_band"], "lod_review_recommended")
            self.assertTrue(report["warnings"])

    def test_rejects_bad_glb_header(self):
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "bad.glb"
            path.write_bytes(b"not a glb")
            with self.assertRaisesRegex(ValueError, "truncated"):
                analyze_mobile_budget(path)

if __name__ == "__main__":
    unittest.main()
