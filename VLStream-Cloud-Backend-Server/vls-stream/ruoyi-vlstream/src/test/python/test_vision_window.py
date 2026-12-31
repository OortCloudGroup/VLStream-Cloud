"""Verify live continuity with synthetic pixels, never a camera URL."""
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import av
from PIL import Image

sys.path.insert(0, str(Path(__file__).resolve().parents[2] / 'main/resources/cloudai'))
from vision_window import Window, MAX_PENDING, archive, self_test


class VisionWindowTest(unittest.TestCase):
    def setUp(self):
        self.base = Path.cwd()
        self.temp = tempfile.TemporaryDirectory()
        os.chdir(self.temp.name)

    def tearDown(self):
        os.chdir(self.base)
        self.temp.cleanup()

    def test_image_and_video_round_trip_leaves_no_files(self):
        self_test()
        self.assertEqual([], list(Path.cwd().iterdir()))

    def test_missing_dependencies_and_failed_open_have_distinct_safe_codes(self):
        script = Path(__file__).resolve().parents[2] / 'main/resources/cloudai/vision_window.py'
        for options, expected in [(['-S'], 41), ([], 42)]:
            with self.subTest(expected=expected), subprocess.Popen(
                    [sys.executable, '-B', *options, str(script)], stdin=subprocess.PIPE,
                    stdout=subprocess.PIPE, stderr=subprocess.PIPE) as proc:
                try:
                    # Never contact a real camera. Keep the control pipe open like the Java worker.
                    source = {'type': 'RTSP', 'url': 'file:///private-test-address'}
                    proc.stdin.write((json.dumps({'source': source, 'maxIntervalMs': 7000}) + '\n').encode())
                    proc.stdin.flush()
                    self.assertEqual(expected, proc.wait(timeout=12))
                    self.assertNotIn(b'private-test-address', proc.stdout.read() + proc.stderr.read())
                finally:
                    if proc.poll() is None:
                        proc.kill()

    @staticmethod
    def push(window, start, seconds, interval_ms=None):
        for i in range(start * 12, (start + seconds) * 12):
            img = Image.new('RGB', (96, 64), (min(255, i // 2), 0, 0))
            before = window.sequence
            window.push(av.VideoFrame.from_image(img), i / 12)
            if interval_ms and window.sequence > before:
                window.feedback.put(interval_ms)

    def test_normal_reader_keeps_ordered_overlapping_silent_clips_and_one_second_samples(self):
        w = Window(True)
        self.push(w, 0, 17, interval_ms=2500)
        folders = sorted(Path('segments').iterdir())
        self.assertGreaterEqual(len(folders), 6)
        previous = None
        for folder in folders:
            self.assertTrue((folder / 'ready').is_file())
            with av.open(str(folder / 'window.mp4')) as media:
                self.assertEqual(len(media.streams.audio), 0)
                self.assertGreaterEqual(len(list(media.decode(video=0))), 16)
            samples = []
            for i in range(4):
                with Image.open(folder / f'{i}.jpg') as still:
                    samples.append(still.getpixel((0, 0))[0])
            if previous is not None:
                self.assertLessEqual(samples[0], previous)
            previous = samples[-1]
            for a,b in zip(samples, samples[1:]):
                self.assertTrue(3 <= b-a <= 9, samples)
        (folders[0] / 'window.mp4').rename('source.mp4')
        archive(-1)
        self.assertTrue(Path('ready').exists())
        self.assertTrue(Path('5.jpg').exists())

    def test_busy_reader_merges_footage_then_recovers_without_sleeping_after_decisions(self):
        w = Window(True)
        self.push(w, 0, 8)
        self.assertEqual(w.sequence, 1)  # First request in flight from t=3 to t=8.
        w.feedback.put(6250)
        self.push(w, 8, 2)
        self.assertEqual(w.sequence, 2)
        self.assertAlmostEqual(w.sent, 9.25, delta=0.2)
        with av.open('segments/000000000002/window.mp4') as clip:
            frames = list(clip.decode(video=0))
            self.assertLessEqual(len(frames), 24)
            self.assertGreaterEqual(frames[-1].time, 6.75)
            self.assertLessEqual(frames[0].to_image().getpixel((0, 0))[0], 17)
            self.assertGreaterEqual(frames[-1].to_image().getpixel((0, 0))[0], 52)
        w.feedback.put(1500)
        self.push(w, 10, 5, interval_ms=1500)
        self.assertGreaterEqual(w.sequence, 5)
        self.assertEqual(w.missed, 0)

    def test_one_second_target_can_expand_under_load_and_resume_without_losing_motion(self):
        w = Window(True)
        self.push(w, 0, 4)
        self.assertEqual(w.sequence, 1)
        for target_ms, start, seconds in [(1000, 4, 1), (5000, 5, 5), (1000, 10, 1)]:
            previous, sequence = w.sent, w.sequence
            w.feedback.put(target_ms)
            self.push(w, start, seconds)
            self.assertEqual(w.sequence, sequence + 1)
            self.assertAlmostEqual(w.sent - previous, seconds, delta=0.2)
            folder = Path('segments') / f'{w.sequence:012d}'
            self.assertEqual(len(list(folder.glob('*.jpg'))), 4)
            with Image.open(folder / '0.jpg') as first, Image.open(folder.parent / f'{sequence:012d}' / '3.jpg') as last:
                self.assertLessEqual(first.getpixel((0, 0))[0], last.getpixel((0, 0))[0])
        self.assertEqual(w.missed, 0)

    def test_model_saturation_keeps_ordered_long_windows_until_the_bound(self):
        w = Window(True)
        self.push(w, 0, 26)
        self.assertEqual(w.sequence, 4)
        self.assertEqual(w.missed, 0)
        previous = None
        for path in sorted(Path('segments').iterdir()):
            with Image.open(path / '0.jpg') as first, Image.open(path / '3.jpg') as last:
                if previous is not None:
                    self.assertLessEqual(first.getpixel((0, 0))[0], previous)
                previous = last.getpixel((0, 0))[0]

    def test_realtime_keeps_only_the_latest_pending_clip_without_mutating_the_claimed_one(self):
        w = Window(True, realtime=True)
        self.push(w, 0, 4)
        first, = Path('segments').iterdir()
        first.rename('in-use')
        active = Path('in-use/window.mp4').read_bytes()
        self.push(w, 4, 29)
        latest, = Path('segments').iterdir()
        self.assertGreater(w.sequence, MAX_PENDING)
        self.assertEqual(latest.name, f'{w.sequence:012d}')
        self.assertEqual(active, Path('in-use/window.mp4').read_bytes())
        self.assertFalse(Path('retired').exists())
        self.assertGreater(w.sent, 31)
        stats = json.loads((latest / 'frames.json').read_text())
        self.assertLessEqual(stats['spanMs'], 3500)
        with Image.open(latest / '3.jpg') as image:
            self.assertGreater(image.getpixel((0, 0))[0], 180)

    def test_backlog_is_bounded_and_never_overwrites_pending_evidence(self):
        w = Window(True)
        self.push(w, 0, 78)
        self.assertEqual(len(list(Path('segments').iterdir())), MAX_PENDING)
        self.assertGreater(int(Path('missed').read_text()), 0)
        self.assertTrue((Path('segments') / '000000000001' / 'ready').exists())

    def test_low_fps_sources_still_produce_overlapping_windows(self):
        w = Window(True)
        for i in range(12):
            before = w.sequence
            w.push(av.VideoFrame.from_image(Image.new('RGB', (96, 64))), i * 1.1)
            if w.sequence > before:
                w.feedback.put(1500)
        self.assertGreaterEqual(len(list(Path('segments').iterdir())), 3)

    def test_a_signal_gap_cannot_be_mistaken_for_one_continuous_clip(self):
        w = Window(True)
        self.push(w, 0, 2)
        self.push(w, 8, 2)
        self.assertEqual(len(list(Path('segments').iterdir())), 0)


if __name__ == '__main__':
    unittest.main()
