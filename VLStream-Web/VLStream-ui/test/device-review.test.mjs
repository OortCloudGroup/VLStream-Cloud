/* SPDX-License-Identifier: MIT */
import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { computed, ref, shallowRef } from 'vue'
import * as logic from '../src/utils/deviceReview.mjs'

test('firmware model names use the small-model label without changing identifiers or filenames', () => {
  const model = { modelId: 'local-lpr-italy-yolov9t-384', modelName: '意大利车牌检测（YOLOv9-T）' }
  const [row] = logic.commonReviewModels([{ models: [model] }], '小模型')
  assert.equal(row.modelId, model.modelId)
  assert.equal(row.modelName, '意大利车牌检测（小模型 v9-T）')
  assert.equal(model.modelName, '意大利车牌检测（YOLOv9-T）')
  assert.equal(logic.formatModelLabel('YOLO 检测', '小模型'), '小模型 检测')
  assert.equal(logic.formatModelLabel('myYOLO detector', 'small model'), 'myYOLO detector')
  assert.equal(logic.formatModelLabel('yolov8n.om', '小模型'), 'yolov8n.om')
  assert.equal(logic.formatModelLabel('yolov9-T-384', '小模型'), 'yolov9-T-384')
  assert.equal(logic.formatModelLabel('YOLOv8n', 'small model'), 'small model v8n')
  assert.equal(logic.commonReviewModels([{ models: [{modelId: 'YOLOv8n'}] }])[0].modelName, 'YOLOv8n')
})

const longId = '2084113252656033829'
test('device list loads full inventories for online cameras only, with bounded concurrency and heartbeat fallback', async () => {
  const rows = ['CAM-A', 'CAM-B', 'CAM-C', 'CAM-D', 'CAM-E', 'CAM-F', 'CAM-G'].map(deviceId =>
    ({ deviceId, online: deviceId !== 'CAM-G', modelsJson: 'builtins' }))
  const requests = [], updates = []
  let active = 0, peak = 0
  await logic.refreshOnlineInventories(rows, async (id, opts) => {
    requests.push([id, opts.silentError])
    peak = Math.max(peak, ++active)
    await Promise.resolve()
    active--
    if (id === 'CAM-A') throw Error('old firmware')
    if (id === 'CAM-B') return { code: 200, data: [] }
    if (id === 'CAM-C') rows[2].modelsJson = 'new heartbeat'
    if (id === 'CAM-D') rows[3].online = false
    if (id === 'CAM-E') return { code: 403, data: [{ modelId: 'ignore' }] }
    return { code: 200, data: [{ modelId: longId }] }
  }, () => true, (row, models) => updates.push([row.deviceId, models]))
  assert.equal(peak, 2)
  assert.deepEqual(requests, rows.slice(0, 6).map(row => [row.deviceId, true]))
  assert.deepEqual(updates, [['CAM-F', [{ modelId: longId }]]])
})

test('late inventory results are ignored after a page, device or tenant change', async () => {
  const rows = ['a', 'b', 'c', 'd'].map(deviceId => ({ deviceId, online: true }))
  const requests = [], updates = []
  let current = true
  await logic.refreshOnlineInventories(rows, async id => {
    requests.push(id)
    if (id === 'a') rows[0].deviceId = 'another'
    await Promise.resolve()
    if (id === 'b') current = false
    return { code: 200, data: [{ modelId: longId }] }
  }, () => current, row => updates.push(row))
  assert.deepEqual(requests, ['a', 'b'])
  assert.deepEqual(updates, [])
})

const inventory = [
  { modelId: 'builtin-helmet', modelName: '检测', status: 'running' },
  { modelId: longId, modelName: '检测', status: 'stopped' }
]
const providers = [
  { id: -1, available: true, modelName: 'vision', visionProvider: true },
  { id: '9', available: true, modelName: 'custom' },
  { id: '8', available: false, modelName: 'revoked' }
]
const initial = { enabled: true, mode: 'ALL', providerId: -1, revision: '7', promptTemplate: '门内', algorithms: [] }

