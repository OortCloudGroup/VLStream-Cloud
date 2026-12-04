import { formatTime } from '../views/DecisionAI/cloudAi/presentation.js'
import { pageSelection } from './assistantShareDecisions.mjs'

const query=/^(?:请|麻烦)?(?:帮我)?(?:查询|查看|看看|列出|统计)?(?:这次|该次|该|本次)(?:运行|执行|巡检)(?:的|中)?(?:一共|共)?(?:产生了?|有|检测到)?(?:多少(?:条|个)?|哪些|几条)?(?:正式)?(?:检测)?(?:告警|事件)(?:记录)?[？?。]?$/
const detail=/^(?:查看|看看)?第([一二两三四五1-5])(?:条|个)(?:检测)?(?:告警|事件)(?:的)?(?:详情|录像状态)?[？?。]?$/
const implicitDetail=/^(?:查看|看看|查一下)?第([一二两三四五1-5])(?:条|个)(?:的)?(?:详情|录像状态)?[？?。]?$/
const mediaLabels={PENDING:'生成中',READY:'完整片段',PARTIAL:'部分片段',FAILED:'录像失败'}
const states={pending:'待处理',processing:'正在处理',completed:'已完成',closed:'已关闭'}
export const asksRunEvents=text=>query.test(text.trim())
export const asksRunEventDetail=(text,eventPage=false)=>detail.test(text.trim()) || Boolean(eventPage && implicitDetail.test(text.trim()))
const handling=/^(?:请|麻烦)?(?:帮我)?(?:去处理|去处置|打开|前往)(?:这条|该条|刚才的|第([一二两三四五1-5])(?:条|个))(?:告警|事件)(?:的)?(?:处置页面|处置页|处置详情)?[。！!]?$/
export const asksRunEventHandling=text=>handling.test(text.trim())
export async function readRunEvents(f, text, api, check, allowed, navigate) {
    const result=answer=>({data:{answer,tools:[],sources:['任务状态','智能分析'],sceneRunList:true,runEvents:true}})
    const guard=()=>{check();if (!allowed('/intelligent-analysis-request')) throw Error('当前账号没有智能分析页面权限。')}
    guard()
    const runId=f.selectedRun,sceneId=f.id
    if (!runId) return result('请先查看列表中某条运行的详情，例如“第二条详情”，再查询这次运行的告警。')
    const summary=row=>(row.event_type||'未标明类型')+' · '+formatTime(row.detected_at)+' · '+(states[row.event_status]||'状态待确认')
    const pick=detail.exec(text) || (f.eventPage && implicitDetail.exec(text))
    const open=handling.exec(text)
    if (pick || open) {
        const ordinal=pick?.[1] || open?.[1]
        const id=ordinal?f.eventIds?.[pageSelection(ordinal)-1]:f.selectedEvent
        if (open && !allowed('/event-management')) return result('当前账号没有事件管理页面权限。')
        if (!id) return result('请先查询这次运行的告警，再按已显示的序号选择事件。')
        const row=await api.cloudAi.get('events',id)
        guard()
        if (!row || String(row.eventId)!==id || row.scene_id!==sceneId || row.run_id!==runId)
            throw Error('无法核对该事件的运行和场景，请重新查询。')
        f.selectedEvent=id
        if (open) {
            if (!allowed('/event-management')) return result('当前账号没有事件管理页面权限。')
            await navigate({path:'/event-management',query:{eventId:id,from:'cloud-ai'}})
            guard()
            if (!allowed('/event-management')) throw Error('事件管理权限已变化。')
            const opened=result('已进入事件管理，并请求查看事件 #'+id+'。尚未提交反馈或创建工单。')
            opened.data.feedbackEvent=id
            return opened
        }
        const detailResult=result('事件 #'+id+' · '+summary(row)+'\n摄像机：'+(row.detail?.cameraName||'未记录')+
            '，模型：'+(row.detail?.modelName||'未记录')+'。\n录像状态：'+(mediaLabels[row.media_state]||'未知')+'。'+
            (row.media?.video?'已返回录像访问地址，尚未验证播放。':'当前未取得录像访问地址。'))
        detailResult.data.feedbackEvent=id
        return detailResult
    }
    f.selectedEvent=null
    const page=text==='下一页'?f.eventPage+1:text==='上一页'?f.eventPage-1:1
    if (page<1 || (text==='下一页' && !f.moreEvents)) return result('当前事件列表没有更多记录。')
    const list=await api.cloudAi.list('events',{sceneId,runId,page,size:5})
    guard()
    if (!Array.isArray(list?.records) || list.total==null || !Number.isSafeInteger(Number(list.total)) ||
        Number(list.total)<list.records.length || list.records.some(r=>typeof r.eventId!=='string' || !r.eventId ||
        r.scene_id!==sceneId || r.run_id!==runId)) throw Error('未取得可核实的运行事件列表。')
    f.eventPage=page
    f.eventIds=list.records.map(r=>r.eventId)
    f.moreEvents=page*5<Number(list.total)
    const title='运行 #'+runId+' 在智能分析中当前可见的正式事件共 '+list.total+' 条。'
    return result(title+(list.records.length?'第 '+page+' 页：\n'+list.records.map((r,i)=>(i+1)+'. #'+r.eventId+' · '+summary(r)).join('\n')+
        '\n可回复“第一条事件详情”'+(f.moreEvents?'或“下一页”':'')+'。':Number(list.total)>0?'当前页已无记录，请重新查询。':''))
}
