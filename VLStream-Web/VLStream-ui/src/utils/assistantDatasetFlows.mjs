import { withReplyChoices } from './assistantReplyPresentation.mjs'
import { matchQualityRequest, handleQualityTurn } from './assistantSampleQuality.mjs'
import { matchVersionDiff, handleVersionDiff } from './assistantVersionDiff.mjs'

// These operations share the same project, version and generation APIs as the data workspace.
// Keep IDs as strings: a snowflake can exceed JavaScript's safe integer range.
const reply = answer => ({ data: { answer, sources: ['VLS 数据管理'], tools: [] } })
const operations = [
    ['generate', /^(?:生成|制作|准备|冻结)(?:一个)?(?:固定)?训练(?:数据)?包$/],
    ['report', /^(?:查看|查一下|查询|读取)(?:训练包|数据集)(?:生成|检查|校验)?报告$/],
    ['statistics', /^(?:查看|查一下|查询|统计)(?:数据集)?(?:样本统计|样本分布|样本数量)$/],
    ['versions', /^(?:查看|查询|列出)(?:数据集)?(?:版本列表|历史版本|所有版本)$/],
    ['snapshot', /^(?:保存|创建|新建)(?:一个)?(?:数据集)?(?:版本|快照)$/],
    ['restore', /^(?:恢复|回退)(?:数据集)?(?:到)?(?:历史)?版本$/],
    ['split', /^(?:划分|重新划分|分配)(?:数据集|样本|训练集和验证集)$/],
    ['upload', /^(?:从本地导入|本地导入|导入本地|上传)(?:文件|图片|样本|数据|归档|ZIP)?$/i],
    ['s3', /^(?:从)?(?:S3|对象存储)(?:来源)?导入(?:文件|目录|样本|数据)?$|^导入(?:S3|对象存储)(?:文件|样本|数据)?$/i],
    ['public', /^(?:从)?公开(?:文件)?(?:来源|链接)导入(?:文件|样本|数据)?$|^导入公开(?:来源|链接)(?:文件|数据)?$/],
    ['imports', /^(?:查看|查询|列出)(?:数据集)?导入(?:进度|记录|结果|任务)$/],
    ['samples', /^(?:查看|查询|列出)(?:数据集)?(?:样本|样本列表|图片列表)$/],
    ['labels', /^(?:查看|查询|列出)(?:数据集)?(?:标注)?标签(?:列表)?$/],
    ['addLabel', /^(?:新增|新建|添加|创建)(?:一个)?(?:标注)?标签$/],
    ['export', /^(?:导出|下载)(?:当前|全部)?(?:样本|样本归档|样本包)$/],
    ['annotate', /^(?:标注(?:一张|一个)?(?:图片|样本)|编辑(?:图片|样本)标注)$/],
]
const confirm = /^(?:确认|确认执行|确定执行|确定)$/
const cancel = /^(?:取消|算了|不用了|停止办理)$/
const idPattern = /^[1-9]\d{0,18}$/
const useCheck = /^(?:(?:好的?|可以)[，,\s]*)?(?:确认(?:调整并生成|生成|执行)?|按(?:照)?(?:这|本)次检查(?:结果)?生成(?:训练包)?|生成(?:固定)?训练包|生成吧)[。！!]?$/u
const checkProgress = /^(?:查询|查看|核对|重新查询)(?:原|这次)(?:任务)?(?:结果|进度|回执)[。！!]?$/u
const previousVersion=/^(?:(?:查看|看看|比较|对比)(?:一下)?)?(?:刚才生成的版本|这个版本|这(?:个)?版)(?:和|与|跟|比)(?:上一(?:个)?版(?:本)?)(?:的?差异|有什么不同|有什么区别|差了什么|有啥变化|有什么变化)?[？?。]?$/u
export const continuesTrainingReadiness = (question, result) => Boolean(
    result?.packageVersion && previousVersion.test(question.trim()) || result?.readinessPreview && useCheck.test(question.trim()) || result?.readinessJob && checkProgress.test(question.trim()))

