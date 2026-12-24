"""Prepare pinned school safety weights locally. No upload, deployment or tenant credentials."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tarfile
import tempfile
import urllib.request
import uuid
import wave
import zipfile

HERE = Path(__file__).resolve().parent
EXPORTER = HERE.parents[1] / 'VLStream-Cloud-Backend-Server/vls-stream/script/model-conversion/export_hisilicon_yolov8.py'
MODELS = json.loads((HERE / 'models.json').read_text(encoding='utf-8'))


def sha(path):
    with path.open('rb') as stream:
        return hashlib.file_digest(stream, 'sha256').hexdigest()


def download(cache, key, spec):
    path = cache / (key + ('.tar.bz2' if key == 'kws' else '.pt'))
    cache.mkdir(parents=True, exist_ok=True)
    if not path.exists():
        with urllib.request.urlopen(spec['url'], timeout=120) as response:
            data = response.read(spec['size'] + 1)
        if len(data) != spec['size'] or hashlib.sha256(data).hexdigest() != spec['sha256']:
            raise ValueError(f'{key}: source checksum mismatch')
        path.write_bytes(data)
    if path.is_symlink() or path.stat().st_size != spec['size'] or sha(path) != spec['sha256']:
        raise ValueError(f'{key}: cached file does not match the pin')
    return path


def allowed_types():
    import torch
    import ultralytics
    from ultralytics.nn import modules
    from ultralytics.nn.tasks import DetectionModel
    from ultralytics.utils import IterableSimpleNamespace
    from ultralytics.utils.loss import BboxLoss, v8DetectionLoss
    from ultralytics.utils.tal import TaskAlignedAssigner
    if ultralytics.__version__ != '8.3.240':
        raise ValueError('Use the VLS Ultralytics 8.3.240 runtime')
    allowed = [set, DetectionModel, IterableSimpleNamespace, BboxLoss, v8DetectionLoss, TaskAlignedAssigner,
               torch.nn.Sequential, torch.nn.Conv2d, torch.nn.BatchNorm2d, torch.nn.SiLU,
               torch.nn.ModuleList, torch.nn.MaxPool2d, torch.nn.Upsample, torch.nn.Identity, torch.nn.BCEWithLogitsLoss]
    for name in ('Conv', 'C2f', 'Bottleneck', 'SPPF', 'Concat', 'Detect', 'DFL'):
        cls = getattr(modules, name)
        allowed.extend([cls, (cls, 'ultralytics.nn.modules.' + name)])
    return allowed


def rebuild(source, spec, path):
    """Use the installed graph and only the tensors from the hash-pinned source."""
    import torch
    from ultralytics.nn.tasks import DetectionModel
    with torch.serialization.safe_globals(allowed_types()):
        original = torch.load(source, map_location='cpu', weights_only=True)['model']
    names = original.names
    if not isinstance(names, dict) or set(names) != set(range(len(names))) or not all(
            isinstance(n, str) and n.strip() for n in names.values()) or not all(
            names.get(int(index)) == value for index, value in spec['targets'].items()):
        raise ValueError('Unexpected class mapping')
    model = DetectionModel(spec['architecture'] + '.yaml', nc=len(names), verbose=False)
    model.load_state_dict(original.state_dict(), strict=True)
    model.names = dict(names)
    model.args = {'task': 'detect', 'imgsz': 640}
    with torch.inference_mode():
        result = model.eval()(torch.zeros(1, 3, 640, 640))[0]
        if result.shape != (1, len(names) + 4, 8400) or not torch.isfinite(result).all():
            raise ValueError('Invalid YOLO output')
    torch.save({'model': model.half(), 'train_args': model.args}, path)
    return [names[i] for i in range(len(names))]


def vision(key, spec, source, folder, export):
    import yaml
    pt, labels = folder / 'model.pt', folder / 'classes.yaml'
    names = rebuild(source, spec, pt)
    labels.write_text(yaml.safe_dump({'annotation_type': 'object_detection', 'nc': len(names), 'names': names},
                                    allow_unicode=True, sort_keys=False), encoding='utf-8')
    if export:
        import onnx
        target = folder / 'hi3519dv500.onnx'
        subprocess.run([sys.executable, str(EXPORTER), '--model', str(pt), '--output', str(target),
                        '--classes', str(labels), '--safe-load'], cwd=folder, timeout=900, check=True)
        graph = onnx.load(str(target))
        onnx.checker.check_model(graph)
        custom = [node for node in graph.graph.node if node.domain == 'custom_ops']
        if [node.op_type for node in custom] != ['DecBBox', 'Filter', 'Sort', 'NMS'] or not any(
                a.name == 'num_classes' and a.i == len(names) for a in custom[0].attribute):
            raise ValueError('Unexpected HiSilicon RPN contract')
    with zipfile.ZipFile(folder / (key + '.zip'), 'w', zipfile.ZIP_DEFLATED) as archive:
        archive.write(pt, key + '.pt')
        archive.write(labels, 'data.yaml')
    pt.unlink()


def calibration_job(folder, key, images, jobs):
    """Stage a complete new job, never edit a worker's live inputs."""
    files = sorted(p for p in images.iterdir() if p.suffix.lower() in ('.jpg', '.jpeg', '.png'))
    if not 1 <= len(files) <= 20 or any(p.is_symlink() or not p.is_file() for p in files):
        raise ValueError('Supply 1 to 20 training calibration images per model')
    from PIL import Image
    jobs.mkdir(parents=True, exist_ok=True)
    job_id = str(uuid.uuid4())
    with tempfile.TemporaryDirectory(dir=jobs.parent) as temporary:
        stage = Path(temporary) / job_id
        (stage / 'calibration').mkdir(parents=True)
        with zipfile.ZipFile(folder / (key + '.zip')) as archive:
            (stage / 'model.pt').write_bytes(archive.read(key + '.pt'))
            (stage / 'classes.yaml').write_bytes(archive.read('data.yaml'))
        calibration = {}
        for i, path in enumerate(files):
            with Image.open(path) as img:
                img.verify()
            dest = stage / 'calibration' / (str(i) + path.suffix.lower())
            shutil.copyfile(path, dest)
            calibration[dest.name] = sha(dest)
        request = dict(protocol=1, id=job_id, soc='Hi3519DV500', calibration=calibration,
                       sha256={name: sha(stage / name) for name in ('model.pt', 'classes.yaml')})
        (stage / 'request.json').write_text(json.dumps(request), encoding='utf-8')
        stage.rename(jobs / job_id)
    return job_id


