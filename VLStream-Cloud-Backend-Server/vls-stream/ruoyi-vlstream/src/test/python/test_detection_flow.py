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
from detection_flow import (SampleLog, passage_result, ask, execute_steps, FlowWindow, small_result,
                            tracking_members, transition_batches, combine)
from line_crossing import LineCounter, PassageOutbox
from flow_inference import infer, load_weight, semantic_regions


class ChainTest(unittest.IsolatedAsyncioTestCase):
    def test_per_model_tracking_preserves_counts_and_groups_simultaneous_triggers(self):
        for active in ((1,), (0, 1)):
            with self.subTest(active=active), tempfile.TemporaryDirectory() as directory:
                models = [dict(modelName=str(i), modelId=str(i), kind='SMALL',
                               lineCrossing=dict(ax=.2, ay=.5, bx=.8, by=.5, positiveIn=True, classId=i))
                          for i in range(2)]
                node = dict(models=models, kind='SMALL')
                tracked = tracking_members(dict(bindingId='B', steps=[node]))
                counters = {i: LineCounter(line) for i, (_, line, _) in tracked.items()}
                batches = []
                root = Path(directory)
                journal = PassageOutbox(root)
                try:
                    for frame, y in enumerate([410, 430, 470, 510, 550, 570]):
                        transitions = {}
                        for i, (_, geometry, key) in tracked.items():
                            at = 100000 + frame * 100
                            boxes = [dict(box=[400, y-140, 470, y], classId=i, confidence=.95)] if i in active else []
                            entries = counters[i].observe(boxes, at, 1000, 1000, 1)
                            journal.observe(key, geometry['classId'], at, entries)
                            transitions[i] = list(counters[i].triggers())
                        batches.extend(transition_batches(transitions))
                finally:
                    journal.close()
                self.assertEqual(1, len(batches))
                _, observations = batches[0]
                self.assertEqual(list(active), list(observations))
                results = [passage_result(m, {str(i): 'target'}, observations[i], g) if i in observations
                           else small_result(m, {}, []) for i, (m, g, _) in tracked.items()]
                self.assertEqual(active[0], combine(node, results)['modelIndex'])
                self.assertTrue(combine(node, results)['hit'])
                self.assertEqual(len(active) == 2, combine(dict(node, match='ALL'), results)['hit'])
                output = PassageOutbox.read(root)
                self.assertEqual(['0', '1'], [r['modelId'] for r in output['passageCoverage']])
                self.assertEqual([('B', str(i), 'IN') for i in active],
                                 [(r['bindingId'], r['modelId'], r['direction']) for r in output['passages']])

    async def test_siblings_share_previous_trace_and_alert_only_once(self):
        nodes = [dict(kind='SMALL', modelName=n) for n in ['one', 'two']]
        visits, alerts = [], []

        async def evaluate(index, model, previous):
            visits.append((model['modelIndex'], len(previous)))
            return dict(kind='SMALL', hit=model['modelIndex'] == 1, reason='ok'), [model['modelName']]

        async def report(index, model, trace, boxes):
            alerts.append((model['modelName'], boxes, len(trace)))

        for mode in ('ANY', 'ALL'):
            rule = dict(steps=[dict(kind='SMALL', models=nodes, match=mode, alert=True)])
            trace = await execute_steps(rule, evaluate, report, lambda: False)
            self.assertEqual(mode == 'ANY', trace[0]['hit'])
            self.assertEqual(2, len(trace[0]['results']))
        self.assertEqual([(0, 0), (1, 0)] * 2, visits)
        self.assertEqual([('two', ['two'], 1)], alerts)

    def test_feedback_per_second_but_only_one_preview_per_camera_slot(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            log = SampleLog(root)
            rule = dict(bindingId='B', revision=4, cameraKey='cam')
            with patch('detection_flow.time.time', return_value=10.2):
                for at in [9000, 9200, 10000, 11000, 12000]:
                    frame = SimpleNamespace(at=at, frame=np.zeros((224, 128, 3), dtype=np.uint8))
                    for i in range(2):
                        hit = at == (9200 if i else 9000)
                        log.record(rule, 0, dict(modelIndex=i), frame, dict(hit=hit,
                                   reason='yes' if hit else 'no'), 10192, 1, 'FRAME')
            self.assertTrue(log.flush(final=True))
            items = json.loads((root / 'samples.json').read_text(encoding='utf-8'))
            self.assertEqual(8, len(items))
            self.assertEqual(2, sum(1 for row in items if row['preview']))
            self.assertEqual([9000, 9200], items[0]['timestamps'])
            self.assertEqual(2, items[0]['frames'])
            self.assertEqual('yes', items[0]['feedback'])
            self.assertEqual(9000, items[0]['feedbackAt'])
            self.assertEqual(9000, items[1]['capturedAt'])
            self.assertEqual(9200, items[1]['feedbackAt'])
            self.assertEqual('yes', items[1]['feedback'])
            self.assertEqual(1, items[1]['hits'])
            self.assertFalse(items[1]['preview'])
            (root / 'sample-ack.json').write_text(json.dumps(dict(seq=log.seq)))
            self.assertFalse(log.flush(final=True))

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
