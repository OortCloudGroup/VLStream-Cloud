import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { computed, defineAsyncComponent, effectScope, ref, watch } from 'vue'
import { compileScript, parse } from 'vue/compiler-sfc'
import * as rules from '../src/views/DecisionAI/cloudAi/passageRules.mjs'

const file = new URL('../src/views/DecisionAI/cloudAi/LineCrossingDialog.vue', import.meta.url)
const { descriptor } = parse(readFileSync(file, 'utf8'))
const setup = compileScript(descriptor, { id: 'calibration' }).content
  .replace(/^import .*$/gm, '').replace('export default', 'return')
const onvif = { protocol: 'ONVIF', deviceRowId: '30', type: 'RTSP' }

function dialog(t, calibration, camera = onvif, id = 'test') {
  let mount, unmount
  const deps = {
    ...rules, computed, ref, watch, defineAsyncComponent, PassageOverlay: {},
    onMounted: fn => { mount = fn }, onBeforeUnmount: fn => { unmount = fn },
    cloudDevice: { calibration }, cloudError: error => error.message, t: text => text,
    translateUiMessage: text => text,
  }
  const component = new Function(...Object.keys(deps), setup)(...Object.values(deps))
  const scope = effectScope()
  const playback = { protocol: camera.protocol, rowId: camera.deviceRowId, streamId: camera.streamId, local: camera.type === 'RTSP' }
  const binding = { id, camera, playback, rule: { labels: { 0: 'person' } } }
  const vm = scope.run(() => component.setup({ binding }, { expose() {}, emit() {} }))
  t.after(() => { unmount(); scope.stop() })
  return { vm, ready: mount() }
}

test('opening a rule with no original automatically requests a frame', async t => {
  const { vm, ready } = dialog(t, async () => ({}))
  assert.equal(vm.fetching.value, true)
  await ready
  assert.equal(vm.capturing.value, true)
})

test('use the original without a new stream and fall back once if it fails to load', async t => {
  const { vm, ready } = dialog(t, async () => ({ url: '/original' }))
  await ready
  assert.equal(vm.source.value, '/original')
  assert.equal(vm.capturing.value, false)
  const failed = { target: { getAttribute: () => '/original' } }
  vm.imageFailed(failed)
  assert.equal(vm.capturing.value, true)
  vm.cancelCapture()
  vm.imageFailed(failed)
  assert.equal(vm.capturing.value, false)
})

test('a failed lookup opens live video only for a supported online source', async t => {
  for (const online of [false, true]) {
    const { vm, ready } = dialog(t, async () => { throw new Error('unavailable') },
      { protocol: 'VLSTREAM', deviceRowId: '8', streamId: '8', online })
    await ready
    assert.equal(vm.capturing.value, online)
  }
})

test('late lookup cannot start a stream after closing or cancelling', async t => {
  for (const close of [true, false]) {
    const { vm, ready } = dialog(t, async () => ({}))
    if (close) vm.visible.value = false
    else { vm.startCapture(); vm.cancelCapture() }
    await ready
    assert.equal(vm.capturing.value, false)
  }
})

test('a new custom-camera flow captures its selected stream without looking up another binding', async t => {
  let requested = false
  const { vm, ready } = dialog(t, async () => { requested = true },
    { protocol: 'CUSTOM', deviceRowId: '12', online: true }, null)
  await ready
  assert.equal(requested, false)
  assert.equal(vm.capturing.value, true)
})
