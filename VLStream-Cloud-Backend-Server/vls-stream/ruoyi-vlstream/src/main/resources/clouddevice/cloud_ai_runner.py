"""Linux GPU inference process. Status is based on frames/inference and verified process exit."""
import asyncio
import fcntl
import json
import os
from pathlib import Path
import re
import signal
import shutil
import stat
import subprocess
import sys
import threading
import time
import uuid
from cloud_ai_media import atomic_json, digest, file_evidence, FrameHistory, ReportIntervals, encode_clip, save_event_images
from flow_inference import infer, load_weight
from detection_flow import (FlowWindow, ask, execute_steps, small_result, passage_result, combine,
                            SampleLog, tracking_members, transition_batches)
from line_crossing import LineCounter, PassageOutbox
from gpu_shared_queue import context, confirmed_exit, process_alive, read_json, verify_physical_gpu

FINAL = {'COMPLETED', 'FAILED', 'CANCELLED', 'SKIPPED'}


def now():
    return int(time.time() * 1000)


def process_start():
    return Path('/proc/self/stat').read_text().rsplit(')', 1)[1].split()[19]


def load_config(path):
    path = Path(path).resolve()
    value = read_json(path)
    if path.name != 'job.json' or value.get('kind') != 'CLOUD_AI' or str(uuid.UUID(value['runId'])) != path.parent.name:
        raise ValueError('INVALID_RUN_IDENTITY')
    if type(value.get('gpuIndex')) is not int or not 0 <= value['gpuIndex'] <= 15:
        raise ValueError('INVALID_GPU_INDEX')
    return path.parent, value


def cancelled(root):
    return (root / 'cancel.json').exists()


def expired(config):
    return config.get('plannedEnd') is not None and now() >= config['plannedEnd']


def manifest(root):
    return read_json(root / 'manifest.json') or {'events': []}


def pending_manifest(root):
    acknowledged = set(read_json(root / 'acknowledged.json').get('events', []))
    return {'events': [entry for entry in manifest(root)['events'] if entry['id'] not in acknowledged]}


def final_result(root, state, message):
    current = manifest(root)
    for entry in current['events']:
        metadata = root / 'events' / entry['id'] / 'event.json'
        event = read_json(metadata)
        if event and event.get('mediaState') == 'PENDING':
            event.update(mediaState='FAILED', mediaError='执行结束前未完成告警录像')
            atomic_json(metadata, event)
    atomic_json(root / 'manifest.json', current)
    atomic_json(root / 'result.json', dict(kind='CLOUD_AI', state=state, message=message, endedAt=now(),
        eventCount=len(current['events']), manifestSha256=digest(root / 'manifest.json')))


def process_status(root):
    state = read_json(root / 'state.json') or read_json(root / 'launch.json')
    alive = process_alive(state.get('supervisorPid'), state.get('supervisorStart'))
    result = read_json(root / 'result.json')
    if result:
        try:
            with confirmed_exit(root):
                return dict(result, exited=True, detail=state, manifest=pending_manifest(root))
        except (BlockingIOError, ValueError):
            return dict(state='STOPPING', message='等待进程退出和资源释放', exited=False, detail=state, manifest=pending_manifest(root))
    if alive:
        stale = now() - state.get('heartbeatAt', 0) > 30000
        return dict(state=state.get('state', 'PREPARING') if not stale else 'UNKNOWN', message=state.get('message', '') if not stale else '执行器心跳中断，等待恢复或确认退出',
                    exited=False, detail=state, manifest=pending_manifest(root))
    # Never restart a process that was already admitted. Recover a durable failed terminal proof.
    if state.get('supervisorPid'):
        with confirmed_exit(root):
            for entry in manifest(root)['events']:
                metadata = root / 'events' / entry['id'] / 'event.json'
                event = read_json(metadata)
                if event and event.get('mediaState') == 'PENDING':
                    event.update(mediaState='FAILED', mediaError='执行器异常退出，录像未完成')
                    atomic_json(metadata, event)
            final_result(root, 'FAILED', '执行器异常退出，已确认进程结束')
        return process_status(root)
    return dict(state='NEW', exited=True, detail=state, manifest=pending_manifest(root))


def status(root):
    return dict(process_status(root), **PassageOutbox.read(root))


def refreshed_source(root, original):
    try:
        sources = read_json(root / 'sources.json')
        if isinstance(sources, list):
            return next((source for source in sources if source.get('grantId') == original['grantId']), original)
    except (OSError, ValueError):
        pass
    return original


