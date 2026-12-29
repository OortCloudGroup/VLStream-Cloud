import { reviewModel } from './assistantReviewModel.mjs'
import { shareRequestLabels } from './videoSquareSharing.mjs'
import { isSharedPagePreview, pageSelection, previewSharedDevice, browseSharedDevices, requestSharedAccess, decideSharedAccess } from './assistantShareDecisions.mjs'
import { configureRecording } from './assistantRecordingSettings.mjs'

const operations = [
    ['closePreview', /^(?:关闭|关掉|停止)(?:刚才(?:打开)?的|本次(?:打开)?的|刚打开的)?(?:实时)?(?:视频预览|预览|实时画面)$/],
    ['find', /^(?:查找|搜索)(?:摄像头|设备)$/],
    ['available', /^(?:查看|列出|查询|有哪些)(?:可用|可预览|可以预览)(?:的)?(?:设备|摄像头)$/],
    ['sources', /^(?:查看|查询|检查)(?:平台)?(?:录像通道|录像状态|录制状态)$/],
    ['segments', /^(?:查看|查询|列出)(?:平台)?(?:录像片段|录像列表)$/],
    ['verify', /^(?:验证|校验|检查)(?:平台)?录像片段$/],
    ['playClip', /^播放(?:平台)?录像片段$/],
    ['settings', /^(?:查看|查询)录像(?:设置|计划|保留时间)$/],
    ['retention', /^(?:设置|修改|更改)录像保留(?:期限|时间)$/],
    ['schedule', /^(?:设置|开启|启用|修改)(?:定时录像|录像计划)$/],
    ['unschedule', /^(?:停用|关闭|取消)(?:定时录像|录像计划)$/],
    ['start', /^(?:开始|开启|启动)(?:平台|手动)?(?:录像|录制)$/],
    ['stop', /^(?:停止|关闭|结束)(?:平台|手动)?(?:录像|录制)$/],
    ['playback', /^(?:打开|查看|播放)(?:视频回放|录像回放|历史录像)$/],
    ['preview', /^(?:预览|实时预览|预览设备|打开实时预览|查看实时画面)$/],
    ['firmware', /^(?:查看|查询|检查)(?:固件(?:版本|升级)|可用固件|OTA任务|升级进度)$/i],
    ['ipcOpen', /^(?:打开|进入)(?:IPC)?(?:原厂页面|原厂后台|远程管理后台)$/i],
    ['ipc', /^(?:查看|检查|查询)(?:IPC)?(?:远程管理|隧道)状态$/i],
    ['upgrade', /^(?:升级固件|固件升级|下发固件升级|执行OTA升级)$/i],
    ['visibility', /^(?:查看|查询)(?:设备)?共享状态$/],
    ['public', /^(?:将设备设为公开|公开设备|设为公开共享)$/],
    ['private', /^(?:将设备设为私有|私有化设备|设为私有)$/],
    ['sharedPreview', /^(?:播放|预览)(?:共享设备|共享摄像头|共享视频)$/],
    ['directory', /^(?:查看|列出|查询)(?:共享设备|共享目录)$/],
    ['applications', /^(?:查看|列出|查询)我的共享申请$/],
    ['apply', /^(?:申请查看共享设备|申请查看权限|申请共享视频)$/],
    ['queue', /^(?:查看|查询|列出)(?:待审批共享申请|共享审批队列)$/],
    ['grants', /^(?:查看|查询|列出)(?:共享授权记录|设备共享授权)$/],
    ['approve', /^(?:批准|同意)共享申请$/],
    ['reject', /^(?:拒绝|驳回)共享申请$/],
    ['revoke', /^(?:撤销|收回)(?:共享|查看)授权$/],
    ['runtime', /^(?:检查|查看|查询)(?:平台)?录像运行环境$/],
]
const reviewOps = new Set(['deviceReview','deviceReviewOn','deviceReviewOff'])
const vlstreamDeviceOps = new Set(['firmware','upgrade','ipc','ipcOpen','ipcList',...reviewOps])
const shareDecisions = new Set(['queue','grants','approve','reject','revoke'])
const sharingOps = new Set(['visibility','public','private','sharedPreview','directory','applications','apply',...shareDecisions])
const pathFor = op => vlstreamDeviceOps.has(op) ? '/vlstream/device' :
    sharingOps.has(op) || ['preview','closePreview','find','available'].includes(op) ? '/video-square' : '/video-playback'
const yes = /^(?:确认(?:执行|办理)?|确定执行|同意执行|confirm)[。！!]?$/i
const cancel = /^(?:取消(?:本次(?:办理|操作)?)?|停止办理|算了|cancel)[。！!]?$/i
const stableId = id => (typeof id === 'string' || Number.isSafeInteger(id)) && String(id).length > 0 ? String(id) : ''
const streamKey = id => String(id ?? '')
const on = value => value === true || value === 1 || value === '1'
const states = { RECORDING:'正在收帧录制', IDLE:'未录制', STARTING:'正在连接', STOPPING:'正在停止',
    UNKNOWN:'录像状态待确认', RETRYING:'录制异常，等待重试', WAITING:'等待录像资源' }
const channelName = row => row.source?.channelName || row.source?.name || row.stream_id || '设备主码流'
const today = (offset=0) => new Intl.DateTimeFormat('sv-SE', {timeZone:'Asia/Shanghai'}).format(new Date(Date.now() + offset*86400000))
const response = answer => ({ data: { answer, tools: [] } })

