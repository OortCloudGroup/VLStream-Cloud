import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { createSSRApp, h } from 'vue'
import { renderToString } from 'vue/server-renderer'
import { parse, compileScript } from 'vue/compiler-sfc'
import { applyVideoPresentation, captureThumbnailFrame, createThumbnailFrameCapturer, hasLiveVideoTrack, isBlankCanvasFrame } from '../src/utils/videoSquarePresentation.mjs'

test('default and bottom move the same focused camera without recreating its object',()=>{
    const first={id:'ONVIF:1'},selected={id:'VLSTREAM:2'}
    const dialog={layoutCount:2,cameras:[first,selected],activeWindowIndex:1}
    applyVideoPresentation(dialog,'default')
    assert.equal(dialog.cameras[0],selected)
    assert.equal(dialog.layoutCount,1)
    const cameras=dialog.cameras
    applyVideoPresentation(dialog,'bottom')
    assert.equal(dialog.cameras,cameras)
    assert.equal(dialog.cameras[0],selected)
    assert.equal(dialog.presentationMode,'bottom')
    applyVideoPresentation(dialog,'grid')
    assert.equal(dialog.cameras,cameras)
    assert.throws(()=>applyVideoPresentation(dialog,'unknown'))
    assert.equal(dialog.presentationMode,'grid')
})

test('thumbnails contain only a decodable actual frame and preserve portrait aspect within the size limit',()=>{
    const draws=[],canvas={getContext:()=>({drawImage:(...args)=>draws.push(args)}),toDataURL:()=> 'data:image/jpeg;base64,controlled'}
    assert.equal(captureThumbnailFrame({readyState:1,videoWidth:1920,videoHeight:1080},()=>canvas),null)
    const video={readyState:2,videoWidth:720,videoHeight:1280}
    assert.match(captureThumbnailFrame(video,()=>canvas),/^data:image\/jpeg/)
    assert.equal(canvas.width,158);assert.equal(canvas.height,280)
    assert.equal(draws[0][0],video)
    assert.equal(captureThumbnailFrame(video,()=>({getContext:()=>({drawImage(){throw new Error('cross origin')}})})),null)
})

const pixelCanvas = (width, height, rgba) => {
    const data = new Uint8ClampedArray(width * height * 4)
    for (let i = 0; i < data.length; i += 4) {
        data[i] = rgba[0]; data[i + 1] = rgba[1]; data[i + 2] = rgba[2]; data[i + 3] = rgba[3]
    }
    const context = {
        drawImage() {},
        getImageData: () => ({ data }),
    }
    return { canvas: { width: 0, height: 0, getContext: () => context, toDataURL: () => 'data:image/jpeg;base64,ok' }, context, data }
}

test('blank-frame guard rejects transparent and near-black frames while keeping dark scenes with bright details', () => {
    const video = { readyState: 2, videoWidth: 64, videoHeight: 36 }
    const transparent = pixelCanvas(64, 36, [255, 255, 255, 0])
    assert.equal(isBlankCanvasFrame(transparent.context, 64, 36), true)
    assert.equal(captureThumbnailFrame(video, () => transparent.canvas), null)

    const pureBlack = pixelCanvas(64, 36, [0, 0, 0, 255])
    assert.equal(captureThumbnailFrame(video, () => pureBlack.canvas), null)
    assert.match(captureThumbnailFrame(video, () => pureBlack.canvas, { allowBlank: true }), /^data:image\/jpeg/)

    const nearBlack = pixelCanvas(64, 36, [4, 6, 8, 255])
    assert.equal(captureThumbnailFrame(video, () => nearBlack.canvas), null)

    const darkWithTimestamp = pixelCanvas(64, 36, [0, 0, 0, 255])
    darkWithTimestamp.data[0] = 240
    darkWithTimestamp.data[1] = 240
    darkWithTimestamp.data[2] = 240
    darkWithTimestamp.data[3] = 255
    assert.equal(isBlankCanvasFrame(darkWithTimestamp.context, 64, 36), false)
    assert.match(captureThumbnailFrame(video, () => darkWithTimestamp.canvas), /^data:image\/jpeg/)
})

test('hasLiveVideoTrack accepts only streams with at least one non-ended video track', () => {
    assert.equal(hasLiveVideoTrack(null), false)
    assert.equal(hasLiveVideoTrack({}), false)
    assert.equal(hasLiveVideoTrack({ getVideoTracks: () => [] }), false)
    assert.equal(hasLiveVideoTrack({ getVideoTracks: () => [{ readyState: 'ended' }] }), false)
    assert.equal(hasLiveVideoTrack({ getVideoTracks: () => [{ readyState: 'ended' }, { readyState: 'live' }] }), true)
})

