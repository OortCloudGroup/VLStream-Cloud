"""Regression cases use detection boxes and a real SQLite journal, without camera hardware."""
import asyncio
import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import MagicMock, patch

RESOURCES = Path(__file__).resolve().parents[2] / 'main' / 'resources'
sys.path.insert(0, str(RESOURCES / 'cloudai'))
from line_crossing import LineCounter, PassageOutbox


RULE = dict(ax=.2, ay=.5, bx=.8, by=.5, classId=0, positiveIn=True, keepAlerts=False)


def box(x, y, category=0):
    return dict(box=[x - 35, y - 140, x + 35, y], classId=category)


def walk(counter, frames, start=100000, step=100, generation=1):
    passages = []
    for index, detections in enumerate(frames):
        passages.extend(counter.observe(detections, start + index * step, 1000, 1000, generation))
    return passages


class LineCounterTest(unittest.TestCase):
    def test_in_out_in_counted_with_crossing_time(self):
        ys = [410, 430, 470, 510, 550, 570, 550, 520, 480, 450, 430, 460, 490, 520, 550]
        passages = walk(LineCounter(RULE), [[box(450, y)] for y in ys])
        self.assertEqual([('IN', 100275), ('OUT', 100750), ('IN', 101233)],
                         [(item['direction'], item['detectedAt']) for item in passages])

    def test_side_confirmation_hesitation_and_endpoint(self):
        for x, ys in [(450, [450, 460, 495, 505, 490, 507, 460, 450]),
                      (450, [500, 505, 520, 560, 580]), (850, [430, 450, 490, 520, 560])]:
            with self.subTest(x=x, ys=ys):
                self.assertEqual([], walk(LineCounter(RULE), [[box(x, y)] for y in ys]))

    def test_curved_path_around_endpoint(self):
        points = [(760, 450), (780, 450), (805, 470), (830, 490), (830, 510), (810, 525), (780, 535)]
        self.assertEqual([], walk(LineCounter(RULE), [[box(x, y)] for x, y in points]))
        along_line = [(760, 460), (760, 480), (765, 500), (790, 500), (810, 500), (810, 520), (810, 540)]
        self.assertEqual([], walk(LineCounter(RULE), [[box(x, y)] for x, y in along_line]))

    def test_parallel_and_opposing_people_independent_of_box_order(self):
        frames = []
        for i, y in enumerate([440, 460, 480, 500, 520, 540, 560]):
            people = [box(410, y), box(490, y), box(495, 1000 - y), box(550, y, category=1)]
            frames.append(people if i % 2 else list(reversed(people)))
        self.assertCountEqual(['IN', 'IN', 'OUT'], [e['direction'] for e in walk(LineCounter(RULE), frames)])

    def test_oblique_line_reversed_orientation_and_other_class(self):
        rule = dict(RULE, ax=.2, ay=.2, bx=.8, by=.8, positiveIn=False, classId=4)
        route = [[box(500, y, 4), box(530, y, 0)] for y in (430, 450, 480, 515, 535, 555)]
        self.assertEqual(['OUT'], [e['direction'] for e in walk(LineCounter(rule), route)])

    def test_sparse_data_and_reconnect_cannot_create_passages(self):
        before = [[box(450, y)] for y in (450, 470, 490)]
        after = [[box(450, y)] for y in (510, 530, 550)]
        for at, generation in [(102000, 1), (100300, 2)]:
            counter = LineCounter(RULE)
            self.assertEqual([], walk(counter, before))
            self.assertEqual([], walk(counter, after, start=at, generation=generation))
        counter = LineCounter(RULE)
        walk(counter, before)
        self.assertEqual([], counter.observe([box(450, 550)], 100200, 1000, 1000, 1))
        self.assertEqual([], counter.observe([box(450, 550)], 100200, 1000, 1000, 1))

    def test_short_missed_detection_can_bridge_crossing(self):
        frames = [[box(450, 420)], [box(450, 450)], [box(450, 475)], [], [box(450, 525)], [box(450, 550)]]
        self.assertEqual(['IN'], [e['direction'] for e in walk(LineCounter(RULE), frames)])


class PassageOutboxTest(unittest.TestCase):
    def test_zero_coverage_and_retry_then_restart(self):
        with tempfile.TemporaryDirectory() as temp:
            self.assertEqual({'passages': [], 'passageCoverage': []}, PassageOutbox.read(temp))
            outbox = PassageOutbox(temp)
            try:
                outbox.observe('north', 0, 100000, [])
                outbox.observe('north', 0, 100100, [])
                outbox.observe('north', 0, 100200, [dict(detectedAt=100150, direction='IN')])
                outbox.observe('south', 3, 100210, [])
                first = PassageOutbox.read(temp)
                self.assertEqual([100000, 100210], [r['detectedAt'] for r in first['passageCoverage']])
                self.assertEqual([dict(seq=2, bindingId='north', classId=0, detectedAt=100150, direction='IN')],
                                 first['passages'])
                self.assertEqual(first, PassageOutbox.read(temp))
            finally:
                outbox.close()
            self.assertEqual(first, PassageOutbox.read(temp))
            PassageOutbox.acknowledge(temp, 3)
            PassageOutbox.acknowledge(temp, 3)
            with self.assertRaisesRegex(ValueError, 'INVALID_PASSAGE_ACK'):
                PassageOutbox.acknowledge(temp, 4)
            outbox = PassageOutbox(temp)
            try:
                outbox.observe('north', 0, 220000, [])
                self.assertEqual([4], [r['seq'] for r in PassageOutbox.read(temp)['passageCoverage']])
            finally:
                outbox.close()

    def test_bounded_batch_and_backlog_retains_last_confirmed_frame(self):
        with tempfile.TemporaryDirectory() as temp:
            outbox = PassageOutbox(temp)
            outbox.backlog_limit = 201
            try:
                outbox.observe('north', 0, 100000, [])
                crossings = [dict(detectedAt=100200, direction='OUT') for _ in range(200)]
                with self.assertRaisesRegex(RuntimeError, 'PASSAGE_BACKLOG_LIMIT'):
                    outbox.observe('north', 0, 100200, crossings)
                batch = PassageOutbox.read(temp)
                self.assertEqual(127, len(batch['passages']))
                with self.assertRaisesRegex(ValueError, 'INVALID_PASSAGE_ACK'):
                    PassageOutbox.acknowledge(temp, 129)
                PassageOutbox.acknowledge(temp, 128)
                batch = PassageOutbox.read(temp)
                self.assertEqual(73, len(batch['passages']))
                self.assertEqual(201, batch['passages'][-1]['seq'])
            finally:
                outbox.close()


