import test from 'node:test'
import assert from 'node:assert/strict'
import { createWindowHosting, initialHosting, hostingSource } from '../src/utils/videoSquareHosting.mjs'
import { createSpeaker, sampleVideo } from '../src/utils/videoSquareHostingMedia.mjs'
import { createAssistantHosting, sameVideoSource } from '../src/utils/assistantHosting.mjs'

const flush = () => new Promise(resolve => setImmediate(resolve))
const hit = { kind: 'MATCH', text: '看到木门', ticket: 'single-use' }
const clear = { kind: 'CLEAR', text: '未见木门' }
const unknown = { kind: 'UNKNOWN', text: '遮挡' }
const video = () => Object.assign(new EventTarget(), {
  videoWidth: 1920, videoHeight: 1080, readyState: 4, currentTime: 0,
  srcObject: { getVideoTracks: () => [{ readyState: 'live', enabled: true }] },
})

function fixture({ id = 1, seconds = 5, replies = [], speak, play, change = false, report, saveTurn, onAlert } = {}) {
  const state = initialHosting()
  const calls = [], spoken = [], clips = [], jobs = new Map()
  let time = 0, handle = 0, frames = 0
  const slot = { video: video(), number: id }
  state.seconds = seconds
  const source = { catalogId: 'ONVIF:' + id, rowId: String(id), protocol: 'ONVIF' }
  const session = createWindowHosting({
    state, source, report, saveTurn, onAlert, number: () => slot.number, resolveVideo: () => slot.video,
    capture(media) { assert.equal(media, slot.video); return id + '/frame-' + ++frames },
    analyze(data, signal) {
      calls.push({ ...data, signal, time })
      return replies.length ? replies.shift()() : clear
    },
    speech(data, signal) { spoken.push({ ...data, signal }); return speak ? speak() : { data: 'sample' } },
    play(clip, signal) { clips.push({ clip, signal }); return play?.() },
    now: () => time,
    schedule(fn, delay) { jobs.set(++handle, { fn, at: time + delay }); return handle },
    cancel: key => jobs.delete(key),
  })
  async function advance(ms, frozen = false) {
    await flush()
    const end = time + ms
    while (jobs.size) {
      const [key, next] = [...jobs].sort((a, b) => a[1].at - b[1].at)[0]
      if (next.at > end) break
      jobs.delete(key)
      time = next.at
      if (!frozen && slot.video) slot.video.currentTime = time / 1000
      next.fn()
      await flush()
    }
    time = end
  }
  function start() {
    state.proposal = { text: change ? '有人进门' : '能看到木门', change }
    session.start()
  }
  return { ...session, state, start, calls, spoken, clips, jobs, advance, slot, source }
}

test('one assistant switches windows without stopping background checks or retaining a revoked player', () => {
  let opens = 0
  const registry = createAssistantHosting(() => { opens++ })
  const a = fixture(), b = fixture({ id: 2 })
  const first = { key: 'a', session: a }, second = { key: 'b', session: b }
  const unregister = registry.register(first)
  registry.register(second)
  registry.open('a')
  a.start()
  registry.open('b')
  registry.open('b')
  assert.equal(registry.active.value, second)
  assert.equal(registry.openRevision.value, 3)
  assert.equal(opens, 3)
  assert.ok(a.state.rule)
  assert.ok(sameVideoSource(a.source, { ...a.source, channel: null }))
  assert.equal(sameVideoSource(a.source, { ...a.source, channel: 'other' }), false)
  assert.equal(sameVideoSource(a.source, b.source), false)
  registry.clear()
  unregister()
  assert.equal(a.jobs.size, 0)
  assert.equal(registry.windows.size, 0)
  assert.equal(registry.active.value, null)
  registry.open('b')
  assert.equal(opens, 3)
})

const alarm = { ...hit, alertTicket: 'alert-match', model: 'vision', confidence: 0.97 }
test('report a real match once per clear cycle, including when speech synthesis failed', async () => {
  const reports = [], alerts = []
  const f = fixture({ replies: [() => alarm, () => alarm, () => clear, () => ({ ...alarm, alertTicket: 'next-match' })],
    speak() { throw Error('OortCloud HTTP 404') },
    report(data) { reports.push(data); return '2136419259369230337' },
    onAlert: row => alerts.push(row),
  })
  f.start()
  await f.advance(15000)
  assert.deepEqual(reports.map(r => r.ticket), ['alert-match', 'next-match'])
  assert.equal(f.calls[1].conversationId, undefined)
  assert.equal(reports[0].conversationId, f.state.conversationId)
  assert.deepEqual(reports.map(r => r.frame), ['1/frame-1', '1/frame-4'])
  assert.equal(reports[0].previous, undefined)
  assert.equal(reports[0].condition, '能看到木门')
  assert.equal(reports[0].confidence, 0.97)
  assert.equal(reports[0].source, f.source)
  assert.equal(alerts[0].eventId, '2136419259369230337')
  assert.match(f.state.speechError, /404/)
  assert.equal(f.spoken.length, 1)
  f.stop()
})

