/* SPDX-License-Identifier: MIT */
import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { computed, reactive, ref, watch, effectScope } from 'vue'
import { parse, compileScript, compileTemplate } from 'vue/compiler-sfc'
import { detectionClassForSearch, detectionClassLabel } from '../src/i18n/detectionClasses.js'
import * as flowState from '../src/views/DecisionAI/cloudAi/cloudFlowState.mjs'
import { resolvePlayback } from '../src/views/DecisionAI/cloudAi/cloudPlayback.mjs'
import * as review from '../src/views/DecisionAI/cloudAi/cloudReview.mjs'
import * as cameras from '../src/views/DecisionAI/cloudAi/managedCameras.mjs'
import * as eventDisplay from '../src/views/DecisionAI/cloudAi/cloudEventDisplay.mjs'
import * as workspaceRows from '../src/views/DecisionAI/cloudAi/cloudWorkspaceRows.mjs'
import { audioStateLabel, formatConfidence as formatAudioConfidence } from '../src/utils/audioMonitor.mjs'
import { getTaskTypeLabel } from '../src/utils/algorithmTaxonomy.mjs'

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
  return script.content.replace(/^import (?:\{[^}]+\}|[^\n]+?) from ['"][^'"]+['"]\s*$/gm, '').replace('export default', 'return')
}
const setup = component('CloudAlgorithmConfig')
const workspace = component('cloudAi/CloudCameraWorkspace')
const editor = component('cloudAi/CloudReviewEditor')
const flowEditor = component('cloudAi/CloudFlowEditor')
component('cloudAi/CloudFlowInspector')
component('cloudAi/CloudFlowCanvas')
component('cloudAi/LineCrossingDialog')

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


function mount(t, overrides = {}, target = setup) {
  const calls = []
  const deps = {
    ...flowState, resolvePlayback, CloudFlowCanvas: {}, CloudFlowInspector: {}, Lock: {}, Close: {},
    reactive, nextTick: fn => fn(), onBeforeUnmount() {}, t: text => text,
    ...cameras, ...workspaceRows, audioStateLabel, formatAudioConfidence, getTaskTypeLabel,
    CloudDetectionDetails: {}, CloudCameraWorkspace: {}, CloudFlowEditor: {}, CloudMoreSettings: {}, ArrowDown: {}, ArrowRight: {}, ArrowLeft: {}, View: {}, EditPen: {}, Plus: {},
    Bell: {}, Microphone: {}, formatTime: String, translateUiMessage: String,
    CloudVisionRules: {}, CloudVisionEditor: {}, CloudCameraList: {}, CloudReviewEditor: {}, AudioMonitorPanel: {}, AudioRuleEditor: {}, AudioSimulationDialog: {}, CloudDeviceEvidence: {}, CloudDetectionPlayback: {}, VideoPlay: {}, Picture: {}, Refresh: {}, Search: {}, VideoCamera: {}, ZoomIn: {}, LineCrossingDialog: {}, PassageReport: {},
    ...review, ...eventDisplay, detectionClassForSearch, detectionClassLabel, currentLocale: ref('zh-CN'), computed, ref, watch, onMounted() {}, onUnmounted() {}, useRouter: () => ({}),
    canAccessPage: () => true, menuPermissions: ref([]), translatePhrase: text => text,
    cloudError: error => error.message, ElMessage: { success() {} }, ElMessageBox: { confirm: async () => true },
    authManager: { getIdentitySnapshot: () => 1, isIdentityCurrent: () => true },
    getReviewOptions: async () => ({ code: 200, data: options }),
    audioMonitor: {
      rules: async () => ({ total: 0, records: [] }),
      toggle: async () => true,
      remove: async () => true
    },
    cloudDevice: {
      setReviews: async (...args) => { calls.push(args); return true },
      flows: async () => [],
      visionRules: async () => [],
      list: async () => ({ records: [] })
    }, ...overrides
  }
  const instance = new Function(...Object.keys(deps), target)(...Object.values(deps))
  const scope = effectScope()
  t.after(() => scope.stop())
  const props = { camera: { protocol: 'VLSTREAM', id: '12' }, protocols: {}, canReview: deps.canAccessPage(),
    targets: [{ id: '12', protocol: 'CUSTOM', deviceName: '北门', state: 'ONLINE' }], flow: {} }
  const page = scope.run(() => instance.setup(props, { expose() {}, emit: (...args) => calls.push(args) }))
  return { page, calls, props }
}

const camera = (t, overrides) => mount(t, overrides, workspace)

