import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { computed, effectScope, nextTick, reactive, ref, watch } from 'vue'
import { compileScript, parse } from 'vue/compiler-sfc'
import { createPreviewStartQueue } from '../src/utils/previewStartQueue.mjs'
import { createPreviewSessionRegistry } from '../src/utils/previewSessionRegistry.mjs'

const wait = ms => new Promise(resolve => setTimeout(resolve, ms))
const flush = async () => { for (let index = 0; index < 5; index++) { await Promise.resolve(); await nextTick() } }

function load(path, values, dependencies) {
  const descriptor = parse(readFileSync(new URL(`../src/${path}`, import.meta.url), 'utf8')).descriptor
  const script = compileScript(descriptor, { id: `pressure-${path}` }).content
    .replace(/^import\s+[\s\S]*?\s+from\s+['"][^'"]+['"];?\s*$/gm, '').replace(/import\.meta\.env/g, '({})').replace('export default', 'return')
  const unmounts = [], mounts = []
  const deps = { computed, reactive, ref, watch, nextTick, location: { protocol: 'http:' }, translatePhrase: value => value,
    onBeforeUnmount: action => unmounts.push(action), onMounted: action => mounts.push(action), usePreviewReconnect() {}, ...dependencies }
  const component = new Function('__deps', `with (__deps) { ${script} }`)(deps)
  const defaults = Object.fromEntries(Object.entries(component.props).filter(([, value]) => Object.hasOwn(value, 'default'))
    .map(([key, value]) => [key, typeof value.default === 'function' ? value.default() : value.default]))
  const props = reactive({ ...defaults, ...values })
  const scope = effectScope()
  const instance = scope.run(() => component.setup(props, { expose() {}, emit() {} }))
  return { props, instance, mounts, close: () => { unmounts.forEach(action => action()); scope.stop() } }
}

test('start queue caps concurrent starts and preserves spacing after timer delays', async () => {
  let now = 0
  const timers = []
  const queue = createPreviewStartQueue({
    limit: 2,
    spacingMs: 30,
    now: () => now,
    sleep: ms => new Promise(resolve => timers.push({ at: now + ms, resolve }))
  })
  async function advance(ms) {
    now += ms
    while (timers.length && timers[0].at <= now) timers.shift().resolve()
    await flush()
  }
  const startedAt = [], gates = []
  let running = 0, peak = 0
  const jobs = [0, 1, 2, 3, 4].map(index => queue.schedule(async () => {
    startedAt.push(now); running++; peak = Math.max(peak, running)
    await new Promise(resolve => gates.push(resolve)); running--; return index
  }))
  await advance(250)
  assert.equal(peak, 2, 'never more than the limit in flight')
  assert.equal(queue.pending, 3)
  gates.splice(0).forEach(release => release())
  await advance(0)
  await advance(60)
  await advance(30)
  gates.splice(0).forEach(release => release())
  await advance(0)
  await advance(30)
  gates.shift()()
  assert.deepEqual(await Promise.all(jobs), [0, 1, 2, 3, 4], 'results keep their own task')
  assert.deepEqual(startedAt, [0, 250, 310, 340, 370])
})

test('start queue skips cancelled work and still reports task errors', async () => {
  const queue = createPreviewStartQueue({ limit: 1, spacingMs: 5 })
  let release; const ran = []
  const first = queue.schedule(() => new Promise(resolve => { release = () => resolve('first') }))
  let cancelled = false
  const second = queue.schedule(async () => { ran.push('second'); return 'second' }, () => cancelled)
  const third = queue.schedule(async () => { throw new Error('boom') })
  cancelled = true
  await wait(10); release()
  assert.equal(await first, 'first')
  assert.equal(await second, undefined)
  assert.deepEqual(ran, [])
  await assert.rejects(third, /boom/)
  assert.equal(queue.active, 0)
  assert.equal(await queue.schedule(async () => 'after'), 'after', 'a failure does not block the queue')
})

test('session registry releases every live lease once and ignores released ones', () => {
  const released = []
  const registry = createPreviewSessionRegistry(session => { released.push(session.id); if (session.id === 'bad') throw new Error('network') })
  const a = { id: 'a' }, b = { id: 'b' }, bad = { id: 'bad' }
  registry.register(a); const forgetB = registry.register(b); registry.register(bad)
  forgetB()
  registry.releaseAll()
  assert.deepEqual(released.sort(), ['a', 'bad'], 'a lease released normally is not sent again; a failing one does not stop the rest')
  assert.equal(registry.size, 0)
  registry.releaseAll()
  assert.equal(released.length, 2)
})

