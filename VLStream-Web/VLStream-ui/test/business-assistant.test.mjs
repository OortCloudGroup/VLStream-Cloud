import test from 'node:test'
import assert from 'node:assert/strict'
import { assistantAnswerParagraphs, createAssistantConversation } from '../src/utils/assistantConversation.mjs'
import { isCurrentSceneEdit, sceneDeviceIds, sceneNeedsDeviceSelection } from '../src/utils/videoSquareScenes.mjs'

function fixture(query, options = {}) {
    let identity = 'session-a'
    const auth = { getIdentitySnapshot: () => identity, isIdentityCurrent: snapshot => snapshot === identity }
    return { ...createAssistantConversation({ auth, query, ...options }), switchTenant() { identity = 'session-b' } }
}
const result = tools => ({ data: { answer: 'Fixture answer', tools, sources: [] } })

test('shows the impact once while preserving distinct confirmation instructions', () => {
    const preview = { id:'approval', summary:'删除分类（ID 123）。' }
    assert.deepEqual(assistantAnswerParagraphs({answer:preview.summary,preview}), [])
    assert.deepEqual(assistantAnswerParagraphs({answer:'请核对办理节点。',preview}), ['请核对办理节点。'])
    assert.deepEqual(assistantAnswerParagraphs({answer:preview.summary}), [preview.summary])
})

test('connection failures expose a recoverable business message without raw database errors', async () => {
    const chat = fixture(async () => { throw Error('Failed to obtain JDBC Connection; ### SQL: SELECT private_table') })
    await chat.send('查询数据集')
    assert.match(chat.turns.value[0].error, /业务数据库暂时不可用/)
    assert.doesNotMatch(chat.turns.value[0].error, /private_table|SELECT|JDBC/)
})

test('does not display session keys returned inside a cache driver error', async () => {
    const chat = fixture(async () => { throw Error('Redis server response timeout. Command: GET, params: [private-test-argument]') })
    await chat.send('查看标签')
    assert.match(chat.turns.value[0].error, /业务缓存暂时不可用/)
    assert.doesNotMatch(chat.turns.value[0].error, /private-test-argument|GET/)
})

test('preserves paragraphs and lists while omitting duplicate trailing tool citations', () => {
    const answer = '设备摘要\r\n列出 2 台\r\n来源：北门（离线）\r\nEast gate（离线）\r\n来源：WVP 授权设备目录\r\n\r\n角色摘要'
    const turn = { answer, sources: ['WVP 设备目录', 'VLS 角色管理'], tools: ['device_list', 'role_count'] }
    assert.deepEqual(assistantAnswerParagraphs(turn), ['设备摘要\n列出 2 台\n来源：北门（离线）\nEast gate（离线）', '角色摘要'])
    const english = text => ({ '设备摘要': 'Devices', '列出 2 台': 'Showing 2 devices', '（离线）': ' (offline)', '角色摘要': 'Roles' })[text] || text
    assert.deepEqual(assistantAnswerParagraphs(turn, english), ['Devices\nShowing 2 devices\n来源：北门 (offline)\nEast gate (offline)', 'Roles'])
    assert.deepEqual(assistantAnswerParagraphs({ answer: 'First\nSource: directory\n\nSecond', sources: [] }), ['First\nSource: directory', 'Second'])
})

test('a transferred device request proposes only the explicitly selected current devices', () => {
    const devices = [{ id: 'a', deviceName: 'One' }, { id: 'b', deviceName: 'Two' }]
    const previous = { cameras: { c1: 'a' } }
    assert.deepEqual(sceneDeviceIds(devices, '把这些设备画到园区图上', previous, ['b']), ['b'])
    for (const missing of [[], ['b','revoked']]) {
        assert.throws(() => sceneDeviceIds(devices, '全部设备', previous, missing), /重新确认/)
    }
})

test('follow-ups send only opaque conversation and request IDs; uncertain retries reuse the request ID', async () => {
    const sent = []
    const chat = fixture(async data => {
        sent.push(data)
        if (data.question === 'denied') throw Error('Forbidden')
        return result(data.question === 'unsupported' ? [] : ['device_stats'])
    })
    for (const q of ['0','1','2','unsupported','3','denied','4','5','6','7']) await chat.send(q)
    assert.deepEqual(Object.keys(sent.at(-1)).sort(), ['conversationId', 'question', 'referenceSnapshots', 'requestId'])
    assert.equal(new Set(sent.map(r => r.conversationId)).size, 1)
    assert.equal(new Set(sent.map(r => r.requestId)).size, sent.length)
    assert.equal(chat.turns.value.find(turn => turn.question === 'denied').error, 'Forbidden')
    await chat.send('denied')
    await chat.send('denied')
    assert.equal(sent.at(-2).requestId, sent.at(-1).requestId)
})