def audio(source, folder):
    names = ['tokens.txt', 'test_wavs/keywords.txt', 'test_wavs/zh_3.wav']
    for part in ('encoder', 'decoder', 'joiner'):
        names.append(part + '-epoch-13-avg-2-chunk-16-left-64' + ('' if part == 'decoder' else '.int8') + '.onnx')
    with tarfile.open(source) as archive:
        for name in names:
            member = archive.getmember('sherpa-onnx-kws-zipformer-zh-en-3M-2025-12-20/' + name)
            if not member.isfile() or member.size > 8_000_000:
                raise ValueError('Unexpected KWS file')
            dest = folder / Path(name).name
            dest.write_bytes(archive.extractfile(member).read())
    try:
        if '法国' not in spot(folder, folder / 'keywords.txt', folder / 'zh_3.wav'):
            raise ValueError('KWS reference audio did not match a reference keyword')
    finally:
        (folder / 'zh_3.wav').unlink()
        (folder / 'keywords.txt').unlink()
    phrases = 'j iù m ìng @救命\nb ié d ǎ w ǒ @别打我\nb āng b āng w ǒ @帮帮我\n'
    (folder / 'keywords.txt').write_text(phrases, encoding='utf-8')
    spot(folder, folder / 'keywords.txt')
    with zipfile.ZipFile(folder / 'kws.zip', 'w', zipfile.ZIP_DEFLATED) as archive:
        for path in sorted(folder.iterdir()):
            if path.suffix in ('.txt', '.onnx'):
                archive.write(path, path.name)


def spot(folder, keywords, wav=None):
    import numpy as np
    import sherpa_onnx
    files = {name: str(next(folder.glob(name + '-*.onnx'))) for name in ('encoder', 'decoder', 'joiner')}
    engine = sherpa_onnx.KeywordSpotter(tokens=str(folder / 'tokens.txt'), keywords_file=str(keywords), **files)
    stream = engine.create_stream()
    if not wav:
        return []
    with wave.open(str(wav), 'rb') as audio_file:
        if (audio_file.getnchannels(), audio_file.getsampwidth(), audio_file.getframerate()) != (1, 2, 16000):
            raise ValueError('Expected mono 16 kHz signed 16-bit PCM WAV')
        matches = []
        while True:
            data = audio_file.readframes(3200)
            samples = np.frombuffer(data, dtype='<i2').astype(np.float32) / 32768 if data else np.zeros(12800, np.float32)
            stream.accept_waveform(16000, samples)
            while engine.is_ready(stream):
                engine.decode_stream(stream)
                word = engine.get_result(stream)
                if word:
                    matches.append(word)
                    engine.reset_stream(stream)
            if not data:
                return matches