test('RTSP thumbnails start through the queue, stay silent on failure and track their lease', async () => {
  const requests = [], scheduled = [], registered = [], unregistered = []
  const player = load('components/RtspDevicePlayer.vue', { deviceId: '11', protocol: 'ONVIF', compactStatus: true }, {
    request: async config => { requests.push(config); if (config.method === 'post') return { data: { sessionId: 'lease-1', streamInfo: { rtc: 'rtc://x' } } }; return {} },
    ZLMRTCClient: { Endpoint: class { on() {} close() {} }, Events: {} }, resolveZlmPlaybackUrl: value => value,
    schedulePreviewStart: (task, cancelled) => { scheduled.push(cancelled); return task() },
    registerPreviewSession: session => { registered.push(session); return () => unregistered.push(session.id) },
  })
  await flush()
  assert.equal(scheduled.length, 1, 'thumbnail start goes through the queue')
  assert.equal(requests[0].silentError, true, 'compact failures do not raise a toast')
  assert.deepEqual(registered, [{ deviceId: '11', base: '/onvif/device', id: 'lease-1' }])
  player.close(); await flush()
  assert.deepEqual(unregistered, ['lease-1'])
  const release = requests.find(config => config.method === 'delete')
  assert.equal(release.url, '/onvif/device/11/preview/lease-1')
  assert.equal(release.silentError, true)
})

test('the main window preview is not queued and keeps its error toast', async () => {
  const requests = [], scheduled = []
  const player = load('components/RtspDevicePlayer.vue', { deviceId: '11', protocol: 'ONVIF', compactStatus: false }, {
    request: async config => { requests.push(config); throw new Error('camera busy') },
    ZLMRTCClient: { Endpoint: class { on() {} close() {} }, Events: {} }, resolveZlmPlaybackUrl: value => value,
    schedulePreviewStart: task => { scheduled.push(1); return task() }, registerPreviewSession: () => () => {},
  })
  await flush()
  assert.equal(scheduled.length, 0)
  assert.equal(requests[0].silentError, false)
  player.close()
})

test('a thumbnail replaced while waiting in the queue never opens its camera session', async () => {
  const requests = []; let cancelled
  const player = load('components/RtspDevicePlayer.vue', { deviceId: '11', protocol: 'ONVIF', compactStatus: true }, {
    request: async config => { requests.push(config); return {} },
    ZLMRTCClient: { Endpoint: class { on() {} close() {} }, Events: {} }, resolveZlmPlaybackUrl: value => value,
    schedulePreviewStart: (task, isCancelled) => { cancelled = isCancelled; return Promise.resolve(undefined) },
    registerPreviewSession: () => () => {},
  })
  await flush()
  assert.deepEqual(requests.filter(config => config.method === 'post'), [])
  assert.equal(typeof cancelled, 'function')
  player.close()
})

test('custom thumbnails queue their start and register the lease for page unload', async () => {
  const requests = [], scheduled = [], registered = []
  const player = load('views/VideoAggregation/components/SquareProtocolDevicePlayer.vue', { source: { protocol: 'CUSTOM', rowId: '17' }, compactStatus: true }, {
    request: async config => { requests.push(config); return config.method === 'post' ? { data: { sessionId: 'c-1', playMode: 'DIRECT', url: 'rtsp://host/stream' } } : {} },
    getCustomDevice() {}, startPlay() {}, ZLMRTCClient: { Endpoint: class { on() {} close() {} }, Events: {} }, resolveZlmPlaybackUrl: value => value,
    ensureOPlayer() {}, createOPlayerOptions() {}, getCustomStreamType: () => 'rtsp', parseCameraRtcConfig: value => value,
    Hikvision: {}, CameraRtcPlayer: {},
    schedulePreviewStart: task => { scheduled.push(1); return task() },
    registerPreviewSession: session => { registered.push(session); return () => {} },
    document: { addEventListener() {}, removeEventListener() {} },
  })
  await flush()
  assert.equal(scheduled.length, 1)
  assert.deepEqual(registered, [{ base: '/custom/device', deviceId: '17', id: 'c-1' }])
  player.close()
})