async def source_loop(root, original, history, detail, stop):
    from camera_rtc_receiver import CameraRtcReceiver
    from aiortc.contrib.media import MediaPlayer
    generation = 0
    while not stop.is_set():
        player = None
        generation += 1

        def receive(frame, session=generation):
            history.receive(frame)
            detail['frameGeneration'] = session

        try:
            source = refreshed_source(root, original)
            detail.update(state='CONNECTING', message='正在连接视频源')
            if source['type'] == 'CAMERA_RTC':
                receiver = CameraRtcReceiver(source['socketUrl'], source['cameraId'], receive,
                    lambda value: detail.update(sourceState=value), ice_attempt=detail.get('failures', 0))
                await receiver.run(stop)
            elif source['type'] in {'RTSP', 'RTMP', 'HTTP', 'MEDIA'}:
                # open and teardown can block up to the configured FFmpeg network timeout.
                options = {'rw_timeout': '10000000', 'protocol_whitelist': 'http,https,tcp,tls,udp,rtsp,rtp,rtmp,rtmps,crypto,srt'}
                if source['type'] == 'RTSP':
                    options['rtsp_transport'] = 'tcp'
                opening = asyncio.create_task(asyncio.to_thread(MediaPlayer, source['url'],
                    format='rtsp' if source['type'] == 'RTSP' else None, options=options, timeout=10))
                try:
                    player = await asyncio.shield(opening)
                except asyncio.CancelledError:
                    # Wait for the bounded native open, then finally closes the resulting decoder.
                    try:
                        player = await opening
                    except Exception:
                        pass
                    raise
                if player.video is None:
                    raise RuntimeError('NO_VIDEO_TRACK')
                check_source_at = time.monotonic() + 2
                while not stop.is_set():
                    frame = await asyncio.wait_for(player.video.recv(), 20)
                    receive(frame)
                    if time.monotonic() >= check_source_at:
                        check_source_at = time.monotonic() + 2
                        if refreshed_source(root, original).get('url') != source['url']:
                            break
            else:
                raise ValueError('UNSUPPORTED_SOURCE')
        except asyncio.CancelledError:
            raise
        except Exception:
            # Never persist library exception messages that can contain source credentials.
            detail.update(state='RECONNECTING', message='视频连接中断，正在重连', failures=detail.get('failures', 0) + 1)
            try:
                await asyncio.wait_for(stop.wait(), 3)
            except asyncio.TimeoutError:
                pass
        finally:
            if player:
                if player.audio:
                    await asyncio.to_thread(player.audio.stop)
                if player.video:
                    await asyncio.to_thread(player.video.stop)



def binding_rule(config, camera, model):
    return next((rule for rule in config['rules'] if rule['cameraKey'] == camera and rule.get('modelId') == model), None)


def inference_classes(rule, counting):
    alerts = rule['classes']
    if not counting:
        return alerts or None
    targets = {zone['classId'] for zone in counting.get('zones', [])}
    if 'ax' in counting:
        targets.add(counting['classId'])
    if not counting['keepAlerts']:
        return sorted(targets)
    return sorted(set(alerts) | targets) if alerts else None


def alert_batches(intervals, key, rule, detected, zone_alerts, at):
    """Archive each zone independently, coalescing a matching full-frame alert on this frame."""
    model, seconds = rule['modelId'], rule['reportInterval']
    covered = set()
    for zone_id, entries in zone_alerts.items():
        scope = (model, zone_id)
        eligible = intervals.eligible(key, scope, entries, at, seconds)
        if eligible:
            yield eligible
            intervals.recorded(key, scope, eligible, at)
            covered.update((item['classId'], tuple(item['box'])) for item in eligible if 'box' in item)
    counting = rule.get('lineCrossing')
    if counting:
        if not counting['keepAlerts']:
            return
        if rule['classes']:
            detected = [item for item in detected if item['classId'] in rule['classes']]
    eligible = intervals.eligible(key, model, detected, at, seconds)
    remaining = [item for item in eligible if (item['classId'], tuple(item['box'])) not in covered]
    if remaining:
        yield remaining
    intervals.recorded(key, model, eligible, at)


