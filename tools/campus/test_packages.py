import json
from pathlib import Path
import tempfile
import unittest
import zipfile

from PIL import Image
from finish import finish
from prepare import calibration_job, download, sha


class CampusPackageTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.output = self.root / 'output'
        self.images = self.root / 'images'
        self.images.mkdir()
        Image.new('RGB', (32, 32)).save(self.images / 'sample.png')
        with zipfile.ZipFile(self.root / 'test.zip', 'w') as archive:
            archive.writestr('test.pt', b'test input only')
            archive.writestr('data.yaml', 'names: [person]')
        jobs = self.root / 'jobs'
        self.job = jobs / calibration_job(self.root, 'test', self.images, jobs)
        self.model = self.job / 'model_original.om'
        self.model.write_bytes(b'x' * 1024)
        self.receipt = dict(state='COMPLETED', soc='Hi3519DV500', id=self.job.name,
                            size=1024, sha256=sha(self.model))

    def write_receipt(self, **changes):
        (self.job / 'result.json').write_text(json.dumps(dict(self.receipt, **changes)), encoding='utf-8')

    def test_request_and_manifest_contract(self):
        request = json.loads((self.job / 'request.json').read_text())
        self.assertEqual(request['calibration'], {'0.png': sha(self.images / 'sample.png')})
        self.write_receipt()
        finish(self.job, self.output)
        manifest = json.loads((self.output / 'vls-device-manifest.json').read_text())
        self.assertEqual(manifest['target_chip'], 'Hi3519DV500')
        self.assertEqual(manifest['model']['path'], 'model.om')
        self.assertEqual(manifest['model']['sha256'], self.receipt['sha256'])
        self.assertEqual(manifest['classes']['sha256'], request['sha256']['classes.yaml'])
        with self.assertRaises(FileExistsError):
            finish(self.job, self.output)

    def test_failed_or_mismatched_job_never_leaves_bundle(self):
        for change in (dict(state='FAILED'), dict(soc='other'), dict(size=5), dict(id='other'), dict(sha256='0'*64)):
            self.write_receipt(**change)
            with self.assertRaises(ValueError):
                finish(self.job, self.output)
            self.assertFalse(self.output.exists())
        self.write_receipt()
        (self.job / 'classes.yaml').write_text('names: [car]')
        with self.assertRaises(ValueError):
            finish(self.job, self.output)
        self.assertFalse(self.output.exists())

    def test_incomplete_calibration_or_changed_weights(self):
        (self.images / 'sample.png').unlink()
        with self.assertRaises(ValueError):
            calibration_job(self.root, 'test', self.images, self.root / 'jobs')
        with self.assertRaises(ValueError):
            download(self.job, 'model', dict(size=(self.job / 'model.pt').stat().st_size, sha256='0'*64))
