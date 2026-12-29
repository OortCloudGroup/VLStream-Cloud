import assert from 'node:assert/strict'
import { File } from 'node:buffer'
import { readFileSync } from 'node:fs'
import { test } from 'node:test'
import { setImmediate } from 'node:timers/promises'
import { runInNewContext } from 'node:vm'

const component = readFileSync(new URL('../src/views/AlgorithmWarehouse/AlgorithmManagement.vue', import.meta.url), 'utf8')
const methods = component.slice(component.indexOf('const clearAlgorithmImage ='), component.indexOf('onBeforeUnmount(handleAlgorithmImageClose)'))
const generated = {
  description: '识别工地作业区域内未佩戴安全帽的人员。',
  imageMimeType: 'image/png',
  imageBase64: 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+a5n8AAAAASUVORK5CYII='
}

function editor(overrides = {}) {
  const ref = value => ({ value })
  const requests = []
  const messages = []
  const revoked = []
  const state = {
    algorithmEditForm: ref({ name: ' 安全帽 ', category: 'detect', description: '' }),
    algorithmEditFormRef: ref({ validateField: async () => {} }),
    editingAlgorithm: ref(null), imageUploading: ref(false), submitting: ref(false),
    draftVision: ref(false), draftGeneration: ref(null), algorithmImagePreview: ref(''), pendingCover: ref(null),
    currentLocale: ref('zh-CN'), coverSizeLimit: 5 * 1024 * 1024, coverMimeTypes: ['image/png'],
    imageUploadVersion: 1, uiText: text => text, ElMessage: { error: text => messages.push(text) },
    ElMessageBox: { confirm: async () => {} },
    URL: { revokeObjectURL: url => revoked.push(url), createObjectURL: () => 'blob:generated' },
    generateAlgorithmDraft: async (data, signal) => {
      requests.push({ ...data, signal })
      return { code: 200, data: generated }
    },
    AbortController, atob, File, ...overrides
  }
  const api = runInNewContext(methods + '\n;({ generateAlgorithmForm, handleAlgorithmImageClose })', state)
  return { state, ...api, requests, messages, revoked }
}

test('generation fills a pending cover file and editable description from the model response', async () => {
  const { state, generateAlgorithmForm, requests } = editor()
  await generateAlgorithmForm()
  assert.equal(requests.length, 1)
  assert.deepEqual(requests[0], {
    name: '安全帽', category: 'detect', description: '', language: 'zh-CN', visionProvider: false, signal: requests[0].signal
  })
  assert.equal(state.pendingCover.value.type, 'image/png')
  assert.equal(Buffer.from(await state.pendingCover.value.arrayBuffer()).toString('base64'), generated.imageBase64)
  assert.equal(state.algorithmEditForm.value.description, generated.description)
  assert.equal(state.algorithmImagePreview.value, 'blob:generated')
  assert.equal(state.draftGeneration.value, null)
})

test('declining replacement preserves the manually entered details and skips the request', async () => {
  const { state, generateAlgorithmForm, requests, messages } = editor({
    ElMessageBox: { confirm: async () => { throw 'cancel' } }
  })
  state.algorithmEditForm.value.description = '人工草稿'
  await generateAlgorithmForm()
  assert.equal(state.algorithmEditForm.value.description, '人工草稿')
  assert.equal(requests.length, 0)
  assert.deepEqual(messages, [])
})

test('an incomplete result preserves both existing draft fields', async () => {
  const { state, generateAlgorithmForm, messages, revoked } = editor({
    generateAlgorithmDraft: async () => ({ code: 200, data: { ...generated, imageBase64: '' } })
  })
  const originalCover = new File(['example'], 'original.png', { type: 'image/png' })
  state.pendingCover.value = originalCover
  state.algorithmImagePreview.value = 'blob:original'
  state.algorithmEditForm.value.description = '人工草稿'
  await generateAlgorithmForm()
  assert.equal(state.pendingCover.value, originalCover)
  assert.equal(state.algorithmImagePreview.value, 'blob:original')
  assert.equal(state.algorithmEditForm.value.description, '人工草稿')
  assert.deepEqual(revoked, [])
  assert.equal(messages.length, 1)
})

test('closing an in-flight draft ignores late results after reopening and keeps the new request active', async () => {
  const pending = []
  const { state, generateAlgorithmForm, handleAlgorithmImageClose } = editor({
    generateAlgorithmDraft: (_, signal) => new Promise(resolve => pending.push({ resolve, signal }))
  })
  const first = generateAlgorithmForm()
  await setImmediate()
  assert.equal(pending.length, 1)
  handleAlgorithmImageClose()
  assert.equal(pending[0].signal.aborted, true)
  state.algorithmEditForm.value = { name: '烟火', category: 'classify', description: '' }
  const second = generateAlgorithmForm()
  await setImmediate()
  pending[0].resolve({ code: 200, data: generated })
  await first
  assert.equal(state.algorithmEditForm.value.description, '')
  assert.equal(state.pendingCover.value, null)
  assert.equal(state.draftGeneration.value.signal, pending[1].signal)
  pending[1].resolve({ code: 200, data: { ...generated, description: '识别烟火。' } })
  await second
  assert.equal(state.algorithmEditForm.value.description, '识别烟火。')
})

test('explicit free vision choice reaches algorithm generation', async () => {
  const { generateAlgorithmForm, requests } = editor({ draftVision: {value:true} })
  await generateAlgorithmForm()
  assert.equal(requests[0].visionProvider, true)
})
