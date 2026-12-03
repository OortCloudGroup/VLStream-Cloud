import test from 'node:test'
import assert from 'node:assert/strict'
import { createAssistantAnnotationFlow } from '../src/utils/assistantAnnotationFlow.mjs'
import { bulkAnnotationReceipt } from '../src/utils/assistantAnnotationReceipt.mjs'

function taskView(mode, state, roundId = '981', roundNumber = 1) {
    return {task:{id:'42',datasetId:'71',taskName:'抽检',taskState:state,mode,roundNumber,llmPrompt:'原要求'},
        round:{id:roundId,taskId:'42',roundNumber,predictedCount:4}, counts:{ACCEPTED:1,PENDING:3},
        canContinueLlm:true, roundActionGuards:true, maxRounds:4, pendingHard:0}
}

function fixture(extra = {}) {
    const writes = []
    const api = {
        listDataProjects: async () => ({total:1,records:[{id:'9007199254740999',annotationName:'夜巡'}]}),
        smartOptions: async () => ({labelCounts:[{count:3}],unlabeled:6,llmQualitySupported:true}),
        listSmartLlmProviders: async () => [{id:'17',name:'测试提供商'}], listSmartLlmModels: async () => ['vision'],
        createSmartTask: async input => { writes.push(input); return {id:'42'} },
        getSmartTask: async () => ({task:{id:'42',datasetId:'9007199254740999',taskName:writes.at(-1)?.taskName || '夜巡试标',
            sourceId:'17',modelName:'vision',taskState:'PILOT_REVIEW',mode:'llm',roundNumber:1}}),
        ...extra,
    }
    const run = createAssistantAnnotationFlow(async () => api)
    return {writes,send:(question, resume = true, allowed = true)=>run({question,conversationId:'test',resume},
        {allowed:()=>allowed,current:()=>true})}
}
test('batch confirmation binds the actual persisted round ID shown in the preview', async () => {
    let roundId = '9111111111111111001'
    const calls = []
    const {send} = fixture({
        getSmartTask:async()=>taskView('llm','REVIEW',roundId),
        confirmAllSmartPredictions:async (...ids) => { calls.push(ids) },
    })
    await send('批量确认大模型标注 #42')
    roundId = '9111111111111111002'
    assert.match((await send('确认执行')).data.answer,/同一轮/)
    assert.deepEqual(calls,[])
    await send('批量确认大模型标注 #42')
    await send('确认执行')
    assert.deepEqual(calls,[['42',roundId]])
})

test('revising the pilot instructions binds the old prompt and round and requires confirmation before calling the provider', async () => {
    const actions = []
    const view = taskView('llm','PILOT_REVIEW')
    const {send} = fixture({getSmartTask:async()=>view,rerunSmartLlmPilot:async(id,data) => {
        actions.push([id,data]); view.task.llmPrompt = data.prompt; view.task.taskState = 'QUEUED'
    }})
    assert.match((await send('重新试标 #42')).data.answer,/请说明/)
    assert.match((await send('只标清晰的面板')).data.answer,/原试标图片.*模型额度.*只标清晰的面板/)
    assert.equal(actions.length,0)
    assert.match((await send('确认执行')).data.answer,/QUEUED/)
    assert.deepEqual(actions,[['42',{expectedRoundId:'981',expectedPrompt:'原要求',prompt:'只标清晰的面板'}]])
    assert.equal(await send('确认执行'),null)
})

