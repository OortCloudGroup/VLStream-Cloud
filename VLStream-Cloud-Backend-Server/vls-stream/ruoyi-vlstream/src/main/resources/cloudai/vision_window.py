"""Create bounded, silent vision windows. Network coordinates come only from a WVP grant."""
import asyncio
import json
import math
import os
import shutil
import sys
import threading
import time
from collections import deque
from pathlib import Path
from queue import Empty, SimpleQueue

# Exit codes match VisionWindow.exitReason. Never forward native exceptions or source URLs.
DEPENDENCIES, OPEN_FAILED, DECODE_FAILED, EXPORT_FAILED, RTC_FAILED = range(41, 46)
try:
    import av
    from PIL import Image
except (ImportError, OSError):
    if __name__ == '__main__':
        sys.exit(DEPENDENCIES)
    raise

FPS = 6
SECONDS = 6
# Keep the useful history for motion even when the next request can start sooner.
LIVE_SECONDS = 3.25
OVERLAP = 0.75
# While busy, close one long segment at a time. Keep about a minute of evidence at most.
MAX_PENDING = 8
MAX_VIDEO_SAMPLES = 24


class Window:
    def __init__(self, continuous, max_interval=7, realtime=False):
        self.continuous = bool(continuous)
        self.realtime = self.continuous and realtime
        self.pending = None
        self.sequence = self.missed = 0
        self.max_interval = max_interval
        self.interval = max_interval
        self.outstanding = 0
        self.feedback = SimpleQueue()
        if self.continuous:
            Path('segments').mkdir(exist_ok=True)
        # Include room for an irregular source frame at each edge.
        seconds = max_interval + OVERLAP + 2 if continuous else SECONDS
        self.frames = deque(maxlen=math.ceil(FPS * seconds) + 1)
        self.last = self.sent = None

    def _consume_feedback(self):
        while True:
            try:
                ms = self.feedback.get_nowait()
            except Empty:
                return
            self.interval = min(self.max_interval, ms / 1000)
            self.outstanding -= 1

    def push(self, frame, now):
        if self.last is not None and now - self.last < 0.99 / FPS:
            return
        if self.last is not None and now - self.last > 1.5:
            self.frames.clear()
        if not (0 < frame.width * frame.height <= 20000000):
            raise ValueError('Unsupported size')
        self.last = now
        ratio = min(1, 640 / max(frame.width, frame.height))
        width, height = (max(2, int(size * ratio) // 2 * 2) for size in (frame.width, frame.height))
        image = frame.reformat(width=width, height=height, format='rgb24').to_image()
        if self.frames and image.size != self.frames[-1][1].size:
            self.frames.clear()
        self.frames.append((now, image))
        if not self.continuous:
            return
        if not self.realtime:
            self._consume_feedback()
        elapsed = 0.0 if self.sent is None else now - self.sent
        # Only ordered capture stretches a segment to cover the previous boundary.
        span = LIVE_SECONDS if self.realtime else max(LIVE_SECONDS, elapsed + OVERLAP)
        while len(self.frames) > 1 and now - self.frames[1][0] >= span:
            self.frames.popleft()
        if len(self.frames) < 4 or now - self.frames[0][0] < 2.95:
            return
        # Interval is between capture boundaries, not a sleep after a response.
        # In realtime mode the consumer independently throttles inference under load.
        due = 1.5 if self.realtime else (self.max_interval if self.outstanding else self.interval)
        if self.sent is not None and elapsed < due:
            return
        self.sent = now
        self.sequence += 1
        if self.outstanding >= MAX_PENDING:
            self.missed += 1
            Path('missed.tmp').write_text(str(self.missed), encoding='ascii')
            os.replace('missed.tmp', 'missed')
            return
        try:
            writing = Path('writing')
            writing.mkdir()
            self.export(writing)
            published = Path('segments') / f'{self.sequence:012d}'
            writing.rename(published)
            if self.realtime:
                # Compete with the reader via atomic renames. Never delete an in-use
                # clip, including while later nodes are still reading the same input.
                if self.pending is not None:
                    try:
                        self.pending.rename('retired')
                    except FileNotFoundError:
                        pass  # Already claimed by the reader.
                    else:
                        shutil.rmtree('retired')
                self.pending = published
                return
        except Exception as exc:
            raise ExportError from exc
        self.outstanding += 1

    def export(self, folder=Path('.')):
        if len(self.frames) < 4 or self.frames[-1][0] - self.frames[0][0] < 0.6:
            raise ValueError('Insufficient frames')
        captured = int(time.time() * 1000)
        with av.open(str(folder / 'window.mp4'), mode='w') as output:
            stream = output.add_stream('libx264', rate=FPS)
            stream.width, stream.height = self.frames[0][1].size
            stream.pix_fmt = 'yuv420p'
            stream.options = {'crf': '24', 'preset': 'veryfast', 'threads': '2'}
            previous = -1
            samples = self.frames
            if self.continuous and len(samples) > MAX_VIDEO_SAMPLES:
                # Bound the encoder cost of an extended clip, retain both ends and real timing.
                step = (len(samples) - 1) / (MAX_VIDEO_SAMPLES - 1)
                samples = [samples[round(i * step)] for i in range(MAX_VIDEO_SAMPLES)]
            for ts, image in samples:
                frame = av.VideoFrame.from_image(image)
                previous = max(previous + 1, round((ts - self.frames[0][0]) * FPS))
                frame.pts = previous
                output.mux(stream.encode(frame))
            output.mux(stream.encode())
        # Pick by timestamp, not frame index: uneven frame rates should not bias the evidence.
        count = 4 if self.continuous else 6
        start, end = self.frames[0][0], self.frames[-1][0]
        images = []
        for i in range(count):
            target = start + (end - start) * i / (count - 1)
            ts, still = min(self.frames, key=lambda item: abs(item[0] - target))
            images.append(captured + round((ts - end) * 1000))
            still.save(folder / f'{i}.jpg', quality=90)
        (folder / 'frames.json').write_text(json.dumps(dict(videoFrames=len(samples), images=images,
            video=[captured + round((ts - end) * 1000) for ts, _ in samples],
            spanMs=round((end - start) * 1000))), encoding='ascii')
        (folder / 'ready').write_text(str(captured), encoding='ascii')


def archive(center):
    # Only the verified MP4 supplied by VLS, never a playlist with external references.
    with av.open('source.mp4', format='mov', options={'protocol_whitelist': 'file'}) as video:
        stream = video.streams.video[0]
        stream.thread_count = 2
        if center < 0:
            # A bound device recording has no cloud trigger offset. Use its midpoint.
            duration = float(stream.duration * stream.time_base) if stream.duration else (video.duration or 0) / av.time_base
            if not 0 < duration <= 3600:
                raise ValueError('Invalid recording duration')
            center = duration / 2
            if duration > SECONDS and stream.time_base:
                video.seek(int((center - SECONDS / 2) / stream.time_base), stream=stream)
        start = max(0, center - SECONDS / 2)
        window = Window(0)
        for frame in video.decode(stream):
            at = frame.time
            if at is None or not math.isfinite(at) or at < start:
                continue
            if at >= start + SECONDS:
                break
            window.push(frame, at)
        if not window.frames or not (window.frames[0][0] - 0.5 <= center <= window.frames[-1][0] + 0.5):
            raise ValueError('Event outside window')
        window.export()


class ExportError(Exception):
    pass


def live(config):
    source = config['source']
    window = Window(True, config['maxIntervalMs'] / 1000, config.get('realtime') is True)

    # Only the capture thread changes cadence and owns the frame buffer. A dead
    # parent closes the control pipe, so an orphan never keeps pulling a camera.
    def receive_feedback():
        try:
            for line in sys.stdin.buffer:
                window.feedback.put(int(line))
        finally:
            os._exit(0)
    threading.Thread(target=receive_feedback, daemon=True).start()
    if source['type'] == 'CAMERA_RTC':
        from camera_rtc_receiver import CameraRtcReceiver
        async def receive():
            receiver = CameraRtcReceiver(source['socketUrl'], source['cameraId'],
                                         lambda f: window.push(f, time.monotonic()))
            await receiver.run(asyncio.Event())
        asyncio.run(receive())
    elif source['type'] in ('RTSP', 'RTMP', 'HTTP', 'MEDIA'):
        options = {'protocol_whitelist': 'http,https,tcp,tls,udp,rtsp,rtp,rtmp,rtmps,crypto,srt',
                   'rw_timeout': '10000000'}
        if source['type'] == 'RTSP':
            options['rtsp_transport'] = 'tcp'
        try:
            video = av.open(source['url'], options=options, timeout=12)
        except (OSError, ValueError, av.error.FFmpegError):
            return OPEN_FAILED
        with video:
            video.streams.video[0].thread_count = 2
            for frame in video.decode(video=0):
                window.push(frame, time.monotonic())
    else:
        return OPEN_FAILED
    # Unexpected EOF on a continuous source must also reconnect.
    return DECODE_FAILED


def run_live(config):
    try:
        return live(config)
    except ImportError:
        return DEPENDENCIES
    except ExportError:
        return EXPORT_FAILED
    except Exception:
        return RTC_FAILED if config['source'].get('type') == 'CAMERA_RTC' else DECODE_FAILED


def self_test():
    """Exercise the same conversions as live capture without accessing a camera or model."""
    import tempfile
    import aiohttp
    import aiortc
    with tempfile.TemporaryDirectory() as directory:
        folder = Path(directory)
        window = Window(False)
        for i in range(FPS):
            image = Image.new('RGB', (96, 64), (10 * i, 10, 20))
            window.push(av.VideoFrame.from_image(image), i / FPS)
        window.export(folder)
        with av.open(str(folder / 'window.mp4')) as media:
            if media.streams.audio or len(list(media.decode(video=0))) != FPS:
                raise RuntimeError('Video round trip failed')
        with Image.open(folder / '3.jpg') as still:
            still.verify()
    print('Vision media OK', av.__version__, Image.__version__, aiortc.__version__, aiohttp.__version__)


if __name__ == '__main__':
    if sys.argv[1:] == ['--self-test']:
        self_test()
        sys.exit(0)
    config = json.loads(sys.stdin.buffer.readline())
    if config.get('sample'):
        sample = Window(0)
        for n in range(4):
            with Image.open(f'{n}.jpg') as still:
                for i in range(FPS):
                    sample.frames.append((n + i / FPS, still.copy()))
        sample.export()
    elif 'source' in config:
        # A daemon thread can be blocked reading the control pipe during interpreter shutdown.
        os._exit(run_live(config))
    else:
        archive(config['center'])
