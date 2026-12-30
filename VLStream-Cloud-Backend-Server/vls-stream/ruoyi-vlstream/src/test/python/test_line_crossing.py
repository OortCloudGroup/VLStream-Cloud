"""Regression cases use detection boxes and a real SQLite journal, without camera hardware."""
import asyncio
import importlib.util
import json
import sqlite3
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
ZONE = dict(id='b5e93d7a-826a-480d-9b06-ee34381f1101', name='入口', classId=0,
            points=[dict(x=x, y=y) for x, y in ((.2, .5), (.8, .5), (.8, .8), (.2, .8))],
            inertia=2, loiteringTime=0, alerts=True)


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


class ZoneCounterTest(unittest.TestCase):
    def test_line_and_independent_zones_share_the_same_observations(self):
        vehicle_zone = dict(ZONE, id='parking', classId=1, alerts=False)
        counter = LineCounter(dict(RULE, zones=[ZONE, dict(ZONE, id='second'), vehicle_zone]))
        frames = [[box(400, y), box(400, y, 1), box(700, y)] for y in (440, 465, 495, 525, 555)]
        events = walk(counter, frames)
        self.assertCountEqual([None, None, ZONE['id'], ZONE['id'], 'second', 'second', 'parking'],
                              [event.get('zoneId') for event in events])
        self.assertTrue(all(event['direction'] == 'IN' for event in events))
        self.assertEqual({ZONE['id'], 'second'}, set(counter.zone_alerts))
        for zone_id, detections in counter.zone_alerts.items():
            self.assertEqual([dict(item, zoneId=zone_id, zoneName='入口') for item in (frames[-1][0], frames[-1][2])],
                             detections)
        self.assertEqual([], walk(counter, [[box(400, 550)]], start=100500))
        self.assertFalse(counter.zone_alerts)

    def test_concave_polygon_uses_feet_including_boundary_and_excludes_notch(self):
        polygon = [(0, .1), (1, .1), (1, .9), (.6, .9), (.6, .5), (.4, .5), (.4, .9), (0, .9)]
        rule = dict(ZONE, points=[dict(x=x, y=y) for x, y in polygon], inertia=1)
        for x, y, expected in [(500, 530, False), (400, 530, True), (600, 500, True), (490, 500, True),
                               (700, 700, True), (500, 495, True), (250, 930, False)]:
            with self.subTest(x=x, y=y):
                counter = LineCounter(dict(classId=0, zones=[rule]))
                self.assertEqual(expected, bool(walk(counter, [[box(x, y)]])))

    def test_dwell_consecutive_frames_and_loss(self):
        counter = LineCounter(dict(classId=0, zones=[dict(ZONE, loiteringTime=1, inertia=3)]))
        inside, outside = [box(450, 510)], [box(450, 490)]
        frames = [inside, inside, [], inside, inside, inside, inside, inside, outside, inside,
                  outside, [], outside, outside, outside]
        events = walk(counter, frames, step=250)
        self.assertEqual([('IN', 101750), ('OUT', 103500)], [(e['direction'], e['detectedAt']) for e in events])
        self.assertEqual([], walk(counter, [inside, inside, inside, outside, inside], start=103750, step=250))
        self.assertEqual([], walk(counter, [outside] * 4, start=105000, generation=2))

    def test_confirmation_resets_on_miss_and_reconnect_without_false_exit(self):
        counter = LineCounter(dict(classId=0, zones=[ZONE]))
        inside, outside = [box(450, 510)], [box(450, 490)]
        self.assertEqual([], walk(counter, [inside, [], inside]))
        self.assertEqual(['IN'], [e['direction'] for e in walk(counter, [inside, outside, [], outside], start=100300)])
        self.assertEqual([], walk(counter, [outside, outside], start=100700, generation=2))
        self.assertEqual(['IN'], [e['direction'] for e in walk(counter, [inside] * 3, start=100900, generation=2)])
        self.assertEqual([], walk(counter, [outside] * 3, start=102000, generation=2))


