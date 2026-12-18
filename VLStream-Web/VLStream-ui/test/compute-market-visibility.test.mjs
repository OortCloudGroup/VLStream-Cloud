import test from 'node:test'
import { workUpComputePage, workUpDestination, withWorkUpMarket } from '../src/utils/workUpComputeMarket.mjs'
import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import { parse, compileScript, compileTemplate } from 'vue/compiler-sfc'
import * as Vue from 'vue'
import { renderToString } from '@vue/server-renderer'
import { paidClaimLabel } from '../src/utils/computeBillingPresentation.mjs'

const source = await readFile(new URL('../src/utils/computeMarketPresentation.js', import.meta.url), 'utf8')
const { marketDisplayResources, marketPricePresentation, marketAvailability } = await import('data:text/javascript;base64,' + Buffer.from(source).toString('base64'))
const specificationSource = await readFile(new URL('../src/utils/computeMarketSpecifications.js', import.meta.url), 'utf8')
const { getMarketSpecifications, formatMarketCpu, splitMarketGpuLabel, marketCpuParts } = await import('data:text/javascript;base64,' + Buffer.from(specificationSource).toString('base64'))
const historical = Object.freeze({ id: '792022144331380001', provider: 'autodl', configurationManaged: false, configurationCode: null, serverGroup: 'autodl-pro-7920a22db144', billingType: 'POINTS', name: 'RTX 6000D' })
const official = Object.freeze({ id: '-6000', provider: 'autodl', configurationManaged: true, configurationCode: 'official-autodl', billingType: 'POINTS', name: 'RTX 6000D' })
const free = id => Object.freeze({ id, provider: 'self', billingType: 'FREE', name: 'RTX 6000D' })

test('market card hero splits the GPU label into model and VRAM only for the published format', () => {
  assert.deepEqual(splitMarketGpuLabel('Tesla P100 / 16 GB'), { model: 'Tesla P100', memory: '16', unit: 'GB' })
  assert.deepEqual(splitMarketGpuLabel('RTX 6000D / 84 GB'), { model: 'RTX 6000D', memory: '84', unit: 'GB' })
  assert.deepEqual(splitMarketGpuLabel('A100 / 79.5 GiB'), { model: 'A100', memory: '79.5', unit: 'GiB' })
  assert.deepEqual(splitMarketGpuLabel('Tesla P100-PCIE-16GB'), { model: 'Tesla P100-PCIE-16GB', memory: null, unit: null })
  assert.deepEqual(splitMarketGpuLabel(undefined), { model: '', memory: null, unit: null })
})

test('market CPU tile shows the count as value and the model as detail', () => {
  assert.deepEqual(marketCpuParts({ cpuCount: 16, cpuUnit: 'vCPU', cpuModel: 'Xeon E5-2667 v4' }), { value: '16 vCPU', detail: 'Xeon E5-2667 v4' })
  assert.deepEqual(marketCpuParts({ cpuCount: 22, cpuUnit: 'CORE', cpuModel: 'Xeon Platinum 8470Q' }, text => text === '核' ? 'cores' : text), { value: '22 cores', detail: 'Xeon Platinum 8470Q' })
  assert.deepEqual(marketCpuParts({ cpu: ' 48 vCPU AMD ', cpuCount: 8, cpuModel: 'ignored' }), { value: '48 vCPU AMD', detail: '' })
  assert.deepEqual(marketCpuParts({ cpuModel: 'Only model' }), { value: 'Only model', detail: '' })
  assert.deepEqual(marketCpuParts(null), { value: '', detail: '' })
})

