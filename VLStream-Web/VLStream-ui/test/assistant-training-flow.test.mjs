import test from 'node:test'
import assert from 'node:assert/strict'
import { createAssistantTrainingFlow, startsTrainingFlow } from '../src/utils/assistantTrainingFlow.mjs'
import { startsAnnotationFlow } from '../src/utils/assistantAnnotationFlow.mjs'

const dataId = '1950000000000000001'
const taskId = '1950000000000000002'
const modelId = '1950000000000000003'
const createAndTrain = '创建并启动训练，任务名「冒烟」，数据集「夜巡」，算法「物体检测」，算力「免费 99」，1 轮，关闭自动保存'
const deploy = '把模型「夜巡出厂」下发到设备「验收机」'
const wrapped = data => ({ data })

function fixture() {
    let identity = 0
    const dataset = { id: dataId, annotatedCount: 2, annotationType: 'object_detection', annotationName: '夜巡', datasetPath: 'vls-dataset://11111111-2222-4333-8444-555555555555', updateTime: '2026-12-01' }
    const node = { id: '-99', name: '免费 99', schedulable: true, billingType: 'FREE', requiresClaim: false }
    const model = { id: modelId, version: 2, modelName: '夜巡出厂', deployable: true }
    const device = { id: 'wvp-row-2', deviceId: 'mqtt-id', deviceName: '验收机', sources: [{ protocol: 'VLSTREAM', rowId: '2' }] }
    const task = { id: taskId, taskName:'冒烟', datasetId: dataId, algorithmId:'42', trainStatus:'pending' }
    const algorithm = { id:'42', name:'物体检测', category:'detect' }
    const calls = []
    const page = records => wrapped({ records, total: records.length })
    const api = {
        captureComputeIdentity: () => { const now = identity; return { assertCurrent: () => { if (identity !== now) throw Error('身份改变') } } },
        getAlgorithmAnnotationPage: async () => page([dataset]), getAlgorithmAnnotationById: async () => wrapped(dataset),
        getTrainingAlgorithmOptions: async () => page([algorithm,{id:'88',name:'分割',category:'segment'}]),
        listComputeSelection: async () => wrapped([node]), getTrainingTask: async () => wrapped(task),
        getTrainingPage: async () => page([task]),
        createTraining: async data => { calls.push(['create',data]); return wrapped(taskId) },
        startCloudTraining: async (...args) => { calls.push(['start',...args]); return wrapped({}) },
        stopTraining: async (...args) => { calls.push(['stop',...args]);return wrapped(null) },
        getTrainingStatus: async id => wrapped({ taskId:id,status:task.trainStatus,percentage:50 }),
        getTrainingPublication: async () => wrapped({publication_state:'DISABLED'}),
        convertModel: async (...args) => { calls.push(['convert',...args]);return wrapped(null) },
        createModel: async data => { calls.push(['save',data]);return wrapped({...model,trainingId:taskId}) },
        getDeviceModelCandidates: async () => page([model]),getVideoDeviceCatalog: async () => ({ devices:[device] }),
        getMqttDeviceDetail: async () => wrapped({device:{ id: '2', deviceId:'mqtt-id', online:true, deviceModel:'Hi3519DV500', capabilitiesJson:'["aiInfer"]' }}),
        submitModelBatch: async data => {
            calls.push(['submit',data])
            return wrapped({operationId:data.operationId,modelId,items:[{deviceId:'mqtt-id',requestId:'req',state:'PUBLISHED'}]})
        },
        getModelBatch: async operationId => {
            calls.push(['get',operationId])
            return wrapped({operationId,modelId,items:[{deviceId:'mqtt-id',requestId:'req',state:'SUCCESS'}]})
        }
    }
    const handle = createAssistantTrainingFlow(async () => api, async () => {
        task.trainStatus='completed'
        task.modelOutputPath='archived.pt'
        if (task.omConversionStatus === 'converting') task.omConversionStatus='completed'
    })
    const send = async (question, extra = {}, allowed = () => true) => (await handle({ question, conversationId:'a', ...extra }, allowed, () => true))?.data.answer
    return { api, dataset, node, model, device, task, calls, send, changeActor: () => identity++ }
}

