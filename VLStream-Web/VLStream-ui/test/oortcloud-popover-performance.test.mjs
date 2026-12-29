import test from 'node:test'
import { computed, reactive, ref } from 'vue'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import {
  ACCOUNT_CACHE_TTL_MS,
  STATIC_CATALOG_TTL_MS,
  resolvePopoverRefreshAction,
  shouldRefreshStaticCatalog,
} from '../src/utils/oortCloudPopoverCache.mjs'

test('resolvePopoverRefreshAction picks blocking, fresh, or background refresh by session and TTL', () => {
  const now = 100_000
  assert.equal(
    resolvePopoverRefreshAction({ sameSession: true, hasLoadedData: false, hasError: false, lastLoadedAt: 0, now }),
    'blocking',
  )
  assert.equal(
    resolvePopoverRefreshAction({ sameSession: false, hasLoadedData: true, hasError: false, lastLoadedAt: now - 1000, now }),
    'blocking',
  )
  assert.equal(
    resolvePopoverRefreshAction({ sameSession: true, hasLoadedData: true, hasError: false, lastLoadedAt: now - 10_000, now }),
    'fresh',
  )
  assert.equal(
    resolvePopoverRefreshAction({ sameSession: true, hasLoadedData: true, hasError: false, lastLoadedAt: now - ACCOUNT_CACHE_TTL_MS, now }),
    'background',
  )
  assert.equal(
    resolvePopoverRefreshAction({ sameSession: true, hasLoadedData: true, hasError: true, lastLoadedAt: now - 5_000, now }),
    'background',
  )
  assert.equal(
    resolvePopoverRefreshAction({ sameSession: true, hasLoadedData: true, hasError: false, lastLoadedAt: now - 5_000, now, force: true }),
    'background',
  )
})

test('shouldRefreshStaticCatalog caches plans and quota config for five minutes unless forced', () => {
  const now = 500_000
  assert.equal(shouldRefreshStaticCatalog({ hasData: false, lastLoadedAt: now - 1000, now }), true)
  assert.equal(shouldRefreshStaticCatalog({ hasData: true, lastLoadedAt: now - 60_000, now }), false)
  assert.equal(shouldRefreshStaticCatalog({ hasData: true, lastLoadedAt: now - STATIC_CATALOG_TTL_MS, now }), true)
  assert.equal(shouldRefreshStaticCatalog({ hasData: true, lastLoadedAt: now - 1000, now, force: true }), true)
})

test('global loading polish, App root probe, and OortCloudPopover optimizations are wired', () => {
  const polish = readFileSync(new URL('../src/assets/style/polish.scss', import.meta.url), 'utf8')
  assert.match(polish, /vls-loading-spin/)
  assert.match(polish, /backdrop-filter:\s*none/)
  assert.match(polish, /\.el-loading-spinner\s+\.path\s*\{[\s\S]*?display:\s*none/)
  assert.match(polish, /html\.vls-low-performance\s+\.el-loading-spinner:not\(:has\(\.el-loading-text\)\)::after/)

  const app = readFileSync(new URL('../src/App.vue', import.meta.url), 'utf8')
  assert.match(app, /useLowPerformanceMode\(\)/)

  const popover = readFileSync(new URL('../src/layout/OortCloudPopover.vue', import.meta.url), 'utf8')
  assert.match(popover, /:show-after="200"/)
  assert.match(popover, /resolvePopoverRefreshAction/)
  assert.doesNotMatch(popover, /await\s+loadUsageRecords\(/)
  const statsIndex = popover.indexOf('getOortCloudAccountStats')
  const awaitUserIndex = popover.indexOf('await userInfoPromise')
  assert.ok(statsIndex > 0 && awaitUserIndex > statsIndex, 'account stats must start before awaiting userInfoPromise')
})

test('a restored single-tenant login lights the entry before hover and tracks other tabs independently of account data', async () => {
  const script = readFileSync(new URL('../src/layout/OortCloudPopover.vue', import.meta.url), 'utf8')
    .split('<script setup>')[1].split('</script>')[0].replace(/^import .*$/gm, '')
  let accessToken = 'signed-in', loads = 0, unmount
  const events = new EventTarget()
  const deps = {
    window: events, computed, reactive, ref, watch() {}, defineProps: () => ({ tenantMode: 'single' }),
    onMounted: fn => fn(), onBeforeUnmount: fn => { unmount = fn },
    getOortCloudSession: () => ({ accessToken, tenantId: 'a', usesPlatformSession: false }),
    resolvePopoverRefreshAction, shouldRefreshStaticCatalog, isLoginFailureResponse: r => r.data.code === 401,
    getModelHubUserInfo: async () => { loads++; return { code: 401 } },
    getOortCloudAccountStats() {}, getOortCloudSubscriptions() {}, getOortCloudSubscriptionPlans() {}, getOortCloudQuotaConfig() {},
    clearModelHubAuth() { accessToken = ''; events.dispatchEvent(new Event('modelHubAuthChanged')) },
    ElMessage: { warning() {} }, uiText: s => s
  }
  const vm = new Function(...Object.keys(deps), script + '\nreturn {isLoggedIn, authVerified, handlePopoverShow}')(...Object.values(deps))
  assert.equal(vm.isLoggedIn.value, true)
  assert.equal(vm.authVerified.value, false)
  events.dispatchEvent(new Event('modelHubAuthChanged'))
  events.dispatchEvent(new Event('pageshow'))
  assert.equal(vm.isLoggedIn.value, true)
  assert.equal(loads, 0)
  accessToken = ''
  events.dispatchEvent(Object.assign(new Event('storage'), { key: 'modelHubAccessToken' }))
  assert.equal(vm.isLoggedIn.value, false)
  accessToken = 'new-login'
  events.dispatchEvent(new Event('modelHubAuthChanged'))
  assert.equal(vm.isLoggedIn.value, true)
  await vm.handlePopoverShow()
  assert.equal(vm.isLoggedIn.value, false)
  unmount()
  accessToken = 'another-login'
  events.dispatchEvent(new Event('modelHubAuthChanged'))
  assert.equal(vm.isLoggedIn.value, false)
})