def check_image(root, keys, image):
    """Exercise the prepared VLS archives on a local still without dispatching or saving footage."""
    import numpy as np
    import torch
    import yaml
    from PIL import Image, ImageOps
    from ultralytics import YOLO
    with Image.open(image) as source:
        frame = np.asarray(ImageOps.exif_transpose(source).convert('RGB'))[:, :, ::-1].copy()
    for key in keys:
        folder = root / key
        if key == 'kws' or not folder.is_dir():
            continue
        report = json.loads((folder / 'checksums.json').read_text(encoding='utf-8'))
        archive = folder / (key + '.zip')
        if report['sha256'] != MODELS[key]['sha256'] or sha(archive) != report['artifacts'][archive.name]:
            raise ValueError(f'{key}: wrong source version or changed archive')
        with tempfile.TemporaryDirectory(dir=root) as tmp, zipfile.ZipFile(archive) as bundle:
            pt = Path(tmp) / (key + '.pt')
            pt.write_bytes(bundle.read(pt.name))
            labels = yaml.safe_load(bundle.read('data.yaml'))['names']
            with torch.serialization.safe_globals(allowed_types()):
                model = YOLO(str(pt), task='detect')
                if model.names != dict(enumerate(labels)):
                    raise ValueError(f'{key}: PT and YAML classes differ')
                prediction = model.predict(frame, device='cpu', conf=.35, imgsz=640, verbose=False)[0]
            yield dict(model=key, detections=[dict(label=labels[int(box.cls.item())],
                       confidence=round(float(box.conf.item()), 4), box=box.xyxy[0].tolist()) for box in prediction.boxes])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--cache', type=Path)
    parser.add_argument('--models', nargs='+', choices=MODELS, default=list(MODELS))
    parser.add_argument('--review', action='store_true', help='include candidates pending license review for local evaluation')
    parser.add_argument('--export', action='store_true', help='also verify the board-specific ONNX graph')
    parser.add_argument('--calibration', type=Path, help='training image directories named by model key')
    inputs = parser.add_mutually_exclusive_group()
    inputs.add_argument('--wav', type=Path, help='only run offline KWS with an already prepared model')
    inputs.add_argument('--image', type=Path, help='only test existing vision ZIP files locally on one image')
    args = parser.parse_args()
    root = args.output.resolve()
    if args.wav:
        print(json.dumps(spot(root / 'kws', root / 'kws/keywords.txt', args.wav), ensure_ascii=False))
        return
    os.environ.update(TORCH_FORCE_WEIGHTS_ONLY_LOAD='1', YOLO_AUTOINSTALL='false', YOLO_OFFLINE='true')
    root.mkdir(parents=True, exist_ok=True)
    settings = root / '.ultralytics'
    settings.mkdir(exist_ok=True)
    os.environ['YOLO_CONFIG_DIR'] = str(settings)
    if args.image:
        results = list(check_image(root, args.models, args.image))
        if not results:
            parser.error('No selected vision archives found')
        print(json.dumps(results, ensure_ascii=False))
        return
    for key in args.models:
        spec = MODELS[key]
        if spec['license'] == 'review-required' and not args.review:
            print(key, 'skipped pending review')
            continue
        source = download(args.cache or root / 'cache', key, spec)
        final = root / key
        if final.exists():
            raise FileExistsError(f'Choose a new output location for {final}')
        with tempfile.TemporaryDirectory(dir=root) as tmp:
            stage = Path(tmp) / key
            stage.mkdir()
            if key == 'kws':
                audio(source, stage)
            else:
                vision(key, spec, source, stage, args.export)
            report = dict(spec, artifacts={p.name: sha(p) for p in stage.iterdir() if p.is_file()})
            if args.calibration and key != 'kws':
                report['job'] = calibration_job(stage, key, args.calibration / key, root / 'jobs')
            (stage / 'checksums.json').write_text(json.dumps(report, indent=2), encoding='utf-8')
            stage.rename(final)
            print(key, 'verified', final, flush=True)


if __name__ == '__main__':
    main()
