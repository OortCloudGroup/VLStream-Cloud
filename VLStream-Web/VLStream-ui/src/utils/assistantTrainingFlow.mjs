import { isAudioAlgorithm, isAudioAnnotationType } from './algorithmTaxonomy.mjs'
import { buildTrainingOptions } from './trainingOptions.js'
import { deploymentStatus } from './modelDispatchBatch.mjs'
import { startsAnnotationFlow } from './assistantAnnotationFlow.mjs'
import { trainingFileIntent, readTrainingFiles } from './assistantTrainingArtifacts.mjs'

const labels = { task: '训练任务', data: '数据集', algorithm: '算法', node: '算力', model: '模型', device: '设备' }
const fields = { task: 'taskName', data: 'annotationName', algorithm: 'name', node: 'name', model: 'modelName', device: 'deviceName' }
const taskTypes = { image_classification: 'classify', object_detection: 'detect', instance_segmentation: 'segment', semantic_segmentation: 'semanticSeg' }
const response = answer => ({ data: { answer, sources: ['VLS 训练、算力与模型服务'], tools: [] } })
const clean = value => String(value ?? '').trim().replace(/[。！!?？]+$/, '')
const id = raw => typeof raw === 'string' ? raw.trim() : Number.isSafeInteger(raw) ? String(raw) : ''
const code = value => String(value?.code ?? value ?? '').toLowerCase()
const unquoted = text => text.replace(/[「“"][^」”"]+[」”"]/g, '')
const readyData = row => !isAudioAnnotationType(row.annotationType) && Number(row.annotatedCount) > 0 && Object.hasOwn(taskTypes, row.annotationType)
const readyNode = row => row.schedulable === true && (row.billingType !== 'POINTS' || row.paidAdmissionEnabled === true)
const actions = [
    ['deploymentStatus', /(?:查询|查看|跟踪|核对|等待).*(?:下发|部署)(?:状态|结果|回执|完成)/],
    ['modelDetail', /^(?:请)?(?:查询|查看|核对|看看)(?:一下)?(?:算法)?模型.{0,80}(?:详情|格式|文件|版本|信息)/],
    ['dispatch', /(?:下发|部署).{0,45}模型|(?:把|将)?模型.{0,100}(?:下发|部署)/],
    ['watchConversion', /(?:跟踪|等待|等到).{0,30}(?:OM|模型)?转换/i],
    ['watch', /(?:等待|等到|跟踪|等候).{0,20}(?:训练(?:任务)?|原任务).{0,30}(?:归档|完成|结果)?/],
    ['status', /(?:查询|查看|核对|看看).*(?:(?:训练|转换|归档)(?:进度|状态|结果|产物)|训练任务)/],
    ['save', /(?:保存|另存).{0,18}(?:训练|模型|产物)/],
    ['convert', /(?:转换|转为|转成).{0,18}(?:模型|OM|ONNX|RKNN)|模型.{0,25}(?:转换|转为|转成)/i],
    ['stop', /(?:停止|中止|取消)(?:这个|这次|本次|该)?训练|(?:把|将)训练任务.{0,80}(?:停掉|停止|取消)/],
    ['restart', /(?:重新训练|重训|再训练一轮)|(?:训练任务|原任务).{0,80}(?:重新跑|再跑一轮)/],
    ['train', /创建并(?:启动|开始|运行)训练|(?:训练(?:一个|一个新的)?模型|训练算法|用.{1,80}训练.{0,20}模型)/],
    ['start', /(?:启动|开始|执行|重新)(?:这个|本次|该)?训练/],
    ['create', /(?:新建|创建|添加)(?:一个)?训练(?:任务|作业)/]
]
function intent(raw) {
    const text = clean(raw)
    const command = unquoted(text)
        .replace(/(?:关闭|取消|不要|无需|不|开启|启用|打开)自动(?:发布|保存)(?:模型)?/g, '')
    if (/^(?:请问)?(?:当前|现在)?(?:训练目录[里中])?(?:有)?哪些训练任务(?:已经|已)?(?:有|生成了?|登记了?)?(?:可(?:以)?下载的?)?\s*OM\s*(?:文件|产物|模型)?(?:可以下载|可下载)?$/iu.test(command)) return 'omCatalog'
    if (/^(?:请问)?(?:刚才|这个|本次|这次|原)?(?:的)?(?:训练任务|任务)?\s*(?:#\d+)?\s*(?:的)?\s*OM\s*(?:模型)?(?:转换)?(?:到哪一步了|好了吗|转好了吗|完成了吗|失败了吗|有人接单了吗|可以下载了吗)$/iu.test(command)) return 'conversionStatus'
    if (/^(?:请问)?(?:这个|刚才的|原)?训练任务(?:\s*#\d{1,19}\s*)?[，,的\s]*(?:模型|产物)?(?:归档|回存)(?:失败|暂停|卡住|没完成)(?:了)?[，,\s]*(?:怎么办|怎么恢复|如何恢复)$/u.test(command)) return 'status'
    const checkOnly = command.replace(/[，,、。\s]*(?:不要|不用|别|无需|禁止|不需要)\s*下载[。！!\s]*$/u,'')
    if (checkOnly !== command && /^(?:请)?(?:只|仅)?(?:校验|验证|验一下)/u.test(checkOnly)
        && !/不要|禁止|无需|怎么|如何|为什么|是否|如果|能否|吗|[?？]|下发|部署|重训|启动|删除|下载/u.test(checkOnly)
        && trainingFileIntent(checkOnly)) return 'files'
    if (/^(?:不要|不用|别|无需|禁止|不需要)\s*下载[，,、。\s]+(?:只|仅)(?:验证|校验)/.test(command) && trainingFileIntent(command)) return 'files'
    if (/^(?:别|不要|确认|同意)|(?:不要|禁止|无需|怎么|如何|为什么)/.test(command)) return null
    if (startsAnnotationFlow(command)) return null
    if (trainingFileIntent(command)) return 'files'
    return actions.find(([, pattern]) => pattern.test(command))?.[0]
}
// Both intents are complete, read-only questions with a dedicated business receipt.
export const isConversionLookup = question => ['conversionStatus','omCatalog'].includes(intent(question))
export const isTrainingFileCheck = question => intent(question) === 'files' && /^(?:请)?(?:仅|只)?(?:校验|验证|验一下)/u.test(question.trim())
export const startsTrainingFlow = question => Boolean(intent(question))

function explicit(text, key) {
    const name = key === 'node' ? '(?:算力(?:节点)?|节点|GPU)' : key === 'task' ? '(?:训练任务|任务)' : labels[key]
    const value = new RegExp(name + '(?:名称|名|ID|编号)?[：:\\s]*(?:[「“"]([^」”"]{1,120})[」”"]|#([\\w.-]+)|(?:ID|编号)[：:\\s]*([\\w.-]+))','i').exec(text)
    return value && (value[1] || value[2] || value[3])
}

function option(key, row) {
    const value = id(key === 'device' ? row.deviceId : row.id)
    if (!value) return null
    return { value, name: String(row[fields[key]] || value), row: { ...row } }
}

async function modelDetail(api, flow, select, guard, done) {
    const requested = explicit(flow.original, 'model') || /模型(?:详情|格式|文件|版本|信息)\s*#(\d+)/.exec(flow.original)?.[1]
    let key = requested && /^\d+$/.test(requested) ? requested : flow.model?.value
    if (!key) {
        const prompt = select('model', await pages(params => api.getModelPage(params), guard), requested)
        if (prompt) return prompt
        key = flow.model.value
    }
    const model = (await api.getModelById(key)).data
    guard()
    if (!model || id(model.id) !== key) return done('原模型记录已不可用，请重新查询。')
    const formats = [['PT','modelPath'],['ONNX','onnxModelPath'],['RKNN','rknnModelPath'],['INT8 RKNN','int8RknnModelOutputPath'],['OM','omModelOutputPath']]
        .filter(([,field]) => typeof model[field] === 'string' && model[field].trim()).map(([format]) => format)
    return done('模型「' + model.modelName + '」#' + key + '，版本 ' + (model.version ?? '未标记') +
        '。已登记文件格式：' + (formats.join('、') || '暂无') + '。' + (id(model.trainingId) ? '来源训练任务 #' + id(model.trainingId) + '。' : ''))
}

async function pages(fetchPage, check) {
    const rows = []
    let total
    for (let page = 1; ; page++) {
        check()
        const data = (await fetchPage({ current: page, size: 48 })).data
        check()
        if (!Array.isArray(data?.records)) throw Error('未取得授权目录。')
        rows.push(...data.records)
        total = Number(data.total)
        if (!data.records.length || Number.isSafeInteger(total) && rows.length >= total || data.records.length < 48) return rows
        if (page >= 2200) throw Error('目录过大，请使用业务页面的搜索条件缩小范围。')
    }
}

function askChoice(flow, key, rows, answer, fallback) {
    const choices = rows.map(row => option(key, row)).filter(Boolean)
    if (!choices.length) throw Error('当前没有符合条件的' + labels[key] + '。')
    const previous = flow.awaiting === key
    let selector = previous ? answer : explicit(flow.original, key) || fallback
    const ordinal = previous && /^(?:第(\d+)(?:个|项|台|条)?|(\d+)[、.])$/.exec(selector)
    if (ordinal) selector = flow.visible?.[Number(ordinal[1] || ordinal[2]) - 1]
    selector = selector && selector.replace(/^#|^[「“"]|[」”"]$/g, '').trim()
    const matches = choices.filter(item => selector && (item.value === selector || item.name === selector))
    if (matches.length === 1) {
        flow.awaiting = null
        flow[key] = matches[0]
        return null
    }
    const shown = choices.filter(item => !selector || item.name.includes(selector) || item.value.includes(selector))
    const list = (shown.length ? shown : choices).slice(0, 12)
    flow.visible = list.map(row => row.value)
    flow.awaiting = key
    return response('请选择' + labels[key] + '，回复完整名称、ID 或“第几个”。' + (choices.length > 12 ? '共 ' + choices.length + ' 项，显示前 12 项。' : '') +
        '\n' + list.map((item,i) => (i + 1) + '. ' + item.name + ' #' + item.value).join('\n'))
}

function configuration(input, original, previousEpochs, editing = false) {
    const text = unquoted(input)
    const numbers = text.replace(/(?:改成|改为|设为|设置为)/g, ' ').replace(/一轮/g, '1 轮')
    const epochs = /(?:epochs?|轮数)[：:\s=]*(-?[\d.]+)|(-?[\d.]+)\s*(?:轮|个epoch)/i.exec(numbers)
    const batch = /(?:batch(?:size)?|批大小)[：:\s=]*(-?[\d.]+)/i.exec(numbers)
    const size = /(?:imgsize|输入尺寸|图像尺寸)[：:\s=]*(-?[\d.]+)/i.exec(numbers)
    const disable = /(?:关闭|取消|不要|无需|不)自动(?:发布|保存)/.test(text)
    const enable = /(?:开启|启用|打开)自动(?:发布|保存)/.test(text)
    if (editing && !(epochs || batch || size || disable || enable)) throw Error('请给出具体设置，例如“批大小改为 4”')
    return buildTrainingOptions({ mode: batch || size ? 'advanced' : original.mode || 'auto',
        epochs: epochs?.[1] || epochs?.[2] || original.epochs || previousEpochs || 10,
        batchSize: batch?.[1] || original.batchSize || 16, imgSize: size?.[1] || original.imgSize || 640,
        autoPublish: disable || (!enable && original.autoPublish === false) ? 'no' : 'yes' })
}

function runConfig(task) {
    if (!task?.configParams) return {}
    const config = typeof task.configParams === 'string' ? JSON.parse(task.configParams) : task.configParams
    if (!config || Array.isArray(config) || typeof config !== 'object') throw Error('原训练配置无法读取，请核对原任务。')
    return config
}

function describeTask(task, status, publication, conversionOnly = false) {
    const states={completed:'已完成',failed:'失败',not_required:'无需转换',disabled:'未启用',pending:'待处理',running:'运行中',training:'训练中',published:'已发布',cancelled:'已取消',stop:'已停止'}
    const display=value=>states[code(value)] || value?.code || value || '未知'
    const phase = status.executionId && status.executionId===runConfig(task).cloudJobId ? status.omConversionPhase : null
    const om = {QUEUED:'任务已入队，正在准备转换输入',WAITING_WORKER:'已提交，正在等待转换容器接单，尚无启动回执',
        WORKER_STARTED:'转换容器已开始处理，尚无完成回执',ARCHIVING:'已生成转换结果，正在校验并回存',
        COMPLETED:task.omModelOutputPath?'转换已完成，产物路径已登记':'队列报告完成，尚未核实产物路径',
        FAILED:'本轮转换失败'}[phase]
    if (conversionOnly) {
        const fallback = {converting:'已登记转换请求，尚未收到可核实的接单或启动回执',
            completed:task.omModelOutputPath?'已完成，转换产物已登记':'记录显示已完成，尚未核实转换产物',
            failed:'转换失败',not_required:'无需转换',pending:'待处理'}[code(task.omConversionStatus)]
        return '「' + task.taskName + '」的 OM 转换进度：' + (om || fallback || '暂时查不到可核实的转换进度') + '。'
    }
    return ['训练任务「' + task.taskName + '」#' + task.id + '，状态 ' + display(status.status || task.trainStatus) +
        (Number.isFinite(status.percentage) ? '，训练进度 ' + status.percentage + '%' : '') + '。',
        status.executionId ? '执行轮次 ' + status.executionId + ' · ' + (status.executionState || '状态待核实') + (status.cancelRequested ? '，已请求停止。' : '。') : '',
        'PT ' + (task.modelOutputPath && code(task.trainStatus) === 'completed' ? '已登记归档' : '尚未确认回存') +
        '，ONNX ' + display(task.onnxConversionStatus) + '，OM ' + (om ||
            (code(task.omConversionStatus)==='converting'?'转换请求已登记，当前执行步骤待核实':display(task.omConversionStatus))) + '。',
        '自动发布 ' + display(publication.publication_state) + (id(publication.model_id) ? '，模型 #' + id(publication.model_id) : '') + '。',
        status.message ? '执行服务回执：' + status.message : '',
        task.errorMessage || task.omConversionError,
        task.modelOutputPath && code(task.trainStatus) === 'completed' ? '回复“验证刚才的训练权重和类别文件”可从当前 VLS 读取并核对摘要。' : ''].filter(Boolean).join('\n')
}

function fingerprint(dataset, algorithm, node, source) {
    return JSON.stringify([id(dataset.id), dataset.annotationType, dataset.datasetPath || '', dataset.annotatedCount, dataset.updateTime,
        id(algorithm.id), algorithm.category ?? algorithm.type, source === 'algorithm' ? algorithm.ptModelFilePath : '',
        id(node.id), node.billingType, node.requiresClaim, node.gpuIndex, node.schedulingMode])
}

function deploymentReceipt(batch, pair) {
    const item = batch?.items?.[0]
    if (batch?.operationId !== pair.operationId || id(batch.modelId) !== pair.modelId ||
        batch.items?.length !== 1 || item?.deviceId !== pair.deviceId || !item.state)
        throw Error('下发回执与已确认的模型、设备或批次不匹配。')
    return { state: item.state, message: '批次 ' + batch.operationId + (item.requestId ? '，请求 ' + item.requestId : '') +
        '，' + deploymentStatus(item) + (item.reason ? '。' + item.reason : '') }
}

function checkDeploymentDevice(detail, businessId, rowId) {
    if (!detail || detail.deviceId !== businessId || id(detail.id) !== rowId || detail.online !== true)
        throw Error('原设备已离线或业务编号与授权记录不匹配。')
    let capabilities = detail.capabilitiesJson
    if (typeof capabilities === 'string') {
        try { capabilities = JSON.parse(capabilities) } catch { capabilities = null }
    }
    if (String(detail.deviceModel || '').toLowerCase() !== 'hi3519dv500' || !Array.isArray(capabilities) || !capabilities.includes('aiInfer'))
        throw Error('设备尚未同时确认 Hi3519DV500 芯片和 aiInfer 能力，无法下发该 OM 模型。')
}

async function handleExistingTask({ api, flow, owner, text, guard, done, receipt, task, taskId, signal }) {
    if (flow.op === 'files') return readTrainingFiles({api, flow, text, guard, done, reply:response, task, taskId, signal})
    if (['status','conversionStatus','watch','watchConversion'].includes(flow.op)) return done(await receipt(taskId, flow.op, runConfig(task).cloudJobId || ''))
    if (flow.op === 'stop' || flow.op === 'convert') {
        const stopping = flow.op === 'stop'
        if (stopping && ['completed','failed','stop','stopped','cancelled'].includes(code(task.trainStatus))) return done('原任务已处于 ' + code(task.trainStatus) + '。')
        if (!stopping && (!task.modelOutputPath || code(task.trainStatus) !== 'completed')) return done('原任务还没有已回存的训练产物，当前无法转换。')
        let conversion
        if (!stopping) {
            let config = task.configParams
            if (typeof config === 'string' && config.trim()) {
                try { config = JSON.parse(config) } catch { return done('无法核对本轮训练配置，请到训练页面检查原记录。') }
            }
            if (config?.trainType && config.trainType !== 'detect')
                return done('该训练类型以 PT 保存，可用于模型管理和指定模型标注。转换服务只接受目标检测训练。')
            if (config?.cloudJobId && /ONNX|RKNN/i.test(flow.original.replace(/[「“"][^」”"]+[」”"]/g,'')))
                return done('本轮云训练支持 PT 保存及 Hi3519DV500 OM 转换。原服务没有单独请求 ONNX 或 RKNN 的入口。')
            if (config?.cloudJobId && ['converting','completed'].includes(code(task.omConversionStatus)))
                return done('本轮已经有 OM 转换记录，未重复提交。\n'+await receipt(taskId,'status',config.cloudJobId))
            conversion = config?.cloudJobId ? '提交已回存 PT 的 Hi3519DV500 OM 转换。' : '启动原服务的 ONNX、OM 和 RKNN 顺序转换。'
        }
        const expected = stopping ? '确认停止训练' : '确认转换'
        if (!flow.confirm) {
            flow.confirm = true
            flow.revision = JSON.stringify([task.configParams,task.modelOutputPath])
            const execution = stopping && runConfig(task).cloudJobId
            return response('训练任务「' + task.taskName + '」#' + taskId + (execution ? '，执行轮次 ' + execution : '') +
                '。回复“' + expected + '”' + (stopping ? '停止该轮运行。' : conversion))
        }
        if (text !== expected && text !== '确认执行') return response('请回复“' + expected + '”或“取消”。')
        if (flow.revision !== JSON.stringify([task.configParams,task.modelOutputPath])) return done('原训练轮次已经变化，请重新核对。')
        guard()
        owner.pending = null
        if (stopping) {
            const executionId = runConfig(task).cloudJobId
            const result = await api.stopTraining(taskId, executionId)
            guard()
            try {
                const progress = (await api.getTrainingStatus(taskId)).data
                guard()
                if (!progress || (progress.taskId != null && id(progress.taskId) !== taskId) ||
                    (executionId && progress.executionId && progress.executionId !== executionId)) throw Error()
                const phase = code(progress.executionState || progress.status)
                const label = '训练任务 #' + taskId + (executionId ? '，轮次 ' + executionId : '')
                if (['stop','stopped','cancelled'].includes(phase)) return done(label + '，已核实停止。')
                if (['failed','completed'].includes(phase)) return done(label + '，原轮次已经结束，最终状态 ' + phase + '。')
                return done(label + '，停止请求已受理，当前状态 ' + (phase || '待核实') + '。可回复“跟踪训练任务 #' + taskId + '”查询终态。')
            } catch {
                guard()
                return done('任务 #' + taskId + ' 的停止请求已返回，终态待核对。' + (result.data === 'stop_requested' ? '工作节点尚需确认停止。' : ''))
            }
        }
        const result = await api.convertModel(taskId)
        return done('任务 #' + taskId + '：' + (result.msg || '服务已接收请求。') + '可查询训练状态核对实际结果。')
    }
    if (flow.op === 'save') {
        if (!task.modelOutputPath || code(task.trainStatus) !== 'completed') return done('本轮 PT 尚未回存，当前无法保存。')
        const name = explicit(flow.original, 'model') || (flow.awaiting === 'name' ? text : '')
        if (!name) { flow.awaiting = 'name'; return response('请为任务 #' + taskId + ' 的已归档模型输入名称。') }
        if (name.length > 120) return response('模型名称最多 120 个字符。')
        guard()
        owner.pending = null
        const model = (await api.createModel({ trainingId: taskId, algorithmId: id(task.algorithmId), modelName: name, modelFormat: 'pt', accuracy: task.accuracy })).data
        if (!model || id(model.trainingId) !== taskId || !id(model.id)) throw Error('未取得可核实的模型回执，请查原任务的模型记录。')
        return done('已保存模型「' + model.modelName + '」#' + model.id + '，版本 ' + model.version + '，来源训练任务 #' + taskId + '。')
    }
}

async function handleDeployment({ api, flow, owner, text, signal, guard, done, select, wait }) {
    if (flow.op === 'deploymentStatus') {
        const pair = owner.attempt
        if (!pair) return done('当前会话还没有已提交的下发记录，请从设备模型部署记录查看原请求。')
        const model = explicit(flow.original,'model'), device = explicit(flow.original,'device')
        if ((model && ![pair.modelId,pair.modelName].includes(model)) || (device && ![pair.deviceId,pair.deviceName].includes(device)))
            return done('目标与本会话原请求不一致，请核对原模型和设备。')
        for (;;) {
            const result = deploymentReceipt((await api.getModelBatch(pair.operationId)).data, pair)
            guard()
            if (!/等待|跟踪/.test(flow.original) || ['SUCCESS','FAILED','UNKNOWN'].includes(result.state))
                return done('设备 ' + pair.deviceId + '，模型 #' + pair.modelId + '，' + result.message)
            await wait(5000)
            guard()
        }
    }
    const models = (await pages(params => api.getDeviceModelCandidates(params), guard)).filter(row => !isAudioAlgorithm(row) && !isAudioAnnotationType(row.annotationType) && row.deployable === true)
    const modelPrompt = !flow.model && select('model', models)
    if (modelPrompt) return modelPrompt
    const catalog = await api.getVideoDeviceCatalog({ signal: signal })
    guard()
    const devices = catalog.devices.filter(row => id(row.deviceId) && row.sources?.some(source => source.protocol === 'VLSTREAM'))
    const devicePrompt = !flow.device && select('device', devices)
    if (devicePrompt) return devicePrompt
    const model = models.find(row => id(row.id) === flow.model.value)
    const device = devices.find(row => row.deviceId === flow.device.value)
    if (!model || !device || String(model.version) !== String(flow.model.row.version))
        return done('原模型版本或设备资格已变化，请重新选择下发。')
    const rows = [...new Set(device.sources.filter(source => source.protocol === 'VLSTREAM').map(source => id(source.rowId)).filter(Boolean))]
    if (rows.length !== 1) return done('该设备的 MQTT 登记记录缺失或不唯一，请先核对业务设备编号。')
    const detail = (await api.getMqttDeviceDetail(rows[0], { silentError: true })).data?.device
    guard()
    checkDeploymentDevice(detail, device.deviceId, rows[0])
    const preview = '模型「' + model.modelName + '」#' + model.id + '，版本 ' + (model.version ?? '未标记') +
        '，目标设备「' + device.deviceName + '」业务 deviceId ' + device.deviceId + '，在线 Hi3519DV500。部署会切换其推理模型和类别。'
    if (!flow.confirm) { flow.confirm = true; return response(preview + '回复“确认下发”向该设备发送部署指令。') }
    if (!/^(?:确认下发|确认执行)$/.test(text)) return response('请回复“确认下发”或“取消”。')
    guard()
    const pair = { modelId: flow.model.value, modelName: model.modelName, deviceId: flow.device.value,
        deviceName: device.deviceName, operationId: crypto.randomUUID() }
    owner.pending = null
    owner.attempt = pair
    try {
        const batch = (await api.submitModelBatch({ operationId: pair.operationId, modelId: pair.modelId, modelType: 'om', deviceIds: [pair.deviceId] })).data
        return done(preview + deploymentReceipt(batch, pair).message + '。可查询下发回执。')
    } catch (error) {
        guard()
        return done('本次下发尚未核实，操作号 ' + pair.operationId + '。请查询下发回执核实原请求。' + (error.message || ''))
    }
}

export function createAssistantTrainingFlow(loadApi, wait = ms => new Promise(resolve => setTimeout(resolve, ms))) {
    let session
    const reset = () => { session = null }
    async function handle(body, allowed, current) {
        const text = clean(body.question), op = intent(text)
        if (session && (session.conversation !== body.conversationId || !current())) reset()
        if (session) {
            try { session.identity.assertCurrent() } catch { reset() }
        }
        const previous = body.requestId && session?.receipts?.get(body.requestId)
        if (previous && current()) return previous.question === text ? previous.result : response('同一请求编号已用于另一条指令，请重新发送。')
        if (session && body.resume === false) session.pending = null
        if ((!op && !session?.pending) || !body.conversationId || !current()) return null
        const api = await loadApi()
        if (!current()) throw Error('对话身份已变化。')
        if (!session) session = { conversation: body.conversationId, identity: api.captureComputeIdentity(), receipts: new Map() }
        const owner = session
        const check = () => {
            owner.identity.assertCurrent()
            if (owner !== session || !current() || body.signal?.aborted) throw Error('原对话已变化，请重新办理。')
        }
        check()
        if (owner.busy) return response('正在办理上一次请求，请等待原操作回执。')
        if (/^(?:取消|取消办理|取消本次办理|不办了|算了)$/.test(text)) { owner.pending = null; return response('已取消本次办理。') }
        if (op) owner.pending = { op, original: text, expires: Date.now() + 300000 }
        const flow = owner.pending
        if (!flow) return null
        if (flow.expires <= Date.now()) { owner.pending = null; return response('原预览已过期，请重新选择。') }
        const deviceFlow = ['dispatch','deploymentStatus'].includes(flow.op)
        const can = () => {
            if (deviceFlow) return allowed('/device-management') || allowed('/algorithm-arrangement')
            if (flow.op === 'modelDetail') return allowed('/algorithm-model') || allowed('/algorithm-training')
            return allowed('/algorithm-training') && (flow.op !== 'save' || allowed('/algorithm-model'))
        }
        if (!can()) { owner.pending = null; return response('当前账号没有办理此项业务的菜单权限。') }
        const guard = () => { check(); if (!can()) throw Error('业务权限已变化，请重新选择。') }
        const done = answer => {
            guard()
            owner.pending = null
            const result = response(answer)
            if (body.requestId) {
                owner.receipts.set(body.requestId, { question:text, result })
                if (owner.receipts.size > 64) owner.receipts.delete(owner.receipts.keys().next().value)
            }
            return result
        }
        const datasets = () => pages(params => api.getAlgorithmAnnotationPage(params), guard)
        const algorithms = () => pages(params => api.getTrainingAlgorithmOptions(params), guard)
        const nodes = async () => {
            const rows = (await api.listComputeSelection(undefined, { waitForHealth: true })).data
            guard()
            if (!Array.isArray(rows)) throw Error('未取得真实算力资源目录。')
            const available = rows.filter(readyNode)
            if (!available.length) {
                const reasons = rows.slice(0, 10).map(row => (row.name || row.id) + '：' +
                    (row.message || row.healthState || row.executionOccupancy || '调度条件未就绪'))
                throw Error('当前没有可调度的算力。' + (reasons.length ? '\n' + reasons.join('\n') : '当前授权算力目录为空。'))
            }
            return available
        }
        const fetchTask = async taskId => {
            const task = (await api.getTrainingTask(taskId)).data
            guard()
            if (!task || id(task.id) !== taskId) throw Error('原训练任务已不可用。')
            return task
        }
        const receipt = async (taskId, query, expectedExecution) => {
            let polls=0
            for (;;) {
                const task = await fetchTask(taskId)
                const progress = (await api.getTrainingStatus(taskId)).data || {}
                guard()
                if (query !== 'status' && ((runConfig(task).cloudJobId || '') !== expectedExecution ||
                    (progress.executionId && progress.executionId !== expectedExecution)))
                    return '训练任务「' + task.taskName + '」已切换执行轮次，请重新查询。'
                if (query === 'conversionStatus') {
                    if (progress.taskId != null && id(progress.taskId) !== taskId) throw Error('收到的进度不属于这个训练任务。')
                    return describeTask(task, progress, {}, true)
                }
                const publication = (await api.getTrainingPublication(taskId)).data || {}
                guard()
                if (progress.taskId != null && id(progress.taskId) !== taskId) throw Error('进度回执的任务编号不匹配。')
                const message = describeTask(task, progress, publication)
                if (code(progress.executionState) === 'archive_pending') {
                    const job = progress.executionId
                    if (typeof job !== 'string' || !job || job !== runConfig(task).cloudJobId)
                        return '未核实原训练执行轮次，请重新查询。'
                    return message + '\n原轮次已暂停回存，等待原付款人确认恢复。无需重新训练。回复“查询执行轮次 #' +
                        job + ' 的归档恢复订单”可核对关联订单。'
                }
                if (query === 'status' || ['failed','stop','stopped','cancelled'].includes(code(task.trainStatus))) return message
                if (query === 'watchConversion' && progress.omConversionPhase==='WAITING_WORKER' && expectedExecution &&
                    progress.executionId===expectedExecution) return message+'\n可稍后再查本轮转换进度，无需重新提交。'
                if (code(task.trainStatus) === 'completed' && task.modelOutputPath && (query === 'watch' ||
                    ['completed','failed','not_required'].includes(code(task.omConversionStatus)))) return message
                if (query==='watchConversion' && ++polls>=12) return message+'\n本次跟踪尚未取得转换终态，请稍后查询。'
                await wait(5000)
                guard()
            }
        }
        const select = (key, rows, fallback) => askChoice(flow, key, rows, text, fallback)
        const target = /(?:训练(?:进度|状态|结果|产物)?|重训|转换模型|保存模型)\s*#(\d+)/.exec(flow.original)?.[1]
        owner.busy = true
        try {
            if (deviceFlow) return await handleDeployment({ api, flow, owner, text, signal:body.signal, guard, done, select, wait })
            if (flow.op === 'modelDetail') return await modelDetail(api, flow, select, guard, done)
            if (flow.op === 'omCatalog') {
                const rows = await pages(params => api.getTrainingPage(params), guard)
                const available = rows.filter(row => typeof row.omModelOutputPath === 'string' && row.omModelOutputPath.trim())
                const inProgress = rows.filter(row => !row.omModelOutputPath && code(row.omConversionStatus) === 'converting').length
                if (!available.length) return done('当前可见的 ' + rows.length + ' 个训练任务都没有登记 OM 文件。' +
                    (inProgress ? '其中 ' + inProgress + ' 个已登记转换请求。' : ''))
                return done('当前可见的训练任务中，有 ' + available.length + ' 个已登记 OM 文件。\n' +
                    available.slice(0, 20).map(row => '· ' + row.taskName).join('\n') +
                    (available.length > 20 ? '\n此处列出前 20 个。' : '') +
                    '\n可以说“下载训练任务「任务名」的 OM 文件”。下载时会核验实际文件。')
            }
            const creating = ['create','train'].includes(flow.op)
            let task
            if (!creating) {
                if (!flow.task) {
                    const previous = /刚才|上次|原任务|这个|本次|这次/.test(flow.original) ? owner.lastTask : null
                    const requested = explicit(flow.original, 'task') || target || previous
                    if (requested && /^\d+$/.test(requested)) {
                        task = await fetchTask(requested)
                        flow.task = option('task', task)
                    } else {
                        const prompt = select('task', await pages(params => api.getTrainingPage(params), guard), requested)
                        if (prompt) return prompt
                    }
                }
                task = task || await fetchTask(flow.task.value)
                const taskId = flow.task.value
                owner.lastTask = taskId
                if (flow.op !== 'start' && flow.op !== 'restart') return await handleExistingTask({ api, flow, owner, text, guard, done, receipt, task, taskId, signal:body.signal })
            }
            const previous = runConfig(task)
            const rerun = flow.op === 'restart' || (flow.op === 'start' && previous.cloudJobId)
            if (rerun && (['training','queued','running','preparing','archiving'].includes(code(task.trainStatus)) ||
                (previous.cloudJobId && code(task.trainStatus) === 'pending') ||
                [task.onnxConversionStatus,task.omConversionStatus].some(s => code(s) === 'converting')))
                return done('原任务仍在训练、排队或转换中，请先核对该轮结果。')
            if (!flow.data) {
                const prompt = select('data', (await datasets()).filter(readyData), task && id(task.datasetId))
                if (prompt) return prompt
            }
            const dataset = (await api.getAlgorithmAnnotationById(flow.data.value)).data
            guard()
            if (!dataset || id(dataset.id) !== flow.data.value || !readyData(dataset)) return done('原数据集已失效或缺少标注，请核对数据集。')
            const compatible = (await algorithms()).filter(a => !isAudioAlgorithm(a) && (a.category?.code ?? a.category ?? a.type) === taskTypes[dataset.annotationType])
            if (!flow.algorithm) {
                if (task && !compatible.some(a => id(a.id) === id(task.algorithmId))) return done('原任务算法与该数据集不匹配，请重新选择数据集。')
                const prompt = select('algorithm', compatible, task && id(task.algorithmId))
                if (prompt) return prompt
            }
            const algorithm = compatible.find(a => id(a.id) === flow.algorithm.value)
            if (!algorithm || (task && id(algorithm.id) !== id(task.algorithmId))) return done('原算法已变化或与任务不匹配，请重新选择。')
            if (creating && !flow.name) {
                flow.name = explicit(flow.original, 'task') || (flow.awaiting === 'name' ? text : null)
                if (!flow.name || flow.name.length > 120) { flow.name = null; flow.awaiting = 'name'; return response('请输入新训练任务的名称（1 至 120 字）。') }
                flow.awaiting = null
            }
            let options = configuration(flow.original, rerun ? previous : {}, task?.epochTotal)
            if (flow.confirm && /^(?:(?:请|把|将|改成|改为|用|换成|轮数|批大小|输入尺寸|图像尺寸|epochs?|batch|imgsize|开启自动|打开自动|关闭自动|取消自动|不要自动)|\d+\s*轮)/i.test(text) &&
                /(?:轮|批大小|输入尺寸|图像尺寸|epochs?|batch|imgsize|自动(?:发布|保存))/i.test(text)) {
                const baseline = flow.options || options
                try {
                    options = configuration(text, {...baseline,...JSON.parse(baseline.extraParams)}, task?.epochTotal, true)
                } catch (error) {
                    flow.invalidOptions = true
                    return response(error.message + '。请重新输入训练参数。')
                }
                flow.invalidOptions = false
                flow.options = options
                flow.confirm = false
            } else if (flow.options) options = flow.options
            if (flow.invalidOptions) return response('上次修改的参数无效。请给出有效设置，或回复“取消”。')
            const create = async () => {
                const result = await api.createTraining({ taskName: flow.name, algorithmId: flow.algorithm.value,
                    datasetId: flow.data.value, epochTotal: options.epochs })
                guard()
                const taskId = id(result?.data)
                if (!/^\d+$/.test(taskId)) throw Error('已发送创建请求，但未收到真实任务 ID。请查询训练任务核实原记录。')
                owner.lastTask = taskId
                return taskId
            }
            if (flow.op === 'create') {
                guard()
                owner.pending = null
                return done('已创建训练任务「' + flow.name + '」#' + await create() + '，可按任务 ID 启动训练。')
            }
            const available = await nodes()
            if (!flow.node) {
                const prompt = select('node',available, rerun && previous.computeNodeId ? String(previous.computeNodeId) : undefined)
                if (prompt) return prompt
            }
            const node = available.find(r => id(r.id) === flow.node.value)
            if (!node) return done('原选算力已不可调度，请重新核对。')
            const source = /算法(?:基础)?权重|算法模型权重/.test(flow.original) ? 'algorithm' :
                rerun && previous.modelSource === 'algorithm' && !/系统(?:基础)?权重/.test(flow.original) ? 'algorithm' : 'preset'
            const reference = /^vls-dataset:\/\/[a-f0-9-]{36}$/i.test(dataset.datasetPath) ? dataset.datasetPath : null
            if (rerun && previous.datasetArtifactRef && previous.datasetArtifactRef !== reference &&
                !/使用当前(?:数据集|训练包)|使用新训练包/.test(flow.original) && !explicit(flow.original,'data'))
                return done('上一轮固定包已经变化。若要使用现在的数据，请说明“重训任务 #' + task.id + '，使用当前训练包”。')
            if (source === 'algorithm' && !algorithm.ptModelFilePath) return done('所选算法缺少可用 PT 权重，请选择系统基础权重重试。')
            const snapshot = fingerprint(dataset, algorithm, node, source) + JSON.stringify([task?.configParams, task?.modelOutputPath, task?.trainStatus])
            if (!flow.confirm) {
                flow.confirm = true
                flow.snapshot = snapshot
                return response('即将' + (rerun || task?.modelOutputPath ? '重新训练并更新原任务产物' : '启动训练') + '「' + (task?.taskName || flow.name) +
                    '」，数据集「' + dataset.annotationName + '」，算法「' + algorithm.name +
                    '」，算力「' + node.name + '」，' + (source === 'algorithm' ? '算法 PT 权重' : '系统基础权重') +
                    '，' + options.epochs + ' 轮，批大小 ' + options.batchSize + '，输入 ' + options.imgSize +
                    '，自动保存模型' + (JSON.parse(options.extraParams).autoPublish ? '开启' : '关闭') +
                    '。' + (reference ? '使用已固定的训练包。' : '启动时冻结并校验本轮训练集和验证集。') +
                    (rerun && previous.cloudJobId ? '确认后将创建新的执行轮次。' : '') +
                    (node.billingType === 'POINTS' ? '使用原付费订单中已开机的节点。' : '') + '回复“确认启动训练”执行。')
            }
            if (!['确认启动训练','确认执行','确认重训'].includes(text)) return response('请回复“确认启动训练”或“取消”。')
            if (flow.snapshot !== snapshot) return done('数据集、算法、算力或训练轮次已变化，请重新核对并确认。')
            let proof
            if (node.requiresClaim || node.billingType === 'POINTS') {
                proof = await api.requireComputePlatformAuthorization()
                guard()
                if (!proof || !api.isComputeAuthorizationCurrent(proof)) return done('未取得当前用户的有效算力授权。')
            }
            guard()
            owner.pending = null
            const taskId = task ? id(task.id) : await create()
            guard()
            if (proof && !api.isComputeAuthorizationCurrent(proof)) return done('任务 #' + taskId + ' 的算力授权已变化，请重新启动。')
            try {
                await api.startCloudTraining(taskId, { ...options, datasetId: flow.data.value, nodeId: flow.node.value, modelSource: source,
                    expectedExecutionId: previous.cloudJobId || '',
                    ...(reference ? { datasetArtifactRef: reference } : {}) }, proof?.platformToken)
                const name = task?.taskName || flow.name
                return done('训练任务「' + name + '」已向算力「' + node.name + '」提交。可回复“跟踪训练任务「' + name + '」”查看归档结果。')
            } catch (error) {
                guard()
                const detail = error?.data || error?.response?.data
                const reason = detail?.msg || detail?.message
                const previewErrors = ['原训练轮次已变化，请重新核对', '原训练轮次配置无法核对',
                    '上一轮训练产物尚未保存为模型，请先保存该轮模型，再重新训练',
                    '任务仍在训练或转换中', '任务已排队或正在运行，请勿重复启动']
                if (previewErrors.includes(reason)) return done('训练任务 #' + taskId + ' 本次启动被业务服务拒绝。' + reason)
                if (Number(detail?.code) >= 400 && Number(detail.code) < 500) return done('训练任务 #' + taskId + ' 本次启动被业务服务拒绝，请核对原任务及当前权限。')
                return done('训练任务 #' + taskId + ' 的启动结果待核实，请查询原任务。')
            }
        } catch (error) {
            guard()
            return done(error.message || '未取得可核实的业务回执，请核对原记录。')
        } finally { owner.busy = false }
    }
    handle.reset = reset
    return handle
}
