const validId = value => typeof value === 'string' && /^[a-zA-Z0-9_-]{1,128}$/.test(value)
const eventQuery = /^(?:请|麻烦)?(?:帮我)?(?:查一下|看看|查看|查询)?(?:这条|这个|该)?(?:告警|事件)(?:编号)?\s*[#「“"]?([a-zA-Z0-9_-]{1,128})?[」”"]?\s*(?:(?:的|有没有|是否有)?(?:关联(?:的)?工单|工单)|(?:是否已(?:经)?|有没有)转工单)(?:的?(?:进度|状态)|到哪一步了|处理完了吗)?[？?。]?$/u
const progressQuery = /^(?:(?:刚才的|这张|这条|该)?工单)?(?:现在)?(?:到哪一步了|进度如何|办到哪了|处理完了吗|谁在处理|进展怎么样)[？?。]?$/
const pastHandlers = /^(?:(?:刚才的|这张|这条|该)?工单)?(?:是谁处理的|谁处理过|谁办过|有哪些人处理过|经过哪些人处理)[？?。]?$/
const answer = (text,extra={}) => ({data:{answer:text,tools:[],...extra}})

const feedbackQuery = /^(?:请|麻烦)?(?:帮我)?(?:查一下|看看|查看|查询|列出)?(?:刚才那条|这条|这个|该)?(?:告警|事件)(?:编号)?\s*[#「“"]?([a-zA-Z0-9_-]{1,128})?[」”"]?\s*(?:的|有哪些|有什么|有没有)?(?:处置反馈|反馈记录|处理反馈|反馈历史|处理意见|是怎么处理的)(?:有哪些|是什么|有吗)?[？?。]?$/u
const feedbackFollowup = /^(?:再|请)?(?:看看|查看|查一下)?(?:它的)?(?:处置反馈|反馈记录|处理意见)(?:呢|是什么|有哪些)?[？?。]?$/u
const feedbackPageSize = 5

async function followFeedback(text, previous, {feedback, single, canReadEvent, current}) {
    const start = feedbackQuery.exec(text)
    const waiting = previous?.awaitingFeedbackEvent === true
    const next = validId(previous?.feedbackEvent) && Number.isInteger(previous?.feedbackPage) &&
        /^(?:再看|查看)?下一页(?:反馈)?[。？?]?$/.test(text)
    if (waiting && /^(?:取消|算了)$/.test(text)) return answer('已取消查询。')
    const supplied = waiting && /^(?:(?:告警|事件)(?:编号)?\s*[:：#]?\s*)?([a-zA-Z0-9_-]{1,128})$/.exec(text)?.[1]
    const follow = (previous?.feedbackEvent || previous?.linkedOrderEvent) && feedbackFollowup.test(text)
    if (!start && !supplied && !next && !follow) return null
    if (!single?.()) return answer('多租户事件由外部流程处置，此处无法查询单租户主动安全反馈。')
    const allowed = () => current() && single() && canReadEvent()
    if (!allowed()) return answer('当前账号无法查看主动安全事件反馈。')
    if (next && previous.feedbackPage === 0) return answer('上次查询已显示最后一页反馈。',{feedbackEvent:previous.feedbackEvent,feedbackPage:0})
    const id = start?.[1] || supplied || previous?.feedbackEvent || previous?.linkedOrderEvent
    if (!validId(id)) return answer('请提供主动安全事件编号，我会查询它的处置反馈。',{awaitingFeedbackEvent:true})
    const page = next ? previous.feedbackPage + 1 : 1
    const data = (await feedback(id,page,feedbackPageSize))?.data
    if (!allowed() || data?.eventId !== id || !Number.isSafeInteger(data.count) || data.count < 0 || Number(data.page) !== page ||
        !Array.isArray(data.list) || data.list.some(row=>row?.task_event_id !== id || !validId(row.id)) ||
        new Set(data.list.map(row=>row.id)).size !== data.list.length ||
        data.list.length !== Math.min(feedbackPageSize,Math.max(0,data.count-(page-1)*feedbackPageSize)))
        throw Error('未能核对该事件的反馈记录，请重新查询。')
    if (next && (data.count !== previous.feedbackCount || data.list.some(row=>previous.feedbackSeen?.includes(row.id))))
        return answer('反馈列表已变化，请重新查询这条告警的处置反馈。',{feedbackEvent:id})
    const seen = [...(next ? previous.feedbackSeen : []), ...data.list.map(row=>row.id)]
    const hasNext = page * feedbackPageSize < data.count
    const lines = data.list.map((row,i)=>((page-1)*feedbackPageSize+i+1)+'. '+(row.created_at || '时间未登记')+'　'+(row.describe || '未填写文字说明'))
    return answer('事件 '+id+(data.count ? ' 共 '+data.count+' 条处置反馈，按登记时间从新到旧。\n'+lines.join('\n') : ' 当前没有登记处置反馈。')+
        (hasNext ? '\n可继续问“下一页反馈”。' : ''),{feedbackEvent:id,feedbackPage:hasNext?page:0,feedbackCount:data.count,
            feedbackSeen:hasNext?seen:[],sources:['主动安全事件反馈记录']})
}

export async function followOrderProgress(question, previous, context) {
    const { order, history, incident, single, canReadIncident, current } = context
    const feedbackResult = await followFeedback(question.trim(),previous,context)
    if (feedbackResult) return feedbackResult
    const text=question.trim(), start=eventQuery.exec(text), past=pastHandlers.test(text), follow=past || progressQuery.test(text)
    const waiting=previous?.awaitingLinkedOrderEvent===true
    if (waiting && /^(?:取消|算了)$/.test(text)) return answer('已取消查询。')
    const supplied=waiting && /^(?:(?:告警|事件)(?:编号)?\s*[:：#]?\s*)?([a-zA-Z0-9_-]*\d[a-zA-Z0-9_-]*)$/.exec(text)?.[1]
    const linked=Boolean(start || supplied || (follow && previous?.linkedOrderEvent))
    let id=previous?.workOrderRecordId, eventId, instance
    if (linked) {
        if (!single?.()) return answer('多租户上报事件使用外部处置流程，不能用单租户本地工单查询其进度。')
        const authorized=()=>current() && single() && canReadIncident()
        if (!authorized()) return answer('当前账号无法查看事件及关联工单。')
        eventId=start ? start[1] || previous?.feedbackEvent : supplied || previous.linkedOrderEvent
        if (!validId(eventId)) return answer('请提供主动安全事件编号，我会核对它关联的原工单。',{awaitingLinkedOrderEvent:true})
        const ev=(await incident(eventId))?.data
        if (!authorized() || ev?.id!==eventId) throw Error('未能核对原事件，请重新查询。')
        const link=ev.work_order_data
        if (String(ev.work_order_status)==='0' && (!link || Object.keys(link).length===0))
            return answer('事件 '+eventId+' 当前没有关联本地工单。',{feedbackEvent:eventId,sources:['主动安全事件详情']})
        if (String(ev.work_order_status)!=='1' || !validId(link?.id) || !validId(link.procInsId) ||
            (follow && !start && (previous.workOrderRecordId!==link.id || previous.linkedOrderInstance!==link.procInsId)))
            throw Error('事件的工单关联无法核实，请重新查询。')
        id=link.id
        instance=link.procInsId
    } else if (!follow || !validId(id)) return null
    const record = (await order(id))?.data
    const live=()=>current() && (!linked || single() && canReadIncident())
    if (!live() || record?.id !== id || !validId(record.procInsId) || !record.workorderNumber ||
        (linked && (record.eventNumber!==eventId || record.procInsId!==instance)))
        throw Error('未能核对原工单和流程实例，请重新查询。')
    const nodes = (await history(record.procInsId))?.data
    if (!live() || !Array.isArray(nodes)) throw Error('未能读取原工单的流程记录。')
    const people = nodes.filter(node => node?.activityType === 'userTask' && node.createTime).flatMap(node => {
        const members = Array.isArray(node.assigneeInfoList) && node.assigneeInfoList.length ? node.assigneeInfoList :
            [{assigneeName:node.assigneeName,completeTime:node.endTime}]
        return members.filter(Boolean).map(member=>({name:member.assigneeName || '未取得办理人姓名',
            node:node.activityName || '未命名节点',end:member.completeTime}))
    })
    const active = people.filter(person=>!person.end)
    const completed = people.filter(person=>person.end)
    const ended = nodes.some(node => node?.activityType === 'endEvent' && node.endTime)
    const describe = rows=>[...new Set(rows.map(person=>person.node+'（'+person.name+'）'))].join('、')
    const progress = active.length ? '当前办理节点：' + describe(active)
        : ended ? '流程历史已记录结束节点，当前未查到待办节点。' : '暂未查到活跃办理节点，也未取得结束节点记录。'
    const handled = past ? (completed.length ? '历史中已结束的人工节点及登记办理人：'+describe(completed)+'。' :
        '尚未查到已结束的人工节点。')+'\n' : ''
    return answer((linked?'事件 '+eventId+' 关联的':'')+'工单 ' + record.workorderNumber + '，' + handled + progress,
        {sources:linked?['主动安全事件详情','工单流程记录']:['工单流程记录'],workOrderRecordId:id,
            ...(linked?{linkedOrderEvent:eventId,linkedOrderInstance:instance}:{})})
}


export async function readTransferHistory(number, {single, scopes, list, order, history, current}) {
    if (!single()) return answer('多租户事件由外部流程处置，此处无法读取单租户工单历史。')
    if (!validId(number) || !scopes.length) return answer('当前没有可查询的本地工单目录。')
    const assertCurrent=()=>{if(!current() || !single()) throw Error('会话已变化，请重新查询。')}
    const matches=new Map()
    for (const scope of scopes) {
        assertCurrent()
        const page=await list(scope,number)
        assertCurrent()
        if (page?.total===0 && page.rows===null) continue
        if (!Array.isArray(page?.rows) || Number(page.total)!==page.rows.length)
            return answer('当前列表未能唯一核对该工单，请先在个人工单中缩小范围。')
        for(const row of page.rows) if(row.workorderNumber===number && validId(row.id) && validId(row.procInsId)) {
            if(matches.has(row.id) && matches.get(row.id)!==row.procInsId) throw Error('工单实例已变化，请重新查询。')
            matches.set(row.id,row.procInsId)
        }
    }
    if(matches.size!==1) return answer(matches.size?'匹配到多条个人工单，无法唯一确定。':'在你可见的个人工单中没有找到这个工单号。')
    const [[id,instance]]=matches
    const record=(await order(id))?.data
    assertCurrent()
    if(record?.id!==id || record.workorderNumber!==number || record.procInsId!==instance)
        throw Error('未能核对原工单和流程实例。')
    const nodes=(await history(instance))?.data
    assertCurrent()
    if(!Array.isArray(nodes)) throw Error('未能取得原工单的流程历史。')
    const transfers=nodes.flatMap(n=>(n?.activityType==='userTask' && Array.isArray(n.commentList)?n.commentList:[]))
        .filter(c=>String(c?.type)==='5' && c.processInstanceId===instance)
    const lines=transfers.map(c=>{
        const message=String(c.fullMessage || c.message || '').split(': ')[0]
        const pair=/^([^<>\r\n]{1,100})->([^<>\r\n]{1,100})$/u.exec(message)
        return pair ? pair[1]+' 转办给 '+pair[2] : '有一条转办记录，未能核实双方姓名'
    })
    const ended=nodes.some(n=>n?.activityType==='endEvent' && n.endTime)
    const state=ended && record.workorderStatus==='completed'?'工单已办结。':ended?'流程已有结束记录，尚未核实工单已办结。':'流程历史中尚无结束记录。'
    return answer((lines.length?'转办记录：'+lines.join('；')+'。':'流程历史中没有查到转办记录。')+' '+state,
        {workOrderRecordId:id,transferOrderNumber:number,sources:['个人工单','工单流程记录']})
}
