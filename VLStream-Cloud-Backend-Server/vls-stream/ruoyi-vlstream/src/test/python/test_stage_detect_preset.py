import hashlib
import json
from pathlib import Path
import sys
import tempfile
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'main/resources/cloudai'))
sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'main/resources/training'))
from stage_detect_preset import stage
from check_cloud_environment import cached_weights, PRESETS


class PresetProbeTest(unittest.TestCase):
    def test_only_checked_cache_entries_supply_a_digest(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            cache = root / 'models'
            expected = {}
            for name in list(PRESETS.values()) + ['torch/hub/checkpoints/deeplabv3_resnet50_coco-cd0a2569.pth']:
                file = cache / name
                file.parent.mkdir(parents=True, exist_ok=True)
                file.write_bytes(name.encode())
                expected[name] = hashlib.sha256(name.encode()).hexdigest()
            (cache / 'presets.json').write_text(json.dumps(dict(format=1, ultralytics='8.3.240', files=expected)))
            verified = {}
            self.assertEqual(list(expected), cached_weights(root, verified))
            self.assertEqual(expected, verified)
            (cache / PRESETS['detect']).write_bytes(b'changed')
            verified.clear()
            with self.assertRaises(ValueError):
                cached_weights(root, verified)
            self.assertNotIn(PRESETS['detect'], verified)


class PresetStagingTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.cache = self.root / 'models'
        self.cache.mkdir()
        self.run = self.root / 'run'
        (self.run / 'models').mkdir(parents=True)
        self.weights = b'verified fixed model'
        self.sha = hashlib.sha256(self.weights).hexdigest()
        (self.cache / 'yolov8m.pt').write_bytes(self.weights)
        self.index = self.cache / 'presets.json'
        self.index.write_text(json.dumps(dict(format=1, ultralytics='8.3.240', files={'yolov8m.pt': self.sha})))
        self.target = self.run / 'models/0.pt'

    def prepare(self):
        stage(self.root, self.run, self.sha, len(self.weights))

    def test_verified_model_only(self):
        self.prepare()
        self.assertEqual(self.weights, self.target.read_bytes())
        (self.cache / 'yolov8m.pt').write_bytes(b'x' * len(self.weights))
        with self.assertRaisesRegex(ValueError, 'PRESET_CONTENT_CHANGED'):
            self.prepare()
        self.assertEqual(self.weights, self.target.read_bytes())
        self.assertEqual([self.target], list(self.target.parent.iterdir()))

    def test_changing_manifest_or_missing_model_fails_without_download(self):
        (self.cache / 'yolov8m.pt').unlink()
        with self.assertRaises(FileNotFoundError):
            self.prepare()
        self.index.write_text(json.dumps(dict(format=1, ultralytics='8.3.240', files={'yolov8m.pt': '0' * 64})))
        with self.assertRaisesRegex(ValueError, 'PRESET_MANIFEST_CHANGED'):
            self.prepare()
        self.assertFalse(self.target.exists())

    def test_model_symlink_is_rejected(self):
        name = self.cache / 'yolov8m.pt'
        name.rename(self.cache / 'different.pt')
        try:
            name.symlink_to(self.cache / 'different.pt')
        except OSError as error:
            if getattr(error, 'winerror', None) == 1314:
                self.skipTest('Windows symlink privilege required')
            raise
        with self.assertRaisesRegex(ValueError, 'INVALID_PRESET_FILE'):
            self.prepare()
        self.assertFalse(self.target.exists())

    def test_cache_entry_must_be_a_regular_file(self):
        self.index.unlink()
        self.index.mkdir()
        with self.assertRaisesRegex(ValueError, 'INVALID_PRESET_FILE'):
            self.prepare()
        self.assertFalse(self.target.exists())


if __name__ == '__main__':
    unittest.main()