test('market status hint follows occupancy, then claim, then power state', () => {
  const status = resource => marketAvailability(resource)
  assert.deepEqual(status({ executionOccupancy: 'FREE', claimState: 'OTHER' }), { tone: 'idle', label: '空闲' })
  assert.deepEqual(status({ executionOccupancy: 'OWNED' }), { tone: 'mine', label: '使用中' })
  assert.deepEqual(status({ executionOccupancy: 'OCCUPIED' }), { tone: 'busy', label: '占用中' })
  assert.deepEqual(status({ executionOccupancy: 'UNKNOWN' }), { tone: 'unknown', label: '状态待确认' })
  assert.deepEqual(status({ claimState: 'FREE' }), { tone: 'idle', label: '空闲' })
  assert.deepEqual(status({ claimState: 'MINE' }), { tone: 'mine', label: '使用中' })
  assert.deepEqual(status({ claimState: 'OTHER' }), { tone: 'busy', label: '占用中' })
  assert.deepEqual(status({ claimState: 'ISOLATED' }), { tone: 'unknown', label: '暂不可用' })
  assert.deepEqual(status({ claimState: 'SHARED_QUEUE' }), { tone: 'queue', label: '按任务排队' })
  assert.deepEqual(status({ claimState: 'PENDING_CONFIGURATION' }), { tone: 'unknown', label: '状态待确认' })
  assert.deepEqual(status({ claimState: null, powerState: 'RUNNING' }), { tone: 'idle', label: '运行中' })
  assert.deepEqual(status({ claimState: null, powerState: 'STOPPED' }), { tone: 'unknown', label: '已关机' })
  assert.deepEqual(status({}), { tone: 'unknown', label: '状态待确认' })
  assert.deepEqual(status(null), { tone: 'unknown', label: '状态待确认' })
})

test('platform specifications update existing and newly managed machine cards', () => {
  const specification = { cpuCount: 48, cpuUnit: 'CORE', cpuModel: 'Platform CPU', memory: '256 GB', cuda: '12.8', recordedAt: '2026-11-13' }
  for (const id of ['-173', '-900']) {
    const result = getMarketSpecifications({ id, gpuModel: 'New GPU', schedulingMode: 'SHARED_GPU_QUEUE', specifications: specification })
    assert.equal(result.cpuCount, 48)
    assert.equal(result.gpuLabel, 'New GPU')
    assert.equal(result.cudaMax, '12.8')
    assert.equal(result.observedDate, '2026-11-13')
    assert.equal(result.shared, true)
  }
})

test('cleared platform specifications keep legacy display facts cleared', () => {
  assert.equal(getMarketSpecifications({ ...official, gpuModel: 'RTX 6000D', specifications: {} }), null)
})

test('platform CPU text is displayed when numeric CPU fields are absent', () => {
  assert.equal(formatMarketCpu({ cpu: '32 vCPU' }), '32 vCPU')
  assert.equal(formatMarketCpu({ cpu: '48 vCPU', cpuCount: 32, cpuUnit: 'CORE', cpuModel: 'Old CPU' }), '48 vCPU')
  assert.equal(formatMarketCpu({}), '')
})

test('platform specification aliases preserve canonical values and older date formats', () => {
  assert.equal(getMarketSpecifications({ specifications: { cuda_max: '12.8', observed_date: '2026-11-13' } }).cudaMax, '12.8')
  assert.equal(getMarketSpecifications({ specifications: { recorded_at: '2026-11-13' } }).observedDate, '2026-11-13')
  const result = getMarketSpecifications({ specifications: { cudaMax: '13.0', cuda: '12.8', observedDate: '2026-11-13', recordedAt: '2026-10-01' } })
  assert.equal(result.cudaMax, '13.0')
  assert.equal(result.observedDate, '2026-11-13')
  const cleared = getMarketSpecifications({ specifications: { cudaMax: '', cuda: '12.8', observedDate: '', recordedAt: '2026-10-01' } })
  assert.equal(cleared.cudaMax, '')
  assert.equal(cleared.observedDate, '')
  const unset = getMarketSpecifications({ specifications: { cudaMax: null, cuda: '12.8', observedDate: null, recordedAt: '2026-10-01' } })
  assert.equal(unset.cudaMax, null)
  assert.equal(unset.observedDate, null)
})

test('historical card remains when the configured official card is absent', () => {
  const rows = [free('-173'), historical]
  assert.equal(marketDisplayResources(rows), rows)
  assert.deepEqual(marketDisplayResources(), [])
})

test('exact historical card is hidden only when its configured replacement is present', () => {
  assert.deepEqual(marketDisplayResources([historical, official]), [official])
})

test('the verified API projection with null server groups hides only the historical card', () => {
  const oldProjection = { ...historical, serverGroup: null }
  const newProjection = { ...official, serverGroup: null, pricePolicy: 'VLS_FIXED', userHourlyPrice: '13.0', priceCurrency: 'CNY', priceUnit: 'PER_INSTANCE_HOUR' }
  assert.deepEqual(marketDisplayResources([free('-173'), oldProjection, free('-99'), newProjection]), [free('-173'), free('-99'), newProjection])
})

