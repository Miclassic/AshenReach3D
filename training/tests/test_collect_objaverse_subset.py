import json, tempfile, unittest
from pathlib import Path
import sys
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from collect_objaverse_subset import load_manifest
class ManifestTests(unittest.TestCase):
    def write(self, rows):
        temp = tempfile.TemporaryDirectory(); self.addCleanup(temp.cleanup)
        path = Path(temp.name) / "manifest.jsonl"
        path.write_text("\n".join(json.dumps(row) for row in rows), encoding="utf-8")
        return path
    def row(self, **kw):
        x={"uid":"asset_001","glb_url":"https://example.org/a.glb","license":"CC0","source_url":"https://source.example/a","author":"Author","category":"furniture"}
        x.update(kw); return x
    def test_accepts_cc0(self): self.assertEqual(len(list(load_manifest(self.write([self.row()])))),1)
    def test_skips_nc(self): self.assertEqual(list(load_manifest(self.write([self.row(license="CC-BY-NC-4.0")]))),[])
    def test_requires_attribution(self):
        with self.assertRaisesRegex(ValueError,"missing attribution"): list(load_manifest(self.write([self.row(author="")])))
    def test_requires_https(self):
        with self.assertRaisesRegex(ValueError,"HTTPS"): list(load_manifest(self.write([self.row(glb_url="http://example.org/a.glb")])))
    def test_rejects_duplicate_ids(self):
        with self.assertRaisesRegex(ValueError,"duplicate uid"): list(load_manifest(self.write([self.row(),self.row()])))
if __name__ == "__main__": unittest.main()
