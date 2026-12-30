"""One ordered pass over a captured frame. External model credentials stay on VLS."""
import asyncio
import json
import shutil
import time
import uuid

from cloud_ai_media import atomic_json, encode_clip


def jpeg(frame):
    import cv2
    height, width = frame.shape[:2]
    scale = min(1.0, 1600 / max(height, width))
    if scale < 1.0:
        frame = cv2.resize(frame, (round(width * scale), round(height * scale)), interpolation=cv2.INTER_AREA)
    ok, data = cv2.imencode('.jpg', frame, [cv2.IMWRITE_JPEG_QUALITY, 89])
    if not ok:
        raise RuntimeError('FLOW_FRAME_ENCODING_FAILED')
    return data.tobytes()


def small_result(step, labels, detections):
    counts = {}
    for item in detections:
        name = labels[str(item['classId'])]
        counts[name] = counts.get(name, 0) + 1
    task = step.get('annotationType', 'object_detection')
    reason = '、'.join(f'{name} × {count}' for name, count in counts.items())
    if task == 'image_classification':
        reason = '、'.join(counts)
    elif task in ('instance_segmentation', 'semantic_segmentation'):
        reason = '、'.join('{} 占 {:.2%}'.format(labels[str(d['classId'])], d['areaRatio']) for d in detections)
    return dict(kind='SMALL', modelName=step['modelName'], hit=bool(detections),
                confidence=max((d['confidence'] for d in detections), default=0.0),
                reason=(reason or '未达到命中条件')[:240])


def passage_result(step, labels, detections, geometry):
    """Reuse the tracked frame. Absence/change is a timed observation, without a fabricated box score."""
    first = detections[0]
    trigger = {key: first[key] for key in ('direction', 'classId', 'zoneId', 'zoneName', 'mode',
                                          'durationMs', 'observation') if key in first}
    if first.get('observation'):
        condition = '持续无人' if first['mode'] == 'absence' else '画面变化'
        reason = f"{first['zoneName']} · {condition} {first['durationMs'] // 1000} 秒"
        return dict(kind='SMALL', modelName=step['modelName'], hit=True, confidence=0, reason=reason, trigger=trigger)
    decision = small_result(step, labels, detections)
    if 'direction' in first:
        context = '过线进入' if first['direction'] == 'IN' else '过线离开'
    else:
        zone = next(z for z in geometry['zones'] if z['id'] == first['zoneId'])
        context = first['zoneName'] + ' · ' + zone.get('campusEvent', '入区')
    decision.update(trigger=trigger, reason=(context + ' · ' + decision['reason'])[:240])
    return decision


async def execute_steps(rule, evaluate, alert, halted):
    trace = []
    for index, step in enumerate(rule['steps']):
        if halted() or (index and step.get('when', 'HIT') != 'ALWAYS' and not trace[-1]['hit']):
            break
        result, boxes = await evaluate(index, step, list(trace))
        if halted():
            break
        trace.append(result)
        if result['hit'] and step.get('alert', index == len(rule['steps']) - 1):
            await alert(index, step, list(trace), boxes)
    return trace


class FlowWindow:
    """Hold references to the original JPEGs while waiting for slow remote decisions."""
    def __init__(self, history, frame, at, pre, post):
        self.frame, self.at, self.history = frame, at, history
        self.start, self.end = at - pre * 1000, at + post * 1000
        self.frames = history.between(at - max(5, pre) * 1000, at)
        self.current = None
        self.closed = False

    def collect(self, instant):
        if self.closed:
            return
        after = self.frames[-1][0] + 1 if self.frames else self.at
        self.frames.extend(self.history.between(after, min(self.end, instant)))
        self.closed = instant >= self.end

    def evidence(self):
        self.collect(self.end)
        return [(t, image) for t, image in self.frames if self.start <= t <= self.end]

    def prepare(self, directory, mode):
        if self.current is None:
            self.current = jpeg(self.frame)
        recent = [(t, image) for t, image in self.frames if self.at - 5000 <= t < self.at]
        if mode == 'VIDEO':
            encode_clip(directory / 'window.mp4', recent + [(self.at, self.current)], self.at, 5, 0)
            return 0
        images = []
        if mode != 'JEV' and recent:
            for i in range(min(3, len(recent))):
                images.append(recent[i * len(recent) // 3][1])
        images.append(self.current)
        for i, data in enumerate(images):
            (directory / (str(i) + '.jpg')).write_bytes(data)
        return len(images)


async def ask(root, requests, window, rule, index, step, previous, halted, timeout=140):
    request_id = uuid.uuid4().hex
    directory = root / 'flow' / request_id
    directory.mkdir(mode=0o700, parents=True)
    try:
        count = await asyncio.to_thread(window.prepare, directory, step['inputMode'])
        atomic_json(directory / 'request.json', dict(id=request_id, bindingId=rule['bindingId'],
                    revision=rule['revision'], capturedAt=window.at, stepIndex=index, previous=previous, frames=count))
        requests.add(request_id)
        deadline = time.monotonic() + timeout
        while time.monotonic() < deadline and not halted():
            answer = directory / 'answer.json'
            if answer.is_file():
                if answer.stat().st_size > 16384:
                    raise RuntimeError('FLOW_INVALID_ANSWER')
                data = json.loads(answer.read_text(encoding='utf-8'))
                if data.get('id') != request_id or 'result' not in data:
                    raise RuntimeError('FLOW_RELAY_FAILED')
                return data['result'], []
            await asyncio.sleep(.25)
        raise RuntimeError('FLOW_REQUEST_EXPIRED')
    finally:
        requests.discard(request_id)
        shutil.rmtree(directory, ignore_errors=True)