test('thumbnail strip only starts visible, supported previews and releases them when hidden', async () => {
  const listeners = {}
  const documentStub = { hidden: false, addEventListener: (name, handler) => { listeners[name] = handler }, removeEventListener() {} }
  const observed = new Set()
  let notifyIntersection
  class IntersectionObserver {
    constructor(callback) { notifyIntersection = callback }
    observe(element) { observed.add(element) }
    unobserve(element) { observed.delete(element) }
    disconnect() { observed.clear() }
  }
  const camera = (id, status, protocol = 'RTSP') => ({ id, status, sources: [{ protocol }] })
  const strip = load('views/VideoAggregation/components/VideoSquareThumbnailStrip.vue',
    {
      devices: [camera('a', 'ONLINE'), camera('b', 'OFFLINE'), camera('c', 'UNKNOWN'), camera('d', 'ONLINE', 'GB28181')],
      selectedId: 'a', autoPreview: true,
    },
    { useHoverScroll: () => ({ start() {}, stop() {} }), useVideoMarquee: () => ({ syncOffset() {} }),
      lowPerformanceMode: { value: false },
      canPreviewVideoSource: source => source.protocol === 'RTSP',
      ResizeObserver: class { observe() {} disconnect() {} }, IntersectionObserver,
      VideoSquareDevicePlayer: {}, document: documentStub })
  const tiles = { a: {}, b: {}, c: {}, d: {} }
  for (const [id, tile] of Object.entries(tiles)) strip.instance.observeThumbnail(id, tile)
  strip.mounts.forEach(action => action())
  assert.equal(observed.size, 4)
  const visibility = (id, intersectionRatio) => ({
    target: tiles[id], isIntersecting: intersectionRatio > 0, intersectionRatio,
  })
  notifyIntersection([visibility('a', 1), visibility('b', 1), visibility('c', 0), visibility('d', 1)])
  await flush()
  const live = () => [...strip.instance.livePreviewIds.value].sort()
  assert.deepEqual(live(), ['a'], 'the already running main preview can return to its visible tile')
  assert.deepEqual([...strip.instance.unavailablePreviewIds.value], ['b', 'd'])
  strip.props.devices = [camera('a', 'ONLINE'), camera('b', 'ONLINE'), camera('c', 'UNKNOWN'), camera('d', 'ONLINE', 'GB28181')]
  await flush()
  assert.deepEqual(live(), ['a'], 'a newly eligible tile waits for the catalogue to settle')
  await wait(450)
  assert.deepEqual(live(), ['a', 'b'])
  notifyIntersection([visibility('b', 0), visibility('c', 0.25)])
  await flush()
  assert.deepEqual(live(), ['a'], 'a card leaving the clipped strip releases immediately')
  await wait(450)
  assert.deepEqual(live(), ['a', 'c'], 'a card scrolling into view starts its own preview')
  strip.props.selectedId = 'c'
  await flush()
  assert.deepEqual(live(), ['a', 'c'], 'switching main and thumbnail does not evict either running preview')
  documentStub.hidden = true
  listeners.visibilitychange()
  await flush()
  assert.deepEqual(live(), [], 'a hidden tab releases its thumbnail sessions immediately')
  documentStub.hidden = false
  listeners.visibilitychange()
  await flush()
  await wait(450)
  assert.deepEqual(live(), ['a', 'c'])
  strip.instance.observeThumbnail('a', null)
  notifyIntersection([visibility('a', 1)])
  await flush()
  assert.equal(observed.has(tiles.a), false)
  assert.deepEqual(live(), ['c'], 'a late intersection for a removed card cannot reopen it')
  strip.close()
  assert.equal(observed.size, 0, 'unmount disconnects the observer')
})

