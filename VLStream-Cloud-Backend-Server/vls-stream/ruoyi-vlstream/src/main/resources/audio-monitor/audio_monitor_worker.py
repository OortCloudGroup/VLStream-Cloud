import argparse
import hashlib
import importlib
import json
import math
import os
import platform
import re
import signal
import sys
import tempfile
import threading
import time
import uuid
import wave
from collections import deque
from pathlib import Path


RATE = 16000
CHUNK = 1280
KWS = 'speech_wakeup'
CLASSIFY = 'sound_classification'
OUTPUT = sys.stdout


def emit(**message):
    print(json.dumps(message, ensure_ascii=False, allow_nan=False), file=OUTPUT, flush=True)


def probe():
    missing = []
    for module in ('numpy', 'yaml', 'pypinyin', 'av', 'onnxruntime', 'sherpa_onnx'):
        try:
            importlib.import_module(module)
        except Exception:
            missing.append(module)
    capabilities = {
        'kws': not set(missing).intersection(('numpy', 'pypinyin', 'sherpa_onnx')),
        'onnxClassifier': not set(missing).intersection(('numpy', 'yaml', 'onnxruntime')),
        'streamDecode': 'av' not in missing and 'numpy' not in missing,
    }
    emit(ready=not missing, pythonVersion=platform.python_version(), capabilities=capabilities, missing=missing)


def find(root, pattern):
    files = sorted(path for path in root.rglob(pattern) if path.is_file())
    if not files:
        raise ValueError('missing model file')
    return files[0]


def av_frames(container):
    import av
    resampler = av.AudioResampler(format='s16', layout='mono', rate=RATE)
    for frame in container.decode(audio=0):
        for output in resampler.resample(frame):
            yield output.to_ndarray().reshape(-1).astype('<i2', copy=False)
    for output in resampler.resample(None):
        yield output.to_ndarray().reshape(-1).astype('<i2', copy=False)


def resample(samples, source, target):
    if source == target:
        return samples
    count = max(1, round(len(samples) * target / source))
    return np.interp(np.arange(count) * source / target, np.arange(len(samples)), samples).astype(np.float32)


def decode(path):
    limit = RATE * 60 * 60
    try:
        import av
        pcm = bytearray()
        with av.open(str(path), format=None, options={'protocol_whitelist': 'file'}) as container:
            if container.format.name not in ('wav', 'mp3', 'mov,mp4,m4a,3gp,3g2,mj2', 'ogg', 'flac', 'matroska,webm'):
                raise ValueError('unsupported audio container')
            for samples in av_frames(container):
                if len(pcm) + samples.nbytes > limit * 2:
                    raise ValueError('audio too long')
                pcm.extend(samples.tobytes())
        if pcm:
            return np.frombuffer(pcm, dtype='<i2').astype(np.float32) / 32768
    except Exception:
        pass
    with wave.open(str(path), 'rb') as audio:
        rate, width, channels = audio.getframerate(), audio.getsampwidth(), audio.getnchannels()
        if audio.getnframes() > 3600 * rate or audio.getcomptype() != 'NONE':
            raise ValueError('invalid PCM')
        raw = audio.readframes(audio.getnframes())
        if width == 3:
            octets = np.frombuffer(raw, np.uint8).reshape(-1, 3).astype(np.int32)
            values = (octets[:, 0] | (octets[:, 1] << 8) | (octets[:, 2] << 16))
            values = (values ^ 8388608) - 8388608
        else:
            values = np.frombuffer(raw, {1: 'u1', 2: '<i2', 4: '<i4'}[width]).astype(np.float32)
            if width == 1:
                values -= 128
        values = values.reshape(-1, channels).mean(axis=1) / (1 << (8 * width - 1))
        return resample(values.astype(np.float32), rate, RATE)


def keyword_lines(text, tokens_file):
    from pypinyin import Style, pinyin
    tokens = {line.split()[0] for line in tokens_file.read_text(encoding='utf-8-sig').splitlines() if line.strip()}
    for phrase in filter(None, (part.strip() for part in re.split('[,，\r\n]', text))):
        if '@' in phrase:
            yield phrase
            continue
        parts = []
        for word in re.findall(r'[a-zA-Z0-9]+|[^a-zA-Z0-9\s]+', phrase):
            if word.isascii():
                upper = word.upper()
                parts.extend([upper] if upper in tokens else list(upper))
                continue
            initials = pinyin(word, style=Style.INITIALS, strict=False)
            finals = pinyin(word, style=Style.FINALS_TONE, strict=False)
            for initial, final in zip(initials, finals):
                if initial[0]:
                    parts.append(initial[0])
                parts.append(final[0])
        if not parts or not all(part in tokens for part in parts):
            raise ValueError('keyword not in vocabulary')
        yield ' '.join(parts) + ' @' + ''.join(phrase.split())


