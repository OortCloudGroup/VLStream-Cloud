import { allowsModelImport } from './assistantGuidedWorkflow.mjs'

const typeLabels = [
    ['图像分类', 'image_classification'], ['分类模型', 'image_classification'],
    ['目标检测', 'object_detection'], ['物体检测', 'object_detection'], ['检测模型', 'object_detection'],
    ['实例分割', 'instance_segmentation'], ['语义分割', 'semantic_segmentation'],
]
const quotedName = '[「“"]([^」”"\\r\\n]{1,100})[」”"]'
const modelName = new RegExp('(?:模型(?:名称|名字|名)?|命名|取名|名称)(?:改为|设为|叫作|叫做|叫|是|为)?[：:\\s]*' + quotedName)
const algorithmName = new RegExp('算法(?:名称|名)?(?:改为|设为|是|为)?[：:\\s]*' + quotedName)
const unquotedName = /(?:模型名(?:称|字)?|命名|取名)(?:改为|设为|叫|是|为|[：:])\s*([^「“"\s，。、；,;]{1,100})/u
const unquotedAlgorithm = /算法(?:名称|名)?(?:改为|设为|是|为|[：:])\s*(?![#「“"])([^\s，。、；,;]{1,100})/u
const algorithmId = /算法\s*(?:改为|设为|是|为)?\s*(?:编号|ID|#)\s*[：:#]?\s*([1-9]\d{0,18})(?!\d)/i
const unquoted = text => text.replace(/[「“"][^」”"]*[」”"]/g, ' ')

export function startsModelImport(text) {
    const intent = unquoted(text)
    return !/(?:校验|核验|验证|下载).*(?:刚(?:刚|才)?|已(?:经)?|上次)(?:导入|上传)的/.test(intent) && allowsModelImport(text) &&
        /(?:导入|上传|入库|放进模型库|存入模型库)/.test(intent) &&
        !/(?:删除|移除|修改|查看|统计|查询|列出|取消|下载|已经|已成功|刚才|上次).{0,12}(?:导入|上传)/u.test(intent)
}

function importFields(text) {
    const words = unquoted(text)
    const fields = {}
    const type = typeLabels.find(([label]) => words.includes(label))
    if (type) fields.annotationType = type[1]
    const name = modelName.exec(text) || unquotedName.exec(words)
    if (name) fields.name = name[1].trim()
    const algorithm = algorithmName.exec(text) || unquotedAlgorithm.exec(words)
    if (algorithm) fields.algorithmName = algorithm[1].trim()
    const id = algorithmId.exec(words)
    if (id) fields.algorithmId = id[1]
    const version = /版本(?:号)?(?:改为|设为|是|为)?[：:\s]*[Vv]?(-?\d+(?:\.\d+)*)/u.exec(words)
    if (version) fields.version = version[1]
    if (/\bzip\b|压缩包/i.test(words)) fields.mode = 'zip'
    else if (/(?:yaml|yml|类别文件|类别配置|标签文件)/i.test(words)) fields.mode = 'files'
    return fields
}

const reply = (answer, extra = {}) => ({data:{answer, tools:[], sources:['算法模型'], ...extra}})

// File handles stay in the picker. Conversation state contains only the fields the user supplied.
export function createModelImportFlow() {
    let draft
    return (body, ctx) => {
        const text = body.question.trim()
        const start = startsModelImport(text)
        if (!start && (!body.resume || draft?.conversation !== body.conversationId)) return null
        if (!ctx.current() || !ctx.allowed('/algorithm-model')) {
            draft = undefined
            return reply('当前账号无法访问算法模型。')
        }
        if (/^(?:取消(?:本次)?(?:导入|操作|办理)?|算了)[。！!]?$/u.test(text)) {
            draft = undefined
            return reply('已取消本次模型导入。')
        }
        const fields = importFields(text)
        if (start && text === '导入已有模型' && ['zip','files'].includes(ctx.pickerMode)) fields.mode = ctx.pickerMode
        const fieldReply = /^(?:改用|改成|换成|类型|模型|所属算法|目标算法|算法|名称|命名|取名|版本|用|文件|ZIP|PT|图像分类|目标检测|物体检测|实例分割|语义分割)/i.test(text)
        if (!start && (!fieldReply || /[？?]|如何|怎么|为什么|不想|不要|吗[。！!]?$/u.test(unquoted(text)) || !Object.keys(fields).length)) {
            draft = undefined
            return null
        }
        if (start) draft = {conversation:body.conversationId, values:{}}
        if (fields.algorithmName || fields.algorithmId) {
            delete draft.values.algorithmName
            delete draft.values.algorithmId
        }
        Object.assign(draft.values, fields)
        return reply('请选择本地 PT 和对应类别 YAML，或包含这两个文件的 ZIP。可在导入表单核对模型类型、所属算法、名称和版本。', {
            modelImport:{...draft.values},
        })
    }
}

export function modelImportReceiptText(receipt) {
    if (!/^[1-9]\d{0,18}$/.test(receipt?.id) || typeof receipt.id !== 'string' ||
        !/^[1-9]\d{0,18}$/.test(receipt.algorithmId) || typeof receipt.algorithmId !== 'string' ||
        typeof receipt.name !== 'string' || !receipt.name.trim() || !/^[1-9]\d*$/.test(receipt.version)) return ''
    return '模型「' + receipt.name + '」已导入并核对，版本 V' + receipt.version +
        '，模型 #' + receipt.id + '，所属算法 #' + receipt.algorithmId + '。'
}
