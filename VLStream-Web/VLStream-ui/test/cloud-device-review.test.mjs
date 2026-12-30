/* SPDX-License-Identifier: MIT */
import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { computed, reactive, ref, watch, effectScope } from 'vue'
import { parse, compileScript, compileTemplate } from 'vue/compiler-sfc'
import { detectionClassForSearch, detectionClassLabel } from '../src/i18n/detectionClasses.js'
import * as review from '../src/views/DecisionAI/cloudAi/cloudReview.mjs'
import * as eventDisplay from '../src/views/DecisionAI/cloudAi/cloudEventDisplay.mjs'

const options = [
  { id: '-1', visionProvider: true, available: true, modelName: 'Qwen3-VL' },
  { id: '90071992547409933', available: true, modelName: 'LLM' },
  { id: '17', available: false, modelName: 'disabled' }
]
const off = { id: 'a', revision: 2, reviewEnabled: false }
const on = { id: 'b', revision: 4, reviewEnabled: true, reviewProviderId: '-1', reviewPrompt: '入口' }
const other = { ...on, id: 'c', reviewProviderId: options[1].id, reviewPrompt: '出口' }

test('only explicit and available models can be saved, including IDs longer than a JS integer', () => {
  const draft = review.reviewDraft()
  assert.deepEqual(review.reviewPayload(draft), { enabled: false })
  draft.enabled = true
  for (const providerId of ['', '17', 'deleted']) {
    assert.equal(review.validReview({ ...draft, providerId }, options), false)
  }
  for (const row of [on, other]) {
    const rule = review.reviewDraft([row])
    assert.equal(review.validReview(rule, options), true)
    assert.equal(review.reviewPayload(rule).providerId, row.reviewProviderId)
    assert.equal(review.validReview({ ...rule, promptTemplate: 'a'.repeat(2001) }, options), false)
    assert.deepEqual(review.reviewPayload({ ...rule, enabled: false }), { enabled: false })
  }
})

test('common fields are prefilled but batch editing never picks the first differing rule', () => {
  assert.deepEqual(review.reviewDraft([on, other]), { enabled: true, providerId: '', promptTemplate: '' })
  assert.equal(review.reviewDraft([on, off]).providerId, '')
  assert.deepEqual(review.reviewDraft([on, on]), { enabled: true, providerId: '-1', promptTemplate: '入口' })
  assert.deepEqual(review.newBindingReviews([off, on, other].map(row => ({
    modelId: row.id, review: review.reviewDraft([row])
  }))), {
    b: { enabled: true, providerId: '-1', promptTemplate: '入口' },
    c: { enabled: true, providerId: other.reviewProviderId, promptTemplate: '出口' }
  })
  assert.equal(review.reviewStatus('REJECTED'), '确认误报')
  assert.equal(review.reviewStatus('MANUAL_REVIEW'), '需要人工复核')
})

function component(file) {
  const filename = new URL('../src/views/DecisionAI/' + file + '.vue', import.meta.url)
  const { descriptor } = parse(readFileSync(filename, 'utf8'))
  const script = compileScript(descriptor, { id: 'review' })
  const template = compileTemplate({ id: 'review', filename: file, source: descriptor.template.content,
    compilerOptions: { bindingMetadata: script.bindings } })
  assert.deepEqual(template.errors, [])
  return script.content.replace(/^import .*$/gm, '').replace('export default', 'return')
}
const setup = component('CloudAlgorithmConfig')
const editor = component('cloudAi/CloudReviewEditor')

test('drawer hides the off-state hint and explains the current detection rule when enabled', () => {
  const deps = {
    ...review, computed, detectionClassLabel, currentLocale: ref('zh-CN'),
    t: (text, args) => text.replace(/\{(\w+)\}/g, (_, key) => args[key])
  }
  const component = new Function(...Object.keys(deps), editor)(...Object.values(deps))
  const props = reactive({
    compact: true, options, modelValue: review.reviewDraft(),
    rule: { labels: { 0: '未戴安全帽', 1: 'person' }, classes: [0], confidence: 0.5, reportInterval: 30 }
  })
  const { help } = component.setup(props, { expose() {}, emit() {} })
  assert.equal(help.value, '')
  props.modelValue.enabled = true
  assert.match(help.value, /未戴安全帽.*50%.*确认后才告警.*转人工.*30 秒/)
  Object.assign(props.rule, { classes: [1], confidence: 0.575, reportInterval: 12 })
  assert.match(help.value, /人员.*57\.5%.*12 秒/)
  props.rule.classes = [0, 1]
  assert.match(help.value, /所选类别/)
  props.rule.classes = []
  assert.match(help.value, /全部类别/)
  props.modelValue.enabled = false
  assert.equal(help.value, '')
  props.compact = false
  assert.match(help.value, /直接告警/)
})