test('another resource with the same name and a different ID remains visible', () => {
  const other = { ...historical, id: '792022144331380002' }
  assert.deepEqual(marketDisplayResources([historical, other, official]), [other, official])
})

test('historical identity, paid billing and non-configured status must all match', () => {
  for (const changed of [
    { id: 'different' }, { id: undefined }, { provider: 'aliyun' },
    { provider: undefined }, { serverGroup: 'another-instance' }, { serverGroup: '' },
    { serverGroup: undefined }, { configurationManaged: true }, { configurationManaged: undefined },
    { configurationManaged: 'false' }, { billingType: 'FREE' }, { billingType: undefined }
  ]) {
    const other = { ...historical, ...changed }
    assert.deepEqual(marketDisplayResources([other, official]), [other, official])
  }
})

test('all configured replacement markers are required and names never activate filtering', () => {
  for (const changed of [
    { configurationManaged: false }, { configurationManaged: 'true' },
    { configurationManaged: undefined }, { configurationCode: 'another-official' },
    { configurationCode: undefined }, { provider: 'aliyun' }, { provider: undefined },
    { id: '-6001' }, { id: undefined }
  ]) {
    const other = { ...official, ...changed }
    assert.deepEqual(marketDisplayResources([historical, other]), [historical, other])
  }
})

test('all free resources remain even if a free row shares the historical identity', () => {
  const freeHistorical = { ...historical, billingType: 'FREE' }
  const rows = [free('-173'), free('-99'), freeHistorical, official]
  assert.deepEqual(marketDisplayResources(rows), rows)
})

test('filter preserves input rows, object identities and remaining order', () => {
  const first = free('-173'), last = free('-99')
  const rows = Object.freeze([first, historical, official, last])
  const result = marketDisplayResources(rows)
  assert.deepEqual(rows, [first, historical, official, last])
  assert.deepEqual(result, [first, official, last])
  assert.equal(result[0], first)
  assert.equal(result[1], official)
  assert.equal(result[2], last)
})

test('the exact configured official identity reuses the existing RTX 6000D specification', () => {
  const specification = getMarketSpecifications({ ...historical, gpuModel: 'RTX 6000D 84 GB' })
  assert.ok(specification)
  for (const id of ['-6000', -6000]) {
    assert.equal(getMarketSpecifications({ ...official, id, gpuModel: 'RTX 6000D 84 GB', name: 'Renamed official card' }), specification)
  }
})

test('the verified official API GPU label resolves the catalog without repeating its memory size', () => {
  const resource = { id: '-6000', name: 'OortCloud RTX 6000D', gpuModel: 'RTX 6000D', configurationManaged: true, configurationCode: 'official-autodl', provider: 'autodl', billingType: 'POINTS' }
  const specification = getMarketSpecifications({ ...historical, gpuModel: 'RTX 6000D 84 GB' })
  assert.equal(getMarketSpecifications(resource), specification)
  assert.equal(specification.gpuLabel, 'RTX 6000D / 84 GB')
  assert.equal(getMarketSpecifications({ ...historical, gpuModel: 'RTX 6000D' }), null)
  assert.equal(getMarketSpecifications({ name: 'OortCloud RTX 6000D', gpuModel: 'RTX 6000D', billingType: 'POINTS' }), null)
})

test('a partial official identity or incompatible GPU or billing never receives the specification', () => {
  const resource = { ...official, gpuModel: 'RTX 6000D 84 GB' }
  for (const changed of [
    { configurationManaged: false }, { configurationManaged: 'true' },
    { configurationManaged: undefined }, { configurationCode: 'another-official' },
    { configurationCode: undefined }, { provider: 'aliyun' }, { provider: undefined },
    { id: '-6001' }, { id: undefined }, { gpuModel: 'Tesla P100-PCIE-16GB' },
    { gpuModel: 'RTX 6000D 48 GB' }, { gpuModel: 'RTX 6000D Pro' },
    { billingType: 'FREE' }
  ]) {
    assert.equal(getMarketSpecifications({ ...resource, ...changed }), null)
  }
})

