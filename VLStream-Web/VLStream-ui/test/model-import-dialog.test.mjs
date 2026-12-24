import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import { computed, effectScope, ref, shallowReactive, watch } from 'vue'
import { compileScript, parse } from 'vue/compiler-sfc'
import * as helpers from '../src/utils/modelImport.mjs'

const path = new URL('../src/components/BusinessAssistant/ModelImportDialog.vue', import.meta.url)
const descriptor = parse(readFileSync(path, 'utf8')).descriptor
const setup = compileScript(descriptor, { id: 'model-import-dialog' }).content
    .replace(/^import [\s\S]*? from '[^'\n]+'\s*$/gm, '').replace('export default', 'return')
const algorithm = { id: '2105220271139991553', category: 'classify', name: '图形' }
const model = { id: '2128092458544910338', algorithmId: algorithm.id, modelName: '形状识别',
    version: 1, annotationType: 'image_classification' }
const initial = { algorithmId: algorithm.id, name: model.modelName, version: '1', mode: 'files' }
const flush = () => new Promise(resolve => setImmediate(resolve))

async function open(t, seeds = initial, api = {}) {
    let uploads = 0
    let identityChanged = false
    let unmount
    const events = []
    const upload = async (payload, onProgress) => {
        uploads++
        onProgress({ loaded: 5, total: 6 })
        return api.upload ? api.upload(payload) : { data: { id: model.id } }
    }
    const deps = {
        ...helpers, importTaskTypes: helpers.modelImportTypes, computed, watch, ref,
        onBeforeUnmount: fn => { unmount = fn }, uiText: text => text, ElMessage: { success() {}, warning() {} },
        captureComputeIdentity: () => ({ assertCurrent: () => assert.equal(identityChanged, false) }),
        getAlgorithmById: api.algorithm || (async () => ({ data: algorithm })),
        getAlgorithmPage: api.page || (async () => ({ data: { records: [algorithm], total: 1 } })),
        getModelById: api.detail || (async id => { assert.equal(id, model.id); return { data: model } }),
        importModelFiles: upload, importModelArchive: upload
    }
    const component = new Function(...Object.keys(deps), setup)(...Object.values(deps))
    const props = shallowReactive({ modelValue: true, initialValues: seeds, portal: 'body' })
    const scope = effectScope()
    const vm = scope.run(() => component.setup(props, { expose() {}, emit: (...event) => events.push(event) }))
    t.after(() => { unmount(); scope.stop() })
    await flush()
    Object.assign(vm.importForm.value, { file: new File(['pt'], 'trained.pt'), dataYaml: new File(['nc: 1'], 'classes.yaml') })
    return { vm, events, uploads: () => uploads, expire: () => { identityChanged = true },
        hide: () => { props.modelValue = false },
        reopen: values => { props.modelValue = true; props.initialValues = values }, unmount }
}

test('opening another campus card in the same render binds only the newly selected algorithm', async t => {
    const next = { id: '2105220271139991554', name: '人员离岗', category: 'detect' }
    const fixture = await open(t, initial, { algorithm: async id => ({ data: id === next.id ? next : algorithm }) })
    fixture.hide()
    await flush()
    fixture.reopen({ name: next.name, algorithmId: next.id, algorithmName: next.name, annotationType: 'object_detection' })
    await flush()
    assert.equal(fixture.vm.importForm.value.algorithmId, next.id)
    assert.equal(fixture.vm.importForm.value.modelName, next.name)
    assert.equal(fixture.vm.importForm.value.annotationType, 'object_detection')
    assert.equal(fixture.uploads(), 0)
})

test('looks up the exact algorithm and emits its verified imported model only after the detail GET', async t => {
    const fixture = await open(t)
    assert.equal(fixture.vm.importForm.value.algorithmId, algorithm.id)
    assert.equal(fixture.vm.importForm.value.annotationType, 'image_classification')
    await fixture.vm.handleImportSubmit()
    assert.equal(fixture.uploads(), 1)
    assert.deepEqual(fixture.events, [['imported', { ...model, name: model.modelName }], ['update:modelValue', false]])
})

test('a mismatched detail can be rechecked without uploading the files again', async t => {
    let reads = 0
    const fixture = await open(t, initial, { detail: async () => ({ data: { ...model, version: ++reads === 1 ? 2 : 1 } }) })
    await fixture.vm.handleImportSubmit()
    assert.deepEqual(fixture.events, [])
    await fixture.vm.handleImportSubmit()
    await fixture.vm.recheckReceipt()
    assert.equal(fixture.uploads(), 1)
    assert.equal(reads, 2)
    assert.equal(fixture.events[0][0], 'imported')
})

