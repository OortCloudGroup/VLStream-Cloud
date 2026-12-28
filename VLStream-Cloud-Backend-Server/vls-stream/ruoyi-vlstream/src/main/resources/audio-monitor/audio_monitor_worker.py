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
VOICEPRINT = 'voiceprint_recognition'
ASR = 'speech_recognition'
TRANSLATION = 'speech_translation'
SYNTHESIS = 'speech_synthesis'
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


def mel_filterbank(sr=RATE, n_fft=400, n_mels=80):
    fmin, fmax = 0.0, sr / 2.0
    mel_min = 2595.0 * math.log10(1.0 + fmin / 700.0)
    mel_max = 2595.0 * math.log10(1.0 + fmax / 700.0)
    mels = np.linspace(mel_min, mel_max, n_mels + 2)
    hz = 700.0 * (10.0 ** (mels / 2595.0) - 1.0)
    freqs = np.linspace(0.0, fmax, n_fft // 2 + 1)
    fb = np.zeros((n_mels, n_fft // 2 + 1), dtype=np.float32)
    for i in range(n_mels):
        left, center, right = hz[i], hz[i + 1], hz[i + 2]
        up = (freqs - left) / max(1e-6, center - left)
        down = (right - freqs) / max(1e-6, right - center)
        fb[i] = np.maximum(0.0, np.minimum(up, down))
    return fb


_MEL_FB = None


def whisper_mel(samples, target_frames=3000):
    global _MEL_FB
    if _MEL_FB is None:
        _MEL_FB = mel_filterbank(RATE, 400, 80)
    samples = np.asarray(samples, dtype=np.float32)
    if len(samples) < 400:
        samples = np.pad(samples, (0, 400 - len(samples)))
    frames = np.lib.stride_tricks.sliding_window_view(samples, 400)[::160]
    power = (np.abs(np.fft.rfft(frames * np.hanning(400).astype(np.float32), n=400)) ** 2).T
    mel = np.matmul(_MEL_FB, power)
    log_mel = np.log10(np.maximum(mel, 1e-10))
    log_mel = np.maximum(log_mel, log_mel.max() - 8.0)
    log_mel = (log_mel + 4.0) / 4.0
    if target_frames is not None:
        if log_mel.shape[1] >= target_frames:
            log_mel = log_mel[:, :target_frames]
        else:
            log_mel = np.pad(log_mel, ((0, 0), (0, target_frames - log_mel.shape[1])))
    return log_mel.astype(np.float32)


def log_spec_64(samples, target_frames=None):
    samples = np.asarray(samples, dtype=np.float32)
    if len(samples) < 400:
        samples = np.pad(samples, (0, 400 - len(samples)))
    frames = np.lib.stride_tricks.sliding_window_view(samples, 400)[::160]
    mag = np.log1p(np.abs(np.fft.rfft(frames * np.hanning(400).astype(np.float32), n=512))).T.astype(np.float32)
    rows = np.linspace(0, mag.shape[0] - 1, 64).astype(np.int64)
    mag = mag[rows]
    if target_frames is not None:
        if mag.shape[1] >= target_frames:
            mag = mag[:, :target_frames]
        else:
            mag = np.pad(mag, ((0, 0), (0, target_frames - mag.shape[1])))
    return mag


def ctc_greedy(logits_tv, vocab):
    ids = np.argmax(logits_tv, axis=-1)
    chars, prev = [], -1
    for idx in ids:
        idx = int(idx)
        if idx != 0 and idx != prev and idx < len(vocab):
            chars.append(vocab[idx])
        prev = idx
    return ''.join(chars)


def griffin_lim(mag, n_fft=512, hop=160, win=400, iterations=24):
    # mag: [257, T] non-negative magnitude spectrogram
    bins, frames = mag.shape
    length = (frames - 1) * hop + win
    window = np.hanning(win).astype(np.float32)
    rng = np.random.default_rng(42)
    phase = np.exp(1j * rng.uniform(-math.pi, math.pi, size=mag.shape)).astype(np.complex64)
    spectrum = mag.astype(np.float32) * phase

    def istft(spec):
        signal = np.zeros(length, dtype=np.float32)
        norm = np.zeros(length, dtype=np.float32)
        win_sq = window * window
        for i in range(spec.shape[1]):
            frame = np.fft.irfft(spec[:, i], n=n_fft)[:win].astype(np.float32)
            start = i * hop
            signal[start:start + win] += frame * window
            norm[start:start + win] += win_sq
        return np.where(norm > 1e-6, signal / np.maximum(norm, 1e-6), 0.0).astype(np.float32)

    def stft(signal):
        if len(signal) < length:
            signal = np.pad(signal, (0, length - len(signal)))
        out = np.empty((bins, frames), dtype=np.complex64)
        for i in range(frames):
            start = i * hop
            frame = signal[start:start + win] * window
            out[:, i] = np.fft.rfft(frame, n=n_fft)
        return out

    wav = istft(spectrum)
    for _ in range(iterations):
        est = stft(wav)
        angle = est / np.maximum(np.abs(est), 1e-8)
        wav = istft(mag * angle)
    peak = float(np.max(np.abs(wav))) if len(wav) else 0.0
    if peak > 1e-6:
        wav = wav * (0.92 / peak)
    return wav


class VoiceprintEngine:
    def __init__(self, root, targets, threshold):
        import onnxruntime as ort
        model = find(root, '*.onnx')
        config = configuration(root, model)
        raw_centroids = config.get('voiceprint_centroids') or {}
        if not isinstance(raw_centroids, dict) or not raw_centroids:
            raise ValueError('声纹模型缺少 voiceprint_centroids 向量中心配置')
        self.names = [str(k) for k in raw_centroids.keys()]
        mat = np.stack([np.asarray(raw_centroids[k], dtype=np.float32) for k in self.names])
        norms = np.maximum(np.linalg.norm(mat, axis=1, keepdims=True), 1e-8)
        self.centroids = mat / norms
        self.rate = int(config.get('sample_rate', RATE))
        self.window = round(float(config.get('window_seconds', 1.5)) * RATE)
        self.hop = round(float(config.get('hop_seconds', 0.5)) * RATE)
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
        spec = log_spec_64(waveform, dimension(self.input.shape[-1], 151))[None, None].astype(np.float32)
        emb = np.asarray(self.session.run(None, {self.input.name: spec})[0], dtype=np.float32).reshape(-1)
        emb = emb / max(1e-8, float(np.linalg.norm(emb)))
        sims = np.matmul(self.centroids, emb)
        matches = []
        for idx, sim in enumerate(sims):
            score = max(0.0, min(1.0, float(sim)))
            label = self.names[idx]
            if score >= self.threshold and (not self.targets or label in self.targets):
                matches.append({'label': label, 'confidence': score, 'offsetMs': offset * 1000 // RATE})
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


def transcribe(task, root, samples):
    import onnxruntime as ort
    model = find(root, '*.onnx')
    config = configuration(root, model)
    vocab = config.get('vocab') or []
    arch = config.get('audio_arch') or 'conv_bigru_ctc'
    if not isinstance(vocab, list) or not vocab:
        raise ValueError('语音识别/翻译模型缺少 vocab 词表配置')
    options = ort.SessionOptions()
    options.intra_op_num_threads = 1
    options.inter_op_num_threads = 1
    sess = ort.InferenceSession(str(model), sess_options=options, providers=['CPUExecutionProvider'])
    inp = sess.get_inputs()[0]
    if arch == 'whisper_encoder_ctc':
        mel = whisper_mel(samples, 3000)[None].astype(np.float32)
        logits = np.asarray(sess.run(None, {inp.name: mel})[0], dtype=np.float32)
        used = max(1, min(logits.shape[1], int(len(samples) / 320) + 2))
        text = ctc_greedy(logits[0, :used], vocab)
    else:
        spec = log_spec_64(samples, None)[None, None].astype(np.float32)
        logits = np.asarray(sess.run(None, {inp.name: spec})[0], dtype=np.float32)
        text = ctc_greedy(logits[0], vocab)
    return text, str(config.get('target_language') or 'zh-CN')


def synthesize_wav(args):
    import onnxruntime as ort
    root = Path(args.model_dir)
    model = find(root, '*.onnx')
    config = configuration(root, model)
    vocab = config.get('vocab') or []
    avg_fpc = float(config.get('avg_frames_per_char') or 8.0)
    if not isinstance(vocab, list) or len(vocab) < 2:
        raise ValueError('语音合成模型缺少 vocab 词表配置')
    text = (args.text or '').strip()
    if not text:
        raise ValueError('合成文本不能为空')
    char_to_id = {ch: i for i, ch in enumerate(vocab)}
    ids = [char_to_id.get(ch, 1) for ch in text] or [1]
    target_frames = max(16, min(2000, int(round(len(ids) * max(2.0, avg_fpc)))))
    positions = np.linspace(0, len(ids) - 1, target_frames).round().astype(np.int64)
    frame_tokens = np.asarray([[ids[int(p)] for p in positions]], dtype=np.int64)
    options = ort.SessionOptions()
    options.intra_op_num_threads = 1
    options.inter_op_num_threads = 1
    sess = ort.InferenceSession(str(model), sess_options=options, providers=['CPUExecutionProvider'])
    inp = sess.get_inputs()[0]
    log_mag = np.asarray(sess.run(None, {inp.name: frame_tokens})[0], dtype=np.float32)[0]
    if not np.isfinite(log_mag).all():
        raise ValueError('语音合成模型输出无效')
    mag = np.expm1(np.clip(log_mag, 0.0, 12.0))
    wav = griffin_lim(mag, n_fft=512, hop=160, win=400, iterations=24)
    pcm = np.clip(wav * 32767.0, -32768, 32767).astype('<i2').tobytes()
    out_path = Path(args.wav_out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(out_path), 'wb') as wf:
        wf.setparams((1, 2, RATE, 0, 'NONE', 'not compressed'))
        wf.writeframes(pcm)
    emit(wavPath=str(out_path), wavSize=out_path.stat().st_size,
         durationMs=len(wav) * 1000 // RATE, sampleRate=RATE)


def has_sherpa_bundle(root):
    return any(root.rglob('tokens.txt')) and any(root.rglob('encoder*.onnx'))


def detector(task, root, text, targets, threshold):
    if task == KWS:
        if has_sherpa_bundle(root):
            return Spotter(root, text, threshold)
        words = [part.strip() for part in re.split('[,，\r\n]', text or '') if part.strip()]
        return Classifier(root, words or targets, threshold)
    if task == CLASSIFY and isinstance(targets, list):
        return Classifier(root, targets, threshold)
    if task == VOICEPRINT and isinstance(targets, list):
        return VoiceprintEngine(root, targets, threshold)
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
    duration_ms = count * 1000 // RATE
    if args.task in (ASR, TRANSLATION):
        text, target_lang = transcribe(args.task, Path(args.model_dir), samples)
        matches = [{'label': text, 'confidence': None, 'offsetMs': 0}] if text else []
        payload = dict(triggered=bool(text), matches=matches, durationMs=duration_ms,
                       sampleRate=RATE, channels=1,
                       actualPreSeconds=0.0, actualPostSeconds=0.0,
                       clipPath=None, clipSha256=None, clipSize=None, clipDurationMs=None)
        if args.task == ASR:
            payload['transcript'] = text
        else:
            payload['transcript'] = ''
            payload['translatedText'] = text
            payload['targetLanguage'] = target_lang
        emit(**payload)
        return
    engine = detector(args.task, Path(args.model_dir), args.keywords_text,
                      json.loads(args.target_labels_json), args.threshold)
    matches = []
    if args.task == KWS and isinstance(engine, Spotter):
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
    extra = {}
    if args.task == VOICEPRINT and matches:
        extra['speaker'] = matches[0]['label']
    emit(triggered=bool(matches), matches=matches, durationMs=duration_ms,
         sampleRate=RATE, channels=1, **extra, **evidence)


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
    test.add_argument('--task', choices=(KWS, CLASSIFY, VOICEPRINT, ASR, TRANSLATION), required=True)
    test.add_argument('--model-dir', required=True)
    test.add_argument('--input', required=True)
    test.add_argument('--keywords-text', default='')
    test.add_argument('--target-labels-json', default='[]')
    test.add_argument('--threshold', type=float, default=0.5)
    test.add_argument('--clip-out')
    test.add_argument('--pre-sec', type=int, default=5)
    test.add_argument('--post-sec', type=int, default=5)
    synth = commands.add_parser('synthesize')
    synth.add_argument('--model-dir', required=True)
    synth.add_argument('--text', required=True)
    synth.add_argument('--wav-out', required=True)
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
    if args.command == 'synthesize':
        synthesize_wav(args)
        return 0
    test_file(args)
    return 0


if __name__ == '__main__':
    try:
        sys.exit(main())
    except Exception:
        emit(type='status', state='FAILED', message='音频处理失败，请检查依赖、模型和输入格式')
        sys.exit(1)
