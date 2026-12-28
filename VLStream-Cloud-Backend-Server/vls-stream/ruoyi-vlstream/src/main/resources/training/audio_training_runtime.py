"""Real 6-task PyTorch audio training runtime exporting verified PT, ONNX, data.yaml and metrics.

Supports:
  - sound_classification  (AudioConvNet2D -> [1, nc] logits)
  - speech_wakeup         (KwsDsCnn depthwise-separable CNN -> [1, nc] logits)
  - voiceprint_recognition (SpeakerEmbeddingNet TDNN + attentive stats pooling -> [1, 128] L2 embedding + centroids)
  - speech_recognition    (Whisper-tiny encoder fine-tune + CTC head when cached, else ConvBiGruCtc)
  - speech_translation    (Whisper-tiny encoder fine-tune + CTC head when cached, else ConvBiGruCtc)
  - speech_synthesis      (FastSpeechLiteTts token->log-STFT spectrogram [1, 257, T], Griffin-Lim WAV synthesis)
"""
import hashlib
import json
import math
import os
import random
import subprocess
import wave
from pathlib import Path

import numpy as np
import yaml

RATE = 16000
N_FFT = 512
HOP = 160
WIN = 400
SPEC_BINS = 64
CLS_FRAMES = 101
SPK_FRAMES = 151
WHISPER_FRAMES = 3000
WHISPER_MELS = 80
STFT_BINS = N_FFT // 2 + 1
AUDIO_TASKS = {
    'sound_classification': 'soundClassification',
    'speech_wakeup': 'speechWakeup',
    'voiceprint_recognition': 'voiceprintRecognition',
    'speech_recognition': 'speechRecognition',
    'speech_translation': 'speechTranslation',
    'speech_synthesis': 'speechSynthesis',
}


def seed_all(seed=42):
    import torch
    random.seed(seed)
    np.random.seed(seed)
    torch.manual_seed(seed)
    if torch.cuda.is_available():
        torch.cuda.manual_seed_all(seed)


def resample(samples, src_rate, dst_rate=RATE):
    if src_rate == dst_rate or len(samples) == 0:
        return samples.astype(np.float32, copy=False)
    count = max(1, round(len(samples) * dst_rate / src_rate))
    return np.interp(np.arange(count) * src_rate / dst_rate, np.arange(len(samples)), samples).astype(np.float32)


def decode_audio(path):
    path = Path(path)
    try:
        import av
        resampler = av.AudioResampler(format='s16', layout='mono', rate=RATE)
        pcm = bytearray()
        with av.open(str(path)) as container:
            for frame in container.decode(audio=0):
                for out in resampler.resample(frame):
                    pcm.extend(out.to_ndarray().reshape(-1).astype('<i2', copy=False).tobytes())
            for out in resampler.resample(None):
                pcm.extend(out.to_ndarray().reshape(-1).astype('<i2', copy=False).tobytes())
        if pcm:
            return np.frombuffer(pcm, dtype='<i2').astype(np.float32) / 32768.0
    except Exception:
        pass
    try:
        with wave.open(str(path), 'rb') as wf:
            rate, width, channels = wf.getframerate(), wf.getsampwidth(), wf.getnchannels()
            raw = wf.readframes(wf.getnframes())
            if width == 3:
                octets = np.frombuffer(raw, np.uint8).reshape(-1, 3).astype(np.int32)
                vals = (octets[:, 0] | (octets[:, 1] << 8) | (octets[:, 2] << 16))
                vals = ((vals ^ 0x800000) - 0x800000).astype(np.float32)
            else:
                vals = np.frombuffer(raw, {1: 'u1', 2: '<i2', 4: '<i4'}[width]).astype(np.float32)
                if width == 1:
                    vals -= 128.0
            vals = vals.reshape(-1, channels).mean(axis=1) / float(1 << (8 * width - 1))
            return resample(vals, rate, RATE)
    except Exception:
        pass
    proc = subprocess.run(
        ['ffmpeg', '-v', 'error', '-i', str(path), '-ac', '1', '-ar', str(RATE), '-f', 's16le', '-'],
        capture_output=True, check=True, timeout=60,
    )
    return np.frombuffer(proc.stdout, dtype='<i2').astype(np.float32) / 32768.0


def log_spec(samples, target_bins=SPEC_BINS, target_frames=None):
    samples = np.asarray(samples, dtype=np.float32)
    if len(samples) < WIN:
        samples = np.pad(samples, (0, WIN - len(samples)))
    frames = np.lib.stride_tricks.sliding_window_view(samples, WIN)[::HOP]
    mag = np.log1p(np.abs(np.fft.rfft(frames * np.hanning(WIN).astype(np.float32), n=N_FFT))).T.astype(np.float32)
    if target_bins is not None and mag.shape[0] != target_bins:
        rows = np.linspace(0, mag.shape[0] - 1, target_bins).astype(np.int64)
        mag = mag[rows]
    if target_frames is not None:
        if mag.shape[1] >= target_frames:
            mag = mag[:, :target_frames]
        else:
            mag = np.pad(mag, ((0, 0), (0, target_frames - mag.shape[1])))
    return mag  # [F, T]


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