test('WorkUp links never carry local secrets or turn public entries into execution nodes', async t => {
  const first = { ...free('public-0'), name: 'GPU A', gpuModel: 'P100', schedulingMode: 'SHARED_GPU_QUEUE',
    claimState: 'PENDING_CONFIGURATION', executionOccupancy: 'UNKNOWN' }
  const second = { ...first, id: 'public-1', name: 'GPU B' }
  const price = { ...first, id: 'public-2', name: 'Paid', billingType: 'POINTS', schedulingMode: 'INSTANCE_EXCLUSIVE' }
  const remote = [price, second, first].map((x, i) => ({
    ...x, id: '-' + (i + 1), canManage: true, executionOccupancy: ['OWNED', 'FREE', 'OCCUPIED'][i]
  }))
  const origin = 'https://workup.oortcloudsmart.com:2443'
  assert.equal(workUpComputePage(origin, '/algorithm-training'), '')
  assert.equal(workUpComputePage('http://localhost:3000', '/smart-annotation'), origin + '/bus/vls-ui/smart-annotation')
  assert.equal(workUpComputePage('https://example.org', '/algorithm-training?token=local'), origin + '/bus/vls-ui/algorithm-training')
  const items = [first, second, price]
  let calls = 0
  const request = t.mock.method(globalThis, 'fetch', async (url, init) => {
    calls++
    assert.equal(url, origin + '/bus/apaas-vls-server/vlsCompute/public-market?page=1&pageSize=20')
    assert.equal(init.credentials, 'omit')
    assert.equal(init.redirect, 'error')
    assert.equal(init.headers, undefined)
    return { ok: true, json: async () => ({ items: remote, page: 1, total: remote.length }) }
  })
  assert.equal(await withWorkUpMarket(items, origin), items)
  const [local] = await withWorkUpMarket([free('42')], 'http://localhost:3001')
  assert.equal(workUpDestination(local), '')
  const legacy = { ...free('-5'), configurationManaged: true }
  const company = { ...legacy, id: '-6', executionOccupancy: 'FREE', billingType: 'POINTS' }
  const [unchanged, linked] = await withWorkUpMarket([legacy, company], 'http://localhost:3000')
  assert.equal(unchanged, legacy)
  assert.equal(workUpDestination(linked), origin + '/bus/vls-ui/compute-market?nodeId=-6')
  const gpu = { ...company, id: '-7', billingType: 'FREE', schedulingMode: 'SHARED_GPU_QUEUE' }
  const preview = { ...first, workUpStatusProvided: true, executionOccupancy: 'FREE' }
  for (const host of ['localhost', '127.0.0.1', '[::1]']) {
    const [direct, paid, publicOnly] = await withWorkUpMarket([gpu, company, preview], 'http://' + host + ':3000', true)
    assert.equal(workUpComputePage('http://' + host + ':3000', '/smart-annotation', [gpu], true), '')
    assert.equal(workUpComputePage('http://' + host + ':3000', '/smart-annotation', [preview], true), origin + '/bus/vls-ui/smart-annotation')
    assert.equal(direct, gpu)
    assert.equal(paid, company)
    assert.equal(workUpDestination(publicOnly), origin + '/bus/vls-ui/algorithm-training')
  }
  const [external] = await withWorkUpMarket([gpu], 'https://localhost.example.com', true)
  assert.equal(workUpDestination(external), origin + '/bus/vls-ui/algorithm-training')
  assert.equal(calls, 0)
  const offers = await withWorkUpMarket(items, 'http://localhost:3001')
  assert.deepEqual(offers.map(x => marketAvailability(x).label), ['占用中', '空闲', '在 WorkUp 确认状态'])
  assert.deepEqual(offers.map(x => x.id), ['public-0', 'public-1', 'public-2'])
  assert.equal(offers[0].canManage, undefined)
  assert.equal(workUpDestination(offers[1]), origin + '/bus/vls-ui/algorithm-training')
  assert.equal(workUpDestination(offers[2]), origin + '/bus/vls-ui/compute-market')
  assert.equal(workUpDestination({ ...offers[2], workUpNodeId: '-1&token=bad' }), origin + '/bus/vls-ui/compute-market')
  remote.push(remote[1])
  assert.equal((await withWorkUpMarket(items, 'http://localhost:3000'))[1].executionOccupancy, 'UNKNOWN')
  request.mock.mockImplementation(async () => { throw new Error('offline') })
  assert.equal((await withWorkUpMarket(items, 'http://localhost:3000'))[0].executionOccupancy, 'UNKNOWN')
  const [fresh] = await withWorkUpMarket([{ ...first, workUpStatusProvided: true, executionOccupancy: 'FREE' }], 'http://localhost:3000')
  assert.equal(fresh.executionOccupancy, 'FREE')
  assert.equal(request.mock.callCount(), 3)
})

