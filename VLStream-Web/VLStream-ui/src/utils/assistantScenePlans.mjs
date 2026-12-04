import { formatTime, scheduleText } from '../views/DecisionAI/cloudAi/presentation.js'

import { pageSelection } from './assistantShareDecisions.mjs'

const command=/^(?:请|麻烦)?(?:帮我)?(?:查询|查看|看看|查一下)?(这个|该)?(?:治理)?场景(?:「([^」]+)」|“([^”]+)”|#([\w-]+))?的?(下次什么时候(?:运行|执行|跑)|下次执行时间|有哪些巡检计划|巡检计划|任务配置)[？?。]?$/
export function scenePlanRequest(text) {
    const m=command.exec(text.trim())
    return m && {kind:'场景',plans:true,name:m[2]||m[3],id:m[4],ref:!!m[1]&&!m[2]&&!m[3]&&!m[4]}
}
const isOn=value=>value===true || value===1
const validFlag=value=>[true,false,0,1].includes(value)
export async function readScenePlans(cloud,id,scene,check,now=Date.now()) {
    const rows=[],seen=new Set(),size=100
    let total
    for (let page=1; ; page++) {
        check()
        const list=await cloud.list('tasks',{page,size,sceneId:id})
        check()
        const n=Number(list?.total)
        if (list?.total==null || !Number.isSafeInteger(n) || n<0 || (total!==undefined && total!==n) ||
            !Array.isArray(list.records) || list.records.length!==Math.min(size,Math.max(0,n-rows.length)))
            throw Error('任务配置列表已变化或不完整，请重新查询。')
        total=n
        for (const row of list.records) {
            if (!row?.id || !row.name || row.scene_id!==id || seen.has(row.id) || !validFlag(row.enabled) ||
                !['MANUAL','ONCE','DAILY','WEEKLY'].includes(row.schedule?.kind)) throw Error('未能核对该场景的任务配置。')
            seen.add(row.id)
            rows.push(row)
        }
        if (rows.length===total) break
    }
    if (!rows.length) return '场景「'+scene.name+'」没有任务配置。'
    if (!validFlag(scene.enabled)) throw Error('未能核对场景是否启用。')
    const scheduled=rows.filter(r=>r.schedule.kind!=='MANUAL'),enabled=scheduled.filter(r=>isOn(r.enabled))
    const instants=enabled.filter(r=>r.next_start!=null).map(row=>{
        const time=Number(row.next_start)
        if (!Number.isSafeInteger(time) || time<=0 || !Number.isFinite(new Date(time).getTime())) throw Error('未能核对下次运行时间。')
        return {time,row}
    }).sort((a,b)=>a.time-b.time)
    const first=instants.find(item=>item.time>=now), due=instants.filter(item=>item.time<now).length
    const heading='场景「'+scene.name+'」有 '+rows.length+' 个任务配置，其中手工 '+(rows.length-scheduled.length)+' 个、定时 '+scheduled.length+' 个（启用 '+enabled.length+' 个）。'
    const next=!isOn(scene.enabled)?'场景已停用，后续定时执行会跳过。':
        first?'最近一次未来计划时间（北京时间）为 '+formatTime(first.time)+'，对应「'+first.row.name+'」。实际开始时间以运行记录为准。':
        due?'当前没有已登记的未来执行时间。':'当前没有已登记的下次执行时间。'
    const sample=scheduled.slice(0,5).map(r=>'「'+r.name+'」 · '+scheduleText(r.schedule)+(r.schedule.firstDate?' · 有效期 '+r.schedule.firstDate+' 至 '+(r.schedule.lastDate||'长期'):'')+' · '+(isOn(r.enabled)?'启用':'停用'))
    return [heading,next,...(due && isOn(scene.enabled)?['另有 '+due+' 个启用计划的登记时间已到，请查运行记录核对是否执行。']:[]),...sample,...(scheduled.length>sample.length?['以上展示前 '+sample.length+' 个定时配置。']:[])].join('\n')
}

const createCommand=/^(?:请|麻烦)?(?:帮我)?(?:给|为)?(?:(这个|该)?场景(?:「([^」]+)」|“([^”]+)”|#([\w-]+))?)?(?:创建|新建|安排)(?:一个|一次)?(单次|一次性|每天|每日|每周)巡检(?:任务|计划)?(?:「([^」]+)」|“([^”]+)”)?[。！!]?$/u
export function createPlanRequest(text) {
    const m=createCommand.exec(text.trim())
    return m && {kind:'场景',plans:true,createPlan:true,frequency:({'每天':'DAILY','每日':'DAILY','每周':'WEEKLY'})[m[5]]||'ONCE',ref:!!m[1],name:m[2]||m[3],id:m[4],taskName:m[6]||m[7]}
}
function windowTimes(text,now) {
    const relative={'今天':0,'明天':1,'后天':2}
    const localDay=day=>new Date(now+(8+24*relative[day])*3600000).toISOString().slice(0,10)
    const normalized=text.replace(/^(?:北京时间)\s*/,'').replace(/今天|明天|后天/g,day=>localDay(day)+' ')
        .replace(/(上午|下午|晚上)\s*(\d{1,2})(?:点|:|：)(\d{1,2}分?|半)?/g,(whole,period,hour,minute)=>{
            const h=Number(hour)
            if (h<1 || h>12) return whole
            const m=minute==='半'?'30':String(parseInt(minute||'0',10)).padStart(2,'0')
            return String(period==='上午'?h%12:h%12+12).padStart(2,'0')+':'+m
        }).replace(/\s+/g,' ').trim()
    const m=/^(\d{4}-\d\d-\d\d)[ T](\d\d:\d\d)(?: 到 | 至 |\s*[至到~～—]\s*)(?:(\d{4}-\d\d-\d\d)[ T])?(\d\d:\d\d)$/.exec(normalized)
    if (!m) return null
    const stamps=[m[1]+'T'+m[2]+':00',(m[3]||m[1])+'T'+m[4]+':00']
    const ms=stamps.map(x=>Date.parse(x+'+08:00'))
    if (!ms.every((x,i)=>Number.isFinite(x) && new Date(x+28800000).toISOString().slice(0,19)===stamps[i]) ||
        ms[0]<=now || ms[1]<=ms[0]) return null
    return {kind:'ONCE',onceStart:stamps[0],onceEnd:stamps[1]}
}
const dayMs=86400000
function dateValue(value) {
    const n=Date.parse(value+'T00:00:00+08:00')
    return Number.isFinite(n) && new Date(n+28800000).toISOString().slice(0,10)===value?n:NaN
}
function weekdays(text) {
    const digits='一二三四五六日',days=new Set()
    if (/^(?:每个)?工作日$/.test(text)) return [1,2,3,4,5]
    if (/^(?:每个)?周末$/.test(text)) return [6,7]
    for (const part of text.replace(/(?:星期|周)/g,'').replace(/天/g,'日').split(/[、，,和\s]+/)) {
        const m=/^([一二三四五六日])(?:[至到-]([一二三四五六日]))?$/.exec(part)
        if (!m) return null
        const first=digits.indexOf(m[1])+1,last=digits.indexOf(m[2]||m[1])+1
        if (last<first) return null
        for (let i=first;i<=last;i++) days.add(i)
    }
    return [...days].sort()
}
function recurringWindow(f,text,now) {
    const weekly=f.frequency==='WEEKLY'
    if (weekly && !f.weekdays) {
        if (f.planStage==='days') f.weekdays=weekdays(text)
        if (!f.weekdays) {f.planStage='days';return '每周哪几天执行？例如“周一、周三、周五”。'}
    }
    if (!f.hours) {
        const m=f.planStage==='hours' && /^(\d{2}:\d{2})\s*[至到~～—]\s*(?:次日)?(\d{2}:\d{2})$/.exec(text)
        if (m && m[1]!==m[2] && m.slice(1).every(v=>/^(?:[01]\d|2[0-3]):[0-5]\d$/.test(v))) f.hours=m.slice(1)
        if (!f.hours) {f.planStage='hours';return '请填写北京时间起止时刻，例如“22:00 至 06:00”。结束时刻较早表示次日结束。'}
    }
    const m=f.planStage==='dates' && /^(\d{4}-\d{2}-\d{2})\s*(?:至|到|~|～)\s*(长期|\d{4}-\d{2}-\d{2})$/.exec(text)
    if (m && Number.isFinite(dateValue(m[1])) && (m[2]==='长期' || dateValue(m[2])>=dateValue(m[1]))) {
        const w={kind:f.frequency,firstDate:m[1],lastDate:m[2]==='长期'?'':m[2],startTime:f.hours[0]+':00',endTime:f.hours[1]+':00',weekdays:f.weekdays||[]}
        if (nextWindow(w,now)) {f.window=w;return ''}
    }
    f.planStage='dates'
    return '请填写包含可执行窗口的有效期，例如“2027-01-01 至 2027-01-31”；长期执行请写“开始日期 至 长期”。'
}
function nextWindow(w,now) {
    if (w.kind==='ONCE') return Date.parse(w.onceStart+'+08:00')>now?Date.parse(w.onceStart+'+08:00'):null
    const today=Math.floor((now+28800000)/dayMs)*dayMs-28800000
    for(let d=Math.max(today-dayMs,dateValue(w.firstDate)),i=0;i<9;i++,d+=dayMs) {
        if (w.lastDate && d>dateValue(w.lastDate)) break
        const date=new Date(d+28800000), weekday=date.getUTCDay()||7
        if (w.kind==='WEEKLY' && !w.weekdays.includes(weekday)) continue
        const day=date.toISOString().slice(0,10)
        const start=Date.parse(day+'T'+w.startTime+'+08:00'),end=Date.parse(day+'T'+w.endTime+'+08:00')+(w.endTime<w.startTime?dayMs:0)
        if (now<end) return start
    }
    return null
}
function sameSchedule(w,r) {
    if (!r || w.kind!==r.kind) return false
    if (w.kind==='ONCE') return w.onceStart===r.onceStart && w.onceEnd===r.onceEnd
    return w.firstDate===r.firstDate && (w.lastDate||'')===(r.lastDate||'') && w.startTime===r.startTime && w.endTime===r.endTime &&
        (w.kind!=='WEEKLY' || Array.isArray(r.weekdays) && [...r.weekdays].sort().join(',')===w.weekdays.join(','))
}
export async function createScenePlan(f,scene,text,api,check,reply,finish,now=Date.now()) {
    if (f.planStage==='submitting') return reply('正在核对刚提交的计划，请勿重复提交。')
    if (!isOn(scene.enabled)) return finish('该场景已停用，无法创建巡检计划。')
    if (!Number.isSafeInteger(Number(scene.revision)) || scene.revision==null) return finish('无法核对场景版本。')
    if (!f.taskName) {
        if (f.planStage!=='name') {f.planStage='name';return reply('请输入巡检任务的名称。')}
        if (!text || text.length>100 || /^(?:确认|取消)/.test(text)) return reply('请输入 1 至 100 字的任务名称。')
        f.taskName=text
    }
    if (!f.window && f.frequency && f.frequency!=='ONCE') {
        const prompt=recurringWindow(f,text,now)
        if (prompt) return reply(prompt)
    }
    if (!f.window) {
        if (f.planStage==='window') f.window=windowTimes(text,now)
        if (!f.window) {f.planStage='window';return reply('请给出未来的北京时间窗口，例如“2030-05-01 09:00 至 09:15”。跨日时请写明结束日期。')}
    }
    const next=nextWindow(f.window,now)
    if (next===null) return finish('计划开始时间已到，请重新选择未来窗口。')
    if (f.planStage!=='confirm') {
        f.planStage='confirm';f.planRevision=String(scene.revision);f.previewNext=next;f.previewActive=next<=now
        return reply('将为场景「'+scene.name+'」创建并启用巡检「'+f.taskName+'」。北京时间 '+scheduleText(f.window)+(f.window.firstDate?'，有效期 '+f.window.firstDate+' 至 '+(f.window.lastDate||'长期'):'')+(next<=now?'。当前窗口已开始，保存后可能立即调度':'')+
            '。届时将按场景配置申请 GPU 执行检测。回复“确认执行”保存，或回复“取消”。')
    }
    if (text!=='确认执行') return finish('未提交计划。')
    if (f.previewNext!==next || f.previewActive!==(next<=now)) return finish('执行窗口已变化，请重新核对计划。')
    if (f.planRevision!==String(scene.revision)) return finish('场景配置已变化，未提交计划，请重新核对。')
    f.planStage='submitting'
    check()
    let saved
    try {saved=await api.save('tasks',null,{name:f.taskName,sceneId:f.id,enabled:true,schedule:f.window})}
    catch(error) {check();throw Error('未能确认计划保存结果，请先查询任务配置，避免重复创建。'+(error?.response?.data?.msg || error?.message || ''))}
    check()
    if (!saved?.id) return finish('未取得新计划编号，请先查询任务配置，避免重复创建。')
    let row
    try {row=await api.get('tasks',saved.id)}
    catch {check();return finish('已收到任务编号 #'+saved.id+'，暂未回读配置，请先查询该任务。')}
    check()
    if (row?.id!==saved.id || row.scene_id!==f.id || row.name!==f.taskName || !isOn(row.enabled) ||
        !sameSchedule(f.window,row.schedule) || Number(row.next_start)!==next)
        return finish('未能核实新任务 #'+saved.id+' 的配置，请先查询原任务，避免重复创建。')
    return finish('已保存并回读巡检计划「'+row.name+'」 #'+row.id+'。下次计划时间（北京时间）为 '+formatTime(row.next_start)+'。')
}

const changeCommand=/^(?:请|麻烦)?(?:帮我)?(?:把|将|修改|调整)?巡检(?:计划|任务)(?:「([^」]+)」|“([^”]+)”|#([\w-]+))?(?:的)?(?:改期|改时间|执行时间|改到|改为)\s*(.*?)$/u
function parsePlanToggle(text) {
    const verbFirst=/^(?:请|麻烦)?(?:帮我)?(启用|停用|暂停|恢复)巡检计划(?:「([^」]+)」|“([^”]+)”|#([\w-]+))?[。！!]?$/u.exec(text)
    const objectFirst=!verbFirst && /^(?:请|麻烦)?(?:帮我)?(?:把|将)?巡检计划(?:「([^」]+)」|“([^”]+)”|#([\w-]+))(启用|停用|暂停|恢复)[。！!]?$/u.exec(text)
    if(verbFirst) return {toggle:['启用','恢复'].includes(verbFirst[1]),name:verbFirst[2]||verbFirst[3],id:verbFirst[4]}
    if(objectFirst) return {toggle:['启用','恢复'].includes(objectFirst[4]),name:objectFirst[1]||objectFirst[2],id:objectFirst[3]}
}
export const startsReschedule=text=>!!parsePlanToggle(text.trim()) || changeCommand.test(text.trim()) && /改期|改时间|改到|改为|修改|调整/.test(text.replace(/「[^」]*」|“[^”]*”/g,'')) && !/[？?]/.test(text)
const choiceSize=8
async function planChoices(f,api,ctx,check) {
    f.offered=f.candidates.slice(f.offset,f.offset+choiceSize)
    const scenes=new Map()
    if(ctx.allowed('/scene-governance')) {
        await Promise.all([...new Set(f.offered.map(row=>row.scene_id).filter(Boolean))].map(async id=>{
            check()
            const scene=await api.get('scenes',id).catch(()=>null)
            if(scene?.id===id && scene.name) scenes.set(id,scene.name)
        }))
    }
    check()
    f.labels=f.offered.map(row=>[scenes.get(row.scene_id),scheduleText(row.schedule),isOn(row.enabled)?'启用':'停用'].filter(Boolean).join(' · '))
    return ['有同名巡检计划，请按场景和执行时间选择，例如“第二个”。',
        ...f.offered.map((row,i)=>(i+1)+'. '+f.labels[i]+(f.labels.indexOf(f.labels[i])!==f.labels.lastIndexOf(f.labels[i])?'（任务尾号 '+String(row.id).slice(-4)+'）':'')),
        f.offset?'回复“上一页”返回。':'',f.offset+choiceSize<f.candidates.length?'回复“下一页”查看更多。':''].filter(Boolean).join('\n')
}
export function createReschedule(load) {
    let active
    return async(body,ctx)=>{
        const text=body.question.trim(),m=startsReschedule(text) && changeCommand.exec(text)
        const toggle=parsePlanToggle(text)
        if(toggle) active={...toggle,owner:ctx.identityCurrent,conversation:body.conversationId,expires:Date.now()+300000}
        else if (m) active={name:m[1]||m[2],id:m[3],supplied:m[4],owner:ctx.identityCurrent,conversation:body.conversationId,expires:Date.now()+300000}
        else if (!body.resume || active?.conversation!==body.conversationId) active=null
        const f=active
        if (!f) return null
        const reply=answer=>({data:{answer,tools:[],sources:['任务配置']}})
        const done=answer=>{if(active===f)active=null;return reply(answer)}
        const check=()=>{if(active!==f || !ctx.current() || !f.owner() || Date.now()>=f.expires || !ctx.allowed('/algorithm-task'))
            throw Error('任务或账号权限已变化，请重新查询巡检计划。')}
        try {
            check()
            if (/^(取消|算了)$/.test(text)) return done('已取消本次计划变更。')
            const api=await load()
            check()
            if (!f.id && !f.name) {
                if (m || toggle) return reply('请提供要修改的巡检计划名称。')
                if (/^#[\w-]+$/.test(text)) f.id=text.slice(1)
                else f.name=text
            }
            if (!f.id) {
                if (f.candidates) {
                    if(text==='下一页' || text==='上一页') {
                        f.offset=Math.min(Math.floor((f.candidates.length-1)/choiceSize)*choiceSize,Math.max(0,f.offset+(text==='下一页'?choiceSize:-choiceSize)))
                        return reply(await planChoices(f,api,ctx,check))
                    }
                    const ordinal=/^(?:选(?:择)?)?第?[0-9一二两三四五六七八]+(?:项|个)?[。！!]?$/u.test(text)?pageSelection(text.replace(/^选(?!择)/,'选择')):0
                    const match=ordinal?f.offered[ordinal-1]:f.candidates.find(r=>'#'+r.id===text || r.id===text)
                    if (!match) return reply('请回复本页的序号，例如“第二个”，或回复“取消”。')
                    f.id=match.id;f.selected=match;f.selectedLabel=f.labels[f.offered.indexOf(match)]
                } else {
                    const list=await api.list('tasks',{page:1,size:100,search:f.name})
                    check()
                    if (!Array.isArray(list?.records) || list.total==null || Number(list.total)!==list.records.length)
                        return done('搜索结果不完整，请用 #任务编号重新发起改期。')
                    const exact=list.records.filter(r=>r.name===f.name && r.id)
                    if (!exact.length) return done('当前账号没有查到这个名称的计划。')
                    if (exact.length>1) {f.candidates=exact;f.offset=0;return reply(await planChoices(f,api,ctx,check))}
                    f.id=exact[0].id
                }
            }
            const row=await api.get('tasks',f.id)
            check()
            if (row?.id!==f.id || !row.scene_id || !row.name || (f.name && f.name!==row.name) || !validFlag(row.enabled) ||
                row.revision==null || !Number.isSafeInteger(Number(row.revision))) return done('无法核对原任务，请重新查询。')
            if (f.selected && (f.selected.scene_id!==row.scene_id || Number(f.selected.revision)!==Number(row.revision))) return done('所选计划已变化，未提交计划变更，请重新查询。')
            if (!['ONCE','DAILY','WEEKLY'].includes(row.schedule?.kind)) return done('手工任务没有可修改的定时窗口。')
            if (f.rev!=null && (f.rev!==Number(row.revision) || f.scene!==row.scene_id || f.originalName!==row.name ||
                f.enabled!==isOn(row.enabled) || !sameSchedule(f.original,row.schedule))) return done('原任务配置已变化，未提交计划变更，请重新核对。')
            if (f.rev==null) {
                Object.assign(f,{rev:Number(row.revision),scene:row.scene_id,originalName:row.name,enabled:isOn(row.enabled),
                    original:row.schedule,frequency:row.schedule.kind})
            }
            if (typeof f.toggle==='boolean') {
                const verb=f.toggle?'启用':'停用', subject='巡检计划「'+row.name+'」'
                if(f.enabled===f.toggle) return done(subject+'已处于'+verb+'状态，无需修改。')
                if(!f.confirm) {
                    f.confirm=true
                    return reply('将'+verb+subject+'。'+(f.selectedLabel||scheduleText(row.schedule))+'。'+
                        (f.toggle?'进入执行窗口后可能立即调度。':'后续窗口将不再调度，已经开始的运行会继续。')+'回复“确认执行”或“取消”。')
                }
                if(text!=='确认执行') return reply('尚未提交。请回复“确认执行”或“取消”。')
                f.submitting=true
                await api.setPlanEnabled(f.id,f.toggle,f.rev)
                check()
                const saved=await api.get('tasks',f.id)
                check()
                if(saved?.id!==f.id || saved.scene_id!==f.scene || saved.name!==f.originalName || Number(saved.revision)!==f.rev+1 ||
                    !validFlag(saved.enabled) || isOn(saved.enabled)!==f.toggle || !sameSchedule(f.original,saved.schedule))
                    return done('已提交，但未核实计划状态，请先查询原计划。')
                return done(subject+'已'+verb+'。'+(f.toggle?'执行时间保持不变。':'已在运行的巡检不会被停止。'))
            }
            if (!f.window) {
                const input=f.supplied || text
                f.supplied=''
                if (f.frequency==='ONCE') {
                    f.window=windowTimes(input,Date.now())
                    if (!f.window) return reply('原计划「'+row.name+'」为 '+scheduleText(row.schedule)+'。请给出新的未来北京时间窗口，例如“2027-06-01 09:00 至 09:15”。')
                } else {
                    const clock=/^([01]\d:[0-5]\d|2[0-3]:[0-5]\d)\s*[至到~～—]\s*(?:次日)?([01]\d:[0-5]\d|2[0-3]:[0-5]\d)$/.exec(input)
                    if (!f.planStage && clock && clock[1]!==clock[2]) {
                        const old=f.original
                        f.window={kind:old.kind,firstDate:old.firstDate,lastDate:old.lastDate||'',
                            weekdays:old.weekdays||[],startTime:clock[1]+':00',endTime:clock[2]+':00'}
                    } else {
                        const prompt=recurringWindow(f,input,Date.now())
                        if (prompt) return reply(prompt)
                    }
                }
            }
            const now=Date.now(),next=nextWindow(f.window,now)
            if (next===null) return done('新窗口已过期，未提交改期。')
            if (!f.confirm) {
                f.confirm=true;f.previewNext=next;f.previewActive=next<=now
                const rule=w=>scheduleText(w)+(w.firstDate?'，有效期 '+w.firstDate+' 至 '+(w.lastDate||'长期'):'')
                return reply('将修改「'+row.name+'」的计划'+(f.selectedLabel?'（'+f.selectedLabel+'）':'')+'，均为北京时间。\n原规则：'+rule(f.original)+'\n新规则：'+rule(f.window)+
                    '。保持'+(f.enabled?'启用':'停用')+'。'+(f.enabled && next<=now?'新窗口已开始，可能立即调度。':'')+'回复“确认执行”或“取消”。')
            }
            if (text!=='确认执行' || f.previewNext!==next || f.previewActive!==(next<=now)) return done('未提交计划变更，请重新核对。')
            if (f.submitting) return reply('正在核对改期结果。')
            f.submitting=true
            const saved=await api.save('tasks',f.id,{name:row.name,sceneId:f.scene,revision:f.rev,enabled:f.enabled,schedule:f.window})
            check()
            if (saved?.id!==f.id) return done('无法核实改期回执，请先查询任务配置。')
            const fresh=await api.get('tasks',f.id)
            check()
            if (fresh?.id!==f.id || fresh.scene_id!==f.scene || fresh.name!==f.originalName || Number(fresh.revision)!==f.rev+1 ||
                !validFlag(fresh.enabled) || isOn(fresh.enabled)!==f.enabled || !sameSchedule(f.window,fresh.schedule) || Number(fresh.next_start)!==next)
                return done('未能核实保存后的窗口，请先查询任务配置。')
            return done('已回读「'+row.name+'」 #'+f.id+' 的新计划。'+(f.enabled?'下次计划时间（北京时间）为 '+formatTime(next)+'。':'计划仍为停用状态。'))
        } catch(error) {
            if(active===f) active=null
            if (f.submitting) throw Error('未能确认计划变更结果，请查询原任务后再操作。'+(error?.response?.data?.msg || error?.message || ''))
            throw error
        }
    }
}
