import test from 'node:test'
import assert from 'node:assert/strict'
import { followOrderProgress } from '../src/utils/assistantOrderProgress.mjs'

const previous = {workOrderRecordId:'2127964126431961089'}
const q = '这张工单到哪一步了？'
const linkedCtx = () => ({
    ...read([{activityType:'userTask',activityName:'现场核验',createTime:'2026-12-03',assigneeName:'王工'}]),
    single:()=>true,canReadIncident:()=>true,
    incident:async id=>({data:{id,work_order_status:1,work_order_data:{id:'wo-9',procInsId:'process-1'}}}),
    order:async id=>({data:{id,procInsId:'process-1',workorderNumber:'W9',eventNumber:'qa123'}}),
})
const read = nodes => ({
    current:() => true,
    order:async id => ({data:{id, procInsId:'process-1', workorderNumber:'WO-3'}}),
    history:async instance => {assert.equal(instance,'process-1'); return {data:nodes}},
})
test('follows the exact created order through the original detail and process history', async () => {
    const result = await followOrderProgress(q,previous,read([{activityType:'userTask',activityName:'现场核实',assigneeName:'王工',createTime:'2026-12-03'}]))
    assert.match(result.data.answer,/WO-3.*现场核实.*王工/)
    const ended = await followOrderProgress('处理完了吗',result.data,read([{activityType:'endEvent',endTime:'2026-12-03'}]))
    assert.match(ended.data.answer,/已记录结束节点/)
    assert.match((await followOrderProgress(q,previous,read([]))).data.answer,/未取得结束节点/)
})
test('stops on missing context, changed identity, unrelated questions, and mismatched order detail', async () => {
    assert.equal(await followOrderProgress(q,{},{}),null)
    assert.equal(await followOrderProgress('办到哪了然后签收',previous,{}),null)
    for (const override of [{current:()=>false},{order:async()=>({data:{id:'another'}})}]) {
        await assert.rejects(followOrderProgress(q,previous,{...read([]),...override,history:()=>assert.fail()}),/核对原工单/)
    }
})

test('asks for an event number, verifies both links and reloads them on a subsequent progress question',async()=>{
    const ctx=linkedCtx()
    const pending=await followOrderProgress('这条告警有没有关联工单？',null,ctx)
    assert.equal(pending.data.awaitingLinkedOrderEvent,true)
    const reply=await followOrderProgress('事件编号 qa123',pending.data,ctx)
    assert.match(reply.data.answer,/qa123.*W9.*现场核验.*王工/)
    assert.equal(reply.data.linkedOrderEvent,'qa123')
    assert.equal(await followOrderProgress('事件qa123转工单',null,ctx),null)
    ctx.incident=async id=>({data:{id,work_order_status:0}})
    assert.match((await followOrderProgress('谁在处理',reply.data,ctx)).data.answer,/没有关联/)
})

test('multi-tenant events, missing permissions, stale event data and mismatched workflow links cannot reveal history',async()=>{
    const ctx=linkedCtx(), ask=o=>followOrderProgress('查看事件 qa123 的关联工单进度',null,{...ctx,...o,history:()=>assert.fail()})
    assert.match((await ask({single:()=>false,incident:()=>assert.fail()})).data.answer,/外部处置/)
    assert.match((await ask({canReadIncident:()=>false,incident:()=>assert.fail()})).data.answer,/无法查看/)
    await assert.rejects(ask({incident:async()=>({data:{id:'other'}})}),/核对原事件/)
    await assert.rejects(ask({order:async()=>({data:{id:'wo-9',procInsId:'process-2',workorderNumber:'W9',eventNumber:'qa123'}})}),/核对原工单/)
    await assert.rejects(ask({order:async()=>({data:{id:'wo-9',procInsId:'process-1',workorderNumber:'W9',eventNumber:'other'}})}),/核对原工单/)
})

test('a completed parallel participant is not reported as the pending handler',async()=>{
    const ctx=read([{activityType:'userTask',activityName:'会签',createTime:'2026-12-03',endTime:'2026-12-03',
        assigneeInfoList:[{assigneeName:'甲',completeTime:'2026-12-03'},{assigneeName:'乙'}]}])
    const running=await followOrderProgress('谁在处理？',previous,ctx)
    assert.match(running.data.answer,/当前办理节点：会签（乙）/)
    assert.doesNotMatch(running.data.answer,/甲/)
    const past=await followOrderProgress('这张工单谁处理过？',running.data,ctx)
    assert.match(past.data.answer,/已结束的人工节点及登记办理人：会签（甲）。\n当前办理节点：会签（乙）/)
})

