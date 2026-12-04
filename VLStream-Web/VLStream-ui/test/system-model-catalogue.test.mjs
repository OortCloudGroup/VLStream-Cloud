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
