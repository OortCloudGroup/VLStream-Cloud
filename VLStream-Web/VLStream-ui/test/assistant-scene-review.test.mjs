import test from 'node:test'
import assert from 'node:assert/strict'
import {createSceneReview, startsSceneReview} from '../src/utils/assistantSceneReview.mjs'

const getReviewOptions=async()=>({code:200,data:[
    {id:'222',systemProvider:true,available:true,modelName:'glm-test'},
    {id:'-1',systemProvider:true,available:true,modelName:'qwen-test',visionProvider:true}
]})
function setup() {
    const rows=Array.from({length:12},(_,i)=>({id:'s'+i,name:i<2?'夜巡':'场景'+i}))
    const env={enabled:false,current:true,allowed:true,owner:true,persist:true,writes:[]}
    const ctx={identity:{tenant:'a'},identityCurrent:()=>env.owner,current:()=>env.current,allowed:()=>env.allowed}
    const api={getReviewOptions,cloudAi:{list:async(_,p)=>{const all=rows.filter(r=>r.name.includes(p.search));return {total:all.length,records:all.slice((p.page-1)*p.size,p.page*p.size)}},
        get:async(_,id)=>rows.find(r=>r.id===id)},getReviewScope:async()=>({code:200,data:env.enabled}),
        setReviewScope:async(...args)=>{env.writes.push(args);if(env.persist) env.enabled=args[2];return {code:200,data:args[2]}}}
    const run=createSceneReview(async()=>api)
    const ask=async(question,conversationId='one')=>(await run({question,conversationId,resume:true,visionProvider:env.vision},ctx))?.data.answer
    return {rows,env,ask,ctx}
}
test('review resolves duplicate scene names with stable displayed ids and reads back confirmed state',async()=>{
    const {ask,rows,env,ctx}=setup()
    assert.match(await ask('开启场景「夜巡」的自动复核'),/1\. 夜巡 · #s0[^]*2\. 夜巡 · #s1/)
    rows.reverse()
    assert.match(await ask('选第二个'),/#s1[^]*费用/)
    assert.equal(env.writes.length,0)
    assert.match(await ask('确认执行'),/#s1 的自动复核已开启/)
    assert.deepEqual(env.writes,[['SCENE','s1',true,ctx.identity,'222']])
    assert.equal(await ask('确认执行'),undefined)
})
test('paging, empty results, cancellation and mismatched readback never imply success',async()=>{
    const {ask,env}=setup()
    assert.match(await ask('查询场景「不存在」的自动复核'),/未查到/)
    await ask('查询场景自动复核')
    assert.match(await ask('下一页'),/第 2 页[^]*#s10/)
    assert.match(await ask('第一个'),/#s10 的自动复核已关闭/)
    await ask('开启场景#s1的自动复核')
    assert.match(await ask('取消'),/已取消/)
    assert.equal(env.writes.length,0)
    env.persist=false
    await ask('开启场景#s1的自动复核')
    await assert.rejects(()=>ask('确认执行'),/未核实/)
})
test('stale name, expired account, lost permission or other conversation cannot confirm',async()=>{
    const {ask,env,rows}=setup()
    const cmd='开启场景#s0的自动复核'
    await ask(cmd);rows[0].name='新名称'
    assert.match(await ask('确认执行'),/已变化/)
    await ask(cmd);assert.equal(await ask('确认执行','other'),undefined)
    await ask(cmd);env.owner=false;await assert.rejects(()=>ask('确认执行'),/权限/)
    env.owner=true;await ask(cmd);env.allowed=false;await assert.rejects(()=>ask('确认执行'),/权限/)
    assert.deepEqual(env.writes,[])
    assert.equal(startsSceneReview('开启场景自动复核？'),false)
})

test('device category selection preserves type, displayed tree path and ordinal when duplicate names reorder',async()=>{
    const rows=[{id:'1',categoryName:'东区',children:[{id:'2',categoryName:'门岗'}]},
        {id:'3',categoryName:'西区',children:[{id:'4',categoryName:'门岗'}]}]
    const writes=[],ctx={current:()=>true,identityCurrent:()=>true,allowed:p=>p!=='/scene-governance',identity:{}}
    let enabled=false
    const run=createSceneReview(async()=>({
        getReviewOptions,
        getClassificationTree:async(type,protocol)=>{assert.equal(type,'GROUP');assert.equal(protocol,'VLSTREAM');return {data:{tree:rows}}},
        getReviewScope:async(type,id)=>{assert.equal(type,'GROUP');assert.equal(id,'4');return {code:200,data:enabled}},
        setReviewScope:async(...args)=>{writes.push(args);enabled=args[2];return {code:200,data:enabled}}
    }))
    const ask=async(question)=>(await run({question,conversationId:'test',resume:true},ctx)).data.answer
    assert.match(await ask('开启设备分类「门岗」的自动复核'),/区域.*分组.*标签/)
    assert.match(await ask('分组'),/东区 \/ 门岗[^]*西区 \/ 门岗/)
    rows.reverse()
    assert.match(await ask('选第二个'),/西区 \/ 门岗[^]*子节点[^]*费用/)
    assert.equal(writes.length,0)
    assert.match(await ask('确认执行'),/已开启/)
    assert.deepEqual(writes,[['GROUP','4',true,ctx.identity,'222']])
    assert.match(await ask('把「西区 / 门岗」分组的自动复核关闭'),/确认执行/)
    rows[0].categoryName='南区'
    assert.match(await ask('确认执行'),/已变化/)
    assert.equal(writes.length,1)
    assert.match(await ask('南区 / 门岗分组的自动复核现在开着吗？'),/已开启/)
    assert.equal(writes.length,1)
})
test('a scene permission alone cannot read device category review and a question cannot toggle it',async()=>{
    const run=createSceneReview(async()=>assert.fail('must not request a category'))
    await assert.rejects(()=>run({question:'查询标签自动复核'},{
        current:()=>true,identityCurrent:()=>true,allowed:p=>p!=='/vlstream/device'}),/设备管理/)
    assert.equal(startsSceneReview('把东门区域的自动复核打开？'),false)
})

test('scene run queries use task-status permission and the displayed run identity across pages, reordering and detail reads',async()=>{
    let order=Array.from({length:7},(_,i)=>({id:'r'+i,scene_id:'s',state:i?'FAILED':'COMPLETED',snapshot:{taskName:'巡检'+i}}))
    const ctx={identityCurrent:()=>true,current:()=>true,allowed:p=>p!=='/llm-review-tasks'}
    const run=createSceneReview(async()=>({cloudAi:{
        get:async(type,id)=>type==='scenes'?{id:'s',name:'测试'}:order.find(r=>r.id===id),
        list:async(type,p)=>{assert.equal(type,'runs');assert.equal(p.sceneId,'s');return {total:order.length,records:order.slice((p.page-1)*p.size,p.page*p.size)}}
    }}))
    const ask=async(question)=>(await run({question,conversationId:'test',resume:true},ctx))?.data.answer
    await assert.rejects(()=>run({question:'查询场景#s的运行记录'}, {...ctx,allowed:p=>p!=='/task-status'}),/任务状态/)
    assert.match(await ask('查询场景#s的运行记录'),/共 7 条[^]*正常结束[^]*下一页/)
    assert.match(await ask('下一页'),/第 2 页[^]*#r5/)
    order.reverse()
    assert.match(await ask('查看第一条详情'),/#r5[^]*没有已报告/)
    order.find(r=>r.id==='r5').scene_id='wrong'
    assert.match(await ask('第一条详情'),/无法核对/)
    order=[]
    assert.match(await ask('场景#s最近跑过吗，结果怎样？'),/没有运行记录/)
})

test('run event pages use the original run, enforce analysis permission and bind an ordinal to a stable visible event',async()=>{
    const {createNativeRouter}=await import('../src/utils/assistantNativeRouter.mjs')
    const {continuesSceneRun}=await import('../src/utils/assistantSceneReview.mjs')
    let last,analysis=true,listCalls=0
    let events=Array.from({length:7},(_,i)=>({eventId:String(901+i),run_id:'run',scene_id:'s',event_type:'告警',
        event_status:'processing',media_state:'PARTIAL',media:{video:'private-url'},detail:{cameraName:'门岗'}}))
    const api={cloudAi:{
        get:async(type,id)=>type==='scenes'?{id:'s',name:'园区'}:type==='runs'?{id,scene_id:'s'}:events.find(r=>r.eventId===id),
        list:async(type,p)=>{if(type==='runs')return {total:1,records:[{id:'run',scene_id:'s'}]}
            listCalls++;assert.equal(p.runId,'run');assert.equal(p.sceneId,'s')
            return {total:events.length,records:events.slice((p.page-1)*p.size,p.page*p.size)}}
    }}
    const run=createNativeRouter([{id:'scene-review',starts:startsSceneReview,continues:continuesSceneRun,run:createSceneReview(async()=>api)}])
    const ask=async(question,conversationId='one')=>(last=(await run({question,conversationId},last,
        {allowed:p=>p!=='/intelligent-analysis-request'||analysis,identityCurrent:()=>true,current:()=>true}))?.data)?.answer
    assert.match(await ask('这次运行有多少告警？'),/先查询指定场景/)
    await ask('查询场景#s的运行记录')
    assert.match(await ask('这次运行有多少告警？'),/先查看列表/)
    await ask('第一条运行详情')
    assert.match(await ask('查看这次运行的事件'),/共 7 条/)
    assert.match(await ask('下一页'),/#906/)
    events.reverse()
    assert.match(await ask('查看第一条详情'),/事件 #906[^]*部分片段/)
    events.find(r=>r.eventId==='906').run_id='unrelated'
    await assert.rejects(()=>ask('查看第一条事件详情'),/无法核对/)
    assert.match(await ask('这次运行有多少告警？','other'),/先查询指定场景/)
    await ask('查询场景#s的运行记录');await ask('第一条运行详情');analysis=false
    await assert.rejects(()=>ask('这次运行有多少告警？'),/没有智能分析/)
    assert.equal(listCalls,2)
})

test('opening an incident rechecks event ownership and the event-management menu, retains exact identifiers and performs no write',async()=>{
    const {readRunEvents}=await import('../src/utils/assistantRunEvents.mjs')
    const id='2118662102334976000', f={selectedRun:'run',id:'scene',eventPage:1,eventIds:[id]}
    let event={eventId:id,run_id:'run',scene_id:'scene'},allow=true
    const routes=[], api={cloudAi:{get:async(type,key)=>{assert.deepEqual([type,key],['events',id]);return event}}}
    const ask=q=>readRunEvents(f,q,api,()=>{},p=>p!=='/event-management'||allow,async r=>routes.push(r))
    assert.match((await ask('去处理这条告警')).data.answer,/请先查询/)
    assert.equal((await ask('第一条事件详情')).data.feedbackEvent,id)
    allow=false
    assert.match((await ask('去处理这条告警')).data.answer,/没有事件管理/)
    allow=true
    assert.equal((await ask('去处理这条告警')).data.feedbackEvent,id)
    assert.deepEqual(routes,[{path:'/event-management',query:{eventId:id,from:'cloud-ai'}}])
    event={...event,run_id:'other'}
    await assert.rejects(()=>ask('去处置第一条告警'),/无法核对/)
    assert.equal(routes.length,1)
})

test('next scene schedule scans every page, excludes disabled and manual tasks, and separates overdue windows from future execution',async()=>{
    const {readScenePlans}=await import('../src/utils/assistantScenePlans.mjs')
    const now=Date.UTC(2026,11,3,0)
    const rows=Array.from({length:100},(_,i)=>({id:'t'+i,name:'旧任务',scene_id:'s',enabled:false,schedule:{kind:'MANUAL'}}))
    const add=(name,enabled,time)=>rows.push({id:name,name,scene_id:'s',enabled,next_start:time,schedule:{kind:'DAILY',startTime:'08:00',endTime:'09:00'}})
    add('停用',false,now+1000);add('到期但未更新',true,now-1000);add('晚班',true,now+7200000);add('早班',true,now+3600000)
    const pages=[]
    const api={list:async(type,{page,size,sceneId})=>{assert.equal(type,'tasks');assert.equal(sceneId,'s');pages.push(page);return {total:rows.length,records:rows.slice((page-1)*size,page*size)}}}
    const read=enabled=>readScenePlans(api,'s',{name:'巡检',enabled},()=>{},now)
    assert.match(await read(true),/手工 100 个、定时 4 个（启用 3 个）[^]*09:00:00，对应「早班」[^]*1 个启用计划的登记时间已到/)
    assert.deepEqual(pages,[1,2])
    assert.match(await read(false),/场景已停用/)
    rows.at(-1).scene_id='other'
    await assert.rejects(()=>read(true),/未能核对/)
})
test('asking about the just listed scene schedule binds its original id and requires task configuration access',async()=>{
    const {createNativeRouter}=await import('../src/utils/assistantNativeRouter.mjs')
    const {continuesSceneRun}=await import('../src/utils/assistantSceneReview.mjs')
    let last,permitted=true
    const gets=[]
    const run=createNativeRouter([{id:'scene-review',starts:startsSceneReview,continues:continuesSceneRun,
        run:createSceneReview(async()=>({cloudAi:{
            get:async(_,id)=>({id,name:'夜巡',enabled:true}),
            list:async(type,p)=>{gets.push([type,p.sceneId]);return type==='runs'?{total:1,records:[{id:'r',scene_id:'s'}]}:{total:0,records:[]}}
        }}))}])
    const ask=async(question)=>(last=(await run({question,conversationId:'one'},last,{current:()=>true,identityCurrent:()=>true,
        allowed:path=>path!=='/algorithm-task'||permitted}))?.data)?.answer
    await ask('查询场景#s的运行记录')
    assert.match(await ask('这个场景下次什么时候跑？'),/夜巡.*没有任务配置/)
    assert.deepEqual(gets,[['runs','s'],['tasks','s']])
    permitted=false
    await assert.rejects(()=>ask('场景#s的巡检计划'),/任务配置权限/)
})

test('one-off patrol requires a future Beijing window, explicit approval, unchanged scene and a readback by saved ID',async()=>{
    const {createScenePlan}=await import('../src/utils/assistantScenePlans.mjs')
    const now=Date.parse('2030-02-27T20:00:00Z'),scene={name:'门岗',enabled:true,revision:1}
    const writes=[]
    const api={save:async(t,id,b)=>{writes.push(b);return {id:'new'}},get:async(t,id)=>{
        const b=writes.at(-1);return {...b,id,scene_id:b.sceneId,next_start:Date.parse(b.schedule.onceStart+'+08:00')}
    }}
    const call=(f,text)=>createScenePlan(f,scene,text,api,()=>{},x=>x,x=>x,now)
    const f={id:'s'}
    assert.match(await call(f,''),/名称/)
    assert.match(await call(f,'晨检'),/北京时间窗口/)
    assert.match(await call(f,'2030-02-30 09:00 至 09:05'),/北京时间窗口/)
    assert.match(await call(f,'明天上午9点至上午9点半'),/2030-03-01 09:00:00 至 2030-03-01 09:30:00/)
    assert.equal(writes.length,0)
    assert.match(await call(f,'确认执行'),/保存并回读/)
    assert.equal(writes[0].schedule.kind,'ONCE')
    const stale={id:'s',taskName:'换班'}
    await call(stale,'');await call(stale,'2030-03-01 23:00 至 2030-03-02 01:00')
    scene.revision=2
    assert.match(await call(stale,'确认执行'),/场景配置已变化/)
    assert.equal(writes.length,1)
})

test('weekly patrol previews week range, overnight end and expiry, then verifies persisted weekdays even when reordered',async()=>{
    const {createPlanRequest,createScenePlan}=await import('../src/utils/assistantScenePlans.mjs')
    const f={...createPlanRequest('为场景「门岗」创建每周巡检计划「夜巡」'),id:'scene'}
    const now=Date.parse('2026-12-03T12:00:00+08:00'), writes=[]
    const api={save:async(t,id,b)=>{writes.push(b);return {id:'w'}},get:async()=>({id:'w',name:'夜巡',scene_id:'scene',enabled:1,
        schedule:{...f.window,weekdays:[3,2,1]},next_start:Date.parse('2027-01-04T22:00:00+08:00')})}
    const ask=q=>createScenePlan(f,{enabled:true,name:'门岗',revision:3},q,api,()=>{},x=>x,x=>x,now)
    assert.match(await ask(''),/每周哪几天/)
    assert.match(await ask('周一至周三'),/起止时刻/)
    assert.match(await ask('22:00 至 22:00'),/起止时刻/)
    assert.match(await ask('22:00 至 次日06:00'),/有效期/)
    assert.match(await ask('2027-01-01 至 2027-01-02'),/包含可执行窗口/)
    assert.match(await ask('2027-01-01 至 2027-01-31'),/每周一、二、三[^]*次日[^]*确认执行/)
    assert.equal(writes.length,0)
    assert.match(await ask('确认执行'),/2027\/01\/04 22:00:00/)
    assert.equal(writes.length,1)
})
test('daily patrol makes an already-open overnight window explicit and rejects a confirmation across its end',async()=>{
    const {createPlanRequest,createScenePlan}=await import('../src/utils/assistantScenePlans.mjs')
    const f={...createPlanRequest('创建每日巡检任务「夜班」'),id:'s'}
    let now=Date.parse('2027-01-02T05:59:00+08:00')
    const ask=q=>createScenePlan(f,{enabled:true,name:'门岗',revision:1},q,{},()=>{},x=>x,x=>x,now)
    await ask('');await ask('22:00 至 06:00')
    assert.match(await ask('2027-01-01 至 长期'),/长期[^]*可能立即调度/)
    now+=120000
    assert.match(await ask('确认执行'),/窗口已变化/)
})

test('rescheduling a weekly plan preserves its disabled flag, weekdays and dates, requires confirmation and rejects stale revisions',async()=>{
    const {createReschedule}=await import('../src/utils/assistantScenePlans.mjs')
    const schedule={kind:'WEEKLY',startTime:'22:00:00',endTime:'01:00:00',weekdays:[1,3],firstDate:'2099-01-01',lastDate:'2099-02-01'}
    let row={id:'test',scene_id:'s',revision:4,enabled:false,name:'巡检A',schedule}
    const writes=[],api={get:async()=>row,list:async()=>({total:1,records:[row]}),save:async(type,id,b)=>{
        writes.push(b);assert.equal(id,'test')
        const start=new Date('2099-01-01T00:00:00Z')
        while(![1,3].includes(start.getUTCDay())) start.setUTCDate(start.getUTCDate()+1)
        row={...row,schedule:b.schedule,revision:b.revision+1,next_start:Date.parse(start.toISOString().slice(0,10)+'T21:00:00+08:00')}
        return row
    }}
    const handler=createReschedule(async()=>api)
    const ask=async question=>(await handler({question,conversationId:'one',resume:true},{identityCurrent:()=>true,current:()=>true,allowed:p=>p==='/algorithm-task'}))?.data.answer
    const q='把巡检计划「巡检A」改到21:00 至 02:00'
    assert.match(await ask(q),/原规则[^]*新规则[^]*21:00:00[^]*保持停用/)
    row={...row,revision:5}
    assert.match(await ask('确认执行'),/配置已变化/)
    assert.equal(writes.length,0)
    await ask(q);assert.match(await ask('确认执行'),/仍为停用/)
    assert.deepEqual(writes,[{name:'巡检A',sceneId:'s',revision:5,enabled:false,schedule:{...schedule,startTime:'21:00:00',endTime:'02:00:00'}}])
    assert.equal(await ask('确认执行'),undefined)
})

function patrolFixture(){
    const scene={id:'s',name:'夜巡',enabled:true,revision:1}, run={id:'r',task_id:'t',scene_id:'s',state:'QUEUED'}
    const env={submits:0,stops:0,offline:true,sceneReads:0,allow:true}
    const review=createSceneReview(async()=>({cloudAi:{
        list:async(type)=>{if(type==='scenes')return {records:[scene],total:1}; if(env.offline)throw Error();return {records:[{...run,task_id:'other'},run]}},
        get:async(type)=>{if(type==='scenes'){env.sceneReads++;return scene}return run},
        save:async(type,id,v)=>{env.submits++;return {...v,scene_id:v.sceneId,id:'t'}},
        stop:async()=>{env.stops++;run.cancel_requested=1}
    }}))
    const ask=async(question)=>(await review({question,conversationId:'c',resume:true},{identityCurrent:()=>true,current:()=>true,allowed:()=>env.allow}))?.data.answer
    return {env,run,scene,ask}
}
test('manual patrol retains accepted task across read failures and polls its own run after a scene rename',async()=>{
    const {env,run,scene,ask}=patrolFixture()
    assert.match(await ask('立即运行场景「夜巡」巡检1分钟'),/名称/)
    assert.match(await ask('验收任务'),/确认执行/)
    assert.equal(env.submits,0)
    assert.match(await ask('确认执行'),/#t 已受理.*无需再次提交/)
    const reads=env.sceneReads
    env.offline=false;scene.name='重命名'
    assert.match(await ask('这次巡检的进度'),/#r.*排队中/)
    assert.match(await ask('停止这次巡检'),/#r.*确认执行/)
    assert.equal(env.stops,0)
    assert.match(await ask('确认执行'),/等待执行器确认/)
    assert.equal(env.stops,1)
    run.state='FAILED';run.message='准备失败'
    run.detail={cameras:[{name:'入口',receivedFrames:0,inferences:0}]}
    assert.match(await ask('这次巡检的结果'),/运行失败.*准备失败\n入口：接收帧数 0，检测次数 0/)
    assert.equal(env.sceneReads,reads)
    assert.equal(env.submits,1)
})
test('manual patrol rechecks scene revision and access before submission',async()=>{
    for(const revoke of [false,true]){
        const {env,scene,ask}=patrolFixture()
        await ask('立即运行场景「夜巡」巡检');await ask('专用任务')
        assert.match(await ask('2分钟'),/2 分钟/)
        if(revoke){env.allow=false;await assert.rejects(ask('确认执行'),/权限/)}
        else {scene.revision++;assert.match(await ask('确认执行'),/未提交/)}
        assert.equal(env.submits,0)
    }
})

test('after refresh the assistant asks which authorized run, binds the displayed id and requests a fresh stop confirmation',async()=>{
    const {createNativeRouter}=await import('../src/utils/assistantNativeRouter.mjs')
    const id='e8a4130a-6acc-4086-a119-5ebe8384dc8b', other='2592b85a-713c-46fe-b921-44c291866e68'
    const rows=[id,other].map((id,i)=>({id,scene_id:'s'+i,task_id:'t'+i,state:'RUNNING',snapshot:{taskName:'同名'}}))
    let stops=[],last,allowed=true
    const dispatch=createNativeRouter([{id:'scene-review',starts:startsSceneReview,continues:(await import('../src/utils/assistantSceneReview.mjs')).continuesSceneRun,run:createSceneReview(async()=>({cloudAi:{
        list:async()=>({total:rows.length,records:rows}),get:async(_,id)=>rows.find(r=>r.id===id),
        stop:async id=>{stops.push(id);rows.find(r=>r.id===id).cancel_requested=1}
    }}))}])
    const ask=async(question,conversationId='c')=>{
        const response=await dispatch({question,conversationId},last,{current:()=>true,identityCurrent:()=>true,allowed:path=>allowed&&path==='/task-status'})
        last=response?.data;return last?.answer
    }
    assert.match(await ask('停止这次巡检'),/请选择要停止的运行/)
    assert.deepEqual(stops,[])
    rows.reverse()
    assert.match(await ask('选第一个'),new RegExp('将停止本次运行 #'+id))
    assert.equal(await ask('确认执行','different'),undefined)
    assert.deepEqual(stops,[])
    assert.match(await ask('停止巡检#'+other),new RegExp('将停止本次运行 #'+other))
    assert.match(await ask('确认执行'),/等待执行器确认/)
    assert.deepEqual(stops,[other])
    allowed=false
    await assert.rejects(ask('查看巡检#'+id+'进度'),/权限/)
})

test('patrol receipt continues directly to actual run events and checks analysis access again',async()=>{
    const {createNativeRouter}=await import('../src/utils/assistantNativeRouter.mjs')
    const id='e8a4130a-6acc-4086-a119-5ebe8384dc8b'
    let analysis=true,last,reads=0
    const dispatch=createNativeRouter([{id:'scene-review',starts:startsSceneReview,continues:(await import('../src/utils/assistantSceneReview.mjs')).continuesSceneRun,run:createSceneReview(async()=>({cloudAi:{
        get:async()=>({id,task_id:'t',scene_id:'s',state:'CANCELLED'}),
        list:async(type,params)=>{assert.equal(type,'events');assert.deepEqual(params,{sceneId:'s',runId:id,page:1,size:5});reads++;return {total:0,records:[]}}
    }}))}])
    const ask=async question=>{const response=await dispatch({question,conversationId:'c'},last,{current:()=>true,identityCurrent:()=>true,allowed:p=>p==='/task-status'||(analysis&&p==='/intelligent-analysis-request')});last=response?.data;return last?.answer}
    assert.match(await ask('查看巡检#'+id),/已停止/)
    assert.match(await ask('这次巡检有多少告警'),/正式事件共 0 条/)
    assert.match(await ask('这次巡检的进度'),/已停止/)
    analysis=false
    await assert.rejects(ask('查看这次运行的事件'),/智能分析页面权限/)
    assert.equal(reads,1)
})
test('rescheduling binds a page-local ordinal to the displayed revision, without unauthorized scene lookups',async()=>{
    const {createReschedule}=await import('../src/utils/assistantScenePlans.mjs')
    const rows=Array.from({length:10},(_,i)=>({id:'task-'+i,name:'夜巡',scene_id:'s',revision:2,enabled:false,
        schedule:{kind:'DAILY',startTime:'13:00:00',endTime:'13:20:00',firstDate:'2099-01-01'}}))
    let reads=0
    const handler=createReschedule(async()=>({list:async()=>({records:rows,total:rows.length}),
        get:async(type,id)=>{assert.equal(type,'tasks');assert.equal(id,'task-9');reads++;return {...rows[9],revision:3}},
        save:()=>assert.fail('a stale selection must not write')}))
    const ask=async question=>(await handler({question,resume:true,conversationId:'a'},{identityCurrent:()=>true,current:()=>true,allowed:p=>p==='/algorithm-task'})).data.answer
    assert.match(await ask('把巡检计划「夜巡」改到14:00 至 14:10'),/下一页/)
    assert.match(await ask('下一页'),/上一页/)
    assert.match(await ask('第三个'),/本页的序号/)
    assert.match(await ask('选第二个'),/所选计划已变化/)
    assert.equal(reads,1)
})
test('patrol enablement is bound to permission, revision and explicit confirmation',async()=>{
    const {createReschedule,startsReschedule}=await import('../src/utils/assistantScenePlans.mjs')
    assert.equal(startsReschedule('不要停用巡检计划「门岗」'),false)
    assert.equal(startsReschedule('是否应该停用巡检计划「门岗」？'),false)
    let allow=true,calls=0
    const row={id:'one',name:'门岗',scene_id:'s',enabled:true,revision:1,schedule:{kind:'DAILY',startTime:'09:00:00',endTime:'10:00:00'}}
    const run=createReschedule(async()=>({get:async()=>row,list:async()=>({total:1,records:[row]}),
        setPlanEnabled:async(id,on,rev)=>{assert.deepEqual([id,on,rev],['one',false,1]);row.enabled=on;row.revision++;calls++}}))
    const ask=async question=>(await run({question,resume:true,conversationId:'c'},{identityCurrent:()=>true,current:()=>true,allowed:()=>allow})).data.answer
    assert.match(await ask('停用巡检计划'),/名称/)
    assert.match(await ask('门岗'),/确认执行/)
    allow=false;await assert.rejects(ask('确认执行'),/权限/);assert.equal(calls,0)
    allow=true;await ask('帮我把巡检计划「门岗」停用');assert.match(await ask('取消'),/取消/);assert.equal(calls,0)
    await ask('停用巡检计划「门岗」');assert.match(await ask('确认执行'),/已停用/);assert.equal(calls,1)
    assert.match(await ask('停用巡检计划「门岗」'),/无需修改/);assert.equal(calls,1)
})

test('changing to vision in a pending scene review asks again and selects the free model',async()=>{
    const {ask,env,ctx}=setup()
    assert.match(await ask('开启场景#s1的自动复核'),/费用/)
    env.vision=true
    assert.match(await ask('确认执行'),/免费/)
    assert.equal(env.writes.length,0)
    assert.match(await ask('确认执行'),/已开启/)
    assert.deepEqual(env.writes,[['SCENE','s1',true,ctx.identity,'-1']])
})