test('change alarms bind both frames and stop if the receipt is unknown instead of raising a duplicate', async () => {
  const reports = []
  const f = fixture({ change: true, replies: [() => alarm, () => alarm],
    report(data) { reports.push(data); throw Error('timeout') } })
  f.start()
  await f.advance(60000)
  assert.equal(reports.length, 1)
  assert.equal(reports[0].previous, '1/frame-1')
  assert.equal(reports[0].frame, '1/frame-2')
  assert.equal(f.state.rule, null)
  assert.match(f.state.warning, /核对事件管理/)
  assert.equal(f.jobs.size, 0)
})

test('no platform event from a late result or an unsigned match', async () => {
  let complete, reported = 0
  const report = () => { reported++ }
  const late = fixture({ report, replies: [() => new Promise(resolve => { complete = resolve })] })
  late.start()
  late.stop()
  complete(alarm)
  const unsigned = fixture({ report, replies: [() => hit] })
  unsigned.start()
  await flush()
  assert.equal(reported, 0)
  assert.match(unsigned.state.warning, /告警凭证/)
})

test('reopening a video thread restores dialogue and event links without replaying monitoring or sending old pictures', async () => {
  const archive = []
  const f = fixture({ saveTurn: (id, message) => archive.push({ id, message }),
    replies: [() => ({ kind: 'RULE', change: true, text: '有人离开' }), () => ({ kind: 'ANSWER', text: '没有' })] })
  f.state.draft = '有人离开就提醒我'
  await f.ask()
  const { id, message } = archive[0]
  assert.deepEqual(Object.keys(message).sort(), ['answer', 'question', 'requestId', 'source'])
  assert.equal(message.source, f.source)
  assert.equal(f.resume(id, [message, { eventId: '1234', answer: '告警', createdAt: 3 }]), true)
  await f.advance(60000)
  assert.equal(f.calls.length, 1)
  assert.equal(f.state.proposal, null)
  assert.equal(f.state.rule, null)
  assert.equal(f.state.messages.at(-1).eventId, '1234')
  f.state.draft = '现在呢？'
  await f.ask()
  assert.equal(archive[1].id, id)
  assert.equal(f.calls[1].frame, '1/frame-2')
  assert.equal(f.calls[1].history[0], '用户：有人离开就提醒我')
})

test('only exact selected catalog sources are eligible, even when merged or public', () => {
  const source = { protocol: 'ONVIF', rowId: '2', channel: 'ch1' }
  const device = { id: 'RTSP:1', sources: [{ protocol: 'RTSP', rowId: '1' }, source] }
  assert.deepEqual(hostingSource(device, source), { catalogId: 'RTSP:1', protocol: 'ONVIF', rowId: '2', deviceId: null, channel: 'ch1' })
  assert.equal(hostingSource(device, device.sources[0]).protocol, 'RTSP')
  assert.equal(hostingSource(device, null), null)
  assert.equal(hostingSource({ ...device, sources: [{}] }, undefined), null)
  assert.equal(hostingSource(device, { protocol: 'ONVIF' }), null)
  assert.equal(hostingSource(device, { protocol: 'ONVIF', rowId: '1' }), null)
  for (const values of [{ shared: true }, { viewerAccess: 'GRANTED' }, { viewerAccess: 'PUBLIC' }, { deviceRef: 'ref' }, { access: { readOnly: true } }]) {
    assert.equal(hostingSource({ ...device, ...values }, source), null)
    assert.equal(hostingSource({ ...device, sources: [{ ...source, ...values }] }, source), null)
  }
})