test('creates a draft without queueing; an explicit training start binds the exact confirmed inputs', async () => {
    const a = fixture()
    assert.match(await a.send('创建训练任务「冒烟」，数据集「夜巡」，算法「物体检测」'), new RegExp(taskId))
    assert.deepEqual(a.calls.map(c => c[0]), ['create'])
    assert.match(await a.send('启动训练任务 #' + taskId + '，算力「免费 99」，1 轮'), /确认启动训练/)
    assert.match(await a.send('确认启动训练'), /已向算力 #-99 提交/)
    assert.deepEqual(a.calls[1].slice(0,2), ['start', taskId])
    assert.equal(a.calls[1][2].datasetId, dataId)
    assert.equal(a.calls[1][2].datasetArtifactRef, a.dataset.datasetPath)
    assert.equal(a.calls[1][2].epochs, 1)
    assert.equal(a.calls[1][2].nodeId, '-99')
})

test('new training plus execution requires confirmation; rounds and publish options are exact', async () => {
    const a = fixture()
    const preview = await a.send(createAndTrain)
    assert.match(preview, /1 轮.*自动保存模型关闭/)
    assert.equal(a.calls.length, 0)
    assert.match(await a.send('确认启动训练'), /已向算力/)
    assert.deepEqual(a.calls.map(c => c[0]), ['create','start'])
    assert.equal(JSON.parse(a.calls[1][2].extraParams).autoPublish, false)
    assert.equal(await a.send('确认启动训练'), undefined)
})

test('rerun retains original node, source, parameters and publication setting and binds the previous execution', async () => {
    const a = fixture()
    const execution = '12345678-abcd-1234-abcd-123456789abc'
    a.task.trainStatus = 'stop'
    a.task.configParams = JSON.stringify({cloudJobId:execution,computeNodeId:'-99',mode:'advanced',batchSize:2,imgSize:320,
        epochs:14,autoPublish:false,modelSource:'preset',datasetArtifactRef:a.dataset.datasetPath})
    assert.match(await a.send('重训任务 #' + taskId + '，1 轮'), /1 轮，批大小 2，输入 320，自动保存模型关闭/)
    assert.match(await a.send('批大小改为零'), /具体设置/)
    assert.match(await a.send('确认重训'), /参数无效/)
    assert.match(await a.send('把批大小改为 4'), /1 轮，批大小 4，输入 320/)
    assert.match(await a.send('改成 2 轮'), /2 轮，批大小 4，输入 320/)
    assert.equal(a.calls.length,0)
    await a.send('确认重训')
    assert.deepEqual(a.calls.map(c => c[0]),['start'])
    assert.equal(a.calls[0][2].expectedExecutionId,execution)
    assert.equal(a.calls[0][2].epochs,2)
    assert.equal(a.calls[0][2].batchSize,4)
    assert.equal(a.calls[0][2].imgSize,320)
})

test('starting with publishing disabled is a training request; a switched or busy previous execution cannot be restarted', async () => {
    const a = fixture()
    assert.match(await a.send('启动训练任务 #' + taskId + '，算力「免费 99」，1 轮，关闭自动保存模型'),/确认启动训练/)
    a.task.trainStatus = 'training'
    a.task.configParams = {cloudJobId:'other'}
    assert.match(await a.send('重训任务 #' + taskId),/仍在训练/)
    assert.equal(a.calls.length,0)
    a.task.trainStatus = 'stop'
    a.task.configParams = {cloudJobId:'other',datasetArtifactRef:'vls-dataset://stale',computeNodeId:'-99'}
    assert.match(await a.send('重训任务 #' + taskId),/固定包已经变化/)
    assert.match(await a.send('重训任务 #' + taskId + '，使用当前训练包'),/确认启动训练/)
    a.task.configParams.cloudJobId = 'replacement'
    assert.match(await a.send('确认重训'),/训练轮次已变化/)
    assert.equal(a.calls.length,0)
})

test('stop targets the previewed execution and differentiates acknowledgement, cancellation and completion in a race', async () => {
    for (const [state, expect] of [['RUNNING',/停止请求已受理/],['CANCELLED',/已核实停止/],['COMPLETED',/最终状态 completed/]]) {
        const a = fixture()
        a.task.trainStatus = 'training'
        a.task.configParams = {cloudJobId:'one'}
        a.api.getTrainingStatus = async () => wrapped({taskId,executionId:'one',executionState:state})
        await a.send('停止训练任务 #' + taskId)
        assert.match(await a.send('确认停止训练'),expect)
        assert.deepEqual(a.calls,[['stop',taskId,'one']])
    }
})

test('preserves a business rejection returned by the identity guard and distinguishes a lost acknowledgement', async () => {
    for (const [failure, expected] of [
        [{ data: { code: 500, msg: '原训练轮次已变化，请重新核对' } }, /启动被业务服务拒绝。原训练轮次已变化/],
        [{ response: { data: { code: 403, message: 'internal-detail' } } }, /业务服务拒绝，请核对原任务及当前权限/],
        [new Error('internal-detail'), /启动结果待核实/],
    ]) {
        const a = fixture()
        a.api.startCloudTraining = async () => { throw failure }
        await a.send(createAndTrain)
        const result = await a.send('确认启动训练')
        assert.match(result, expected)
        assert.doesNotMatch(result, /internal-detail/)
    }
})

test('a live watch does not report a later execution as completion of the selected round', async () => {
    const a = fixture()
    a.task.configParams = {cloudJobId:'old'}
    a.api.getTrainingStatus = async () => wrapped({taskId,executionId:'new',executionState:'COMPLETED'})
    assert.match(await a.send('跟踪训练任务 #' + taskId), /已切换执行轮次/)
})

test('training files reach the browser only after the original run, response length and SHA-256 all match', async () => {
    const a = fixture()
    Object.assign(a.task,{trainStatus:'completed',modelOutputPath:'run/best.pt',configParams:{cloudJobId:'first'}})
    const digest = 'a'.repeat(64), blob = new Blob([new Uint8Array([1,2,3])])
    a.api.hashArtifact = async () => digest
    a.api.readTrainingArtifact = async (_id,format) => ({blob, size:3, sha256:format==='classes' ? 'b'.repeat(64) : digest})
    a.api.download = (blob,name) => a.calls.push([name,blob.size])
    assert.match(await a.send('验证训练产物，训练任务 #' + taskId), /哪个文件/)
    assert.match(await a.send('PT 和类别文件'),/实际读取 3 字节[\s\S]*类别文件：实际字节.*不一致/)
    assert.match(await a.send('验证刚才的训练权重和类别文件'), /PT 已从当前 VLS 实际读取 3 字节/)
    assert.deepEqual(a.calls,[])
    assert.match(await a.send('下载训练权重，训练任务 #' + taskId),/已交给浏览器下载/)
    assert.deepEqual(a.calls,[[taskId+'-best.pt',3]])
    a.api.readTrainingArtifact = async () => {a.task.configParams = {cloudJobId:'next'}; return {blob,size:3,sha256:digest}}
    assert.match(await a.send('下载训练权重，训练任务 #' + taskId),/读取期间训练轮次或产物已变化/)
    assert.equal(a.calls.length,1)
})

test('a READY task alone, missing headers or an error page never counts as a delivered file', async () => {
    const a = fixture()
    Object.assign(a.task,{trainStatus:'completed',modelOutputPath:'run/best.pt'})
    a.api.readTrainingArtifact = async (_id,format) => {
        if (format === 'pt') throw Error('storage error')
        return new Blob(['{"error":"missing"}'],{type:'application/json'})
    }
    const result = await a.send('下载训练任务 #' + taskId + ' 的 PT 和类别文件')
    assert.match(result,/PT：当前 VLS 下载接口未能读取/)
    assert.match(result,/类别文件：文件长度或服务端摘要缺失/)
    assert.doesNotMatch(result,/实际读取|已交给浏览器/)
    assert.equal(a.calls.length,0)
})

test('stale data, lost authorization, an unavailable node, and competing flows cannot submit', async () => {
    for (const change of ['data','node','identity','resume','menu']) {
        const a = fixture()
        assert.match(await a.send(createAndTrain), /确认启动训练/)
        if (change === 'data') a.dataset.updateTime = 'later'
        if (change === 'node') a.node.schedulable = false
        if (change === 'identity') a.changeActor()
        await a.send('确认启动训练', change === 'resume' ? {resume:false} : {}, () => change !== 'menu')
        assert.equal(a.calls.length,0)
    }
})

test('does not start a task by name when its creation response has no verified ID', async () => {
    const a = fixture()
    a.api.createTraining = async () => {a.calls.push(['create']);return wrapped(null)}
    await a.send(createAndTrain)
    assert.match(await a.send('确认启动训练'), /未收到真实任务 ID/)
    assert.deepEqual(a.calls, [['create']])
})

test('allows selection of compatible algorithms and preserves previously displayed ordinals', async () => {
    const a = fixture()
    assert.match(await a.send('创建训练任务'), /请选择数据集/)
    const choices = await a.send('第1个')
    assert.match(choices, /物体检测/)
    assert.doesNotMatch(choices, /分割/)
    assert.match(await a.send('第1个'), /名称/)
    assert.match(await a.send('新名称'), /已创建训练任务「新名称」/)
})

test('save and conversion use the actual archived record; tracking distinguishes PT, OM and publication', async () => {
    const a = fixture()
    assert.match(await a.send('保存模型「夜巡出厂」，训练任务 #' + taskId), /尚未回存/)
    const status = await a.send('跟踪训练任务 #' + taskId)
    assert.match(status, /PT 已登记归档，ONNX 未知，OM 未知/)
    assert.match(status, /验证刚才的训练权重和类别文件/)
    assert.match(await a.send('保存模型「夜巡出厂」，训练任务 #' + taskId), new RegExp(modelId))
    assert.match(await a.send('转换模型，训练任务 #' + taskId), /确认转换/)
    await a.send('确认转换')
    assert.deepEqual(a.calls.map(c => c[0]), ['save','convert'])
    assert.equal(a.calls[0][1].trainingId, taskId)
})

test('dispatch revalidates deployability and binds business deviceId, model version, and original operation ID', async () => {
    const a = fixture()
    assert.match(await a.send(deploy), /业务 deviceId mqtt-id/)
    assert.deepEqual(a.calls, [])
    assert.match(await a.send('确认下发'), /已发布，等待设备/)
    assert.match(await a.send('查询下发回执'), /设备部署成功/)
    assert.equal(a.calls[0][1].modelId,modelId)
    assert.deepEqual(a.calls[0][1].deviceIds,['mqtt-id'])
    assert.match(a.calls[0][1].operationId, /^[a-f\d-]{36}$/i)
    assert.equal(a.calls[0][1].operationId,a.calls[1][1])
    assert.match(await a.send(deploy), /确认下发/)
    a.model.deployable = false
    assert.match(await a.send('确认下发'), /已变化/)
    assert.equal(a.calls.length,2)
})

test('conversion preview respects the original training type and formats supported by its service', async () => {
    const a = fixture()
    Object.assign(a.task,{trainStatus:'completed',modelOutputPath:'archived.pt',configParams:'{"cloudJobId":"job","trainType":"detect"}'})
    assert.match(await a.send('把模型转换为 ONNX，训练任务 #' + taskId),/没有单独请求 ONNX/)
    assert.equal(await a.send('确认转换'),undefined)
    assert.match(await a.send('转换模型，训练任务 #' + taskId),/Hi3519DV500 OM 转换/)
    a.task.configParams = '{"cloudJobId":"job","trainType":"segment"}'
    assert.match(await a.send('确认转换'),/只接受目标检测/)
    assert.equal(a.calls.length,0)
})

test('offline, incompatible or ambiguously identified hardware cannot reach deployment confirmation', async () => {
    for (const override of [{online:false},{deviceModel:'unknown'},{capabilitiesJson:'[]'},{deviceId:'other'}]) {
        const a = fixture()
        a.api.getMqttDeviceDetail = async () => wrapped({device:{id:'2',deviceId:'mqtt-id',online:true,deviceModel:'Hi3519DV500',capabilitiesJson:'["aiInfer"]',...override}})
        assert.doesNotMatch(await a.send(deploy), /确认下发/)
        assert.equal(a.calls.length,0)
    }
})

test('questions and negative directives never match training write intents', () => {
    for (const q of ['怎么创建训练任务','不要转换模型','确认下发','今天有多少设备？']) assert.equal(startsTrainingFlow(q), false)
})

test('annotation commands using a training model and training commands using a named dataset have one owner', () => {
    for (const question of ['使用训练模型进行智能标注','用大模型标注数据集并训练模型','继续主动学习下一轮训练']) {
        assert.equal(startsAnnotationFlow(question), true, question)
        assert.equal(startsTrainingFlow(question), false, question)
    }
    for (const question of ['创建训练任务「智能标注」','用数据集「大模型标注」训练模型','查询训练任务「主动学习」']) {
        assert.equal(startsTrainingFlow(question), true, question)
        assert.equal(startsAnnotationFlow(question), false, question)
    }
})

test('model management reads the selected version and actual registered formats using model-menu access alone', async () => {
    const a = fixture()
    a.api.getModelPage = async () => wrapped({ records:[a.model], total:1 })
    const model = {...a.model, trainingId:taskId,modelPath:'vault/trained.pt',rknnModelPath:'vault/prepared.rknn'}
    a.api.getModelById = async key => wrapped(key === modelId ? model : null)
    const modelMenu = path => path === '/algorithm-model'
    const text = await a.send('查看模型「夜巡出厂」的文件格式', {}, modelMenu)
    assert.match(text, /版本 2。已登记文件格式：PT、RKNN。来源训练任务/)
    assert.doesNotMatch(text, /OM|vault/)
    assert.equal(await a.send('查询模型详情 #' + modelId, {}, modelMenu), text)
    assert.match(await a.send('查询模型详情 #' + modelId, {}, () => false), /没有办理此项业务的菜单权限/)
})

test('each supported annotation type can only start the matching algorithm category', async () => {
    const categories = [
        ['image_classification','classify'], ['object_detection','detect'],
        ['instance_segmentation','segment'], ['semantic_segmentation','semanticSeg'],
    ]
    for (const [annotationType, category] of categories) {
        const a = fixture()
        a.dataset.annotationType = annotationType
        const algorithms = categories.map(([,code], index) => ({ id: String(index + 1), name:code, category:{code} }))
        a.api.getTrainingAlgorithmOptions = async () => wrapped({records:algorithms,total:algorithms.length})
        const choices = await a.send('创建并启动训练，任务名「验证」，数据集「夜巡」，算力「免费 99」')
        assert.match(choices, new RegExp('1[.] ' + category + ' #'))
        assert.doesNotMatch(choices, /2[.] /)
        assert.match(await a.send('第1个'), /确认启动训练/)
        await a.send('确认启动训练')
        assert.equal(a.calls[0][1].algorithmId, algorithms.find(row => row.name === category).id)
        assert.equal(a.calls[1][2].datasetArtifactRef, a.dataset.datasetPath)
    }
})

test('resuming the same submission reads the original receipt; following conversion waits for its own terminal state', async () => {
    const a = fixture()
    const create = '创建训练任务「冒烟」，数据集「夜巡」，算法「物体检测」'
    const receipt = await a.send(create, {requestId:'original-a'})
    assert.equal(await a.send(create,{requestId:'original-a'}), receipt)
    assert.equal(a.calls.length,1)
    a.task.trainStatus='completed'
    a.task.modelOutputPath='pt'
    a.task.omConversionStatus='converting'
    assert.match(await a.send('跟踪OM转换，训练任务 #' + taskId), /OM completed/)
})