class CampusTest(unittest.TestCase):
    def counter(self, mode, **options):
        rule = dict(ZONE, campusMode=mode, loiteringTime=1, **options)
        return LineCounter(dict(classId=0, keepAlerts=False, zones=[rule]))

    def test_crowd_counts_only_simultaneous_visible_people(self):
        counter = self.counter('crowd', minPeople=2)
        crowd = [box(400, 600), box(530, 600)]
        walk(counter, [crowd]*8 + [crowd[:1]] + [crowd]*10)
        self.assertFalse(counter.zone_alerts)
        walk(counter, [crowd], start=101900)
        self.assertEqual(2, len(counter.zone_alerts[ZONE['id']]))
        walk(counter, [crowd], start=102000)
        self.assertFalse(counter.zone_alerts)

    def test_absence_requires_continuous_frames_and_never_makes_person_boxes(self):
        counter = self.counter('absence')
        walk(counter, [[]]*10)
        walk(counter, [[]]*8, start=102000)
        self.assertFalse(counter.zone_alerts)
        walk(counter, [[]]*10, start=102800, generation=2)
        self.assertFalse(counter.zone_alerts)
        walk(counter, [[box(500, 550)]] + [[]]*11, start=103800, generation=2)
        observation = counter.zone_alerts[ZONE['id']][0]
        self.assertNotIn('confidence', observation)
        self.assertNotIn('box', observation)
        self.assertEqual(1000, observation['durationMs'])

    def test_moving_vehicle_is_not_parked_and_miss_breaks_dwell(self):
        counter = self.counter('stationary')
        walk(counter, [[box(x, 600)] for x in range(300, 600, 15)])
        self.assertFalse(counter.zone_alerts)
        stopped = [box(600, 600)]
        walk(counter, [stopped]*8 + [[]] + [stopped]*10, start=102000)
        self.assertFalse(counter.zone_alerts)
        walk(counter, [stopped], start=103900)
        self.assertIn(ZONE['id'], counter.zone_alerts)

    def test_track_has_normalized_observed_points_and_single_trigger(self):
        counter = self.counter('track')
        walk(counter, [[box(x, 600)] for x in range(300, 411, 20)], step=200)
        detection = counter.zone_alerts[ZONE['id']][0]
        self.assertEqual(1000, detection['durationMs'])
        path = detection['trajectory']
        self.assertEqual([100000, .3, .6], path[0])
        self.assertEqual([101000, .4, .6], path[-1])
        walk(counter, [[box(420, 600)]], start=101200)
        self.assertFalse(counter.zone_alerts)

    def test_hours_cross_midnight_and_start_while_already_inside(self):
        counter = self.counter('hours', startTime='22:00', endTime='06:00')
        start = 14 * 3600 * 1000
        person = [box(500, 600)]
        walk(counter, [person]*20, start=start-1000)
        self.assertFalse(counter.zone_alerts)
        walk(counter, [person], start=start+1000)
        self.assertIn(ZONE['id'], counter.zone_alerts)
        walk(counter, [person]*20, start=22*3600*1000)
        self.assertFalse(counter.zone_alerts)

    def test_vertical_motion_not_merely_standing_near_a_fence(self):
        counter = self.counter('climb')
        walk(counter, [[box(500, 650)]]*11)
        self.assertFalse(counter.zone_alerts)
        walk(counter, [[box(500, y)] for y in (630, 610, 590)], start=101100)
        self.assertIn(ZONE['id'], counter.zone_alerts)

    def test_property_change_ignores_people_lighting_and_resets_reference_on_restart(self):
        import numpy as np
        counter = self.counter('change')
        plain = np.zeros((100, 100, 3), dtype=np.uint8)
        changed = plain.copy()
        changed[50:80, 20:50] = 200
        for i in range(34):
            frame = plain if i < 2 else plain + 60 if i < 13 else changed
            blocked = [dict(classId=0, box=(25, 30, 40, 90))] if 13 <= i < 23 else []
            counter.observe(blocked, 100*i, 100, 100, 1, frame)
            self.assertEqual(i == 33, bool(counter.zone_alerts))
        for i in range(15):
            counter.observe([], 3400+100*i, 100, 100, 2, changed)
            self.assertFalse(counter.zone_alerts)


