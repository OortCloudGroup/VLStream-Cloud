import { reviewModel } from './assistantReviewModel.mjs'
import { manualPatrolRequest, manualPatrol, manualFollowup } from './assistantManualPatrol.mjs'
import { scenePlanRequest, readScenePlans, createPlanRequest, createScenePlan } from './assistantScenePlans.mjs'
import { asksRunEvents, asksRunEventHandling, asksRunEventDetail, readRunEvents } from './assistantRunEvents.mjs'
import { states, formatTime } from '../views/DecisionAI/cloudAi/presentation.js'
import { pageSelection } from './assistantShareDecisions.mjs'

const command=/^(?:请|麻烦)?(?:帮我)?(查询|查看|看看|开启|启用|关闭|停用)((?:治理)?场景|(?:设备)?(?:区域|分组|标签)|设备分类)(?:「([^」]+)」|“([^”]+)”|#([\w-]+))?的?自动复核(?:开关|状态)?([？?。！!]?)$/
const types={区域:'REGION',分组:'GROUP',标签:'TAG'}
function flattenTree(tree) {
    if (!Array.isArray(tree)) throw Error('未取得设备分类目录。')
    const rows=[]
    function visit(nodes,parents) {
        for (const node of nodes) {
            if (!/^[1-9]\d{0,18}$/.test(String(node.id)) || (typeof node.id==='number' && !Number.isSafeInteger(node.id)) || !node.categoryName)
                throw Error('设备分类编号或名称无效。')
            const path=[...parents,node.categoryName]
            rows.push({id:String(node.id),name:path.join(' / '),leaf:node.categoryName})
            if (node.children?.length) visit(node.children,path)
        }
    }
    visit(tree,[])
    return rows
}
const runDetail=/^(?:查看|看看|查一下)?(第[一二两三四五1-5])(?:条|次|个)(?:运行)?(?:的)?(?:详情|结果|失败原因)?[。？?]?$/
export const continuesSceneRun=(text,last)=>Boolean(last?.manualPatrol && (manualFollowup(text) || asksRunEvents(text) || asksRunEventHandling(text) || asksRunEventDetail(text,last.runEvents)) || last?.sceneRunList && (manualPatrolRequest(text)?.ref || scenePlanRequest(text)?.ref || createPlanRequest(text)?.ref || runDetail.test(text.trim()) || asksRunEventHandling(text) || asksRunEvents(text) || asksRunEventDetail(text,last.runEvents)))
function parse(text) {
    const plan=manualPatrolRequest(text) || createPlanRequest(text) || scenePlanRequest(text)
    if (plan) return plan
    const spoken=text.trim().replace(/^(?:请|麻烦)?(?:帮我)?/,'')
    // A target placed before its type is common in spoken requests, e.g. “把东门区域的自动复核打开”.
    const runs=/^(?:查询|查看|看看|查一下)?(?:这个|该)?(?:治理)?场景(?:「([^」]+)」|“([^”]+)”|#([\w-]+))?(?:的)?(?:最近|最新)?(?:运行记录|运行结果|跑过吗|运行过吗)(?:[，,]结果(?:怎么样|怎样))?[？?。]?$/.exec(spoken)
    if (runs) return {kind:'场景',runs:true,name:runs[1]||runs[2],id:runs[3]}
    const change=/^(?:把|将)(?:「([^」]+)」|“([^”]+)”|([^，,。？！?「」“”]{1,60}?))(区域|分组|标签)的自动复核(?:开关)?(打开|开启|启用|关闭|关掉|停用)[。！!]?$/.exec(spoken)
    if (change) return {kind:change[4],name:change[1]||change[2]||change[3],desired:/打开|开启|启用/.test(change[5])}
    const inquiry=/^(?:查一下|看看|查询)?(?:「([^」]+)」|“([^”]+)”|([^，,。？！?「」“”]{1,60}?))(区域|分组|标签)的自动复核(?:现在)?(?:开了吗|开着吗|是否开启|是否启用)[？?。]?$/.exec(spoken)
    if (inquiry) return {kind:inquiry[4],name:inquiry[1]||inquiry[2]||inquiry[3],desired:null}
    const m=command.exec(text.trim())
    if (!m) return null
    const read=/查询|查看|看看/.test(m[1])
    if (!read && /[？?]/.test(m[6])) return null
    const kind=m[2].replace(/^设备/,'')
    return {kind, name:m[3]||m[4],id:m[5],desired:read?null:/开启|启用/.test(m[1])}
}
const runNumber=/^(?:请|帮我)?(?:查看|查询|看看|停止|终止)?(?:手工)?巡检(?:运行)?\s*[#＃]([a-f\d]{8}(?:-[a-f\d]{4}){3}-[a-f\d]{12})(?:的)?(?:进度|状态|结果)?[。？?]?$/i
const recoverPatrol=text=>runNumber.test(text.trim()) || (text.includes('巡检') && manualFollowup(text))
export const startsSceneReview=text=>!!parse(text) || asksRunEvents(text) || recoverPatrol(text)
export function createSceneReview(load) {
    let pending
    return async(body,ctx)=>{
        const text=body.question.trim()
        let start=parse(text)
        const number=runNumber.exec(text)?.[1]?.toLowerCase()
        if (!start && recoverPatrol(text) && (number || !body.resume || !pending?.taskId || !pending.manual || pending.conversation!==body.conversationId ||
            !pending.owner() || Date.now()>=pending.expires)) {
            start={kind:'场景',runs:true,manual:true,recover:true,lookupId:number,wantStop:/^(?:请|帮我)?(?:停止|终止)/.test(text)}
        }
        if (start?.plans && start.ref && body.resume && pending?.runs && pending.id &&
            pending.conversation===body.conversationId && pending.owner() && Date.now()<pending.expires) {
            start.id=pending.id
            start.selectedName=pending.selectedName
        }
        if (start) pending={...start,page:1,conversation:body.conversationId,owner:ctx.identityCurrent,expires:Date.now()+300000}
        else if (!body.resume || pending?.conversation!==body.conversationId) pending=null
        const f=pending
        if (!f && asksRunEvents(text)) return {data:{answer:'请先查询指定场景的运行记录并选择一条运行，再查询该次告警。',tools:[]}}
        if (!f) return null
        const category=!f.kind.endsWith('场景')
        const page=f.recover?'/task-status':category?'/vlstream/device':'/scene-governance'
        const module=f.recover?'任务状态':category?'设备管理':'场景治理'
        const related=f.plans?'任务配置':f.runs?'任务状态':'大模型复核'
        const result=answer=>({data:{answer,tools:[],sources:[...new Set([module,related])]}})
        const finish=answer=>{if (pending===f) pending=null;return result(answer)}
        const check=()=>{if (pending!==f || !ctx.current() || !f.owner() || Date.now()>=f.expires ||
            !ctx.allowed(page) || !ctx.allowed(f.plans?'/algorithm-task':f.runs?'/task-status':'/llm-review-tasks')) throw Error('请核对当前账号的'+module+'和'+related+'权限，重新发起查询。')}
        try {
            check()
            if (!start && /^(取消|算了)$/.test(text)) return finish(f.runs || f.plans?'已结束查询。':'已取消复核操作。')
            if (f.kind==='分类') {
                if (!start && Object.hasOwn(types,text)) f.kind=text
                else return result('要办理哪种设备分类？请回复“区域”“分组”或“标签”。')
            }
            const noun=category?f.kind:'场景'
            const scope=category?types[f.kind]:'SCENE'
            if (!start && f.confirm && text!=='确认执行') return finish('未执行修改。如需继续，请重新选择目标。')
            if (!start && !f.id && f.options) {
                if (text==='下一页' && f.more) f.page++
                else if (text==='上一页' && f.page>1) f.page--
                else {
                    const index=pageSelection(text.replace(/^选第/,'第'))
                    const item=index?f.options[index-1]:f.options.find(row=>row.id===text.replace(/^#/, ''))
                    if (!item) return result('请按上一次显示的序号或编号选择'+noun+'。')
                    f.id=item.id
                    f.selectedName=item.name
                }
            }
            const api=await load()
            check()
            if (f.recover && !f.taskId) {
                if (!f.lookupId && !start && f.options) {
                    if (text==='下一页' && f.more) f.page++
                    else if (text==='上一页' && f.page>1) f.page--
                    else {
                        const n=pageSelection(text.replace(/^选第/,'第'))
                        const row=n?f.options[n-1]:f.options.find(item=>item.id===text.replace(/^#/, ''))
                        if (!row) return result('请按上次列表中的序号或运行编号选择。')
                        f.lookupId=row.id
                    }
                }
                if (!f.lookupId) {
                    const list=await api.cloudAi.list('runs',{page:f.page,size:5})
                    check()
                    if (!Array.isArray(list?.records) || list.total==null || !Number.isSafeInteger(Number(list.total)) ||
                        Number(list.total)<list.records.length || list.records.some(r=>!r || typeof r.id!=='string' || !r.id))
                        throw Error('未取得可核实的巡检运行记录。')
                    if (!list.records.length) return finish(Number(list.total)===0?'当前账号没有可查询的巡检运行记录。':'运行列表已变化，请重新查询。')
                    f.options=list.records.map(r=>({id:r.id,name:r.snapshot?.taskName||'未命名任务',created:r.create_time}))
                    f.more=f.page*5<Number(list.total)
                    return result('当前对话没有绑定这次巡检。请选择要'+(f.wantStop?'停止':'查看')+'的运行，回复序号或编号。第 '+f.page+' 页'+(f.more?'，可回复“下一页”':'')+'。\n'+
                        f.options.map((r,i)=>(i+1)+'. '+r.name+' · '+(r.created||'')+' · #'+r.id).join('\n'))
                }
                const r=await api.cloudAi.get('runs',f.lookupId)
                check()
                if (r?.id!==f.lookupId || !r.task_id || !r.scene_id) return finish('未核实指定的运行记录。')
                Object.assign(f,{taskId:r.task_id,runId:r.id,id:r.scene_id})
                return await manualPatrol(f,null,f.wantStop?'停止这次巡检':'这次巡检的进度',api.cloudAi,check,result,finish)
            }
            if (f.manual && f.taskId) {
                if (asksRunEvents(text) || asksRunEventHandling(text) || asksRunEventDetail(text,f.eventPage) ||
                    f.eventPage && ['下一页','上一页'].includes(text)) {
                    f.stopPending=false
                    if (!f.runId) return result('请先查询这次巡检的进度，核实运行编号后再查询告警。')
                    f.selectedRun=f.runId
                    const answer=await readRunEvents(f,text,api,check,ctx.allowed,ctx.navigate)
                    return {data:{...answer.data,manualPatrol:true}}
                }
                return await manualPatrol(f,null,text,api.cloudAi,check,result,finish)
            }
            const tree=category?flattenTree((await api.getClassificationTree(scope,'VLSTREAM'))?.data?.tree):null
            check()
            if (!f.id) {
                const size=10, matches=tree?.filter(row=>!f.name || row.name.includes(f.name))
                const list=category?{total:matches.length,records:matches.slice((f.page-1)*size,f.page*size)}:await api.cloudAi.list('scenes',{page:f.page,size,search:f.name||''})
                check()
                if (!Array.isArray(list?.records)) throw Error('未取得场景目录。')
                f.options=list.records.map(row=>{
                    if (row?.id==null || !row.name) throw Error('未取得完整的场景编号与名称。')
                    return {id:String(row.id),name:row.name,leaf:row.leaf}
                })
                f.more=f.page*size<Number(list.total)
                if (!f.options.length) return finish('当前账号未查到符合条件的'+(category?noun:'治理场景')+'。')
                if (f.name && Number(list.total)===1 && (f.options[0].name===f.name || f.options[0].leaf===f.name)) {
                    f.id=f.options[0].id
                    f.selectedName=f.options[0].name
                } else return result('请选择'+(category?noun:'治理场景')+'，回复序号或编号。第 '+f.page+' 页'+(f.more?'，可回复“下一页”':'')+'。\n'+
                    f.options.map((row,i)=>(i+1)+'. '+row.name+' · #'+row.id).join('\n'))
            }
            const detail=category?tree.find(row=>row.id===f.id):await api.cloudAi.get('scenes',f.id)
            check()
            if (String(detail?.id)!==f.id || !detail?.name || (f.selectedName && detail.name!==f.selectedName))
                return finish(noun+'信息已变化，请重新选择。')
            f.selectedName=detail.name
            const label=noun+'「'+detail.name+'」 #'+f.id
            if (f.manual) return await manualPatrol(f,detail,text,api.cloudAi,check,result,finish)
            if (f.createPlan) return await createScenePlan(f,detail,text,api.cloudAi,check,result,finish)
            if (f.plans) return finish(await readScenePlans(api.cloudAi,f.id,detail,check))
            if (f.runs) {
                const status=row=>Object.hasOwn(states,row.state)?states[row.state][0]:'状态待确认'
                const report=text=>({data:{...result(text).data,sceneRunList:true}})
                if (asksRunEventHandling(text) || asksRunEvents(text) || asksRunEventDetail(text,f.eventPage) || f.eventPage && ['下一页','上一页'].includes(text))
                    return await readRunEvents(f,text,api,check,ctx.allowed,ctx.navigate)
                if (f.runIds && text==='下一页' && f.moreRuns) f.runPage++
                else if (f.runIds && text==='上一页' && f.runPage>1) f.runPage--
                else if (f.runIds) {
                    const pick=runDetail.exec(text)
                    if (!pick) {pending=null;return null}
                    const id=f.runIds[pageSelection(pick[1])-1]
                    if (!id) return result('请回复刚才列表中显示的运行序号。')
                    const run=await api.cloudAi.get('runs',id)
                    check()
                    if (!run || String(run.id)!==id || String(run.scene_id)!==f.id) return finish('无法核对原运行记录与场景，请重新查询。')
                    f.selectedRun=id
                    f.selectedEvent=null
                    f.eventPage=0
                    f.eventIds=null
                    const cameras=run.detail?.cameras
                    return report(label+' · '+(run.snapshot?.taskName || '未命名任务')+' · '+status(run)+' · #'+id+
                        (run.message?'\n执行记录：'+run.message:'')+'\n实际开始（北京时间） '+formatTime(run.started_at)+'，结束 '+formatTime(run.ended_at)+
                        (Array.isArray(cameras) && cameras.length?'\n'+cameras.map(c=>(c.name||'摄像机')+'：接收帧数 '+(c.receivedFrames??'未知')+'，检测次数 '+(c.inferences??'未知')).join('\n'):'\n没有已报告的摄像机执行数据。'))
                }
                f.selectedRun=null
                f.selectedEvent=null
                f.eventPage=0
                f.eventIds=null
                f.runPage ||= 1
                const runs=await api.cloudAi.list('runs',{sceneId:f.id,page:f.runPage,size:5})
                check()
                if (!Array.isArray(runs?.records) || runs.total==null || !Number.isSafeInteger(Number(runs.total)) ||
                    Number(runs.total)<runs.records.length || runs.records.some(r=>!r.id || String(r.scene_id)!==f.id))
                    return finish('无法核对该场景的运行记录。')
                if (!runs.records.length) return finish(Number(runs.total)===0?label+' 没有运行记录。':'运行列表已变化，请重新查询。')
                f.runIds=runs.records.map(r=>String(r.id))
                f.moreRuns=f.runPage*5<Number(runs.total)
                return report(label+' 共 '+runs.total+' 条运行记录。第 '+f.runPage+' 页（按创建时间倒序）：\n'+
                    runs.records.map((r,i)=>(i+1)+'. '+(r.snapshot?.taskName||'未命名任务')+' · '+status(r)+' · #'+r.id).join('\n')+
                    '\n可回复“第一条详情”查看实际执行情况。'+(f.moreRuns?'回复“下一页”继续查看。':'')+(f.runPage>1?'回复“上一页”返回。':''))
            }
            const read=async()=>{
                const r=await api.getReviewScope(scope,f.id,ctx.identity)
                check()
                if (r?.code!==200 || typeof r.data!=='boolean') throw Error('未取得该'+noun+'的复核状态。')
                return r.data
            }
            const state=await read()
            const outcome=enabled=>label+' 的自动复核已'+(enabled?'开启':'关闭')+'。'
            if (f.desired===null || f.desired===state) return finish(outcome(state))
            const model = f.desired ? await reviewModel(api,ctx.identity,body.visionProvider) : null
            check()
            const confirmation = JSON.stringify([scope,f.id,f.desired,model])
            if (f.confirm !== confirmation) {
                f.confirm=confirmation
                return result('将'+(f.desired?'开启':'关闭')+label+' 的自动复核。'+(category?'按设备上报时的实际归属，包含子节点。其他设备、分类和算法的开关仍独立生效。':'仅影响此场景云端任务的新告警。')+
                    (f.desired?model.description:'将移除此处的模型和补充提示词，已进入复核队列的任务不受影响。')+'回复“确认执行”或“取消”。')
            }
            pending=null
            const saved=await api.setReviewScope(scope,f.id,f.desired,ctx.identity,model?.providerId)
            if (!ctx.current() || !f.owner() || !ctx.allowed(page) || !ctx.allowed('/llm-review-tasks') ||
                saved?.code!==200 || saved.data!==f.desired) throw Error('未核实'+noun+'复核保存结果，请重新查询。')
            const verified=await api.getReviewScope(scope,f.id,ctx.identity)
            if (!ctx.current() || !f.owner() || !ctx.allowed(page) || !ctx.allowed('/llm-review-tasks') ||
                verified?.code!==200 || verified.data!==f.desired) throw Error('未核实'+noun+'复核保存结果，请重新查询。')
            return result(outcome(verified.data))
        } catch(e) {if (pending===f) pending=null;throw e}
    }
}
