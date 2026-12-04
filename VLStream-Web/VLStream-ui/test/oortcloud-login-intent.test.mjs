import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { notifyAssistantPlatformChange } from '../src/utils/assistantPlatformScope.mjs'
import { extractAuthCallbackParams, stripAuthCallbackParams } from '../src/utils/authCallbackParams.mjs'

const intentSource = readFileSync(new URL('../src/utils/oortCloudLoginIntent.mjs', import.meta.url), 'utf8')
const hubSource = readFileSync(new URL('../src/utils/modelHubAuth.js', import.meta.url), 'utf8')
const authSource = readFileSync(new URL('../src/utils/auth.js', import.meta.url), 'utf8')
const returnUrl = 'https://fixture.invalid/bus/vls-ui/vlstream/device?tab=group#list'
const dedicatedCallback = 'https://fixture.invalid/bus/vls-ui/cloud-platform/callback'
function intentModule() {
  return new Function(intentSource.replace(/^export /gm, '') + ';return {markOortCloudLogin,getOortCloudLoginIntent,cancelOortCloudLoginIntent,finishOortCloudLoginIntent}')()
}
const storage = () => {
  const map = new Map()
  return { getItem: k => map.get(k) ?? null, setItem: (k, v) => map.set(k, String(v)), removeItem: k => map.delete(k) }
}
function callbackHarness(overrides = {}) {
  const login = intentModule(), sessionStorage = storage(), localStorage = storage()
  const window = { location: new URL(returnUrl),
    history: { replaceState: (_s, _t, url) => { window.location = new URL(url, window.location.origin) } },
    dispatchEvent() {} }
  const env = { BASE_URL: '/bus/vls-ui/', DEV: true,
    VITE_PLATFORM_LOGIN_URL: '/bus/apaas-web/loginPage/index.html',
    VITE_PLATFORM_PROXY_TARGET: 'https://platform.fixture.invalid', ...overrides }
  const hub = new Function('window', 'sessionStorage', 'localStorage', 'env', 'extractAuthCallbackParams', 'stripAuthCallbackParams', 'markOortCloudLogin', 'cancelOortCloudLoginIntent', 'CustomEvent', 'notifyAssistantPlatformChange',
    hubSource.replace(/^import .*$/gm, '').replace(/import\.meta\.env/g, 'env').replace(/^export /gm, '')
      + ';return {startModelHubLogin,capturePendingModelHubCallback,clearModelHubAuth,getModelHubAccessToken}')(
    window, sessionStorage, localStorage, env, extractAuthCallbackParams, stripAuthCallbackParams,
    login.markOortCloudLogin, login.cancelOortCloudLoginIntent, class {}, name=>notifyAssistantPlatformChange(name,localStorage,window))
  return { login, hub, window, sessionStorage, localStorage }
}
const session = { accessToken: 'fixture-platform', tenantId: 'fixture-tenant', usesPlatformSession: false }
const callbackQuery = '?access_token=fixture-platform&tenant_id=fixture-tenant'

test('single-tenant cloud login preserves the admin session and returns to the current page', () => {
  const h = callbackHarness()
  const admin = { accessToken: 'fixture-admin', token: 'fixture-admin', tenantId: '000000',
    userInfo: JSON.stringify({ userName: 'admin', accessToken: 'fixture-admin', tenantId: '000000' }) }
  for (const browserStorage of [h.sessionStorage, h.localStorage]) {
    for (const [key, value] of Object.entries(admin)) browserStorage.setItem(key, value)
  }
  h.hub.startModelHubLogin()
  const loginUrl = new URL(h.window.location.href)
  assert.equal(loginUrl.origin, 'https://platform.fixture.invalid')
  assert.equal(loginUrl.searchParams.get('redirect_uri'), dedicatedCallback)

  h.window.location = new URL(dedicatedCallback + callbackQuery)
  h.hub.capturePendingModelHubCallback()
  assert.ok(h.login.getOortCloudLoginIntent(session))
  assert.equal(h.sessionStorage.getItem('modelHubTenantId'), session.tenantId)
  assert.equal(h.hub.getModelHubAccessToken(), session.accessToken)
  assert.equal(h.window.location.href, returnUrl)
  for (const browserStorage of [h.sessionStorage, h.localStorage]) {
    for (const [key, value] of Object.entries(admin)) assert.equal(browserStorage.getItem(key), value)
    assert.equal(browserStorage.getItem('platformAccessToken'), null)
  }
  // Simulate a full reload: remembered credentials do not create an intent.
  assert.equal(intentModule().getOortCloudLoginIntent(session), null)
  const authorized=h.localStorage.getItem('vls.assistant.platform-revision')
  assert.match(authorized,/^[0-9a-f]{32}$/)
  h.hub.clearModelHubAuth()
  assert.notEqual(h.localStorage.getItem('vls.assistant.platform-revision'),authorized)
  assert.equal(h.login.getOortCloudLoginIntent(session), null)
})

