"""GPU adapters for platform-trained visual tasks. Only JSON evidence leaves the runner."""
import math


BACKGROUND = {'background', 'bg', '背景', '背景类', '背景区域', '背景类别'}


def load_weight(fixed, path):
    kind = fixed.get('annotationType', 'object_detection')
    if kind == 'object_detection':
        from ultralytics import YOLO
        model = YOLO(str(path), task='detect')
        if model.task != 'detect':
            raise RuntimeError('MODEL_TASK_MISMATCH')
        names = model.names
        network = model
    else:
        from four_task_runtime import load_model
        model = load_model(kind, str(path), path.parent)
        names, network = model['names'], model['network']
    if isinstance(names, list):
        names = dict(enumerate(names))
    if {str(k): v for k, v in names.items()} != fixed['labels']:
        raise RuntimeError('MODEL_CLASS_CONTRACT_MISMATCH')
    network.to('cuda:0')
    return model


def accepts(step, labels, category, confidence):
    if not math.isfinite(confidence) or not 0 <= confidence <= 1 or str(category) not in labels:
        raise RuntimeError('MODEL_INVALID_RESULT')
    if confidence < step['confidence']:
        return False
    if step.get('classes'):
        return category in step['classes']
    if step.get('annotationType') in ('semantic_segmentation', 'instance_segmentation'):
        return labels[str(category)].strip().strip('_').casefold() not in BACKGROUND
    return True


def region(step, labels, category, score, mask):
    import cv2
    import numpy as np
    if not accepts(step, labels, category, score):
        return None
    ratio = float(np.count_nonzero(mask)) / mask.size
    if not ratio or ratio < step.get('minAreaRatio', .01):
        return None
    # Contours are for the local evidence image only. Never serialize an entire mask.
    contours, _ = cv2.findContours(mask.astype(np.uint8), cv2.RETR_LIST, cv2.CHAIN_APPROX_SIMPLE)
    return dict(classId=category, confidence=round(score, 5), areaRatio=round(ratio, 8), _contours=contours)


def semantic_regions(step, labels, classes, scores):
    import numpy as np
    result = []
    for category in np.unique(classes):
        mask = classes == category
        item = region(step, labels, int(category), float(scores[mask].mean()), mask)
        if item:
            result.append(item)
    return sorted(result, key=lambda d: d['confidence'], reverse=True)[:300]


def infer(model, frame, step, labels):
    kind = step.get('annotationType', 'object_detection')
    if kind == 'semantic_segmentation':
        from PIL import Image
        from four_task_runtime import semantic_prediction
        image = Image.fromarray(frame[:, :, ::-1])
        return semantic_regions(step, labels, *semantic_prediction(model, image))
    if kind == 'image_classification':
        output = model['network'].predict(source=frame, device=0, verbose=False)[0]
        category, score = int(output.probs.top1), float(output.probs.top1conf.item())
        if accepts(step, labels, category, score):
            return [dict(classId=category, confidence=round(score, 5))]
        return []
    instance = kind == 'instance_segmentation'
    network = model['network'] if instance else model
    output = network.predict(source=frame, device=0, conf=step['confidence'], classes=step.get('classes') or None,
                             retina_masks=instance, verbose=False, max_det=300)[0]
    result = []
    for i, box in enumerate(output.boxes):
        category, score = int(box.cls.item()), float(box.conf.item())
        if instance:
            if output.masks is None or len(output.masks.data) != len(output.boxes):
                raise RuntimeError('MODEL_MASK_MISMATCH')
            mask = output.masks.data[i].cpu().numpy() > .5
            if mask.shape != frame.shape[:2]:
                raise RuntimeError('MODEL_MASK_SIZE_MISMATCH')
            item = region(step, labels, category, score, mask)
            if item:
                result.append(item)
        elif accepts(step, labels, category, score):
            result.append(dict(classId=category, confidence=round(score, 5),
                               box=[round(float(n), 2) for n in box.xyxy[0].tolist()]))
    return result