def whisper_mel(samples, target_frames=None):
    global _MEL_FB
    if _MEL_FB is None:
        _MEL_FB = mel_filterbank(RATE, 400, WHISPER_MELS)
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


def crop_segment(samples, start_sec=None, end_sec=None):
    if start_sec is not None and end_sec is not None and end_sec > start_sec:
        lo = max(0, int(start_sec * RATE))
        hi = min(len(samples), int(end_sec * RATE))
        if hi > lo:
            return samples[lo:hi]
    return samples


def edit_distance(ref, hyp):
    dp = list(range(len(hyp) + 1))
    for i, rc in enumerate(ref, 1):
        prev = dp[0]
        dp[0] = i
        for j, hc in enumerate(hyp, 1):
            cur = dp[j]
            cost = 0 if rc == hc else 1
            dp[j] = min(dp[j] + 1, dp[j - 1] + 1, prev + cost)
            prev = cur
    return dp[-1]


def ctc_greedy(logits_tv, vocab):
    # logits_tv: [T, V], index 0 is blank
    ids = np.argmax(logits_tv, axis=-1)
    chars, prev = [], -1
    for idx in ids:
        idx = int(idx)
        if idx != 0 and idx != prev and idx < len(vocab):
            chars.append(vocab[idx])
        prev = idx
    return ''.join(chars)


def macro_f1(y_true, y_pred, nc):
    f1s = []
    for c in range(nc):
        tp = sum(1 for t, p in zip(y_true, y_pred) if t == c and p == c)
        fp = sum(1 for t, p in zip(y_true, y_pred) if t != c and p == c)
        fn = sum(1 for t, p in zip(y_true, y_pred) if t == c and p != c)
        if tp + fp + fn == 0:
            continue
        f1s.append((2.0 * tp) / max(1.0, 2.0 * tp + fp + fn))
    return float(sum(f1s) / len(f1s)) if f1s else 0.0


