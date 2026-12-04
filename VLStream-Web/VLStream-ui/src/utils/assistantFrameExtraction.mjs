import { pageSelection } from './assistantShareDecisions.mjs'

const reply = answer => ({ data:{ answer, tools:[], sources:['VLS 数据管理 · 视频切图'] } })
const validId = /^[1-9]\d{0,18}$/
const asId = raw => (typeof raw === 'string' || Number.isSafeInteger(raw)) && validId.test(String(raw)) ? String(raw) : ''
const milliseconds = raw => (Number.isSafeInteger(raw) || typeof raw === 'string' && /^\d{1,9}$/.test(raw)) && Number(raw) >= 0 ? Number(raw) : null
const confirm = /^(?:确认执行|确认切图|确认|确定执行)[。！!]?$/u
const pendingStates = new Set(['QUEUED','PROCESSING'])
const operation = /视频切图|(?:视频)?抽帧|提取视频帧|视频截帧|从视频.{0,100}提取.{0,8}(?:图片|帧)|对视频.{0,100}切图/u
const stripNames = text => text.replace(/[「“"][^」”"\n]*[」”"]/gu, '')
const followUp = /^(?:请|帮我)?(?:查一下|看看|查看)?(?:刚才|上次|这次|刚刚)(?:的)?(?:视频)?(?:切图|抽帧)(?:任务)?(?:是否完成|完成了吗|好了没|做完了吗|怎么样了|的?进度|的?结果)[？?。]?$/u
export const continuesFrameExtraction = text => followUp.test(text.trim())
const jobStates = {QUEUED:'排队中',PROCESSING:'处理中',COMPLETED:'已完成',PARTIAL:'部分完成',FAILED:'失败',CANCELLED:'已取消'}
function intent(text) {
    if (continuesFrameExtraction(text)) return 'status'
    const command = stripNames(text)
    if (!operation.test(command) || /不要|无需|如果|假如|如何|怎么|能否|是否|取消|然后|并删除/u.test(command)) return null
    if (/进度|记录|结果|状态|任务\s*#/u.test(command) && /查|看|核对|跟踪|结果|进度/u.test(command)) return 'status'
    if (/完成了吗|好了没|做完了吗|怎么样了/u.test(command)) return 'status'
    return /[?？]|了吗|了没/u.test(command) ? null : 'create'
}
export const startsFrameExtraction = text => Boolean(intent(text.trim()))
const datasetTerm = /(?:数据集|项目)\s*(?:[「“"]([^」”"\n]+)[」”"]|#([1-9]\d{0,18}))/u
const videoTerm = /视频(?:文件|样本)?\s*(?:[「“"]([^」”"\n]+)[」”"]|#([1-9]\d{0,18}))/u
function target(text, pattern) {
    const match = text.match(pattern)
    return match ? match[1] || '#' + match[2] : ''
}
const describe = row => row.name + ' #' + row.id
function showRows(rows) {
    return rows.length ? '\n' + rows.map((row,i)=>(i+1)+'. '+describe(row)).join('\n') : ''
}
async function findTarget(api, projectId, input, check) {
    const direct = input.startsWith('#') && asId(input.slice(1))
    const nameField = projectId ? 'imageName' : 'annotationName'
    const projectPage = {page:1,size:20,keyword:input}
    if (direct) {
        const row = projectId ? await api.getDataSample(projectId,direct) : await api.getDataProject(direct)
        check()
        if (asId(row?.id) !== direct || (projectId && row.mediaType !== 'video')) throw Error('所选编号不属于当前数据集或视频，请重新选择。')
        return {selected:row}
    }
    const page = projectId ? await api.listDataSamples(projectId,{...projectPage,mediaType:'video'}) : await api.listDataProjects(projectPage)
    check()
    const rows = page.records.filter(r => asId(r.id) && (!projectId || r.mediaType === 'video'))
    const exact = rows.filter(r => input && (r[nameField] === input || (!projectId && r.projectCode === input)))
    const selected = exact.length === 1 && Number(page.total) <= page.records.length && exact[0]
    return {selected,rows: rows.map(r=>({id:asId(r.id),name:r[nameField]}))}
}

// Keep the row the user saw, even if the next request would sort the list differently.
async function chooseTarget(flow,api,projectId,input,check) {
    const key=projectId?'videoChoices':'projectChoices'
    const ordinal=flow[key] && /^(?:选(?:择)?)?第?[一二两三四五六七八九十0-9]+(?:个|项)?[。！!]?$/u.test(input)
        ? pageSelection(input.replace(/^选(?!择)/,'选择')) : 0
    const offered=ordinal && flow[key][ordinal-1]
    if(ordinal && !offered) return {rows:flow[key]}
    const found=await findTarget(api,projectId,offered?'#'+offered.id:input,check)
    if(offered && found.selected?.[projectId?'imageName':'annotationName']!==offered.name) {
        flow[key]=null
        throw Error('所选记录的名称已变化，请重新查询。')
    }
    flow[key]=found.selected?null:found.rows
    return found
}

const range = /(?:从|范围\s*[:：]?)?\s*(-?\d+(?:\.\d+)?)\s*秒?\s*(?:到|至|[-~～—])\s*(结尾|片尾|末尾|-?\d+(?:\.\d+)?)\s*秒?/u
const interval = /(?:每隔?|间隔)\s*[:：为]?\s*(-?\d+(?:\.\d+)?)\s*秒/u
const frameLimit = /(?:最多|上限|不超过)\s*[:：为]?\s*(-?\d+(?:\.\d+)?)\s*(?:张|帧)/u
const parameterHelp = '请说明切图范围和间隔，例如“0 到 5 秒，每 1 秒，最多 5 张”或“全片，每 2 秒”。也可回复“默认参数”：全片每 1 秒、最多 100 张。'
function updateSettings(settings, text) {
    if (text === '默认参数') return {startSeconds:0,endSeconds:null,intervalSeconds:1,maxFrames:100}
    const value = {...settings}
    const bounds = range.exec(text), step = interval.exec(text), limit = frameLimit.exec(text)
    if (bounds) {
        value.startSeconds = Number(bounds[1])
        value.endSeconds = /^\d|^-/.test(bounds[2]) ? Number(bounds[2]) : null
    } else if (/全片|整个视频|全部时长/u.test(text)) {
        value.startSeconds = 0
        value.endSeconds = null
    }
    if (step) value.intervalSeconds = Number(step[1])
    if (limit) value.maxFrames = Number(limit[1])
    if ((/最多|不超过|上限/u.test(text) && !limit) || (/间隔|每隔|每\s*\d/u.test(text) && !step)
        || (value.startSeconds != null && (value.startSeconds < 0 || value.startSeconds >= 86400))
        || (value.endSeconds != null && (value.endSeconds <= value.startSeconds || value.endSeconds > 86400))
        || (value.intervalSeconds != null && (value.intervalSeconds < 0.1 || value.intervalSeconds > 3600))
        || !Number.isInteger(value.maxFrames) || value.maxFrames < 1 || value.maxFrames > 1000)
        throw Error('切图时间须在 0 至 86400 秒内，结束晚于开始，间隔为 0.1 至 3600 秒，最多 1 至 1000 张。')
    return value
}
function checkJob(job, projectId, videoId, jobId) {
    const source = /^video:([1-9]\d{0,18})$/.exec(job?.sourceName || '')
    if (!asId(job?.id) || !asId(job?.datasetId) || job.importType !== 'video-frames' || !source ||
        (jobId && asId(job.id) !== jobId) || (projectId && asId(job.datasetId) !== projectId) || (videoId && source[1] !== videoId))
        throw Error('没有查到与此次视频切图匹配的任务回执。')
    return source[1]
}
async function receipt(api, job, check) {
    const jobId = asId(job.id)
    const videoId = checkJob(job)
    const state = jobStates[job.jobState] || '状态待核实'
    const prefix = '视频「' + job.filename + '」的切图任务 #' + jobId
    if (pendingStates.has(job.jobState)) return reply(prefix + ' 当前 ' + state + '。可问“这次切图完成了吗”。')
    if (!['COMPLETED','PARTIAL'].includes(job.jobState)) return reply(prefix + ' 当前 ' + state + '。请在数据集导入记录中查看详情。')
    const counts = [job.importedFiles,job.skippedFiles,job.failedFiles]
    if (!counts.every(n => n !== null && n !== undefined && Number.isSafeInteger(Number(n)) && Number(n) >= 0))
        return reply(prefix + ' 当前 ' + state + '，入库数量仍待核实。')
    let result = prefix + ' 当前 ' + state + '，新增 ' + counts[0] + ' 张、重复跳过 ' + counts[1] + ' 张、失败 ' + counts[2] + ' 张。'
    let rows
    try { rows = JSON.parse(job.resultJson || '[]') } catch { rows = [] }
    const sample = Array.isArray(rows) && rows.find(row => row && asId(row.id) && asId(row.videoId) === videoId && milliseconds(row.timestampMs) !== null)
    if (sample) {
        let origins
        try { origins = await api.getVideoFrameOrigins(asId(job.datasetId),asId(sample.id)) }
        catch { check(); return reply(result + '\n样本来源暂未核实。') }
        check()
        const timestamp = milliseconds(sample.timestampMs)
        if (origins.some(row => asId(row.videoId) === videoId && asId(row.sampleId) === asId(sample.id) && milliseconds(row.timestampMs) === timestamp))
            result += '\n已核对样本 #' + sample.id + ' 的来源，实际帧时间 ' + (timestamp / 1000).toFixed(3) + ' 秒。'
    }
    return reply(result)
}

export function createFrameExtraction(loadApi) {
    let active
    return async (body, ctx) => {
        const text = body.question.trim()
        const command = intent(text)
        if (!body.resume || active?.conversation !== body.conversationId || active?.expires <= Date.now()) active = null
        if (command && !(continuesFrameExtraction(text) && active?.action === 'status')) active = {conversation:body.conversationId,expires:Date.now()+300000,action:command,stage:'project',
            projectInput:target(text,datasetTerm), videoInput:target(text,videoTerm), settings:{maxFrames:100}}
        const flow = active
        if (!flow) return null
        if (!ctx.allowed('/data-management')) { active = null; return reply('当前账号没有数据集管理权限。') }
        if (/^(?:取消|停止办理|算了)$/u.test(text)) { active = null; return reply('本次视频切图办理已取消。') }
        const check = () => {
            if (active !== flow || !ctx.current() || !ctx.allowed('/data-management')) throw Error('当前账号、权限或对话已变化。')
        }
        const api = await loadApi()
        check()
        if (flow.action === 'status') {
            const idText = command ? text.match(/(?:切图|抽帧)(?:任务)?(?:进度|记录|结果|状态)?\s*#\s*([1-9]\d{0,18})/u)
                : !flow.choosingStatusProject && text.match(/^#?([1-9]\d{0,18})$/u)
            const ordinal = flow.offeredJobs && !command && /^(?:选(?:择)?)?第?[一二两三四五六七八九十0-9]+(?:个|项)?[。！!]?$/u.test(text) ? pageSelection(text.replace(/^选(?!择)/,'选择')) : 0
            const chosen = ordinal && flow.offeredJobs[ordinal-1]
            if (ordinal && !chosen) return reply('请回复当前列表中的序号。')
            const id = chosen || idText?.[1] || flow.jobId
            if (!flow.project && (!id || flow.projectInput || flow.choosingStatusProject)) {
                const input = flow.choosingStatusProject ? text : flow.projectInput
                const found = await chooseTarget(flow,api,null,input,check)
                if (!found.selected) {
                    flow.choosingStatusProject = true
                    flow.jobId = id
                    return reply('请选择要查看切图记录的数据集，可回复列表序号或数据集准确名称。' + showRows(found.rows))
                }
                flow.choosingStatusProject = false
                flow.project = {id:asId(found.selected.id),name:found.selected.annotationName}
            }
            if (!id) {
                const rows = await api.listDatasetImports(flow.project.id)
                check()
                const jobs = rows.filter(row => row.importType === 'video-frames' && asId(row.datasetId) === flow.project.id && asId(row.id))
                flow.offeredJobs=jobs.slice(0,20).map(row=>asId(row.id))
                return reply(jobs.length ? '请选择要核对的切图记录，例如“第一个”。\n' + jobs.slice(0,20)
                    .map((row,i) => (i+1)+'. '+row.filename + ' #' + row.id + ' · ' + (jobStates[row.jobState] || '状态待核实') + (row.createTime?' · '+row.createTime:'')).join('\n') : '最近的导入记录中未找到视频切图任务。')
            }
            const {job} = await api.getDatasetUpload(id)
            check(); checkJob(job,flow.project?.id,flow.video?.id,id)
            flow.jobId=id;flow.offeredJobs=null
            return receipt(api,job,check)
        }
        if (flow.stage === 'confirm' && !confirm.test(text)) flow.stage = 'settings'
        const usePromptTargets = command || flow.invalidSettings
        if (usePromptTargets || flow.stage === 'settings') {
            try { flow.settings = updateSettings(flow.settings,stripNames(text)) }
            catch (error) { flow.invalidSettings = true; return reply(error.message + ' ' + parameterHelp) }
            flow.invalidSettings = false
        }
        if (flow.stage === 'project') {
            const input = usePromptTargets ? flow.projectInput : text
            const found = await chooseTarget(flow,api,null,input,check)
            if (!found.selected) return reply('要从哪个数据集的视频切图？请回复列表序号或准确名称。' + showRows(found.rows))
            flow.project = {id:asId(found.selected.id),name:found.selected.annotationName}
            flow.stage = 'video'
            flow.pickingVideo = false
        }
        if (flow.stage === 'video') {
            const input = flow.pickingVideo ? text : flow.videoInput
            const found = await chooseTarget(flow,api,flow.project.id,input,check)
            if (!found.selected) {
                flow.pickingVideo = true
                return reply('请选择「' + flow.project.name + '」中的视频，回复列表序号或完整文件名。' +
                    (found.rows.length ? showRows(found.rows) : ' 当前查询没有匹配的视频。'))
            }
            flow.video = {id:asId(found.selected.id),name:found.selected.imageName}
            flow.stage = 'settings'
        }
        if (flow.stage === 'settings') {
            const p = flow.settings
            if (p.startSeconds == null || p.intervalSeconds == null) return reply(parameterHelp)
            flow.stage = 'confirm'
            const upper = p.endSeconds == null ? p.maxFrames : Math.min(p.maxFrames,Math.ceil((p.endSeconds-p.startSeconds)/p.intervalSeconds))
            return reply('切图预览：数据集「' + flow.project.name + '」 #' + flow.project.id + '，视频「' + flow.video.name + '」 #' + flow.video.id +
                '。从 ' + p.startSeconds + ' 秒到' + (p.endSeconds == null ? '片尾' : ' ' + p.endSeconds + ' 秒（不含）') +
                '，每 ' + p.intervalSeconds + ' 秒一张，预计最多 ' + upper + ' 张。解码后的 JPEG 将自动加入此数据集，重复内容会跳过，原视频保留。回复“确认执行”开始。')
        }
        if (flow.stage !== 'confirm' || !confirm.test(text)) return null
        const project = await api.getDataProject(flow.project.id)
        check()
        const video = await api.getDataSample(flow.project.id,flow.video.id)
        check()
        if (asId(project?.id) !== flow.project.id || project.annotationName !== flow.project.name || asId(video?.id) !== flow.video.id ||
            video.imageName !== flow.video.name || video.mediaType !== 'video') { active=null; return reply('项目或原视频已变化，请重新选择。') }
        // The original service atomically coalesces queued or processing jobs for these exact parameters.
        flow.stage = 'submitted'
        flow.action = 'status'
        let job
        try { job = await api.extractVideoFrames({datasetId:flow.project.id,videoId:flow.video.id,...flow.settings}) }
        catch (error) {
            check()
            if (error.response && error.response.status < 500) throw error
            return reply('切图提交结果尚未核实，请先查询“查看视频切图记录”找到原任务，再决定是否重新办理。')
        }
        check(); checkJob(job,flow.project.id,flow.video.id)
        flow.jobId = asId(job.id)
        let saved
        try { saved = (await api.getDatasetUpload(flow.jobId)).job }
        catch {
            check()
            return reply('已取得切图任务 #' + flow.jobId + ' 的受理回执，进度尚未核实。可问“这次切图完成了吗”。')
        }
        check(); checkJob(saved,flow.project.id,flow.video.id,asId(job.id))
        return receipt(api,saved,check)
    }
}
