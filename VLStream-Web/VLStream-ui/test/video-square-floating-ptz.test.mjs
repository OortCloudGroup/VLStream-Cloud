import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { computed, createSSRApp, effectScope, h, nextTick as flushTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import * as Vue from 'vue'
import { renderToString } from '@vue/server-renderer'
import { compileScript, compileTemplate, parse } from 'vue/compiler-sfc'
import {
    FLOATING_PTZ_BASE_WIDTH,
    FLOATING_PTZ_SCALE_STORAGE_KEY,
    clampFloatingPanelPosition,
    clampFloatingPanelScale,
    computeAutoFitPanelScale,
    computeFloatingPanelDimensions,
    createFloatingPanelDrag,
    createFloatingPanelResize,
    getFloatingPanelScaleLimits,
    loadSavedFloatingPanelScale,
    saveFloatingPanelScale,
    stepFloatingPanelScale,
} from '../src/utils/videoSquareFloatingPanel.mjs'

function eventTarget() {
    const listeners = new Map()
    return {
        addEventListener(type, fn) { if (!listeners.has(type)) listeners.set(type, new Set()); listeners.get(type).add(fn) },
        removeEventListener(type, fn) { listeners.get(type)?.delete(fn) },
        fire(type, event = {}) { for (const listener of [...(listeners.get(type) || [])]) listener(event) },
        count: () => [...listeners.values()].reduce((sum, values) => sum + values.size, 0),
    }
}
function dragHarness() {
    let position = { x: 400, y: 20 }
    const bounds = { width: 900, height: 600, panelWidth: 300, panelHeight: 400 }
    const target = eventTarget(), captures = new Set(), changes = []
    const handle = { setPointerCapture: id => captures.add(id), hasPointerCapture: id => captures.has(id), releasePointerCapture: id => captures.delete(id) }
    const drag = createFloatingPanelDrag({ readBounds: () => bounds, readPosition: () => position,
        writePosition: value => { position = value }, eventTarget: target, onDragChange: value => changes.push(value) })
    const pointer = overrides => ({ pointerId: 1, button: 0, isPrimary: true, clientX: 420, clientY: 40, currentTarget: handle, preventDefault() {}, ...overrides })
    return { drag, bounds, target, captures, changes, pointer, position: () => position }
}

test('floating positions stay inside desktop, narrow, short and oversized bounds', () => {
    const bounds = { width: 900, height: 600, panelWidth: 300, panelHeight: 400 }
    assert.deepEqual(clampFloatingPanelPosition({ x: -100, y: 500 }, bounds), { x: 8, y: 192 })
    assert.deepEqual(clampFloatingPanelPosition({ x: 999, y: -1 }, { width: 220, height: 100, panelWidth: 204, panelHeight: 84 }), { x: 8, y: 8 })
    assert.deepEqual(clampFloatingPanelPosition({ x: 999, y: 999 }, { width: 100, height: 60, panelWidth: 300, panelHeight: 400 }), { x: 0, y: 0 })
    assert.deepEqual(clampFloatingPanelPosition({ x: NaN, y: Infinity }, { width: 310, height: 410, panelWidth: 300, panelHeight: 400 }), { x: 5, y: 5 })
})

test('only one primary handle pointer drags, clips at edges and releases capture/listeners', () => {
    const t = dragHarness()
    assert.equal(t.drag.start(t.pointer({ button: 2 })), false)
    assert.equal(t.drag.start(t.pointer({ isPrimary: false })), false)
    assert.equal(t.target.count(), 0)
    assert.equal(t.drag.start(t.pointer()), true)
    assert.equal(t.target.count(), 4)
    assert.ok(t.captures.has(1))
    assert.equal(t.drag.start(t.pointer({ pointerId: 2 })), false)
    t.target.fire('pointermove', t.pointer({ pointerId: 2, clientX: 9999 }))
    assert.deepEqual(t.position(), { x: 400, y: 20 })
    t.target.fire('pointermove', t.pointer({ clientX: 9999, clientY: -500 }))
    assert.deepEqual(t.position(), { x: 592, y: 8 })
    t.target.fire('pointerup', t.pointer({ pointerId: 2 }))
    assert.equal(t.drag.isDragging(), true)
    t.target.fire('pointerup', t.pointer())
    assert.equal(t.drag.isDragging(), false)
    assert.equal(t.target.count(), 0)
    assert.equal(t.captures.size, 0)
    assert.deepEqual(t.changes, [true, false])
})

test('resize, cancel, blur, keyboard and destruction never leave active listeners', () => {
    const t = dragHarness()
    t.drag.start(t.pointer())
    t.bounds.width = 360; t.bounds.height = 440
    t.drag.fit()
    assert.deepEqual(t.position(), { x: 52, y: 20 })
    t.target.fire('pointercancel', t.pointer())
    assert.equal(t.target.count(), 0)
    t.drag.start(t.pointer())
    t.target.fire('blur')
    assert.equal(t.target.count(), 0)
    t.drag.moveByKey({ key: 'ArrowLeft', preventDefault() {}, stopPropagation() {} })
    assert.deepEqual(t.position(), { x: 42, y: 20 })
    t.drag.moveByKey({ key: 'ArrowUp', shiftKey: true, preventDefault() {}, stopPropagation() {} })
    assert.deepEqual(t.position(), { x: 42, y: 8 })
    t.drag.start(t.pointer())
    t.drag.destroy()
    assert.equal(t.target.count(), 0)
    assert.equal(t.captures.size, 0)
    assert.equal(t.drag.start(t.pointer()), false)
})

const source = readFileSync(new URL('../src/views/VideoAggregation/components/VideoSquareFloatingPtz.vue', import.meta.url), 'utf8')
const descriptor = parse(source).descriptor
const compiled = compileScript(descriptor, { id: 'floating-ptz-test' })
const executable = compiled.content.replace(/^import\s+[\s\S]*?from\s+['"].*?['"];?\s*$/gm, '').replace('export default', 'return')
const component = new Function('__deps', `const {
    computed,nextTick,onBeforeUnmount,onMounted,ref,watch,
    VideoSquarePtzControls,ptzCloseIcon='test-close.svg',
    FLOATING_PTZ_BASE_WIDTH,clampFloatingPanelPosition,clampFloatingPanelScale,
    computeAutoFitPanelScale,computeFloatingPanelDimensions,createFloatingPanelDrag,
    createFloatingPanelResize,getFloatingPanelScaleLimits,loadSavedFloatingPanelScale,
    saveFloatingPanelScale,stepFloatingPanelScale,window,ResizeObserver
}=__deps;${executable}`)

function memoryStorage(initial = {}) {
    const map = new Map(Object.entries(initial))
    return {
        getItem: key => (map.has(key) ? map.get(key) : null),
        setItem: (key, value) => { map.set(key, String(value)) },
        map,
    }
}

function findVNode(node, predicate) {
    if (!node || typeof node !== 'object') return null
    if (predicate(node)) return node
    if (Array.isArray(node.children)) {
        for (const child of node.children) {
            const found = findVNode(child, predicate)
            if (found) return found
        }
    }
    return null
}

function wrapperRender() {
    const template = compileTemplate({ source: descriptor.template.content, filename: 'VideoSquareFloatingPtz.vue', id: 'floating-ptz-test', compilerOptions: { bindingMetadata: compiled.bindings } })
    assert.deepEqual(template.errors, [])
    const renderSource = template.code.replace(/import\s*\{([^}]+)\}\s*from\s*['"]vue['"]/g, (_, names) => `const {${names.replace(/\bas\b/g, ':')}}=__vue`).replace('export function render', 'return function render')
    return new Function('__vue', renderSource)(Vue)
}

function componentHarness(visible = true, { stageWidth = 900, stageHeight = 600, contentHeight = 0, storage = undefined } = {}) {
    const mounted = [], unmounts = [], observed = [], observers = [], emitted = [], target = eventTarget()
    target.localStorage = storage
    const props = reactive({ visible, source: { protocol: 'ONVIF', rowId: 11 }, viewOnly: true })
    const bounds = { width: stageWidth, height: stageHeight, panelWidth: 300, panelHeight: 400, contentHeight }
    class Observer {
        constructor(fn) { this.callback = fn; this.disconnected = false; observers.push(this) }
        observe(value) { observed.push(value) }
        disconnect() { this.disconnected = true }
    }
    const scope = effectScope()
    const instance = scope.run(() => component({
        ...Vue, computed, ref, watch, VideoSquarePtzControls: {},
        FLOATING_PTZ_BASE_WIDTH, clampFloatingPanelPosition, clampFloatingPanelScale,
        computeAutoFitPanelScale, computeFloatingPanelDimensions, createFloatingPanelDrag,
        createFloatingPanelResize, getFloatingPanelScaleLimits, loadSavedFloatingPanelScale,
        saveFloatingPanelScale, stepFloatingPanelScale,
        onMounted: fn => mounted.push(fn), onBeforeUnmount: fn => unmounts.push(fn), window: target, ResizeObserver: Observer,
    }).setup(props, { expose() {}, emit: (...args) => emitted.push(args) }))
    const host = { get clientWidth() { return bounds.width }, get clientHeight() { return bounds.height } }
    instance.panel.value = { parentElement: host, get offsetWidth() { return props.visible ? bounds.panelWidth : 0 }, get offsetHeight() { return props.visible ? bounds.panelHeight : 0 } }
    if (bounds.contentHeight > 0) {
        instance.header.value = { get offsetHeight() { return props.visible ? 24 : 0 } }
        instance.content.value = { get offsetHeight() { return props.visible ? bounds.contentHeight : 0 } }
    }
    mounted.forEach(fn => fn())
    return { props, bounds, instance, target, observers, observed, emitted, storage, close() { unmounts.forEach(fn => fn()); scope.stop() } }
}

test('actual wrapper setup places right, clamps observed parent resize, and cancels drag on hide/unmount', async () => {
    const t = componentHarness()
    assert.deepEqual(t.instance.position.value, { x: 592, y: 8 })
    assert.equal(t.observed.length, 2)
    const capture = new Set()
    const event = { pointerId: 1, button: 0, isPrimary: true, clientX: 0, clientY: 0, currentTarget: {
        setPointerCapture: id => capture.add(id), hasPointerCapture: id => capture.has(id), releasePointerCapture: id => capture.delete(id),
    }, preventDefault() {} }
    t.instance.startDrag(event)
    assert.equal(t.instance.dragging.value, true)
    assert.equal(t.target.count(), 5)
    t.props.visible = false; await flushTick()
    assert.equal(t.instance.dragging.value, false)
    assert.equal(t.target.count(), 1)
    assert.equal(capture.size, 0)
    t.props.visible = true; await flushTick(); await flushTick()
    t.bounds.width = 390; t.bounds.height = 450; t.observers[0].callback()
    assert.deepEqual(t.instance.position.value, { x: 82, y: 8 })
    t.instance.startDrag(event)
    t.instance.close()
    assert.deepEqual(t.emitted, [['close']])
    assert.equal(t.instance.dragging.value, false)
    t.instance.startDrag(event)
    t.close()
    assert.equal(t.target.count(), 0)
    assert.equal(t.observers[0].disconnected, true)
    assert.equal(capture.size, 0)
})

test('initial hidden wrapper waits for measurable bounds before first right-side placement', async () => {
    const t = componentHarness(false)
    assert.deepEqual(t.instance.position.value, { x: 0, y: 0 })
    t.props.visible = true; await flushTick(); await flushTick()
    assert.deepEqual(t.instance.position.value, { x: 592, y: 8 })
    t.close()
})

test('actual X template emits close, cancels dragging and isolates its pointer press from the title', () => {
    const t = componentHarness()
    const tree = wrapperRender()({$tp:value=>value}, [], t.props, Vue.proxyRefs(t.instance))
    const closeButton = findVNode(tree, node => String(node.props?.class || '').includes('floating-ptz-close'))
    assert.ok(closeButton)
    let stopped = 0
    closeButton.props.onPointerdown({stopPropagation:()=>{stopped++}})
    assert.equal(t.instance.dragging.value, false)
    t.instance.startDrag({pointerId:1,button:0,isPrimary:true,clientX:20,clientY:20,currentTarget:{},preventDefault(){}})
    closeButton.props.onClick({stopPropagation:()=>{stopped++}})
    assert.equal(stopped, 2)
    assert.equal(t.instance.dragging.value, false)
    assert.deepEqual(t.emitted, [['close']])
    t.close()
})

test('actual wrapper template forwards the exact source, visibility and read-only props without PTZ commands', async () => {
    const received = []
    const controls = { props: ['source', 'visible', 'viewOnly'], setup(props) { received.push(props); return () => h('div', 'existing PTZ') } }
    const options = component({
        ...Vue, computed, ref, watch, onBeforeUnmount, onMounted, VideoSquarePtzControls: controls,
        FLOATING_PTZ_BASE_WIDTH, clampFloatingPanelPosition, clampFloatingPanelScale,
        computeAutoFitPanelScale, computeFloatingPanelDimensions, createFloatingPanelDrag,
        createFloatingPanelResize, getFloatingPanelScaleLimits, loadSavedFloatingPanelScale,
        saveFloatingPanelScale, stepFloatingPanelScale, window: {}, ResizeObserver: undefined,
    })
    options.render = wrapperRender()
    const device = { protocol: 'ONVIF', rowId: 11 }
    const app = createSSRApp(options, { source: device, visible: true, viewOnly: true })
    app.config.globalProperties.$tp = value => value
    const html = await renderToString(app)
    assert.equal(received.length, 1)
    assert.equal(received[0].source.rowId, device.rowId)
    assert.equal(received[0].visible, true)
    assert.equal(received[0].viewOnly, true)
    assert.match(html, /existing PTZ/)
    assert.match(html, /拖动PTZ控制器/)
    assert.match(html, /缩放PTZ控制器/)
    assert.match(html, /拖动等比例缩放PTZ控制器/)
})

test('auto-fit scale adapts short stages while keeping tall desktops at 100% and capping narrow widths', () => {
    assert.equal(computeAutoFitPanelScale({ width: 1100, height: 610 }, { width: 320, height: 834 }), 0.712)
    assert.equal(computeAutoFitPanelScale({ width: 1400, height: 950 }, { width: 320, height: 834 }), 1)
    assert.equal(computeAutoFitPanelScale({ width: 260, height: 900 }, { width: 320, height: 834 }), 0.763)
    assert.equal(computeAutoFitPanelScale({ width: 0, height: 0 }, { width: 320, height: 834 }), 1)
})

test('step scaling snaps cleanly to 10% increments and respects stage width and min/max limits', () => {
    const desktop = { width: 1200, height: 800 }
    assert.equal(stepFloatingPanelScale(0.712, 1, desktop), 0.8)
    assert.equal(stepFloatingPanelScale(0.712, -1, desktop), 0.7)
    assert.equal(stepFloatingPanelScale(0.55, -1, desktop), 0.55)
    assert.equal(stepFloatingPanelScale(1.48, 1, desktop), 1.5)
    assert.equal(stepFloatingPanelScale(1.0, 1, { width: 360, height: 800 }), 1.075)
})

test('panel dimensions lock aspect ratio when fitting and switch to internal scroll when taller than stage', () => {
    const fitting = computeFloatingPanelDimensions({ width: 320, height: 800 }, 0.75, { width: 1200, height: 700 })
    assert.equal(fitting.panelWidth, 240)
    assert.equal(fitting.panelHeight, 600)
    assert.equal(fitting.scrollable, false)
    assert.equal(fitting.panelWidth / fitting.panelHeight, 320 / 800)

    const oversized = computeFloatingPanelDimensions({ width: 320, height: 800 }, 1.2, { width: 1200, height: 616 })
    assert.equal(oversized.panelWidth, 384)
    assert.equal(oversized.panelHeight, 600)
    assert.equal(oversized.canvasHeight, 500)
    assert.equal(oversized.scrollable, true)
})

test('storage helpers round-trip, clamp out-of-range values, and tolerate missing or throwing storage', () => {
    const store = memoryStorage()
    assert.equal(loadSavedFloatingPanelScale(store), null)
    assert.equal(saveFloatingPanelScale(1.23456, store), true)
    assert.equal(loadSavedFloatingPanelScale(store), 1.235)
    store.setItem(FLOATING_PTZ_SCALE_STORAGE_KEY, '9.9')
    assert.equal(loadSavedFloatingPanelScale(store), 1.5)
    store.setItem(FLOATING_PTZ_SCALE_STORAGE_KEY, '0.1')
    assert.equal(loadSavedFloatingPanelScale(store), 0.55)
    store.setItem(FLOATING_PTZ_SCALE_STORAGE_KEY, 'not-a-number')
    assert.equal(loadSavedFloatingPanelScale(store), null)
    const broken = {
        getItem() { throw new Error('blocked') },
        setItem() { throw new Error('quota') },
    }
    assert.equal(loadSavedFloatingPanelScale(broken), null)
    assert.equal(saveFloatingPanelScale(1.1, broken), false)
    assert.equal(loadSavedFloatingPanelScale(null), null)
    assert.equal(saveFloatingPanelScale(NaN, store), false)
})

function resizeHarness(overrides = {}) {
    const stageBounds = { width: 1200, height: 900, ...overrides.stageBounds }
    const baseSize = { width: 320, height: 800, ...overrides.baseSize }
    let position = { x: 400, y: 40, ...overrides.position }
    let scale = overrides.scale ?? 1
    const target = eventTarget(), captures = new Set(), changes = [], commits = []
    const handle = { setPointerCapture: id => captures.add(id), hasPointerCapture: id => captures.has(id), releasePointerCapture: id => captures.delete(id) }
    const resize = createFloatingPanelResize({
        readStageBounds: () => stageBounds,
        readBaseSize: () => baseSize,
        readPosition: () => position,
        readScale: () => scale,
        writeState: next => { scale = next.scale; position = next.position },
        eventTarget: target,
        onResizeChange: value => changes.push(value),
        onResizeCommit: value => commits.push(value),
    })
    const pointer = over => ({ pointerId: 1, button: 0, isPrimary: true, clientX: 500, clientY: 500, currentTarget: handle, preventDefault() {}, ...over })
    return { resize, stageBounds, baseSize, target, captures, changes, commits, pointer, position: () => position, scale: () => scale }
}

test('proportional resize handles corner/edge drags, anchors opposite edges, clamps bounds, and cleans up', () => {
    const t = resizeHarness({ position: { x: 500, y: 40 }, scale: 1 })
    assert.equal(t.resize.start('se', t.pointer({ button: 2 })), false)
    assert.equal(t.resize.start('se', t.pointer({ isPrimary: false })), false)
    assert.equal(t.resize.start('invalid', t.pointer()), false)
    assert.equal(t.target.count(), 0)

    // Drag bottom-right corner wider by +64px (+0.2 scale)
    assert.equal(t.resize.start('se', t.pointer()), true)
    assert.equal(t.target.count(), 4)
    assert.ok(t.captures.has(1))
    assert.equal(t.resize.start('sw', t.pointer({ pointerId: 2 })), false)
    t.target.fire('pointermove', t.pointer({ pointerId: 2, clientX: 9999 }))
    assert.equal(t.scale(), 1)
    t.target.fire('pointermove', t.pointer({ clientX: 564, clientY: 500 }))
    assert.equal(t.scale(), 1.2)
    assert.deepEqual(t.position(), { x: 500, y: 8 })
    t.target.fire('pointerup', t.pointer({ pointerId: 2 }))
    assert.equal(t.resize.isResizing(), true)
    t.target.fire('pointerup', t.pointer())
    assert.equal(t.resize.isResizing(), false)
    assert.equal(t.target.count(), 0)
    assert.equal(t.captures.size, 0)
    assert.deepEqual(t.commits, [1.2])

    // Drag west edge right by +64px (-0.2 scale): right edge stays anchored at 500 + 384 = 884
    t.resize.start('w', t.pointer({ clientX: 500, clientY: 200 }))
    t.target.fire('pointermove', t.pointer({ clientX: 564, clientY: 200 }))
    assert.equal(t.scale(), 1)
    assert.equal(t.position().x, 564)
    t.target.fire('pointercancel', t.pointer())
    assert.equal(t.target.count(), 0)

    // Drag north edge down by +80px (-0.1 scale): bottom edge stays anchored at 808
    const beforeBottom = t.position().y + computeFloatingPanelDimensions(t.baseSize, t.scale(), t.stageBounds).panelHeight
    t.resize.start('n', t.pointer({ clientX: 600, clientY: 200 }))
    t.target.fire('pointermove', t.pointer({ clientX: 600, clientY: 280 }))
    assert.equal(t.scale(), 0.9)
    const afterBottom = t.position().y + computeFloatingPanelDimensions(t.baseSize, t.scale(), t.stageBounds).panelHeight
    assert.equal(afterBottom, beforeBottom)
    // Dragging north edge past the top margin clamps y at 8 while enlarging
    t.target.fire('pointermove', t.pointer({ clientX: 600, clientY: 120 }))
    assert.equal(t.scale(), 1.1)
    assert.equal(t.position().y, 8)
    t.target.fire('blur')
    assert.equal(t.target.count(), 0)

    // Keyboard resize & destroy cleanup
    t.resize.resizeByKey({ key: '-', preventDefault() {}, stopPropagation() {} })
    assert.equal(t.scale(), 1)
    t.resize.resizeByKey({ key: '+', preventDefault() {}, stopPropagation() {} })
    assert.equal(t.scale(), 1.1)
    t.resize.resizeByKey({ key: '0', preventDefault() {}, stopPropagation() {} })
    assert.equal(t.scale(), 1)
    t.resize.start('sw', t.pointer())
    t.resize.destroy()
    assert.equal(t.target.count(), 0)
    assert.equal(t.resize.start('sw', t.pointer()), false)
})

test('wrapper auto-fits on first open, persists step/reset scale, and cancels resize on hide/close', async () => {
    const store = memoryStorage()
    const t = componentHarness(true, { stageWidth: 1100, stageHeight: 610, contentHeight: 762, storage: store })
    // naturalHeight = 24 + 48 + 762 = 834 -> auto-fit scale = (610 - 16) / 834 = 0.712
    assert.equal(t.instance.scale.value, 0.712)
    assert.equal(t.instance.scrollable.value, false)
    assert.equal(t.observed.length, 3)

    t.instance.stepScale(1)
    assert.equal(t.instance.scale.value, 0.8)
    assert.equal(loadSavedFloatingPanelScale(store), 0.8)

    // Clicking reset goes to 100% first, then toggles back to auto-fit on short stage
    t.instance.resetScale()
    assert.equal(t.instance.scale.value, 1)
    assert.equal(t.instance.scrollable.value, true)
    assert.equal(loadSavedFloatingPanelScale(store), 1)
    t.instance.resetScale()
    assert.equal(t.instance.scale.value, 0.712)
    assert.equal(t.instance.scrollable.value, false)
    assert.equal(loadSavedFloatingPanelScale(store), 0.712)

    const capture = new Set()
    const event = { pointerId: 1, button: 0, isPrimary: true, clientX: 500, clientY: 500, currentTarget: {
        setPointerCapture: id => capture.add(id), hasPointerCapture: id => capture.has(id), releasePointerCapture: id => capture.delete(id),
    }, preventDefault() {} }
    // Mid-drag ResizeObserver notifications must NOT revert scale back to preferredScale
    t.instance.startResize('sw', event)
    assert.equal(t.instance.resizing.value, true)
    t.target.fire('pointermove', { ...event, clientX: 436, clientY: 500 })
    const midResizeScale = t.instance.scale.value
    const midResizePos = { ...t.instance.position.value }
    assert.ok(midResizeScale > 0.712, `expected scale to enlarge beyond 0.712, got ${midResizeScale}`)
    t.observers[0].callback()
    assert.equal(t.instance.scale.value, midResizeScale)
    assert.deepEqual(t.instance.position.value, midResizePos)
    t.target.fire('pointerup', event)
    assert.equal(t.instance.resizing.value, false)
    assert.equal(loadSavedFloatingPanelScale(store), midResizeScale)

    t.instance.startResize('sw', event)
    assert.equal(t.instance.resizing.value, true)
    t.props.visible = false; await flushTick()
    assert.equal(t.instance.resizing.value, false)
    assert.equal(capture.size, 0)
    t.close()
    assert.equal(t.target.count(), 0)
    assert.equal(t.observers[0].disconnected, true)
})
