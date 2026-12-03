import { safeSharedDevice, shareAccessLabels } from './videoSquareSharing.mjs'
import { requestSharedAccess, decideSharedAccess } from './assistantShareDecisions.mjs'
import { configureRecording } from './assistantRecordingSettings.mjs'

const operations = [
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
    ['ipc', /^(?:查看|检查|查询)(?:IPC)?(?:远程管理|隧道)状态$/i],
    ['upgrade', /^(?:升级固件|固件升级|下发固件升级|执行OTA升级)$/i],
    ['visibility', /^(?:查看|查询)(?:设备)?共享状态$/],
    ['public', /^(?:将设备设为公开|公开设备|设为公开共享)$/],
    ['private', /^(?:将设备设为私有|私有化设备|设为私有)$/],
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
const firmwareOps = new Set(['firmware','upgrade','ipc'])
const shareDecisions = new Set(['queue','grants','approve','reject','revoke'])
const sharingOps = new Set(['visibility','public','private','directory','applications','apply',...shareDecisions])
const pathFor = op => firmwareOps.has(op) ? '/vlstream/device' :
    sharingOps.has(op) || ['preview','find','available'].includes(op) ? '/video-square' : '/video-playback'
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

function intent(question) {
    let text = question.trim().replace(/^(?:请|麻烦)?(?:帮我|给我)?/, '').replace(/[。？?！!]$/, '').trim()
    const quoted = text.match(/(?:为|给|对)?(?:设备|摄像头)?[「“"]([^」”"]+)[」”"](?:的)?/)
    if (quoted) text = text.replace(quoted[0], '').trim()
    const dateToken = text.match(/\d{4}-\d{2}-\d{2}|今天|昨天|前天/)?.[0]
    const offsets = {今天:0,昨天:-1,前天:-2}
    const date = Object.hasOwn(offsets,dateToken) ? today(offsets[dateToken]) : dateToken
    if (dateToken) text = text.replace(dateToken, '').replace('当天的','').replace('当天','').replace(/^(查看|查询|列出|播放|验证)的/,'$1').trim()
    let target = quoted?.[1]
    let operation = operations.find(([,regex]) => regex.test(text))
    if (!operation && quoted && /^(查找|搜索)$/.test(text)) operation=['find']
    if (!operation && !quoted) {
        const named = /^(查看|查询|检查|验证|播放)(.+?)的(录像状态|录像片段|固件版本|共享状态)$/.exec(text)
        const record = /^(?:给|为)(.+?)(开始|停止)(?:手动)?录像$/.exec(text)
        const preview = /^(预览|搜索设备|查找设备)(.+)$/.exec(text)
        if (named) { operation = operations.find(([,regex]) => regex.test(named[1]+named[3])); target = named[2] }
        else if (record) { operation = [record[2]==='开始'?'start':'stop']; target=record[1] }
        else if (preview) { operation = [preview[1]==='预览'?'preview':'find']; target=preview[2] }
    }
    if (!operation || (date && !['segments','verify','playClip'].includes(operation[0]))) return null
    return { operation: operation[0], target:target?.trim(), date }
}
export const startsVideoFlow = question => Boolean(intent(question))

// A session or stream URL may exist before the first frame. Verify the selected
// full-size player's own advancing video clock, excluding thumbnails and other devices.
export async function readPreviewFrame(id, current, kind = 'device') {
    const before = new WeakMap()
    const until = Date.now() + 15000
    while (current() && Date.now() < until) {
        const players = [...document.querySelectorAll(kind === 'clip' ? '[data-playback-clip]' : '[data-preview-device]')].filter(p =>
            (kind === 'clip' ? p.dataset.playbackClip : p.dataset.previewDevice) === id && p.getClientRects().length)
        for (const player of players) {
            for (const video of player.querySelectorAll('video')) {
                if (video.paused || video.readyState < 2 || !video.videoWidth || !video.videoHeight) continue
                const frames = video.getVideoPlaybackQuality?.().totalVideoFrames
                const observed = before.get(video)
                if (observed && (frames > observed.frames || video.currentTime > observed.time))
                    return {width:video.videoWidth,height:video.videoHeight}
                if (!observed) before.set(video,{frames,time:video.currentTime})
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
    const ordinal = /^第?(\d+)(?:个|条|项|台)?$/.exec(text || '')
    const chosen = flow[stage] || (ordinal && offered[Number(ordinal[1]) - 1])
    const exact = rows.filter(row => chosen ? row.id === chosen :
        (text ? row.id === text || row.names.includes(text) : allowSingle && rows.length === 1))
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
    let active
    return async function handle(body, { allowed, current, navigate, signal }) {
        const text = body.question.trim()
        const start = intent(text)
        if (active && (body.resume === false || active.conversation !== body.conversationId || active.expires <= Date.now())) active = null
        if (start) active = { ...start, conversation: body.conversationId, expires: Date.now() + 300000, stage:'device' }
        if (!active) return null
        const flow = active, op = flow.operation
        const finish = message => { if (active === flow) active = null; return response(message) }
        if (!allowed(pathFor(op))) return finish('当前账号没有对应业务页面的访问权限。')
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
            if (op === 'apply') return await requestSharedAccess({flow,api:api.sharing,text,start,choose,optionsText,check,approve,finish})
            if (op === 'runtime') {
                const runtime = await api.recording.runtime()
                return finish(runtime?.ready === true ? '平台录像运行环境已就绪。' : '平台录像运行环境未就绪。' + (runtime?.message || ''))
            }
            if (op === 'directory') {
                const page = (await api.sharing.directory({ keyword: flow.target || '', pageSize:20 }))?.data
                if (!Array.isArray(page?.rows) || !Number.isInteger(page.total)) throw Error('共享目录响应无效。')
                const rows = page.rows.map(safeSharedDevice)
                return finish('匹配 ' + page.total + ' 台共享设备。' + (rows.length ? '\n' + rows.map(d => d.deviceName + ' · ' + shareAccessLabels[d.viewerAccess]).join('\n') : ''))
            }
            if (op === 'applications') {
                const rows = (await api.sharing.mine())?.data
                if (!Array.isArray(rows)) throw Error('共享申请响应无效。')
                return finish('我的共享申请共 ' + rows.length + ' 条。\n' + rows.slice(0,20).map(r => [r.requestId,r.deviceName,r.status].filter(Boolean).join(' · ')).join('\n'))
            }
            const catalog = await api.catalog({ signal, silentError:true })
            check()
            const devices = catalog.devices.filter(d => !firmwareOps.has(op) && !sharingOps.has(op) || d.sources.some(s => s.protocol === 'VLSTREAM'))
            const rows = devices.map(d => ({ id:stableId(d.id), names:[d.deviceName,d.deviceId], label:d.deviceName + ' · ' + (d.deviceId || d.id) +
                ' · ' + ({ONLINE:'在线',OFFLINE:'离线',UNKNOWN:'状态未知'}[d.status] || '状态未知'), item:d })).filter(r => r.id)
            if (op === 'find' || op === 'available') {
                const matches = rows.filter(r => (!flow.target || api.matches(r.item,flow.target)) &&
                    (op === 'find' || r.item.status === 'ONLINE' && r.item.sources.some(api.canPreview)))
                return finish('授权目录中匹配 ' + matches.length + ' 台设备。\n' + optionsText(matches))
            }
            if (!rows.length) return finish('当前授权目录中没有符合条件的设备。')
            const device = choose(flow,'device',rows,start ? flow.target : flow.stage === 'device' ? text : null, false)
            if (!device) return response('请选择设备，可回复完整名称、设备 ID 或下列序号。\n' + optionsText(rows))
            if (op === 'preview') {
                check()
                await navigate({path:'/video-square',query:{assistantPreview:stableId(device.id)}})
                const frame = await api.previewFrame(stableId(device.id),current)
                return finish(frame ? '「' + device.deviceName + '」的实时画面正在播放，分辨率 ' + frame.width + '×' + frame.height + '。'
                    : '已在视频广场打开「' + device.deviceName + '」的预览，尚未核实连续出画。')
            }
            const sources = device.sources.filter(s => !firmwareOps.has(op) && !sharingOps.has(op) || s.protocol === 'VLSTREAM')
                .filter(s => stableId(s.rowId)).map(s => ({id:s.protocol + ':' + s.rowId,names:[s.protocol],label:s.protocol,item:s}))
            if (!sources.length) return finish('该设备没有可用的视频来源。')
            const source = choose(flow,'source',sources,!start && flow.stage === 'source' ? text : null)
            if (!source) return response('请选择设备来源。\n' + optionsText(sources))
            const { protocol, rowId } = source
            const target = device.deviceName + '（' + protocol + ':' + rowId + '）'
            if (firmwareOps.has(op) || sharingOps.has(op)) {
                const detail = (await api.detail(rowId, {silentError:true}))?.data
                check()
                if (!detail?.device || stableId(detail.device.id) !== stableId(rowId)) throw Error('未能核对设备详情。')
                if (op === 'ipc') {
                    const id = detail.device.deviceId
                    if (!id) throw Error('未取得远程管理所需的业务设备 ID。')
                    const status = (await api.ipcStatus(id))?.data
                    if (!status || status.deviceId !== id) throw Error('未取得匹配的 IPC 状态。')
                    return finish(target + ' · ' + (status.featureEnabled ? '远程管理已启用' : '远程管理未启用') +
                        (status.configured ? '\n设备配置 ' + status.desiredState + ' · 隧道 ' + status.tunnelStatus +
                            ' · 本地服务 ' + status.localWebStatus + ' · 路由 ' + status.routeStatus : ' · 尚未激活'))
                }
                if (sharingOps.has(op)) {
                    const old = detail.device.visibility, next = op === 'public' ? 'PUBLIC' : 'PRIVATE'
                    if (!['PUBLIC','PRIVATE'].includes(old)) throw Error('未取得该设备的共享状态。')
                    if (shareDecisions.has(op)) return await decideSharedAccess({flow,api:api.sharing,text,start,rowId,target,visibility:old,choose,optionsText,check,approve,finish})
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
                const segments = await api.recording.segments(channel.record.id,day,signal)
                check()
                if (op !== 'segments' && segments.length) {
                    const clips = segments.map(s=>({id:stableId(s.id),names:[],label:new Intl.DateTimeFormat('zh-CN',{
                        timeZone:'Asia/Shanghai',hour:'2-digit',minute:'2-digit',second:'2-digit',
                    }).format(Number(s.start_ms)),item:s})).filter(r=>r.id)
                    const clip = choose(flow,'clip',clips,!start && flow.stage === 'clip' ? text : null)
                    if (!clip) return response((op === 'playClip' ? '请选择要播放的录像片段。' : '请选择要解码验证的录像片段。') + '\n' + optionsText(clips))
                    if (op === 'playClip') {
                        const clipId = stableId(clip.id)
                        await navigate({path:'/video-playback',query:{protocol,rowId:String(rowId),sourceId:stableId(channel.record.id),
                            day,clip:clipId,playRequest:body.requestId}})
                        const frame = await api.previewFrame(clipId,current,'clip')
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
                return finish(target + ' 在北京时间 ' + day + ' 共查到 ' + segments.length + ' 个已封装片段。\n' +
                    segments.slice(0,10).map(s => s.id + ' · ' + (Number(s.size_bytes)/1048576).toFixed(2) + ' MiB').join('\n'))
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