test('the wire ID, never the display name or a rounded JS number, distinguishes algorithms', () => {
  const rows = logic.mergeInventory([...inventory, ...inventory, { modelId: Number(longId) },
    { modelId: 'speech', modality: 'audio' }, { modelId: 'audio', category: 'soundClassification' },
    { modelId: 'sound', kind: 'audio' }, { modelId: 'voice', modelKind: 'AUDIO' }, { algorithmId: 21 }])
  assert.deepEqual(rows.map(row => row.modelId), ['builtin-helmet', longId, '21'])
  assert.equal(rows[1].status, 'stopped')
  Object.assign(rows[1], { selected: true, providerId: '9', promptTemplate: '车辆' })
  const missing = logic.mergeInventory([], rows)
  assert.equal(missing.length, 1)
  assert.equal(missing[0].reported, false)
  const [back] = logic.mergeInventory([{ modelId: longId, modelName: '新名称' }], missing)
  assert.equal(back.modelName, '新名称')
  assert.equal(back.promptTemplate, '车辆')
  assert.equal(back.providerId, '9')
  assert.ok(back.reported && back.selected)
})

test('ALL covers future reports, SELECTED and OFF do not; inactive overrides remain in the draft', () => {
  const form = { ...initial, providerId: '-1', algorithms: logic.mergeInventory(inventory) }
  const [a, b] = form.algorithms
  Object.assign(b, { providerId: '8', promptTemplate: ' 待授权 ' })
  assert.equal(logic.validDeviceRule(form, providers), false)
  logic.setReviewed(form, b, false)
  assert.equal(form.mode, 'SELECTED')
  assert.equal(logic.isReviewed(form.mode, a), true)
  assert.equal(logic.validDeviceRule(form, providers), true)
  assert.equal(logic.deviceRulePayload(form).algorithms[1].promptTemplate, '待授权')
  logic.setReviewed(form, a, false)
  assert.equal(form.mode, 'OFF')
  assert.deepEqual(logic.deviceRulePayload(form), { mode: 'OFF', enabled: false, revision: '7' })
  assert.equal(logic.validDeviceRule(form, []), true)
  logic.setReviewed(form, a, true)
  assert.equal(form.mode, 'SELECTED')
  assert.equal(b.providerId, '8')
  const next = logic.mergeInventory([...inventory, { modelId: 'new' }], form.algorithms)[2]
  assert.equal(logic.isReviewed('SELECTED', next), false)
  assert.equal(logic.isReviewed('ALL', next), true)
  assert.equal(logic.isReviewed('OFF', next), false)
})

const script = readFileSync(new URL('../src/components/DeviceReviewDialog.vue', import.meta.url), 'utf8')
  .split('<script setup>')[1].split('</script>')[0].replace(/^import (?:\{[^}]+\}|[^\n]+?) from ['"][^'"]+['"]\s*$/gm, '')

const reviewFlow = { deviceAlert: false, steps: [{ kind: 'VISION', when: 'ALWAYS', alert: true, prompt: '复核' }] }
async function open(ids = null, mocks = {}) {
  const writes = [], actions = [], messages = []
  const deps = {
    ...logic, computed, defineAsyncComponent: () => ({}), ref, shallowRef, t: text => text,
    onMounted() {}, onBeforeUnmount() {},
    defineProps: () => ids ? { devices: ids.map(deviceId => ({ deviceId, online: false })) } : { deviceId: 'CAM-A' },
    defineEmits: () => action => actions.push(action),
    authManager: { getIdentitySnapshot: () => 'tenant', isIdentityCurrent: id => id === 'tenant' },
    ElMessage: { success() {}, error: msg => messages.push(msg) }, ElMessageBox: { confirm: () => actions.push('confirmed') },
    getDeviceReviewFlows: async (deviceId, identity) => {
      assert.equal(identity, 'tenant')
      return { code: 200, data: { deviceId, revision: '7', models: inventory } }
    },
    saveDeviceReviewFlow: async (body, identity) => {
      assert.equal(identity, 'tenant')
      writes.push(body)
      return { code: 200, data: body.targets.length }
    },
    ...mocks
  }
  const vm = new Function(...Object.keys(deps), script +
    '\nreturn {load, close, openFlow, receiveReview, removeFlow, flowRow, groups, summary, error, loading, saving}')(...Object.values(deps))
  await vm.load()
  return { ...vm, writes, actions, deps, messages }
}