test('sample the supplied live element only, bounded JPEG with no download or audio', () => {
  const element = video()
  const draw = []
  const canvas = {
    getContext: () => ({ drawImage(...args) { draw.push(args) } }),
    toDataURL: mime => 'data:' + mime + ';base64,real',
  }
  assert.equal(sampleVideo(element, () => canvas), 'real')
  assert.deepEqual(draw, [[element, 0, 0, 960, 540]])
  canvas.getContext = () => ({ drawImage() {}, getImageData: () => ({ data: [0, 0, 0, 255] }) })
  assert.throws(() => sampleVideo(element, () => canvas), /有效画面/)
  canvas.getContext = () => ({ drawImage() { throw new Error('tainted') } })
  assert.throws(() => sampleVideo(element, () => canvas), /无法读取/)
  for (const flag of [{ paused: true }, { ended: true }, { readyState: 1 }, { srcObject: { getVideoTracks: () => [] } }]) {
    assert.throws(() => sampleVideo({ ...element, ...flag }, () => canvas), /实时画面/)
  }
})

test('fresh frame for each follow-up, bounded dialogue, no automatic sampling even after rule proposal', async () => {
  const f = fixture({ replies: [() => ({ kind: 'ANSWER', text: '木门' }), () => ({ kind: 'RULE', text: '有人进门', change: true })] })
  f.state.draft = '这是什么？'
  await f.ask()
  f.state.draft = '有人从这里进来就提醒我'
  await f.ask()
  await f.advance(60000)
  assert.deepEqual(f.calls.map(call => call.frame), ['1/frame-1', '1/frame-2'])
  assert.deepEqual(f.calls[1].history, ['用户：这是什么？', '助手：木门'])
  assert.deepEqual(f.state.proposal, { text: '有人进门', change: true })
  assert.equal(f.state.rule, null)
  assert.equal(f.jobs.size, 0)
})

test('two sources keep their own cadence through reordering, closure of one leaves the other running', async () => {
  const a = fixture(), b = fixture({ id: 2, seconds: 10, replies: [() => clear, () => hit] })
  a.start()
  b.start()
  a.slot.number = 2
  b.slot.number = 1
  await Promise.all([a.advance(10000), b.advance(10000)])
  a.stop()
  await Promise.all([a.advance(10000), b.advance(10000)])
  assert.deepEqual(a.calls.map(call => call.time), [0, 5000, 10000])
  assert.deepEqual(b.calls.map(call => call.time), [0, 10000, 20000])
  assert.ok(b.calls.every(call => call.source === b.source && call.frame.startsWith('2/')))
  assert.equal(b.spoken[0].windowNumber, 1)
  assert.equal(a.spoken.length, 0)
  assert.equal(a.jobs.size, 0)
  b.stop()
})

test('a change needs an earlier frame and advances the baseline only within this session', async () => {
  const f = fixture({ change: true })
  f.start()
  assert.equal(f.calls.length, 0)
  await f.advance(10000)
  assert.deepEqual(f.calls.map(call => [call.previous, call.frame]), [['1/frame-1', '1/frame-2'], ['1/frame-2', '1/frame-3']])
  f.stop()
  f.start()
  assert.equal(f.calls.length, 2)
  f.stop()
})

test('a question during a check waits its turn and samples a fresh frame without replacing the rule', async () => {
  let release
  const f = fixture({ replies: [() => new Promise(resolve => { release = resolve }), () => ({ kind: 'ANSWER', text: '窗户' })] })
  f.start()
  f.state.draft = '旁边有什么？'
  await f.ask()
  assert.equal(f.calls.length, 1)
  release(clear)
  await flush()
  assert.equal(f.calls[1].question, '旁边有什么？')
  assert.notEqual(f.calls[1].frame, f.calls[0].frame)
  assert.equal(f.state.asking, false)
  await f.advance(5000)
  assert.equal(f.calls[2].condition, '能看到木门')
  f.stop()
})

test('only a definite clear rearms alerts, repeated matches and uncertainty do not duplicate speech', async () => {
  const f = fixture({ replies: [hit, hit, unknown, hit, clear, hit].map(value => () => value) })
  f.start()
  await f.advance(25000)
  assert.deepEqual(f.calls.map(call => call.announce), [true, false, false, false, false, true])
  assert.equal(f.spoken.length, 2)
  assert.equal(f.clips.length, 2)
  assert.equal(f.state.messages.filter(message => message.kind === 'alert').length, 2)
  f.stop()
  assert.ok(f.clips.every(clip => clip.signal.aborted))
})