test('frame capturer retries via rVFC/timer until a real frame arrives, preserves valid frames, and disposes cleanly', () => {
    const timers = new Map()
    const frameCallbacks = new Map()
    let nextTimer = 0
    let nextFrame = 0
    const saved = []
    const framesById = {}
    const sequence = [null, null, 'data:image/jpeg;base64,real']
    let calls = 0
    const video = {
        isConnected: true,
        requestVideoFrameCallback(callback) {
            const id = ++nextFrame
            frameCallbacks.set(id, callback)
            return id
        },
        cancelVideoFrameCallback(id) { frameCallbacks.delete(id) },
    }
    const capturer = createThumbnailFrameCapturer({
        capture: () => sequence[Math.min(calls++, sequence.length - 1)],
        hasFrame: id => Boolean(framesById[id]),
        onFrame: (id, frame) => { framesById[id] = frame; saved.push([id, frame]) },
        maxAttempts: 3,
        intervalMs: 250,
        setTimeoutFn: (fn, delay) => { const id = ++nextTimer; timers.set(id, { fn, delay }); return id },
        clearTimeoutFn: id => { timers.delete(id) },
    })

    capturer.schedule('cam-1', video)
    assert.equal(saved.length, 0)
    assert.equal(timers.size, 1)

    const flushTick = () => {
        for (const [id, entry] of [...timers.entries()]) { timers.delete(id); entry.fn() }
        for (const [id, callback] of [...frameCallbacks.entries()]) { frameCallbacks.delete(id); callback() }
    }
    flushTick()
    assert.equal(saved.length, 0)
    flushTick()
    assert.deepEqual(saved, [['cam-1', 'data:image/jpeg;base64,real']])
    assert.equal(timers.size, 0)
    assert.equal(frameCallbacks.size, 0)

    // A later blank frame must not overwrite an existing valid frame.
    calls = 0
    assert.equal(capturer.captureNow('cam-1', video, { force: true }), false)
    assert.equal(framesById['cam-1'], 'data:image/jpeg;base64,real')

    // Permanently blank stream stops after maxAttempts retries.
    let blankCalls = 0
    const blankCapturer = createThumbnailFrameCapturer({
        capture: () => { blankCalls++; return null },
        onFrame: () => { throw new Error('should not emit blank frame') },
        maxAttempts: 2,
        intervalMs: 100,
        setTimeoutFn: (fn, delay) => { const id = ++nextTimer; timers.set(id, { fn, delay }); return id },
        clearTimeoutFn: id => { timers.delete(id) },
    })
    blankCapturer.schedule('cam-2', { isConnected: true })
    assert.equal(blankCalls, 1)
    flushTick()
    assert.equal(blankCalls, 2)
    flushTick()
    assert.equal(blankCalls, 3)
    assert.equal(timers.size, 0)

    // dispose cancels pending timer and rVFC callbacks cleanly.
    blankCapturer.schedule('cam-3', video)
    for (const [id, entry] of [...timers.entries()]) { timers.delete(id); entry.fn() }
    assert.equal(frameCallbacks.size, 1)
    blankCapturer.dispose()
    assert.equal(frameCallbacks.size, 0)
    assert.equal(timers.size, 0)
})

const source=readFileSync(new URL('../src/components/VideoLayoutControls.vue',import.meta.url),'utf8')
const compiled=compileScript(parse(source).descriptor,{id:'presentation-controls',inlineTemplate:true}).content
const stripped=compiled.replace(/^import\s+.*?from\s+['"].*?['"];?\s*$/gm,'').replace('export default','return')
const vue=await import('vue')
const imported=[...compiled.matchAll(/import\s*\{([^}]+)\}\s*from\s*['"]vue['"]/g)].flatMap(m=>m[1].split(',').map(x=>x.trim().split(/\s+as\s+/))).map(([from,to])=>[to||from,vue[from]])
const deps=Object.fromEntries(imported)
const assets=[...compiled.matchAll(/^import\s+(\w+)\s+from\s+['"][^'"]+['"];?\s*$/gm)].map(match=>match[1])
const controls=new Function('deps',`const {${Object.keys(deps).join(',')}}=deps;const FullScreen={render(){return null}};${assets.map(name=>`const ${name}='test-asset';`).join('')}${stripped}`)(deps)
test('actual layout controls show both named design options and emit the selected mode',async()=>{
    const sent=[],clicks={}
    const app=createSSRApp(controls,{showPresentation:true,presentationMode:'bottom',layoutMode:'1x1',onPresentationSelect:value=>sent.push(value)})
    app.config.globalProperties.$tp=x=>x
    app.component('el-button',{props:['type'],setup(props,{attrs,slots}){if(attrs['aria-label'])clicks[attrs['aria-label']]=attrs.onClick;return()=>h('button',{'data-variant':props.type},slots.default?.())}})
    app.component('el-icon',{template:'<i><slot/></i>'})
    const html=await renderToString(app)
    assert.match(html,/aria-label="默认展示"/)
    assert.match(html,/aria-label="底部排列"/)
    assert.match(html,/aria-pressed="true"/)
    assert.equal((html.match(/data-variant="primary"/g)||[]).length,1)
    clicks['底部排列']()
    assert.deepEqual(sent,['bottom'])
})