test('reads original feedback with clarification, paging, and a return to the same linked order', async()=>{
    const ctx={...linkedCtx(),canReadEvent:()=>true,feedback:async(id,page,size)=>{
        assert.equal(id,'qa123')
        assert.equal(size,5)
        return {data:{eventId:id,page,count:6,list:Array.from({length:page===1?5:1},(_,i)=>({
            id:'f'+(page*5+i),task_event_id:id,created_at:'2026-12-03',describe:'反馈'+(page*5+i)
        }))}}
    }}
    const pending=(await followOrderProgress('查一下这条告警的处置反馈',null,ctx)).data
    assert.ok(pending.awaitingFeedbackEvent)
    const first=(await followOrderProgress('qa123',pending,ctx)).data
    assert.match(first.answer,/共 6 条.*\n1\. .*反馈5/s)
    const second=(await followOrderProgress('下一页反馈',first,ctx)).data
    assert.match(second.answer,/6\. .*反馈10/)
    assert.match((await followOrderProgress('下一页反馈',second,ctx)).data.answer,/最后一页/)
    const order=(await followOrderProgress('这条告警有没有关联工单？',second,ctx)).data
    assert.match(order.answer,/qa123.*W9/)
    assert.ok((await followOrderProgress('这条告警有哪些处置反馈？',order,ctx)).data.feedbackEvent)
    assert.match((await followOrderProgress('看看它的反馈记录', {feedbackEvent:'qa123'},ctx)).data.answer,/qa123 共 6 条/)
    assert.equal(await followOrderProgress('处理意见是什么',null,ctx),null)
})

test('feedback is tenant and identity scoped and rejects stale pages and foreign rows', async()=>{
    const query='查看事件 qa123 的反馈记录', ctx={...linkedCtx(),canReadEvent:()=>true,
        feedback:async()=>({data:{eventId:'qa123',page:1,count:0,list:[]}})}
    assert.match((await followOrderProgress(query,null,ctx)).data.answer,/没有登记/)
    for (const guard of [{single:()=>false},{canReadEvent:()=>false}])
        assert.ok((await followOrderProgress(query,null,{...ctx,...guard,incident:()=>assert.fail()})).data.answer)
    for (const row of [{task_event_id:'other',id:'f1'},{task_event_id:'qa123'}])
        await assert.rejects(followOrderProgress(query,null,{...ctx,feedback:async()=>({data:{eventId:'qa123',page:1,count:1,list:[row]}})}),/核对/)
    await assert.rejects(followOrderProgress(query,null,{...ctx,feedback:async()=>({data:{eventId:'other',page:1,count:0,list:[]}})}),/核对/)
    let active=true
    await assert.rejects(followOrderProgress(query,null,{...ctx,current:()=>active,feedback:async()=>{active=false;return ctx.feedback()}}),/核对/)
    const stale=await followOrderProgress('下一页',{feedbackEvent:'qa123',feedbackPage:1,feedbackCount:8,feedbackSeen:[]},
        {...ctx,feedback:async()=>({data:{eventId:'qa123',page:2,count:5,list:[]}})})
    assert.match(stale.data.answer,/已变化/)
    assert.equal(await followOrderProgress('为告警 qa123 添加处置反馈',null,ctx),null)
})

test('transfer history reads a unique personal order and a matching instance comment; ordinary approval is not a transfer',async()=>{
    const {readTransferHistory}=await import('../src/utils/assistantOrderProgress.mjs')
    const row={id:'w-1',procInsId:'instance',workorderNumber:'W1',workorderStatus:'completed'}
    const ctx={single:()=>true,current:()=>true,scopes:['my','pending','completed'],list:async scope=>scope==='pending'?{total:0,rows:null}:{total:1,rows:[row]},
        order:async()=>({data:row}),history:async()=>({data:[{activityType:'userTask',commentList:[
            {type:'5',processInstanceId:'other',message:'wrong->foreign'},
            {type:'1',processInstanceId:'instance',message:'wrong->approval'},
            {type:'5',processInstanceId:'instance',fullMessage:'甲->乙: 已交接'}]},{activityType:'endEvent',endTime:'now'}]})}
    const out=await readTransferHistory('W1',ctx)
    assert.match(out.data.answer,/甲 转办给 乙.*已办结/)
    assert.doesNotMatch(out.data.answer,/foreign|approval|已交接/)
    assert.equal((await readTransferHistory('W2',{...ctx,order:()=>assert.fail()})).data.workOrderRecordId,undefined)
    assert.match((await readTransferHistory('W1',{...ctx,scopes:[],list:()=>assert.fail()})).data.answer,/没有可查询/)
    assert.match((await readTransferHistory('W1',{...ctx,single:()=>false,list:()=>assert.fail()})).data.answer,/外部流程/)
    await assert.rejects(readTransferHistory('W1',{...ctx,order:async()=>({data:{...row,procInsId:'other'}}),history:()=>assert.fail()}),/核对原工单/)
})