test('only installed models are exposed and one confirmation saves only that model without enabling any other', async () => {
  const vm = await open()
  const [first, second] = vm.groups.value
  assert.equal(second.modelId, longId)
  assert.ok(first.disambiguate && second.disambiguate)
  assert.equal(vm.summary(second), '未配置')
  vm.openFlow(second)
  assert.equal(vm.flowRow.value.modelId, longId)
  await vm.receiveReview(reviewFlow)
  assert.deepEqual(vm.writes, [{ targets: [{ deviceId: 'CAM-A', revision: '7' }], modelId: longId, reviewFlow }])
  assert.equal(vm.flowRow.value, null)
  assert.equal(vm.actions.length, 0)
})

test('batch review matches every device by exact ID, ignoring names, and uses all original revisions in a single write', async () => {
  const vm = await open(['A', 'B'], {
    getDeviceReviewFlows: async deviceId => ({ code: 200, data: { deviceId, revision: deviceId === 'A' ? '9' : 0,
      models: deviceId === 'A' ? inventory : [{...inventory[1], modelName: '别名', reviewFlow, active: true },
        { modelName: inventory[0].modelName, modelId: 'other' }] } })
  })
  assert.equal(vm.groups.value.length, 1)
  const row = vm.groups.value[0]
  assert.ok(row.mixed)
  assert.equal(row.reviewFlow, null)
  vm.openFlow(row)
  await vm.receiveReview(reviewFlow)
  assert.deepEqual(vm.actions, ['confirmed', 'close'])
  assert.deepEqual(vm.writes, [{ targets: [{ deviceId: 'A', revision: '9' }, { deviceId: 'B', revision: 0 }], modelId: longId, reviewFlow }])
})

test('no common model and incomplete reads never downgrade the batch to a subset', async () => {
  const disjoint = await open(['A', 'B'], {
    getDeviceReviewFlows: async deviceId => ({ code: 200, data: { deviceId, revision: 0, models: [{ modelId: deviceId, modelName: 'same' }] } })
  })
  assert.deepEqual(disjoint.groups.value, [])
  const foreign = await open(['A', 'B'], {
    getDeviceReviewFlows: async () => ({ code: 200, data: { deviceId: 'A', revision: 0, models: inventory } })
  })
  assert.match(foreign.error.value, /刷新/)
  assert.deepEqual(foreign.groups.value, [])
  for (const invalid of [[], ['A','A'], Array.from({ length: 21 }, (_, i) => String(i))]) {
    const vm = await open(invalid)
    assert.match(vm.error.value, /选择/)
    assert.deepEqual(vm.groups.value, [])
  }
})

test('a changed login cannot submit, and a conflict requires refreshing the original list', async () => {
  const vm = await open()
  vm.openFlow(vm.groups.value[0])
  vm.deps.authManager.isIdentityCurrent = () => false
  await vm.receiveReview(reviewFlow)
  assert.deepEqual(vm.writes, [])
  const stale = await open(null, { saveDeviceReviewFlow: async () => { throw Object.assign(Error('stale'), { code: 409 }) } })
  stale.openFlow(stale.groups.value[0])
  await stale.receiveReview(reviewFlow)
  assert.deepEqual(stale.groups.value, [])
  assert.equal(stale.flowRow.value, null)
  assert.equal(stale.error.value, 'stale')
  await stale.load()
  assert.equal(stale.groups.value.length, 2)
})