test('no overlapping checks, late model or synthesis responses cannot speak after stop or replacement', async () => {
  let release
  const blocked = () => new Promise(resolve => { release = resolve })
  const f = fixture({ replies: [blocked] })
  f.start()
  await f.advance(20000)
  assert.equal(f.calls.length, 1)
  f.stop()
  f.start()
  release(hit)
  await flush()
  assert.equal(f.spoken.length, 0)
  f.stop()
  const g = fixture({ replies: [() => hit], speak: blocked })
  g.start()
  await flush()
  g.slot.video = video()
  release({ data: 'stale' })
  await flush()
  assert.equal(g.clips.length, 0)
  assert.equal(g.state.rule, null)
  assert.ok(g.spoken[0].signal.aborted)
})

test('pause, ended, detached player, stream change and frozen decoder terminate future calls', async () => {
  for (const reason of ['pause', 'ended', 'emptied', 'error', 'detach', 'stream', 'freeze']) {
    const f = fixture()
    f.start()
    await flush()
    if (reason === 'detach') f.slot.video = null
    else if (reason === 'stream') f.slot.video.srcObject = {}
    else if (reason !== 'freeze') f.slot.video.dispatchEvent(new Event(reason))
    await f.advance(20000, true)
    assert.equal(f.state.rule, null, reason)
    assert.equal(f.calls.length, 1, reason)
    assert.equal(f.jobs.size, 0)
  }
})

test('denial, model failure or three unknowns stop with explanation and never alert', async () => {
  for (const replies of [
    [() => { throw new Error('模型不可用') }],
    [() => { throw { response: { data: { code: 403, msg: '失权' } } } }],
    [() => unknown, () => unknown, () => unknown],
  ]) {
    const f = fixture({ replies })
    f.start()
    await f.advance(60000)
    assert.ok(f.state.warning)
    assert.equal(f.state.rule, null)
    assert.equal(f.spoken.length, 0)
    assert.equal(f.jobs.size, 0)
  }
})

test('failed synthesis or blocked playback retains text, explains failure and suppresses automatic retries', async () => {
  for (const failure of ['speak', 'play']) {
    const f = fixture({ replies: [() => hit, () => clear, () => hit], [failure]: () => Promise.reject(new Error('语音不可用')) })
    f.start()
    await f.advance(10000)
    assert.equal(f.spoken.length, 1)
    assert.equal(f.state.unread, 2)
    assert.equal(f.state.speechError, '语音不可用')
    assert.ok(f.state.rule)
    f.stop()
  }
})

test('losing permission during synthesis stops the window and retains its visual alert', async () => {
  const f = fixture({ replies: [() => hit], speak: () => Promise.reject({ response: { data: { code: 403, msg: '权限失效' } } }) })
  f.start()
  await f.advance(30000)
  assert.equal(f.calls.length, 1)
  assert.equal(f.state.alert, hit.text)
  assert.equal(f.state.warning, '权限失效')
  assert.equal(f.state.rule, null)
  assert.equal(f.jobs.size, 0)
  assert.equal(f.clips.length, 0)
})

test('the shared speaker serializes clips, skips aborted entries and reports real play() policy errors', async t => {
  const started = []
  let finish
  const queue = createSpeaker(id => {
    started.push(id)
    if (id === 1) return new Promise(resolve => { finish = resolve })
  })
  const a = new AbortController(), b = new AbortController()
  const pending = [queue(1, a.signal, () => true), queue(2, b.signal, () => true), queue(3, a.signal, () => true)]
  await flush()
  assert.deepEqual(started, [1])
  b.abort()
  finish()
  await Promise.all(pending)
  assert.deepEqual(started, [1, 3])
  const original = globalThis.Audio
  t.after(() => { if (original) globalThis.Audio = original; else delete globalThis.Audio })
  globalThis.Audio = class {
    pause() {}
    removeAttribute() {}
    play() { return Promise.reject(new DOMException('blocked', 'NotAllowedError')) }
  }
  await assert.rejects(createSpeaker()({ mime: 'audio/mpeg', data: 'sample' }, a.signal, () => true), /浏览器阻止/)
})

test('vision choice applies to questions and monitoring without starting paid speech', async () => {
  const f = fixture({ replies: [() => ({kind:'ANSWER', text:'木门'}), () => hit] })
  f.state.visionProvider = true
  f.state.draft = '图中有什么？'
  await f.ask()
  f.start()
  await f.advance(0)
  assert.deepEqual(f.calls.map(c => c.visionProvider), [true, true])
  assert.equal(f.calls[1].announce, false)
  assert.equal(f.spoken.length, 0)
  assert.equal(f.state.speechError, '')
  assert.equal(f.state.alert, hit.text)
  f.stop()
})
