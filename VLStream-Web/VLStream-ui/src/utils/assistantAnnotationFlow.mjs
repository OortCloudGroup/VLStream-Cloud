import { withReplyChoices, annotationTaskMenu } from './assistantReplyPresentation.mjs'
import { startsPredictionList } from './assistantPredictionReview.mjs'
import { annotationRound, sameAnnotationRound, bulkAnnotationReceipt } from './assistantAnnotationReceipt.mjs'
import { annotationComputeNodes } from './trainingComputeQueue.mjs'
import { pageSelection } from './assistantShareDecisions.mjs'
const reply = answer => ({ data: { answer, tools: [], sources: ['VLS 智能标注'] } })
const menus = { llm:'/llm-smart-annotation', active:'/smart-annotation', model:'/smart-annotation' }
const modes = { llm:'大模型标注', active:'主动学习', model:'指定模型标注' }
const id = value => typeof value === 'string' ? value : Number.isSafeInteger(value) ? String(value) : ''
const confirmed = /^(?:确认执行|确认|确定执行)[。！]?$/
const promptField = /(?:标注要求|提示词)(?:改为|改成|设为|是|为)?\s*[：:]?\s*[「“"]([^」”"]*)[」”"]/u
const unquoted = text => text.replace(/[「“"][^」”"]*[」”"]/gu, ' ')
const sameMode = (expected, actual) => expected === 'compute' ? ['active','model'].includes(actual) : actual === expected
const assessmentOnly = /不要|无需|不必|别(?:再|帮|替|确认|提交|保存|重试|重跑|标注)|不想|暂缓|拒绝|如何|怎么|为什么|能否|是否|如果|假如|[？?]|吗[。！!]?$/u
const qualityFields = [
    { label:'试标', key:'llmPilotSize', pattern:/试标\s*(?:最多|数量|上限|共)?\s*[:：为]?\s*(-?\d+(?:\.\d+)?)\s*张/, min:1,max:50 },
    { label:'抽检', key:'llmReviewPercent', pattern:/抽检\s*(?:比例)?\s*[:：为]?\s*(-?\d+(?:\.\d+)?)\s*[%％]/, min:0,max:100 },
    { label:'阈值', key:'confidence', pattern:/阈值\s*[:：为]?\s*(-?\d+(?:\.\d+)?)(?![\d.%％])/, min:0.05,max:0.95 },
]
function qualityOptions(input, previous = {llmPilotSize:10,llmReviewPercent:5,confidence:0.5}) {
    input = unquoted(input)
    const options = {...previous}
    let requested = false
    if (/(?:关闭|跳过|禁用|不做)试标|试标\s*0\s*张/u.test(input)) {
        options.llmPilotSize = 0
        requested = true
        input = input.replace(/(?:关闭|跳过|禁用|不做)试标|试标\s*0\s*张/gu, '')
    }
    for (const field of qualityFields) {
        const match = input.match(field.pattern)
        if (!match) {
            const hasValue = field.label === '试标' ? /试标\s*(?:最多|数量|上限|共|[0-9一二两三四五六七八九十])/.test(input) : input.includes(field.label)
            if (hasValue) return {error:'请用“试标 1 张、抽检 5%、阈值 0.5”的格式输入。'}
            continue
        }
        requested = true
        const value = Number(match[1])
        if (value < field.min || value > field.max || (field.key !== 'confidence' && !Number.isInteger(value)))
            return {error:field.label + '的取值范围为 ' + field.min + ' 至 ' + field.max + '。'}
        options[field.key] = value
    }
    return {options, requested}
}
function previewVision(f) {
    const q = f.quality
    const bounds = f.configuration.llmQualitySupported === true
        ? (q.llmPilotSize ? '先试标最多 ' + q.llmPilotSize + ' 张，等待复查' : '直接处理全部可用未标图片') + '；正式阶段抽检 ' + q.llmReviewPercent + '%。'
        : '此服务会处理所有可用未标图片。'
    return reply('为「' + f.dataset + '」创建「' + f.name + '」。将图片交给「' + f.provider.name + '」的 ' +
        f.model.name + (f.provider.visionProvider ? ' 进行免费视觉标注。预测阈值 ' : ' 进行标注，使用租户模型额度。预测阈值 ') + q.confidence + '。' + bounds +
        (f.prompt ? '标注要求「' + f.prompt + '」。' : '') + '回复“确认执行”继续。')
}
function computeOptions(text, previous = {confidence:0.25,epochs:20,reviewSize:50}) {
    const command = unquoted(text)
    const options = {...previous}
    const values = [
        ['confidence', /阈值/u, /阈值\s*[：:为]?\s*(-?\d+(?:\.\d+)?)(?![\d.%％])/u, 0.05, 0.95],
        ['epochs', /epoch|训练\s*[+-]?[\d.]+\s*轮|训练轮数/iu, /(?:epochs?\s*[：:=为]?\s*(-?[\d.]+)|训练(?:轮数)?\s*[：:为]?\s*(-?[\d.]+))(?![\d.eＥ%％])/iu, 1, 100],
        ['reviewSize', /难例/u, /难例(?:数量)?\s*[：:为]?\s*(-?[\d.]+)(?![\d.eＥ%％])|(?<![\d.eE+-])(-?[\d.]+)\s*张难例/u, 1, 500],
    ]
    for (const [key, mentioned, format, min, max] of values) {
        if (!mentioned.test(command)) continue
        const match = format.exec(command)
        const value = Number(match?.[1] ?? match?.[2])
        if (!Number.isFinite(value) || (key !== 'confidence' && !Number.isInteger(value)) || value < min || value > max)
            return {error:'请按“阈值 0.25、训练 20 轮、难例 50 张”的格式填写。阈值范围为 0.05 至 0.95，训练为 1 至 100 轮，难例为 1 至 500 张。'}
        options[key] = value
    }
    return {options}
}
function previewCompute(f) {
    return reply('为「' + f.dataset + '」创建「' + f.name + '」，使用「' + f.base.name + '」 #' + f.base.key +
        '，在 ' + f.node.name + ' 运行' + modes[f.mode] + '。预测阈值 ' + f.compute.confidence + '，' +
        (f.mode === 'active' ? '每轮训练 ' + f.compute.epochs + ' 个 epoch、检查 ' + f.compute.reviewSize + ' 张难例，' : '') +
        (f.node.billing === 'POINTS' ? '使用已有付费占用。' : '占用所选算力。') + '回复“确认执行”继续。')
}
const descriptions = {
    status:'查看进度', cancel:'取消剩余处理，保留已确认标注', finish:'完成任务并保存数据集版本',
    more:'继续处理剩余图片，可能产生模型调用费用', retry:'重试失败的处理，可能产生算力或模型调用费用',
    next:'用已确认标注训练下一轮并占用算力', apply:'批量保存通过校验的标注，需逐图复核的样本继续待审',
    pilot:'按新的标注要求重新处理同一批试标图片，使用租户模型额度',
}
function intent(question) {
    if (startsPredictionList(question)) return null
    const text = question.trim().replace(/^(?:我想|我要|请|麻烦)?(?:帮我)?/, '').replace(/^使用/, '用')
    const command = unquoted(text)
    const namedModel = /(?:用|使用|选择)(?:已有|指定)?模型\s*(?:#\s*\d+|\s).{0,80}(?:预标注|标注数据集|自动标注)/u.test(command)
    const pilot = /(?:重新试标|再试标|重做试标|重跑试标|重试试标|重新做试标|试标.{0,5}(?:再试一次|重跑一次))/u.test(command)
    if ((!namedModel && !pilot && !/大模型标注|视觉模型试标|智能标注|主动学习|指定模型标注/.test(command)) ||
        assessmentOnly.test(command) || /禁止|然后|顺便|同时/.test(command)) return null
    const next = /^(?:继续|开始|进入|启动).*下一轮/.test(command)
    const action = pilot ? 'pilot' : next ? 'next' : namedModel || /^(?:为|给)数据集\s*(?:#\d+\s*)?(?:创建|新建|启动)/.test(command) || /^(?:创建|新建|开始|启动|用)/.test(command) ? 'create' :
        /^(?:查询|查看|跟踪|核对)/.test(command) ? 'status' : /^(?:取消|停止)/.test(command) ? 'cancel' :
        /^完成/.test(command) ? 'finish' : /^重试/.test(command) ? 'retry' :
        /^继续.*(?:批量|剩余图片)/.test(command) ? 'more' :
        /^(?:保存|批量确认).*标注/.test(command) ? 'apply' : ''
    if (!action || action === 'apply' && /本页|这页|选中|第.+张|其中|仅|只(?:要|选|保存|确认)|这张|一张/u.test(command)) return null
    const mode = /大模型标注|视觉模型试标/.test(command) || pilot && !/主动学习|智能标注|指定模型/.test(command) ? 'llm' :
        /主动学习/.test(command) ? 'active' : namedModel || /指定模型标注/.test(command) ? 'model' : 'compute'
    if (action === 'pilot' && mode !== 'llm') return null
    return { action, mode, text }
}
export const startsAnnotationFlow = text => Boolean(intent(text))
function selected(rows, input) {
    const key = input.replace(/^#/, '')
    const exact = rows.filter(r => r.key === key || r.name === input || r.sourceId === key)
    return exact.length === 1 ? exact[0] : null
}
function choose(flow, stage, rows, message) {
    flow.stage = stage
    flow.options = rows.filter(r => r.key && r.name)
    if (!flow.options.length) return reply(message+' 当前没有可选项。')
    return withReplyChoices(reply(message+'\n'+flow.options.map(r=>r.name+' #'+r.key).join('\n')),message,
        flow.options.map(r=>({label:r.name,value:stage==='mode'?r.key:'#'+r.key})))
}
function summary(detail) {
    const task = detail.task
    const counts = detail.counts
    return '标注任务「' + task.taskName + '」 #' + id(task.id) + ' 当前状态 ' + task.taskState +
        '。已预测 ' + (detail.round?.predictedCount ?? '待核实') + ' 张，已确认 ' + (counts ? counts.ACCEPTED ?? 0 : '待核实') +
        ' 张，待确认 ' + (counts ? counts.PENDING ?? 0 : '待核实') + ' 张。' +
        (task.mode === 'llm' && detail.round ? ' 本轮处理失败 '+(detail.round.llmFailedCount ?? '待核实')+' 张。' : '') +
        (task.mode === 'llm' && task.taskState === 'PILOT_REVIEW' && detail.round?.llmFailedCount > 0 &&
            detail.round.predictedCount === 0 ? '本轮试标没有生成可审核的预测。请核对失败图片后再决定是否重试。' : '') +
        (task.errorMessage ? ' 原因：' + task.errorMessage : '')
}
function pilotPreview(f) {
    f.stage = 'confirm'
    return reply('大模型标注任务「' + f.taskName + '」 #' + f.taskId + ' 第 ' + f.target.roundNumber +
        (f.visionProvider ? ' 轮将使用内置视觉模型免费重试原试标图片。' : ' 轮将对原试标图片重新调用模型，使用租户模型额度。') + (f.prompt ? '标注要求「' + f.prompt + '」。' : '使用默认标注要求。') +
        '试标结果供检查。回复“确认执行”继续。')
}
async function failedImageSummary(api, target, signal) {
    let page
    try {
        page = await api.smartPredictions(target.taskId, {page:1,state:'FAILED'}, signal)
    } catch {
        return '暂时无法读取本轮失败图片的明细。'
    }
    const rows = page?.records
    if (!Array.isArray(rows) || !rows.length || rows.some(({candidate:c}={}) =>
        id(c?.taskId) !== target.taskId || id(c?.roundId) !== target.roundId || c.reviewState !== 'FAILED'))
        return '本轮失败明细已变化，请重新查询任务。'
    const reasons = [
        [/无法处理本轮图片或模型结果/, '处理图片或解析模型结果时失败，服务未记录具体出错步骤。'],
        [/读取或解码本轮图片失败/, '无法读取或解码图片，请检查原图是否能打开。'],
        [/尺寸与本轮快照不一致/, '原图尺寸与本轮记录不一致。'],
        [/提供商暂不可用，本张图片未提交/, '提供商暂不可用，这张图没有提交。'],
        [/授权|凭据/, '服务报告了授权问题，请检查本租户的模型授权。'],
        [/超时/, '请求超时，模型可能已经处理，请先核对调用记录。'],
        [/额度|余额/, '服务报告了额度问题，请检查模型账户额度。'],
    ]
    return '失败图片（最多展示 3 张）\n' + rows.slice(0,3).map(({imageName,candidate},i) => {
        const reason = reasons.find(([pattern])=>pattern.test(candidate.reviewError || ''))
        const stage = /^标注失败步骤：(校验模型授权|核对任务快照|读取原图|校验原图尺寸|准备标注请求|等待模型服务返回|复查模型授权|解析模型结果)$/.exec(candidate.reviewError || '')
        if (stage) return (i+1)+'. '+(imageName || '未命名图片')+'：在「'+stage[1]+'」时失败。'
        return (i+1)+'. '+(imageName || '未命名图片')+'：'+(reason?.[1] || '没有可确认的具体原因，请在任务详情核对失败记录。')
    }).join('\n')
}
function chooseNodes(flow, rows) {
    const eligible = annotationComputeNodes(rows, flow.base).filter(n => n.schedulable)
    return choose(flow,'node',eligible.map(n=>({key:id(n.id),name:n.name,billing:n.billingType})),
        flow.base.requiresExclusiveCompute ? '导入的 PT 需要可运行自有权重的专属实例。请选择算力节点。' : '选择当前已获准执行的算力节点。')
}
export function createAssistantAnnotationFlow(loadApi) {
    let active
    return async (body, ctx) => {
        const text = body.question.trim()
        const start = intent(text)
        if (!body.resume || active?.conversation !== body.conversationId || active?.expires <= Date.now()) active = null
        if (start) {
            active = { ...start, conversation:body.conversationId, expires:Date.now() + 300000, stage:'begin' }
            if (start.mode === 'llm' && start.action === 'create') {
                const settings = qualityOptions(text)
                if (settings.error) { active = null; return reply(settings.error) }
                active.quality = settings.options
                active.requestedQuality = settings.requested
            } else if (start.action === 'create') {
                const settings = computeOptions(text)
                if (settings.error) { active = null; return reply(settings.error) }
                active.compute = settings.options
            }
            if (start.mode === 'llm') active.prompt = promptField.exec(text)?.[1]?.trim()
            if (start.mode === 'model' && start.action === 'create')
                active.requestedModel = /(?:指定|已有|使用|用)?模型\s*[#＃]([1-9]\d{0,18})(?!\d)/u.exec(unquoted(text))?.[1]
        }
        const f = active
        if (!f) return null
        const permitted = () => ctx.allowed(menus[f.mode] || menus.active)
        const check = () => { if (f !== active || !ctx.current() || !permitted()) throw Error('当前账号、页面权限或对话已变化。') }
        if (!permitted()) { active = null; return reply('当前账号无权办理此类标注任务。') }
        if (/^(?:取消|算了|停止办理)$/.test(text)) { active = null; return reply('已取消本次办理。') }
        const api = await loadApi()
        check()
        if (f.stage === 'begin' && f.action === 'create') {
            if (f.mode === 'compute') return choose(f, 'mode', ['active','model'].map(key => ({key,name:modes[key]})), '选择标注方式。')
            f.stage = 'dataset'
        } else if (f.stage === 'mode') {
            const pick = selected(f.options, text)
            if (!pick) return reply('请回复“主动学习”或“指定模型标注”。')
            f.mode = pick.key
            f.stage = 'dataset'
        }
        if (f.stage === 'dataset') {
            const named = start?.text.match(/数据集[「“"]([^」”"]+)[」”"]|数据集\s*#(\d+)/)
            const value = named ? named[1] || '#' + named[2] : start || ['active','model'].includes(text) || Object.values(modes).includes(text) ? '' : text
            const listing = await api.listDataProjects({ keyword: value.startsWith('#') ? '' : value, size:20, page:1,
                includeGeneratedStatus:f.mode === 'active', includeLlmAnnotationStatus:f.mode === 'llm' })
            check()
            let project
            if (/^#[1-9]\d{0,18}$/.test(value)) {
                project = await api.getDataProject(value.slice(1))
                check()
                if (id(project?.id) !== value.slice(1)) throw Error('数据集编号与请求不一致。')
            } else {
                const matches = listing.records.filter(r => r.annotationName === value)
                if (matches.length === 1 && Number(listing.total) <= listing.records.length) project = matches[0]
            }
            if (!project) return withReplyChoices(reply('请回复数据集的完整名称或 #编号。\n' + listing.records.map(r => r.annotationName + ' #' + r.id).join('\n')),'请选择数据集。',listing.records.filter(r=>id(r.id)).map(r=>({label:r.annotationName,value:'#'+id(r.id)})))
            f.datasetId = id(project.id)
            if (!f.datasetId) throw Error('数据集缺少可核实的编号。')
            f.dataset = project.annotationName
            f.configuration = await api.smartOptions(f.datasetId, f.mode === 'active')
            check()
            const opts = f.configuration
            if (f.mode === 'active') {
                const gaps = []
                if (opts.datasetGenerated !== true) gaps.push('训练包尚未就绪，请在数据集管理中生成当前版本的训练包')
                if (Array.isArray(opts.labelCounts) && !opts.labelCounts.length) gaps.push('数据集还没有可用标签')
                if (opts.datasetGenerated === true && (!Array.isArray(opts.labelCounts) || ![opts.minBoxesPerLabel,opts.minUnlabeledImages,opts.unlabeled].every(n=>Number.isInteger(n) && n>=0))) gaps.push('当前服务未返回完整的准入统计，请稍后重试')
                if (Number.isInteger(opts.unlabeled) && Number.isInteger(opts.minUnlabeledImages) && (opts.unlabeled < opts.minUnlabeledImages || opts.unlabeled < 1))
                    gaps.push('当前未标图片 ' + (opts.unlabeled ?? '未知') + ' 张，至少需要 ' + (opts.minUnlabeledImages ?? '待核实') + ' 张')
                for (const label of opts.labelCounts || []) {
                    if (!(Number(label.count) >= Number(opts.minBoxesPerLabel)))
                        gaps.push('标签「' + (label.name || '未命名') + '」已有 ' + (label.count ?? '未知') + ' 个种子标注，至少需要 ' + (opts.minBoxesPerLabel ?? '待核实') + ' 个')
                }
                if (gaps.length) return reply('「' + f.dataset + '」暂不能开始主动学习。\n' + gaps.join('。\n') +
                    '。\n可补齐后回复原数据集编号重试，也可直接回复其他数据集的完整名称或 #编号。')
            }
            if (!opts.labelCounts?.length || !(opts.unlabeled > 0)) { active = null; return reply('所选数据集需要至少一个标签和一张可用的未标图片。') }
            if (f.mode === 'llm') {
                if (f.requestedQuality && !opts.llmQualitySupported) { active = null; return reply('当前服务无法核实指定的标注质检参数，任务未提交。') }
                const providers = await api.listSmartLlmProviders()
                check()
                return choose(f,'provider',providers.map(p => ({key:id(p.id),name:p.name,visionProvider:p.visionProvider})), '请选择已授权的视觉模型提供商。')
            }
            const sources = (opts.sources || []).filter(s=> f.mode === 'active' || s.type !== 'algorithm')
                .map(s=>({key:s.type + ':' + s.id,name:s.name || '系统基础模型',type:s.type,sourceId:id(s.id),
                    requiresExclusiveCompute:s.requiresExclusiveCompute === true}))
            if (f.requestedModel) {
                f.base = sources.find(s => s.type === 'model' && s.sourceId === f.requestedModel)
                if (f.base) {
                    const nodes = (await api.listComputeSelection()).data
                    check()
                    return chooseNodes(f, nodes)
                }
            }
            return choose(f,'base',sources, f.requestedModel ? '指定的模型不在此数据集可用的模型中，请重新选择。' : '请选择标注的基础模型。')
        }
        if (f.stage === 'provider' || f.stage === 'base') {
            const pick = selected(f.options,text)
            if (!pick) return reply('请回复列表中的准确名称或 #编号。')
            if (f.stage === 'provider') {
                f.provider = pick
                const names = await api.listSmartLlmModels(pick.key)
                check()
                return choose(f,'model',names.map(name=>({key:name,name})), '请选择可用于标注的视觉模型。')
            }
            f.base = pick
            const nodes = (await api.listComputeSelection()).data
            check()
            return chooseNodes(f, nodes)
        }
        if (f.stage === 'model' || f.stage === 'node') {
            const pick = selected(f.options,text)
            if (!pick) return reply('请从当前目录选择完整名称或 #编号。')
            f[f.stage] = pick
            f.stage = 'name'
            return reply('这次标注任务叫什么名字？')
        }
        if (f.stage === 'name') {
            if (text.length > 80) return reply('请将任务名称控制在 80 个字以内。')
            f.name = text
            f.stage = 'confirm'
            if (f.mode === 'llm') {
                return previewVision(f)
            }
            return previewCompute(f)
        }
        if (f.action !== 'create' && (f.stage === 'begin' || f.stage === 'task')) {
            const ids = start ? [...unquoted(text).matchAll(/[#＃]\s*([1-9]\d{0,18})(?!\d)/g)].map(match => match[1]) :
                [text.match(/^[#＃]([1-9]\d{0,18})$/)?.[1]].filter(Boolean)
            if (ids.length !== 1) {
                const next=text==='下一页', prev=text==='上一页'
                if (start || next || prev) {
                    if (next && !f.more || prev && f.page<=1) return annotationTaskMenu(reply,f,'已到页边界。')
                    const pageNo=start?1:f.page+(next?1:-1)
                    const page = await api.listSmartTasks({page:pageNo,mode:f.mode === 'llm' ? 'llm':'compute'})
                    check()
                    f.page=pageNo
                    f.more=pageNo*20<Number(page.total)
                    f.rows=page.records.filter(t=>id(t.id) && t.taskName && sameMode(f.mode,t.mode))
                    f.stage='task'
                    if (!start || f.action!=='status' || ids.length || f.more) return annotationTaskMenu(reply,f)
                }
                const named=start ? /[「“"]([^」”"]+)[」”"]/.exec(text)?.[1] : text.replace(/^[「“"]([^」”"]+)[」”"]$/,'$1')
                const matches=f.rows.filter(t=>t.taskName===named)
                const pos=start?0:pageSelection(text.replace(/^选(?!择)/,'').replace(/(?:条|个任务)$/,'个'))
                const chosen=pos ? f.rows[pos-1] : matches.length===1 ? matches[0] : null
                if (!chosen) return annotationTaskMenu(reply,f,matches.length>1?'有同名任务，请按列表序号选择。':pos?'这个序号不在本页。':named?'本页没有找到唯一匹配的任务。':'')
                ids.splice(0,ids.length,id(chosen.id))
            }
            f.taskId = ids[0]
            const detail = await api.getSmartTask(f.taskId)
            check()
            if (id(detail.task?.id) !== f.taskId || !sameMode(f.mode,detail.task.mode)) throw Error('任务编号或标注方式不匹配。')
            const target = annotationRound(detail)
            if (f.action === 'status') {
                let extra = ''
                if (target?.mode === 'llm' && detail.round.llmFailedCount > 0) {
                    extra = '\n'+await failedImageSummary(api,target,ctx.signal)
                    check()
                }
                active = null
                if (target && (['CONFIRMING','AUTO_CONFIRMING'].includes(detail.task.taskState) ||
                    detail.task.taskState === 'REVIEW' && (detail.task.bulkTotal > 0 || detail.task.bulkError)))
                    return bulkReply(target,detail)
                return reply(summary(detail)+extra)
            }
            f.taskState = detail.task.taskState
            f.roundNumber = detail.task.roundNumber
            f.target = target
            f.visionProvider = detail.task.mode === 'llm' && id(detail.task.sourceId) === '-1'
            f.taskName = detail.task.taskName
            if (f.action === 'finish') {
                if (f.taskState !== 'REVIEW' || !target || !/^[a-f0-9]{64}$/.test(detail.finishReviewRevision || '')) {
                    active = null
                    return reply('请核对任务已进入审核，且服务支持在完成前校验审核进度。')
                }
                f.finishReviewRevision = detail.finishReviewRevision
            }
            if (['apply','next','more','pilot'].includes(f.action) && !target) {
                active = null
                return reply('未核实原任务、数据集和当前轮次，请重新查询任务详情。')
            }
            if (['next','more','pilot'].includes(f.action) && detail.roundActionGuards !== true) {
                active = null
                return reply('当前标注服务尚不支持按预览轮次提交此操作。')
            }
            if (f.action === 'apply' && f.taskState !== 'REVIEW') {
                active = null
                return ['CONFIRMING','AUTO_CONFIRMING'].includes(f.taskState) ? bulkReply(target,detail) : reply('当前任务未进入正式审核。')
            }
            if (f.action === 'finish' && detail.task.mode === 'llm' && detail.pendingSpotChecks > 0) {
                active = null
                return spotCheckReply(f.taskId, detail.pendingSpotChecks)
            }
            if (f.action === 'next' && (target.mode !== 'active' || f.taskState !== 'REVIEW' ||
                detail.pendingHard > 0 || !detail.counts?.ACCEPTED || f.roundNumber >= detail.maxRounds)) {
                active = null
                return reply('下一轮主动学习需要已确认的样本、本轮难例均已处理，且尚未达到轮次上限。')
            }
            if (f.action === 'next') {
                // Later rounds may reuse reviewed samples without regenerating the initial training package.
                const options = await api.smartOptions(String(detail.task.datasetId), false)
                check()
                if (!Number.isSafeInteger(options?.unlabeled) || options.unlabeled < 1) {
                    active = null
                    return reply(options?.unlabeled === 0
                        ? '当前数据集已没有未标图片，未启动下一轮。可先导入新的未标图片后继续学习，也可回复“完成主动学习任务 #' + f.taskId + '”查看完成预览。'
                        : '未能核实未标图片数量，请重新查询任务。')
                }
                const nodes = (await api.listComputeSelection()).data
                check()
                const bound = id(detail.task.computeNodeId)
                if (!bound || !Array.isArray(nodes) || !nodes.some(node=>id(node.id)===bound && node.schedulable===true)) {
                    active = null
                    return reply('原任务绑定的算力节点尚未就绪，未启动下一轮。请在算力管理核对节点状态后重试。')
                }
            }
            if (f.action === 'more' || f.action === 'pilot') {
                if (target.mode !== 'llm' || f.taskState !== 'PILOT_REVIEW' || f.action === 'more' && detail.canContinueLlm !== true) {
                    active = null
                    return reply('请先核对试标任务状态和候选结果。')
                }
                f.oldPrompt = detail.task.llmPrompt ?? ''
                if (f.action === 'pilot') {
                    if (f.prompt !== undefined) return pilotPreview(f)
                    f.stage = 'prompt'
                    return reply('请说明这次试标的标注要求，或回复“沿用原要求”。将重试原来的一批图片。')
                }
            }
            f.stage = 'confirm'
            if (f.action === 'more') {
                const remaining = detail.counts?.DEFERRED ?? (detail.counts && !Object.hasOwn(detail.counts,'DEFERRED') ? 0 : null)
                const scope = Number.isSafeInteger(remaining) && remaining >= 0
                    ? '未试标图片还有 ' + remaining + ' 张。' : '未能核实剩余图片数量。'
                return reply(summary(detail) + '\n' + scope + '继续后进入正式处理。' + (f.visionProvider ? '内置视觉模型免费，' : '剩余图片可能消耗模型额度，') + '符合条件且未抽中的预测可自动写入正式标注；试标、低置信度和待抽检图片仍需复查。回复“确认执行”继续。')
            }
            const impact = f.action === 'finish' && Number(detail.counts?.PENDING) > 0
                ? '还有 ' + detail.counts.PENDING + ' 张候选待审核。这些预测不会写入正式标注，完成后不能再在此任务中审核。' : ''
            const scope = f.action === 'finish' ? '版本会保留当前数据集工作集中的样本和已有正式标注。跳过图片不会新增标注。' : ''
            return reply(summary(detail) + '\n将' + (f.visionProvider && f.action === 'retry' ? '使用内置视觉模型免费重试失败图片' : descriptions[f.action]) + '。' + scope + impact + '回复“确认执行”继续。')
        }
        if (f.stage === 'prompt') {
            f.prompt = text === '沿用原要求' ? f.oldPrompt : (promptField.exec(text)?.[1] ?? text).trim()
            return pilotPreview(f)
        }
        if (f.stage === 'confirm' && f.action === 'pilot' && promptField.test(text)) {
            f.prompt = promptField.exec(text)[1].trim()
            return pilotPreview(f)
        }
        if (f.stage === 'confirm' && f.action === 'create' && f.mode === 'llm' && promptField.test(text)) {
            f.prompt = promptField.exec(text)[1].trim()
            if (!/试标|阈值|抽检/.test(unquoted(text))) return previewVision(f)
        }
        if (f.stage === 'confirm' && f.action === 'create' && f.mode === 'llm' && /试标|阈值|抽检/.test(unquoted(text))) {
            if (!f.configuration.llmQualitySupported) { active = null; return reply('当前服务无法核实指定的标注质检参数，任务未提交。') }
            const settings = qualityOptions(text,f.quality)
            if (settings.error || !settings.requested) return reply(settings.error || '请用“试标 1 张、抽检 5%、阈值 0.5”的格式输入。')
            f.quality = settings.options
            return previewVision(f)
        }
        if (f.stage === 'confirm' && f.action === 'create' && f.mode !== 'llm' && /阈值|epoch|训练轮数|训练\s*[+-]?[\d.]+\s*轮|难例/iu.test(unquoted(text))) {
            const settings = computeOptions(text,f.compute)
            if (settings.error) return reply(settings.error)
            f.compute = settings.options
            return previewCompute(f)
        }
        if (f.stage !== 'confirm' || !confirmed.test(text)) { active = null; return null }
        check()
        active = null
        if (f.action === 'create') {
            const payload = { datasetId:f.datasetId, taskName:f.name, mode:f.mode }
            if (f.mode === 'llm') {
                Object.assign(payload, {providerId:f.provider.key, modelName:f.model.name, confidence:f.quality.confidence, prompt:f.prompt || ''})
                if (f.configuration.llmQualitySupported) Object.assign(payload,f.quality)
            } else {
                const options = await api.smartOptions(f.datasetId, f.mode === 'active')
                const source = options?.sources?.find(s => s.type === f.base.type && id(s.id) === f.base.sourceId && s.name === f.base.name)
                if (!ctx.current() || !permitted()) throw Error('当前登录身份或权限已变化。')
                if (!source) return reply('所选模型已变化或当前账号不可使用，请重新选择模型。')
                const nodes = (await api.listComputeSelection()).data
                if (!ctx.current() || !permitted()) throw Error('当前登录身份或权限已变化。')
                if (!annotationComputeNodes(nodes,source).some(n => id(n.id) === f.node.key && n.schedulable && n.billingType === f.node.billing))
                    return reply('所选算力的就绪状态或使用条件已变化，请重新选择算力节点。')
                Object.assign(payload,{ computeNodeId:f.node.key, sourceType:f.base.type, sourceId:f.base.sourceId, ...f.compute })
            }
            const task = await api.createSmartTask(payload)
            f.taskId = id(task?.id)
            if (!f.taskId) throw Error('未取得创建回执，请查询标注任务列表。')
        } else {
            const detail = await api.getSmartTask(f.taskId)
            if (!ctx.current() || !permitted()) throw Error('当前登录身份或权限已变化。')
            if (id(detail.task?.id) !== f.taskId || !sameMode(f.mode,detail.task.mode) || detail.task.taskState !== f.taskState || detail.task.roundNumber !== f.roundNumber)
                return reply('任务已进入不同状态或轮次，请重新查询进度。')
            if (f.target && !sameAnnotationRound(f.target, detail)) return reply('未核实同一轮标注结果，请重新查询进度。')
            if (['next','more','pilot'].includes(f.action) && (detail.roundActionGuards !== true ||
                (f.oldPrompt !== undefined && (detail.task.llmPrompt ?? '') !== f.oldPrompt))) return reply('标注服务或试标要求已变化，请重新核对任务。')
            if (f.action === 'finish' && detail.task.mode === 'llm' && detail.pendingSpotChecks > 0)
                return spotCheckReply(f.taskId, detail.pendingSpotChecks)
            if (f.action === 'apply') {
                await api.confirmAllSmartPredictions(f.taskId, f.target.roundId)
            } else if (f.action === 'next') {
                await api.nextSmartRound(f.taskId, f.target.roundId)
            } else if (f.action === 'more' || f.action === 'pilot') {
                const parameters = {expectedRoundId:f.target.roundId, expectedPrompt:f.oldPrompt}
                if (f.action === 'pilot') await api.rerunSmartLlmPilot(f.taskId, {...parameters,prompt:f.prompt})
                else await api.continueSmartLlm(f.taskId, parameters)
            } else if (f.action === 'finish') {
                if (detail.finishReviewRevision !== f.finishReviewRevision) return reply('审核进度已变化，请重新预览完成操作。')
                f.versionReceipt = await api.finishSmartTask(f.taskId, f.finishReviewRevision)
            } else {
                const operations = {cancel:api.cancelSmartTask,retry:api.retrySmartTask}
                await operations[f.action](f.taskId)
            }
        }
        if (!ctx.current() || !permitted()) throw Error('当前登录身份或权限已变化。')
        let saved
        try {
            saved = await api.getSmartTask(f.taskId,ctx.signal)
        } catch (error) {
            if (!ctx.current() || !permitted()) throw error
            if (f.action === 'apply') return trackBulk(f.target)
            return reply('操作已提交，尚未核实任务 #' + f.taskId + ' 的结果。请查询该标注任务。')
        }
        if (!ctx.current() || !permitted() || id(saved.task?.id) !== f.taskId || !sameMode(f.mode,saved.task.mode))
            throw Error('未核实原任务回执，请重新查询。')
        if (f.action === 'create' && (id(saved.task.datasetId) !== f.datasetId || saved.task.taskName !== f.name ||
            (f.mode === 'llm' ? saved.task.modelName !== f.model.name || id(saved.task.sourceId) !== f.provider.key :
                saved.task.sourceType !== f.base.type || id(saved.task.sourceId) !== f.base.sourceId || id(saved.task.computeNodeId) !== f.node.key)))
            return reply('已收到标注任务 #' + f.taskId + ' 的编号，尚未核实数据集、模型与执行配置，请查询原任务。')
        if (f.action === 'apply') return bulkReply(f.target,saved)
        if (f.action === 'finish' && (saved.task.taskState !== 'COMPLETED' || !sameAnnotationRound(f.target,saved)))
            return reply('完成请求已提交，尚未核实原轮次的任务已完成，请查询原任务。')
        if (f.action === 'finish') {
            const receipt=f.versionReceipt, dataset=f.target.datasetId
            const unverified=()=>reply('已核实原标注任务完成，但没有核实对应的数据集版本。请在该数据集的版本历史中查看，无需重复完成任务。')
            if (!/^[1-9]\d*$/.test(id(receipt?.id)) || id(receipt?.annotationId)!==dataset) return unverified()
            let versions
            try { versions=await api.listDataVersions(dataset) } catch (error) {
                if (!ctx.current() || !permitted()) throw error
                return unverified()
            }
            if (!ctx.current() || !permitted()) throw Error('当前登录身份或权限已变化。')
            const v=Array.isArray(versions) && versions.find(row=>id(row.id)===id(receipt.id) && id(row.annotationId)===dataset)
            if (!v || !Number.isInteger(v.versionNumber) || v.versionNumber<1 || v.versionNumber!==receipt.versionNumber ||
                !Number.isInteger(v.sampleCount) || v.sampleCount<0 || v.sampleCount!==receipt.sampleCount) return unverified()
            const result=reply('标注任务「'+saved.task.taskName+'」已完成。已在原数据集核实版本 V'+v.versionNumber+'「'+v.versionName+'」，包含 '+v.sampleCount+' 个样本。')
            result.data.versionRefs=[{dataset,version:id(v.id),number:v.versionNumber}]
            return result
        }
        if (f.action === 'more' || f.action === 'pilot') {
            if (!sameAnnotationRound(f.target,saved) || (saved.task.llmPrompt ?? '') !== (f.action === 'pilot' ? f.prompt : f.oldPrompt))
                return reply('试标操作已提交，尚未核实原轮次及标注要求。请查询原任务。')
        }
        if (f.action === 'next') {
            const next = annotationRound(saved)
            if (!next || next.mode !== 'active' || next.datasetId !== f.target.datasetId || next.roundId === f.target.roundId ||
                next.roundNumber !== f.target.roundNumber + 1) return reply('下一轮请求已提交，尚未取得新轮次回执，请查询原任务。')
            return reply('已核实原任务进入第 ' + next.roundNumber + ' 轮，轮次编号 #' + next.roundId + '。\n' + summary(saved))
        }
        return reply(summary(saved))
    }
}

function spotCheckReply(taskId, count) {
    return {data:{...reply('任务 #' + taskId + ' 还有 ' + count + ' 张待抽检图片。请逐张查看原图，采纳、修改或跳过后，再完成任务。').data,
        spotCheckTaskId:taskId}}
}

function bulkReply(target, detail) {
    if (!sameAnnotationRound(target,detail)) return reply('任务或轮次已变化，请重新核对本轮批量确认结果。')
    try {
        const receipt = bulkAnnotationReceipt(target,detail)
        if (receipt.complete) return reply(receipt.text)
    } catch { /* A read-only refresh can recover an incomplete business receipt. */ }
    return trackBulk(target)
}

const trackBulk = target => ({data:{...reply('正在跟踪任务 #' + target.taskId + ' 第 ' + target.roundNumber + ' 轮的批量确认结果。').data,
    bulkAnnotation:target}})