test('validation failure keeps the edited draft, duplicate clicks do not submit, and removal must be explicit', async () => {
  let attempts = 0
  const vm = await open(null, {
    getDeviceReviewFlows: async deviceId => ({ code: 200, data: { deviceId, revision: 3, models: [{ ...inventory[0], reviewFlow, active: true }] } }),
    saveDeviceReviewFlow: async () => { attempts++; throw Error('invalid provider') }
  })
  const row = vm.groups.value[0]
  vm.openFlow(row)
  await Promise.all([vm.receiveReview(reviewFlow), vm.receiveReview(reviewFlow)])
  assert.equal(attempts, 1)
  assert.equal(vm.flowRow.value.modelId, row.modelId)
  assert.deepEqual(vm.messages, ['invalid provider'])
  vm.flowRow.value = null
  vm.deps.ElMessageBox.confirm = () => Promise.reject('cancel')
  await vm.removeFlow(row)
  assert.equal(attempts, 1)
  assert.equal(vm.saving.value, false)
})

test('device dialog stays limited to the installed model, review summary and flow operations', () => {
  const template = readFileSync(new URL('../src/components/DeviceReviewDialog.vue', import.meta.url), 'utf8').split('<script setup>')[0]
  assert.doesNotMatch(template, /全部开启|按算法开启|全部关闭|仅影响云端|整机默认|单模型|el-switch|#footer|设备名称|设备编号|device-id/)
  assert.match(template, /配置流程/)
  assert.match(template, /:can-review="true"/)
})

test('algorithm arrangement offers review only inside single and batch deployment', () => {
  const page = readFileSync(new URL('../src/views/DecisionAI/AlgorithmArrangement.vue', import.meta.url), 'utf8')
  assert.match(page, /@click="configure\(selectedDevices, true\)"/)
  assert.match(page, /@click="configure\(\[row\]\)"/)
  assert.match(page, /:single-model="batchDeployment"/)
  assert.doesNotMatch(page, /批量设置复核|LlmReviewScopeButton|DeviceReviewDialog|configureReview|reviewTargets/)
  assert.doesNotMatch(page, /class="new_table"|class="step-strip"/)
  const drawer = readFileSync(new URL('../src/views/VideoAggregation/components/DeviceModelDrawer.vue', import.meta.url), 'utf8')
  assert.match(drawer, /v-if="canAttachReview\(model\)"/)
  assert.match(drawer, /@click="openReviewEditor\(model\)"/)
  assert.match(drawer, /云端复核（可选）/)
  assert.doesNotMatch(drawer, /批量设置复核/)
  const body = page.slice(page.indexOf('function configure(rows'), page.indexOf('async function playDevice'))
  let current = true
  const refs = { canReadModels: ref(true), liveModels: ref(new Map()), batchDeployment: ref(false), targets: ref([]),
    showDeployment: ref(false), submittedInDrawer: ref(false), identityCurrent: () => current }
  const configure = new Function(...Object.keys(refs), body + '\nreturn configure')(...Object.values(refs))
  for (const bad of [[], new Array(21).fill({deviceId:'CAM-A'})]) {
    configure(bad, true)
    assert.equal(refs.showDeployment.value, false)
    assert.deepEqual(refs.targets.value, [])
  }
  const rows = [{deviceId:'CAM-A', online: false}, {deviceId:'CAM-B', online: true}]
  current = false
  configure(rows, true)
  assert.equal(refs.showDeployment.value, false)
  assert.deepEqual(refs.targets.value, [])
  current = true
  configure(rows, true)
  rows[0].deviceId = 'replaced'
  assert.deepEqual(refs.targets.value.map(row => row.deviceId), ['CAM-A', 'CAM-B'])
  assert.ok(refs.batchDeployment.value && refs.showDeployment.value)
  refs.showDeployment.value = false
  configure([rows[1]])
  assert.equal(refs.batchDeployment.value, false)
  assert.equal(refs.showDeployment.value, true)
  assert.deepEqual(refs.targets.value, [rows[1]])
})