class Spotter:
    def __init__(self, root, text, threshold):
        import sherpa_onnx
        tokens = find(root, 'tokens.txt')
        with tempfile.TemporaryDirectory() as temporary:
            if text and text.strip():
                keywords = Path(temporary) / 'keywords.txt'
                keywords.write_text('\n'.join(keyword_lines(text, tokens)) + '\n', encoding='utf-8')
            else:
                keywords = find(root, 'keywords.txt')
            self.model = sherpa_onnx.KeywordSpotter(
                tokens=str(tokens), encoder=str(find(root, 'encoder*.onnx')),
                decoder=str(find(root, 'decoder*.onnx')), joiner=str(find(root, 'joiner*.onnx')),
                keywords_file=str(keywords), keywords_threshold=threshold, provider='cpu')
        self.stream = self.model.create_stream()

    def feed(self, samples, end):
        self.stream.accept_waveform(RATE, samples)
        while self.model.is_ready(self.stream):
            self.model.decode_stream(self.stream)
            label = self.model.get_result(self.stream)
            if label:
                self.model.reset_stream(self.stream)
                yield [{'label': label, 'confidence': None, 'offsetMs': end * 1000 // RATE}]


def configuration(root, model):
    import yaml
    candidates = [root / 'data.yaml', model.with_suffix('.yaml'), model.with_suffix('.yml'), model.with_suffix('.json')]
    for pattern in ('data.yaml', '*.yaml', '*.yml', '*.json'):
        candidates.extend(sorted(root.rglob(pattern)))
    for path in candidates:
        if path.is_file():
            if path.stat().st_size > 1024 * 1024:
                raise ValueError('config too large')
            return yaml.safe_load(path.read_text(encoding='utf-8-sig')) or {}
    return {}


def dimension(value, fallback):
    return value if isinstance(value, int) and value > 0 else fallback


def features(samples, shape, kind):
    rank = len(shape)
    if rank == 2 or (rank == 3 and (kind == 'waveform' or (kind == 'auto' and shape[1] == 1))):
        width = dimension(shape[-1], len(samples))
        if width > 6000000:
            raise ValueError('invalid waveform shape')
        wave_input = np.zeros(width, np.float32)
        wave_input[:min(width, len(samples))] = samples[:width]
        return wave_input.reshape((1, width) if rank == 2 else (1, 1, width))
    if rank not in (3, 4):
        raise ValueError('unsupported input shape')
    samples = np.pad(samples, (0, max(0, 400 - len(samples))))
    frames = np.lib.stride_tricks.sliding_window_view(samples, 400)[::160]
    energy = np.log1p(np.abs(np.fft.rfft(frames * np.hanning(400), n=512))).T
    last_channel = rank == 4 and shape[-1] == 1 and shape[1] != 1
    spatial = shape[1:3] if last_channel else shape[-2:]
    height, width = [dimension(size, actual) for size, actual in zip(spatial, energy.shape)]
    if height * width > 4000000:
        raise ValueError('invalid spectrogram shape')
    rows = np.linspace(0, energy.shape[0] - 1, height).astype(int)
    columns = np.linspace(0, energy.shape[1] - 1, width).astype(int)
    matrix = energy[np.ix_(rows, columns)].astype(np.float32)[None, :, :]
    if rank == 3:
        return matrix
    return matrix[..., None] if last_channel else matrix[:, None, :, :]


class Classifier:
    def __init__(self, root, targets, threshold):
        import onnxruntime as ort
        model = find(root, '*.onnx')
        config = configuration(root, model)
        labels = config.get('labels', config.get('names', []))
        self.labels = {int(index): str(label) for index, label in
                       (labels.items() if isinstance(labels, dict) else enumerate(labels))}
        self.rate = int(config.get('sample_rate', RATE))
        self.window = round(float(config.get('window_seconds', 1.0)) * RATE)
        self.hop = round(float(config.get('hop_seconds', 0.5)) * RATE)
        self.kind = config.get('input_type', 'auto')
        if not (1000 <= self.rate <= 192000 and 1 <= self.window <= 30 * RATE and 1 <= self.hop <= 30 * RATE):
            raise ValueError('invalid window parameters')
        self.targets, self.threshold = set(targets or []), threshold
        options = ort.SessionOptions()
        options.intra_op_num_threads = 1
        options.inter_op_num_threads = 1
        self.session = ort.InferenceSession(str(model), sess_options=options, providers=['CPUExecutionProvider'])
        self.input = self.session.get_inputs()[0]
        self.buffer = np.empty(0, np.float32)
        self.next_end = self.window

    def infer(self, samples, offset):
        waveform = resample(samples, RATE, self.rate)
        tensor = features(waveform, self.input.shape, self.kind)
        scores = np.asarray(self.session.run(None, {self.input.name: tensor})[0], dtype=np.float64).reshape(-1)
        if not len(scores) or not np.isfinite(scores).all():
            raise ValueError('invalid output')
        if scores.min() < 0 or scores.max() > 1 or not math.isclose(scores.sum(), 1.0, abs_tol=1e-3):
            scores = np.exp(scores - scores.max())
            scores /= scores.sum()
        matches = []
        for index in np.flatnonzero(scores >= self.threshold):
            label = self.labels.get(index, str(index))
            if not self.targets or label in self.targets:
                matches.append({'label': label, 'confidence': float(scores[index]), 'offsetMs': offset * 1000 // RATE})
        return sorted(matches, key=lambda match: -match['confidence'])

    def feed(self, samples, end):
        self.buffer = np.concatenate((self.buffer, samples))
        while self.next_end <= end:
            stop = len(self.buffer) - (end - self.next_end)
            matches = self.infer(self.buffer[stop - self.window:stop], self.next_end)
            self.next_end += self.hop
            if matches:
                yield matches
        self.buffer = self.buffer[-self.window:]


def detector(task, root, text, targets, threshold):
    if task == KWS:
        return Spotter(root, text, threshold)
    if task == CLASSIFY and isinstance(targets, list):
        return Classifier(root, targets, threshold)
    raise ValueError('invalid task or labels')


def clip(path, pcm, before, after):
    result = dict(actualPreSeconds=before / RATE, actualPostSeconds=after / RATE,
                  clipPath=None, clipSha256=None, clipSize=None, clipDurationMs=None)
    if path and pcm:
        with wave.open(str(path), 'wb') as output:
            output.setparams((1, 2, RATE, 0, 'NONE', 'not compressed'))
            output.writeframes(pcm)
        content = Path(path).read_bytes()
        result.update(clipPath=str(path), clipSha256=hashlib.sha256(content).hexdigest(),
                      clipSize=len(content), clipDurationMs=len(pcm) * 500 // RATE)
    return result


def test_file(args):
    samples = decode(args.input)
    count = len(samples)
    if not count:
        raise ValueError('empty audio')
    engine = detector(args.task, Path(args.model_dir), args.keywords_text,
                      json.loads(args.target_labels_json), args.threshold)
    matches = []
    if args.task == KWS:
        padded = np.pad(samples, (0, int(0.8 * RATE)))
        for start in range(0, len(padded), CHUNK):
            for group in engine.feed(padded[start:start + CHUNK], min(start + CHUNK, count - 1)):
                matches.extend(group)
    else:
        best = {}
        for start in range(0, max(0, count - engine.window) + 1, engine.hop):
            window = samples[start:start + engine.window]
            offset = start + len(window) // 2
            for match in engine.infer(np.pad(window, (0, engine.window - len(window))), offset):
                label = match['label']
                if label not in best or match['confidence'] > best[label]['confidence']:
                    best[label] = match
        matches = sorted(best.values(), key=lambda match: -match['confidence'])
    evidence = clip(None, None, 0, 0)
    if matches:
        trigger = matches[0]['offsetMs'] * RATE // 1000
        left = max(0, trigger - args.pre_sec * RATE)
        right = min(count, trigger + args.post_sec * RATE)
        pcm = np.clip(samples[left:right] * 32768, -32768, 32767).astype('<i2').tobytes() if args.clip_out else None
        evidence = clip(args.clip_out, pcm, trigger - left, right - trigger)
    emit(triggered=bool(matches), matches=matches, durationMs=count * 1000 // RATE,
         sampleRate=RATE, channels=1, **evidence)


class Capture:
    def __init__(self, config, cooldown_until):
        self.pre = config['preSeconds'] * RATE
        self.post = config['postSeconds'] * RATE
        self.cooldown = config['cooldownSeconds']
        self.directory = Path(config['clipDir'])
        self.buffer = bytearray()
        self.pending = deque()
        self.end = 0
        self.cooldown_until = cooldown_until

    def feed(self, engine, samples):
        self.end += len(samples)
        self.buffer.extend(samples.tobytes())
        del self.buffer[:-2 * (self.pre + self.post + 2 * RATE)]
        for matches in engine.feed(samples.astype(np.float32) / 32768, self.end):
            now = time.monotonic()
            if now >= self.cooldown_until:
                self.pending.append((self.end, int(time.time() * 1000), matches))
                self.cooldown_until = now + self.cooldown
        self.finish(False)

    def finish(self, partial):
        while self.pending and (partial or self.end >= self.pending[0][0] + self.post):
            at, detected, matches = self.pending.popleft()
            start = self.end - len(self.buffer) // 2
            left, right = max(start, at - self.pre), min(self.end, at + self.post)
            if right <= left:
                continue
            event = str(uuid.uuid4())
            pcm = self.buffer[(left - start) * 2:(right - start) * 2]
            evidence = clip(self.directory / (event + '.wav'), pcm, at - left, right - at)
            emit(type='alert', eventId=event, detectedAt=detected, matchedLabel=matches[0]['label'],
                 confidence=matches[0]['confidence'], matches=matches, **evidence)


def stream(config):
    import av
    stop = threading.Event()

    def control():
        with os.fdopen(os.dup(0), 'rb') as control_pipe:
            for line in control_pipe:
                if line.strip() == b'STOP':
                    stop.set()
                    return

    for event in (signal.SIGTERM, signal.SIGINT):
        signal.signal(event, lambda *_: stop.set())
    threading.Thread(target=control, daemon=True).start()
    interval = max(1, config.get('heartbeatIntervalSeconds', 10))
    delay, cooldown_until = 2, 0
    while not stop.is_set():
        capture = Capture(config, cooldown_until)
        try:
            with av.open(config['url'], options={'rtsp_transport': 'tcp', 'stimeout': '10000000'},
                         timeout=(10.0, 10.0)) as container:
                if len(container.streams.audio) == 0:
                    emit(type='status', state='NO_AUDIO_TRACK', message='该摄像机通道未包含音频轨，请检查设备麦克风与音频编码设置')
                    return 20
                try:
                    engine = detector(config['task'], Path(config['modelDir']), config.get('keywordsText'),
                                      config.get('targetLabels') or [], config.get('threshold', 0.5))
                except Exception:
                    emit(type='status', state='FAILED', message='音频模型或关键词配置无法加载')
                    return 21
                emit(type='status', state='RUNNING', message='正在监听音频轨')
                heartbeat = time.monotonic() + interval
                for frame in av_frames(container):
                    for offset in range(0, len(frame), CHUNK):
                        if stop.is_set():
                            return 0
                        capture.feed(engine, frame[offset:offset + CHUNK])
                        if time.monotonic() >= heartbeat:
                            emit(type='heartbeat', at=int(time.time() * 1000))
                            heartbeat = time.monotonic() + interval
                            delay = 2
        except Exception:
            if stop.is_set():
                break
        capture.finish(True)
        cooldown_until = capture.cooldown_until
        if not stop.is_set():
            emit(type='status', state='RECONNECTING', message='音频流中断，正在重新连接')
            stop.wait(delay)
            delay = min(30, delay * 2)
    return 0


def main():
    global np, OUTPUT
    OUTPUT = os.fdopen(os.dup(1), 'w', encoding='utf-8')
    with open(os.devnull, 'w') as sink:
        os.dup2(sink.fileno(), 1)
        os.dup2(sink.fileno(), 2)
    parser = argparse.ArgumentParser()
    commands = parser.add_subparsers(dest='command', required=True)
    commands.add_parser('probe')
    commands.add_parser('stream').add_argument('--config', type=Path, required=True)
    test = commands.add_parser('test-file')
    test.add_argument('--task', choices=(KWS, CLASSIFY), required=True)
    test.add_argument('--model-dir', required=True)
    test.add_argument('--input', required=True)
    test.add_argument('--keywords-text', default='')
    test.add_argument('--target-labels-json', default='[]')
    test.add_argument('--threshold', type=float, default=0.5)
    test.add_argument('--clip-out')
    test.add_argument('--pre-sec', type=int, default=5)
    test.add_argument('--post-sec', type=int, default=5)
    args = parser.parse_args()
    if args.command == 'probe':
        probe()
        return 0
    if args.command == 'stream':
        try:
            raw = args.config.read_bytes()
        finally:
            args.config.unlink()
        config = json.loads(raw)
        import numpy as np
        return stream(config)
    import numpy as np
    test_file(args)
    return 0


if __name__ == '__main__':
    try:
        sys.exit(main())
    except Exception:
        emit(type='status', state='FAILED', message='音频处理失败，请检查依赖、模型和输入格式')
        sys.exit(1)