function readinessRequest(command, hasTarget) {
    // This particular quota is measured by the original preflight, across all trainable images.
    // Class-specific counts or any additional clause must not inherit this approval path.
    const quota=/^(?:先)?(?:检查|预检|核对|看看)(?:一下)?(?:这个|当前|我的)?(?:数据集|项目)?(?:能不能训练|能否训练|训练条件)?[，,\s]*(?:如果|若|并且)?(?:有)?(?:至少|不少于)\s*([1-9]\d{0,8})\s*张(?:可训练|可用于训练的)图片[，,\s]*(?:才|就|再)(?:帮我)?(?:生成|制作|冻结)(?:固定)?训练包$/u.exec(command)
    if(quota) return {operation:'readiness',minimumImages:Number(quota[1]),generateIfReady:false}
    const requestsPackage = /(?:生成|制作|冻结|打包)(?:一[份个])?(?:固定)?训练(?:数据)?包|(?:没问题|合格|符合条件|通过|可以训练)[，,\s]*(?:就|再)(?:帮我)?(?:生成|打包)/.test(command)
    const check = /^(?:先|只|仅)?(?:检查|校验|验证|预检|评估|看看|看一下|判断)/.test(command) &&
        /训练|能否用于训练|生成.{0,6}数据包/.test(command)
    const asksReadiness = /(?:数据集|项目).{0,12}(?:能不能|能否|可以|适合).{0,4}训练/.test(command) ||
        hasTarget && /^(?:目前|现在)?(?:能不能|能否|可不可以|是否可以|可以|适合|能).{0,4}训练/.test(command)
    if (!check && !asksReadiness || /(?:启动|开始|提交)(?:一个)?训练(?:任务)?|下发|部署|发布模型/.test(command)) return null
    if (!asksReadiness && !requestsPackage && !/预检|能否|能不能|可不可以|可否|是否|适合|就绪|能训练|可以训练|准备好|训练条件|够不够/.test(command)) return null
    const readOnly = /(?:别|不要|不用|不必|无需|不允许|不能|不准|不)(?:再|直接|自动|帮我|继续)*(?:生成|制作|冻结|打包)|只(?:做|要)?(?:检查|预检)|仅(?:检查|预检)|(?:不合格|未通过|没通过|不通过|有问题).{0,6}(?:也|就|才)生成/.test(command)
    // Only these words describe the preflight's actual checks. A separate sample quota,
    // deadline, class filter or additional action cannot authorize publication.
    const simpleCheck = /^(?:先|再|请|帮我|给我|检查|校验|验证|预检|评估|看看|看一下|判断|一下|这个|这批|当前|现在|目前|我的|数据集|项目|工作集|样本|图片|划分|标注|的|能否|能不能|可否|可不可以|是否|可以|用于|适合|能|训练|条件|就绪|准备好|[，,\s])*$/u
    const instruction = /(?:如果|若)?(?:检查)?(?:通过|合格|没问题|无误|符合条件|可以训练)(?:时|了|以后|之后|后)?[，,\s]*(?:请|就|再|直接|自动|帮我|给我)*(?:生成|制作|冻结|打包)(?:一[份个])?(?:固定)?(?:训练(?:数据)?包)?$|(?:，|,|然后)(?:再|请|帮我|直接|自动)*(?:生成|制作|冻结)(?:一[份个])?(?:固定)?训练(?:数据)?包$/u.exec(command)
    const generateIfReady = Boolean(requestsPackage && !readOnly && instruction && simpleCheck.test(command.slice(0, instruction.index)))
    const packageQuestion = /(?:是否能|能否|能不能|可不可以|是否可以)(?:直接|自动)?(?:生成|制作|冻结)(?:固定)?训练(?:数据)?包$/u.test(command)
    return {operation:'readiness', generateIfReady, extraConditions:requestsPackage && !readOnly && !generateIfReady && !packageQuestion}
}
function idOf(record) {
    const id = record?.id
    if (typeof id === 'number' && !Number.isSafeInteger(id)) return ''
    return idPattern.test(String(id)) ? String(id) : ''
}
function intent(text) {
    let command = text.replace(/^(?:请|麻烦)?(?:帮我|给我)?/, '').replace(/[。！!？?]$/, '').trim()
    const target = command.match(/(?:给|为|把|将|对|从)?(?:数据集|项目)?[「“"]([^「」“”"]{1,100})[」”"](?:这个数据集|数据集|项目)?(?:里的|中的|中|里|的)?/)
        || command.match(/(?:给|为|把|将|对|从)?(?:数据集|项目)\s*(#[1-9]\d{0,18})\s*(?:里的|中的|中|里|的)?\s*/)
        || command.match(/^(?:给|为|把|将|对)([^，。；！？]{1,100}?)数据集(?:的)?/)
    if (target) command = command.replace(target[0], '').trim()
    const readiness = readinessRequest(command, Boolean(target))
    if (readiness) return {...readiness, target:target?.[1]}
    const abort = /^(?:取消|终止)(?:后台|正在排队的|排队中的|正在上传的)?(?:文件|样本)?导入(?:任务|工单)(?:\s*#([1-9]\d{0,18}))?$/.exec(command)
    if (abort) return {operation:'cancelImport',target:target?.[1],jobId:abort[1]}
    const retry = /^(?:重试|重新执行)(?:刚才|上次)?(?:失败的?|部分成功的?)?(?:样本|文件)?导入(?:任务|工单|记录)(?:\s*(?:编号)?\s*#?([1-9]\d{0,18}))?$/.exec(command)
    if (retry) return { operation:'retryImport', target:target?.[1], jobId:retry[1] }
    const refs = matchVersionDiff(command)
    if (refs) return { operation:'versionDiff', target:target?.[1], refs }
    const quality = matchQualityRequest(command)
    if (quality) return { operation: 'quality', target: target?.[1], quality }
    const operation = operations.find(([, pattern]) => pattern.test(command))
    return operation && { operation: operation[0], target: target?.[1] }
}
export const requestsVersionList = text => intent(text)?.operation==='versions'
const listVersions = rows => rows.slice(0, 20).map(v => 'V' + v.versionNumber + ' · ' + v.versionName +
    (v.trainingPackageReady===true?' · 已登记就绪训练包':v.trainingPackageReady===false?' · 未登记就绪训练包':'')).join('\n')

export async function checkVersionPackage(refs,number,list,current) {
    const matches=refs.filter(v=>number==null || v.number===number)
    if (matches.length!==1) return reply('请从刚才列出的版本中指定一个，例如 V2。')
    const target=matches[0], rows=await list(target.dataset)
    if (!current()) throw Error('当前账号或对话已变化。')
    const row=rows.find(v=>idOf(v)===target.version && String(v.annotationId)===target.dataset && v.versionNumber===target.number)
    const result=reply(!row || typeof row.trainingPackageReady!=='boolean'?'未核实该版本的训练包状态，请刷新版本列表。':
        row.trainingPackageReady?'V'+target.number+' 已登记就绪的固定训练包，可用于选择训练输入。还需核对算法类型和可用算力，本次没有启动训练。':
        'V'+target.number+' 是保存的数据集快照，尚未登记对应的就绪训练包。要训练，请先检查训练数据并生成固定训练包。本次没有生成训练包或启动训练。')
    return {...result,data:{...result.data,versionRefs:refs}}
}
const projectLabel = p => '「' + p.annotationName + '」 (#' + idOf(p) + ')'
const remote = operation => operation === 's3' || operation === 'public'
const ordinaryImport = job => ['local', 's3-file', 's3-directory', 'public'].includes(job?.importType)
const retryable = job => ordinaryImport(job) && ['FAILED', 'PARTIAL'].includes(job.jobState)
const finalCounts = job => [job.importedFiles,job.skippedFiles,job.failedFiles].every(n => Number.isSafeInteger(n) && n >= 0)
const importCounts = job => finalCounts(job)
    ? '成功 ' + job.importedFiles + '，跳过 ' + job.skippedFiles + '，失败 ' + job.failedFiles : '本次处理数量尚未核实'
const importStates = {UPLOADING:'等待上传完成',COMPLETING:'正在合并文件',QUEUED:'等待导入',PROCESSING:'正在导入',
    COMPLETED:'导入完成',PARTIAL:'部分成功',FAILED:'导入失败',CANCELLED:'已取消',EXPIRED:'暂存已过期'}
const importState = job => Object.hasOwn(importStates,job.jobState) ? importStates[job.jobState] : '状态尚未核实'
function historyRow(job) {
    const ended = ['COMPLETED','PARTIAL','FAILED','CANCELLED','EXPIRED'].includes(job.jobState)
    return (job.filename || '未命名文件') + ' · ' + importState(job) +
        (ended ? '。' + importCounts(job) : '。尚无最终处理数量') +
        (job.errorMessage ? '。原因：' + job.errorMessage.replace(/https?:\/\/[^\s]+/gi,'[下载地址]').slice(0,220) : '')
}
export function remoteImportProgress(expected, job) {
    if (!idOf(job) || idOf(job) !== expected.jobId || String(job.datasetId) !== expected.datasetId ||
        String(job.sourceId) !== expected.sourceId || job.importType !== expected.importType)
        throw Error('导入回执与原任务、数据集或来源不一致，请重新查询该项目的导入记录。')
    if (['QUEUED','PROCESSING'].includes(job.jobState)) return {complete:false, text:job.jobState === 'QUEUED' ? '正在排队…' : '正在导入…'}
    const states = {COMPLETED:'导入完成', PARTIAL:'部分导入', FAILED:'导入失败', CANCELLED:'导入已取消', EXPIRED:'导入已过期'}
    if (typeof states[job.jobState] !== 'string') throw Error('未能核实导入结果，请查询该项目的导入记录。')
    const counts = [job.importedFiles, job.skippedFiles, job.failedFiles]
    if (!counts.every(n => Number.isSafeInteger(n) && n >= 0)) throw Error('原工单处理数量不完整，请核对该项目的导入记录。')
    return {complete:true, text:states[job.jobState] + '。' + importCounts(job) + '。'}
}
async function readImport(api, jobId, projectId) {
    const { job } = await api.getDatasetUpload(jobId)
    if (idOf(job) !== jobId || !idOf({id:job.datasetId}) || projectId && String(job.datasetId) !== projectId || !job.filename)
        throw Error('无法核实该项目中的原导入工单。')
    return job
}
function importSnapshot(job) {
    return [job.filename, job.importType, job.sourceId, job.sourceName, job.annotationFormat, job.fileSize, job.expectedSha256,
        job.jobState, job.retryRevision, job.importedFiles, job.skippedFiles, job.failedFiles, job.updateTime, job.heartbeatAt].map(v => String(v ?? ''))
}
function importMenu(result,choices) {
    const rows=choices.slice(0,20).map(job=>({label:job.filename,value:'#'+idOf(job)}))
    const prompt='请说文件名或列表序号，也可以直接点选。'
    const menu=withReplyChoices(result,prompt,rows)
    if (rows.length) menu.data.importChoiceNames=rows.map(row=>row.label)
    return menu
}
export function selectListedImport(previous,input) {
    if (previous?.nativeFlow!=='dataset' || !previous.nativeContinuation || !Array.isArray(previous.importChoiceNames) ||
        !previous.replyChoices?.length || previous.replyChoices.length!==previous.importChoiceNames.length) return null
    const text=input.trim()
    const ordinal=/^(?:选|选择)?第(\d{1,2}|二十|十[一二三四五六七八九]?|[一二三四五六七八九])(?:个|条|项|份)(?:文件|任务)?[。！!]?$/u.exec(text)
    let index
    if (ordinal) {
        const n=ordinal[1],digits='零一二三四五六七八九'
        index=(/^\d+$/.test(n)?Number(n):n==='二十'?20:n.startsWith('十')?10+(n[1]?digits.indexOf(n[1]):0):digits.indexOf(n))-1
    } else {
        const matches=previous.importChoiceNames.flatMap((name,i)=>name===text || previous.replyChoices[i].label===text ? [i] : [])
        if (!matches.length) return null
        if (matches.length>1) return {prompt:'有多个同名文件，请按刚才列表里的序号选择。'}
        index=matches[0]
    }
    const choice=previous.replyChoices[index]
    if (!choice || !/^#[1-9]\d{0,18}$/.test(choice.value)) return {prompt:'刚才列出的文件中没有这一项，请重新选择。'}
    return {value:choice.value}
}
async function previewImport(flow, api, check, text) {
    const projectId = idOf(flow.project)
    const jobId = flow.jobId || /^(?:原?(?:任务|工单)(?:编号)?\s*)?#?([1-9]\d{0,18})$/.exec(text)?.[1]
    if (flow.operation === 'cancelImport') {
        if (!jobId) {
            const rows = await api.listDatasetImports(projectId)
            check()
            const choices = rows.filter(j => String(j.datasetId)===projectId && idOf(j) && ordinaryImport(j) && ['UPLOADING','QUEUED'].includes(j.jobState))
            flow.stage = 'pickImport'
            if (!choices.length) return reply('这个数据集没有可取消的上传或排队导入任务。')
            return importMenu(reply('请选要取消的文件。已经入库的样本会保留。'),choices)
        }
        const job = await readImport(api,jobId,projectId)
        check()
        if (!ordinaryImport(job) || !['UPLOADING','QUEUED'].includes(job.jobState) || !Number.isSafeInteger(job.retryRevision)) {
            flow.stage='pickImport';flow.jobId=null
            return reply('「'+job.filename+'」'+importState(job)+'。仅可取消正在上传或排队的文件导入任务，未执行取消。')
        }
        flow.jobId=jobId;flow.expectedImport=importSnapshot(job);flow.stage='confirm'
        const preview=reply('将取消「'+flow.project.annotationName+'」中「'+job.filename+'」的导入。已入库的样本会保留，本次暂存文件可能被清理。回复“确认执行”继续，或回复“取消”退出办理。')
        preview.data.pendingImportCancellation=true
        return preview
    }
    if (!jobId) {
        const jobs = await api.listDatasetImports(projectId)
        check()
        flow.stage = 'pickImport'
        const choices = jobs.filter(job => String(job.datasetId) === projectId && idOf(job) && retryable(job))
            .slice(0,20)
        return importMenu(reply([projectLabel(flow.project) + '请选择要重试的文件。',
            choices.length ? choices.map(job=>'#'+idOf(job)+' · '+job.filename+' · '+job.jobState).join('\n') : '近期没有失败或部分成功的工单。'].join('\n')),choices)
    }
    const job = await readImport(api, jobId, projectId)
    check()
    if (job.expiresAt && Date.parse(job.expiresAt) <= Date.now()) {
        flow.stage = 'pickImport'
        flow.jobId = null
        return reply('工单 #' + jobId + ' 已过期，不能重试原输入。')
    }
    if (!retryable(job)) {
        flow.stage = 'pickImport'
        flow.jobId = null
        if (!ordinaryImport(job)) return reply('工单 #' + jobId + ' 不是文件导入任务，请选择原文件导入工单。')
        return reply('原导入工单 #' + jobId + ' 当前为 ' + job.jobState + '，仅 FAILED 或 PARTIAL 可重试。')
    }
    flow.jobId = jobId
    flow.expectedImport = importSnapshot(job)
    flow.stage = 'confirm'
    const impact = job.importType === 's3-directory' ? '后台将重新列举原目录并处理当时可见的兼容文件。' : '后台将重新处理原文件。'
    return reply(projectLabel(flow.project) + '的原导入工单 #' + jobId + '「' + job.filename + '」当前为 ' + job.jobState +
        '，' + importCounts(job) + '。将把同一工单重新排队。' + impact + '回复“确认执行”继续。')
}
function askFormat(flow) {
    flow.stage = 'format'
    return reply('请说明导入' + projectLabel(flow.project) + '的标注格式：无标注、VLS 归档' +
        (flow.project.annotationType === 'object_detection' ? '或小模型检测框 ZIP。' : '。'))
}
async function sourcePage(flow, api, check, page) {
    const result = await api.listDatasetSources({ page })
    check()
    if (!Array.isArray(result?.records)) throw Error('未取得数据来源列表。')
    flow.page = page
    flow.hasNext = page * 20 < Number(result.total)
    flow.sources = result.records.filter(row => idOf(row) && row.sourceType === flow.operation)
        .map(({ id, name, keyPrefix }) => ({ id: String(id), name, keyPrefix: keyPrefix || '' }))
    const choices = flow.sources.map(row => row.name + ' #' + row.id)
    return reply([choices.length ? '请选择已配置的数据来源，回复名称或 #编号。' : '本页没有匹配的数据来源。',
        ...choices, flow.hasNext ? '回复“下一页”继续查看。' : '',
        flow.operation === 'public' ? '也可以回复“登记公开来源”，添加可直接下载的文件。' :
            '如需添加新来源，可回复“登记 S3 来源”，在表单中填写凭据。'].filter(Boolean).join('\n'))
}
const fixedPackageReference=/^vls-dataset:\/\/[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}$/i
function generationReceipt(id, response) {
    const report = response?.data
    if (String(report?.datasetId) !== id) throw Error('未取得此数据集的生成报告，请重新查询。')
    if (report.status === 'BLOCKED') {
        const reasons = (report.errors || []).slice(0, 5).map(e => typeof e === 'string' ? e :
            [e.name, e.imageId ? '#' + e.imageId : '', e.message || e.reason].filter(Boolean).join(' ')).filter(Boolean)
        return '训练包检查未通过。' + [report.message, ...reasons].filter(Boolean).join('\n')
    }
    if (report.status === 'READY' && fixedPackageReference.test(report.reference)) {
        const count = Number.isInteger(report.checkedImages) && report.checkedImages >= 0 ? '已检查图片 ' + report.checkedImages + ' 张。' : ''
        return '训练包已就绪。' + count + '固定引用 ' + report.reference
    }
    return '训练包状态为 ' + (report.status || '未知') + '，尚未取得就绪制品引用。'
}

export function isBoundImportResponse(previous,question) {
    if (previous?.nativeFlow!=='dataset' || !previous.nativeContinuation) return false
    return (previous.pendingImportCancellation===true && (confirm.test(question) || cancel.test(question))) ||
        (/^#[1-9]\d{0,18}$/.test(question) && previous.replyChoices?.some(choice=>choice.value===question))
}
export const requestsImportHistory = text => intent(text)?.operation === 'imports'
export const startsDatasetFlow = text => Boolean(intent(text))

export function createAssistantDatasetFlows(loadApi) {
    let active
    return async function handle(body, canAccess, current) {
        const text = body.question.trim()
        if (!canAccess || body.resume === false || active && (active.conversation !== body.conversationId || active.expires < Date.now())) active = null
        const continuingCheck = active?.stage === 'checked' && useCheck.test(text)
        const comparing=active?.stage==='published' && previousVersion.test(text)
        if(active?.stage==='published' && !comparing) active=null
        const start = continuingCheck || comparing ? null : intent(text)
        if (!canAccess || (!start && !active)) return null
        if (cancel.test(text)) { active = null; return reply('已取消本次办理。') }
        if (start) active = { ...start, conversation: body.conversationId, stage: 'project', expires: Date.now() + 300000 }
        const flow = active
        const check = () => {
            if (!current() || flow !== active) throw Error('当前对话或账号已变化。')
        }
        if (!start && flow.stage === 'confirm' && !confirm.test(text)) { active = null; return null }
        if (flow.stage === 'project' && start && !flow.target && !flow.jobId) {
            if (['retryImport','cancelImport'].includes(flow.operation)) return reply('请回复数据集完整名称、项目 #ID，或“任务 #原导入工单编号”。')
            return reply('请告诉我数据集完整名称、项目编号或 #ID。也可以回复“列出数据集”选择。')
        }
        const api = await loadApi()
        check()
        function packageReceipt(result) {
            const projectId=idOf(flow.project), report=result?.data
            const response=reply(projectLabel(flow.project)+'\n'+generationReceipt(projectId,result))
            if(current() && report.status==='READY' && fixedPackageReference.test(report.reference) && idOf({id:report.versionId})) {
                active={conversation:body.conversationId,expires:Date.now()+300000,operation:'versionDiff',stage:'published',
                    project:flow.project,versionId:String(report.versionId)}
                response.data.packageVersion=true
                response.data.answer+='\n可问“这版和上一版差了什么”。'
            }
            return response
        }
        if(comparing) {
            const rows=await api.listDataVersions(idOf(flow.project))
            check()
            const own=rows.filter(r=>idOf(r) && (!r.annotationId || String(r.annotationId)===idOf(flow.project)))
            const selected=own.find(r=>idOf(r)===flow.versionId),n=Number(selected?.versionNumber)
            if(!Number.isSafeInteger(n) || n<1) {active=null;return reply('无法核对原训练包的版本，请重新查看版本列表。')}
            if(n===1) {active=null;return reply('这是该数据集的第一个版本，没有上一版可以对比。')}
            const before=own.filter(r=>Number(r.versionNumber)===n-1)
            if(before.length!==1) {active=null;return reply('未能唯一定位上一版，请从版本列表中指定两个版本。')}
            flow.diffVersions=own
            flow.refs=['#'+idOf(before[0]),'#'+flow.versionId]
            flow.stage='compare'
            return handleVersionDiff(flow,text,api,check,idOf)
        }
        async function runReadiness(request, mayPublish) {
            const projectId = idOf(flow.project)
            const label = projectLabel(flow.project)
            let result
            try { result = await request() }
            catch (error) {
                check()
                if (!mayPublish && !flow.pendingJob && error.response?.status===404) {
                    active=null
                    return reply(label+' 的训练检查接口或项目当前不可用，未能核对可训练图片数量。本次未生成训练包。')
                }
                if (error.datasetJobId || /network|timeout|fetch|connection|网络|超时/i.test(error.message || '')) {
                    const jobId = error.datasetJobId || flow.pendingJob
                    if (jobId) {
                        flow.stage = 'job'
                        flow.pendingJob = jobId
                        flow.jobMayPublish = mayPublish
                        const pending = reply(label + ' 的任务 #' + jobId + ' 已受理。连接中断，回复“查询原任务结果”可继续核对。')
                        pending.data.readinessJob = true
                        return pending
                    }
                    active = null
                    return reply(label + (mayPublish ? ' 尚未收到生成回执。请先查看该项目的训练包和版本记录，再决定是否重新生成。' :
                        ' 暂未收到本次检查回执，可重新检查当前工作集。'))
                }
                active = null
                throw error
            }
            check()
            const report = result?.data
            if (report?.status !== 'CHECKED') {
                active = null
                return packageReceipt(result)
            }
            if (String(report.datasetId) !== projectId || !report.jobId || !Number.isInteger(report.checkedImages) ||
                report.checkedImages < 2 || !Array.isArray(report.corrections) || typeof report.repartitioned !== 'boolean') {
                active = null
                throw Error('当前训练检查回执不完整，请重新检查。')
            }
            if (flow.minimumImages && report.checkedImages < flow.minimumImages) {
                active=null
                return reply(label+' 有 '+report.checkedImages+' 张可训练图片，少于要求的 '+flow.minimumImages+
                    ' 张，还差 '+(flow.minimumImages-report.checkedImages)+' 张。本次未生成训练包。')
            }
            if (flow.extraConditions) {
                active = null
                return reply(label + ' 本次只核实了常规训练条件，共检查 ' + report.checkedImages +
                    ' 张可训练图片。请说明还要核对哪项额外条件；满足这些条件后再制作训练包。')
            }
            flow.checkId = report.jobId
            flow.stage = 'checked'
            delete flow.pendingJob
            const changes = [report.repartitioned ? '需要备份并重新划分训练集和验证集' : '',
                report.corrections.length ? '导出时需要裁剪 ' + report.corrections.length + ' 处越界框，原标注保留' : ''].filter(Boolean)
            const answer = reply(label + ' 已检查当前工作集的 ' + report.checkedImages + ' 张可训练图片。' +
                (flow.minimumImages?'已达到至少 '+flow.minimumImages+' 张的要求。':'') +
                (changes.length ? changes.join('；') + '。回复“确认调整并生成”制作训练包。' :
                    '当前划分和标注通过训练包检查。回复“按这次检查生成”制作训练包。'))
            answer.data.readinessPreview = true
            return answer
        }
        if (flow.stage === 'project') {
            if (['retryImport','cancelImport'].includes(flow.operation) && !flow.jobId && !flow.target) {
                flow.jobId = /^(?:原?(?:导入)?(?:工单|任务))\s*#?([1-9]\d{0,18})$/.exec(text)?.[1]
                flow.target = /^(?:项目|数据集)\s*(#[1-9]\d{0,18})$/.exec(text)?.[1]
            }
            if (['retryImport','cancelImport'].includes(flow.operation) && !flow.target && flow.jobId) {
                const job = await readImport(api, flow.jobId)
                check()
                flow.target = '#' + job.datasetId
            }
            const target = (flow.target || text).replace(/^「([^」]+)」$/, '$1')
            const byId = /^#([1-9]\d{0,18})$/.exec(target)
            if (byId) {
                flow.project = await api.getDataProject(byId[1])
                if (idOf(flow.project) !== byId[1]) throw Error('返回的数据集编号与请求不一致。')
            } else {
                const show = target === '列出数据集'
                const page = await api.listDataProjects({ keyword: show ? '' : target, page: 1, size: 20 })
                check()
                const exact = page.records.filter(row => idOf(row) && [row.annotationName, row.projectCode].includes(target))
                if (show || exact.length !== 1 || Number(page.total) > page.records.length) {
                    flow.target = null
                    const choices = page.records.filter(idOf).map(projectLabel).join('\n')
                    return reply(choices ? '请回复一个数据集的 #ID。\n' + choices : '没有匹配的数据集。请提供完整名称或 #ID，或回复“取消”。')
                }
                flow.project = exact[0]
            }
            check()
            const label = projectLabel(flow.project)
            if (flow.operation === 'readiness') {
                return runReadiness(() => api.checkTrainingReadiness(idOf(flow.project), flow.generateIfReady, () => !current()), flow.generateIfReady)
            }
            if (['retryImport','cancelImport'].includes(flow.operation)) return previewImport(flow, api, check, '')
            if (flow.operation === 'versionDiff') return handleVersionDiff(flow,text,api,check,idOf)
            if (flow.operation === 'quality') return handleQualityTurn(flow, text, api, check, idOf)
            if (flow.operation === 'annotate') {
                const page = await api.listDataSamples(idOf(flow.project), { page:1,size:20,mediaType:'image' })
                check()
                flow.samples = page.records.filter(idOf)
                if (!flow.samples.length) { active = null; return reply(label + '还没有可标注的图片。') }
                flow.stage = 'sample'
                return withReplyChoices(reply('要标注哪张图片？请回复准确文件名或 #图片编号。\n' + flow.samples.map(r => r.imageName + ' #' + idOf(r)).join('\n')),'请选择要标注的图片。',flow.samples.map(r=>({label:r.imageName,value:'#'+idOf(r)})))
            }
            if (flow.operation === 'addLabel') {
                flow.stage = 'labelName'
                return reply('要在' + label + '中添加什么标签？')
            }
            if (flow.operation === 'upload') return askFormat(flow)
            if (remote(flow.operation)) {
                flow.stage = 'source'
                return sourcePage(flow, api, check, 1)
            }
            if (flow.operation === 'split') {
                flow.stage = 'ratio'
                return reply('要把' + label + '的训练集和验证集按什么比例随机划分？例如 80:20。')
            }
            if (flow.operation === 'snapshot') {
                flow.stage = 'name'
                return reply('要为' + label + '保存快照。这个版本叫什么名字？')
            }
            if (flow.operation === 'restore') {
                const rows = await api.listDataVersions(idOf(flow.project))
                check()
                if (!rows.length) { active = null; return reply(label + '还没有历史版本。') }
                flow.versions = rows
                flow.stage = 'version'
                return reply('要把' + label + '恢复到哪个版本？请回复版本号，例如 V2。\n' + listVersions(rows))
            }
            if (flow.operation === 'generate') {
                flow.stage = 'confirm'
                return reply('为' + label + '生成固定训练包。平台会检查图片和标注，必要时备份并重划训练集与验证集。回复“确认执行”开始。')
            }
        } else if (flow.stage === 'job') {
            if (!checkProgress.test(text)) {
                const pending = reply('回复“查询原任务结果”核对 #' + flow.pendingJob + ' 的进度。')
                pending.data.readinessJob = true
                return pending
            }
            return runReadiness(() => api.readTrainingJob(idOf(flow.project), flow.pendingJob, () => !current()), flow.jobMayPublish)
        } else if (flow.stage === 'checked') {
            if (!continuingCheck) {
                const again = reply('可回复“按这次检查生成”制作训练包，或回复“取消”。')
                again.data.readinessPreview = true
                return again
            }
            const projectId = idOf(flow.project)
            const latest = await api.getDataProject(projectId)
            check()
            if (idOf(latest) !== projectId || latest.annotationName !== flow.project.annotationName) {
                active = null
                return reply('项目已变化，请重新检查。')
            }
            return runReadiness(() => api.generateCheckedDataset(projectId, flow.checkId, () => !current()), true)
        } else if (flow.stage === 'pickImport') {
            return previewImport(flow, api, check, text)
        } else if (flow.operation === 'versionDiff') {
            return handleVersionDiff(flow,text,api,check,idOf)
        } else if (flow.operation === 'quality') {
            return handleQualityTurn(flow, text, api, check, idOf)
        } else if (flow.stage === 'source') {
            if (text === '下一页' && flow.hasNext) return sourcePage(flow, api, check, flow.page + 1)
            if (text === '刷新来源') return sourcePage(flow, api, check, 1)
            if (flow.operation === 's3' && /^(?:添加|新建|登记)\s*(?:S3|对象存储)\s*来源$/i.test(text)) {
                flow.stage = 'registerS3'
                const answer = reply('请在数据来源表单中填写连接信息与凭据。保存后可继续选择要导入的文件或目录。')
                answer.data.s3Registration = {expiresAt:flow.expires}
                return answer
            }
            if (text === '登记公开来源' && flow.operation === 'public') {
                flow.stage = 'sourceName'
                return reply('新建的公开来源在当前租户中使用。希望如何命名？')
            }
            const matches = flow.sources.filter(row => '#' + row.id === text || row.name === text)
            if (matches.length !== 1) return reply('请从本页选择一个来源，回复它的 #编号，或回复“取消”。')
            flow.source = matches[0]
            if (flow.operation === 'public') return askFormat(flow)
            flow.stage = 'object'
            return reply('请回复“文件 对象键”或“目录 前缀”。可输入“浏览文件”查看当前来源。')
        } else if (flow.stage === 'registerS3') {
            flow.stage = 'source'
            const refreshed = await sourcePage(flow, api, check, 1)
            const selected = flow.sources.find(row => '#' + row.id === text)
            if (!selected) return refreshed
            flow.source = selected
            flow.stage = 'object'
            return reply('已选择 S3 来源「' + selected.name + '」 #' + selected.id +
                '。请回复“文件 对象键”或“目录 前缀”，也可输入“浏览文件”。')
        } else if (flow.stage === 'sourceName') {
            if (text.length > 100) return reply('请将来源名称控制在 100 个字以内。')
            flow.newSourceName = text
            flow.stage = 'publicUrl'
            return reply('请提供这个公开图片、视频或 ZIP 的下载地址。私有对象可在数据来源中配置 S3。')
        } else if (flow.stage === 'publicUrl') {
            let url
            try { url = new URL(text) } catch { /* Ask again for a full URL. */ }
            if (!url || !['https:', 'http:'].includes(url.protocol) || url.username || url.password ||
                Array.from(url.searchParams.keys()).some(k => /credential|token|signature|secret|password/i.test(k))) {
                return reply('请提供无需登录的公开 HTTP 或 HTTPS 地址。')
            }
            const existing = await api.listDatasetSources({ keyword: flow.newSourceName, page:1 })
            check()
            if (existing.records.some(row => row.name === flow.newSourceName) || Number(existing.total) > existing.records.length) {
                flow.stage = 'source'
                return sourcePage(flow,api,check,1)
            }
            flow.stage = 'savingSource'
            try {
                const source = await api.saveDatasetSource(null,{name:flow.newSourceName,sourceType:'public',endpoint:url.href})
                check()
                if (!idOf(source) || source.name !== flow.newSourceName || source.sourceType !== 'public') throw Error('来源已提交，请重新查询来源目录。')
                flow.source = {id:idOf(source),name:source.name}
            } catch (error) {
                if (active === flow) active = null
                throw error
            }
            return askFormat(flow)
        } else if (flow.stage === 'object') {
            if (text === '浏览文件' || text === '下一页') {
                if (text === '下一页' && !flow.nextToken) return reply('已到最后一页，请回复“文件 对象键”。')
                const page = await api.browseDatasetSource(flow.source.id, flow.source.keyPrefix, text === '下一页' ? flow.nextToken : undefined)
                check()
                flow.nextToken = page.nextToken
                return reply([...(page.files || []).map(row => row.key), page.nextToken ? '回复“下一页”继续。' : '请回复“文件 对象键”或“目录 前缀”。'].join('\n'))
            }
            const selection = /^(文件|目录)\s+(.+)$/.exec(text)
            if (!selection || !selection[2].startsWith(flow.source.keyPrefix)) return reply('请提供所选来源范围内的对象键或目录前缀。')
            flow.directory = selection[1] === '目录'
            flow.path = selection[2]
            if (!flow.directory) return askFormat(flow)
            flow.format = 'none'
            flow.stage = 'confirm'
            return reply('将来源「' + flow.source.name + '」中前缀「' + flow.path + '」下的全部兼容文件按无标注格式导入' + projectLabel(flow.project) + '。回复“确认执行”继续。')
        } else if (flow.stage === 'format') {
            if (/^(?:无标注|没有标注|none)$/i.test(text)) flow.format = 'none'
            else if (/^VLS(?:\s*归档)?$/i.test(text)) flow.format = 'vls'
            else if (flow.project.annotationType === 'object_detection' && /^(?:小模型|YOLO)(?:\s*检测框)?(?:\s*ZIP)?$/i.test(text)) flow.format = 'yolo'
            else return reply('请从当前数据集支持的标注格式中选择，或回复“取消”。')
            if (remote(flow.operation)) {
                flow.stage = 'confirm'
                return reply('将来源「' + flow.source.name + '」' + (flow.path ? '的「' + flow.path + '」' : '的公开文件') +
                    '按 ' + flow.format + ' 格式导入' + projectLabel(flow.project) + '。回复“确认执行”继续。')
            }
        } else if (flow.stage === 'ratio') {
            const ratio = /^(\d{1,2})\s*[:：比]\s*(\d{1,2})$/.exec(text)
            const train = Number(ratio?.[1]), validation = Number(ratio?.[2])
            const percent = train * 100 / (train + validation)
            if (!train || !validation || !Number.isInteger(percent)) return reply('请给出可换算成整数百分比的训练与验证比例，例如 8:2。')
            flow.trainPercent = percent
            flow.stage = 'confirm'
            return reply('将' + projectLabel(flow.project) + '可训练的标注图片按 ' + percent + '%/' + (100-percent) +
                '% 随机划分。会备份原有划分、生成新版本，并使当前训练包引用失效。回复“确认执行”继续。')
        } else if (flow.stage === 'version') {
            const number = /^V?(\d+)$/i.exec(text)
            const version = number && flow.versions.find(row => String(row.versionNumber) === number[1])
            if (!idOf(version)) return reply('请输入列表中的版本号，例如 V2。')
            flow.version = version
            flow.stage = 'confirm'
            return reply('将' + projectLabel(flow.project) + '备份后恢复至 V' + version.versionNumber + '「' + version.versionName + '」，样本、标注和划分将随之恢复。回复“确认执行”继续。')
        } else if (flow.stage === 'sample') {
            const direct = /^#([1-9]\d{0,18})$/.exec(text)
            const exact = flow.samples.filter(r => r.imageName === text)
            const sampleId = direct?.[1] || (exact.length === 1 && idOf(exact[0]))
            if (!sampleId) return reply('请回复一个准确的 #图片编号。')
            const item = await api.getDatasetAnnotation(idOf(flow.project),sampleId)
            check()
            if (String(item.imageId) !== sampleId || !item.revision) throw Error('未能核实图片及标注版本。')
            flow.item = item
            flow.stage = 'region'
            const example = item.annotationType === 'image_classification' ? '可回复“分类 标签名”。' :
                item.annotationType === 'object_detection' ? '可回复“添加框 标签名 左 上 宽 高”，坐标单位为原图像素。' : ''
            return reply('「' + item.imageName + '」为 ' + item.width + '×' + item.height + ' 像素。标签：' +
                item.labels.map(r=>r.name).join('、') + '。' + example + '也可回复“使用画布”逐像素编辑。')
        } else if (flow.stage === 'region') {
            const item = flow.item
            if (text === '使用画布') {
                active = null
                return {data:{...reply('可以在画布中编辑「' + item.imageName + '」的标注。').data,
                    annotationEditor:{dataset:idOf(flow.project), sample:String(item.imageId), name:item.imageName}}}
            }
            if (item.legacyError) return reply('此图片包含旧版标注，请回复“使用画布”核对备份和替换。')
            const classify = item.annotationType === 'image_classification' && /^分类\s+(.+)$/.exec(text)
            const box = item.annotationType === 'object_detection' && /^添加框\s+(.+?)\s+(\d+(?:\.\d+)?)\s+(\d+(?:\.\d+)?)\s+(\d+(?:\.\d+)?)\s+(\d+(?:\.\d+)?)$/.exec(text)
            const labelName = classify?.[1] || box?.[1]
            const matches = item.labels.filter(row => row.name === labelName && idOf(row))
            if (matches.length !== 1) return reply('请使用图中已有标签并按上述格式输入，或回复“使用画布”。')
            const newRegion = {labelId:idOf(matches[0])}
            if (box) {
                const [x,y,width,height] = box.slice(2).map(Number)
                if (!width || !height || x + width > item.width || y + height > item.height) return reply('请提供原图范围内、宽高大于零的检测框。')
                Object.assign(newRegion,{x,y,width,height})
            }
            flow.regions = box ? [...item.regions,newRegion] : [newRegion]
            flow.stage = 'confirm'
            return reply('将在「' + item.imageName + '」 #' + item.imageId + (box ? '追加检测框 ' + box.slice(2).join(', ') : '设置整图分类') +
                '，标签「' + labelName + '」。更改标注后需要重新生成当前训练包。回复“确认执行”保存。')
        } else if (flow.stage === 'labelName') {
            if (text.length > 40) return reply('请将标签名称限制在 40 个字以内。')
            flow.name = text
        } else if (flow.stage === 'name') {
            if (!text || text.length > 80) return reply('请提供 1 至 80 个字符的版本名称。')
            flow.name = text
        }

        const id = idOf(flow.project)
        // A separate confirmation/name turn can follow later edits to the target.
        // A read-only operation goes straight from the freshly resolved ID to the business API.
        const authoritative = ['confirm', 'name', 'labelName'].includes(flow.stage) ? await api.getDataProject(id) : flow.project
        check()
        if (!id || idOf(authoritative) !== id || authoritative.annotationName !== flow.project.annotationName) {
            active = null
            return reply('数据集已变化，请重新选择。')
        }
        active = null // Consume consent before any write, including a write with a lost response.
        const label = projectLabel(authoritative)
        switch (flow.operation) {
        case 'cancelImport': {
            const job=await readImport(api,flow.jobId,id)
            if (!current()) throw Error('当前对话或账号已变化。')
            if (JSON.stringify(importSnapshot(job))!==JSON.stringify(flow.expectedImport))
                return reply('导入任务已变化，本次未取消。请重新选择。')
            let accepted=true
            try { await api.cancelConfirmedDatasetImport(flow.jobId,job.jobState,job.retryRevision) } catch { accepted=false }
            if (!current()) throw Error('当前对话或账号已变化。')
            let saved
            try {saved=await readImport(api,flow.jobId,id)} catch { /* permission or receipt unavailable */ }
            if (!current()) throw Error('当前对话或账号已变化。')
            if (saved?.filename===job.filename && saved.jobState==='CANCELLED') return reply('已核实「'+job.filename+'」的导入已取消，已入库的样本会保留。')
            return reply((accepted?'取消请求已返回。':'取消请求未取得成功回执。')+'尚未核实任务已取消，请查询导入记录。')
        }
        case 'retryImport': {
            const job = await readImport(api, flow.jobId, id)
            if (!current()) throw Error('当前对话或账号已变化。')
            if (!retryable(job) || importSnapshot(job).some((value,index) => value !== flow.expectedImport[index]))
                return reply('工单或文件状态已变化，请重新选择。当前状态 ' + job.jobState + '。')
            let outcome = '重试接口已受理。'
            try {
                await api.retryDatasetImport(flow.jobId, job.retryRevision)
            } catch (error) {
                const reason = String(error?.message || '')
                outcome = /过期|有效期已变化|已重试过|无权|无权限|权限不足|不可重试|仅失败或部分成功/.test(reason)
                    ? '重试请求被拒绝：' + reason.slice(0,120) + '。' : '重试提交回执未核实。'
            }
            if (!current()) throw Error('当前对话或账号已变化。')
            let saved
            try { saved = await readImport(api, flow.jobId, id) } catch { /* The accepted work may still be queued. */ }
            if (!current()) throw Error('当前对话或账号已变化。')
            if (!saved || saved.filename !== job.filename)
                return reply(outcome + '请查询' + label + '的原工单 #' + flow.jobId + ' 核对结果。')
            const totals = ['QUEUED','PROCESSING'].includes(saved.jobState)
                ? '。本次处理数量请在工单结束后查询。' : '，' + importCounts(saved) + '。'
            return reply(outcome + label + '的原工单 #' + flow.jobId + '「' + saved.filename + '」当前为 ' + saved.jobState + totals)
        }
        case 'annotate': {
            const item = flow.item
            await api.saveDatasetAnnotation(id,item.imageId,{boxes:flow.regions,revision:item.revision,replaceLegacy:false})
            if (!current()) throw Error('当前账号或对话已变化。')
            const saved = await api.getDatasetAnnotation(id,item.imageId)
            if (String(saved.imageId) !== String(item.imageId) || saved.regions?.length !== flow.regions.length ||
                !saved.regions.some(row => Object.entries(flow.regions.at(-1)).every(([key,value]) => String(row[key]) === String(value)))) {
                throw Error('未能核实保存后的标注，请重新读取图片。')
            }
            return reply('已核实「' + saved.imageName + '」 #' + saved.imageId + ' 当前共有 ' + saved.regions.length + ' 条标注。')
        }
        case 'samples': {
            const page = await api.listDataSamples(id, { page:1,size:20 })
            return reply(label + '共有 ' + page.total + ' 个样本。\n' + page.records.map(row => row.imageName + ' #' + idOf(row) + ' · ' + row.mediaType).join('\n'))
        }
        case 'labels':
        case 'addLabel': {
            const result = await api.getAnnotationLabels(id)
            if (result.code !== 200 || !Array.isArray(result.data)) throw Error(result.msg || '未取得此数据集的标签。')
            if (flow.operation === 'labels') return reply(label + '包含 ' + result.data.length + ' 个标签。\n' +
                result.data.map(row => row.name + ' #' + idOf(row)).join('\n'))
            if (result.data.some(row => row.name === flow.name)) return reply(label + '已有标签「' + flow.name + '」。')
            if (!current()) throw Error('当前登录身份或权限已变化。')
            const created = await api.createAnnotationLabel(id, { name:flow.name,color:'#409eff' })
            if (created.code !== 200 || created.data?.name !== flow.name || !idOf(created.data)) throw Error(created.msg || '未能核实新增标签，请查询标签列表。')
            return reply(label + '已添加标签「' + flow.name + '」 #' + idOf(created.data) + '。')
        }
        case 'export': {
            const archive = await api.exportDataSamples(id,{})
            if (!(archive instanceof Blob) || !archive.size || archive.type.includes('json')) throw Error('未收到样本归档，请核对导出结果。')
            const signature = new Uint8Array(await archive.slice(0,2).arrayBuffer())
            if (signature[0] !== 80 || signature[1] !== 75) throw Error('导出内容不是 ZIP 归档。')
            if (!current()) throw Error('当前登录身份或权限已变化。')
            api.download(archive,'samples-' + id + '.zip')
            return reply(label + '的 ZIP 样本归档已生成并交给浏览器下载，大小 ' + archive.size + ' 字节。')
        }
        case 's3':
        case 'public': {
            const job = await api.importRemoteDataset({ datasetId: id, sourceId: flow.source.id, path: flow.path || '',
                directory: Boolean(flow.directory), annotationFormat: flow.format })
            if (!idOf(job) || String(job.datasetId) !== id) throw Error('导入提交结果待核对，请查询该数据集的导入记录。')
            const answer = reply(label + '已提交导入任务 ' + idOf(job) + '，当前状态 ' + job.jobState + '。')
            answer.data.remoteImport = {jobId:idOf(job), datasetId:id, sourceId:flow.source.id,
                importType:flow.operation === 'public' ? 'public' : flow.directory ? 's3-directory' : 's3-file'}
            return answer
        }
        case 'upload':
            return { data: { ...reply('请选择要导入' + label + '的本地文件，选择后会开始校验、上传并跟踪导入结果。').data,
                attachment: { id, name: authoritative.annotationName, format: flow.format } } }
        case 'imports': {
            const rows = await api.listDatasetImports(id)
            if (!current() || !Array.isArray(rows) || rows.some(job => String(job?.datasetId) !== id))
                throw Error('未能核对本项目的导入记录，请重新查询。')
            return reply('「' + authoritative.annotationName + '」' + (rows.length ? '的近期导入记录\n' +
                rows.slice(0,20).map(historyRow).join('\n') : '还没有导入记录。'))
        }
        case 'split': {
            const result = await api.splitDataSamples(id, { mode: 'random', trainPercent: flow.trainPercent,
                versionName: '训练验证划分 ' + flow.trainPercent + '%', seed: 42 })
            if (!idOf(result) || !result.versionNumber) throw Error('未取得划分版本，请查询历史版本。')
            return reply(label + '已保存划分 V' + result.versionNumber + '，训练样本 ' + result.trainCount +
                '，验证样本 ' + result.validationCount + '。版本 ID ' + idOf(result) + '。')
        }
        case 'statistics': {
            const stats = await api.dataStatistics(id)
            if (!Number.isSafeInteger(stats?.total)) throw Error('未取得样本统计。')
            return reply(label + '共有 ' + stats.total + ' 个样本，其中图片 ' + stats.images + ' 张，视频 ' + stats.videos + ' 个。')
        }
        case 'versions': {
            const rows = await api.listDataVersions(id)
            const result=reply(label + (rows.length ? '的版本共 ' + rows.length + ' 个。\n' + listVersions(rows) : '尚无保存版本。'))
            result.data.versionRefs=rows.slice(0,20).filter(v=>String(v.annotationId)===id && idOf(v)).map(v=>({dataset:id,version:idOf(v),number:v.versionNumber}))
            return result
        }
        case 'report':
        case 'generate': {
            const run = flow.operation === 'generate' ? api.generateTrainingDataset : api.viewTrainingDatasetReport
            const result = await run(id, () => !current())
            return packageReceipt(result)
        }
        case 'restore':
        case 'snapshot': {
            const saved = flow.operation === 'restore' ? await api.restoreDataVersion(id, idOf(flow.version))
                : await api.saveDataVersion(id, { name: flow.name, description: '' })
            if (!idOf(saved) || !saved.versionNumber) throw Error('未能核实保存结果，请查询版本列表。')
            return reply(label + '已保存 V' + saved.versionNumber + '「' + saved.versionName + '」，版本 ID ' + idOf(saved) + '。')
        }
        }
    }
}
