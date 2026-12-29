import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { parse, compileScript, compileTemplate } from 'vue/compiler-sfc'
import { cameraKey, canConfigureCamera, cameraPage } from '../src/views/DecisionAI/cloudAi/managedCameras.mjs'

const query = { protocol: '', page: 1, keyword: '' }
const roster = [{ protocol: 'ONVIF', id: '8' }, { protocol: 'VLSTREAM', id: '8' }, { protocol: 'VLSTREAM', id: '9007199254740993' }]
test('empty management lists do not read any WVP device catalogue', async () => {
  const result = await cameraPage([], query, () => assert.fail('no lookup expected'))
  assert.deepEqual(result, { page: 1, total: 0, rows: [] })
  const component = readFileSync(new URL('../src/views/DecisionAI/CloudAlgorithmConfig.vue', import.meta.url), 'utf8')
  assert.doesNotMatch(component, /cloudAi\.devices\(/)
})
test('rows are scoped by protocol and exact string IDs, missing permissions cannot start analysis', async () => {
  const calls = []
  const data = await cameraPage(roster, query, async (protocol, ids) => {
    calls.push([protocol, ids])
    return [{ id: '8', deviceName: protocol, state: 'OFFLINE' }, { id: '99', deviceName: 'not managed' }]
  })
  assert.deepEqual(calls, [['ONVIF', ['8']], ['VLSTREAM', ['8', '9007199254740993']]])
  assert.deepEqual(data.rows.map(cameraKey), roster.map(cameraKey))
  assert.equal(data.rows[0].deviceName, 'ONVIF')
  assert.equal(data.rows[1].deviceName, 'VLSTREAM')
  assert.ok(data.rows[2].unavailable)
  assert.deepEqual(data.rows.map(canConfigureCamera), [true, false, false])
})
test('only the visible page is resolved. Search never queries outside the managed set', async () => {
  const ids = []
  const lookup = async (p, keys) => { ids.push(...keys); return keys.map(id => ({ id, deviceName: p + id })) }
  const page = await cameraPage(roster, { ...query, size: 2, page: 2 }, lookup)
  assert.equal(page.total, 3)
  assert.deepEqual(ids, ['9007199254740993'])
  const search = await cameraPage(roster, { ...query, protocol: 'VLSTREAM', keyword: 'vlstream8' }, lookup)
  assert.deepEqual(search.rows.map(cameraKey), ['VLSTREAM:8'])
  const after = await cameraPage(roster.slice(0, 2), { ...query, size: 2, page: 2 }, lookup)
  assert.equal(after.page, 1)
})
for (const name of ['CloudCameraList', 'CloudCameraPicker', 'CloudVisionRules', 'CloudVisionEditor']) {
  test(name + ' compiles', () => {
    const filename = new URL('../src/views/DecisionAI/cloudAi/' + name + '.vue', import.meta.url)
    const { descriptor } = parse(readFileSync(filename, 'utf8'))
    const script = compileScript(descriptor, { id: name })
    const result = compileTemplate({ id: name, filename: name, source: descriptor.template.content,
      compilerOptions: { bindingMetadata: script.bindings } })
    assert.deepEqual(result.errors, [])
  })
}