def bound_event_labels(event):
    # CloudDeviceWorker accepts a 1 MiB event.json, including the later clip descriptor.
    # A custom model's complete label map can already consume that budget by itself.
    if len(json.dumps(event, ensure_ascii=False, separators=(',', ':')).encode('utf-8')) > 1024 * 1024 - 4096:
        used = {str(item['classId']) for item in event['detections']}
        event['labels'] = {key: event['labels'][key][:255] for key in used}


def check_event_capacity(manifest_value, acknowledged):
    count = len(manifest_value['events'])
    if count >= 10000:
        raise RuntimeError('EVENT_STORAGE_LIMIT')
    if count - len(acknowledged) >= 200:
        raise RuntimeError('EVIDENCE_BACKLOG_LIMIT')


def prune_archived(root, value):
    # Only the backend's durable archive acknowledgement permits deletion.
    with open(root / 'acknowledged.lock', 'a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        acknowledged = set(read_json(root / 'acknowledged.json').get('events', []))
        done = [entry for entry in value['events'] if entry['id'] in acknowledged]
        for entry in done:
            event_id = str(uuid.UUID(entry['id']))
            directory = root / 'events' / event_id
            if directory.exists():
                if directory.is_symlink():
                    raise ValueError('INVALID_EVENT_DIRECTORY')
                shutil.rmtree(directory)
        value['events'] = [entry for entry in value['events'] if entry['id'] not in acknowledged]
        atomic_json(root / 'manifest.json', value)
        atomic_json(root / 'acknowledged.json', {'events': []})


async def detect(root, config, base_state):
    import torch
    import ultralytics
    if not torch.cuda.is_available() or torch.cuda.device_count() != 1:
        raise RuntimeError('CUDA_NOT_AVAILABLE')
    if ultralytics.__version__ != '8.3.240':
        raise RuntimeError('SMALL_MODEL_RUNTIME_VERSION_MISMATCH')
    # Explicit CUDA use; no CPU fallback that could falsely report a GPU task as healthy.
    models = []
    for fixed in config['models']:
        path = root / 'models' / (fixed['modelId'] + '.pt')
        if not path.is_file() or digest(path) != fixed['sha256']:
            raise RuntimeError('MODEL_CHECKSUM_MISMATCH')
        models.append((fixed, load_weight(fixed, path)))
    if config.get('reviewStep'):
        # A device already captured the event. Never pull the device stream or publish a second alarm.
        import cv2
        step = config['reviewStep']
        members = step.get('models') or [step]
        if [m['modelId'] for m in members] != [m[0]['modelId'] for m in models]:
            raise RuntimeError('REVIEW_MODEL_MISMATCH')
        frame_file = root / 'review.jpg'
        if digest(frame_file) != config['frameDigest']:
            raise RuntimeError('REVIEW_FRAME_MISMATCH')
        frame = cv2.imread(str(frame_file))
        if frame is None:
            raise RuntimeError('REVIEW_FRAME_INVALID')
        if cancelled(root):
            return 'CANCELLED'
        decisions = []
        for member, (fixed, model) in zip(members, models):
            boxes = await asyncio.to_thread(infer, model, frame, member, fixed['labels'])
            decisions.append(small_result(member, fixed['labels'], boxes))
        atomic_json(root / 'state.json', dict(base_state, state='RUNNING', startedAt=now(), heartbeatAt=now(),
            reviewResult=combine(step, decisions)))
        return 'COMPLETED'
    captures = {source['grantId']: FrameHistory(config['preSeconds'] + config['postSeconds'] + 15) for source in config['cameras']}
    details = {source['grantId']: dict(name=source.get('name'), state='CONNECTING', inferences=0, failures=0) for source in config['cameras']}
    stop = asyncio.Event()
    sources = [asyncio.create_task(source_loop(root, source, captures[source['grantId']], details[source['grantId']], stop)) for source in config['cameras']]
    intervals, pending, last_inference, pairs = ReportIntervals(), [], {}, {}
    tracking = {r['bindingId']: tracking_members(r) for r in config['rules'] if r.get('steps')}
    counters = {r['bindingId']: LineCounter(r['lineCrossing']) for r in config['rules']
                if not r.get('steps') and r.get('lineCrossing')}
    for members in tracking.values():
        for _, geometry, counter_id in members.values():
            counters[counter_id] = LineCounter(geometry)
    outbox = PassageOutbox(root) if counters else None
    counted_frames = {}
    total_events = 0
    last_prune = 0
    start, deadline = None, config.get('plannedEnd')
    preparing_at = now()
    manifest_value = manifest(root)
    flow_rules = [rule for rule in config['rules'] if rule.get('steps')]
    weights = {fixed['modelId']: (fixed, model) for fixed, model in models}
    flow_jobs, requests, flow_intervals, windows, waiting_clips = {}, set(), {}, {}, {}
    gpu = asyncio.Lock()
    failures = {}

    def halted():
        return stop.is_set() or cancelled(root) or deadline is not None and now() >= deadline

    def success(key, pair_key, model_id, name):
        nonlocal start, deadline
        if start is None:
            start = now()
            if config.get('durationSeconds'):
                deadline = start + config['durationSeconds'] * 1000
        details[key].update(state='RUNNING', message='画面与检测正常', inferences=details[key]['inferences'] + 1)
        pairs[pair_key] = dict(cameraKey=key, modelId=model_id, name=name, lastInferenceAt=now(),
            count=pairs.get(pair_key, {}).get('count', 0) + 1)

    async def predict(model, frame, confidence, classes):
        async with gpu:
            if halted():
                return []
            result = await asyncio.to_thread(model.predict, source=frame, device=0, conf=confidence,
                classes=classes, verbose=False, max_det=300)
        return [dict(classId=int(box.cls.item()), confidence=round(float(box.conf.item()), 5),
            box=[round(float(number), 2) for number in box.xyxy[0].tolist()]) for box in result[0].boxes]

    async def emit(key, frame, frame_at, fixed, eligible, extra=None, window=None):
        nonlocal total_events
        event_id = str(uuid.uuid4())
        directory = root / 'events' / event_id
        directory.mkdir(parents=True, mode=0o700)
        await asyncio.to_thread(save_event_images, directory, frame, eligible)
        eligible = [{k: v for k, v in hit.items() if k != '_contours'} for hit in eligible]
        check_event_capacity(manifest_value, read_json(root / 'acknowledged.json').get('events', []))
        event = dict(id=event_id, cameraKey=key, modelId=fixed['modelId'], detectedAt=frame_at, detections=eligible,
            cameraName=details[key]['name'], modelName=fixed['name'], labels=fixed['labels'], mediaState='PENDING',
            requestedPreSeconds=fixed['preSeconds'], requestedPostSeconds=fixed['postSeconds'],
            bindingId=fixed['bindingId'],
            files={role: file_evidence(directory / (role + '.jpg')) for role in ('original', 'annotated')})
        if eligible and eligible[0].get('observation'):
            event['observation'] = {k: v for k, v in eligible[0].items() if k != 'observation'}
            event['detections'] = []
        if extra:
            event.update(extra)
        bound_event_labels(event)
        atomic_json(directory / 'event.json', event)
        manifest_value['events'].append(dict(id=event_id))
        total_events += 1
        atomic_json(root / 'manifest.json', manifest_value)
        pending.append(event)
        if window:
            waiting_clips[event_id] = window

    samples = SampleLog(root)

    async def run_flow(key, rule, window, job_id, trigger_key=None, trigger_boxes=None):
        binding = rule['bindingId']

        async def evaluate(index, step, previous):
            started = now()
            mode = step.get('inputMode', 'FRAME')
            window.input_count = 1
            try:
                decision, boxes = await detect_member(index, step, previous)
            except Exception:
                samples.record(rule, index, step, window, dict(failed=True, reason='模型调用失败'), started, 0, mode)
                raise
            if not (index == 0 and step.get('modelIndex', 0) in tracking[binding]):
                samples.record(rule, index, step, window, decision, started, window.input_count, mode)
            return decision, boxes

        async def detect_member(index, step, previous):
            position = step.get('modelIndex', 0)
            if index == 0 and position in tracking[binding]:
                labels = weights[step['modelId']][0]['labels']
                boxes = trigger_boxes.get(position, [])
                if not boxes:
                    return small_result(step, labels, []), []
                return passage_result(step, labels, boxes, tracking[binding][position][1]), boxes
            if step['kind'] == 'SMALL':
                fixed, model = weights[step['modelId']]
                async with gpu:
                    if halted():
                        raise asyncio.CancelledError()
                    boxes = await asyncio.to_thread(infer, model, window.frame, step, fixed['labels'])
                decision = small_result(step, fixed['labels'], boxes)
            else:
                decision, boxes = await ask(root, requests, window, rule, index, step, previous, halted)
            success(key, binding, binding, rule['name'])
            return decision, boxes

        async def report(index, step, trace, boxes):
            interval = binding, index, trigger_key
            if window.at - flow_intervals.get(interval, -86400001) < step['reportInterval'] * 1000:
                return
            model_id = step.get('modelId', step.get('providerId'))
            labels = weights[model_id][0]['labels'] if step['kind'] == 'SMALL' else {}
            fixed = dict(rule, name=step['modelName'], modelId=model_id, labels=labels)
            extra = dict(flowName=rule['name'], flowRevision=rule['revision'], stepNumber=index + 1,
                kind=step['kind'], trace=trace, confidence=trace[-1]['confidence'], reason=trace[-1]['reason'])
            flow_intervals[interval] = window.at
            try:
                await emit(key, window.frame, window.at, fixed, boxes, extra, window)
            except Exception:
                if flow_intervals.get(interval) == window.at:
                    flow_intervals.pop(interval, None)
                raise

        try:
            await execute_steps(rule, evaluate, report, halted)
            failures.pop(binding, None)
        except Exception:
            failures[binding] = now()
            details[key].update(message='检测步骤执行失败，等待下一次采样', failures=details[key].get('failures', 0) + 1)
        finally:
            windows.pop(job_id, None)
            flow_jobs.pop(job_id, None)
            # Evidence stores compressed frames, never hold decoded frames throughout the post-roll.
            window.frame = None

    async def heartbeat():
        while not stop.is_set():
            instant = now()
            for key, history in captures.items():
                details[key]['receivedFrames'] = history.received
                details[key]['lastFrameAt'] = history.latest[0] if history.latest else None
            live = [key for key, history in captures.items() if history.latest and instant - history.latest[0] < 15000]
            state = 'PREPARING' if start is None else 'RUNNING' if len(live) == len(captures) else 'DEGRADED'
            if failures:
                state = 'DEGRADED'
            if cancelled(root) or deadline is not None and instant >= deadline:
                state = 'STOPPING'
            atomic_json(root / 'state.json', dict(base_state, state=state, message='部分流程执行失败，等待重试' if failures else '检测执行中' if state == 'RUNNING' else '等待画面或证据收尾',
                samplesReady=samples.flush(), flowRequests=sorted(requests), failedFlows=sorted(failures),
                heartbeatAt=instant, startedAt=start, deadline=deadline, cameras=list(details.values()), pairs=list(pairs.values()), eventCount=total_events))
            bound = deadline
            stop_request = read_json(root / 'cancel.json').get('at')
            if stop_request:
                bound = min(bound, stop_request) if bound else stop_request
            if bound is not None and instant > bound + (config['postSeconds'] + 90) * 1000:
                # A stuck GPU call must not hold this task forever. CLI status proves exit before release.
                os._exit(74)
            await asyncio.sleep(2)

    async def finish_clips(force=False):
        for event in list(pending):
            if not force and now() < event['detectedAt'] + event['requestedPostSeconds'] * 1000:
                continue
            directory = root / 'events' / event['id']
            window = waiting_clips.pop(event['id'], None)
            frames = window.evidence() if window else captures[event['cameraKey']].between(event['detectedAt'] - event['requestedPreSeconds'] * 1000,
                                                        event['detectedAt'] + event['requestedPostSeconds'] * 1000)
            try:
                video = directory / 'video.mp4'
                event.update(await asyncio.to_thread(encode_clip, video, frames, event['detectedAt'], event['requestedPreSeconds'], event['requestedPostSeconds']))
                event['files']['video'] = file_evidence(video)
            except Exception:
                event.update(mediaState='FAILED', mediaError='告警录像生成失败或可用帧不足')
            atomic_json(directory / 'event.json', event)
            pending.remove(event)

    heart = asyncio.create_task(heartbeat())
    final = 'FAILED'
    try:
        while True:
            instant = now()
            if cancelled(root):
                final = 'CANCELLED'
                break
            if deadline is not None and instant >= deadline:
                final = 'COMPLETED' if start is not None else 'SKIPPED'
                break
            if instant - last_prune > 10000:
                prune_archived(root, manifest_value)
                last_prune = instant
            for window in list(windows.values()):
                window.collect(instant)
            await finish_clips()
            acknowledged = read_json(root / 'acknowledged.json').get('events', [])
            check_event_capacity(manifest_value, acknowledged)
            for key, history in captures.items():
                latest = history.latest
                if not latest or instant - latest[0] > 15000:
                    continue
                frame_at, frame = latest
                frame_generation = details[key].get('frameGeneration', 0)
                for rule in flow_rules:
                    binding = rule['bindingId']
                    counting = tracking[binding]
                    if rule['cameraKey'] != key or binding in flow_jobs:
                        continue
                    fps = max(8, rule['sampleFps']) if counting else rule['sampleFps']
                    if (instant - last_inference.get(binding, 0) < 1000 / fps
                            or counted_frames.get(binding) == (frame_generation, frame_at)):
                        continue
                    last_inference[binding] = instant
                    counted_frames[binding] = (frame_generation, frame_at)
                    triggers = [(None, None)]
                    if counting:
                        # Track continuously, even while a previous crossing awaits a slow review.
                        transitions = {}
                        height, width = frame.shape[:2]
                        tracked_window = FlowWindow(history, frame, frame_at, 0, 0)
                        for position, (member, geometry, counter_id) in counting.items():
                            fixed, model = weights[member['modelId']]
                            observed_at = now()
                            detected = await predict(model, frame, member['confidence'], inference_classes(member, geometry))
                            success(key, binding, binding, rule['name'])
                            counter = counters[counter_id]
                            crossings = counter.observe(detected, frame_at, width, height, frame_generation, frame)
                            outbox.observe(counter_id, counter.line_class, frame_at, crossings, geometry.get('zones', []))
                            groups = transitions[position] = list(counter.triggers())
                            observed = (passage_result(member, fixed['labels'], groups[0][1], geometry)
                                        if groups else dict(hit=False, reason='未触发过线或区域规则'))
                            samples.record(rule, 0, member, tracked_window, observed, observed_at, 1, 'FRAME')
                        triggers = transition_batches(transitions)
                    elif instant - failures.get(binding, -60000) < 30000:
                        continue
                    for trigger_key, boxes in triggers:
                        if len(windows) >= 32:
                            if counting:
                                failures[binding] = instant
                            break
                        job_id = (binding, frame_generation, frame_at, trigger_key) if counting else binding
                        window = FlowWindow(history, frame, frame_at, rule['preSeconds'], rule['postSeconds'])
                        windows[job_id] = window
                        flow_jobs[job_id] = asyncio.create_task(run_flow(key, rule, window, job_id, trigger_key, boxes))
                for fixed, model in models:
                    if cancelled(root) or deadline is not None and now() >= deadline:
                        break
                    pair_key = key + ':' + fixed['modelId']
                    rule = binding_rule(config, key, fixed['modelId'])
                    if rule is None:
                        continue
                    counting = rule.get('lineCrossing')
                    sample_fps = max(8, rule['sampleFps']) if counting else rule['sampleFps']
                    if instant - last_inference.get(pair_key, 0) < 1000 / sample_fps:
                        continue
                    if counting and counted_frames.get(pair_key) == (frame_generation, frame_at):
                        continue
                    fixed = dict(fixed, **rule)
                    last_inference[pair_key] = instant
                    detected = await predict(model, frame, fixed['confidence'], inference_classes(rule, counting))
                    success(key, pair_key, fixed['modelId'], fixed['name'])
                    zone_alerts = {}
                    if counting:
                        counted_frames[pair_key] = (frame_generation, frame_at)
                        height, width = frame.shape[:2]
                        binding = rule['bindingId']
                        counter = counters[binding]
                        crossings = counter.observe(detected, frame_at, width, height, frame_generation, frame)
                        outbox.observe(binding, counter.line_class, frame_at, crossings, counting.get('zones', []))
                        zone_alerts = counter.zone_alerts
                    for eligible in alert_batches(intervals, key, rule, detected, zone_alerts, frame_at):
                        await emit(key, frame, frame_at, fixed, eligible)
            await asyncio.sleep(.02)
        if final == 'COMPLETED' and (len(pairs) != len(config['rules']) or failures or any(not item.latest or now() - item.latest[0] > 15000 for item in captures.values())):
            final = 'FAILED'
    finally:
        for job in flow_jobs.values():
            job.cancel()
        await asyncio.gather(*flow_jobs.values(), return_exceptions=True)
        if outbox:
            outbox.close()
        # Keep only capture alive for the already reported alerts' post-event evidence.
        tail_until = min(now() + config['postSeconds'] * 1000,
            max([event['detectedAt'] + event['requestedPostSeconds'] * 1000 for event in pending] or [now()]))
        while pending and now() < tail_until:
            await finish_clips()
            await asyncio.sleep(.2)
        await finish_clips(force=True)
        stop.set()
        for task in sources:
            task.cancel()
        await asyncio.gather(*sources, return_exceptions=True)
        heart.cancel()
        await asyncio.gather(heart, return_exceptions=True)
        if samples.flush(final=True):
            atomic_json(root / 'state.json', dict(read_json(root / 'state.json'), samplesReady=True))
    return final


def watchdog(root, config, stopped):
    # Independent of the event loop: a native codec or plotting call can block it.
    while not stopped.wait(2):
        state = read_json(root / 'state.json')
        bound = state.get('deadline') or config.get('plannedEnd')
        requested = read_json(root / 'cancel.json').get('at')
        if requested:
            bound = min(bound, requested) if bound else requested
        if now() - state.get('heartbeatAt', now()) > 120000 or bound is not None and now() > bound + (config['postSeconds'] + 90) * 1000:
            os._exit(74)


def serve(root, config):
    os.umask(0o077)
    with os.fdopen(os.open(root / 'run.lock', os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600), 'a') as run_lock:
        try:
            fcntl.flock(run_lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return
        if (root / 'result.json').exists():
            return
        base = dict(supervisorPid=os.getpid(), supervisorStart=process_start(), heartbeatAt=now(), state='QUEUED', message='等待GPU资源')
        atomic_json(root / 'state.json', base)
        queue = ticket = None
        claimed = False
        gpu_descriptor = None
        watchdog_stopped = threading.Event()
        try:
            if abs(config['dispatchedAt'] - now()) > 120000:
                raise RuntimeError('GPU_CLOCK_SKEW_OR_STALE_DISPATCH')
            if config.get('sharedQueue'):
                queue, ticket = context(config, root)
                verify_physical_gpu({'gpuIndex': config['gpuIndex'], 'gpuUuid': config['sharedQueue']['gpuUuid']})
                queue.register([ticket])
            gpu_path = '/tmp/.vlstream-gpu-{}.lock'.format(config['gpuIndex'])
            gpu_descriptor = os.open(gpu_path, os.O_CREAT | os.O_RDWR | os.O_NOFOLLOW, 0o600)
            info = os.fstat(gpu_descriptor)
            if not stat.S_ISREG(info.st_mode) or info.st_uid != os.geteuid() or info.st_nlink != 1:
                raise RuntimeError('GPU_LOCK_IDENTITY_INVALID')
            while True:
                if cancelled(root) or expired(config):
                    final_result(root, 'CANCELLED' if cancelled(root) else 'SKIPPED', '等待期间停止或窗口已结束')
                    return
                held = False
                try:
                    fcntl.flock(gpu_descriptor, fcntl.LOCK_EX | fcntl.LOCK_NB)
                    held = True
                    busy = subprocess.run(['nvidia-smi', '-i', str(config['gpuIndex']), '--query-compute-apps=pid', '--format=csv,noheader,nounits'],
                        capture_output=True, text=True, timeout=15, check=True).stdout.strip()
                    if not busy and (queue is None or queue.claim(ticket)):
                        claimed = True
                        break
                except BlockingIOError:
                    pass
                if held:
                    fcntl.flock(gpu_descriptor, fcntl.LOCK_UN)
                atomic_json(root / 'state.json', dict(base, heartbeatAt=now()))
                time.sleep(2)
            os.environ['CUDA_VISIBLE_DEVICES'] = str(config['gpuIndex'])
            (root / 'yolo-config').mkdir(exist_ok=True)
            os.environ['YOLO_CONFIG_DIR'] = str(root / 'yolo-config')
            if config.get('sourceHandshake'):
                source_deadline = now() + 180000
                base['needsSources'] = True
                while True:
                    if cancelled(root) or expired(config):
                        final_result(root, 'CANCELLED' if cancelled(root) else 'SKIPPED', '准备视频源期间停止或窗口结束')
                        return
                    prepared = read_json(root / 'sources.json')
                    if isinstance(prepared, list) and {item.get('grantId') for item in prepared} == {item['grantId'] for item in config['cameras']}:
                        config['cameras'] = prepared
                        break
                    if now() >= source_deadline:
                        raise RuntimeError('MEDIA_SOURCE_PREPARATION_TIMEOUT')
                    atomic_json(root / 'state.json', dict(base, state='PREPARING', heartbeatAt=now(), message='GPU 已就绪，正在准备设备视频源'))
                    time.sleep(2)
            atomic_json(root / 'state.json', dict(base, state='PREPARING', heartbeatAt=now(), message='加载固定模型并连接摄像机'))
            threading.Thread(target=watchdog, args=(root, config, watchdog_stopped), daemon=True).start()
            final = asyncio.run(detect(root, config, base))
            final_result(root, final, {'COMPLETED': '按计划完成检测', 'CANCELLED': '已停止检测', 'SKIPPED': '窗口结束前未进入检测', 'FAILED': '部分摄像机或模型未正常完成检测'}[final])
        except Exception as error:
            # Only our enumerated codes are persisted; third-party messages may expose source secrets.
            code = str(error) if re.fullmatch('[A-Z_]{3,80}', str(error)) else type(error).__name__
            final_result(root, 'FAILED', '检测执行失败：' + code)
        finally:
            watchdog_stopped.set()
            if config.get('reviewStep'):
                (root / 'review.jpg').unlink(missing_ok=True)
            try:
                if queue is not None and claimed:
                    queue.archiving(ticket)
            finally:
                if gpu_descriptor is not None:
                    os.close(gpu_descriptor)


def main():
    action, path = sys.argv[1:3]
    root, config = load_config(path)
    if action == 'serve':
        serve(root, config)
        return
    if action == 'start':
        with open(root / 'start.lock', 'a') as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            current = status(root)
            if current['state'] == 'NEW':
                with open(root / 'runner.log', 'ab', buffering=0) as log:
                    child = subprocess.Popen([sys.executable, str(root / 'cloud_ai_runner.py'), 'serve', str(root / 'job.json')],
                        cwd=str(root), stdin=subprocess.DEVNULL, stdout=log, stderr=log, start_new_session=True, close_fds=True)
                    # Parent admission marker closes the race before a second scanner can start the same task.
                    start_id = None
                    for _ in range(50):
                        try:
                            start_id = Path('/proc/{}/stat'.format(child.pid)).read_text().rsplit(')', 1)[1].split()[19]
                            break
                        except OSError:
                            time.sleep(.01)
                    atomic_json(root / 'launch.json', dict(supervisorPid=child.pid, supervisorStart=start_id, heartbeatAt=now(), state='QUEUED'))
    elif action == 'cancel':
        if not cancelled(root):
            atomic_json(root / 'cancel.json', dict(at=now()))
        with open(root / 'start.lock', 'a') as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            if status(root)['state'] == 'NEW':
                with confirmed_exit(root):
                    final_result(root, 'CANCELLED', '在GPU执行前停止')
        state = read_json(root / 'state.json')
        requested = read_json(root / 'cancel.json').get('at', now())
        if now() - requested > (config['postSeconds'] + 60) * 1000 and process_alive(state.get('supervisorPid'), state.get('supervisorStart')):
            os.killpg(state['supervisorPid'], signal.SIGKILL)
    elif action == 'ack':
        event_id = sys.argv[3]
        if str(uuid.UUID(event_id)) != event_id:
            raise ValueError('INVALID_EVENT_ACK')
        if event_id not in {item['id'] for item in manifest(root)['events']}:
            print('VLS_CLOUD_AI=' + json.dumps(dict(acknowledged=event_id)))
            return
        with open(root / 'acknowledged.lock', 'a') as lock:
            fcntl.flock(lock, fcntl.LOCK_EX)
            acknowledged = set(read_json(root / 'acknowledged.json').get('events', []))
            acknowledged.add(event_id)
            atomic_json(root / 'acknowledged.json', dict(events=sorted(acknowledged)))
        print('VLS_CLOUD_AI=' + json.dumps(dict(acknowledged=event_id)))
        return
    elif action == 'ack-passages':
        PassageOutbox.acknowledge(root, int(sys.argv[3]))
    elif action == 'release':
        result = status(root)
        if not result.get('exited') or result['state'] not in FINAL:
            raise ValueError('EXIT_NOT_CONFIRMED')
        if result['passages'] or result['passageCoverage']:
            raise ValueError('PASSAGE_ARCHIVE_PENDING')
        queue, ticket = context(config, root)
        queue.release(ticket, dict(state='DETECTION_ARCHIVED', manifestSha256=result['manifestSha256'], eventCount=result['eventCount']))
    elif action != 'status':
        raise ValueError('UNKNOWN_ACTION')
    print('VLS_CLOUD_AI=' + json.dumps(status(root), ensure_ascii=False, separators=(',', ':')))


if __name__ == '__main__':
    main()
