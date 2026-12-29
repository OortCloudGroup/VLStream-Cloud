"""Create bounded, silent vision windows. Network coordinates come only from a WVP grant."""
import asyncio
import json
import math
import os
import sys
import threading
import time
from collections import deque
from pathlib import Path
from queue import Empty, SimpleQueue

import av

FPS = 6
SECONDS = 6
# Keep the useful history for motion even when the next request can start sooner.
LIVE_SECONDS = 3.25
OVERLAP = 0.75
# While busy, close one long segment at a time. Keep about a minute of evidence at most.
MAX_PENDING = 8
MAX_VIDEO_SAMPLES = 24


class Window:
    def __init__(self, continuous, max_interval=7):
        self.continuous = bool(continuous)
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
        self._consume_feedback()
        elapsed = 0.0 if self.sent is None else now - self.sent
        # A busy model extends the next segment instead of leaving a gap or
        # filling the disk with many short requests. Never trim past the previous boundary.
        span = max(LIVE_SECONDS, elapsed + OVERLAP)
        while len(self.frames) > 1 and now - self.frames[1][0] >= span:
            self.frames.popleft()
        if len(self.frames) < 4 or now - self.frames[0][0] < 2.95:
            return
        # Interval is between capture boundaries, not a sleep after a response.
        due = self.max_interval if self.outstanding else self.interval
        if self.sent is not None and elapsed < due:
            return
        self.sent = now
        self.sequence += 1
        if self.outstanding >= MAX_PENDING:
            self.missed += 1
            Path('missed.tmp').write_text(str(self.missed), encoding='ascii')
            os.replace('missed.tmp', 'missed')
            return
        writing = Path('writing')
        writing.mkdir()
        self.export(writing)
        writing.rename(Path('segments') / f'{self.sequence:012d}')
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
        for i in range(count):
            target = start + (end - start) * i / (count - 1)
            min(self.frames, key=lambda item: abs(item[0] - target))[1].save(folder / f'{i}.jpg', quality=90)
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


def live(config):
    source = config['source']
    window = Window(True, config['maxIntervalMs'] / 1000)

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
        with av.open(source['url'], options=options, timeout=12) as video:
            video.streams.video[0].thread_count = 2
            for frame in video.decode(video=0):
                window.push(frame, time.monotonic())
    else:
        raise ValueError('Unsupported source')


if __name__ == '__main__':
    config = json.loads(sys.stdin.buffer.readline())
    if config.get('sample'):
        from PIL import Image
        sample = Window(0)
        for n in range(4):
            with Image.open(f'{n}.jpg') as still:
                for i in range(FPS):
                    sample.frames.append((n + i / FPS, still.copy()))
        sample.export()
    elif 'source' in config:
        live(config)
    else:
        archive(config['center'])