test('camera detail refresh reads one exact device and updates the parent state', async t => {
  const id = '9007199254740993'
  const requests = []
  const { page, calls, props } = camera(t, {
    cloudDevice: {
      flows: async () => [],
      cameraDetails: async (protocol, ids) => {
        requests.push([protocol, ids])
        return [{ id, protocol: 'ONVIF', state: 'ONLINE' }, { id: '9007199254740992', state: 'ONLINE' },
          { id, deviceName: '北门', state: 'OFFLINE' }]
      }
    }
  })
  props.camera = Object.freeze({ id, protocol: 'VLSTREAM', state: 'ONLINE' })
  page.refreshAll()
  await new Promise(resolve => setImmediate(resolve))
  assert.deepEqual(requests, [['VLSTREAM', [id]]])
  assert.equal(calls.length, 1)
  assert.equal(calls[0][0], 'update:camera')
  const updated = calls[0][1]
  assert.equal(cameras.cameraKey(updated), 'VLSTREAM:' + id)
  assert.equal(cameras.cameraStatus(updated), '离线')
  assert.equal(cameras.canConfigureCamera(updated), false)
  assert.equal(props.camera.state, 'ONLINE')
})

test('camera polling skips overlap and discards superseded, switched and unmounted results', async t => {
  const pending = []
  let dispose
  const { page, props, calls } = camera(t, {
    onUnmounted: fn => { dispose = fn },
    cloudDevice: { flows: async () => [], cameraDetails: () => new Promise(resolve => pending.push(resolve)) }
  })
  page.pollWorkspace()
  page.pollWorkspace()
  assert.equal(pending.length, 1)
  const manual = page.loadCamera()
  assert.equal(pending.length, 2)
  pending[1]([{ id: '12', state: 'OFFLINE' }])
  await manual
  pending[0]([{ id: '12', state: 'ONLINE' }])
  await new Promise(resolve => setImmediate(resolve))
  const switched = page.loadCamera()
  props.camera = { protocol: 'ONVIF', id: '12' }
  pending[2]([{ id: '12', state: 'ONLINE' }])
  await switched
  const last = page.loadCamera()
  dispose()
  pending[3]([{ id: '12', state: 'ONLINE' }])
  await last
  assert.equal(calls.length, 1)
  assert.equal(calls[0][1].state, 'OFFLINE')
})

test('missing permissions, network failures and recovery never retain a stale online badge', async t => {
  const { page, calls, props } = camera(t, {
    cloudDevice: { cameraDetails: async () => {
      if (!calls.length) throw new Error('timeout')
      return calls.length === 1 ? [] : [{ id: 12, state: 'ONLINE' }]
    } }
  })
  props.camera.state = 'ONLINE'
  await page.loadCamera()
  assert.equal(cameras.cameraStatus(calls[0][1]), '待核验取流')
  await page.loadCamera()
  assert.equal(cameras.cameraStatus(calls[1][1]), '不可用')
  props.camera = calls[1][1]
  await page.loadCamera()
  assert.equal(cameras.cameraStatus(calls[2][1]), '在线')
  assert.equal(cameras.canConfigureCamera(calls[2][1]), true)
})

test('deleting a detection flow confirms, calls deleteFlow and reloads flows', async t => {
  const deleted = []
  let reloaded = 0
  const { page } = camera(t, {
    cloudDevice: {
      deleteFlow: async row => { deleted.push(row.id) },
      flows: async () => { reloaded++; return [] }
    }
  })
  const row = { id: 'f-1', revision: 2, enabled: true, name: '安全帽复核流程' }
  page.flows.value = [row]
  await page.removeFlow(row)
  assert.deepEqual(deleted, ['f-1'])
  assert.equal(reloaded, 1)
})