function mount(t, overrides = {}) {
  const calls = []
  const deps = {
    CloudVisionRules: {}, CloudVisionEditor: {}, CloudCameraList: {}, CloudReviewEditor: {}, AudioMonitorPanel: {}, CloudDeviceEvidence: {}, CloudDetectionPlayback: {}, VideoPlay: {}, Picture: {}, Refresh: {}, Search: {}, VideoCamera: {}, ZoomIn: {}, LineCrossingDialog: {}, PassageReport: {},
    ...review, ...eventDisplay, detectionClassForSearch, detectionClassLabel, currentLocale: ref('zh-CN'), computed, ref, watch, onMounted() {}, onUnmounted() {}, useRouter: () => ({}),
    canAccessPage: () => true, menuPermissions: ref([]), translatePhrase: text => text,
    cloudError: error => error.message, ElMessage: { success() {} }, ElMessageBox: { confirm: async () => true },
    authManager: { getIdentitySnapshot: () => 1, isIdentityCurrent: () => true },
    getReviewOptions: async () => ({ code: 200, data: options }),
    cloudDevice: {
      setReviews: async (...args) => { calls.push(args); return true },
      list: async () => ({ records: [] })
    }, ...overrides
  }
  const instance = new Function(...Object.keys(deps), setup)(...Object.values(deps))
  const scope = effectScope()
  t.after(() => scope.stop())
  const page = scope.run(() => instance.setup({}, { expose() {} }))
  return { page, calls }
}

test('dialog submits binding revisions and instructions together, without a GPU operation', async t => {
  const { page, calls } = mount(t)
  page.editReview([off, on])
  await Promise.resolve()
  assert.equal(page.canSaveReview.value, false)
  page.draft.value.providerId = '-1'
  page.draft.value.promptTemplate = '  北门  '
  await page.saveReview()
  assert.deepEqual(calls, [[{ a: 2, b: 4 }, { enabled: true, providerId: '-1', promptTemplate: '北门' }]])
  assert.equal(page.reviewing.value.length, 0)
  page.editReview([on])
  page.draft.value.enabled = false
  await page.saveReview()
  assert.deepEqual(calls[1], [{ b: 4 }, { enabled: false }])
})

test('missing permission, unavailable options and changed login prevent writes', async t => {
  const denied = mount(t, { canAccessPage: () => false })
  const stale = mount(t, { authManager: { getIdentitySnapshot: () => 1, isIdentityCurrent: () => false } })
  const failed = mount(t, { getReviewOptions: async () => { throw Error('offline') } })
  for (const { page, calls } of [denied, stale, failed]) {
    page.editReview([on])
    page.draft.value.promptTemplate = '新要求'
    await Promise.resolve()
    await page.saveReview()
    assert.deepEqual(calls, [])
  }
  assert.equal(failed.page.reviewError.value, 'offline')
  assert.equal(stale.page.reviewSaveError.value, '登录身份已变化')
})

test('new rules submit one review per selected model, separate from the GPU payload', async t => {
  let request
  const { page } = mount(t, { cloudDevice: {
    bind: async () => ({ grantId: 'grant' }),
    save: async value => { request = value; return { accepted: true } },
    list: async () => ({ records: [] })
  } })
  page.nodeId.value = 'gpu'
  page.gpuReady.value = true
  page.models.value = ['first', 'other'].map(modelId => ({ modelId, available: true }))
  page.targets.value = [{ id: 'camera', stream: 'main', protocol: 'VLSTREAM' }]
  page.choose({ modelId: 'first' })
  page.choose({ modelId: 'other' })
  page.chosen.value[0].review.enabled = true
  await Promise.resolve()
  assert.equal(page.canSaveBindings.value, false)
  page.chosen.value[0].review.providerId = '-1'
  page.chosen.value[0].review.promptTemplate = '入口'
  assert.equal(page.canSaveBindings.value, true)
  await page.save(false)
  assert.deepEqual(request.reviews, { first: { enabled: true, providerId: '-1', promptTemplate: '入口' } })
  assert.equal(request.config.enabled, false)
  assert.equal(request.config.models.length, 2)
  assert.ok(!JSON.stringify(request.config).includes('入口'))
})

test('cloud event search retains the typed name while looking up its localized detection class', async t => {
  let query
  const { page } = mount(t, { cloudDevice: {
    events: async params => { query = params; return { records: [], total: 0 } }
  } })
  page.eventSearch.value = ' 人员 '
  page.searchEvents()
  assert.deepEqual(query, { page: 1, size: 20, search: '人员', detectionClass: 'person' })
  assert.equal(detectionClassForSearch('person', 'en-US'), undefined)
  assert.equal(detectionClassForSearch('自定义区域', 'zh-CN'), undefined)
})

