import test from 'node:test'
import assert from 'node:assert/strict'
import { notifyAssistantPlatformChange,platformScopeTracker,watchModelAuthorization } from '../src/utils/assistantPlatformScope.mjs'
const storage=()=>{const values=new Map();return {getItem:k=>values.get(k)??null,setItem:(k,v)=>values.set(k,v)}}
const account={accessToken:'only-a-fixture',tenantId:'one',usesPlatformSession:false}
test('an open management page refreshes on local and remote authorization changes until unmounted',()=>{
    const events=new EventTarget(), changes=[]
    const stop=watchModelAuthorization(()=>changes.push(1),events)
    const remote=key=>events.dispatchEvent(Object.assign(new Event('storage'),{key}))
    remote('unrelated')
    assert.equal(changes.length,0)
    notifyAssistantPlatformChange('llmAuthorizationChanged',{setItem:key=>remote(key)},events)
    remote(null)
    assert.equal(changes.length,3)
    stop()
    notifyAssistantPlatformChange('llmAuthorizationChanged',{setItem:key=>remote(key)},events)
    assert.equal(changes.length,3)
})
test('revocation invalidates active and sleeping tabs even if platform token did not change',()=>{
    const shared=storage(), a=storage(), b=storage(), first=platformScopeTracker(shared,a), other=platformScopeTracker(shared,b)
    assert.equal(first(account),false)
    assert.equal(other(account),false)
    notifyAssistantPlatformChange('llmAuthorizationChanged',shared,new EventTarget())
    assert.equal(first(account),true)
    assert.equal(platformScopeTracker(shared,b)(account),true)
    assert.equal(first(account),false)
})
test('platform account, tenant and logout changes invalidate an unchanged VLS session',()=>{
    const check=platformScopeTracker(storage(),storage())
    assert.equal(check(account),false)
    assert.equal(check({...account,accessToken:'new-fixture'}),true)
    assert.equal(check({...account,accessToken:'new-fixture',tenantId:'two'}),true)
    assert.equal(check({...account,accessToken:''}),true)
})

test('expired OortCloud sessions require login without treating ordinary permission errors as logout', async () => {
    const {assistantLoginRequired} = await import('../src/utils/assistantPlatformScope.mjs')
    assert.equal(assistantLoginRequired('请先登录 OortCloud 并授权大模型，再使用 VLS 助手。'),true)
    assert.equal(assistantLoginRequired('当前平台账号与本租户的大模型授权不匹配，请检查 OortCloud 授权。'),true)
    assert.equal(assistantLoginRequired('当前账号无事件列表权限'),false)
})

test('a submitted capsule belongs only to the same authorized account, tenant and authorization revision', async () => {
    const {captureAssistantScope} = await import('../src/utils/assistantPlatformScope.mjs')
    const shared=storage(), current=captureAssistantScope(account,shared)
    assert.equal(current({...account}),true)
    for (const changed of [{accessToken:''},{accessToken:'another'},{tenantId:'two'},{usesPlatformSession:true}])
        assert.equal(current({...account,...changed}),false)
    notifyAssistantPlatformChange('llmAuthorizationChanged',shared,new EventTarget())
    assert.equal(current(account),false)
    assert.equal(captureAssistantScope({...account,accessToken:''},shared)({...account,accessToken:''}),false)
})

test('redirects to OortCloud login when signed out or re-login is required, and warns without looping otherwise', async () => {
    const { resolveAssistantAccessAction } = await import('../src/utils/assistantPlatformScope.mjs')
    assert.equal(resolveAssistantAccessAction({ platformSignedIn: false, accessNotice: '使用 VLS 业务助手前，请先登录 OortCloud 并授权大模型。' }), 'login')
    assert.equal(resolveAssistantAccessAction({ platformSignedIn: true, accessNotice: '请先登录 OortCloud 并授权大模型，再使用 VLS 助手。' }), 'login')
    assert.equal(resolveAssistantAccessAction({ platformSignedIn: true, accessNotice: '当前平台账号与本租户的大模型授权不匹配，请检查 OortCloud 授权。' }), 'login')
    assert.equal(resolveAssistantAccessAction({ platformSignedIn: true, accessNotice: '未能确认平台授权。' }), 'warn')
})
