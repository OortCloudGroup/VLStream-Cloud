import { test } from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { notifyAssistantPlatformChange } from '../src/utils/assistantPlatformScope.mjs'
import * as login from '../src/utils/oortCloudLoginIntent.mjs'

const source = readFileSync(new URL('../src/utils/llmAuthorization.js', import.meta.url), 'utf8')
const factory = new Function('deps', `
  const { authorizeOortCloudLlm, getOortCloudLlmAuthorization, getOortCloudTokenKey,
    getOortCloudTokenList, getModelHubUserInfo, getOortCloudSession, authManager, window, CustomEvent,
    getOortCloudLoginIntent, finishOortCloudLoginIntent, getOortCloudAuthorizationRevision, notifyAssistantPlatformChange } = deps;
  ${source.replace(/^import .*$/gm, '').replace('export async function', 'async function')}
  return syncLlmAuthorization;
`)
const deferred = () => {
  let resolve
  const promise = new Promise(r => { resolve = r })
  return { promise, resolve }
}
function harness(options = {}) {
  const calls = { list: 0, key: 0, post: 0, events: 0 }
  let revision = 1
  const session = { accessToken: options.loggedOut ? '' : 'fixture-session', tenantId: 'fixture-tenant', usesPlatformSession: options.multi || false }
  const revisions = new Map()
  const events = { dispatchEvent(e) { assert.equal(e.type, 'llmAuthorizationChanged'); calls.events++ } }
  const sync = factory({
    notifyAssistantPlatformChange: name => notifyAssistantPlatformChange(name, {setItem:(key,value)=>revisions.set(key,value)}, events),
    ...login,
    authManager: { getIdentitySnapshot: () => ({ token: 'fixture-local', revision }), isIdentityCurrent: i => i.revision === revision },
    getOortCloudSession: () => ({ ...session }),
    getOortCloudLlmAuthorization: options.status || (async () => ({ code: 200, data: options.state || { authorized: false, revoked: false } })),
    getModelHubUserInfo: async () => ({ code: 200, data: { userId: 'fixture-user', userName: 'Fixture' } }),
    getOortCloudTokenList: async () => { calls.list++; return options.list ? options.list() : [{ id: 1, status: 0 }, { id: 2, status: 1 }] },
    getOortCloudTokenKey: async id => { calls.key++; assert.equal(id, 2); return options.key ? options.key() : 'fixture-key' },
    authorizeOortCloudLlm: async (data, identity, guard) => {
      assert.equal(identity.revision, revision); assert.equal(guard(), true)
      calls.post++; calls.data = data
      return { code: 200, data: { authorized: true, revoked: false } }
    },
    window: { dispatchEvent: () => { calls.events++ } }, CustomEvent: class {}
  })
  return { sync, calls, session, revisions, switchIdentity: () => { revision++ } }
}
test('default authorization works in single and multi modes without a confirmation', async () => {
  for (const multi of [false, true]) {
    const h = harness({ multi })
    assert.equal((await h.sync(multi ? 'multi' : 'single')).authorized, true)
    assert.deepEqual([h.calls.list, h.calls.key, h.calls.post], [1, 1, 1])
    assert.equal(h.calls.data.automatic, 'true')
    assert.equal(h.calls.data.platformUserId, 'fixture-user')
    assert.equal(h.calls.events,1)
    assert.match(h.revisions.get('vls.assistant.platform-revision'), /^[0-9a-f]{32}$/)
  }
})
test('matching account authorization and cancellation survive repeated loads and sessions', async () => {
  for (const state of [{ authorized: true, platformUserId: 'fixture-user', platformUserName: 'Fixture' }, { authorized: false, revoked: true }]) {
    const h = harness({ state })
    await h.sync('single'); h.session.accessToken = 'new-session'; await h.sync('single')
    assert.deepEqual([h.calls.list, h.calls.key, h.calls.post], [0, 0, 0])
    assert.equal(h.revisions.size,0)
  }
})
test('login replaces another account authorization in single and multi modes', async () => {
  for (const multi of [false, true]) {
    const h = harness({ multi, state: { authorized: true, platformUserId: 'previous-user', platformUserName: 'Previous' } })
    await h.sync(multi ? 'multi' : 'single')
    assert.equal(h.calls.post, 1)
    assert.equal(h.calls.data.platformUserId, 'fixture-user')
    assert.equal(h.calls.events,1)
    assert.match(h.revisions.get('vls.assistant.platform-revision'), /^[0-9a-f]{32}$/)
    assert.equal(h.calls.data.platformUserName, 'Fixture')
    assert.equal(h.calls.data.apiKey, 'fixture-key')
    assert.equal(h.calls.data.automatic, 'true')
  }
})
test('account ids distinguish identical names and renamed accounts refresh their label', async () => {
  for (const state of [
    { authorized: true, platformUserId: 'different-user', platformUserName: 'Fixture' },
    { authorized: true, platformUserId: 'fixture-user', platformUserName: 'Previous name' },
    { authorized: true, platformUserName: 'Fixture' }
  ]) {
    const h = harness({ state })
    await h.sync('single')
    assert.equal(h.calls.post, 1)
    assert.equal(h.calls.data.platformUserId, 'fixture-user')
    assert.equal(h.calls.events,1)
    assert.match(h.revisions.get('vls.assistant.platform-revision'), /^[0-9a-f]{32}$/)
    assert.equal(h.calls.data.platformUserName, 'Fixture')
  }
})
test('explicit management action can restore a cancelled authorization', async () => {
  const h = harness({ state: { authorized: false, revoked: true } })
  assert.equal((await h.sync('single', { automatic: false })).authorized, true)
  assert.equal(h.calls.data.automatic, 'false')
})

