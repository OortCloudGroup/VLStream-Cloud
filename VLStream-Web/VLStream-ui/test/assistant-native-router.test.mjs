import test from 'node:test'
import assert from 'node:assert/strict'
import { createNativeRouter, mayRememberNativeQuestion } from '../src/utils/assistantNativeRouter.mjs'

const ctx={current:()=>true}

test('records only the initial user question with no client result, identifiers from the business API or confirmations', async () => {
    const calls = []
    const start = '创建训练任务「夜巡」'
    const result = {data:{answer:'任务处理中', internalRecordId:'sensitive-business-id'}}
    const context = {...ctx, rememberQuestion: async (...args) => { calls.push(args) }}
    const router = createNativeRouter([{ id:'training', starts:q=>q===start, run:async()=>result }])
    const first = await router({conversationId:'thread',requestId:'one',question:start}, null, context)
    await router({conversationId:'thread',requestId:'two',question:'确认启动训练'},first.data,context)
    assert.deepEqual(calls, [['thread',start,'one',undefined]])
    for (const q of ['确认启动训练','第二个','查询模型 token=abc','从 https://example.org 导入数据','给设备设置密码 abc'])
        assert.equal(mayRememberNativeQuestion(q), false, q)
    const out = await router({conversationId:'thread',requestId:'three',question:start},null,
        {...ctx,rememberQuestion:async()=>{throw Error('offline')}})
    assert.equal(out.data.answer,result.data.answer)
})
function makeRouter() {
    const events=[]
    const domains=['dataset','video','billing','training'].map(id=>({
        id, starts:q=>q===id,
        run(body) {
            events.push([id,body.question,body.resume])
            return {data:{answer:'办理结果'}}
        },
    }))
    const dispatch=createNativeRouter(domains)
    return {events,send:async(question,lastResult,overrides)=>(await dispatch({question,conversationId:'mine',...overrides},lastResult,ctx))?.data}
}
test('a confirmation is consumed by the domain of the immediately displayed local reply',async()=>{
    const {events,send}=makeRouter()
    const dataset=await send('dataset')
    const video=await send('video',dataset)
    const billing=await send('billing',video)
    const training=await send('training',billing)
    await send('确认执行',training)
    assert.deepEqual(events.at(-1),['training','确认执行',true])
    assert.equal(await send('确认执行',dataset),undefined)
})
test('unrelated queries, backend clarification IDs and new identities cannot reactivate local writes',async()=>{
    const {events,send}=makeRouter()
    let prior=await send('billing')
    assert.equal(await send('认领工单 17',prior),undefined)
    assert.equal(await send('确认执行',prior),undefined)
    prior=await send('video')
    assert.equal(await send('确认执行',prior,{clarificationId:'incident-resolution'}),undefined)
    prior=await send('dataset')
    assert.equal(await send('确认执行',prior,{conversationId:'new-account'}),undefined)
    assert.equal(events.length,3)
})
