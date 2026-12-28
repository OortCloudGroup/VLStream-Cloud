"""Validate a frozen VLS audio dataset before launching GPU training."""
import json
from pathlib import Path

AUDIO_TASKS = {
    'speech_recognition',
    'speech_synthesis',
    'sound_classification',
    'voiceprint_recognition',
    'speech_wakeup',
    'speech_translation',
}
TEXT_TASKS = {'speech_recognition', 'speech_synthesis', 'speech_translation'}
ALLOWED_EXT = {'.wav', '.mp3', '.m4a', '.ogg', '.flac', '.webm'}


def _child(root, relative):
    if not isinstance(relative, str) or not relative or relative.startswith('/') or '\\' in relative or ':' in relative:
        raise ValueError('音频数据集包含无效相对路径')
    resolved = (root / relative).resolve()
    if root not in resolved.parents:
        raise ValueError('音频数据集路径越界')
    return resolved


def validate(dataset_yaml, model, annotation_type, dataset_id=None):
    if annotation_type not in AUDIO_TASKS:
        raise ValueError('不支持的音频训练任务类型：{}'.format(annotation_type))
    root = Path(dataset_yaml).resolve().parent
    manifest_path = root / 'vls-dataset.json'
    if not manifest_path.is_file():
        raise ValueError('缺少冻结音频清单 vls-dataset.json')
    manifest = json.loads(manifest_path.read_text(encoding='utf-8'))
    if manifest.get('format') != 2 or manifest.get('annotationType') != annotation_type:
        raise ValueError('音频冻结清单格式或任务类型不匹配')
    if dataset_id is not None and str(manifest.get('datasetId')) != str(dataset_id):
        raise ValueError('音频冻结清单数据集编号不一致')
    names = manifest.get('names')
    if not isinstance(names, list) or not names or any(not isinstance(n, str) or not n.strip() for n in names):
        raise ValueError('音频数据集类别表无效')
    if model and not str(model).startswith('@preset/') and not Path(model).is_file():
        raise ValueError('指定的起始音频模型不存在')

    samples = manifest.get('samples')
    if not isinstance(samples, list) or len(samples) < 2:
        raise ValueError('至少需要 2 条已标注音频样本（训练集和验证集各至少 1 条）')
    counts = {'train': 0, 'val': 0}
    seen_sha = {}
    for sample in samples:
        split = sample.get('split')
        if split not in counts:
            raise ValueError('音频样本缺少有效 train/val 划分')
        audio_file = _child(root, sample.get('path'))
        if not audio_file.is_file() or audio_file.suffix.lower() not in ALLOWED_EXT or audio_file.stat().st_size <= 0:
            raise ValueError('音频样本缺失、为空或格式不支持：{}'.format(sample.get('path')))
        sha = sample.get('sha256')
        if sha:
            prev = seen_sha.setdefault(sha, split)
            if prev != split:
                raise ValueError('相同内容的音频同时出现在训练集和验证集')
        target_file = _child(root, sample.get('target'))
        if not target_file.is_file():
            raise ValueError('缺少音频标注文件：{}'.format(sample.get('target')))
        targets = json.loads(target_file.read_text(encoding='utf-8'))
        if not isinstance(targets, list) or not targets:
            raise ValueError('音频样本标注为空：{}'.format(sample.get('id')))
        for item in targets:
            idx = item.get('classIndex')
            if not isinstance(idx, int) or idx < 0 or idx >= len(names):
                raise ValueError('音频标注类别编号越界：{}'.format(sample.get('id')))
            if annotation_type in TEXT_TASKS and not str(item.get('transcript') or '').strip():
                raise ValueError('文本类音频任务缺少原文标注：{}'.format(sample.get('id')))
            if annotation_type == 'speech_translation' and not str(item.get('translatedText') or '').strip():
                raise ValueError('语音翻译任务缺少译文标注：{}'.format(sample.get('id')))
        counts[split] += 1
    if counts['train'] < 1 or counts['val'] < 1:
        raise ValueError('训练集和验证集均至少需要 1 条有效音频样本')
    return {'train': counts['train'], 'val': counts['val'], 'nc': len(names)}
