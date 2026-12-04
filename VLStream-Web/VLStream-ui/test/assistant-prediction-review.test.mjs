import test from 'node:test'
import assert from 'node:assert/strict'
import { createNativeRouter } from '../src/utils/assistantNativeRouter.mjs'
import { startsAnnotationFlow } from '../src/utils/assistantAnnotationFlow.mjs'
import { createPredictionReview, startsPredictionList, continuesPredictionList } from '../src/utils/assistantPredictionReview.mjs'

const list = '查看大模型标注任务 #42 的待审候选'
function fixture() {
    const state = {round:'51', mode:'llm', phase:'REVIEW', kind:'object_detection', revision:'a'.repeat(64), boxes:[{labelId:'5',x:4,y:2,width:7,height:8}],
        identity:'user-a', permitted:'/llm-smart-annotation', review:'PENDING', calls:[], writes:[]}
    const rows = ['9007199254740999','9007199254740998'].map((id,index) => ({imageName:'图片'+index,
        candidate:{id,taskId:'42',roundId:'51',imageId:String(index+70),reviewState:'PENDING',llmReviewKind:index===0?'SPOT_CHECK':'PILOT'}}))
    const api = {
        async listSmartTasks(params) {state.calls.push(['tasks',params.mode]);return {total:2,records:[
            {id:'42',mode:state.mode,taskName:'夜巡',taskState:'REVIEW'}, {id:'43',mode:'model',taskName:'其他任务',taskState:'REVIEW'}]}},
        async getSmartTask() {return {task:{id:'42',mode:state.mode,taskState:state.phase,annotationType:state.kind},round:{id:state.round,taskId:'42'},labels:[{id:'5',name:'纸箱'}]}},
        async smartPredictions(id,query) {assert.equal(id,'42'); assert.equal(query.state,'PENDING'); return {records:rows,total:2}},
        async getSmartPrediction(task,id) {state.calls.push(['detail',task,id]); return {width:24,height:15,annotationType:state.kind,reviewRevision:state.revision,
            ...state.rows.find(r=>r.candidate.id===id),candidate:{...state.rows.find(r=>r.candidate.id===id).candidate,boxesJson:JSON.stringify(state.boxes),reviewState:state.review}}},
        async fetchSmartPredictionImage(task,id) {state.calls.push(['image',task,id]); return new Blob(['pixel'],{type:'image/png'})},
        async reviewSmartPrediction(task,id,body) {
            state.writes.push({task,id,body}); state.review = body.skip ? 'SKIPPED' : 'ACCEPTED'
            return true
        },
    }
    state.rows = rows
    const flow = createPredictionReview(async () => api, () => { state.expired = true })
    const native = createNativeRouter([{id:'annotation',starts:startsAnnotationFlow,run:()=>assert.fail('wrong handler')},
        {id:'video',starts:q=>q==='预览检测框平移',run:()=>assert.fail('box move entered a device preview')},
        {id:'predictions',starts:startsPredictionList,continues:continuesPredictionList,run:flow.run}])
    const context = () => {
        const owner = state.identity
        return {allowed:path=>path===state.permitted,current:()=>true,identityCurrent:()=>state.identity===owner}
    }
    let last
    async function send(question,extra={}) {
        const response = await native({question,conversationId:'chat',...extra},last,context())
        last = response?.data
        return last
    }
    return {api,state,flow,send,preview:target=>flow.preview(target,context()),review:(target,decision)=>flow.review(target,decision,context())}
}
test('shows the pending list and binds ordinals to its displayed IDs even after server reorder',async()=>{
    const {send,preview,state,flow} = fixture()
    const first = await send(list)
    assert.match(first.answer,/1\. 图片0.*高分抽检/)
    assert.match(first.answer,/2\. 图片1.*试标/)
    state.rows.reverse()
    const selected = await send('查看第一个候选')
    assert.equal(selected.predictionPreview.id,'9007199254740999')
    const result = await preview(selected.predictionPreview)
    assert.match(result.review,/需人工复核/)
    assert.equal(result.blob.type,'image/png')
    assert.equal(result.labels[0].name,'纸箱')
    assert.equal((await send('查看候选号9007199254740998')).predictionPreview.image,'71')
    assert.match((await send('查看候选 #9007199254740997')).answer,/当前页/)
    flow.clear()
    await assert.rejects(preview(selected.predictionPreview),/失效/)
})
test('guides a request without a task ID through the authorized list and handles no pending candidates',async()=>{
    const {send,flow,api,state} = fixture()
    const offered = await send('查看大模型标注的待审候选')
    assert.match(offered.answer,/夜巡 #42/)
    assert.doesNotMatch(offered.answer,/其他任务/)
    assert.deepEqual(state.calls,[['tasks','llm']])
    assert.match((await send('#43')).answer,/当前页/)
    api.smartPredictions = async()=>({records:[],total:0})
    assert.match((await send('#42')).answer,/0 个待审候选/)
    assert.match((await send('#43')).answer,/当前页/)
    flow.clear()
})
test('revoked menu after task choice stops before querying candidate details or images',async()=>{
    const {send,state,flow,api} = fixture()
    state.mode='model';state.permitted='/smart-annotation'
    await send('查看智能标注待审候选')
    state.permitted='/llm-smart-annotation'
    api.getSmartTask = async()=>assert.fail('revoked task must not be read')
    await assert.rejects(send('#42'),/无权/)
    assert.deepEqual(state.calls,[['tasks','compute']])
    flow.clear()
})
test('refuses wrong menu, cross-account continuation, a changed round and a candidate reviewed during image load',async()=>{
    const {send,preview,flow,state,api} = fixture()
    state.permitted='/smart-annotation'
    await assert.rejects(send(list),/无权/)
    state.mode='active'
    assert.match((await send('查看智能标注任务 #42 的待审核候选')).answer,/当前任务共有 2/)
    const {predictionPreview} = await send('查看候选 #9007199254740999')
    state.identity='user-b'
    await assert.rejects(preview(predictionPreview),/失效/)
    state.identity='user-a';state.round='52'
    await assert.rejects(preview(predictionPreview),/轮次已变化/)
    assert.deepEqual(state.calls,[])
    state.round='51'
    api.fetchSmartPredictionImage = async()=>{state.review='ACCEPTED';return new Blob(['pixel'])}
    await assert.rejects(preview(predictionPreview),/已处理/)
    flow.clear()
})
test('preserves original image errors and checks snapshot identity again after asynchronous reads',async()=>{
    const {send,preview,flow,api,state} = fixture()
    await send(list)
    const {predictionPreview} = await send('第2个')
    api.fetchSmartPredictionImage = async()=>{throw Error('图片读取失败')}
    await assert.rejects(preview(predictionPreview),/图片读取失败/)
    api.fetchSmartPredictionImage = async()=>{state.identity='user-b';return new Blob(['pixel'])}
    await assert.rejects(preview(predictionPreview),/失效/)
    flow.clear()
})
test('expires old previews by time and retires the previous list when another is opened', async t => {
    const {send, preview, state, flow} = fixture()
    await send(list)
    const {predictionPreview} = await send('查看第一个候选')
    t.mock.method(Date, 'now', () => predictionPreview.expires)
    await assert.rejects(preview(predictionPreview), /失效/)
    assert.deepEqual(state.calls, [])
    await send(list)
    assert.equal(state.expired, true)
    await assert.rejects(preview(predictionPreview), /失效/)
    flow.clear()
})

async function viewFirst(f) {
    await f.send(list)
    const {predictionPreview} = await f.send('查看第一个候选')
    const preview = await f.preview(predictionPreview)
    preview.markViewed()
    return predictionPreview
}

test('spoken relabel requires a visible detection, a unique label and explicit save, and verifies the receipt',async()=>{
    const f=fixture()
    const origTask=f.api.getSmartTask
    f.api.getSmartTask=async()=>({...await origTask(),labels:[{id:'5',name:'纸箱'},{id:'6',name:'箱包'}]})
    const origSave=f.api.reviewSmartPrediction
    f.api.reviewSmartPrediction=async(...args)=>{const ok=await origSave(...args);f.state.boxes=args[2].boxes;return ok}
    await viewFirst(f)
    assert.match((await f.send('把第二个目标改成箱包')).answer,/没有找到/)
    assert.match((await f.send('把第一个目标改成木箱')).answer,/已有类别/)
    assert.match((await f.send('把第一个目标改成箱包')).answer,/纸箱.*箱包/)
    await f.send('取消类别修改')
    assert.match((await f.send('确认保存类别修改')).answer,/没有待保存/)
    await f.send('第一个框改为「箱包」')
    assert.equal(f.state.writes.length,0)
    assert.match((await f.send('确认这张的标注')).answer,/尚未保存/)
    assert.match((await f.send('确认保存类别修改')).answer,/已核对每个目标/)
    assert.deepEqual(f.state.writes[0].body,{skip:false,expectedRevision:f.state.revision,boxes:[{labelId:'6',x:4,y:2,width:7,height:8}]})
    f.flow.clear()
})

test('moving a viewed detection requires an in-bounds preview and matching confirmation',async()=>{
    const f=fixture(), save=f.api.reviewSmartPrediction
    f.api.reviewSmartPrediction=async(...args)=>{const result=await save(...args);f.state.boxes=args[2].boxes;return result}
    await viewFirst(f)
    const move=dx=>f.send('预览检测框平移',{boxMove:{index:1,dx,dy:0}})
    assert.match((await move(-5)).answer,/超出原图/)
    assert.match((await move(5)).answer,/从 \(4, 2\) 移到 \(9, 2\)/)
    assert.match((await f.send('确认这张的标注')).answer,/尚未保存的位置/)
    await f.send('取消位置修改')
    assert.match((await f.send('确认保存位置修改')).answer,/没有待保存/)
    assert.equal(f.state.writes.length,0)
    await move(5)
    assert.match((await f.send('确认保存位置修改')).answer,/已核对/)
    assert.deepEqual(f.state.writes[0].body.boxes,[{labelId:'5',x:9,y:2,width:7,height:8}])
    f.flow.clear()
})

test('spoken edits never save a stale preview or report success when the service kept the old labels',async()=>{
    for (const changed of [true,false]) {
        const f=fixture(),get=f.api.getSmartTask
        f.api.getSmartTask=async()=>({...await get(),labels:[{id:'5',name:'纸箱'},{id:'6',name:'箱包'}]})
        await viewFirst(f)
        await f.send('把第一个目标改成箱包')
        if (changed) f.state.revision='b'.repeat(64)
        await assert.rejects(f.send('确认保存类别修改'),changed?/已变化/:/回读的类别或检测框/)
        assert.equal(f.state.writes.length,changed?0:1)
        f.flow.clear()
    }
})

test('requires a displayed candidate and an explicit single-image decision, then checks the saved state', async () => {
    const f = fixture()
    await f.send(list)
    assert.match((await f.send('确认这张的标注')).answer, /先列出/)
    const {predictionPreview} = await f.send('查看第一个候选')
    const preview = await f.preview(predictionPreview)
    assert.match((await f.send('确认这张的标注')).answer, /先列出/)
    preview.markViewed()
    for (const ambiguous of ['确认', '这张有问题', '不要跳过这张', '确认这张的标注吗？']) {
        assert.match((await f.send(ambiguous)).answer, /请明确/)
    }
    assert.equal(f.state.writes.length, 0)
    assert.match((await f.send('请帮我确认这张的标注')).answer, /正式标注已保存/)
    assert.deepEqual(f.state.writes, [{task:'42',id:predictionPreview.id,body:{skip:false, boxes:f.state.boxes, expectedRevision:f.state.revision}}])
    assert.match((await f.send('跳过这张')).answer, /先列出/)
    assert.equal(f.state.writes.length, 1)
    f.flow.clear()
})

test('submits only the editor changes or an explicit skip and never reuses a previous selection', async () => {
    const f = fixture()
    const target = await viewFirst(f)
    const {predictionPreview} = await f.send('查看第一个候选')
    const reopened = await f.preview(predictionPreview)
    reopened.markViewed()
    await assert.rejects(f.review(target, {skip:true}), /先列出/)
    const boxes = [{...f.state.boxes[0], width:9}]
    assert.match(await f.review(predictionPreview, {skip:false,boxes}), /正式标注已保存/)
    assert.deepEqual(f.state.writes[0].body.boxes, boxes)
    f.state.review = 'PENDING'
    await viewFirst(f)
    assert.match((await f.send('跳过这张')).answer, /图片已跳过/)
    assert.deepEqual(f.state.writes.at(-1).body, {skip:true, boxes:[], expectedRevision:f.state.revision})
    f.flow.clear()
})

test('passes edited classification and pixel-mask regions through the original review API', async () => {
    for (const kind of ['image_classification','instance_segmentation','semantic_segmentation']) {
        const f = fixture()
        f.state.kind = kind
        const maskData = 'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII='
        const boxes = kind === 'image_classification' ? [{labelId:'5',confidence:null}]
            : [{labelId:'5',x:2,y:3,width:1,height:1,maskData}]
        const target = await viewFirst(f)
        assert.match(await f.review(target, {skip:false,boxes}), /正式标注已保存/)
        assert.deepEqual(f.state.writes[0].body.boxes, boxes)
        f.flow.clear()
    }
})

test('requires a correction before adopting an incomplete semantic mask but allows explicit skip', async () => {
    const f = fixture()
    f.state.kind = 'semantic_segmentation'
    await f.send(list)
    const {predictionPreview} = await f.send('第一个候选')
    const view = await f.preview(predictionPreview)
    view.markViewed('请为剩余像素指定类别后再确认。')
    await assert.rejects(f.review(predictionPreview,{skip:false}), /剩余像素/)
    assert.deepEqual(f.state.writes, [])
    assert.match((await f.send('把当前候选先跳过吧')).answer, /图片已跳过/)
    f.flow.clear()
})

test('strict review rejects pilot, legacy, revised, concurrent, expired and unauthorized previews', async () => {
    for (const [change, afterView, failure] of [
        [{phase:'PILOT_REVIEW'},false,/试标预览，不会写入正式标注/], [{revision:undefined},false,/当前服务/],
        [{phase:'CONFIRMING'},true,/只允许查看/], [{revision:'b'.repeat(64)},true,/已变化/],
        [{review:'ACCEPTED'},true,/已变化/], [{round:'52'},true,/轮次已变化/],
        [{identity:'other'},true,/失效/], [{permitted:null},true,/无权/],
    ]) {
        const f = fixture()
        if (!afterView) Object.assign(f.state, change)
        const target = await viewFirst(f)
        if (afterView) Object.assign(f.state, change)
        await assert.rejects(f.review(target,{skip:true}), failure)
        assert.deepEqual(f.state.writes, [])
        f.flow.clear()
    }
})

test('does not double submit or claim success after ambiguous POST or contrary readback', async () => {
    for (const [outcome, failure] of [['lost', /未获确认/], ['different', /不一致/], ['readFailure', /无法回读/]]) {
        const f = fixture()
        const target = await viewFirst(f)
        let requests = 0
        f.api.reviewSmartPrediction = async () => {
            requests++
            if (outcome === 'lost') throw Error('连接中断')
            if (outcome === 'readFailure') f.api.getSmartPrediction = async () => { throw Error('无法连接') }
            f.state.review = 'ACCEPTED'
            return true
        }
        const first = f.review(target, {skip:true})
        await assert.rejects(f.review(target, {skip:true}), /已有提交/)
        await assert.rejects(first, failure)
        await assert.rejects(f.review(target, {skip:true}), /已有提交/)
        assert.equal(requests, 1)
        f.flow.clear()
    }
})

test('spot checks use the service filter and refuse a candidate returned outside that filter', async () => {
    const {send,state,api,flow,preview} = fixture()
    const question = '查看大模型标注任务 #42 的待抽检图片'
    api.smartPredictions = async (id, query) => {
        assert.deepEqual([id,query],['42',{state:'PENDING',page:1,reviewKind:'SPOT_CHECK'}])
        return {records:[state.rows[0]],total:1}
    }
    assert.match((await send(question)).answer,/1 张待抽检图片/)
    const target = (await send('打开第一张')).predictionPreview
    assert.equal(target.id,state.rows[0].candidate.id)
    state.rows[0].candidate.llmReviewKind = 'PILOT'
    await assert.rejects(preview(target))
    await assert.rejects(send(question),/归属或状态/)
    assert.equal(state.writes.length,0)
    flow.clear()
})
test('named pending-image lookup resolves authorized tasks and asks before opening a duplicate', async () => {
    const read=[], looked=[]
    const llm={id:'21',mode:'llm',taskName:'烟雾火焰'}, compute={id:'22',mode:'model',taskName:'烟雾火焰'}
    const api={async listSmartTasks({mode,taskName}) {assert.equal(taskName,'烟雾');looked.push(mode);return {records:[mode==='llm'?llm:compute],total:1}},
        async getSmartTask(id){read.push(id);return {task:id==='21'?llm:compute,round:{id:'31',taskId:id}}},
        async smartPredictions(){return {records:[],total:0}}}
    const f=createPredictionReview(async()=>api)
    const ctx={allowed:()=>true,current:()=>true,identityCurrent:()=>true}
    const body={conversationId:'chat',question:'查看大模型标注的待审候选',namedPredictionTask:'烟雾'}
    const choose=await f.run(body,ctx)
    assert.match(choose.data.answer,/多个标注任务/)
    assert.deepEqual(read,[])
    const second=await f.run({conversationId:'chat',question:'第二个',resume:true},ctx)
    assert.match(second.data.answer,/0 个待审候选/)
    assert.deepEqual(read,['22','22'])
    looked.length=0
    const only=await f.run(body,{...ctx,allowed:path=>path==='/llm-smart-annotation'})
    assert.match(only.data.answer,/0 个待审候选/)
    assert.deepEqual(looked,['llm'])
    f.clear()
})