test('continuing a pilot requires the reviewed prompt, guarded service, matching mode and an available preview', async () => {
    let view = taskView('llm','PILOT_REVIEW')
    const operations = []
    const {send} = fixture({getSmartTask:async()=>view,continueSmartLlm:async(...args)=>operations.push(args)})
    await send('继续大模型标注任务 #42 的剩余图片')
    view.task.llmPrompt = '其他成员的新要求'
    assert.match((await send('确认执行')).data.answer,/已变化/)
    view.canContinueLlm = false
    assert.match((await send('继续大模型标注任务 #42 的剩余图片')).data.answer,/试标任务状态/)
    view.roundActionGuards = false
    assert.match((await send('重新试标大模型标注任务 #42')).data.answer,/不支持按预览轮次/)
    view = taskView('llm','PILOT_REVIEW')
    await send('继续大模型标注任务 #42 的剩余图片')
    await send('确认执行')
    assert.deepEqual(operations,[['42',{expectedRoundId:'981',expectedPrompt:'原要求'}]])
})

test('an active learning continuation uses the prior round ID and verifies the new round in the same task', async () => {
    let view = taskView('active','REVIEW')
    let advance = false
    let calls = 0
    const {send} = fixture({getSmartTask:async()=>view,nextSmartRound:async(id,round) => {
        assert.deepEqual([id,round],['42','981']); calls++
        if (advance) view = taskView('active','QUEUED','982',2)
    }})
    await send('开始下一轮主动学习 #42')
    assert.match((await send('确认执行')).data.answer,/尚未取得新轮次回执/)
    advance = true
    await send('继续主动学习 #42 的下一轮')
    assert.match((await send('确认执行')).data.answer,/第 2 轮.*#982/)
    assert.equal(calls,2)
})

test('one round reports actual persisted accepted, conflict and pending counts, while the worker runs after HTTP acceptance', async () => {
    const view = taskView('llm','REVIEW')
    const {send} = fixture({getSmartTask:async()=>view,confirmAllSmartPredictions:async()=>Object.assign(view.task,{
        taskState:'CONFIRMING',bulkTotal:2,bulkProcessed:0,bulkAccepted:0,bulkConflicts:0,
    })})
    await send('批量确认大模型标注 #42')
    const target = (await send('确认执行')).data.bulkAnnotation
    assert.equal(target.roundId,'981')
    assert.equal(bulkAnnotationReceipt(target,view).complete,false)
    Object.assign(view.task,{taskState:'REVIEW',bulkProcessed:2,bulkAccepted:1,bulkConflicts:1})
    view.counts = {ACCEPTED:2,PENDING:2}
    assert.match(bulkAnnotationReceipt(target,view).text,/1 张已保存为正式标注，1 张有冲突.*待审核 2 张/)
    view.task.bulkError = '处理已中断'
    assert.match(bulkAnnotationReceipt(target,view).text,/未全部完成.*处理已中断/)
    view.task.datasetId = '72'
    assert.match(bulkAnnotationReceipt(target,view).text,/任务或轮次已经变化/)
})

test('the language in a quoted annotation prompt cannot set fees or task parameters, and a user can explicitly turn off the pilot', async () => {
    const {send,writes} = fixture()
    await send('创建大模型标注，数据集「夜巡」，标注要求「不要把阈值 0.3 当作标签」，关闭试标')
    await send('#17'); await send('vision')
    assert.match((await send('夜巡标注')).data.answer,/直接处理全部可用未标图片.*阈值 0.3/)
    await send('确认执行')
    assert.deepEqual([writes[0].llmPilotSize,writes[0].confidence,writes[0].prompt],[0,0.5,'不要把阈值 0.3 当作标签'])
})
test('binds a vision annotation task to the selected project, provider and model and reads back its state', async () => {
    const {send,writes} = fixture()
    assert.match((await send('创建大模型标注，数据集「夜巡」')).data.answer, /测试提供商/)
    assert.match((await send('#17')).data.answer,/vision/)
    assert.match((await send('vision')).data.answer,/名字/)
    assert.match((await send('夜巡试标')).data.answer,/模型额度/)
    assert.equal(writes.length,0)
    assert.match((await send('确认执行')).data.answer,/PILOT_REVIEW/)
    assert.equal(writes.length,1)
    assert.equal(writes[0].datasetId,'9007199254740999')
    assert.equal(writes[0].providerId,'17')
    assert.equal(await send('确认执行'),null)
})
test('rejects a changed review round and clears the pending action when access changes',async()=>{
    let round = 1
    const {send} = fixture({
        getSmartTask:async()=>({task:{id:'42',mode:'llm',taskName:'验收',taskState:'REVIEW',roundNumber:round++}}),
        finishSmartTask:async()=>assert.fail('a changed round cannot finish'),
    })
    assert.match((await send('完成大模型标注任务 #42')).data.answer,/确认执行/)
    assert.match((await send('确认执行')).data.answer,/不同状态或轮次/)
    await send('完成大模型标注任务 #42')
    assert.match((await send('确认执行',true,false)).data.answer,/无权/)
    assert.equal(await send('确认执行'),null)
})
test('the pilot, review rate and threshold use the user-confirmed limits',async()=>{
    const {send,writes} = fixture()
    await send('创建大模型标注，数据集「夜巡」，试标 2 张')
    await send('#17')
    await send('vision')
    assert.match((await send('夜巡试标')).data.answer,/最多 2 张/)
    assert.match((await send('试标 51 张')).data.answer,/1 至 50/)
    assert.match((await send('抽检一半')).data.answer,/格式/)
    assert.match((await send('试标 1 张，抽检 100%，阈值 0.7')).data.answer,/最多 1 张.*100%/)
    assert.equal(writes.length,0)
    await send('确认执行')
    assert.deepEqual([writes[0].llmPilotSize,writes[0].llmReviewPercent,writes[0].confidence],[1,100,0.7])
})
test('a legacy service cannot silently run the entire set when a pilot was requested',async()=>{
    const {send,writes} = fixture({smartOptions:async()=>({labelCounts:[{count:1}],unlabeled:3,llmQualitySupported:false})})
    assert.match((await send('创建大模型标注，数据集「夜巡」，试标 1 张')).data.answer,/无法核实/)
    assert.equal(await send('确认执行'),null)
    assert.equal(writes.length,0)
})

test('a user-selected imported model can run on an admitted private node and never offers an incompatible shared or official node',async()=>{
    let canRun = false
    const model = {type:'model',id:'987654321001234567',name:'夜巡模型 · V1',requiresExclusiveCompute:true}
    const options = {labelCounts:[{count:0}],unlabeled:3,sources:[model]}
    const nodes = [
        {id:'-99',name:'共享池',schedulable:true,acceptsImportedAnnotationWeights:false},
        {id:'-55',name:'官方节点',schedulable:true,acceptsImportedAnnotationWeights:false},
        {id:'567',name:'测试专属',billingType:'FREE',schedulable:true,acceptsImportedAnnotationWeights:true},
    ]
    const {send,writes} = fixture({smartOptions:async()=>options, listComputeSelection:async()=>({data:nodes}),
        getSmartTask:async()=>({task:{id:'42',mode:'model',taskState:'QUEUED',taskName:'夜巡试标',datasetId:'9007199254740999',
            sourceId:model.id,sourceType:'model',computeNodeId:'567'}})})
    for (const expectedCount of [0, 1]) {
        nodes[2].acceptsImportedAnnotationWeights = true
        const select = await send('用模型 #987654321001234567 给数据集「夜巡」做预标注')
        assert.match(select.data.answer,/测试专属/)
        assert.doesNotMatch(select.data.answer,/共享池|官方节点/)
        await send('#567')
        assert.match((await send('夜巡试标')).data.answer,/夜巡模型.*确认执行/)
        nodes[2].acceptsImportedAnnotationWeights = canRun
        const receipt = await send('确认执行')
        assert.match(receipt.data.answer,canRun ? /QUEUED/ : /使用条件已变化/)
        assert.equal(writes.length,expectedCount)
        canRun = true
    }
    assert.equal(writes[0].sourceId,model.id)
    assert.equal(writes[0].computeNodeId,'567')
})
