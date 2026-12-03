const reply = answer => ({data:{answer,tools:[]}})
const days = ['一','二','三','四','五','六','日']
function parseWindow(text) {
    const match = /^(每天|工作日|周末|(?:周[一二三四五六日天][、,， ]*)+)\s*(\d{2}:\d{2})\s*(?:到|至|–|-)\s*(\d{2}:\d{2})$/.exec(text)
    if (!match || ![match[2],match[3]].every(t=>/^(?:[01]\d|2[0-3]):[0-5]\d$/.test(t))) return null
    const weekDays = match[1] === '每天' ? [1,2,3,4,5,6,7] : match[1] === '工作日' ? [1,2,3,4,5] : match[1] === '周末' ? [6,7] :
        [...new Set([...match[1].matchAll(/周([一二三四五六日天])/g)].map(m=>m[1] === '天' ? 7 : days.indexOf(m[1])+1))].sort()
    return {enabled:true,weekDays,startTime:match[2],endTime:match[3]}
}
function describe(plan) {
    if (!plan?.enabled) return '计划已关闭'
    const weekdays = plan.weekDays.map(n=>'周'+days[n-1]).join('、')
    return '北京时间 ' + weekdays + ' ' + plan.startTime + ' 至 ' + plan.endTime +
        (plan.startTime === plan.endTime ? '（全天）' : plan.startTime > plan.endTime ? '（跨午夜）' : '')
}
function retentionText(n) { return n === 0 ? '永久' : n + ' 天' }

export async function configureRecording({flow,text,api,source,channel,target,check,approve,finish}) {
    const op = flow.operation, old = channel.record
    if (op === 'settings') return finish(target + (old ? ' · 保留 ' + retentionText(Number(old.retention_days)) + ' · ' + describe(old.plan) : ' 尚未绑定录像通道。'))
    if (op === 'unschedule' && !old?.plan?.enabled) return finish(target + ' 的录像计划已关闭。')
    let change
    if (op === 'retention') {
        if (flow.stage === 'setting') {
            const match = /^(7|30|90)\s*天?$/.exec(text)
            if (match) flow.days = Number(match[1])
            else if (text === '永久') flow.days = 0
        }
        if (flow.days == null) { flow.stage='setting'; return reply('要保留录像多久？可选 7 天、30 天、90 天或永久。') }
        if (old && Number(old.retention_days) === flow.days) return finish(target + ' 的录像已经保留 ' + retentionText(flow.days) + '。')
        change = '保留期限改为 ' + retentionText(flow.days) + '，会作用于已有和后续片段。缩短期限会在清理时删除过期片段。'
    } else {
        if (op === 'unschedule') flow.plan = {...old.plan,enabled:false}
        if (!flow.plan && flow.stage === 'setting') flow.plan = parseWindow(text)
        if (!flow.plan) { flow.stage='setting'; return reply('请指定北京时间的星期和起止时间，例如“工作日 08:00 到 18:00”或“周一、周三 22:00 到 06:00”。') }
        change = describe(flow.plan) + '。手动录像需求独立保留。'
    }
    const key = JSON.stringify([op,source.protocol,source.rowId,channel.stream,old?.id,old?.retention_days,old?.plan,change])
    if (!approve(key,target + ' · ' + (channel.stream || '设备主码流') + '\n' + change)) return reply(flow.prompt)
    const needsGrant = op === 'schedule' || !old
    const id = needsGrant ? (await api.bind({protocol:source.protocol,deviceRowId:source.rowId,streamId:channel.stream || null}))?.id : old.id
    check()
    if (typeof id !== 'string' || !id) throw Error('未取得录像来源编号。')
    if (op === 'retention') await api.retention(id,flow.days)
    else await api.plan(id,flow.plan)
    check()
    const saved = (await api.sources(source.protocol,source.rowId)).find(row=>row.id===id && String(row.stream_id ?? '')===channel.stream)
    const verified = saved && (op === 'retention' ? Number(saved.retention_days) === flow.days : saved.plan?.enabled === flow.plan.enabled &&
        (!flow.plan.enabled || saved.plan.startTime===flow.plan.startTime && saved.plan.endTime===flow.plan.endTime &&
            String([...saved.plan.weekDays].sort())===String(flow.plan.weekDays)))
    return finish(verified ? target + ' 的录像配置已保存。' + (op === 'retention' ? '保留 ' + retentionText(flow.days) : describe(saved.plan))
        : '请求已经提交，尚未核实匹配的录像配置。请查询录像设置。')
}
