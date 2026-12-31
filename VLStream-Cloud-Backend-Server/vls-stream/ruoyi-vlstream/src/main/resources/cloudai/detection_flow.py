"""One ordered pass over a captured frame. External model credentials stay on VLS."""
import asyncio
import base64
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


def tracking_members(rule):
    """One counter per spatial member. Original snapshots put the first geometry on the binding."""
    if not rule.get('steps'):
        return {}
    node = rule['steps'][0]
    tracked = {}
    for index, model in enumerate(node.get('models') or [node]):
        legacy = index == 0 and rule.get('lineCrossing')
        geometry = legacy or model.get('lineCrossing')
        if geometry:
            key = rule['bindingId'] if legacy else f"{rule['bindingId']}:{model['modelId']}"
            tracked[index] = (dict(model, modelIndex=index), geometry, key)
    return tracked


def transition_batches(transitions):
    """Combine simultaneous model transitions once. Retain separate zones within a model."""
    for offset in range(max((len(items) for items in transitions.values()), default=0)):
        key, boxes = [], {}
        for index, items in transitions.items():
            if offset < len(items):
                group, observations = items[offset]
                key.append((index, group))
                boxes[index] = observations
        yield tuple(key), boxes


def combine(step, results):
    if not step.get('models'):
        return results[0]
    hits = [i for i, r in enumerate(results) if r['hit']]
    chosen = next((i for i in hits if results[i].get('trigger')), hits[0] if hits else 0)
    hit = len(hits) == len(results) if step.get('match') == 'ALL' else bool(hits)
    return dict(results[chosen], hit=hit, modelIndex=chosen, results=results,
                uncertain=not hit and any(r.get('uncertain') for r in results),
                reason=(f"{len(hits)}/{len(results)} 个模型命中 · " + results[chosen]['reason'])[:240])


async def execute_steps(rule, evaluate, alert, halted):
    trace = []
    for index, step in enumerate(rule['steps']):
        if halted() or (index and step.get('when', 'HIT') != 'ALWAYS' and not trace[-1]['hit']):
            break
        results, evidence = [], []
        members = step.get('models') or [step]
        for pos, member in enumerate(members):
            if halted():
                return trace
            model = dict(member, modelIndex=pos) if len(members) > 1 else member
            try:
                result, boxes = await evaluate(index, model, list(trace))
            except Exception:
                if len(members) == 1:
                    raise
                result = dict(kind=member['kind'], modelName=member['modelName'], hit=False, confidence=0,
                              uncertain=True, failed=True, reason='模型调用失败')
                boxes = []
            results.append(result)
            evidence.append(boxes)
        if halted():
            break
        result = combine(step, results)
        trace.append(result)
        if result['hit'] and step.get('alert', index == len(rule['steps']) - 1):
            chosen = result.get('modelIndex', 0)
            await alert(index, members[chosen], list(trace), evidence[chosen])
    return trace


class SampleLog:
    """Per-second small-model feedback and per-call vision results. Share one preview per source slot."""
    def __init__(self, root):
        self.root, self.pending, self.seq = root, {}, 0
        self.preview_slots = {}

    def record(self, rule, index, member, window, result, started, count, mode):
        finished = int(time.time() * 1000)
        key = (rule['bindingId'], index, member.get('modelIndex', 0),
               self.seq if mode != 'FRAME' else window.at // 1000, finished // 1000)
        row = self.pending.get(key)
        if not row:
            camera = rule.get('cameraKey', rule['bindingId'])
            preview = ''
            if self.preview_slots.get(camera, -1) < window.at // 3000:
                self.preview_slots[camera] = window.at // 3000
                preview = self.thumbnail(window)
            row = dict(bindingId=key[0], revision=rule['revision'], stepIndex=index, modelIndex=key[2],
                       capturedAt=window.at, startedAt=started, finishedAt=finished, mode=mode, timestamps=[],
                       preview=preview, frames=0, calls=0, hits=0, elapsed=0, failed=0)
            self.pending[key] = row
        if mode == 'FRAME':
            row['timestamps'].extend([window.at] * count)
        elif count:
            row['timestamps'] = window.input_times
        row['lastCapturedAt'] = window.at
        row['frames'] += count
        row['calls'] += 1
        row['hits'] += int(result.get('hit', False))
        row['failed'] += int(result.get('failed', False))
        row['elapsed'] += max(0, finished - started)
        row['finishedAt'] = finished
        # Prefer a hit over a later miss so a one-second rollup cannot contradict its hit count.
        if result.get('hit') or not row['hits']:
            # The representative result can belong to a later frame than this slot's thumbnail.
            row['feedbackAt'] = window.at
            row['feedback'] = result['reason'][:240]
            row['confidence'] = result.get('confidence')
            row['uncertain'] = bool(result.get('uncertain'))
        self.seq += 1
        row['seq'] = self.seq
        while len(self.pending) > 640:
            del self.pending[next(iter(self.pending))]

    @staticmethod
    def thumbnail(window):
        import cv2
        try:
            image = window.frame
            height, width = image.shape[:2]
            scale = min(1., 176 / max(width, height))
            small = cv2.resize(image, (max(1, round(width * scale)), max(1, round(height * scale))))
            ok, encoded = cv2.imencode('.jpg', small, [cv2.IMWRITE_JPEG_QUALITY, 52])
            return base64.b64encode(encoded).decode('ascii') if ok else ''
        except Exception:
            return ''

    def flush(self, final=False):
        try:
            ack = self.root / 'sample-ack.json'
            if ack.is_file():
                upto = int(json.loads(ack.read_text())['seq'])
                self.pending = {k: v for k, v in self.pending.items() if v['seq'] > upto}
            second = int(time.time())
            rows = [v for k, v in self.pending.items() if final or k[-1] < second]
            atomic_json(self.root / 'samples.json', rows)
            return bool(rows)
        except (OSError, ValueError, KeyError):
            return False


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
            self.input_times = [ts for ts, _ in recent] + [self.at]
            self.input_count = len(self.input_times)
            return 0
        images = []
        self.input_times = []
        if mode != 'JEV' and recent:
            for i in range(min(3, len(recent))):
                ts, data = recent[i * len(recent) // 3]
                images.append(data)
                self.input_times.append(ts)
        self.input_times.append(self.at)
        images.append(self.current)
        for i, data in enumerate(images):
            (directory / (str(i) + '.jpg')).write_bytes(data)
        self.input_count = len(images)
        return len(images)


async def ask(root, requests, window, rule, index, step, previous, halted, timeout=140):
    request_id = uuid.uuid4().hex
    directory = root / 'flow' / request_id
    directory.mkdir(mode=0o700, parents=True)
    try:
        count = await asyncio.to_thread(window.prepare, directory, step['inputMode'])
        atomic_json(directory / 'request.json', dict(id=request_id, bindingId=rule['bindingId'],
                    revision=rule['revision'], capturedAt=window.at, stepIndex=index, modelIndex=step.get('modelIndex', 0),
                    previous=previous, frames=count))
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
