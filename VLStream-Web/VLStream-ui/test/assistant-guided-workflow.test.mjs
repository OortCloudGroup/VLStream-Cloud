import assert from 'node:assert/strict'
import test from 'node:test'
import { startSuggestedWorkflow } from '../src/utils/assistantGuidedWorkflow.mjs'
import { createNativeRouter } from '../src/utils/assistantNativeRouter.mjs'
import { startsModelImport, createModelImportFlow } from '../src/utils/assistantModelImport.mjs'
import { createAssistantDatasetFlows, startsDatasetFlow } from '../src/utils/assistantDatasetFlows.mjs'
import { createPredictionReview, startsPredictionList, continuesPredictionList } from '../src/utils/assistantPredictionReview.mjs'

const taskGuide = '创建训练任务'
const candidateGuide = '查看大模型标注的待审候选'
const query = {question:'想看看大模型的标注里还有哪些候选等着审',conversationId:'threadA',requestId:'r1'}
const suggest = (...entries) => ({data:{action:'guide_workflow',answer:'请选择办理步骤。',workflowStarts:entries,tools:[]}})

test('one safe guide enters the original authorized flow in the current turn with the original question in memory',async()=>{
    const calls = [], memories = []
    const service = {
        async listSmartTasks({mode}) {calls.push(['tasks',mode]);return {total:1,records:[{id:'42',mode:'llm',taskName:'夜班',taskState:'REVIEW'}]}},
        async getSmartTask(id) {calls.push(['task',id]);return {task:{id,mode:'llm'},round:{id:'52',taskId:id}}},
        async smartPredictions(id, params) {calls.push(['candidates',id,params.state]);return {records:[],total:0}},
    }
    const flow = createPredictionReview(async () => service)
    const router = createNativeRouter([{id:'predictions',starts:startsPredictionList,continues:continuesPredictionList,run:flow.run}])
    const context = {current:()=>true,identityCurrent:()=>true,allowed:path=>path==='/llm-smart-annotation'}
    const original = {...query, referenceSnapshots:{old:'stale'},extra:'private'}
    const result = await startSuggestedWorkflow(suggest(candidateGuide), original, {
        current:context.current,available:()=>true,remember:(...args)=>memories.push(args.slice(0,3)),
        start:(first,current)=>{
            assert.deepEqual(first, {question:candidateGuide,conversationId:query.conversationId,requestId:query.requestId})
            return router(first,null,{...context,current})
        },
    })
    assert.equal(original.question, query.question)
    assert.equal(result.data.nativeFlow,'predictions')
    assert.match(result.data.answer,/夜班 #42/)
    assert.deepEqual(calls,[['tasks','llm']])
    const next = await router({conversationId:'threadA',requestId:'r2',question:'#42'},result.data,context)
    assert.match(next.data.answer,/0 个待审候选/)
    assert.deepEqual(memories,[['threadA',query.question,'r1']])
    assert.equal(await router({conversationId:'threadB',requestId:'r3',question:'#42'},next.data,context),null)
    flow.clear()
})

test('a single current menu grant does not settle a multi-entry proposal, compound request or refusal',async()=>{
    const context = {current:()=>true,available:label=>label===taskGuide,start:()=>assert.fail('must await an explicit choice')}
    for (const [labels,question] of [
        [[taskGuide,'查看训练进度'],'帮我建一个训练任务'], [[taskGuide],'明天忙，别给我建训练任务'],
        [[taskGuide],'我不建训练任务'], [[taskGuide],'怎么创建训练任务？'], [[taskGuide],'如果创建训练任务会怎样？'],
        [[taskGuide],'想建训练任务，然后再看待审候选'], [[taskGuide],'训练进行到哪儿了'],
        [[taskGuide],'有个按钮叫「创建训练任务」'], [[taskGuide],'我想了解训练任务和标注的区别'],
    ]) {
        const result = await startSuggestedWorkflow(suggest(...labels),{...query,question},context)
        assert.equal(result.data.action,'guide_workflow')
        assert.deepEqual(result.data.workflowStarts,[taskGuide])
    }
})

test('a model suggestion to freeze after checking can only check the user-selected project',async()=>{
    const checks = []
    const flow = createAssistantDatasetFlows(async () => ({
        getDataProject:async id=>({id,annotationName:'夜班'}),
        checkTrainingReadiness:async (id,generate) => {
            checks.push({id,generate})
            return {data:{status:'CHECKED',datasetId:id,jobId:'check-17',checkedImages:4,corrections:[],repartitioned:false}}
        },
        generateTrainingDataset:()=>assert.fail('a project ID cannot authorize freezing'),
        generateCheckedDataset:()=>assert.fail('no explicit follow-up to generate'),
    }))
    const router = createNativeRouter([{id:'dataset',starts:startsDatasetFlow,run:(body,ctx)=>flow(body,true,ctx.current)}])
    const context = {current:()=>true,available:()=>true,start:(initial,current)=>router(initial,null,{current})}
    const original = {...query,question:'麻烦预检，样本超过一万且项目合格才给我生成训练包'}
    const guide = await startSuggestedWorkflow(suggest('检查通过后生成训练包'),original,context)
    assert.match(guide.data.answer,/先核对数据集的训练条件/)
    assert.deepEqual(checks,[])
    await router({question:'#42',conversationId:query.conversationId,requestId:'r2'},guide.data,context)
    assert.deepEqual(checks,[{id:'42',generate:false}])
})

test('rejects noncatalog commands, guessed object IDs, and synthetic confirmations; billing and download await an explicit choice',async()=>{
    const context = {current:()=>true,available:()=>true,start:()=>assert.fail('unsafe label must not run')}
    for (const label of ['确认启动训练','创建训练任务 #46','删除数据集「旧资料」','查看智能标注任务 #42 的待审候选']) {
        assert.match((await startSuggestedWorkflow(suggest(label),query,context)).data.answer,/没有相应/)
    }
    for (const entry of ['付费开机','下载训练产物','查看算力钱包余额']) {
        assert.equal((await startSuggestedWorkflow(suggest(entry),{...query,question:entry},context)).data.action,'guide_workflow')
    }
})

test('keeps the native receipt and does not remember a secret or attach stale receipts after scope change',async()=>{
    const native = {data:{nativeFlow:'training',nativeContinuation:2,answer:'请先选择数据集。'}}
    const remembered = []
    let available = true
    const context = {available:()=>available,current:()=>true,start:()=>native,remember:(...args)=>remembered.push(args)}
    const withSecret = {...query,question:'想建一个训练任务，密码仅作测试'}
    assert.deepEqual(await startSuggestedWorkflow(suggest(taskGuide),withSecret,context),native)
    context.start = async (body,current)=>{available=false;assert.equal(current(),false);return native}
    assert.match((await startSuggestedWorkflow(suggest(taskGuide),{...query,question:'想建一个训练任务'},context)).data.answer,/权限已变化/)
    assert.deepEqual(remembered,[])
})

test('a server-handled guide does not forward the original utterance to the native memory endpoint',async()=>{
    const response = suggest(taskGuide)
    response.data.workflowMemoryHandled = true
    const writes = []
    const result = await startSuggestedWorkflow(response,{...query,question:'想建一个训练任务'},{
        current:()=>true,available:()=>true,start:()=>({data:{nativeFlow:'training',answer:'请选择训练数据'}}),
        remember:(...args)=>writes.push(args),
    })
    assert.equal(result.data.answer,'请选择训练数据')
    assert.deepEqual(writes,[])
})

test('an explicit local model import starts only the authorized parameter collection', async () => {
    const entry = '导入已有模型'
    const requests = []
    const router = createNativeRouter([{id: 'model-import', starts: startsModelImport, run: createModelImportFlow()}])
    const context = {
        current: () => true,
        available: item => item === entry,
        start: (request, current, pickerMode) => {
            requests.push(request)
            return router(request, null, {current, pickerMode, allowed: path => path === '/algorithm-model'})
        },
    }
    for (const question of [
        '把手头的 PT 和类别文件放进模型库',
        '把模型 ZIP 压缩包放进模型库',
        '我要导入已经训好的模型',
        '麻烦上传模型权重 best.pt 和 classes.yaml',
        '把 PT 权重以及类别 YAML 上传到模型库',
        'Import my existing PT weights and labels.yaml',
    ]) {
        const result = await startSuggestedWorkflow(suggest(entry), {...query, question}, context)
        assert.equal(result.data.nativeFlow, 'model-import', question)
        assert.match(result.data.answer, /请选择本地 PT/)
        assert.deepEqual(result.data.modelImport, /zip/i.test(question) ? {mode:'zip'} : /类别|yaml/i.test(question) ? {mode:'files'} : {})
        assert.deepEqual(requests.at(-1), {question: entry, conversationId: query.conversationId, requestId: query.requestId})
    }
    const noGrant = await startSuggestedWorkflow(suggest(entry), {...query, question: '我要导入模型'}, {
        ...context, available: () => false, start: () => assert.fail('missing original menu grant'),
    })
    assert.match(noGrant.data.answer, /没有相应的办理入口/)
})

test('model suggestions do not start an upload for help, refusal, other destinations or incompatible model choices', async () => {
    const entry = '导入已有模型'
    const context = {current: () => true, available: () => true, start: () => assert.fail('no native upload flow should start')}
    for (const [label, question] of [
        [entry, '想知道已有 PT 的导入方法'], [entry, '怎么上传类别文件？'],
        [entry, '模型可以导入吗？'], [entry, '拒绝导入这份 PT'],
        [entry, '不要帮我导入模型'], [entry, '已有 PT 和类别文件，别导入'], [entry, '没要你导入这份模型'],
        [entry, '稍后再导入模型'], [entry, '上传模型发布到 Model Hub'],
        [entry, '把 PT 上传到设备，下发给摄像头'], [entry, '把类别文件导入数据集'],
        [entry, '上传现场采集的照片'], [entry, 'How do I import an existing model?'],
        [entry, "Don't upload my PT weights"], [entry, 'Upload this model to the hub'],
        ['导入本地文件', '麻烦上传本地 PT 权重和类别文件'],
        ['从公开链接导入', '帮我从链接导入已有模型'], ['从S3导入', '把 S3 里的模型导入'],
    ]) {
        const result = await startSuggestedWorkflow(suggest(label), {...query, question}, context)
        assert.equal(result.data.action, 'guide_workflow', question)
    }
})