test('market loading only blocks the first request for each identity', async () => {
  const source = await readFile(new URL('../src/views/AIComputingScheduling/ComputeMarket.vue', import.meta.url), 'utf8')
  const compiled = compileScript(parse(source).descriptor, { id: 'market-loading' }).content
  const setup = new Function('deps', `
    const { ref, computed, watch, onMounted, onUnmounted, useRoute, useRouter, uiText,
      listMarketForDisplay, marketDisplayResources, captureComputeIdentity, window, setInterval } = deps
    const ComputeBillingPanel = {}
    ${compiled.replace(/^import\s+.*?from\s+['"].*?['"];?\s*$/gm, '').replace('export default', 'return')}
  `)
  const requests = []
  const window = new EventTarget()
  let mount, poll, identity = 0
  const { loading, resources, marketError } = setup({
    ref: Vue.ref, computed: Vue.computed, watch() {},
    onMounted: fn => { mount = fn }, onUnmounted() {},
    useRoute: () => ({ query: {} }), useRouter: () => ({}), uiText: text => text,
    listMarketForDisplay: () => new Promise((resolve, reject) => { requests.push({ resolve, reject }) }),
    marketDisplayResources, window, setInterval: fn => { poll = fn },
    captureComputeIdentity() {
      const captured = identity
      return { assertCurrent() { if (captured !== identity) throw new Error('Identity changed') } }
    }
  }).setup({}, { expose() {} })

  mount()
  assert.equal(loading.value, true)
  requests[0].resolve({ data: [official] })
  await Promise.resolve()
  assert.equal(loading.value, false)

  poll()
  assert.equal(loading.value, false)
  assert.deepEqual(resources.value, [official])
  poll()
  assert.equal(requests.length, 2)
  requests[1].reject(new Error('Temporary failure'))
  await Promise.resolve()
  assert.ok(marketError.value)
  assert.deepEqual(resources.value, [official])

  poll()
  assert.equal(loading.value, false)
  assert.ok(marketError.value)
  const updated = { ...official, claimState: 'OTHER' }
  requests[2].resolve({ data: [updated] })
  await Promise.resolve()
  assert.deepEqual(resources.value, [updated])
  assert.equal(marketError.value, '')

  poll()
  identity++
  window.dispatchEvent(new Event('modelHubAuthChanged'))
  requests[3].resolve({ data: [official] })
  await Promise.resolve()
  assert.deepEqual(resources.value, [])
  assert.equal(loading.value, true)
  requests[4].resolve({ data: [] })
  await Promise.resolve()
  assert.equal(loading.value, false)
})