const flush = () => new Promise(resolve => setImmediate(resolve))
const preset = available => ({ modelId: '0', systemPreset: true, available, labels: { 0: 'person', 2: 'car' } })
const picker = (t, environment) => mount(t, {
  cloudAi: { streams: async () => [{ supported: true }] },
  cloudDevice: {
    nodes: async () => [{ id: 'off', enabled: false }, { id: 'A', enabled: true }, { id: 'B', enabled: true }],
    models: async () => [preset(false), { modelId: 'model', available: true }],
    environment
  }
}).page

test('opening YOLO selects an enabled GPU and refreshes silently without wiping the alert draft', async t => {
  const ids = []
  let status = { ready: true, preset: preset(true) }
  const page = picker(t, async id => {
    ids.push(id)
    if (status instanceof Error) throw status
    return status
  })
  await page.openPicker([{ protocol: 'RTSP', id: '1' }])
  await flush()
  assert.deepEqual(ids, ['A'])
  assert.equal(page.gpuReady.value, true)
  assert.equal(page.models.value[0].available, true)
  page.choose(page.models.value[0])
  page.chosen.value[0].confidence = 0.91
  page.chosen.value[0].review.promptTemplate = '门口'
  assert.equal(page.canSaveBindings.value, true)
  status = { ready: true, preset: preset(false) }
  await page.refreshGpu()
  assert.equal(page.canSaveBindings.value, false)
  assert.equal(page.models.value[1].available, true)
  status = new Error('GPU offline')
  await page.refreshGpu()
  assert.equal(page.gpuReady.value, false)
  assert.equal(page.formError.value, '')
  status = { ready: true, preset: preset(true) }
  await page.refreshGpu()
  assert.equal(page.canSaveBindings.value, true)
  assert.equal(page.chosen.value[0].confidence, 0.91)
  assert.equal(page.chosen.value[0].review.promptTemplate, '门口')
  const view = readFileSync(new URL('../src/views/DecisionAI/CloudAlgorithmConfig.vue', import.meta.url), 'utf8')
  assert.doesNotMatch(view, /检查运行环境|checkNode\(|GPU运行环境检查通过/)
})

test('switching GPUs guards against late results and avoids duplicate checks across engine switches', async t => {
  const ids = [], release = {}
  const page = picker(t, id => {
    ids.push(id)
    return new Promise(resolve => { release[id] = resolve })
  })
  await page.openPicker([{ protocol: 'RTSP', id: '1' }])
  await flush()
  page.nodeId.value = 'B'
  page.engine.value = 'vision'
  await page.refreshGpu()
  page.engine.value = 'yolo'
  await page.refreshGpu()
  assert.deepEqual(ids, ['A', 'B'])
  release.B({ ready: true, preset: preset(true) })
  await flush()
  release.A({ ready: false })
  await flush()
  assert.equal(page.nodeId.value, 'B')
  assert.equal(page.gpuReady.value, true)
  assert.equal(page.models.value[0].available, true)
  page.opened.value = false
  page.pollVisual()
  await page.refreshGpu()
  assert.deepEqual(ids, ['A', 'B'])
})

test('only a visible YOLO drawer retries failed checks, and checks stop during a save', async t => {
  let count = 0
  const page = picker(t, async () => ({ ready: ++count > 1, preset: preset(true) }))
  const now = Date.now()
  t.mock.method(Date, 'now', () => now)
  await page.openPicker([{ protocol: 'RTSP', id: '1' }])
  await flush()
  assert.equal(page.gpuReady.value, false)
  page.pollVisual()
  assert.equal(count, 1)
  Date.now.mock.mockImplementation(() => now + 10001)
  page.saving.value = true
  page.pollVisual()
  assert.equal(count, 1)
  page.saving.value = false
  page.pollVisual()
  await flush()
  assert.equal(page.gpuReady.value, true)
  assert.equal(count, 2)
  page.pollVisual()
  assert.equal(count, 2)
  Date.now.mock.mockImplementation(() => now + 41000)
  page.pollVisual()
  await flush()
  assert.equal(count, 3)
})

test('deleting a YOLO binding confirms, calls deleteBinding, clears active drawers and steps back from an empty page', async t => {
  const deleted = []
  let reloaded = 0
  const { page } = mount(t, {
    cloudDevice: {
      deleteBinding: async row => { deleted.push(row.id) },
      list: async () => { reloaded++; return { records: [], total: 0 } }
    }
  })
  const row = { id: 'b-1', revision: 4, enabled: true }
  page.bindings.value = [row]
  page.bindingPage.value = 2
  page.checked.value = [row]
  page.preview.value = row
  page.calibrating.value = row
  await page.removeBinding(row)
  assert.deepEqual(deleted, ['b-1'])
  assert.equal(page.bindingPage.value, 1)
  assert.deepEqual(page.checked.value, [])
  assert.equal(page.preview.value, null)
  assert.equal(page.calibrating.value, null)
  assert.equal(reloaded, 1)
})
