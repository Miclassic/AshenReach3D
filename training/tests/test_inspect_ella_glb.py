import json, struct, tempfile, unittest
from pathlib import Path
import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from inspect_ella_glb import inspect_glb

def make_glb(path, document):
    payload = json.dumps(document, separators=(",", ":")).encode("utf-8")
    payload += b" " * ((4 - len(payload) % 4) % 4)
    total = 12 + 8 + len(payload)
    path.write_bytes(struct.pack("<4sII", b"glTF", 2, total) + struct.pack("<II", len(payload), 0x4E4F534A) + payload)

class GlbInspectionTests(unittest.TestCase):
    def test_valid_minimal_mesh(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"ok.glb"
            make_glb(p, {"asset":{"version":"2.0"},"meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}],"accessors":[{"count":3}]})
            r=inspect_glb(p)
            self.assertTrue(r["structurally_valid"])
            self.assertEqual(r["triangle_primitive_count"],1)
    def test_rejects_bad_mesh_reference(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"bad.glb"
            make_glb(p, {"asset":{"version":"2.0"},"meshes":[],"nodes":[{"mesh":4}]})
            r=inspect_glb(p)
            self.assertFalse(r["structurally_valid"])
            self.assertTrue(any("invalid mesh" in x for x in r["issues"]))
    def test_rejects_length_mismatch(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"bad.glb"
            make_glb(p, {"asset":{"version":"2.0"},"meshes":[{"primitives":[{"attributes":{"POSITION":0}}]}]})
            p.write_bytes(p.read_bytes()[:-4])
            with self.assertRaisesRegex(ValueError,"length mismatch"): inspect_glb(p)
if __name__ == "__main__": unittest.main()
