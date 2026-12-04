import { safeOwnerGrantsPage, safeSharedDevice, canReadSharedDevice, canRequestSharedDevice, shareRequestLabels, shareGrantLabels, shareAccessLabels } from './videoSquareSharing.mjs'

const reply = answer => ({ data:{ answer,tools:[] } })

const pageSize = 20
const nextPage = /^(?:请)?(?:翻到)?下一页[。！!]?$/u
const previousPage = /^(?:请)?(?:翻到)?上一页[。！!]?$/u
export function pageSelection(text) {
    const match = /^(?:(?:申请(?:查看)?|播放|预览)(?:本页)?|选择)?第?([1-9]\d?|二十|十[一二三四五六七八九]?|[一二两三四五六七八九])(?:台|项|个)?(?:设备)?[。！!]?$/u.exec(text)
    if (!match) return 0
    const value = match[1].replace('两','二')
    if (/^[0-9]+$/.test(value)) return Number(value)
    if (value === '二十') return 20
    const digits = '零一二三四五六七八九'
    return value.startsWith('十') ? 10 + (value.length === 1 ? 0 : digits.indexOf(value[1])) : digits.indexOf(value)
}

export const isSharedPagePreview = text => /^(?:预览|播放)/u.test(text) && pageSelection(text) > 0

export async function sharedApplicationAccess(refs, ordinal, read, current) {
    const ref = refs[ordinal-1]
    if (!Number.isInteger(ordinal) || ordinal < 1 || !ref || !/^[a-f0-9]{32}$/i.test(ref))
        return reply('刚才的共享申请列表中无法定位这台设备，请指定列表中的一项。')
    if (!current()) throw Error('账号或页面权限已变化。')
    const device = safeSharedDevice((await read(ref))?.data)
    if (!current() || device.deviceRef !== ref) throw Error('共享设备或当前权限已变化，请重新查询。')
    return reply('「' + device.deviceName + '」当前' + shareAccessLabels[device.viewerAccess] +
        (canReadSharedDevice(device) ? '，可以查看实时画面。' : '，暂时不能查看实时画面。'))
}

export async function previewSharedDevice({flow,api,check,finish}) {
    const device = safeSharedDevice((await api.access(flow.sharedDevice))?.data)
    check()
    if (device.deviceRef !== flow.sharedDevice) throw Error('共享设备编号不匹配，请重新查看目录。')
    if (!canReadSharedDevice(device)) return finish('「' + device.deviceName + '」' +
        (canRequestSharedDevice(device) ? '当前未授权，请先申请查看权限。' : '当前查看权限为' + shareAccessLabels[device.viewerAccess] + '。'))
    const result = finish('正在打开「' + device.deviceName + '」的只读共享播放器。')
    result.data.sharedPreviewRef = device.deviceRef
    return result
}

export async function browseSharedDevices({flow,api,text,start,check,finish}) {
    const browse = flow.operation === 'directory'
    const old = flow.directoryPage
    const choice = !start && pageSelection(text)
    if (choice && old) {
        const row = old.rows[choice - 1]
        if (!row) return reply('请回复本页列出的设备序号。')
        if (!browse && ((flow.operation === 'apply' && isSharedPagePreview(text)) ||
            (flow.operation === 'sharedPreview' && text.startsWith('申请'))))
            return reply('当前正在选择' + (flow.operation === 'apply' ? '申请查看' : '实时预览') + '的设备。请回复设备序号，或取消本次办理。')
        // A bare ordinal in the directory is a read-only selection.
        if (browse && !text.startsWith('申请') && !isSharedPagePreview(text)) return reply(row.deviceName + ' · ' + shareAccessLabels[row.viewerAccess] +
            (canReadSharedDevice(row) ? '。如需播放，请回复“播放第' : '。如需申请，请回复“申请查看第') + choice + '台”。')
        flow.sharedDevice = row.deviceRef
        flow.operation = flow.operation === 'sharedPreview' || isSharedPagePreview(text) ? 'sharedPreview' : 'apply'
        return null
    }
    const forward = !start && nextPage.test(text), back = !start && previousPage.test(text)
    if (!start && !forward && !back) {
        if (!browse && old) {
            const exact = old.rows.filter(d => d.deviceName === text || d.deviceRef === text)
            if (exact.length === 1) { flow.sharedDevice = exact[0].deviceRef; return null }
            return reply('请回复本页设备序号或完整名称，也可以翻页。')
        }
        return null
    }
    if (old && (back && old.number === 1 || forward && old.number * pageSize >= old.total))
        return reply(back ? '已是第一页。' : '已是最后一页。')
    const number = old ? old.number + (forward ? 1 : -1) : 1
    const page = (await api.directory({pageNum:number,pageSize,keyword:flow.target || ''}))?.data
    check()
    if (!Array.isArray(page?.rows) || !Number.isSafeInteger(page.total) || page.total < 0 ||
        page.rows.length !== Math.min(pageSize,Math.max(0,page.total-(number-1)*pageSize))) throw Error('共享目录响应无效，请重新查询。')
    const rows = page.rows.map(safeSharedDevice)
    if (new Set(rows.map(d=>d.deviceRef)).size !== rows.length) throw Error('共享目录存在重复设备，请重新查询。')
    if (!rows.length) return finish(number === 1 ? '没有匹配的共享设备。' : '目录已变化，请重新查看共享目录。')
    flow.directoryPage = {number,total:page.total,rows}
    if (!browse && start && page.total === 1 && rows[0].deviceName === flow.target) {
        flow.sharedDevice = rows[0].deviceRef
        return null
    }
    return reply('匹配 ' + page.total + ' 台共享设备，第 ' + number + '/' + Math.ceil(page.total/pageSize) + ' 页。\n' +
        rows.map((d,i)=>(i+1) + '. ' + d.deviceName + ' · ' + shareAccessLabels[d.viewerAccess]).join('\n') +
        '\n' + (browse ? '回复“播放第1台”可预览，未授权的设备可回复“申请查看第1台”。' : '请回复本页设备序号。') +
        (page.total > pageSize ? '可回复“上一页”或“下一页”。' : ''))
}