function previewRequest(text) {
    const listed = /^(?:请|麻烦)?(?:帮我)?(?:播放|预览|打开|查看)(?:刚才|上面|上次)(?:的)?(?:列表)?(?:里|中)?(?:的)?\s*第\s*([一二两三四五六七八九十\d]+)\s*台(?:设备|摄像头|摄像机)?(?:的(?:实时画面|实时视频|直播))?[。！!]?$/u.exec(text.trim())
    if (listed && pageSelection('第'+listed[1]+'台')) return '预览第'+listed[1]+'台'
    return text.replace(/^(?:请|麻烦)?(?:帮我|给我)?(?:打开|查看|看看|播放)\s*(.+?)\s*的(?:实时画面|实时视频|实时预览|直播)[。？！!?]?$/, '预览$1').trim()
}
function listedClipOrdinal(text) {
    const match = /^(?:请|麻烦)?(?:帮我)?(?:播放|回放|打开)(?:刚才(?:列表(?:里|中))?的?)?(第[一二两三四五六七八九十\d]+)(?:段|个片段)(?:录像)?[。！!]?$/u.exec(text.trim())
    return match ? pageSelection(match[1]) : 0
}
function reviewFollowup(text) {
    const phrase=text.trim().replace(/^(?:那就|那|请|麻烦)?(?:帮我)?/, '')
    const change=/^(?:把|将)(?:它|这个开关|这台设备的自动复核)(打开|开启|启用|关掉|关闭|停用)[。！!]?$/.exec(phrase)
    const verb=change?.[1] || /^(打开|开启|启用|关掉|关闭|停用)(?:它|这个开关)[。！!]?$/.exec(phrase)?.[1]
    if (verb) return /打开|开启|启用/.test(verb) ? 'deviceReviewOn' : 'deviceReviewOff'
    if (/^(?:它|这个开关)(?:现在)?(?:开着吗|开了吗|关了吗|是否开启)[？?。]?$/.test(phrase)) return 'deviceReview'
    if (/^(?:再查一下|再看看|查一下)(?:它|这台设备)(?:的)?(?:自动复核)?(?:状态|开关)[？?。]?$/.test(phrase)) return 'deviceReview'
    return null
}
export const continuesVideoSelection = (text, previous) => previous?.nativeFlow === 'video' &&
    (isSharedPagePreview(previewRequest(text)) || !!listedClipOrdinal(text) || previous.deviceReviewResult && !!reviewFollowup(text))

