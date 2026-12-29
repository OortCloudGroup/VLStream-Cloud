import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import { computed, reactive, ref } from 'vue'

const script = readFileSync(new URL('../src/views/AlgorithmWarehouse/LlmProviderManagement.vue', import.meta.url), 'utf8')
  .split('<script setup>')[1].split('</script>')[0].replace(/^import .*$/gm, '')
const row = { id: 1, modelName: 'removed-model', authorized: true, systemProvider: true }

function fixture() {
  let identity = 1
  const replies = [], saved = [], warnings = []
  const ok = async () => ({ code: 200 })
  const deps = {
    computed, reactive, ref, onMounted() {}, onBeforeUnmount() {}, uiText: s => s,
    ElMessage: { success() {}, warning: s => warnings.push(s) },
    authManager: { getIdentitySnapshot: () => identity, isIdentityCurrent: id => id === identity },
    getLlmProviderModels: () => replies.shift(),
    selectOortCloudLlmModel: async name => { saved.push(name); return ok() },
    getLlmProviders: ok, getOortCloudLlmAuthorization: ok
  }
  const vm = new Function(...Object.keys(deps), script + '\nreturn {loadModels, changeSystemModel, modelCatalogues}')(...Object.values(deps))
  return { vm, replies, saved, warnings, switchTenant: () => identity++ }
}

test('only distinct current relay choices can be saved for the authorized system provider', async () => {
  const f = fixture()
  f.replies.push({ code: 200, data: ['available', 'available'] })
  await f.vm.loadModels(row)
  assert.deepEqual(f.vm.modelCatalogues.value[row.id], ['available'])
  await f.vm.changeSystemModel(row, row.modelName)
  await f.vm.changeSystemModel(row, 'unknown')
  await f.vm.changeSystemModel({ ...row, authorized: false }, 'available')
  await f.vm.changeSystemModel(row, 'available')
  f.switchTenant()
  await f.vm.changeSystemModel(row, 'available')
  assert.deepEqual(f.saved, ['available'])
})

test('a failed refresh invalidates previous choices and a late reply cannot cross tenants', async () => {
  const f = fixture()
  f.replies.push({ code: 200, data: ['old'] }, { code: 200, data: [null] })
  await f.vm.loadModels(row)
  await f.vm.loadModels(row)
  assert.equal(f.warnings.length, 1)
  await f.vm.changeSystemModel(row, 'old')
  let finish
  f.replies.push(new Promise(resolve => { finish = resolve }))
  const loading = f.vm.loadModels(row)
  f.switchTenant()
  finish({ code: 200, data: ['late'] })
  await loading
  assert.equal(f.vm.modelCatalogues.value[row.id], undefined)
  await f.vm.changeSystemModel(row, 'late')
  assert.deepEqual(f.saved, [])
})

test('the built-in vision model cannot change the paid relay model', async () => {
  const f = fixture()
  const vision = { ...row, visionProvider: true }
  f.replies.push({ code: 200, data: ['available'] })
  await f.vm.loadModels(vision)
  await f.vm.changeSystemModel(vision, 'available')
  assert.deepEqual(f.saved, [])
})

const reviewScript = readFileSync(new URL('../src/components/LlmReviewSettingsDialog.vue', import.meta.url), 'utf8')
  .split('<script setup>')[1].split('</script>')[0].replace(/^import .*$/gm, '')

async function reviewDialog(type, rule = { enabled: false }) {
  const writes = []
  const deps = {
    computed, ref, onMounted() {}, onBeforeUnmount() {}, defineProps: () => ({ type, targetId: 'abc' }),
    defineEmits: () => () => {}, tp: text => text, ElMessage: { success() {} }, ElMessageBox: { confirm() {} },
    authManager: { getIdentitySnapshot: () => 1, isIdentityCurrent: id => id === 1 },
    getReviewOptions: async () => ({ code: 200, data: [
      { id: '1', available: true, systemProvider: true },
      { id: '-1', available: true, systemProvider: true, visionProvider: true },
      { id: '3', available: false }
    ] }),
    reviewScopeSettings: async (_, id, identity, data) => {
      if (!data) return { code: 200, data: rule }
      writes.push(data)
      return { code: 200, data: data.enabled }
    },
    reviewExistingEvent: async (_, data) => { writes.push(data); return { code: 200, data: { id: 123 } } }
  }
  const vm = new Function(...Object.keys(deps), reviewScript + '\nreturn {load, providerId, unavailable, hint, save}')(...Object.values(deps))
  await vm.load()
  return { ...vm, writes }
}

test('new review dialogs require a concrete available model before submitting', async () => {
  for (const type of ['REGION', 'GROUP', 'TAG', 'SCENE', 'EVENT']) {
    const vm = await reviewDialog(type)
    assert.equal(vm.providerId.value, '')
    assert.equal(vm.unavailable.value, true)
    await vm.save(true)
    vm.providerId.value = '3'
    await vm.save(true)
    assert.deepEqual(vm.writes, [])
    vm.providerId.value = '-1'
    assert.match(vm.hint.value, /免费/)
    await vm.save(true)
    assert.deepEqual(vm.writes, [{ enabled: true, providerId: '-1', promptTemplate: '' }])
  }
})

test('existing choices are restored and legacy rules can be disabled without choosing a model', async () => {
  const explicit = await reviewDialog('REGION', { enabled: true, providerId: -1, promptTemplate: '现场要求' })
  assert.equal(explicit.providerId.value, '-1')
  await explicit.save(true)
  assert.deepEqual(explicit.writes, [{ enabled: true, providerId: '-1', promptTemplate: '现场要求' }])
  for (const providerId of [null, 'removed']) {
    const legacy = await reviewDialog('TAG', { enabled: true, providerId })
    await legacy.save(true)
    assert.deepEqual(legacy.writes, [])
    await legacy.save(false)
    assert.equal(legacy.writes[0].enabled, false)
  }
})