test('an uncertain POST or missing receipt cannot submit a second time or claim success', async t => {
    const gatewayError = Object.assign(new Error('upstream unavailable'), { data: { code: 502, msg: 'Bad gateway' } })
    for (const reply of [async () => { throw new Error('connection reset') }, async () => { throw gatewayError }, async () => ({ data: true })]) {
        const fixture = await open(t, initial, { upload: reply })
        await fixture.vm.handleImportSubmit()
        await fixture.vm.handleImportSubmit()
        fixture.vm.closeDialog(false)
        assert.equal(fixture.uploads(), 1)
        assert.deepEqual(fixture.events, [['unverified', { id: null }], ['update:modelValue', false]])
    }
})

test('same-name algorithms and truncated lists require an explicit selection', async t => {
    for (const page of [{ records: [algorithm, { ...algorithm, id: '25' }], total: 2 }, { records: [algorithm], total: 101 }]) {
        const fixture = await open(t, { algorithmName: '图形' }, { page: async () => ({ data: page }) })
        assert.equal(fixture.vm.importForm.value.algorithmId, '')
    }
    const exact = await open(t, { algorithmName: '图形' })
    assert.equal(exact.vm.importForm.value.algorithmId, algorithm.id)
    assert.equal(exact.vm.importForm.value.annotationType, 'image_classification')
})

test('rejects a mismatched algorithm type or identity changes before upload', async t => {
    const wrong = await open(t, { ...initial, annotationType: 'semantic_segmentation' })
    assert.equal(wrong.vm.importForm.value.algorithmId, '')
    await wrong.vm.handleImportSubmit()
    assert.equal(wrong.uploads(), 0)
    const expired = await open(t)
    expired.expire()
    await expired.vm.handleImportSubmit()
    assert.equal(expired.uploads(), 0)
})

test('closing a dialog mid-flight does not emit the receipt into a different session', async t => {
    let finish
    const wait = new Promise(resolve => { finish = resolve })
    const fixture = await open(t, initial, { detail: () => wait })
    const submission = fixture.vm.handleImportSubmit()
    await flush()
    fixture.unmount()
    finish({ data: model })
    await submission
    assert.deepEqual(fixture.events, [])
})

test('hiding the assistant after the POST starts retires the upload and reports the outstanding submission only to its owner', async t => {
    for (const switchIdentity of [false, true]) {
        let finish
        const fixture = await open(t, initial, {upload:() => new Promise(resolve => { finish = resolve })})
        const submitted = fixture.vm.handleImportSubmit()
        await flush()
        assert.equal(fixture.uploads(), 1)
        if (switchIdentity) fixture.expire()
        fixture.hide()
        finish({data:{id:model.id}})
        await submitted
        assert.deepEqual(fixture.events, switchIdentity ? [] : [['unverified', {id:null}]])
    }
})

test('the original four tasks accept paired PT/YAML or one ZIP and enforce exact identifiers and size limits', () => {
    const fields = { ...initial, modelName: model.modelName, mode: 'zip', archive: new File(['zip'], 'model.ZIP') }
    for (const { value: annotationType } of helpers.modelImportTypes.filter(item => item.modality === 'vision')) {
        const form = { ...fields, annotationType }
        assert.deepEqual([...helpers.buildModelImport(form).payload.keys()].sort(),
            ['algorithmId', 'annotationType', 'archive', 'description', 'modelName', 'version'])
        const pair = { ...form, mode: 'files', file: new File(['pt'], 'saved.PT'), dataYaml: new File(['nc: 1'], 'labels.YML') }
        const built = helpers.buildModelImport(pair)
        assert.equal(built.payload.get('algorithmId'), algorithm.id)
        assert.equal(built.payload.get('dataYaml').name, 'labels.YML')
        assert.throws(() => helpers.buildModelImport({ ...form, algorithmId: Number(algorithm.id) }), /所属算法/)
        assert.throws(() => helpers.buildModelImport({ ...pair, dataYaml: { name: 'labels.yaml', size: 1024 * 1024 + 1 } }), /1 MiB/)
        assert.throws(() => helpers.buildModelImport({ ...pair, file: new File(['wrong'], 'model.onnx') }), /\.pt/)
    }
})

test('audio imports accept optional config and preserve raw archives without relaxing vision', () => {
  const file = name => new File(['data'], name)
  const form = { ...initial, annotationType: 'speech_recognition', modelName: '转写', file: file('model.onnx') }
  const build = overrides => helpers.buildModelImport({ ...form, ...overrides }).payload
  assert.equal(build().has('dataYaml'), false)
  assert.equal(build({ file: file('model.pt'), dataYaml: file('config.json') }).get('dataYaml').name, 'config.json')
  assert.equal(build({ mode: 'zip', archive: file('bundle.zip') }).get('archive').name, 'bundle.zip')
  assert.equal(build({ file: file('bundle.zip') }).get('file').name, 'bundle.zip')
  assert.throws(() => build({ dataYaml: file('wrong.txt') }))
  assert.throws(() => build({ annotationType: 'object_detection', file: file('model.pt') }))
  assert.throws(() => build({ annotationType: 'object_detection', dataYaml: file('config.yaml') }))
})