test('the actual market displays the fixed RTX 6000D price independently of startup availability', async () => {
  const marketSource = await readFile(new URL('../src/views/AIComputingScheduling/ComputeMarket.vue', import.meta.url), 'utf8')
  const compiled = compileTemplate({ source: parse(marketSource).descriptor.template.content, id: 'always-available-market' })
  assert.deepEqual(compiled.errors, [])
  const render = new Function('Vue', compiled.code
    .replace(/^import \{(.*?)\} from "vue"$/gm, (_, names) => `const {${names.replace(/ as /g, ': ')}} = Vue`)
    .replace('export function render', 'function render') + '\nreturn render')(Vue)
  const renderCard = item => {
    const app = Vue.createSSRApp({ setup: () => ({
      loading: false, route: { query: {} }, resources: [item], pagedResources: [item], filteredResources: [item], page: 1, pageSize: 20,
      billingFilter: 'ALL', marketFilters: [], marketStats: { ALL: 1, FREE: 0, PAID: 1 }, marketPageSizes: [12, 24, 48],
      splitMarketGpuLabel, marketCpuParts, marketAvailability, workUpDestination,
      marketText: text => text, marketError: '', operating: '', marketResourceName: row => row.name,
      getMarketSpecifications: () => null, marketPricePresentation,
      paidClaimLabel, billingPanel: { activeRun: () => null, recoverableRun: () => null, startLabel: () => '付费开机' },
      load() {}, claim() {}, release() {}, refresh() {}, health() {}, power() {}, router: { push() {} }
    }), render })
    app.component('ComputeBillingPanel', { render: () => Vue.h('section') })
    for (const name of ['el-alert', 'el-empty', 'ArrowRight', 'Cpu', 'el-icon', 'el-pagination']) app.component(name, { render: () => Vue.h('span') })
    app.component('el-button', { props: ['disabled'], render() { return Vue.h('button', { disabled: this.disabled }, this.$slots.default?.()) } })
    app.directive('loading', { getSSRProps: () => ({}) })
    return renderToString(app)
  }
  for (const row of [free('public-0'), { ...official, id: 'public-2' }]) {
    const html = await renderCard({ ...row, workUpOffer: true, executionOccupancy: 'FREE', claimState: 'PENDING_CONFIGURATION' })
    assert.match(html, /空闲/)
    assert.match(html, /去 WorkUp (训练|查看报价)/)
    assert.match(html, /rel="noopener noreferrer"/)
    assert.doesNotMatch(html, /状态待确认|前往训练|付费开机/)
  }
  for (const state of ['ready', 'missing-configuration', 'display-only']) {
    const displayOnly = state === 'display-only'
    const ready = state === 'ready'
    const item = { ...(displayOnly ? historical : official), pricePolicy: 'VLS_FIXED', userHourlyPrice: '13.00',
      priceCurrency: 'CNY', priceUnit: 'PER_INSTANCE_HOUR', claimState: displayOnly ? 'PENDING_CONFIGURATION' : 'FREE',
      powerState: 'UNKNOWN', paidAdmissionEnabled: ready,
      paidUnavailableReason: state === 'missing-configuration' ? '官方算力供应商调用身份未配置' : null }
    const html = await renderCard(item)
    assert.match(html, /￥13\.00<\/strong><small>\/整实例小时/)
    assert.doesNotMatch(html, /价格待确认/)
    assert.match(html, /确认报价后按用量结算/)
    assert.doesNotMatch(html, /暂未开放|尚未启用|READ_ONLY|PAID|OFF/)
    if (displayOnly) {
      assert.match(html, /<button[^>]*disabled[^>]*>状态待确认/)
      assert.doesNotMatch(html, /付费开机/)
    } else if (ready) {
      assert.match(html, /付费开机/)
      assert.doesNotMatch(html, /<button[^>]*disabled[^>]*>付费开机/)
      assert.doesNotMatch(html, /官方算力供应商调用身份未配置/)
    } else {
      assert.match(html, /<button[^>]*disabled[^>]*>付费开机/)
      assert.match(html, /官方算力供应商调用身份未配置/)
    }
  }
  for (const [state, caption] of [['OCCUPIED', '占用中'], ['UNKNOWN', '状态待确认']]) {
    const html = await renderCard({ ...free('-173'), schedulingMode: 'SHARED_GPU_QUEUE', executionOccupancy: state })
    assert.match(html, new RegExp('<button[^>]*disabled[^>]*>' + caption))
    assert.doesNotMatch(html, /前往训练/)
  }
  const available = await renderCard({ ...free('-173'), schedulingMode: 'SHARED_GPU_QUEUE', executionOccupancy: 'FREE' })
  assert.match(available, /<button[^>]*>前往训练/)
  assert.doesNotMatch(available, /<button[^>]*disabled[^>]*>前往训练/)
  const check = await renderCard({ ...free('-99'), schedulingMode: 'SHARED_GPU_QUEUE',
    canRefreshEnvironment: true, executionOccupancy: 'FREE', schedulable: false })
  assert.match(check, /刷新环境/)
  assert.match(check, /前往训练/)
  const paidOccupied = await renderCard({ ...official, claimState: 'OTHER', executionOccupancy: 'OCCUPIED',
    pricePolicy: 'VLS_FIXED', userHourlyPrice: '13.00', priceCurrency: 'CNY', priceUnit: 'PER_INSTANCE_HOUR' })
  assert.match(paidOccupied, /<button[^>]*disabled[^>]*>占用中/)
  assert.match(paidOccupied, /￥13\.00/)
})