test('deleting an audio rule confirms, calls remove and steps back from an empty page', async t => {
  const deleted = []
  let reloaded = 0
  const { page } = camera(t, {
    audioMonitor: {
      remove: async id => { deleted.push(id) },
      rules: async () => { reloaded++; return { total: 0, records: [] } }
    }
  })
  const row = { id: 'a-1', name: '语音告警', enabled: true }
  page.audioRules.value = [row]
  page.audioPage.value = 2
  await page.removeAudio(row)
  assert.deepEqual(deleted, ['a-1'])
  assert.equal(page.audioPage.value, 1)
  assert.equal(reloaded, 1)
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

const preset = { modelId: '0', name: '人车', source: 'PRESET', annotationType: 'object_detection',
  available: true, labels: { 0: 'person', 2: 'car' } }
function editorFor(t, flowModels = async () => [preset]) {
  return mount(t, { cloudDevice: {
    flowCompute: async () => ({ notice: '仅可查看市场' }), flowModels, passageRules: async () => []
  } }, flowEditor).page
}

test('the camera editor explicitly requests built-ins and accepts preset zero without a GPU', async t => {
  const requests = []
  const page = editorFor(t, async (...args) => { requests.push(args); return [preset] })
  await page.loadFlowModels()
  assert.deepEqual(requests, [[false, true]])
  assert.equal(page.models.value[0].modelId, '0')
  assert.equal(page.computeNotice.value, '仅可查看市场')
  assert.equal(page.smallModelsError.value, '')
})

test('calibration applies only to the selected camera step and survives a catalogue refresh', async t => {
  const page = editorFor(t)
  await page.loadFlowModels()
  Object.assign(page.cameraTargets.value[0], { stream: 'main', streams: [{ supported: true }] })
  page.handleInsert({ slotIndex: 0, kind: 'SMALL' })
  page.handleUpdateStep({ index: 0, patch: { modelId: '0', confidence: .78 } })
  await page.openPassage()
  assert.equal(page.drawing.value.playback.protocol, 'CUSTOM')
  const rule = { ax: .2, ay: .6, bx: .8, by: .6, classId: 0, positiveIn: true, keepAlerts: false }
  page.applyPassage(rule)
  page.handleInsert({ slotIndex: 1, kind: 'JEV' })
  page.handleToggleWhen(1)
  await page.loadFlowModels(true)
  assert.equal(page.steps.value[1].when, 'HIT')
  assert.equal(page.steps.value[0].confidence, .78)
  assert.deepEqual(page.steps.value[0].lineCrossing, rule)
  page.applyPassage(null)
  assert.equal(page.steps.value[1].when, 'ALWAYS')
  assert.ok(!editorFor(t).drawing.value)
})

test('a stale catalogue cannot replace the latest result or restore stale choices', async t => {
  let resolve, count = 0
  const page = editorFor(t, () => count++ ? [] : new Promise(done => { resolve = done }))
  const earlier = page.loadFlowModels()
  await page.loadFlowModels(true)
  resolve([preset])
  await earlier
  assert.deepEqual(page.models.value, [])
})

test('failed catalogue blocks small model validation, not other flows', async t => {
  const page = editorFor(t, async () => { throw new Error('offline') })
  await page.loadFlowModels()
  assert.equal(page.smallModelsError.value, 'offline')
  assert.equal(page.models.value.length, 0)
})

test('silent catalogue auto-refresh updates only on change without flashing loading state or wiping loaded rows', async t => {
  let step = 0
  const added = { ...preset, modelId: '9', name: '新增安全帽' }
  const page = editorFor(t, async () => {
    step += 1
    if (step === 1 || step === 2) return [preset]
    if (step === 3) throw new Error('transient')
    return [preset, added]
  })
  await page.loadFlowModels()
  const initialRef = page.models.value
  assert.equal(initialRef.length, 1)

  const silentPromise = page.loadFlowModels(false, { silent: true })
  assert.equal(page.smallModelsLoading.value, false)
  await silentPromise
  assert.equal(page.models.value, initialRef)

  await page.loadFlowModels(false, { silent: true })
  assert.equal(page.models.value, initialRef)
  assert.equal(page.smallModelsError.value, '')

  await page.loadFlowModels(false, { silent: true })
  assert.equal(page.smallModelsLoading.value, false)
  assert.deepEqual(page.models.value.map(item => item.modelId), ['0', '9'])
})

test('unified camera workspace merges detection flows and audio rules into one table without legacy model splits', () => {
  const flows = [
    { id: 'f-1', name: '安全帽复核流程', enabled: true, state: 'RUNNING', steps: [] },
    { id: 'f-2', name: '周界入侵排查', enabled: false, state: 'DISABLED', steps: [] }
  ]
  const audioRules = [{ id: 'a-1', enabled: false, runtimeState: 'DISABLED', name: '语音告警' }]

  const rows = workspaceRows.buildWorkspaceRows({ flows, audioRules })
  assert.deepEqual(rows.map(item => item.rowKey), ['flow:f-1', 'flow:f-2', 'audio:a-1'])
  assert.equal(workspaceRows.filterWorkspaceRows(rows, 'flow').length, 2)
  assert.equal(workspaceRows.filterWorkspaceRows(rows, 'audio').length, 1)
  assert.equal(workspaceRows.filterWorkspaceRows(rows, 'all').length, 3)

  const tabs = workspaceRows.buildCategoryTabs({
    flowCount: 2, flowRunning: 1, audioTotal: 1, audioRunning: 0
  })
  assert.deepEqual(tabs.map(tab => [tab.key, tab.count, tab.running]), [
    ['all', 3, 1],
    ['flow', 2, 1],
    ['audio', 1, 0]
  ])

  assert.deepEqual(workspaceRows.summarizeWorkspaceStatus(rows, 3), {
    total: 3, running: 1, disabled: 2, allLoadedDisabled: false
  })
  assert.deepEqual(workspaceRows.summarizeWorkspaceStatus([rows[1], rows[2]], 2), {
    total: 2, running: 0, disabled: 2, allLoadedDisabled: true
  })
})
