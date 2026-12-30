"""Flow regression tests use generated frames and never contact an external service."""
import asyncio
import json
from pathlib import Path
import sys
import tempfile
from types import SimpleNamespace
import unittest
from unittest.mock import patch

import numpy as np

RESOURCES = Path(__file__).resolve().parents[2] / 'main' / 'resources'
sys.path.insert(0, str(RESOURCES / 'cloudai'))
from cloud_ai_media import save_event_images
from detection_flow import passage_result, ask, execute_steps, FlowWindow, small_result
from flow_inference import infer, load_weight, semantic_regions


class ChainTest(unittest.IsolatedAsyncioTestCase):
    def test_timed_observation_has_no_fake_box_or_confidence(self):
        observed = dict(zoneId='north', zoneName='北门', classId=0, durationMs=10000, mode='absence', observation=True)
        result = passage_result(dict(modelName='人车'), {'0': 'person'}, [observed], {})
        self.assertTrue(result['hit'])
        self.assertEqual(0, result['confidence'])
        self.assertIn('北门', result['reason'])
        self.assertEqual('absence', result['trigger']['mode'])

    async def test_miss_is_local_to_each_link_and_a_repeated_model_can_alert_twice(self):
        rule = dict(steps=[dict(kind='SMALL', modelId='-7', alert=True), dict(kind='VISION'),
                           dict(kind='SMALL', modelId='-7', when='ALWAYS'), dict(kind='JEV')])
        visits, alerts = [], []

        async def evaluate(i, step, previous):
            visits.append((i, len(previous)))
            return dict(hit=i != 1), []

        async def report(i, step, previous, boxes):
            alerts.append(i)

        await execute_steps(rule, evaluate, report, lambda: False)
        self.assertEqual([(0, 0), (1, 1), (2, 2), (3, 3)], visits)
        self.assertEqual([0, 3], alerts)
        rule['steps'][2].pop('when')
        visits.clear()
        alerts.clear()
        await execute_steps(rule, evaluate, report, lambda: False)
        self.assertEqual([(0, 0), (1, 1)], visits)
        self.assertEqual([0], alerts)

    async def test_jev_relay_contains_only_current_frame_and_all_previous_steps(self):
        history = SimpleNamespace(between=lambda *args: [(3000, b'old'), (4200, b'older')])
        active, previous = set(), [dict(kind='SMALL', hit=False), dict(kind='VISION', hit=True)]
        window = FlowWindow(history, np.full((320, 384, 3), 100, dtype=np.uint8), 5000, 5, 5)
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            task = asyncio.create_task(ask(root, active, window, dict(bindingId='id', revision=2),
                                       2, dict(inputMode='JEV'), previous, lambda: False, timeout=4))
            for _ in range(100):
                if active:
                    break
                await asyncio.sleep(.02)
            self.assertTrue(active)
            request_id = next(iter(active))
            directory = root / 'flow' / request_id
            data = json.loads((directory / 'request.json').read_text(encoding='utf-8'))
            self.assertEqual(1, data['frames'])
            self.assertEqual(previous, data['previous'])
            self.assertEqual(window.current, (directory / '0.jpg').read_bytes())
            self.assertFalse((directory / '1.jpg').exists())
            (directory / 'answer.json').write_text(json.dumps(dict(id=request_id, result=dict(hit=True))))
            result, boxes = await task
            self.assertTrue(result['hit'])
            self.assertEqual([], boxes)
            self.assertFalse(active)
            self.assertFalse(directory.exists())


class VisualTasksTest(unittest.TestCase):
    def setUp(self):
        self.frame = np.zeros((100, 120, 3), dtype=np.uint8)
        self.labels = {'0': '__background__', '1': 'person'}

    def test_classification_filters_top_label_and_confidence_without_drawing_a_fake_box(self):
        step = dict(annotationType='image_classification', classes=[1], confidence=.75, modelName='demo')
        network = SimpleNamespace(predict=lambda **kwargs: [SimpleNamespace(
            probs=SimpleNamespace(top1=1, top1conf=np.float32(.75)))])
        results = infer(dict(network=network), self.frame, step, self.labels)
        self.assertEqual([dict(classId=1, confidence=.75)], results)
        self.assertEqual('person', small_result(step, self.labels, results)['reason'])
        for override in (dict(confidence=.76), dict(classes=[0])):
            self.assertEqual([], infer(dict(network=network), self.frame, dict(step, **override), self.labels))
        with tempfile.TemporaryDirectory() as folder:
            save_event_images(folder, self.frame, results)
            self.assertNotEqual((Path(folder) / 'original.jpg').read_bytes(), (Path(folder) / 'annotated.jpg').read_bytes())

    def test_semantic_pixel_mean_and_area_background_excluded_unless_explicit(self):
        classes = np.zeros(self.frame.shape[:2], dtype=np.int32)
        classes[:10, :] = 1
        scores = np.full_like(classes, .875, dtype=np.float32)
        step = dict(annotationType='semantic_segmentation', classes=[], confidence=.87, minAreaRatio=.1, modelName='demo')
        results = semantic_regions(step, self.labels, classes, scores)
        self.assertEqual([1], [d['classId'] for d in results])
        self.assertEqual(.1, results[0]['areaRatio'])
        self.assertIn('10.00%', small_result(step, self.labels, results)['reason'])
        self.assertEqual([], semantic_regions(dict(step, minAreaRatio=.11), self.labels, classes, scores))
        self.assertEqual([], semantic_regions(dict(step, confidence=.88), self.labels, classes, scores))
        self.assertEqual(0, semantic_regions(dict(step, classes=[0]), self.labels, classes, scores)[0]['classId'])
        with tempfile.TemporaryDirectory() as folder:
            save_event_images(folder, self.frame, results)
            self.assertTrue((Path(folder) / 'annotated.jpg').exists())

    def test_instance_mask_coverage_is_not_the_bounding_rectangle(self):
        step = dict(annotationType='instance_segmentation', confidence=.6, minAreaRatio=.02, classes=[1])
        mask = np.zeros(self.frame.shape[:2])
        mask[30:31, :] = 1.
        mask[:, 30:31] = 1.
        tensor = SimpleNamespace(cpu=lambda: SimpleNamespace(numpy=lambda: mask))
        result = SimpleNamespace(boxes=[SimpleNamespace(cls=np.array(1), conf=np.array(.8))],
                                 masks=SimpleNamespace(data=[tensor]))
        network = SimpleNamespace(predict=lambda **kwargs: [result])
        self.assertEqual([], infer(dict(network=network), self.frame, step, self.labels))
        step['minAreaRatio'] = .01
        hits = infer(dict(network=network), self.frame, step, self.labels)
        self.assertAlmostEqual(219 / 12000, hits[0]['areaRatio'])
        self.assertNotIn('box', hits[0])

    def test_rejects_a_wrong_model_before_any_frame_is_used(self):
        wrong = SimpleNamespace(task='classify', names={0: 'object'})
        with patch.dict(sys.modules, {'ultralytics': SimpleNamespace(YOLO=lambda *a, **kw: wrong)}):
            with self.assertRaisesRegex(RuntimeError, 'TASK_MISMATCH'):
                load_weight(dict(labels=self.labels), Path('-999.pt'))
            wrong.task = 'detect'
            with self.assertRaisesRegex(RuntimeError, 'CLASS_CONTRACT_MISMATCH'):
                load_weight(dict(labels=self.labels), Path('-999.pt'))