function intent(question) {
    const spoken = question.trim().replace(/^(?:请|麻烦)?(?:帮我|给我)?/, '')
    if (/^(?:打开|播放|看看|看一下)(?:一个|一路|一台)?(?:摄像头|摄像机|视频|实时画面)(?:[，, ]*(?:哪台都行|随便一台|任选一台|任意一台))?[。！!]?$/u.test(spoken))
        return {operation:'preview', anyOnline:true}
    if (/^(?:查一下|看看|查询|列出)?(?:当前|现在)?(?:有)?哪些(?:设备|摄像机|摄像头)(?:能|可以)(?:打开|访问|进入)(?:IPC)?原厂(?:后台|页面)[？?。]?$/i.test(spoken)) return {operation:'ipcList'}
    const deviceTerm = '设备(?:[「“"]([^」”"]+)[」”"])?'
    const feature = '(?:的)?自动复核(?:开关|状态)?'
    const inquiry = new RegExp('^(?:查一下|查看|查询|看看)?' + deviceTerm + feature +
        '(?:是否(?:已)?开启|开了吗|开着吗|是否启用|是什么|怎么样)[？?。]?$').exec(spoken)
    if (inquiry) return {operation:'deviceReview',target:inquiry[1]}
    const review = new RegExp('^(查看|查询|查一下|看看|开启|打开|启用|关闭|关掉|停用)(?:这台)?' +
        deviceTerm + feature + '([？?。]?)$').exec(spoken)
    if (review) {
        const read=/查看|查询|查一下|看看/.test(review[1])
        if (!read && /[？?]/.test(review[3])) return null
        return {operation:read?'deviceReview':/开启|打开|启用/.test(review[1])?'deviceReviewOn':'deviceReviewOff',target:review[2]}
    }
    if (listedClipOrdinal(question)) return {operation:'listedClip'}
    let text = previewRequest(question.trim()).replace(/^(?:请|麻烦)?(?:帮我|给我)?/, '').replace(/[。？?！!]$/, '').trim()
    if (isSharedPagePreview(text)) return null
    const quoted = text.match(/(?:为|给|对)?(?:设备|摄像头)?[「“"]([^」”"]+)[」”"](?:的)?/)
    if (quoted) text = text.replace(quoted[0], '').trim()
    const dateToken = text.match(/\d{4}-\d{2}-\d{2}|今天|昨天|前天/)?.[0]
    const offsets = {今天:0,昨天:-1,前天:-2}
    const date = Object.hasOwn(offsets,dateToken) ? today(offsets[dateToken]) : dateToken
    const timed = /^(回放|播放|看看|查一下|查询)\s*([^，,;；？?]*?)\s*(今天|昨天|前天|\d{4}-\d{2}-\d{2})\s*(\d{1,2})[:：](\d{2})(?:[:：](\d{2}))?\s*(的录像|有没有录像)$/u.exec(text)
    if (timed && timed[3]===dateToken && !/然后|不要|顺便|假如/.test(timed[2])) {
        const point = new Date(date+'T'+timed[4].padStart(2,'0')+':'+timed[5]+':'+(timed[6]||'00')+'+08:00')
        if (Number(timed[4])>=24 || !Number.isFinite(+point) || new Intl.DateTimeFormat('sv-SE',{timeZone:'Asia/Shanghai'}).format(point)!==date)
            return {operation:'invalidTime'}
        return {operation:/^(播放|回放)$/.test(timed[1])&&timed[7]==='的录像'?'playClip':'segments',
            date,target:quoted?.[1]||timed[2].trim(),at:+point,clock:timed[4].padStart(2,'0')+':'+timed[5]+':'+(timed[6]||'00')}
    }
    // A question about recorded footage queries the archive only. Keep the day and
    // exact device text together, rather than asking the model to reconstruct either.
    if (dateToken && !/[，,；;\n]|然后|顺便|并且|如果|假如|不要|不用|别查|还是/.test(text)) {
        const archive = /^(?:我想|想)?(?:看看|查查|看一下|查一下|查看|查询)?([^「」“”"？?]*?)(今天|昨天|前天|\d{4}-\d{2}-\d{2})(?:都录了哪些(?:录像)?片段|有没有(?:录下来(?:的)?|保存的)?录像|有哪些录像(?:片段)?|的录像(?:片段)?(?:有哪些)?)$/u.exec(text)
        if (archive) return {operation:'segments',target:quoted?.[1] || archive[1].trim(),date}
    }
    if (dateToken) text = text.replace(dateToken, '').replace('当天的','').replace('当天','').replace(/^(查看|查询|列出|播放|验证)的/,'$1').trim()
    let target = quoted?.[1]
    let operation = operations.find(([,regex]) => regex.test(text))
    if (!operation && quoted && /^(?:预览|播放)共享$/.test(text)) operation=['sharedPreview']
    if (!operation && quoted && /^(查找|搜索)$/.test(text)) operation=['find']
    if (!operation && !quoted) {
        const named = /^(查看|查询|检查|验证|播放)(.+?)的(录像状态|录像片段|固件版本|共享状态)$/.exec(text)
        const record = /^(?:给|为)(.+?)(开始|停止)(?:手动)?录像$/.exec(text)
        const preview = /^(预览|搜索设备|查找设备)(.+)$/.exec(text)
        if (named) { operation = operations.find(([,regex]) => regex.test(named[1]+named[3])); target = named[2] }
        else if (record) { operation = [record[2]==='开始'?'start':'stop']; target=record[1] }
        else if (preview) { operation = [preview[1]==='预览'?'preview':'find']; target=preview[2] }
    }
    if (!operation || (operation[0] === 'closePreview' && quoted) || (date && !['segments','verify','playClip'].includes(operation[0]))) return null
    return { operation: operation[0], target:target?.trim(), date }
}
export function requestsVideoLookup(question) {
    const request = intent(question)
    return request?.anyOnline || request?.operation === 'available' || request?.operation === 'segments' ||
        request?.operation === 'playClip' || request?.operation === 'listedClip' || request?.operation === 'invalidTime'
}
export const startsVideoFlow = question => Boolean(intent(question))
export const videoFlowPath = question => {
    const request = intent(question)
    return request && pathFor(request.operation)
}

// Dropped frames count towards totalVideoFrames but were never displayed.
export function previewAdvanced(previous, sample) {
    if (!previous) return false
    if (sample.frames != null && previous.frames != null) return sample.frames > previous.frames
    return sample.time > previous.time
}

// Use the selected full-size player, excluding thumbnails and other devices.
export async function readPreviewFrame(id, current, kind = 'device', playRequest) {
    const before = new WeakMap()
    const until = Date.now() + 15000
    while (current() && Date.now() < until) {
        const players = [...document.querySelectorAll(kind === 'clip' ? '[data-playback-clip]' : '[data-preview-device]')].filter(p =>
            (kind === 'clip' ? p.dataset.playbackClip : p.dataset.previewDevice) === id && p.getClientRects().length &&
            (!playRequest || p.dataset.playbackRequest === playRequest))
        for (const player of players) {
            for (const video of player.querySelectorAll('video')) {
                if (video.paused || video.readyState < 2 || !video.videoWidth || !video.videoHeight) continue
                const quality = video.getVideoPlaybackQuality?.()
                const sample = {frames:Number.isFinite(quality?.totalVideoFrames) && Number.isFinite(quality.droppedVideoFrames)
                    ? quality.totalVideoFrames - quality.droppedVideoFrames : null, time:video.currentTime}
                if (previewAdvanced(before.get(video), sample))
                    return {width:video.videoWidth,height:video.videoHeight}
                before.set(video,sample)
            }
        }
        await new Promise(resolve=>setTimeout(resolve,250))
    }
    return null
}

export async function inspectRecordingClip(blob, signal) {
    if (signal?.aborted) throw Error('已取消片段检查。')
    if (!(blob instanceof Blob) || blob.size === 0) throw Error('没有取得可用的录像文件。')
    const video = document.createElement('video')
    const url = URL.createObjectURL(blob)
    video.muted = true
    video.preload = 'auto'
    try {
        return await new Promise((resolve,reject) => {
            const abort = () => finish(null, '已取消片段检查。')
            function finish(result,reason) {
                clearTimeout(timer)
                video.onloadeddata = video.onerror = null
                signal?.removeEventListener('abort',abort)
                if (reason) reject(Error(reason))
                else resolve(result)
            }
            const timer = setTimeout(() => finish(null,'未在等待时限内解码录像帧。'),15000)
            signal?.addEventListener('abort',abort,{once:true})
            video.onloadeddata = () => {
                if (!video.videoWidth || !video.videoHeight || !(video.duration>0) || !Number.isFinite(video.duration))
                    return finish(null,'片段未能提供有效视频帧和时长。')
                finish({width:video.videoWidth,height:video.videoHeight,seconds:video.duration})
            }
            video.onerror = () => finish(null,'浏览器未能解码此录像文件。')
            video.src = url
            video.load()
        })
    } finally {
        video.removeAttribute('src')
        video.load()
        URL.revokeObjectURL(url)
    }
}

function optionsText(rows) {
    return rows.slice(0, 20).map((row,i) => (i + 1) + '. ' + row.label + '  [' + row.id + ']').join('\n')
}

// IDs from the presented list bind ordinals, even if a subsequent catalog read is reordered.
function choose(flow, stage, rows, text, allowSingle = true) {
    const offered = flow.options?.stage === stage ? flow.options.ids : []
    const ordinal = offered.length && /^(?:选(?:择)?)?第?([\d一二两三四五六七八九十]+)(?:个|条|项|台|段)?$/.exec(text || '')
    const chosen = flow[stage] || (ordinal && offered[pageSelection(ordinal[1])-1])
    const exact = rows.filter(row => chosen ? row.id === chosen :
        !ordinal && (text ? row.id === text || row.names.includes(text) : allowSingle && rows.length === 1))
    if (exact.length === 1) {
        flow[stage] = exact[0].id
        if (flow.options?.stage === stage) flow.options = null
        return exact[0].item
    }
    if (chosen && !rows.some(row => row.id === chosen)) throw Error('原先选中的对象已变化，请重新发起办理。')
    flow.stage = stage
    flow.options = {stage, ids: rows.slice(0,20).map(row => row.id)}
}

export function createAssistantVideoFlows(loadApi) {
    let active, lastPreview
    return async function handle(body, { allowed, current, identityCurrent, identity, navigate, closePreview, signal }) {
        const text = previewRequest(body.question.trim())
        const start = intent(text)
        if (active && (body.resume === false || active.conversation !== body.conversationId || active.expires <= Date.now())) active = null
        if (active?.stage === 'reviewed') {
            const op=reviewFollowup(text)
            if (op && !start) {
                if (!active.ownerCurrent?.()) { active=null; return response('登录身份已变化，请重新选择设备。') }
                active.operation=op
                active.stage='device'
            } else active=null
        }
        const isListed = start?.operation === 'listedClip'
        const offeredClips = active?.stage === 'listedClips' ? active.listedClipIds :
            active?.stage === 'clip' && active.operation==='playClip' ? active.options?.ids : null
        if (isListed && !offeredClips) {
            active=null
            return response('请先列出要查看的设备和日期的录像片段，再按列表序号回放。')
        }
        if (start && !isListed) {
            if (start.operation !== 'closePreview') lastPreview = null
            active = { ...start, conversation: body.conversationId, expires: Date.now() + 300000, stage:'device' }
        }
        if (!active) return null
        const pageStep = active.stage==='listedClips' && /^(?:下一页|上一页)[。！!]?$/.test(text) ? (text.startsWith('下')?1:-1) : 0
        if (isListed) {
            const id=offeredClips[listedClipOrdinal(text)-1]
            if (!allowed('/video-playback') || !current()) { active=null; return response('当前无法访问录像回放。') }
            if (!id) return response('请回复刚才录像列表中显示的片段序号。')
            active.clip=id
            active.operation='playClip'
        } else if (active.stage === 'listedClips' && !pageStep && !cancel.test(text)) {
            active=null
            return null
        }
        const flow = active
        let op = flow.operation
        const finish = message => { if (active === flow) active = null; return response(message) }
        if (!allowed(pathFor(op))) return finish('当前账号没有对应业务页面的访问权限。')
        if (reviewOps.has(op) && !allowed('/llm-review-tasks')) return finish('当前账号没有大模型复核权限。')
        if (op==='invalidTime') return finish('请提供有效的北京时间，例如“回放东门昨天 20:15:30 的录像”。')
        if (op === 'closePreview') {
            const target = lastPreview
            if (!target || target.conversation !== body.conversationId || !target.identity() || !current())
                return finish('本次对话没有可关闭的实时预览。')
            lastPreview = null
            return finish(await closePreview?.(target) ? '已关闭「' + target.name + '」的预览窗口。' :
                '刚才的预览窗口已关闭或已变化，未关闭其他画面。')
        }
        if (cancel.test(text)) return finish('已取消本次办理。')
        const confirming = !start && flow.stage === 'confirm'
        if (confirming && !yes.test(text)) { active = null; return null }
        const check = () => { if (!current() || active !== flow || !allowed(pathFor(op))) throw Error('会话、页面授权或办理目标已变化。') }
        const api = await loadApi()
        check()
        function approve(key, details) {
            if (confirming && flow.confirmation === key) {
                flow.stage = 'executing'
                flow.confirmation = null
                return true
            }
            flow.stage = 'confirm'
            flow.confirmation = key
            flow.prompt = details + '\n请回复“确认执行”或“取消”。'
            return false
        }
        try {
            if (op === 'queue') {
                const permissions = await api.sharePermissions(identity?.token,signal)
                check()
                if (!Array.isArray(permissions)) return finish('未能核对设备共享审批权限，本次未查询待审申请。')
                if (!permissions.includes('vlstream:device:share:approve'))
                    return finish('当前账号没有设备共享审批权限，无法查看待审申请。请联系设备所属租户的共享审批人员。')
            }
            if (op === 'apply') return await requestSharedAccess({flow,api:api.sharing,text,start,choose,optionsText,check,approve,finish})
            if (op === 'runtime') {
                const runtime = await api.recording.runtime()
                return finish(runtime?.ready === true ? '平台录像运行环境已就绪。' : '平台录像运行环境未就绪。' + (runtime?.message || ''))
            }
            if (op === 'directory' || op === 'sharedPreview') {
                const result = await browseSharedDevices({flow,api:api.sharing,text,start,check,finish})
                if (!result && flow.operation === 'sharedPreview' && flow.sharedDevice) return await previewSharedDevice({flow,api:api.sharing,check,finish})
                if (!result && flow.operation === 'apply') return await requestSharedAccess({flow,api:api.sharing,text,start,check,approve,finish})
                if (!result) active = null
                return result
            }
            if (op === 'applications') {
                const rows = (await api.sharing.mine())?.data
                if (!Array.isArray(rows)) throw Error('共享申请响应无效。')
                check()
                const result = finish('我的共享申请共 ' + rows.length + ' 条。\n' + rows.slice(0,20).map((r,i) => (i+1)+'. '+(r.deviceName || '未命名设备')+' · '+(shareRequestLabels[r.status] || '状态未识别')).join('\n'))
                result.data.sharedApplicationRefs = rows.slice(0,20).map(r => /^[a-f0-9]{32}$/i.test(r.deviceRef) ? r.deviceRef : null)
                return result
            }
            const catalog = await api.catalog({ signal, silentError:true })
            check()
            const devices = catalog.devices.filter(d => !vlstreamDeviceOps.has(op) && !sharingOps.has(op) || d.sources.some(s => s.protocol === 'VLSTREAM'))
            const rows = devices.map(d => ({ id:stableId(d.id), names:[d.deviceName,d.deviceId], label:d.deviceName + ' · ' + (d.deviceId || d.id) +
                ' · ' + ({ONLINE:'在线',OFFLINE:'离线',UNKNOWN:'状态未知'}[d.status] || '状态未知'), item:d })).filter(r => r.id)
            if (op === 'ipcList') {
                if (!flow.ipcIds) {
                    flow.ipcOwner=identityCurrent || current
                    flow.ipcIds=rows.map(row=>row.id)
                    flow.ipcPage=0
                } else if (!flow.ipcOwner()) {
                    return finish('登录身份已变化，请重新查询设备目录。')
                } else if (/^(?:下一页|上一页)[。！!]?$/u.test(text)) {
                    flow.ipcPage=Math.max(0,Math.min(Math.ceil(flow.ipcIds.length/20)-1,flow.ipcPage+(text.startsWith('下')?1:-1)))
                } else {
                    const index=pageSelection(text)
                    if (!index) { active=null;return null }
                    const picked=flow.ipcReady?.[index-1]
                    if (!picked) return response('请选择当前页已就绪设备的序号。')
                    if (!rows.some(r=>r.id===picked.id && r.item.deviceId===picked.deviceId)) return finish('设备目录已变化，请重新查询。')
                    flow.operation='ipcOpen'
                    flow.device=picked.id
                    flow.stage='device'
                    op=flow.operation
                }
                if (op==='ipcList') {
                    if (!flow.ipcIds.length) return finish('当前授权目录没有支持 IPC 远程管理的设备。')
                    const reasons=new Map(), ready=[]
                    const add=reason=>reasons.set(reason,(reasons.get(reason)||0)+1)
                    const page=flow.ipcIds.slice(flow.ipcPage*20,flow.ipcPage*20+20)
                    for (const key of page) {
                        check()
                        const row=rows.find(r=>r.id===key)
                        if (!row) {add('目录已变化');continue}
                        if (row.item.status==='OFFLINE') {add('目录显示离线');continue}
                        try {
                            const id=row.item.deviceId, sources=row.item.sources.filter(s=>s.protocol==='VLSTREAM' && stableId(s.rowId))
                            if (!id || sources.length!==1) {add('设备来源待核实');continue}
                            const d=(await api.detail(sources[0].rowId,{silentError:true}))?.data?.device
                            check()
                            if (!d || d.deviceId!==id || stableId(d.id)!==stableId(sources[0].rowId)) {add('设备详情待核实');continue}
                            const status=(await api.ipcStatus(id))?.data
                            check()
                            if (status?.deviceId!==id || typeof status.featureEnabled!=='boolean' || typeof status.configured!=='boolean') {add('远程管理状态待核实');continue}
                            const reason=ipcBlockReason(d,status)
                            if (reason) add(reason.replace(/。$/,''))
                            else if (!status.endpointId || status.configGeneration==null) add('远程管理配置待核实')
                            else ready.push(row)
                        } catch {check();add('状态读取未成功')}
                    }
                    check()
                    flow.ipcReady=ready.map(r=>({id:r.id,deviceId:r.item.deviceId}))
                    const pages=Math.ceil(flow.ipcIds.length/20)
                    const lines=['第 '+(flow.ipcPage+1)+' / '+pages+' 页，已检查 '+page.length+' 台设备。具备原厂后台访问条件的有 '+ready.length+' 台。',
                        ...ready.map((r,i)=>(i+1)+'. '+r.item.deviceName), ...[...reasons].map(([reason,n])=>reason+'：'+n+' 台。')]
                    if (ready.length) lines.push('回复“第一台”等序号可核对设备并打开访问确认。')
                    if (pages>1) lines.push('可回复“下一页”或“上一页”。')
                    return response(lines.join('\n'))
                }
            }
            if (op === 'find' || op === 'available') {
                const matches = rows.filter(r => (!flow.target || api.matches(r.item,flow.target)) &&
                    (op === 'find' || r.item.status === 'ONLINE' && r.item.sources.some(api.canPreview)))
                const answer = '授权目录中匹配 ' + matches.length + ' 台设备。' + (matches.length>20?'以下显示前 20 台。':'') + '\n' + optionsText(matches)
                if (!matches.length) return finish(answer)
                flow.operation='preview'
                flow.stage='listedDevices'
                flow.listedIds=matches.slice(0,20).map(row=>row.id)
                return response(answer + '\n可回复“预览第几台”查看所列设备的实时画面。')
            }
            if (flow.stage === 'listedDevices') {
                const index = pageSelection(text)
                if (!index) {active=null;return null}
                const id = flow.listedIds[index-1]
                if (!id) return response('请回复刚才列表中显示的序号。')
                const match = rows.find(row=>row.id===id)
                if (!match) return finish('刚才列出的设备已不在当前授权目录，请重新查询。')
                flow.device=id
            }
            if (op === 'preview' && flow.anyOnline) {
                const candidate = rows.find(r => r.item.status === 'ONLINE' && r.item.sources?.some(api.canPreview))
                if (!candidate) return finish('当前授权目录中没有在线且支持实时预览的设备。')
                flow.device = candidate.id
            }
            if (!rows.length) return finish('当前授权目录中没有符合条件的设备。')
            const device = choose(flow,'device',rows,start ? flow.target : flow.stage === 'device' ? text : null, false)
            if (!device) return response('请选择设备，可回复完整名称、设备 ID 或下列序号。\n' + optionsText(rows))
            if (op === 'preview') {
                check()
                await navigate({path:'/video-square',query:{assistantPreview:stableId(device.id),assistantPreviewRequest:body.requestId}})
                check()
                lastPreview = {id:stableId(device.id),request:body.requestId,name:device.deviceName,
                    conversation:body.conversationId,identity:identityCurrent || current}
                const frame = await api.previewFrame(stableId(device.id),current)
                return finish(frame ? '「' + device.deviceName + '」的实时画面正在播放，分辨率 ' + frame.width + '×' + frame.height + '。'
                    : '已请求在视频广场预览「' + device.deviceName + '」，尚未核实连续出画。')
            }
            const sources = device.sources.filter(s => !vlstreamDeviceOps.has(op) && !sharingOps.has(op) || s.protocol === 'VLSTREAM')
                .filter(s => stableId(s.rowId)).map(s => ({id:s.protocol + ':' + s.rowId,names:[s.protocol],label:s.protocol,item:s}))
            if (!sources.length) return finish('该设备没有可用的视频来源。')
            const source = choose(flow,'source',sources,!start && flow.stage === 'source' ? text : null)
            if (!source) return response('请选择设备来源。\n' + optionsText(sources))
            const { protocol, rowId } = source
            const target = device.deviceName + '（' + protocol + ':' + rowId + '）'
            if (vlstreamDeviceOps.has(op) || sharingOps.has(op)) {
                const detail = (await api.detail(rowId, {silentError:true}))?.data
                check()
                if (!detail?.device || stableId(detail.device.id) !== stableId(rowId)) throw Error('未能核对设备详情。')
                if (reviewOps.has(op)) {
                    const id=detail.device.deviceId
                    if (!id || id!==device.deviceId) return finish('目录与设备详情的业务编号无法对应，请重新选择。')
                    if ((flow.reviewId && flow.reviewId!==id) || (flow.ownerCurrent && !flow.ownerCurrent()))
                        return finish('原设备或登录身份已变化，请重新选择设备。')
                    flow.reviewId=id
                    flow.ownerCurrent ||= identityCurrent
                    const guard=()=>{check();if(!allowed('/llm-review-tasks')) throw Error('大模型复核权限已变化。')}
                    const read=async()=>{
                        guard()
                        const result=await api.reviewScopeSettings('DEVICE',id,identity)
                        guard()
                        const rule=result?.data
                        if (result?.code!==200 || typeof rule?.enabled!=='boolean' || rule.revision==null ||
                            !Array.isArray(rule.algorithms)) throw Error('未取得设备复核设置。')
                        return rule
                    }
                    const old=await read(), next=op==='deviceReviewOn'
                    const label=device.deviceName+'（'+id+'）'
                    const report=rule=>{
                        flow.stage='reviewed'
                        flow.expires=Date.now()+300000
                        const status={
                            SELECTED:'已开启，仅复核所选的 '+rule.algorithms.filter(row=>row.selected).length+' 个算法。',
                            ALL:'已开启，包含后续新增的算法。',
                            OFF:'已关闭，新告警跳过算法和分类复核。'
                        }[rule.mode] || '尚未单独设置，按算法和分类规则处理。'
                        return {data:{...response(label+' 的设备级自动复核'+status).data,deviceReviewResult:true}}
                    }
                    if (op==='deviceReview' || (old.mode && old.enabled===next)) return report(old)
                    const model=next ? await reviewModel(api,identity,body.visionProvider,old.algorithms) : null
                    guard()
                    const impact=next ? '所有算法都将开启复核，包括后续新增的算法。'+model.description+'保留原有的提示词。'
                        : '本机新告警将跳过算法和分类复核，保留模型和提示词，已在复核的告警不受影响。'
                    if (!approve(JSON.stringify([rowId,id,old.revision,next,model]),'将'+(next?'开启':'关闭')+label+'的设备级自动复核。'+impact)) return response(flow.prompt)
                    const change={enabled:next,mode:next?'ALL':'OFF',revision:old.revision}
                    if (next) {
                        Object.assign(change,{providerId:model.providerId,promptTemplate:old.promptTemplate || '',algorithms:old.algorithms})
                        if (old.decisionThreshold!=null) change.decisionThreshold=old.decisionThreshold
                        if (old.maxRetries!=null) change.maxRetries=old.maxRetries
                    }
                    const saved=await api.reviewScopeSettings('DEVICE',id,identity,change)
                    guard()
                    if (saved?.code!==200 || saved.data!==next) throw Error('未核实设备复核开关的保存结果，请先查询。')
                    const actual=await read()
                    if (actual.mode!==change.mode || actual.enabled!==next || (next && String(actual.providerId)!==model.providerId))
                        throw Error('未核实设备复核开关的保存结果，请先查询。')
                    return report(actual)
                }
                if (op === 'ipc' || op === 'ipcOpen') {
                    const id = detail.device.deviceId
                    if (!id || id !== device.deviceId) throw Error('设备目录与详情不一致，请重新选择。')
                    const status = (await api.ipcStatus(id))?.data
                    check()
                    if (status?.deviceId !== id) throw Error('未取得匹配的 IPC 状态。')
                    const reason = ipcBlockReason(detail.device, status)
                    const name = '「' + device.deviceName + '」'
                    if (reason || op === 'ipc') return finish(name + (reason ? '暂时不能打开原厂后台：' + reason : '的原厂后台已具备访问条件。'))
                    if (!status.endpointId || status.configGeneration == null) return finish('未取得远程管理配置版本，请刷新后重试。')
                    return { data: {...finish('确认打开' + name + '的原厂后台后，将建立临时访问会话。原厂登录仍需使用设备自己的账号。').data,
                        ipcOpenTarget:{id,rowId,endpoint:status.endpointId,generation:status.configGeneration}} }
                }
                if (sharingOps.has(op)) {
                    const old = detail.device.visibility, next = op === 'public' ? 'PUBLIC' : 'PRIVATE'
                    if (!['PUBLIC','PRIVATE'].includes(old)) throw Error('未取得该设备的共享状态。')
                    if (shareDecisions.has(op)) return await decideSharedAccess({flow,api:api.sharing,text,start,rowId,target,visibility:old,choose,check,approve,finish})
                    if (op === 'visibility' || old === next) return finish(target + ' 当前为' + (old === 'PUBLIC' ? '公开' : '私有') + '。')
                    const impact = next === 'PUBLIC' ? '其他已登录租户将可查看此设备的视频。' : '将结束依赖公开权限的共享预览。'
                    if (!approve(JSON.stringify([source.rowId,old,next]),target + ' · ' + impact)) return response(flow.prompt)
                    const result = (await api.sharing.visibility(rowId,next))?.data
                    if (result?.visibility !== next) throw Error('未收到匹配的共享配置回执。')
                    return finish(target + ' 的共享配置已更新为 ' + next + '。')
                }
                const task = detail.latestTask
                const candidates = (detail.availableUpgrades || []).filter(f => stableId(f.firmwareId) && f.latestVersion)
                const upgrades = candidates.map(f => ({id:stableId(f.firmwareId),names:[f.latestVersion],label:'RootFS ' + f.latestVersion + ' · ' + f.fileName,item:f}))
                if (op === 'firmware') return finish(target + ' 当前 RootFS ' + (detail.device.firmwareVersion || '未知') +
                    (task ? '\n最近任务 ' + task.requestId + ' · ' + task.deployStatus : '') +
                    (upgrades.length ? '\n兼容固件：\n' + optionsText(upgrades) : '\n没有可用的兼容升级包。'))
                if (!detail.canUpgrade || !upgrades.length) return finish(detail.upgradeBlockedReason || '当前设备没有可执行的兼容升级。')
                const candidate = choose(flow,'firmware',upgrades,!start && flow.stage === 'firmware' ? text : null)
                if (!candidate) return response('请选择兼容固件。\n' + optionsText(upgrades))
                const descriptor = [target,detail.device.deviceId,detail.device.cameraModel,detail.device.firmwareVersion,candidate.latestVersion,candidate.fileName,stableId(candidate.firmwareId)]
                if (!approve(JSON.stringify(descriptor),descriptor.filter(Boolean).join(' · ') + '\n确认后下发 RootFS 升级，设备将在升级期间重启。')) return response(flow.prompt)
                const submitted = (await api.upgrade(rowId,candidate.firmwareId))?.data
                check()
                const updated = (await api.detail(rowId,{silentError:true}))?.data?.latestTask
                if (!submitted?.requestId || submitted.requestId !== updated?.requestId || updated.targetVersion !== candidate.latestVersion)
                    return finish('已请求下发，尚未核实对应 OTA 任务。请查询升级进度，勿重复下发。')
                return finish(target + ' 的 OTA 任务 ' + updated.requestId + '，当前状态 ' + updated.deployStatus + '。')
            }
            if (op === 'playback') {
                check()
                await navigate({path:'/video-playback',query:{protocol,rowId:String(rowId)}})
                return finish('已打开「' + target + '」的录像回放。')
            }
            const records = await api.recording.sources(protocol,rowId,signal)
            check()
            if (op === 'sources') return finish(target + (records.length ? '\n' + records.map(r => channelName(r) + ' · ' + (states[r.state] || '未知状态')).join('\n') : ' 没有已绑定的录像通道。'))
            const channels = records.map(r => ({id:'stream:'+streamKey(r.stream_id), names:[channelName(r)], label:channelName(r), item:{ stream:streamKey(r.stream_id),record:r }}))
            if (['start','schedule','retention'].includes(op)) {
                if (op==='start' && source.state !== 'ONLINE') return finish('设备来源处于离线或未知状态，不能开始手动录像。')
                const available = await api.recording.choices(protocol,rowId)
                check()
                for (const item of available.filter(c=>c.supported)) {
                    const stream = streamKey(item.streamId), id = 'stream:' + stream
                    if (!channels.some(c=>c.id===id)) channels.push({id,names:[item.name],label:item.name || '设备主码流',item:{stream}})
                }
            }
            if (!channels.length) return finish(target + ' 没有可用的录像通道。')
            const channel = choose(flow,'channel',channels,!start && flow.stage === 'channel' ? text : null)
            if (!channel) return response('请选择录像通道。\n' + optionsText(channels))
            if (['settings','schedule','retention','unschedule'].includes(op))
                return await configureRecording({flow,text,api:api.recording,source,channel,target,check,approve,finish})
            if (op === 'segments' || op === 'verify' || op === 'playClip') {
                const day = flow.date ||= today()
                const indexed = await api.recording.segments(channel.record.id,day,signal)
                check()
                const segments = flow.at==null ? indexed : indexed.filter(s=>s.start_ms!=null && s.end_ms!=null &&
                    Number(s.start_ms)<=flow.at && flow.at<Number(s.end_ms))
                if (flow.at!=null && !segments.length) return finish(target+' 在北京时间 '+day+' '+flow.clock+' 没有覆盖该时刻的已封装录像。')
                if (isListed && (stableId(channel.record.id)!==flow.listedSource || !segments.some(s=>stableId(s.id)===flow.clip)))
                    return finish('刚才列出的录像片段已变化或已不可见，请重新查询。')
                if (op !== 'segments' && segments.length) {
                    const clips = segments.map(s=>({id:stableId(s.id),names:[],label:new Intl.DateTimeFormat('zh-CN',{
                        timeZone:'Asia/Shanghai',hour:'2-digit',minute:'2-digit',second:'2-digit',
                    }).format(Number(s.start_ms)),item:s})).filter(r=>r.id)
                    const clip = choose(flow,'clip',clips,!start && flow.stage === 'clip' ? text : null)
                    if (!clip) {
                        flow.listedSource=stableId(channel.record.id)
                        return response((op === 'playClip' ? '请选择要播放的录像片段。' : '请选择要解码验证的录像片段。') + '\n' + optionsText(clips))
                    }
                    if (op === 'playClip') {
                        const clipId = stableId(clip.id)
                        await navigate({path:'/video-playback',query:{protocol,rowId:String(rowId),sourceId:stableId(channel.record.id),
                            day,clip:clipId,playRequest:body.requestId,...(flow.at==null?{}:{at:String(flow.at)})}})
                        const frame = await api.previewFrame(clipId,current,'clip',body.requestId)
                        return finish(target + ' 的片段 ' + clipId + (frame ? ' 正在回放，分辨率 ' + frame.width + '×' + frame.height + '。' : ' 已在回放页选中，尚未核实连续播放。'))
                    }
                    const file = await api.recording.file(clip.id,signal)
                    check()
                    if (file?.type?.includes('json')) {
                        const details = await file.text().then(text => JSON.parse(text)).catch(() => null)
                        if (details?.code === 403) throw Error('当前账号没有读取此录像片段的权限。')
                        throw Error('已找到录像索引，存储中的片段文件暂不可用。')
                    }
                    if (file.size !== Number(clip.size_bytes)) throw Error('文件大小与片段索引不一致。')
                    const info = await api.inspect(file,signal)
                    return finish(target + ' 的片段 ' + clip.id + ' 已读取并解码视频帧，分辨率 ' +
                        info.width + '×' + info.height + '，时长 ' + info.seconds.toFixed(1) + ' 秒。')
                }
                const summary = target + ' 在北京时间 ' + day + (flow.clock?' '+flow.clock:'') + ' 共查到 ' + segments.length + ' 个已封装片段。'
                if (pageStep && flow.listedSource!==stableId(channel.record.id))
                    return finish('录像通道已变化，请重新查询。')
                const byId = new Map(segments.filter(s=>stableId(s.id)).map(s=>[stableId(s.id),s]))
                if (!pageStep) { flow.archiveIds=[...byId.keys()]; flow.archivePage=0 }
                const pages=Math.ceil(flow.archiveIds.length/20)
                if (!pages) return finish(summary)
                flow.archivePage=Math.max(0,Math.min(pages-1,flow.archivePage+pageStep))
                const shown=flow.archiveIds.slice(flow.archivePage*20,flow.archivePage*20+20).map(id=>byId.get(id))
                if (shown.some(s=>!s)) return finish('原列表中的录像片段已变化或已不可见，请重新查询。')
                const clock = ms => ms != null && Number.isFinite(Number(ms)) ?
                    new Intl.DateTimeFormat('en-GB',{timeZone:'Asia/Shanghai',hour:'2-digit',minute:'2-digit',second:'2-digit'}).format(Number(ms)) : '时间未知'
                flow.stage='listedClips'
                flow.listedSource=stableId(channel.record.id)
                flow.listedClipIds=shown.map(s=>stableId(s.id))
                return response(summary + (pages>1?' 第 '+(flow.archivePage+1)+' / '+pages+' 页，可回复“上一页”或“下一页”。':'') + '\n' +
                    shown.map((s,i)=>(i+1)+'. '+clock(s.start_ms)+' – '+clock(s.end_ms)+' · '+s.id).join('\n') +
                    '\n回复“播放第一段”等指令可回放对应片段。')
            }
            const enable = op === 'start', rec = channel.record
            if (on(rec?.manual_enabled) === enable) return finish(target + (enable ? ' 已有手动录像请求。' : ' 已停止手动录像。'))
            const key = JSON.stringify([device.id,source.protocol,stableId(rowId),channel.stream,rec?.id || '',enable])
            if (!approve(key,target + ' · ' + (channels.find(c=>c.item===channel)?.label || channel.stream) + '\n' +
                (enable ? '将委托后台持续取流并占用录像存储。' : '将停止此通道的手动录像，计划录像仍按原配置执行。'))) return response(flow.prompt)
            if (enable) {
                const runtime = await api.recording.runtime()
                check()
                if (runtime?.ready !== true) return finish('平台录像运行环境未就绪。' + (runtime?.message || ''))
            }
            const id = enable ? (await api.recording.bind({protocol,deviceRowId:rowId,streamId:channel.stream || null}))?.id : rec.id
            check()
            if (!stableId(id)) throw Error('未取得录像来源编号。')
            await api.recording.manual(id,enable)
            check()
            const updated = (await api.recording.sources(protocol,rowId,signal)).find(r=>r.id === id && streamKey(r.stream_id) === channel.stream)
            if (!updated || on(updated.manual_enabled) !== enable) return finish('录像请求已发送，尚未核实配置结果。请查询录像状态。')
            return finish(target + (enable ? ' 已启用' : ' 已停止') + '手动录像。当前接收状态：' + (states[updated.state] || '未知') + '。')
        } catch (error) {
            if (active === flow) active = null
            if (flow.stage === 'executing') throw Error('无法核实执行结果。请先查询该对象的最新状态。' + (error?.response?.data?.msg || ''))
            throw error
        }
    }
}

export function ipcBlockReason(device, status) {
    if (status?.featureEnabled !== true) return '平台未启用远程管理。'
    if (status.configured !== true) return '设备尚未激活远程管理。'
    if (status.desiredState !== 'ENABLED') return status.desiredState === 'REVOKED' ? '设备授权已吊销。' : '设备远程管理未启用。'
    if (device?.online !== true) return '设备未确认在线。'
    if (status.agentOnline !== true) return '设备端代理未连接。'
    if (status.routeStatus !== 'APPLIED') return status.routeStatus === 'FAILED' ? '路由配置失败。' : '路由配置尚未生效。'
    if (status.tunnelStatus !== 'ONLINE') return '远程管理隧道未连接。'
    return status.localWebStatus === 'AVAILABLE' ? '' : '设备原厂 Web 服务不可用。'
}

export async function openVerifiedIpc(target, api, current, popup) {
    const guard=()=>{ if (!current() || popup.closed) throw Error('页面、身份或操作已变化，请重新查询。') }
    guard()
    const device=(await api.detail(target.rowId))?.data?.device
    guard()
    const status=(await api.status(target.id))?.data
    guard()
    if (!device || String(device.id)!==String(target.rowId) || device.deviceId!==target.id ||
        !status || status.deviceId!==target.id || status.endpointId!==target.endpoint || status.configGeneration!==target.generation ||
        ipcBlockReason(device,status)) throw Error('设备或远程管理配置已变化，请重新查询。')
    const session=(await api.open(target.id))?.data
    guard()
    const url=new URL(session?.accessUrl)
    if (!['http:','https:'].includes(url.protocol) || url.username || url.password) throw Error('平台未返回可用的远程管理地址。')
    popup.location.replace(url.href)
}