test('cancelled, failed, unrequested and expired callbacks cannot restore authorization', () => {
  for (const kind of ['cancelled', 'failed', 'unrequested', 'expired']) {
    const h = callbackHarness()
    h.sessionStorage.setItem('accessToken', 'fixture-admin')
    if (kind !== 'unrequested') h.hub.startModelHubLogin()
    if (kind === 'expired') h.sessionStorage.setItem('modelHubAuthPendingAt', Date.now() - 31 * 60 * 1000)
    const query = kind === 'cancelled' ? '?error=cancelled' : callbackQuery + (kind === 'failed' ? '&error=failed' : '')
    h.window.location = new URL(dedicatedCallback + query)
    assert.equal(h.hub.capturePendingModelHubCallback(), null, kind)
    assert.equal(h.login.getOortCloudLoginIntent(session), null, kind)
    assert.equal(h.hub.getModelHubAccessToken(), '', kind)
    assert.equal(h.sessionStorage.getItem('accessToken'), 'fixture-admin', kind)
    assert.equal(h.window.location.href, kind === 'unrequested' ? 'https://fixture.invalid/bus/vls-ui/workspace' : returnUrl, kind)
  }
})

test('an in-flight cloud login can still return to its legacy callback path', () => {
  const h = callbackHarness()
  const path = new URL(returnUrl).pathname
  h.sessionStorage.setItem('modelHubAuthPendingAt', Date.now())
  h.sessionStorage.setItem('modelHubAuthCallbackPath', path)
  h.sessionStorage.setItem('modelHubReturnLocation', path + '?tab=group#list')
  h.window.location = new URL(path + callbackQuery, returnUrl)
  assert.equal(h.hub.capturePendingModelHubCallback(), session.accessToken)
  assert.equal(h.window.location.href, returnUrl)
})

test('cloud login honors a platform login URL already hosted on another origin', () => {
  const h = callbackHarness({ VITE_PLATFORM_LOGIN_URL: 'https://login.fixture.invalid/authorize?suite=cloud' })
  h.hub.startModelHubLogin()
  const loginUrl = new URL(h.window.location.href)
  assert.equal(loginUrl.origin, 'https://login.fixture.invalid')
  assert.equal(loginUrl.searchParams.get('suite'), 'cloud')
})

test('intent belongs to its exact cloud session, tenant and mode', () => {
  const login = intentModule()
  login.markOortCloudLogin(session)
  for (const change of [{ accessToken: 'other' }, { tenantId: 'other' }, { usesPlatformSession: true }]) {
    assert.equal(login.getOortCloudLoginIntent({ ...session, ...change }), null)
  }
})

test('multi-tenant login marks intent only after successful local session exchange', async () => {
  const method = authSource.slice(authSource.indexOf('  async checkUrlToken('), authSource.indexOf('  /* * item after userinterface'))
  for (const succeeds of [true, false]) {
    const login = intentModule()
    const check = new Function('extractAuthCallbackParams', 'markOortCloudLogin', `return ({${method}}).checkUrlToken`)(extractAuthCallbackParams, login.markOortCloudLogin)
    const manager = { cleanUrlToken() {}, clearAllTokens() {},
      getIdentitySnapshot: () => ({}), getTenantMode: async () => 'multi', isIdentityCurrent: () => true,
      exchangePlatformToken: async () => succeeds ? { platformAccessToken: session.accessToken, tenantId: session.tenantId } : null }
    await check.call(manager, 'https://fixture.invalid/?accessToken=fixture-platform&tenantId=fixture-tenant')
    assert.equal(Boolean(login.getOortCloudLoginIntent({ ...session, usesPlatformSession: true })), succeeds)
  }
})
