import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import { computed, effectScope, nextTick, ref, shallowReactive, watch } from 'vue'
import { compileScript, parse } from 'vue/compiler-sfc'

const file = new URL('../src/views/AlgorithmTraining/components/SmartAnnotationReview.vue', import.meta.url)
const descriptor = parse(readFileSync(file, 'utf8')).descriptor
const script = compileScript(descriptor, { id: 'annotation-review-test' }).content
const setupScript = script.replace(/^import .*$/gm, '').replace('export default', 'return')
const deps = { computed, ref, watch, uiText: value => value, ElMessage: {}, ElMessageBox: {}, PixelAnnotationEditor: {} }
const component = new Function(...Object.keys(deps), setupScript)(...Object.values(deps))

test('a review mounted with an existing sample restores its regions immediately and resets on sample change', async () => {
    const region = { labelId: 19, x: 2, y: 3, width: 4, height: 5 }
    const props = shallowReactive({
        item: { candidate: { boxesJson: JSON.stringify([region]) } },
        labels: [{ id: 19, name: '面板' }],
    })
    const scope = effectScope()
    try {
        const review = scope.run(() => component.setup(props, { expose() {}, emit() {} }))
        assert.deepEqual(review.boxes.value, [{ ...region, labelId: '19' }])
        assert.equal(review.newLabel.value, '19')
        assert.equal(review.dirty.value, false)

        review.boxes.value[0].width = 7
        assert.equal(review.dirty.value, true)
        props.item = { candidate: { boxesJson: '[]' } }
        await nextTick()
        assert.deepEqual(review.boxes.value, [])
        assert.equal(review.dirty.value, false)
    } finally {
        scope.stop()
    }
})

test('mask readiness waits for image and overlay loading and reports incomplete semantic coverage', async () => {
    const file = new URL('../src/views/AlgorithmTraining/components/PixelAnnotationEditor.vue', import.meta.url)
    const script = compileScript(parse(readFileSync(file, 'utf8')).descriptor, { id:'pixel-review-ready' }).content
    const queued = []
    class DeferredImage {
        set src(url) { this.url = url; queued.push(this) }
    }
    const dependencies = {computed, nextTick, ref, watch, onBeforeUnmount() {}, uiText:text => text, Image:DeferredImage}
    const source = script.replace(/^import .*$/gm, '').replace('export default','return')
    const pixel = new Function(...Object.keys(dependencies),source)(...Object.values(dependencies))
    const props = shallowReactive({kind:'semantic_segmentation',imageUrl:'test:image',width:4,height:3,regions:[],labels:[]})
    const events = []
    const scope = effectScope()
    const flush = () => new Promise(resolve => setImmediate(resolve))
    try {
        const editor = scope.run(() => pixel.setup(props,{expose() {},emit:(...event)=>events.push(event)}))
        assert.deepEqual(events,[])
        const base = queued.shift()
        Object.assign(base,{naturalWidth:4,naturalHeight:3}); base.onload()
        await flush()
        assert.deepEqual(events,[['preview-ready',{url:'test:image',acceptHint:'请为剩余像素指定类别后再确认。'}]])
        props.regions = [{maskData:'broken-mask'}]
        await nextTick()
        const reloaded = queued.shift()
        Object.assign(reloaded,{naturalWidth:4,naturalHeight:3}); reloaded.onload()
        await flush()
        queued.shift().onerror()
        await flush()
        assert.match(editor.error.value,/掩膜加载失败/)
        assert.equal(events.length,1)
    } finally { scope.stop() }
})
