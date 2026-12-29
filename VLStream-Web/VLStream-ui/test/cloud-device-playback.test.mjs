/* SPDX-License-Identifier: MIT */
import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { parse, compileScript, compileTemplate } from 'vue/compiler-sfc'
import { computed, effectScope, nextTick, reactive, ref, watch } from 'vue'
import { openChannel, resolvePlayback, sourceKey } from '../src/views/DecisionAI/cloudAi/cloudPlayback.mjs'

const source = { protocol: 'VLSTREAM', deviceRowId: '90071992547409933', streamId: '90071992547409931' }
const channel = { protocol: 'ISUP', rowId: '8', streamId: '17' }
const wait = () => new Promise(resolve => setImmediate(resolve))

test('bound stream IDs are lossless and a removed channel never falls back to the first one', async () => {
  const lookup = async (protocol, id) => {
    assert.equal(protocol, source.protocol)
    assert.equal(id, source.deviceRowId)
    return [{ streamId: '1', supported: true }, { streamId: source.streamId, supported: true, name: 'gate' }]
  }
  assert.equal((await resolvePlayback(source, lookup)).name, 'gate')
  assert.equal(await resolvePlayback({ ...source, streamId: '2' }, lookup), null)
  assert.equal(await resolvePlayback({ ...source, streamId: '' }, lookup), null)
  assert.equal(await resolvePlayback(source, async () => [{ streamId: source.streamId, supported: false }]), null)
  await assert.rejects(resolvePlayback(source, async () => { throw Error('denied') }), /denied/)
})

test('only local RTSP and ONVIF cameras use the local preview, and only ONVIF relays use square playback', async () => {
  for (const protocol of ['ONVIF', 'RTSP']) {
    for (const remote of [true, false]) {
      const camera = { protocol, deviceRowId: 31, streamId: '' }
      const result = await resolvePlayback(camera, async () => [{ type: 'RTSP', supported: true, streamId: null, remote }])
      assert.equal(result.local, !remote)
      assert.equal(result.square, remote && protocol === 'ONVIF')
    }
  }
})

test('a preview closed during channel setup releases only that late session', async () => {
  let finish
  const calls = []
  const api = {
    openPreview: data => new Promise(resolve => { calls.push(data); finish = resolve }),
    closePreview: async id => { calls.push(id) }
  }
  const stop = openChannel(channel, api, () => true, false, assert.fail, assert.fail)
  stop()
  finish({ sessionId: 'late', flv: 'video' })
  await wait()
  stop()
  assert.deepEqual(calls, [{ protocol: 'ISUP', deviceRowId: '8', streamId: '17' }, 'late'])
})

test('viewer disconnects on lost permission or absent media, without showing a stale session', async () => {
  for (const current of [true, false]) {
    const calls = []
    const api = {
      openPreview: async () => ({ sessionId: 'own', streamInfo: { rtc: 'insecure' } }),
      closePreview: async id => { calls.push(id) }
    }
    const stop = openChannel(channel, api, () => current, current, assert.fail, () => calls.push('failed'))
    await wait()
    stop()
    assert.deepEqual(calls, ['own', 'failed'])
  }
})

test('a new decision updates the preview and evidence without reconnecting, enabling detection or mixing rules', async t => {
  const filename = new URL('../src/views/DecisionAI/cloudAi/CloudDetectionPlayback.vue', import.meta.url)
  const { descriptor } = parse(readFileSync(filename, 'utf8'))
  const script = compileScript(descriptor, { id: 'playback' })
  const template = compileTemplate({ id: 'playback', filename: filename.pathname, source: descriptor.template.content,
    compilerOptions: { bindingMetadata: script.bindings } })
  assert.deepEqual(template.errors, [])
  const props = reactive({ engine: 'vision', row: { id: 'door', enabled: false, state: 'DISABLED', camera: source } })
  const calls = [], pending = []
  const deps = {
    ref, computed, watch, onBeforeUnmount() {}, onDeactivated() {}, sourceKey, resolvePlayback,
    VlsDevicePlayer: {}, RtspDevicePlayer: {}, SquareProtocolDevicePlayer: {}, CloudChannelPlayer: {},
    authManager: { getIdentitySnapshot: () => 'viewer', isIdentityCurrent: () => true },
    cloudAi: { streams: async () => { calls.push('connect'); return [{ ...source, supported: true }] } },
    cloudDevice: { latestEvent: (engine, id) => new Promise(resolve => { calls.push([engine, id]); pending.push(resolve) }) }
  }
  const component = new Function(...Object.keys(deps), script.content.replace(/^import .*$/gm, '')
    .replace('export default', 'return'))(...Object.values(deps))
  const scope = effectScope()
  t.after(() => scope.stop())
  const page = scope.run(() => component.setup(props, { expose() {}, emit: assert.fail }))
  await wait()
  assert.equal(page.stopped.value, true)
  props.row = { ...props.row, camera: { ...source }, state: 'RUNNING', enabled: true, message: 'OK', lastCheck: 1 }
  await nextTick()
  pending[1]({ eventId: '90071992547409933' })
  pending[0]({ eventId: 'stale' })
  await wait()
  assert.equal(page.latest.value.eventId, '90071992547409933')
  assert.equal(page.hasDecision.value, true)
  assert.deepEqual(calls, ['connect', ['vision', 'door'], ['vision', 'door']])
})
