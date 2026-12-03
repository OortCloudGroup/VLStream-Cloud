import { safeOwnerGrantsPage, safeSharedDevice, canRequestSharedDevice, shareAccessLabels } from './videoSquareSharing.mjs'

const reply = answer => ({ data:{ answer,tools:[] } })

export async function requestSharedAccess({ flow, api, text, start, choose, optionsText, check, approve, finish }) {
    if (flow.stage === 'reason' && !start) flow.reason = text === '不填写' ? '' : text
    const keyword = flow.target || ''
    const rows = []
    for (let pageNum = 1; ; pageNum++) {
        const page = (await api.directory({pageNum,pageSize:100,keyword}))?.data
        check()
        if (!Array.isArray(page?.rows) || !Number.isSafeInteger(page.total) || page.total < 0) throw Error('共享目录响应无效。')
        rows.push(...page.rows.map(safeSharedDevice))
        if (rows.length === page.total && new Set(rows.map(d=>d.deviceRef)).size === rows.length) break
        if (!page.rows.length || rows.length >= page.total) throw Error('共享目录已变化，请重新查询。')
    }
    if (!rows.length) return finish('没有匹配的共享设备。')
    const options = rows.map(d=>({ id:d.deviceRef, names:[d.deviceName],label:d.deviceName + ' · ' + shareAccessLabels[d.viewerAccess],item:d }))
    const device = choose(flow,'sharedDevice',options,start ? flow.target : flow.stage === 'sharedDevice' ? text : null,false)
    if (!device) return reply('请指定要申请查看的共享设备。\n' + optionsText(options))
    if (!canRequestSharedDevice(device)) return finish('「' + device.deviceName + '」的当前查看权限为' + shareAccessLabels[device.viewerAccess] + '。')
    if (flow.reason === undefined) { flow.stage = 'reason'; return reply('申请查看「' + device.deviceName + '」的理由是什么？也可回复“不填写”。') }
    const key = JSON.stringify([device.deviceRef,device.deviceName,flow.reason])
    if (!approve(key, '将向「' + device.deviceName + '」的所属租户申请查看视频。理由：' + (flow.reason || '未填写'))) return reply(flow.prompt)
    const result = (await api.apply(device.deviceRef,flow.reason))?.data
    if (result?.deviceRef !== device.deviceRef || !['PENDING','PUBLIC','APPROVED'].includes(result.status)) throw Error('共享申请回执不匹配。')
    return finish('共享申请状态 ' + result.status + (result.requestId ? '，申请编号 ' + result.requestId : '') + '。')
}

export async function decideSharedAccess({ flow, api, text, start, rowId, target, visibility, choose, optionsText, check, approve, finish }) {
    const op = flow.operation
    const grants = op === 'revoke' || op === 'grants'
    let records
    if (grants) {
        records = []
        for (let pageNum = 1; ; pageNum++) {
            const page = safeOwnerGrantsPage((await api.grants(rowId,{pageNum,pageSize:100,status:op === 'revoke' ? 'ACTIVE' : 'ALL'}))?.data)
            check()
            records.push(...page.rows)
            if (records.length === page.total && new Set(records.map(r=>r.grantId)).size === records.length) break
            if (!page.rows.length || records.length >= page.total) throw Error('共享授权列表已变化。')
        }
    } else {
        records = (await api.requests(rowId))?.data
        check()
        if (!Array.isArray(records)) throw Error('共享申请列表响应无效。')
    }
    const options = records.filter(r => op === 'revoke' ? r.canRevoke === true : grants || r.status === 'PENDING')
        .map(r => ({id:grants ? r.grantId : r.requestId,names:[],label:'租户 ' + r.requesterTenantId + ' · 用户 ' + r.requesterUserId + ' · ' + r.status,item:r}))
    if (!options.length || op === 'grants' || op === 'queue') return finish(target + ' 当前有 ' + options.length + ' 条' +
        (grants ? '匹配授权记录' : '待审批申请') + '。\n' + optionsText(options))
    const item = choose(flow,'decision',options,!start && flow.stage==='decision' ? text : null)
    if (!item) return reply('请选择要办理的' + (grants ? '授权' : '申请') + '。\n' + optionsText(options))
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
    const details = target + ' · 租户 ' + item.requesterTenantId + ' · 用户 ' + item.requesterUserId + ' · #' + id
    const effect = op === 'approve' ? '批准查看视频 ' + flow.duration + ' 天' :
        op === 'reject' ? '拒绝此申请。理由：' + (flow.reason || '未填写') : '撤销查看授权。' + (visibility === 'PUBLIC' ? '设备仍可通过公开权限查看。' : '')
    if (!approve(JSON.stringify([op,rowId,details,effect,visibility]),details + '\n' + effect)) return reply(flow.prompt)
    const result = (await (op === 'approve' ? api.approve(id,flow.duration) : op === 'reject' ? api.reject(id,flow.reason) : api.revoke(id)))?.data
    if (result?.status !== {approve:'APPROVED',reject:'REJECTED',revoke:'REVOKED'}[op] ||
        (grants ? result.grantId : result.requestId) !== id) throw Error('共享办理回执不匹配。')
    return finish(details + ' · ' + result.status + (result.expiresInDays ? ' · ' + result.expiresInDays + ' 天' : '') + '。')
}
