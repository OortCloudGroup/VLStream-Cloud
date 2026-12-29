/* SPDX-License-Identifier: MIT */
import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { computed, nextTick, reactive, ref } from 'vue'
import * as logic from '../src/utils/deviceReview.mjs'

const longId = '2084113252656033829'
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
  .split('<script setup>')[1].split('</script>')[0].replace(/^import .*$/gm, '')

async function open(rule = initial, mocks = {}) {
  const writes = [], actions = []
  const deps = {
    ...logic, computed, nextTick, reactive, ref, t: text => text, onMounted() {}, onBeforeUnmount() {},
    defineProps: () => ({ deviceId: 'CAM-A', rowId: '8' }), defineEmits: () => action => actions.push(action),
    authManager: { getIdentitySnapshot: () => 'tenant', isIdentityCurrent: id => id === 'tenant' },
    ElMessage: { success() {} }, ElMessageBox: { confirm: () => actions.push('confirmed') },
    getReviewOptions: async () => ({ code: 200, data: providers }),
    getMqttDeviceDetail: async id => ({ data: { device: { id, deviceId: 'CAM-A', online: true, modelsJson: JSON.stringify(inventory) } } }),
    queryDeviceModels: async () => ({ data: [] }),
    parseSnapshot: value => JSON.parse(value),
    reviewScopeSettings: async (type, id, identity, data) => {
      assert.deepEqual([type, id, identity], ['DEVICE', 'CAM-A', 'tenant'])
      if (!data) return { code: 200, data: rule }
      writes.push(data)
      return { code: 200, data: data.enabled }
    },
    ...mocks
  }
  const vm = new Function(...Object.keys(deps), script +
    '\nreturn {load, save, form, toggle, reset, params, resetParams, paid, billingHint, canSave, conflict, error, inventory, inventoryError, activeRows, model, options, edit, editing, collapse}')(...Object.values(deps))
  await vm.load()
  assert.equal(vm.error.value, '')
  return { ...vm, writes, actions, deps }
}

test('the dialog saves per-algorithm choices, restores them and resets just one override', async () => {
  const vm = await open()
  assert.equal(vm.activeRows.value.length, 2)
  assert.equal(vm.paid.value, false)
  const [a, b] = vm.form.algorithms
  vm.toggle(a, false)
  await vm.edit(b)
  Object.assign(b, { providerId: '9', promptTemplate: ' 仅看车辆 ' })
  assert.equal(vm.paid.value, true)
  assert.match(vm.billingHint.value, /整机模型免费.*其他模型可能产生费用/)
  vm.form.mode = 'ALL'
  vm.collapse()
  assert.equal(vm.model(a).modelName, 'vision')
  assert.equal(vm.model(b).modelName, 'custom')
  vm.form.mode = 'SELECTED'
  assert.equal(vm.activeRows.value.length, 1)
  await vm.inventory(true)
  assert.equal(vm.form.algorithms.length, 2)
  await vm.save()
  assert.deepEqual(vm.actions, ['close'])
  assert.deepEqual(vm.writes, [{ enabled: true, mode: 'SELECTED', providerId: '-1', promptTemplate: '门内',
    revision: '7', algorithms: [{ modelId: longId, modelName: '检测', providerId: '9', promptTemplate: '仅看车辆', selected: true }] }])
  const restored = await open({ ...vm.writes[0], revision: '8' })
  assert.deepEqual(restored.activeRows.value.map(row => row.modelId), [longId])
  restored.reset(restored.form.algorithms[1])
  assert.equal(restored.model(restored.form.algorithms[1]).modelName, 'vision')
  assert.equal(restored.form.promptTemplate, '门内')
  assert.equal(restored.form.algorithms[1].promptTemplate, '')
})