test('review queue follow-ups carry only the displayed request reference', async () => {
    const sent = []
    const chat = fixture(req => {
        sent.push(req)
        const receipt = result(['review_task_list'])
        if (req.question === 'queue') receipt.data.listSnapshotId = req.requestId
        return receipt
    })
    for (const q of ['queue','第二项的结果呢？','再看看']) await chat.send(q)
    assert.deepEqual(sent[1].referenceSnapshots,{review_task_list:sent[0].requestId})
    assert.deepEqual(sent[2].referenceSnapshots,{})
})

test('ordinal references are bound to the exact list displayed, and are cleared on missing receipts', async () => {
    const sent = []
    const chat = fixture(req => {
        sent.push(req)
        const receipt = result(req.question === 'ordinary' ? [] : ['dataset_list'])
        if (req.question === 'list') receipt.data.listSnapshotId = req.requestId
        return receipt
    })
    for (const q of ['list','ordinary','unbound list','ordinary']) await chat.send(q)
    assert.deepEqual(sent[0].referenceSnapshots,{})
    assert.deepEqual(sent[1].referenceSnapshots,{dataset_list: sent[0].requestId})
    assert.deepEqual(sent[2].referenceSnapshots,{dataset_list: sent[0].requestId})
    assert.deepEqual(sent[3].referenceSnapshots,{})
})

test('old requests and history cannot cross an identity switch', async () => {
    let resolve
    let oldSignal
    let oldId
    const chat = fixture((data, signal) => {
        if (data.question === 'new identity') {
            assert.notEqual(data.conversationId, oldId)
            return Promise.resolve(result(['device_stats']))
        }
        oldSignal = signal
        oldId = data.conversationId
        return new Promise(done => { resolve = done })
    })
    const oldRequest = chat.send('old identity')
    chat.switchTenant()
    assert.equal(chat.syncIdentity(), true)
    assert.equal(oldSignal.aborted, true)
    await chat.send('new identity')
    resolve(result(['old tool']))
    await oldRequest
    assert.deepEqual(chat.turns.value.map(turn => turn.result.tools), [['device_stats']])
})

test('saved business chats reopen across refresh with answers but never replay actions, previews, credentials or confirmation handles', async () => {
    let handle
    const saved = []
    const options = {
        storage: { getItem: () => handle, setItem: (_, v) => { handle = v } },
        saveTurn: (id, message) => saved.push({id, message}),
        loadTranscript: async id => ({ messages: saved.filter(row => row.id === id)
            .map(row => ({ ...row.message, tools:['device_list'], preview:{id:'not-live'}, action:'old', clarificationId:'old' })) }),
    }
    const query = () => ({ data: { answer: '当前有 5 台', tools: ['device_list'], action:'open', preview:{id:'live'} } })
    const first = fixture(query, options)
    await first.send('多少设备？')
    await first.send('再查一次')
    assert.deepEqual(Object.keys(saved[0].message).sort(), ['answer', 'question', 'requestId'])
    const fresh = fixture(query, options)
    await fresh.restore()
    assert.equal(fresh.turns.value.length, 2)
    assert.deepEqual(fresh.turns.value[0].result, { answer: '当前有 5 台', tools: [], sources: [] })
    assert.equal(fresh.turns.value[0].historical, true)
    await fresh.newConversation()
    assert.notEqual(handle, saved[0].id)
    assert.equal(fresh.resume(saved[0].id, saved.map(row => row.message)), true)
    await fresh.send('继续')
    assert.equal(saved[2].id, saved[0].id)
    fresh.switchTenant()
    assert.equal(fresh.syncIdentity(), true)
    assert.equal(fresh.turns.value.length, 0)
    assert.notEqual(handle, saved[0].id)
})

test('a deleted chat handle cannot prevent the next conversation from being saved', async () => {
    const previous = fixture(() => result([])).currentId()
    const chat = fixture(() => result([]), {
        storage: { getItem: () => previous }, loadMemory: async () => ({data:[]}),
        loadTranscript: async () => { throw {response: {data:{code:404}}} },
    })
    await chat.restore()
    assert.notEqual(chat.currentId(), previous)
    assert.equal(chat.turns.value.length, 0)
})