export async function requestSharedAccess({ flow, api, text, start, check, approve, finish }) {
    if (!flow.sharedDevice) {
        const result = await browseSharedDevices({flow,api,text,start,check,finish})
        if (result || !flow.sharedDevice) return result
    }
    if (flow.stage === 'reason' && !start) flow.reason = text === '不填写' ? '' : text
    const device = safeSharedDevice((await api.access(flow.sharedDevice))?.data)
    check()
    if (device.deviceRef !== flow.sharedDevice) throw Error('共享设备编号不匹配，请重新查看目录。')
    if (!canRequestSharedDevice(device)) return finish('「' + device.deviceName + '」的当前查看权限为' + shareAccessLabels[device.viewerAccess] + '。')
    if (flow.reason === undefined) { flow.stage = 'reason'; return reply('申请查看「' + device.deviceName + '」的理由是什么？也可回复“不填写”。') }
    const key = JSON.stringify([device.deviceRef,device.deviceName,flow.reason])
    if (!approve(key, '将向「' + device.deviceName + '」的所属租户申请查看视频。理由：' + (flow.reason || '未填写'))) return reply(flow.prompt)
    const result = (await api.apply(device.deviceRef,flow.reason))?.data
    check()
    if (result?.deviceRef !== device.deviceRef || !['PENDING','PUBLIC','APPROVED'].includes(result.status)) throw Error('共享申请回执不匹配。')
    return finish('「' + device.deviceName + '」' + ({PENDING:'的共享申请正在等待审批',PUBLIC:'已公开，可以查看',APPROVED:'的查看申请已批准'})[result.status] + '。')
}

async function ownerGrants(api, rowId, status, check) {
    const rows = [], seen = new Set()
    let total
    for (let pageNum = 1; ; pageNum++) {
        const page = safeOwnerGrantsPage((await api.grants(rowId,{pageNum,pageSize:100,status}))?.data)
        check()
        if (total !== undefined && page.total !== total) throw Error('共享授权列表已变化。')
        total = page.total
        for (const row of page.rows) {
            if (seen.has(row.grantId)) throw Error('共享授权列表已变化。')
            seen.add(row.grantId)
            rows.push(row)
        }
        if (rows.length === total) return rows
        if (!page.rows.length || rows.length > total) throw Error('共享授权列表已变化。')
    }
}