class InferenceLoopTest(unittest.TestCase):
    def test_counting_binding_uses_real_runner_loop(self):
        for keep_alerts in (False, True):
            with self.subTest(keep_alerts=keep_alerts), tempfile.TemporaryDirectory() as temp:
                asyncio.run(self.run_inference(Path(temp), keep_alerts))

    async def run_inference(self, root, keep_alerts, started_at=100000):
        import numpy as np
        import itertools
        import scipy.optimize  # Load native extensions before temporarily substituting CUDA modules.
        from contextlib import nullcontext
        sys.path.insert(0, str(RESOURCES / 'training'))
        self.addCleanup(sys.path.remove, str(RESOURCES / 'training'))
        spec = importlib.util.spec_from_file_location('continuous_test_runner', RESOURCES / 'clouddevice/cloud_ai_runner.py')
        runner = importlib.util.module_from_spec(spec)
        # Linux flock and CUDA are host integrations. This test exercises the inference loop on a synthetic source.
        locks = {} if importlib.util.find_spec('fcntl') else {'fcntl': MagicMock()}
        with patch.dict(sys.modules, locks):
            spec.loader.exec_module(runner)
        used_classes = []
        processed = asyncio.Event()
        loop = asyncio.get_running_loop()

        class Detector:
            task, names = 'detect', {0: 'person', 1: 'vehicle'}

            def __init__(self, path, task):
                pass

            def to(self, target):
                pass

            def predict(self, source, classes, **kwargs):
                used_classes.append(classes)
                detections = [box(450, source.y)]
                if source.y == 555 and keep_alerts:
                    detections.append(box(550, 600, 1))
                boxes = [SimpleNamespace(cls=np.array(d['classId']), conf=np.array(.9),
                                         xyxy=np.array([d['box']])) for d in detections]
                loop.call_soon_threadsafe(processed.set)
                return [SimpleNamespace(boxes=boxes)]

        # One new source frame per inference. The actual runner must transfer classifications,
        # keep alert categories separate, apply the line and write its durable outbox.
        ys = (420, 440, 465, 490, 515, 540, 555, 535, 510, 485, 460, 440)

        async def push_frames(root, original, history, detail, stop):
            for y in ys:
                history.latest = (runner.now(), SimpleNamespace(shape=(1000, 1000, 3), y=y))
                detail['frameGeneration'] = 1
                await processed.wait()
                processed.clear()
            (root / 'cancel.json').touch()
            await stop.wait()

        def save_images(directory, frame, eligible):
            self.assertEqual([1], [d['classId'] for d in eligible])
            for name in ('annotated.jpg', 'original.jpg'):
                (directory / name).write_bytes(b'test image')

        (root / 'models').mkdir()
        weights = root / 'models/1.pt'
        weights.write_bytes(b'test weights')
        model = dict(modelId='1', name='detector', sha256=runner.digest(weights), labels={'0': 'person', '1': 'vehicle'})
        rule = dict(model, bindingId='north', cameraKey='cam', confidence=.5, classes=[1], reportInterval=30,
                    sampleFps=2, preSeconds=0, postSeconds=0, lineCrossing=dict(RULE, keepAlerts=keep_alerts))
        config = dict(models=[model], cameras=[dict(grantId='cam', name='North test door')], rules=[rule],
                      preSeconds=0, postSeconds=0, executionScope='local:single')
        fake_modules = {'torch': SimpleNamespace(cuda=SimpleNamespace(is_available=lambda: True, device_count=lambda: 1)),
                        'ultralytics': SimpleNamespace(__version__='8.3.240', YOLO=Detector)}
        ticks = itertools.count(started_at, 25)
        # Use the real reader/writer and acknowledge records after the run terminated.
        with patch.dict(sys.modules, fake_modules), patch.object(runner, 'now', side_effect=lambda: next(ticks)), \
                patch.object(runner, 'source_loop', push_frames), patch.object(runner, 'prune_archived'), \
                patch.object(runner, 'save_event_images', save_images):
            outcome = await asyncio.wait_for(runner.detect(root, config, {}), 6)
            self.assertEqual('CANCELLED', outcome)
            runner.final_result(root, outcome, 'Synthetic source stopped')
        self.assertEqual([[0, 1] if keep_alerts else [0]] * len(ys), used_classes)
        self.assertEqual(1 if keep_alerts else 0, len(runner.manifest(root)['events']))
        with patch.object(runner, 'confirmed_exit', return_value=nullcontext()):
            batch = runner.status(root)
        self.assertEqual(['IN', 'OUT'], [item['direction'] for item in batch['passages']])
        self.assertEqual(['north'], [item['bindingId'] for item in batch['passageCoverage']])
        return config, batch


if __name__ == '__main__':
    unittest.main()