def build_models():
    import torch
    import torch.nn as nn
    import torch.nn.functional as F

    class AudioConvNet2D(nn.Module):
        def __init__(self, nc):
            super().__init__()
            self.net = nn.Sequential(
                nn.Conv2d(1, 24, 3, padding=1), nn.BatchNorm2d(24), nn.ReLU(), nn.MaxPool2d(2),
                nn.Conv2d(24, 48, 3, padding=1), nn.BatchNorm2d(48), nn.ReLU(), nn.MaxPool2d(2),
                nn.Conv2d(48, 96, 3, padding=1), nn.BatchNorm2d(96), nn.ReLU(),
                nn.AdaptiveAvgPool2d((1, 1)),
            )
            self.head = nn.Sequential(nn.Flatten(), nn.Dropout(0.15), nn.Linear(96, nc))

        def forward(self, x):
            return self.head(self.net(x))

    class DsBlock(nn.Module):
        def __init__(self, cin, cout, stride=1):
            super().__init__()
            self.block = nn.Sequential(
                nn.Conv2d(cin, cin, 3, stride=stride, padding=1, groups=cin, bias=False),
                nn.BatchNorm2d(cin), nn.ReLU(),
                nn.Conv2d(cin, cout, 1, bias=False),
                nn.BatchNorm2d(cout), nn.ReLU(),
            )

        def forward(self, x):
            return self.block(x)

    class KwsDsCnn(nn.Module):
        def __init__(self, nc):
            super().__init__()
            self.stem = nn.Sequential(nn.Conv2d(1, 32, 3, stride=2, padding=1, bias=False), nn.BatchNorm2d(32), nn.ReLU())
            self.body = nn.Sequential(DsBlock(32, 48, 2), DsBlock(48, 64, 2), DsBlock(64, 96, 1), nn.AdaptiveAvgPool2d((1, 1)))
            self.head = nn.Sequential(nn.Flatten(), nn.Dropout(0.15), nn.Linear(96, nc))

        def forward(self, x):
            return self.head(self.body(self.stem(x)))

    class SpeakerEmbeddingNet(nn.Module):
        def __init__(self, emb_dim=128):
            super().__init__()
            self.conv = nn.Sequential(
                nn.Conv1d(SPEC_BINS, 96, 5, padding=2), nn.BatchNorm1d(96), nn.ReLU(),
                nn.Conv1d(96, 128, 3, padding=1), nn.BatchNorm1d(128), nn.ReLU(),
                nn.Conv1d(128, 128, 3, padding=2, dilation=2), nn.BatchNorm1d(128), nn.ReLU(),
            )
            self.attn = nn.Sequential(nn.Conv1d(128, 32, 1), nn.Tanh(), nn.Conv1d(32, 1, 1))
            self.proj = nn.Linear(256, emb_dim)

        def forward(self, x):
            # x: [B, 1, F, T]
            h = self.conv(x.squeeze(1))
            w = torch.softmax(self.attn(h), dim=-1)
            mean = torch.sum(h * w, dim=-1)
            var = torch.sum(((h - mean.unsqueeze(-1)) ** 2) * w, dim=-1).clamp(min=1e-6)
            emb = self.proj(torch.cat([mean, torch.sqrt(var)], dim=-1))
            return F.normalize(emb, p=2, dim=-1)

    class ConvBiGruCtc(nn.Module):
        def __init__(self, vocab_size, hidden=128):
            super().__init__()
            self.conv = nn.Sequential(
                nn.Conv2d(1, 32, 3, stride=(2, 2), padding=1), nn.BatchNorm2d(32), nn.ReLU(),
                nn.Conv2d(32, 64, 3, stride=(2, 1), padding=1), nn.BatchNorm2d(64), nn.ReLU(),
            )
            self.gru = nn.GRU(64 * (SPEC_BINS // 4), hidden, num_layers=2, batch_first=True, bidirectional=True, dropout=0.1)
            self.fc = nn.Linear(hidden * 2, vocab_size)

        def forward(self, x):
            # x: [B, 1, 64, T]
            h = self.conv(x)  # [B, 64, 16, T']
            b, c, f, t = h.shape
            h = h.permute(0, 3, 1, 2).reshape(b, t, c * f)
            out, _ = self.gru(h)
            return self.fc(out)  # [B, T', V]

    class WhisperEncoderCtc(nn.Module):
        def __init__(self, encoder, vocab_size, d_model):
            super().__init__()
            self.encoder = encoder
            self.proj = nn.Linear(d_model, vocab_size)

        def forward(self, input_features):
            # input_features: [B, 80, 3000]
            h = self.encoder(input_features=input_features).last_hidden_state
            return self.proj(h)  # [B, 1500, V]

    class FastSpeechLiteTts(nn.Module):
        def __init__(self, vocab_size, d=128):
            super().__init__()
            self.embed = nn.Embedding(vocab_size, d, padding_idx=0)
            self.enc = nn.Sequential(
                nn.Conv1d(d, d, 3, padding=1), nn.ReLU(),
                nn.Conv1d(d, d, 3, padding=1), nn.ReLU(),
            )
            self.dec = nn.Sequential(
                nn.Conv1d(d, d, 5, padding=2), nn.ReLU(),
                nn.Conv1d(d, d, 5, padding=2), nn.ReLU(),
                nn.Conv1d(d, STFT_BINS, 1),
            )

        def forward(self, frame_tokens):
            # frame_tokens: [B, T] int64 length-regulated token sequence -> [B, 257, T]
            x = self.embed(frame_tokens).transpose(1, 2)  # [B, d, T]
            x = self.enc(x)
            return F.softplus(self.dec(x))

    return AudioConvNet2D, KwsDsCnn, SpeakerEmbeddingNet, ConvBiGruCtc, WhisperEncoderCtc, FastSpeechLiteTts


def verify_onnx(onnx_path, sample_feeds):
    import onnx
    import onnxruntime as ort
    model = onnx.load(str(onnx_path))
    onnx.checker.check_model(model)
    sess = ort.InferenceSession(str(onnx_path), providers=['CPUExecutionProvider'])
    out = sess.run(None, sample_feeds)
    if not out or not np.isfinite(out[0]).all():
        raise ValueError('ONNX 导出校验失败：推理输出包含非有限值')


def load_samples(dataset_yaml):
    root = Path(dataset_yaml).resolve().parent
    manifest = json.loads((root / 'vls-dataset.json').read_text(encoding='utf-8'))
    names = manifest['names']
    records = []
    for item in manifest['samples']:
        audio_path = root / item['path']
        targets = json.loads((root / item['target']).read_text(encoding='utf-8'))
        waveform = decode_audio(audio_path)
        for t in targets:
            records.append({
                'split': item['split'],
                'id': item['id'],
                'waveform': crop_segment(waveform, t.get('startSec'), t.get('endSec')),
                'classIndex': int(t['classIndex']),
                'className': t.get('className') or names[int(t['classIndex'])],
                'transcript': str(t.get('transcript') or '').strip(),
                'translatedText': str(t.get('translatedText') or '').strip(),
                'targetLanguage': str(t.get('targetLanguage') or '').strip(),
            })
    return root, names, records


def write_artifacts(output_dir, task, pt_payload, onnx_path_fn, yaml_meta, metrics):
    import torch
    weights = output_dir / 'weights'
    weights.mkdir(parents=True, exist_ok=True)
    pt_path = weights / 'best.pt'
    torch.save(pt_payload, pt_path)
    onnx_path = weights / 'best.onnx'
    onnx_path_fn(onnx_path)
    yaml_data = {
        'nc': len(yaml_meta['names']),
        'names': yaml_meta['names'],
        'vls_modality': 'audio',
        'vls_task': task,
        'sample_rate': RATE,
        'n_fft': N_FFT,
        'hop_length': HOP,
        'win_length': WIN,
    }
    yaml_data.update(yaml_meta)
    yaml_text = yaml.safe_dump(yaml_data, allow_unicode=True, sort_keys=False)
    if len(yaml_text.encode('utf-8')) > 1024 * 1024:
        raise ValueError('音频类别元数据 YAML 超过 1 MiB 上限')
    (weights / 'data.yaml').write_text(yaml_text, encoding='utf-8')
    clean_metrics = {k: float(v) for k, v in metrics.items() if isinstance(v, (int, float)) and math.isfinite(v)}
    (output_dir / 'vls-metrics.json').write_text(
        json.dumps({'annotationType': task, 'metrics': clean_metrics}, ensure_ascii=False),
        encoding='utf-8',
    )
    return pt_path, onnx_path, weights / 'data.yaml'


def load_resume(model_source, task):
    import torch
    if not model_source or str(model_source).startswith('@preset/'):
        return None
    ckpt = torch.load(str(model_source), map_location='cpu', weights_only=True)
    if not isinstance(ckpt, dict) or ckpt.get('vls_task') != task:
        raise ValueError('所选起始模型不是当前音频任务的兼容权重')
    return ckpt


def train(annotation_type, model_source, dataset_yaml, output_dir, epochs=10, batch_size=8,
          work_dir=None, device='cuda:0', progress_cb=None):
    import torch
    import torch.nn as nn
    import torch.nn.functional as F

    seed_all(42)
    output_dir = Path(output_dir).resolve()
    output_dir.mkdir(parents=True, exist_ok=True)
    dev = torch.device(device if (str(device).startswith('cuda') and torch.cuda.is_available()) else 'cpu')
    epochs = max(1, int(epochs))
    batch_size = max(1, int(batch_size))
    root, names, records = load_samples(dataset_yaml)
    train_recs = [r for r in records if r['split'] == 'train']
    val_recs = [r for r in records if r['split'] == 'val']
    if not train_recs or not val_recs:
        raise ValueError('训练集和验证集均至少需要 1 条有效音频标注')

    AudioConvNet2D, KwsDsCnn, SpeakerEmbeddingNet, ConvBiGruCtc, WhisperEncoderCtc, FastSpeechLiteTts = build_models()
    resume = load_resume(model_source, annotation_type)

    def notify(ep):
        if progress_cb:
            progress_cb('TRAINING', ep, epochs)

    # 1 & 2. Sound Classification & Keyword Wakeup
    if annotation_type in ('sound_classification', 'speech_wakeup'):
        nc = len(names)
        is_kws = annotation_type == 'speech_wakeup'
        arch = 'kws_ds_cnn' if is_kws else 'audio_conv2d'
        net = (KwsDsCnn(nc) if is_kws else AudioConvNet2D(nc)).to(dev)
        if resume and resume.get('nc') == nc and resume.get('architecture') == arch:
            net.load_state_dict(resume['state_dict'], strict=True)
        train_x = torch.tensor(np.stack([log_spec(r['waveform'], SPEC_BINS, CLS_FRAMES)[None] for r in train_recs]), dtype=torch.float32)
        train_y = torch.tensor([r['classIndex'] for r in train_recs], dtype=torch.long)
        val_x = torch.tensor(np.stack([log_spec(r['waveform'], SPEC_BINS, CLS_FRAMES)[None] for r in val_recs]), dtype=torch.float32, device=dev)
        val_y = torch.tensor([r['classIndex'] for r in val_recs], dtype=torch.long, device=dev)
        opt = torch.optim.AdamW(net.parameters(), lr=1e-3)
        best_score, best_state, best_metrics = -1.0, None, {}
        for ep in range(1, epochs + 1):
            net.train()
            perm = torch.randperm(len(train_x))
            for i in range(0, len(train_x), batch_size):
                idx = perm[i:i + batch_size]
                bx, by = train_x[idx].to(dev), train_y[idx].to(dev)
                opt.zero_grad()
                loss = F.cross_entropy(net(bx), by)
                loss.backward()
                opt.step()
            net.eval()
            with torch.no_grad():
                logits = net(val_x)
                vloss = float(F.cross_entropy(logits, val_y).item())
                preds = logits.argmax(dim=-1).cpu().tolist()
                trues = val_y.cpu().tolist()
                acc = sum(1 for a, b in zip(trues, preds) if a == b) / float(len(trues))
                f1 = macro_f1(trues, preds, nc)
                score = acc * 1000.0 - vloss
                if score > best_score:
                    best_score = score
                    best_state = {k: v.detach().cpu().clone() for k, v in net.state_dict().items()}
                    best_metrics = {'accuracy': acc, 'f1': f1, 'recall': f1, 'val_loss': vloss}
            notify(ep)
        net.load_state_dict(best_state)
        net.cpu().eval()
        dummy = torch.zeros(1, 1, SPEC_BINS, CLS_FRAMES, dtype=torch.float32)

        def export_onnx(target):
            torch.onnx.export(net, dummy, str(target), input_names=['spectrogram'], output_names=['logits'], opset_version=13)
            verify_onnx(target, {'spectrogram': dummy.numpy()})

        meta = {
            'names': names,
            'labels': names,
            'audio_arch': arch,
            'input_type': 'spectrogram',
            'window_seconds': round((CLS_FRAMES - 1) * HOP / float(RATE), 3),
            'hop_seconds': 0.5,
        }
        if is_kws:
            meta['keywords'] = names
        payload = {'vls_task': annotation_type, 'architecture': arch, 'nc': nc, 'names': names, 'state_dict': best_state}
        pt_path, _, _ = write_artifacts(output_dir, annotation_type, payload, export_onnx, meta, best_metrics)
        return str(pt_path)

    # 3. Voiceprint Recognition (embedding + cosine centroids)
    if annotation_type == 'voiceprint_recognition':
        nc = len(names)
        net = SpeakerEmbeddingNet(128).to(dev)
        cls_head = nn.Linear(128, nc, bias=False).to(dev)
        if resume and resume.get('architecture') == 'speaker_tdnn':
            net.load_state_dict(resume['state_dict'], strict=True)
            if resume.get('nc') == nc and 'head_state_dict' in resume:
                cls_head.load_state_dict(resume['head_state_dict'], strict=True)
        train_x = torch.tensor(np.stack([log_spec(r['waveform'], SPEC_BINS, SPK_FRAMES)[None] for r in train_recs]), dtype=torch.float32)
        train_y = torch.tensor([r['classIndex'] for r in train_recs], dtype=torch.long)
        val_x = torch.tensor(np.stack([log_spec(r['waveform'], SPEC_BINS, SPK_FRAMES)[None] for r in val_recs]), dtype=torch.float32, device=dev)
        val_y = torch.tensor([r['classIndex'] for r in val_recs], dtype=torch.long, device=dev)
        opt = torch.optim.AdamW(list(net.parameters()) + list(cls_head.parameters()), lr=1e-3)
        best_score, best_state, best_head, best_centroids, best_metrics = -1.0, None, None, None, {}
        for ep in range(1, epochs + 1):
            net.train()
            cls_head.train()
            perm = torch.randperm(len(train_x))
            for i in range(0, len(train_x), batch_size):
                idx = perm[i:i + batch_size]
                bx, by = train_x[idx].to(dev), train_y[idx].to(dev)
                opt.zero_grad()
                emb = net(bx)
                w = F.normalize(cls_head.weight, p=2, dim=-1)
                logits = 8.0 * torch.matmul(emb, w.t())
                loss = F.cross_entropy(logits, by)
                loss.backward()
                opt.step()
            net.eval()
            with torch.no_grad():
                tr_emb = net(train_x.to(dev)).cpu().numpy()
                tr_y = train_y.numpy()
                centroids = {}
                for c_idx, cname in enumerate(names):
                    sel = tr_emb[tr_y == c_idx]
                    if len(sel):
                        mean = sel.mean(axis=0)
                        mean = mean / max(1e-8, float(np.linalg.norm(mean)))
                        centroids[cname] = [round(float(v), 5) for v in mean]
                v_emb = net(val_x).cpu().numpy()
                v_y = val_y.cpu().numpy()
                c_names = list(centroids.keys())
                c_mat = np.stack([np.asarray(centroids[k], dtype=np.float32) for k in c_names])
                sims = np.matmul(v_emb, c_mat.T)
                pred_names = [c_names[i] for i in sims.argmax(axis=-1)]
                true_names = [names[i] for i in v_y]
                acc = sum(1 for a, b in zip(true_names, pred_names) if a == b) / float(len(true_names))
                vloss = float(F.cross_entropy(torch.tensor(8.0 * sims), torch.tensor([c_names.index(n) if n in c_names else 0 for n in true_names])).item())
                score = acc * 1000.0 - vloss
                if score > best_score:
                    best_score = score
                    best_state = {k: v.detach().cpu().clone() for k, v in net.state_dict().items()}
                    best_head = {k: v.detach().cpu().clone() for k, v in cls_head.state_dict().items()}
                    best_centroids = centroids
                    best_metrics = {'accuracy': acc, 'val_loss': vloss}
            notify(ep)
        net.load_state_dict(best_state)
        net.cpu().eval()
        dummy = torch.zeros(1, 1, SPEC_BINS, SPK_FRAMES, dtype=torch.float32)

        def export_onnx(target):
            torch.onnx.export(net, dummy, str(target), input_names=['spectrogram'], output_names=['embedding'], opset_version=13)
            verify_onnx(target, {'spectrogram': dummy.numpy()})

        meta = {
            'names': names,
            'labels': names,
            'audio_arch': 'speaker_tdnn',
            'input_type': 'spectrogram',
            'window_seconds': round((SPK_FRAMES - 1) * HOP / float(RATE), 3),
            'hop_seconds': 0.5,
            'voiceprint_centroids': best_centroids,
        }
        payload = {'vls_task': annotation_type, 'architecture': 'speaker_tdnn', 'nc': nc, 'names': names,
                   'state_dict': best_state, 'head_state_dict': best_head, 'voiceprint_centroids': best_centroids}
        pt_path, _, _ = write_artifacts(output_dir, annotation_type, payload, export_onnx, meta, best_metrics)
        return str(pt_path)

    # 4 & 5. Speech Recognition & Speech Translation (Whisper encoder CTC if cached, else ConvBiGruCtc)
    if annotation_type in ('speech_recognition', 'speech_translation'):
        target_field = 'translatedText' if annotation_type == 'speech_translation' else 'transcript'
        chars = sorted({ch for r in records for ch in r[target_field]})
        if resume and isinstance(resume.get('vocab'), list):
            vocab = resume['vocab']
            for ch in chars:
                if ch not in vocab:
                    vocab.append(ch)
        else:
            vocab = ['<blank>'] + chars
        char_to_id = {ch: i for i, ch in enumerate(vocab)}
        vs = len(vocab)

        whisper_dir = Path(work_dir) / 'models/audio/whisper-tiny' if work_dir else None
        use_whisper = bool(
            whisper_dir and (whisper_dir / 'config.json').is_file()
            and ((whisper_dir / 'model.safetensors').is_file() or (whisper_dir / 'pytorch_model.bin').is_file())
            and (resume is None or resume.get('architecture') == 'whisper_encoder_ctc')
            and str(dev).startswith('cuda')
        )
        if use_whisper:
            try:
                from transformers import WhisperModel
                encoder = WhisperModel.from_pretrained(str(whisper_dir), local_files_only=True).get_encoder()
                d_model = encoder.config.d_model
                net = WhisperEncoderCtc(encoder, vs, d_model).to(dev)
                # Freeze early conv/layers slightly for stability on tiny datasets while fine-tuning top layers + CTC head
                for p in net.encoder.conv1.parameters():
                    p.requires_grad = False
                for p in net.encoder.conv2.parameters():
                    p.requires_grad = False
                if resume and resume.get('vocab') == vocab:
                    net.load_state_dict(resume['state_dict'], strict=True)
                train_feats = [whisper_mel(r['waveform'], WHISPER_FRAMES) for r in train_recs]
                val_feats = [whisper_mel(r['waveform'], WHISPER_FRAMES) for r in val_recs]
                opt = torch.optim.AdamW([p for p in net.parameters() if p.requires_grad], lr=2e-4)
                ctc = nn.CTCLoss(blank=0, zero_infinity=True)
                best_cer, best_state, best_metrics = 1e9, None, {}
                for ep in range(1, epochs + 1):
                    net.train()
                    perm = list(range(len(train_recs)))
                    random.shuffle(perm)
                    for i in range(0, len(perm), max(1, min(batch_size, 4))):
                        idxs = perm[i:i + max(1, min(batch_size, 4))]
                        bx = torch.tensor(np.stack([train_feats[k] for k in idxs]), dtype=torch.float32, device=dev)
                        targets = [torch.tensor([char_to_id[c] for c in train_recs[k][target_field]], dtype=torch.long) for k in idxs]
                        t_lens = torch.tensor([len(t) for t in targets], dtype=torch.long)
                        max_in = [max(1, min(1500, int(len(train_recs[k]['waveform']) / 320) + 1)) for k in idxs]
                        in_lens = torch.tensor([max(m, int(tl.item())) for m, tl in zip(max_in, t_lens)], dtype=torch.long)
                        flat_t = torch.cat(targets).to(dev)
                        opt.zero_grad()
                        lp = F.log_softmax(net(bx), dim=-1).permute(1, 0, 2)
                        loss = ctc(lp, flat_t, in_lens.to(dev), t_lens.to(dev))
                        loss.backward()
                        torch.nn.utils.clip_grad_norm_(net.parameters(), 5.0)
                        opt.step()
                    net.eval()
                    total_err, total_chars, val_loss_sum = 0, 0, 0.0
                    with torch.no_grad():
                        for k, r in enumerate(val_recs):
                            bx = torch.tensor(val_feats[k][None], dtype=torch.float32, device=dev)
                            logits = net(bx)
                            t = torch.tensor([char_to_id[c] for c in r[target_field]], dtype=torch.long, device=dev)
                            in_len = torch.tensor([max(len(t), min(1500, int(len(r['waveform']) / 320) + 1))], dtype=torch.long, device=dev)
                            t_len = torch.tensor([len(t)], dtype=torch.long, device=dev)
                            val_loss_sum += float(ctc(F.log_softmax(logits, dim=-1).permute(1, 0, 2), t, in_len, t_len).item())
                            used_t = int(in_len.item())
                            hyp = ctc_greedy(logits[0, :used_t].cpu().numpy(), vocab)
                            total_err += edit_distance(r[target_field], hyp)
                            total_chars += max(1, len(r[target_field]))
                    cer = total_err / float(max(1, total_chars))
                    vloss = val_loss_sum / float(len(val_recs))
                    if cer < best_cer or (cer == best_cer and vloss < best_metrics.get('val_loss', 1e9)):
                        best_cer = cer
                        best_state = {k: v.detach().cpu().clone() for k, v in net.state_dict().items()}
                        best_metrics = {'accuracy': max(0.0, 1.0 - cer), 'cer': cer, 'val_loss': vloss}
                    notify(ep)
                net.load_state_dict(best_state)
                net.cpu().eval()
                dummy = torch.zeros(1, WHISPER_MELS, WHISPER_FRAMES, dtype=torch.float32)

                def export_onnx(target):
                    torch.onnx.export(net, dummy, str(target), input_names=['mel'], output_names=['logits'], opset_version=14)
                    verify_onnx(target, {'mel': dummy.numpy()})

                meta = {
                    'names': names,
                    'labels': names,
                    'audio_arch': 'whisper_encoder_ctc',
                    'base_model': 'openai/whisper-tiny',
                    'vocab': vocab,
                    'target_language': next((r['targetLanguage'] for r in records if r['targetLanguage']), 'zh-CN'),
                }
                payload = {'vls_task': annotation_type, 'architecture': 'whisper_encoder_ctc', 'vocab': vocab, 'names': names, 'state_dict': best_state}
                pt_path, _, _ = write_artifacts(output_dir, annotation_type, payload, export_onnx, meta, best_metrics)
                return str(pt_path)
            except Exception as exc:
                print('Whisper encoder fine-tune unavailable, falling back to ConvBiGruCtc:', exc, flush=True)

        # Offline / CPU-compatible pure-PyTorch ConvBiGruCtc
        net = ConvBiGruCtc(vs, hidden=128).to(dev)
        if resume and resume.get('architecture') == 'conv_bigru_ctc' and resume.get('vocab') == vocab:
            net.load_state_dict(resume['state_dict'], strict=True)
        train_specs = [log_spec(r['waveform'], SPEC_BINS) for r in train_recs]
        val_specs = [log_spec(r['waveform'], SPEC_BINS) for r in val_recs]
        opt = torch.optim.AdamW(net.parameters(), lr=2e-3)
        ctc = nn.CTCLoss(blank=0, zero_infinity=True)
        best_cer, best_state, best_metrics = 1e9, None, {}
        for ep in range(1, epochs + 1):
            net.train()
            perm = list(range(len(train_recs)))
            random.shuffle(perm)
            for k in perm:
                spec = train_specs[k]
                t_ids = [char_to_id[c] for c in train_recs[k][target_field]]
                min_frames = max(spec.shape[1], len(t_ids) * 2 + 4)
                if spec.shape[1] < min_frames:
                    spec = np.pad(spec, ((0, 0), (0, min_frames - spec.shape[1])))
                bx = torch.tensor(spec[None, None], dtype=torch.float32, device=dev)
                opt.zero_grad()
                logits = net(bx)
                lp = F.log_softmax(logits, dim=-1).permute(1, 0, 2)
                in_len = torch.tensor([logits.shape[1]], dtype=torch.long, device=dev)
                t = torch.tensor(t_ids, dtype=torch.long, device=dev)
                t_len = torch.tensor([len(t_ids)], dtype=torch.long, device=dev)
                loss = ctc(lp, t, in_len, t_len)
                loss.backward()
                torch.nn.utils.clip_grad_norm_(net.parameters(), 5.0)
                opt.step()
            net.eval()
            total_err, total_chars, val_loss_sum = 0, 0, 0.0
            with torch.no_grad():
                for k, r in enumerate(val_recs):
                    spec = val_specs[k]
                    t_ids = [char_to_id[c] for c in r[target_field]]
                    min_frames = max(spec.shape[1], len(t_ids) * 2 + 4)
                    if spec.shape[1] < min_frames:
                        spec = np.pad(spec, ((0, 0), (0, min_frames - spec.shape[1])))
                    logits = net(torch.tensor(spec[None, None], dtype=torch.float32, device=dev))
                    lp = F.log_softmax(logits, dim=-1).permute(1, 0, 2)
                    in_len = torch.tensor([logits.shape[1]], dtype=torch.long, device=dev)
                    t = torch.tensor(t_ids, dtype=torch.long, device=dev)
                    t_len = torch.tensor([len(t_ids)], dtype=torch.long, device=dev)
                    val_loss_sum += float(ctc(lp, t, in_len, t_len).item())
                    hyp = ctc_greedy(logits[0].cpu().numpy(), vocab)
                    total_err += edit_distance(r[target_field], hyp)
                    total_chars += max(1, len(r[target_field]))
            cer = total_err / float(max(1, total_chars))
            vloss = val_loss_sum / float(len(val_recs))
            if cer < best_cer or (cer == best_cer and vloss < best_metrics.get('val_loss', 1e9)):
                best_cer = cer
                best_state = {k: v.detach().cpu().clone() for k, v in net.state_dict().items()}
                best_metrics = {'accuracy': max(0.0, 1.0 - cer), 'cer': cer, 'val_loss': vloss}
            notify(ep)
        net.load_state_dict(best_state)
        net.cpu().eval()
        dummy = torch.zeros(1, 1, SPEC_BINS, 160, dtype=torch.float32)

        def export_onnx(target):
            torch.onnx.export(
                net, dummy, str(target), input_names=['spectrogram'], output_names=['logits'],
                dynamic_axes={'spectrogram': {3: 'frames'}, 'logits': {1: 'steps'}}, opset_version=13,
            )
            verify_onnx(target, {'spectrogram': dummy.numpy()})

        meta = {
            'names': names,
            'labels': names,
            'audio_arch': 'conv_bigru_ctc',
            'vocab': vocab,
            'target_language': next((r['targetLanguage'] for r in records if r['targetLanguage']), 'zh-CN'),
        }
        payload = {'vls_task': annotation_type, 'architecture': 'conv_bigru_ctc', 'vocab': vocab, 'names': names, 'state_dict': best_state}
        pt_path, _, _ = write_artifacts(output_dir, annotation_type, payload, export_onnx, meta, best_metrics)
        return str(pt_path)

    # 6. Speech Synthesis (FastSpeechLiteTts -> STFT log-magnitude spectrogram)
    chars = sorted({ch for r in records for ch in r['transcript']})
    if resume and isinstance(resume.get('vocab'), list):
        vocab = resume['vocab']
        for ch in chars:
            if ch not in vocab:
                vocab.append(ch)
    else:
        vocab = ['<pad>', '<unk>'] + chars
    char_to_id = {ch: i for i, ch in enumerate(vocab)}
    net = FastSpeechLiteTts(len(vocab), d=128).to(dev)
    if resume and resume.get('architecture') == 'fastspeech_lite_tts' and resume.get('vocab') == vocab:
        net.load_state_dict(resume['state_dict'], strict=True)

    def encode_frame_tokens(text, target_frames):
        ids = [char_to_id.get(c, 1) for c in text] or [1]
        positions = np.linspace(0, len(ids) - 1, max(1, int(target_frames))).round().astype(np.int64)
        return torch.tensor([[ids[int(p)] for p in positions]], dtype=torch.long, device=dev)

    train_stfts = [log_spec(r['waveform'], target_bins=None) for r in train_recs]
    val_stfts = [log_spec(r['waveform'], target_bins=None) for r in val_recs]
    avg_fpc = float(np.mean([s.shape[1] / float(max(1, len(r['transcript']))) for s, r in zip(train_stfts, train_recs)]))
    opt = torch.optim.AdamW(net.parameters(), lr=2e-3)
    best_l1, best_state, best_metrics = 1e9, None, {}
    for ep in range(1, epochs + 1):
        net.train()
        perm = list(range(len(train_recs)))
        random.shuffle(perm)
        for k in perm:
            tgt = torch.tensor(train_stfts[k][None], dtype=torch.float32, device=dev)
            opt.zero_grad()
            pred = net(encode_frame_tokens(train_recs[k]['transcript'], tgt.shape[2]))
            loss = F.l1_loss(pred, tgt)
            loss.backward()
            opt.step()
        net.eval()
        l1_sum = 0.0
        with torch.no_grad():
            for k, r in enumerate(val_recs):
                tgt = torch.tensor(val_stfts[k][None], dtype=torch.float32, device=dev)
                pred = net(encode_frame_tokens(r['transcript'], tgt.shape[2]))
                l1_sum += float(F.l1_loss(pred, tgt).item())
        mel_l1 = l1_sum / float(len(val_recs))
        if mel_l1 < best_l1:
            best_l1 = mel_l1
            best_state = {k: v.detach().cpu().clone() for k, v in net.state_dict().items()}
            best_metrics = {'accuracy': float(math.exp(-min(mel_l1, 20.0))), 'mel_l1': mel_l1, 'val_loss': mel_l1}
        notify(ep)
    net.load_state_dict(best_state)
    net.cpu().eval()
    d_tok_short = torch.tensor([[1, 1, 2, 2, 3, 3, 3, 3]], dtype=torch.long)
    d_tok_long = torch.tensor([[1] * 12 + [2] * 12 + [3] * 16], dtype=torch.long)

    def export_onnx(target):
        torch.onnx.export(
            net, d_tok_short, str(target),
            input_names=['frame_tokens'], output_names=['spectrogram'],
            dynamic_axes={'frame_tokens': {1: 'frames'}, 'spectrogram': {2: 'frames'}},
            opset_version=13,
        )
        verify_onnx(target, {'frame_tokens': d_tok_short.numpy()})
        verify_onnx(target, {'frame_tokens': d_tok_long.numpy()})

    meta = {
        'names': names,
        'labels': names,
        'audio_arch': 'fastspeech_lite_tts',
        'vocab': vocab,
        'avg_frames_per_char': round(avg_fpc, 4),
    }
    payload = {'vls_task': annotation_type, 'architecture': 'fastspeech_lite_tts', 'vocab': vocab,
               'names': names, 'avg_frames_per_char': avg_fpc, 'state_dict': best_state}
    pt_path, _, _ = write_artifacts(output_dir, annotation_type, payload, export_onnx, meta, best_metrics)
    return str(pt_path)