export async function decideSharedAccess({ flow, api, text, start, rowId, target, visibility, choose, check, approve, finish }) {
    const op = flow.operation
    const grants = op === 'revoke' || op === 'grants'
    let records
    if (grants) {
        records = await ownerGrants(api,rowId,op === 'revoke' ? 'ACTIVE' : 'ALL',check)
    } else {
        records = (await api.requests(rowId))?.data
        check()
        if (!Array.isArray(records)) throw Error('共享申请列表响应无效。')
    }
    const options = records.filter(r => op === 'revoke' ? r.canRevoke === true : grants || r.status === 'PENDING')
        .map(r => ({id:grants ? r.grantId : r.requestId,names:[],label:'租户 ' + r.requesterTenantId + ' · 用户 ' + r.requesterUserId + ' · ' + (grants ? shareGrantLabels : shareRequestLabels)[r.status],item:r}))
    const reading = op === 'grants' || op === 'queue'
    const countText = count => target + ' 本次列出 ' + count + ' 条' + (grants ? '匹配授权记录' : '待审批申请') + '。'
    if (!options.length) return finish(countText(0))
    const byId = new Map(options.map(row => [row.id,row]))
    if (byId.size !== options.length || options.some(row => !row.id)) throw Error('共享记录无法唯一识别，请重新查询。')
    const firstView = !flow.shareSnapshot
    if (firstView) flow.shareSnapshot = options.map(row => row.id)
    const pages = Math.ceil(flow.shareSnapshot.length/pageSize)
    const paging = !start && ['decision','readShare'].includes(flow.stage)
    const delta = paging && nextPage.test(text) ? 1 : paging && previousPage.test(text) ? -1 : 0
    if (paging && reading && !delta) { finish(''); return null }
    flow.sharePage = Math.min(pages,Math.max(1,(flow.sharePage || 1)+delta))
    const ids = flow.shareSnapshot.slice((flow.sharePage-1)*pageSize,flow.sharePage*pageSize)
    const page = ids.map(id => byId.get(id))
    if (!flow.decision && page.some(row => !row)) return finish('刚才列表中的记录已变化，请重新查询后选择。')
    const show = () => {
        const listing = page.map((row,i) => (i+1) + '. ' + row.label).join('\n')
        const content = (reading ? countText(flow.shareSnapshot.length) : '请选择要办理的' + (grants ? '授权' : '申请') + '。') +
            (pages > 1 ? '第 ' + flow.sharePage + '/' + pages + ' 页，可回复“上一页”或“下一页”。' : '') + '\n' + listing
        if (reading && pages === 1) return finish(content)
        flow.stage = reading ? 'readShare' : 'decision'
        if (!reading) flow.options = {stage:'decision',ids}
        return reply(content)
    }
    if (reading || delta || firstView && page.length > 1) return show()
    const verb = { approve:/^(?:批准|同意)/u, reject:/^(?:拒绝|驳回)/u, revoke:/^(?:撤销|收回)/u }[op]
    const selection = !start && flow.stage === 'decision' ? text.replace(verb,'').trim() : null
    const item = choose(flow,'decision',flow.decision ? options : page,selection,firstView && options.length === 1)
    if (!item) return show()
    if (op === 'approve' && visibility === 'PUBLIC') return finish(target + ' 已公开，其他已登录租户可以查看，无需批准此申请。')
    if (op === 'approve' && !flow.duration) {
        const days = flow.stage === 'duration' && /^(?:授权)?([1-9]\d{0,3})(?:天)?$/.exec(text)
        if (days) flow.duration = Number(days[1])
        else { flow.stage = 'duration'; return reply('向租户 ' + item.requesterTenantId + ' 授权查看多少天？') }
    }
    if (op === 'reject' && flow.reason === undefined) {
        if (flow.stage === 'reason') flow.reason = text === '不填写' ? '' : text
        else { flow.stage = 'reason'; return reply('请填写拒绝理由，或回复“不填写”。') }
    }
    const id = grants ? item.grantId : item.requestId
    const details = target + ' · 租户 ' + item.requesterTenantId + ' · 用户 ' + item.requesterUserId
    const effect = op === 'approve' ? '批准该租户查看视频，申请期限 ' + flow.duration + ' 天。已有有效授权时沿用原到期时间' :
        op === 'reject' ? '拒绝此申请。理由：' + (flow.reason || '未填写') : '撤销查看授权。' + (visibility === 'PUBLIC' ? '设备仍可通过公开权限查看。' : '')
    if (!approve(JSON.stringify([op,rowId,id,item.requesterTenantId,item.requesterUserId,details,effect,visibility]),details + '\n' + effect)) return reply(flow.prompt)
    const result = (await (op === 'approve' ? api.approve(id,flow.duration) : op === 'reject' ? api.reject(id,flow.reason) : api.revoke(id)))?.data
    if (result?.status !== {approve:'APPROVED',reject:'REJECTED',revoke:'REVOKED'}[op] ||
        (grants ? result.grantId : result.requestId) !== id) throw Error('共享办理回执不匹配。')
    check()
    if (op === 'approve' || op === 'revoke') {
        const grantId = result.grantId
        const unknown = () => finish(details + ' · ' + shareRequestLabels[result.status] + '。已收到办理回执，尚未核实授权记录。请查看共享授权记录，勿重复提交。')
        if (typeof grantId !== 'string' || !/^\d+$/.test(grantId)) return unknown()
        let rows
        try { rows = await ownerGrants(api,rowId,'ALL',check) }
        catch { check(); return unknown() }
        const grant = rows.find(row => row.grantId === grantId && row.requesterTenantId === item.requesterTenantId)
        if (!grant || grant.status !== (op === 'approve' ? 'ACTIVE' : 'REVOKED') || op === 'approve' && !grant.expiresAt) return unknown()
        return finish(details + ' · ' + shareRequestLabels[result.status] + '。查看授权' +
            (op === 'approve' ? '有效至 ' + grant.expiresAt + '。' : '已撤销。' + (visibility === 'PUBLIC' ? '设备仍可通过公开权限查看。' : '')))
    }
    return finish(details + ' · ' + shareRequestLabels[result.status] + '。')
}