class PassageOutboxTest(unittest.TestCase):
    def test_eight_zones_with_300_targets_drain_in_bounded_replayable_batches(self):
        zones = [dict(ZONE, id=f'b5e93d7a-826a-480d-9b06-ee34381f110{i}', inertia=1) for i in range(8)]
        counter = LineCounter(dict(RULE, zones=zones))
        detections = [box(250 + i % 30 * 15, 530 + i // 30 * 15) for i in range(300)]
        entries = counter.observe(detections, 100000, 1000, 1000, 1)
        self.assertEqual(2400, len(entries))
        self.assertEqual([300] * 8, [len(group) for group in counter.zone_alerts.values()])
        with tempfile.TemporaryDirectory() as temp:
            outbox = PassageOutbox(temp)
            try:
                outbox.observe('north', 0, 100000, entries, zones)
            finally:
                outbox.close()
            sequences = []
            while True:
                batch = PassageOutbox.read(temp)
                records = batch['passages'] + batch['passageCoverage']
                if not records:
                    break
                self.assertLessEqual(len(records), 128)
                self.assertEqual(batch, PassageOutbox.read(temp))
                current = sorted(item['seq'] for item in records)
                self.assertEqual(len(sequences) + 1, current[0])
                sequences.extend(current)
                PassageOutbox.acknowledge(temp, current[-1])
            self.assertEqual(list(range(1, 2410)), sequences)

    def test_zone_coverage_and_legacy_recovery(self):
        with tempfile.TemporaryDirectory() as temp:
            legacy = sqlite3.connect(Path(temp) / PassageOutbox.filename)
            try:
                legacy.execute('CREATE TABLE passage(seq INTEGER PRIMARY KEY AUTOINCREMENT, binding TEXT, '
                               'class_id INTEGER, observed_at INTEGER, direction TEXT)')
                legacy.execute("INSERT INTO passage(binding,class_id,observed_at,direction) VALUES('old',0,1,'OUT')")
                legacy.commit()
            finally:
                legacy.close()
            old = PassageOutbox.read(temp)['passages'][0]
            self.assertNotIn('zoneId', old)
            zones = [ZONE, dict(ZONE, id='parking', classId=1)]
            outbox = PassageOutbox(temp)
            try:
                outbox.observe('north', 0, 100000, [], zones)
                outbox.observe('north', 0, 100100, [dict(detectedAt=100100, zoneId='parking', direction='IN')], zones)
                outbox.observe('south', None, 100200, [], zones)
            finally:
                outbox.close()
            report = PassageOutbox.read(temp)
            self.assertEqual([old, dict(seq=5, bindingId='north', zoneId='parking', classId=1,
                                        direction='IN', detectedAt=100100)], report['passages'])
            self.assertEqual([None, ZONE['id'], 'parking', ZONE['id'], 'parking'],
                             [item.get('zoneId') for item in report['passageCoverage']])
            self.assertEqual([0, 0, 1, 0, 1], [item['classId'] for item in report['passageCoverage']])
            PassageOutbox.acknowledge(temp, 7)
            self.assertEqual({'passages': [], 'passageCoverage': []}, PassageOutbox.read(temp))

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
    def test_zone_evidence_remains_downloadable_for_large_label_catalogs(self):
        runner = self.load_runner()
        labels = {str(i): 'X' * 99 for i in range(9700)}
        labels['0'] = 'person'
        entries = [dict(box(450, 540), zoneId=ZONE['id'], zoneName='门' * 32, confidence=.9) for _ in range(300)]
        event = dict(detections=entries, labels=labels)
        runner.bound_event_labels(event)
        self.assertEqual({'0': 'person'}, event['labels'])
        self.assertEqual(300, len(event['detections']))
        self.assertEqual('门' * 32, event['detections'][-1]['zoneName'])
        self.assertLess(len(json.dumps(event).encode()), 1024 * 1024 - 4096)
        with self.assertRaisesRegex(RuntimeError, 'EVIDENCE_BACKLOG_LIMIT'):
            runner.check_event_capacity(dict(events=[{}] * 200), [])

    def test_counting_binding_uses_real_runner_loop(self):
        for keep_alerts in (False, True):
            with self.subTest(keep_alerts=keep_alerts), tempfile.TemporaryDirectory() as temp:
                asyncio.run(self.run_inference(Path(temp), keep_alerts))

    def test_slow_review_never_pauses_tracking_or_runs_on_ordinary_frames(self):
        for zones in (None, [ZONE]):
            with self.subTest(zones=bool(zones)), tempfile.TemporaryDirectory() as temp:
                reviews = []
                _, batch = asyncio.run(self.run_inference(Path(temp), False, zones=zones, reviews=reviews))
                self.assertEqual(['IN', 'OUT'], [item['direction'] for item in batch['passages']])
                if zones:
                    self.assertEqual([ZONE['id']], [entry['trigger']['zoneId'] for entry in reviews])
                    self.assertIn('入区', reviews[0]['reason'])
                else:
                    self.assertEqual(['IN', 'OUT'], [entry['trigger']['direction'] for entry in reviews])
                self.assertTrue(all(entry['hit'] for entry in reviews))

    def test_zones_without_a_line_use_real_runner_and_event_manifest(self):
        zones = [ZONE, dict(ZONE, id='second'), dict(ZONE, id='parking', classId=1, inertia=1, alerts=False)]
        with tempfile.TemporaryDirectory() as temp:
            asyncio.run(self.run_inference(Path(temp), False, zones=zones))

    def load_runner(self):
        sys.path.insert(0, str(RESOURCES / 'training'))
        self.addCleanup(sys.path.remove, str(RESOURCES / 'training'))
        spec = importlib.util.spec_from_file_location('continuous_test_runner', RESOURCES / 'clouddevice/cloud_ai_runner.py')
        runner = importlib.util.module_from_spec(spec)
        # Linux flock and CUDA are host integrations. This test exercises the inference loop on a synthetic source.
        locks = {} if importlib.util.find_spec('fcntl') else {'fcntl': MagicMock()}
        with patch.dict(sys.modules, locks):
            spec.loader.exec_module(runner)
        return runner

    def test_per_zone_intervals_do_not_suppress_other_zones_or_double_report(self):
        runner = self.load_runner()
        intervals = runner.ReportIntervals()
        rule = dict(modelId='model', reportInterval=10, lineCrossing=dict(keepAlerts=True), classes=[])
        person = box(500, 500)
        vehicle = box(600, 550, 1)
        first = dict(person, zoneId='first', zoneName='Front')
        second = dict(person, zoneId='second', zoneName='Back')

        def batches(at, entries):
            return list(runner.alert_batches(intervals, 'cam', rule, [person, vehicle], entries, at))
        self.assertEqual([[first], [vehicle]], batches(100000, {'first': [first]}))
        self.assertEqual([[second]], batches(101000, {'first': [first], 'second': [second]}))
        self.assertEqual([], batches(102000, {'first': [first], 'second': [second]}))
        self.assertEqual([[first], [vehicle]], batches(110000, {'first': [first], 'second': [second]}))

    async def run_inference(self, root, keep_alerts, started_at=100000, zones=None, reviews=None):
        import numpy as np
        import itertools
        import scipy.optimize  # Load native extensions before temporarily substituting CUDA modules.
        from contextlib import nullcontext
        runner = self.load_runner()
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
                if source.y == 555 and (keep_alerts or zones):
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
            self.assertEqual([0] if zones else [1], [d['classId'] for d in eligible])
            for name in ('annotated.jpg', 'original.jpg'):
                (directory / name).write_bytes(b'test image')

        (root / 'models').mkdir()
        weights = root / 'models/1.pt'
        weights.write_bytes(b'test weights')
        model = dict(modelId='1', name='detector', sha256=runner.digest(weights), labels={'0': 'person', '1': 'vehicle'})
        rule = dict(model, bindingId='north', cameraKey='cam', confidence=.5, classes=[1], reportInterval=30,
                    sampleFps=2, preSeconds=0, postSeconds=0, lineCrossing=dict(RULE, keepAlerts=keep_alerts))
        if zones:
            rule['lineCrossing'] = dict(classId=0, zones=zones, keepAlerts=keep_alerts)
        config = dict(models=[model], cameras=[dict(grantId='cam', name='North test door')], rules=[rule],
                      preSeconds=0, postSeconds=0, executionScope='local:single')
        if reviews is not None:
            rule = dict(bindingId='north', cameraKey='cam', revision=2, name='threshold review', sampleFps=1,
                        preSeconds=0, postSeconds=0, lineCrossing=rule['lineCrossing'], steps=[
                            dict(kind='SMALL', modelId='1', modelName='detector', confidence=.5, classes=[], alert=False),
                            dict(kind='JEV', providerId='2', when='HIT', alert=True, reportInterval=30)])

            async def slow_review(root, requests, window, flow, index, step, previous, halted):
                reviews.append(previous[0])
                # The second crossing occurs before the first review completes.
                await asyncio.Event().wait()

            runner.ask = slow_review
            config['rules'] = [rule]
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
        self.assertEqual([[0, 1] if keep_alerts or (zones and reviews is None) else [0]] * len(ys), used_classes)
        with patch.object(runner, 'confirmed_exit', return_value=nullcontext()):
            batch = runner.status(root)
        manifest = runner.manifest(root)['events']
        if reviews is not None:
            self.assertFalse(manifest)
            return config, batch
        if zones:
            reports = [runner.read_json(root / 'events' / event['id'] / 'event.json') for event in manifest]
            self.assertEqual([(ZONE['id'], '入口'), ('second', '入口')],
                             [(d['zoneId'], d['zoneName']) for report in reports for d in report['detections']])
            self.assertEqual([(ZONE['id'], 'IN'), ('second', 'IN'), ('parking', 'IN'),
                              (ZONE['id'], 'OUT'), ('second', 'OUT')],
                             [(item['zoneId'], item['direction']) for item in batch['passages']])
            self.assertEqual([zone['id'] for zone in zones], [item['zoneId'] for item in batch['passageCoverage']])
            return config, batch
        self.assertEqual(1 if keep_alerts else 0, len(manifest))
        self.assertEqual(['IN', 'OUT'], [item['direction'] for item in batch['passages']])
        self.assertEqual(['north'], [item['bindingId'] for item in batch['passageCoverage']])
        return config, batch


if __name__ == '__main__':
    unittest.main()