test('new device needs a concrete provider and a nonempty selection, OFF works without authorization', async () => {
  const vm = await open({ enabled: false, revision: '0', algorithms: [] })
  vm.form.mode = 'SELECTED'
  assert.equal(vm.canSave.value, false)
  vm.form.providerId = '-1'
  assert.equal(vm.canSave.value, false)
  vm.toggle(vm.form.algorithms[1], true)
  assert.equal(vm.canSave.value, true)
  vm.options.value = []
  assert.equal(vm.canSave.value, false)
  vm.form.mode = 'OFF'
  await vm.save()
  assert.deepEqual(vm.actions, ['confirmed', 'close'])
  assert.deepEqual(vm.writes, [{ mode: 'OFF', enabled: false, revision: '0' }])
})

test('reloaded OFF rule recovers the last saved selection, including a temporarily absent model', async () => {
  const vm = await open({ ...initial, enabled: false, mode: 'OFF', algorithms: [
    { modelId: 'history', selected: true, providerId: 9, promptTemplate: '旧要求' }
  ] })
  assert.equal(vm.activeRows.value.length, 0)
  vm.form.mode = 'SELECTED'
  assert.deepEqual(vm.activeRows.value.map(item => item.modelId), ['history'])
  assert.equal(vm.model(vm.activeRows.value[0]).modelName, 'custom')
  assert.equal(vm.activeRows.value[0].reported, false)
  assert.equal(vm.canSave.value, true)
})

test('foreign inventory, changed identity, a cancelled stop and stale revisions cannot silently save', async () => {
  const vm = await open(initial, {
    getMqttDeviceDetail: async () => ({ data: { device: { id: 8, deviceId: 'another', modelsJson: JSON.stringify(inventory) } } }),
    ElMessageBox: { confirm: () => Promise.reject('cancel') }
  })
  assert.match(vm.inventoryError.value, /无权访问/)
  assert.equal(vm.form.algorithms.length, 0)
  vm.form.mode = 'OFF'
  await vm.save()
  vm.form.mode = 'ALL'
  vm.deps.authManager.isIdentityCurrent = () => false
  await vm.save()
  assert.deepEqual(vm.writes, [])
  const stale = await open(initial, { reviewScopeSettings: async (type, id, who, data) => {
    if (data) throw Object.assign(Error('stale'), { code: 409 })
    return { code: 200, data: initial }
  } })
  await stale.save()
  assert.equal(stale.conflict.value, true)
  assert.equal(stale.canSave.value, false)
  assert.deepEqual(stale.actions, [])
})

test('per-algorithm thresholds and zero retries survive refresh, override the device and reset to the original policy', async () => {
  const defaults = { [longId]: { decisionThreshold: '0.89', maxRetries: 1 } }
  const vm = await open({ ...initial, defaults })
  const [a,b] = vm.form.algorithms
  assert.equal(logic.confidencePercent(vm.params(b).decisionThreshold), 89)
  assert.equal(logic.confidencePercent(vm.params(a).decisionThreshold), 80)
  Object.assign(vm.form, { decisionThreshold: 0.85, maxRetries: 3 })
  Object.assign(b, { decisionThreshold: 0.97, maxRetries: 0 })
  assert.deepEqual(vm.params(a), { decisionThreshold: 0.85, maxRetries: 3 })
  await vm.inventory(true)
  await vm.save()
  const next = vm.writes[0]
  assert.equal(next.algorithms.length, 1)
  assert.equal(next.decisionThreshold, 0.85)
  assert.equal(next.maxRetries, 3)
  const restored = await open({ ...next, defaults })
  const row = restored.form.algorithms[1]
  assert.deepEqual(restored.params(row), { decisionThreshold: 0.97, maxRetries: 0 })
  restored.reset(row)
  assert.equal(restored.params(row).maxRetries, 3)
  restored.resetParams(restored.form)
  assert.equal(restored.params(row).maxRetries, 1)
  for (const bad of [{ decisionThreshold: 1.05 }, { decisionThreshold: 0 }, { decisionThreshold: 0.8, maxRetries: 6 }]) {
    Object.assign(row, bad)
    assert.equal(restored.canSave.value, false)
  }
})
