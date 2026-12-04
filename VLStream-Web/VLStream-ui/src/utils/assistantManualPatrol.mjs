import { states, terminal } from '../views/DecisionAI/cloudAi/presentation.js'

const command=/^(?:请|麻烦)?(?:帮我)?(?:立即|手动|手工)?(?:运行|执行|启动)(?:一次)?(?:这个|该)?场景(?:「([^」]+)」|“([^”]+)”|#([\w-]+))?(?:的)?(?:手工|手动)?(?:巡检|检测)?(?:\s*(\d+)\s*分钟)?[。！!]?$/u
export function manualPatrolRequest(text) {
    const m=command.exec(text.trim())
    return m && {kind:'场景',plans:true,manual:true,name:m[1]||m[2],id:m[3],minutes:m[4]&&Number(m[4]),ref:!m[1]&&!m[2]&&!m[3]&&/(这个|该)场景/.test(text)}
}
const progress=/^(?:刷新|查询|查看|看看)?(?:刚才的?|这次|该次)(?:巡检|运行|任务)(?:的)?(?:状态|进度|结果|结束了吗|完成了吗)[？?。]?$/
const stop=/^(?:请|帮我)?(?:停止|终止)(?:刚才的?|这次|该次)(?:巡检|运行|任务)[。！!]?$/u
export const manualFollowup=text=>progress.test(text.trim()) || stop.test(text.trim())
const validMinutes=v=>Number.isSafeInteger(v)&&v>=1&&v<=525600
const readState=r=>Object.hasOwn(states,r.state)?states[r.state][0]:'状态待确认'
export async function manualPatrol(f,scene,text,api,check,reply,finish) {
    const report=message=>({data:{...reply(message).data,manualPatrol:true}})
    const verify=async()=>{
        const r=await api.get('runs',f.runId)
        check()
        if (r?.id!==f.runId || r.task_id!==f.taskId || r.scene_id!==f.id) throw Error('未能核对本次巡检运行。')
        return r
    }
    const receipt=async()=>{
        try {
            if (!f.runId) {
                const list=await api.list('runs',{page:1,size:100,sceneId:f.id,search:f.taskName})
                check()
                const matches=list?.records?.filter(r=>r.task_id===f.taskId && r.scene_id===f.id && r.id)
                if (matches?.length===1) f.runId=matches[0].id
            }
            if (f.runId) return await verify()
        } catch {check()}
        return null
    }
    const unknown=()=>report('手工任务 #'+f.taskId+' 已受理，但尚未核实运行状态。请追问“这次巡检的进度”重新查询，无需再次提交。')
    if (f.taskId) {
        if (!manualFollowup(text) && !(f.stopPending && text==='确认执行')) return null
        let r=await receipt()
        if (!r) {f.stopPending=false;return unknown()}
        if (stop.test(text) && !terminal(r.state) && !Number(r.cancel_requested)) {
            f.stopPending=true
            return report('将停止本次运行 #'+r.id+'，保留任务配置和历史记录。请回复“确认执行”或“取消”。')
        }
        if (text==='确认执行' && f.stopPending && !terminal(r.state) && !Number(r.cancel_requested)) {
            f.stopPending=false
            try {await api.stop(r.id)}
            catch {check();return report('未核实运行 #'+r.id+' 的停止请求结果。请先查询这次巡检的进度。')}
            check()
            r=await receipt()
            if (!r) return report('已提交运行 #'+f.runId+' 的停止请求，尚未核实执行器状态。请追问“这次巡检的进度”。')
        }
        f.stopPending=false
        const stopping=Number(r.cancel_requested) && !terminal(r.state)
        const evidence=Array.isArray(r.detail?.cameras)?r.detail.cameras.map(camera=>
            (camera.name||'摄像机')+'：接收帧数 '+(camera.receivedFrames??'未知')+'，检测次数 '+(camera.inferences??'未知')).join('\n'):''
        return report('运行 #'+r.id+' 当前状态：'+readState(r)+'。'+(stopping?'已请求停止，正在等待执行器确认。':r.message||'')+(evidence?'\n'+evidence:''))

    }
    if (!f.taskName) {
        if (f.phase!=='name') {f.phase='name';return reply('请给这次手工巡检起一个任务名称。')}
        if (!text || text.length>100 || /^(确认|取消)/.test(text)) return reply('请输入 1 至 100 字的任务名称。')
        f.taskName=text
    }
    if (!validMinutes(f.minutes)) {
        if (f.phase==='duration') f.minutes=Number(/^(\d+)\s*(?:分钟)?$/.exec(text)?.[1])
        if (!validMinutes(f.minutes)) {f.phase='duration';return reply('请填写开始检测后运行多少分钟（正整数）。')}
    }
    if (![true,1].includes(scene.enabled) || scene.revision==null) return finish('场景尚未启用或版本无法核实。')
    if (f.phase!=='confirm') {
        f.phase='confirm';f.rev=scene.revision
        return reply('将立即为场景「'+scene.name+'」提交手工巡检「'+f.taskName+'」，申请场景 GPU，开始检测后运行 '+f.minutes+' 分钟。若资源忙会排队。请回复“确认执行”或“取消”。')
    }
    if (f.rev!==scene.revision || text!=='确认执行') return finish('未提交。请重新核对巡检请求和场景版本。')
    if (f.sent) return reply('本次请求已提交，请勿重复发送。')
    f.sent=true
    const seconds=f.minutes*60
    check()
    let task
    try {task=await api.save('tasks',null,{name:f.taskName,sceneId:f.id,enabled:true,schedule:{kind:'MANUAL',durationSeconds:seconds}})}
    catch(error) {check();throw Error('未核实巡检提交结果，请先查询任务和运行记录。'+(error?.response?.data?.msg||error?.message||''))}
    check()
    if (!task?.id || task.scene_id!==f.id || task.name!==f.taskName || task.schedule?.kind!=='MANUAL' || Number(task.schedule.durationSeconds)!==seconds)
        return finish('未取得可核对的手工任务回执，请先查询原任务，不要重复提交。')
    f.taskId=task.id
    const r=await receipt()
    if (!r) return unknown()
    return report('手工任务 #'+task.id+' 已受理，运行 #'+r.id+' 当前状态：'+readState(r)+'。'+(r.message||'')+' 可追问“这次巡检的进度”。')
}