test('thumbnail strip mirrors the active main MediaStream safely across gating and switches', async () => {
  const listeners = {}
  const documentStub = { hidden: false, addEventListener: (name, handler) => { listeners[name] = handler }, removeEventListener() {} }
  let notifyIntersection
  class IntersectionObserver {
    constructor(callback) { notifyIntersection = callback }
    observe() {}
    unobserve() {}
    disconnect() {}
  }
  const makeTrack = () => {
    const target = new EventTarget()
    let stopCalls = 0
    return Object.assign(target, {
      readyState: 'live',
      stop() { stopCalls++; this.readyState = 'ended' },
      get stopCalls() { return stopCalls },
    })
  }
  const makeStream = track => {
    const target = new EventTarget()
    return Object.assign(target, {
      getVideoTracks: () => track ? [track] : [],
    })
  }
  const makeVideo = () => {
    let playCalls = 0
    let frameCallback = null
    let frameHandle = 0
    return {
      srcObject: null,
      muted: false,
      readyState: 2,
      videoWidth: 640,
      videoHeight: 360,
      play() { playCalls++; return Promise.resolve() },
      requestVideoFrameCallback(callback) { frameCallback = callback; return ++frameHandle },
      cancelVideoFrameCallback() { frameCallback = null },
      emitFrame() { const cb = frameCallback; frameCallback = null; cb?.() },
      get playCalls() { return playCalls },
    }
  }
  const lowPerf = ref(false)
  const camera = (id, status = 'ONLINE') => ({ id, status, sources: [{ protocol: 'RTSP' }] })
  const trackA = makeTrack()
  const streamA = makeStream(trackA)
  const strip = load('views/VideoAggregation/components/VideoSquareThumbnailStrip.vue',
    { devices: [camera('a'), camera('b'), camera('c')], selectedId: 'c', selectedStream: streamA, autoPreview: true },
    {
      useHoverScroll: () => ({ start() {}, stop() {} }),
      useVideoMarquee: () => ({ syncOffset() {} }),
      lowPerformanceMode: lowPerf,
      canPreviewVideoSource: () => true,
      ResizeObserver: class { observe() {} disconnect() {} },
      IntersectionObserver,
      document: documentStub,
    })
  const tiles = { a: {}, b: {}, c: {} }
  for (const [id, tile] of Object.entries(tiles)) strip.instance.observeThumbnail(id, tile)
  strip.mounts.forEach(action => action())
  notifyIntersection(['a', 'b', 'c'].map(id => ({ target: tiles[id], isIntersecting: true, intersectionRatio: 1 })))
  await flush()

  const videoC = makeVideo()
  strip.instance.bindMirrorVideo('c', videoC)
  assert.equal(strip.instance.canMirrorSelected.value, true)
  assert.equal(videoC.srcObject, streamA)
  assert.equal(videoC.muted, true)
  assert.equal(videoC.playCalls, 1)
  assert.equal(strip.instance.mirrorReady.value, false)
  videoC.emitFrame()
  assert.equal(strip.instance.mirrorReady.value, true)

  // Low-performance mode disables mirroring and detaches without stopping source track.
  lowPerf.value = true
  await flush()
  assert.equal(strip.instance.canMirrorSelected.value, false)
  assert.equal(videoC.srcObject, null)
  assert.equal(strip.instance.mirrorReady.value, false)
  assert.equal(trackA.stopCalls, 0)
  lowPerf.value = false
  await flush()
  assert.equal(videoC.srcObject, streamA)

  // Hidden page detaches mirror.
  documentStub.hidden = true
  listeners.visibilitychange()
  await flush()
  assert.equal(videoC.srcObject, null)
  documentStub.hidden = false
  listeners.visibilitychange()
  await flush()
  assert.equal(videoC.srcObject, streamA)

  // Off-screen active card disables mirroring.
  notifyIntersection([{ target: tiles.c, isIntersecting: false, intersectionRatio: 0 }])
  await flush()
  assert.equal(strip.instance.canMirrorSelected.value, false)
  assert.equal(videoC.srcObject, null)
  notifyIntersection([{ target: tiles.c, isIntersecting: true, intersectionRatio: 1 }])
  await flush()
  assert.equal(videoC.srcObject, streamA)

  // Offline selected device disables mirroring.
  strip.props.devices = [camera('a'), camera('b'), camera('c', 'OFFLINE')]
  await flush()
  assert.equal(strip.instance.canMirrorSelected.value, false)
  assert.equal(videoC.srcObject, null)
  strip.props.devices = [camera('a'), camera('b'), camera('c', 'ONLINE')]
  await flush()
  assert.equal(videoC.srcObject, streamA)

  // Switching from later card ('c') to earlier card ('a') does not clobber 'a'.
  const trackB = makeTrack()
  const streamB = makeStream(trackB)
  const videoA = makeVideo()
  strip.props.selectedId = 'a'
  strip.props.selectedStream = streamB
  strip.instance.bindMirrorVideo('a', videoA)
  strip.instance.bindMirrorVideo('c', null)
  await flush()
  assert.equal(videoC.srcObject, null)
  assert.equal(videoA.srcObject, streamB)
  assert.equal(trackA.stopCalls, 0)
  assert.equal(trackB.stopCalls, 0)
  videoA.emitFrame()
  assert.equal(strip.instance.mirrorReady.value, true)

  // Ending the video track clears mirrorReady and detaches srcObject.
  trackB.readyState = 'ended'
  trackB.dispatchEvent(new Event('ended'))
  await flush()
  assert.equal(strip.instance.mirrorReady.value, false)
  assert.equal(videoA.srcObject, null)

  strip.close()
})