test('legacy memory restores questions without actions and a new chat forgets the previous handle', async () => {
    const values = new Map()
    const storage = {getItem: k => values.get(k), setItem: (k,v) => values.set(k,v)}
    const sent = [], loaded = [], erased = []
    const options = { storage, loadMemory: async id => { loaded.push(id); return {data: ['有哪些设备？']} },
        eraseMemory: async id => { erased.push(id) } }
    const query = req => { sent.push(req); return result(['device_list']) }
    const oldChat = fixture(query, options)
    await oldChat.send('有哪些设备？')
    oldChat.clear()
    const refreshed = fixture(query, options)
    await refreshed.restore()
    assert.equal(loaded[0], sent[0].conversationId)
    assert.equal(values.size, 1)
    assert.deepEqual([...values.values()], [sent[0].conversationId])
    assert.equal(refreshed.turns.value[0].question, '有哪些设备？')
    assert.equal(refreshed.turns.value[0].result.action, undefined)
    assert.deepEqual(refreshed.turns.value[0].result.tools, [])
    await refreshed.newConversation()
    await refreshed.send('新问题')
    assert.deepEqual(erased,[sent[0].conversationId])
    assert.notEqual(sent[0].conversationId, sent[1].conversationId)
})

test('late restores cannot leak previous permissions or overwrite a new conversation', async () => {
    let complete
    const chat = fixture(() => result([]), {loadMemory: () => new Promise(done => { complete = done })})
    const loading = chat.restore()
    chat.syncScope()
    await chat.send('新问题')
    complete({data:['先前身份的私密问题']})
    await loading
    assert.deepEqual(chat.turns.value.map(t=>t.question), ['新问题'])
})

test('reset discards late requests and failure results even without an identity event', async () => {
    let reject
    const chat = fixture(() => new Promise((_, fail) => { reject = fail }))
    const request = chat.send('question')
    chat.switchTenant()
    reject(Error('Tenant A private error'))
    await request
    assert.equal(chat.pending.value, false)
    assert.deepEqual(chat.turns.value, [])
})

test('only explicit edits to the visible scene go directly to the draft editor', () => {
    const labelEdit = '修改当前 BIM 页面，把界面上显示的「实时预览」四个字改为「园区摄像头预览」，保留楼层按钮、已有点位和绑定，其余保持不变。'
    assert.equal(isCurrentSceneEdit(labelEdit, 'bim'), true)
    assert.equal(sceneNeedsDeviceSelection(labelEdit), false)
    assert.equal(sceneNeedsDeviceSelection(labelEdit + '再把这些摄像头加进去'), true)
    assert.equal(sceneNeedsDeviceSelection('保留原有绑定，再绑定「东门摄像头」'), true)
    assert.equal(isCurrentSceneEdit('请把当前场景改为白天', 'bim'), true)
    assert.equal(isCurrentSceneEdit('把当前 BIM 场景改为白天', 'bim'), true)
    assert.equal(isCurrentSceneEdit('在本 bim 页面上增加楼层按钮', 'bim'), true)
    assert.equal(isCurrentSceneEdit('把当前 BIM 场景改为白天', 'topology'), false)
    assert.equal(isCurrentSceneEdit('在当前拓扑图中高亮离线设备', 'topology'), true)
    for (const [q, mode] of [['把当前场景改为白天', 'video'], ['将当前时序图改成蓝色','bim'],
        ['怎么把当前场景改为白天？','bim'], ['当前场景有多少设备','topology'],
        ['不要把当前场景改为白天','bim'], ['把当前场景改为白天，然后查询设备','bim']])
        assert.equal(isCurrentSceneEdit(q, mode), false)
})

test('internal dispatch details stay out of user-facing errors',async()=>{
    const {assistantErrorMessage}=await import('../src/utils/assistantConversation.mjs')
    const message=assistantErrorMessage(Error('Handler dispatch failed; nested exception is java.lang.NoSuchMethodError: com.ruoyi.internal'))
    assert.match(message,/查询原记录/)
    assert.doesNotMatch(message,/java|ruoyi|Handler/)
})

test('offers model settings only for the dedicated server signal', async () => {
    for (const marker of [undefined, '/untrusted', 'model-settings']) {
        const chat = fixture(async () => {
            const error = new Error('model-settings')
            error.response = { status: 503, headers: {'x-vls-assistant-recovery':marker} }
            throw error
        })
        await chat.send('你能做什么？')
        assert.equal(Boolean(chat.turns.value[0].modelUnavailable), marker === 'model-settings')
    }
})