test('successful login restores cancellation once; subsequent refresh keeps cancellation', async () => {
  for (const multi of [false, true]) {
    const h = harness({ multi, state: { authorized: false, revoked: true } })
    login.markOortCloudLogin(h.session)
    assert.equal((await h.sync(multi ? 'multi' : 'single')).authorized, true)
    assert.equal(h.calls.data.automatic, 'false')
    assert.equal(login.getOortCloudLoginIntent(h.session), null)
    await h.sync(multi ? 'multi' : 'single')
    assert.equal(h.calls.post, 1)
  }
})

test('cancelling while login credentials are loading prevents restoration', async () => {
  const pending = deferred()
  const h = harness({ state: { authorized: false, revoked: true }, key: () => pending.promise })
  login.markOortCloudLogin(h.session)
  const action = h.sync('single')
  await new Promise(r => setImmediate(r))
  login.cancelOortCloudLoginIntent()
  pending.resolve('fixture-key')
  assert.equal(await action, null)
  assert.equal(h.calls.post, 0)
})
test('logged-out sessions cannot read or submit credentials', async () => {
  const h = harness({ loggedOut: true })
  assert.equal(await h.sync('single'), null)
  await assert.rejects(h.sync('single', { automatic: false }))
  assert.equal(h.calls.post, 0); assert.equal(h.calls.key, 0)
})
for (const phase of ['list', 'key']) {
  for (const change of ['cloud', 'tenant', 'local', 'unmount']) {
    test(`${change} change during ${phase} stops authorization`, async () => {
      const pending = deferred(), h = harness({ [phase]: () => pending.promise })
      let active = true
      const action = h.sync('single', { isCurrent: () => active })
      await new Promise(r => setImmediate(r))
      if (change === 'cloud') h.session.accessToken = 'new-session'
      if (change === 'tenant') h.session.tenantId = 'new-tenant'
      if (change === 'local') h.switchIdentity()
      if (change === 'unmount') active = false
      pending.resolve(phase === 'list' ? [{ id: 2, status: 1 }] : 'fixture-key')
      assert.equal(await action, null)
      assert.equal(h.calls.post, 0)
    })
  }
}
test('missing enabled token or empty key cannot produce successful authorization', async () => {
  for (const options of [{ list: () => [] }, { key: () => '' }]) {
    const h = harness(options)
    await assert.rejects(h.sync('single'))
    assert.equal(h.calls.post, 0)
  }
})
test('account popover removes the second authorization action', () => {
  const popover = readFileSync(new URL('../src/layout/OortCloudPopover.vue', import.meta.url), 'utf8')
  assert.doesNotMatch(popover, /handleAuthorizeLlm|授权当前账号用于视觉复核|ElMessageBox/)
})

test('unavailable or malformed authorization status never triggers a credential read or a write', async () => {
  for (const status of [async () => { throw new Error('network') }, async () => ({ code: 403 }),
    async () => ({ code: 200, data: {} })]) {
    const h = harness({ status })
    await assert.rejects(h.sync('multi'), { code: 'LLM_AUTH_STATUS_UNAVAILABLE' })
    assert.deepEqual([h.calls.list, h.calls.key, h.calls.post], [0, 0, 0])
  }
})

test('configured vision service can grant platform access without a paid token', async () => {
  for (const mode of ['single','multi']) {
    const h = harness({ multi:mode === 'multi', state:{authorized:false,visionConfigured:true}, list:() => [] })
    await h.sync(mode)
    assert.equal(h.calls.post, 1)
    assert.equal(h.calls.data.platformUserId, 'fixture-user')
    assert.equal(h.calls.data.apiKey, '')
    assert.equal(h.calls.key, 0)
  }
})

test('unchanged vision-only grant keeps its authorization time and can acquire a paid model later', async () => {
  const state = { authorized: false, visionConfigured: true, visionAuthorized: true,
    platformUserId: 'fixture-user', platformUserName: 'Fixture' }
  const h = harness({ state, list: () => [] })
  assert.equal((await h.sync('single')).visionAuthorized, true)
  assert.equal(h.calls.post, 0)
  assert.equal(h.calls.events, 0)
  const upgraded = harness({ state })
  assert.equal((await upgraded.sync('single')).authorized, true)
  assert.equal(upgraded.calls.post, 1)
})
