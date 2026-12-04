import { annotationTaskMenu } from './assistantReplyPresentation.mjs'
import { pageSelection } from './assistantShareDecisions.mjs'
const request = /^(?:请)?(?:帮我)?(?:查看|查询|列出|打开)\s*(大模型标注|智能标注|主动学习|指定模型标注)(?:任务)?\s*(?:[#＃]?\s*([1-9]\d{0,18}))?\s*(?:的)?(?:(?:待审核?|待确认)(?:候选|预测)(?:列表|结果|图片)?|(待抽检)(?:候选|图片|列表)?)[。？?]?$/u
const byId = /^(?:查看|打开|预览)?\s*(?:(?:候选(?:编号|号|ID)\s*[:：#＃]?|(?:候选\s*)?[#＃])\s*([1-9]\d{0,18})|([1-9]\d{2,18}))(?:的?(?:原图|标注|原图与标注))?[。]?$/u
const byOrder = /^(?:查看|打开|预览)?\s*(?:候选\s*)?第?\s*(\d{1,2}|[一二两三四五六七八九十]{1,3})\s*(?:个|张|条)?(?:候选|原图|图片)?(?:的原图)?[。]?$/u
const next = /^(?:查看)?(?:下一页|上一页)[。]?$/u
const subject = '(?:这(?:一)?张|这幅|本张|本图|当前这张|当前这幅|当前候选|刚才那张)(?:图片|图像|图|候选)?(?:的?(?:预标注|标注|预测结果|标注结果))?'
function decisionPhrase(verb) {
    return new RegExp('^(?:请|麻烦)?(?:帮我)?(?:' + verb + subject + '|(?:把|将)?' + subject + '(?:先|直接)?' + verb + ')(?:吧|了)?[。！!]?$','u')
}
const acceptThis = decisionPhrase('(?:确认|采纳|接受|通过|保存)')
const skipThis = decisionPhrase('跳过')
const relabel = /^(?:请)?(?:把|将)?第\s*(\d{1,3}|[一二两三四五六七八九十]{1,3})\s*(?:个目标|个框|号目标|个检测框)(?:的(?:类别|标签))?\s*(?:改成|改为|修改为)\s*[「“"]?([^「」“”"\n]{1,80}?)[」”"]?[。！!]?$/u
const saveLabel = /^确认保存类别修改[。！!]?$/u
const cancelLabel = /^(?:取消|放弃)(?:这次)?类别修改[。！!]?$/u
const movePreview='预览检测框平移'
const saveMove=/^确认保存位置修改[。！!]?$/u
const cancelMove=/^(?:取消|放弃)(?:这次)?位置修改[。！!]?$/u
export const isPredictionDecision = question => question.trim()===movePreview || [acceptThis,skipThis,relabel,saveLabel,cancelLabel,saveMove,cancelMove].some(p=>p.test(question.trim()))
export const chooseViewedCandidate = '请先列出待审候选并打开一张原图，再确认这张的标注或跳过这张。'
const paths = {llm:'/llm-smart-annotation', compute:'/smart-annotation'}
const kinds = ['image_classification','object_detection','instance_segmentation','semantic_segmentation']
const key = value => (typeof value === 'string' || Number.isSafeInteger(value)) && /^[1-9]\d{0,18}$/.test(String(value)) ? String(value) : ''
const pending = 'PENDING'
const noSnapshot = '候选列表已失效，请重新查看该任务的待审候选。'
export const startsPredictionList = question => request.test(question.trim())
export const continuesPredictionList = question => isPredictionDecision(question) || [byOrder,byId,next].some(pattern => pattern.test(question.trim()))
export const predictionMenu = question => paths[question.includes('大模型') ? 'llm' : 'compute']
function ordinal(value) {
    if (/^\d+$/.test(value)) return Number(value)
    const digits = '零一二三四五六七八九'
    value = value.replace('两','二')
    if (!value.includes('十')) return digits.indexOf(value)
    const [tens, units] = value.split('十')
    return (tens ? digits.indexOf(tens) : 1) * 10 + (units ? digits.indexOf(units) : 0)
}
function reviewLabel(row) {
    if (row.candidate.llmReviewKind === 'SPOT_CHECK') return '高分抽检，需人工复核'
    if (row.candidate.llmReviewKind === 'PILOT') return '试标样本'
    if (row.predictionQuality?.manualReview || row.predictionQuality?.classConflict || row.candidate.reviewError) return '需逐图复核'
    if (row.candidate.hardExample === true) return '难例，待审核'
    return '待审核'
}
const reply = (answer, extra = {}) => ({data:{answer, tools:[], sources:['VLS 智能标注'], predictionList:true, ...extra}})

export function createPredictionReview(loadApi, onExpire = () => {}) {
    let snapshot, timer, generation = 0
    function clear() { clearTimeout(timer); snapshot = undefined }
    function ensure(s, live, allowed, signal) {
        if (!allowed(s.path)) throw Error('当前账号无权查看此类标注任务。')
        if (s !== snapshot || s.expires <= Date.now() || !live() || !s.identityCurrent() || signal?.aborted) throw Error(noSnapshot)
    }
    async function task(api, s, check, signal) {
        const detail = await api.getSmartTask(s.taskId, signal)
        check()
        const t = detail?.task, r = detail?.round
        if (key(t?.id) !== s.taskId || !s.modes.includes(t?.mode) || !key(r?.id) ||
            (r.taskId != null && key(r.taskId) !== s.taskId) || (s.roundId && key(r.id) !== s.roundId))
            throw Error('任务、标注方式或轮次已变化，请重新查看待审候选。')
        return detail
    }
    function validCandidate(s, c) {
        return key(c?.id) && key(c.taskId) === s.taskId && key(c.roundId) === s.roundId && key(c.imageId) && c.reviewState === pending && (!s.reviewKind || c.llmReviewKind === s.reviewKind)
    }
    async function run(body, ctx) {
        const text = body.question.trim(), start = request.exec(text)
        if (start) {
            if (snapshot) onExpire()
            clear()
            const mode = start[1]
            if (start[3] && mode !== '大模型标注') return reply('仅大模型标注任务有待抽检图片。')
            snapshot = {generation:++generation,identityCurrent:ctx.identityCurrent,conversation:body.conversationId, taskId:start[2], reviewKind:start[3] ? 'SPOT_CHECK' : undefined, page:1, rows:[], path:predictionMenu(text),
                modes: mode === '大模型标注' ? ['llm'] : mode === '主动学习' ? ['active'] : mode === '指定模型标注' ? ['model'] : ['active','model'],
                expires:Date.now() + 300000 }
            timer = setTimeout(() => { clear(); onExpire() }, 300000)
            timer.unref?.()
        }
        const s = snapshot
        if (!s || s.conversation !== body.conversationId || (!start && !body.resume)) return reply(noSnapshot)
        const check = () => ensure(s,ctx.current,ctx.allowed,ctx.signal)
        check()
        if (isPredictionDecision(text)) {
            if (!s.viewed) return reply(chooseViewedCandidate)
            const v=s.viewed, edit=relabel.exec(text)
            if (cancelMove.test(text)) { delete v.movedBoxes; return reply('已放弃位置修改，没有保存标注。') }
            if (saveMove.test(text)) {
                if (!v.movedBoxes) return reply('当前没有待保存的位置修改。')
                return reply(await review(v.target,{skip:false,boxes:v.movedBoxes,verifyLabels:true},ctx))
            }
            if (text===movePreview) {
                delete v.movedBoxes
                if (v.edited) return reply('请先确认保存或取消当前类别修改。')
                if (v.readOnlyReason) return reply(v.readOnlyReason)
                if (v.kind!=='object_detection') return reply('当前图片不是物体检测标注，没有可平移的检测框。')
                const {index,dx,dy}=body.boxMove || {}
                if (![index,dx,dy].every(Number.isSafeInteger) || index<1 || (!dx && !dy)) return reply('请说明目标序号、移动方向和像素数。')
                const boxes=JSON.parse(v.original), box=boxes[index-1]
                if (!box) return reply('没有找到这个目标，请按原图上显示的目标序号选择。')
                const {x,y,width,height}=box
                if (![x,y,width,height].every(Number.isFinite) || width<=0 || height<=0 || Number(box.rotation||0)!==0)
                    return reply('这个框需要在原图编辑器中调整。')
                if (x+dx<0 || y+dy<0 || x+dx+width>v.width || y+dy+height>v.height)
                    return reply('移动后检测框会超出原图，请缩小移动距离。没有保存。')
                if (boxes.some(b=>!v.labels.some(l=>key(l.id) && key(l.id)===key(b.labelId)))) return reply('请先在原图中补齐未匹配的类别。')
                box.x=x+dx; box.y=y+dy; v.movedBoxes=boxes
                return reply('第 '+index+' 个框的左上角将从 ('+x+', '+y+') 移到 ('+box.x+', '+box.y+')，宽高和类别保持不变。回复“确认保存位置修改”保存整张图的正式标注，或回复“取消位置修改”。')
            }
            if (v.movedBoxes) return reply('有尚未保存的位置修改，请回复“确认保存位置修改”或“取消位置修改”。')
            if (cancelLabel.test(text)) { delete v.edited; return reply('已放弃类别修改，没有保存标注。') }
            if (edit) {
                delete v.edited
                if (v.readOnlyReason) return reply(v.readOnlyReason)
                if (v.kind!=='object_detection') return reply('按目标序号修改类别仅适用于物体检测，请在原图编辑器修改当前标注。')
                const boxes=JSON.parse(v.original), index=ordinal(edit[1])-1, box=boxes[index]
                if (!box) return reply('没有找到这个目标，请按原图上显示的目标序号选择。')
                const matches=v.labels.filter(l=>l.name===edit[2].trim())
                if (matches.length!==1 || !key(matches[0].id)) return reply('请选择唯一的已有类别。当前图片可用类别有：'+v.labels.map(l=>l.name).join('、')+'。')
                const before=v.labels.find(l=>key(l.id)===key(box.labelId))?.name || box.className || '未分类'
                if (key(box.labelId)===key(matches[0].id)) return reply('这个目标已经是「'+before+'」，没有改动。')
                box.labelId=key(matches[0].id)
                if (boxes.some(b=>!v.labels.some(l=>key(l.id) && key(l.id)===key(b.labelId)))) return reply('还有未匹配类别的目标，请在原图中补齐后保存。')
                v.edited=boxes
                return reply('拟将第 '+(index+1)+' 个目标从「'+before+'」改为「'+matches[0].name+'」，其余目标和位置保持不变。回复“确认保存类别修改”将这张图保存为正式标注，或回复“取消类别修改”。')
            }
            if (saveLabel.test(text)) {
                if (!v.edited) return reply('当前没有待保存的类别修改。')
                return reply(await review(v.target,{skip:false,boxes:v.edited,verifyLabels:true},ctx))
            }
            if (v.edited) return reply('有尚未保存的类别修改，请回复“确认保存类别修改”或“取消类别修改”。')
            return reply(await review(s.viewed.target, {skip:skipThis.test(text)}, ctx))
        }
        let openTask = Boolean(start)
        if (start && body.namedPredictionTask) {
            const needle=body.namedPredictionTask
            const api=await loadApi()
            const matches=[]
            for (const [mode,path] of Object.entries(paths)) {
                if (!ctx.allowed(path)) continue
                const seen=new Set()
                let total
                for (let page=1; ;page++) {
                    check()
                    const result=await api.listSmartTasks({page,mode,taskName:needle},ctx.signal)
                    check()
                    const count=Number(result?.total)
                    const rows=result?.records
                    if (!Array.isArray(rows) || !Number.isSafeInteger(count) || count<0 || (total!==undefined && count!==total))
                        throw Error('任务目录已变化，请重新查找。')
                    total=count
                    if (total>400) return reply('匹配的标注任务过多，请提供更完整的任务名称。')
                    for (const t of rows) {
                        const id=key(t.id)
                        if (!id || seen.has(id) || !(mode==='llm'?t.mode==='llm':['active','model'].includes(t.mode)))
                            throw Error('任务目录已变化，请重新查找。')
                        seen.add(id)
                        if (t.taskName?.includes(needle)) matches.push(t)
                    }
                    if (seen.size===total) break
                    if (!rows.length || seen.size>total) throw Error('任务目录已变化，请重新查找。')
                }
            }
            const exact=matches.filter(t=>t.taskName===needle)
            const choices=exact.length?exact:matches
            if (!choices.length) return reply('当前账号可见的标注任务里，没有找到名称含「'+needle+'」的任务。请核对名称。')
            if (choices.length>20) return reply('有多个任务名称相近，请提供更完整的任务名称。')
            if (choices.length>1) {
                s.taskMenu={page:1,more:false,rows:choices}
                return annotationTaskMenu(reply,s.taskMenu,'匹配到多个标注任务，请按序号选择。')
            }
            const t=choices[0]
            s.taskId=key(t.id); s.modes=[t.mode]; s.path=t.mode==='llm'?paths.llm:paths.compute
            check()
        }
        if (!s.taskId) {
            if (start || next.test(text)) {
                const page = start ? 1 : s.page + (text.includes('下一页') ? 1 : -1)
                if (page < 1 || (!start && page > s.page && s.page * 20 >= s.total))
                    return reply('当前已是' + (page < 1 ? '第一页。' : '最后一页。'))
                const api = await loadApi()
                check()
                const result = await api.listSmartTasks({page,mode:s.path === paths.llm ? 'llm' : 'compute'},ctx.signal)
                check()
                if (!Array.isArray(result?.records) || !Number.isSafeInteger(Number(result.total)) || Number(result.total) < result.records.length)
                    throw Error('未取得有效的标注任务列表。')
                const tasks = result.records.filter(t => s.modes.includes(t.mode) && key(t.id))
                s.page = page; s.total = Number(result.total)
                s.taskMenu = {page,more:page*20<s.total,rows:tasks}
                return annotationTaskMenu(reply,s.taskMenu)
            }
            const menu=s.taskMenu
            if (!menu) return reply(noSnapshot)
            const pos=pageSelection(text.replace(/^选(?!择)/,'').replace(/(?:条|个任务)$/,'个'))
            const matches=menu.rows.filter(t=>t.taskName===text)
            const row=pos ? menu.rows[pos-1] : matches.length===1 ? matches[0] :
                menu.rows.find(t=>key(t.id)===text.replace(/^[#＃]/,''))
            if (!row) return annotationTaskMenu(reply,menu,matches.length>1?'有同名任务，请按列表序号选择。':'请选择当前页列出的任务。')
            s.taskId = key(row.id); s.page = 1; s.rows = []; s.taskMenu = undefined
            s.path=row.mode==='llm'?paths.llm:paths.compute; s.modes=[row.mode]
            openTask = true
        }
        const idMatch = !openTask && byId.exec(text)
        const numberMatch = !openTask && byOrder.exec(text)
        if (idMatch || numberMatch) {
            s.viewed = undefined
            s.selected = undefined
            const row = idMatch ? s.rows.find(item => item.id === (idMatch[1] || idMatch[2])) : s.rows[ordinal(numberMatch[1])-1]
            if (!row) return reply('请使用当前页列出的候选号或序号。')
            s.selected = row.id
            s.selectionVersion = (s.selectionVersion || 0) + 1
            return reply(row.name + ' · ' + row.label, {predictionPreview:{generation:s.generation,selectionVersion:s.selectionVersion,task:s.taskId,round:s.roundId,id:row.id,
                image:row.image,conversation:s.conversation,expires:s.expires,path:s.path}})
        }
        if (!openTask && !next.test(text)) return s.viewed && /标注|候选|这张|本图|(?:确认|接受|采纳|跳过|同意|好了|没问题|好的|可以|^好$)/u.test(text)
            ? reply('请明确说“确认这张的标注”或“跳过这张”，也可以选择其他候选。') : null
        let page = s.page
        if (!openTask) {
            page += text.includes('下一页') ? 1 : -1
            if (page < 1 || (page > s.page && s.page * 20 >= s.total)) return reply('当前已是' + (page < 1 ? '第一页。' : '最后一页。'))
        }
        s.selected = undefined
        s.viewed = undefined
        const api = await loadApi()
        check()
        const detail = await task(api,s,check,ctx.signal)
        s.roundId = key(detail.round.id)
        const data = await api.smartPredictions(s.taskId,{state:pending,page,...(s.reviewKind ? {reviewKind:s.reviewKind} : {})},ctx.signal)
        check()
        if (!Array.isArray(data?.records) || !Number.isSafeInteger(Number(data.total)) || Number(data.total) < data.records.length)
            throw Error('未取得有效的待审候选清单。')
        const rows = data.records.map(row => {
            const c = row.candidate
            if (!validCandidate(s,c)) throw Error('候选归属或状态已变化，请重新查看该任务的待审候选。')
            return {id:key(c.id),image:key(c.imageId),name:String(row.imageName || '原图'),label:reviewLabel(row)}
        })
        if (new Set(rows.map(r=>r.id)).size !== rows.length) throw Error('候选号重复，请刷新原任务。')
        await task(api,s,check,ctx.signal)
        s.page = page; s.total = Number(data.total); s.rows = rows
        const lines = rows.map((row,index) => (index+1) + '. ' + row.name + ' · ' + row.label)
        return reply('当前任务共有 ' + s.total + (s.reviewKind ? ' 张待抽检图片。' : ' 个待审候选。') + (lines.length
            ? '\n第 ' + page + ' 页\n' + lines.join('\n') + '\n回复“查看第一个候选”查看原图及标注。' +
                (s.total > 20 ? '可回复“上一页”或“下一页”。' : '') : ''))
    }
    async function preview(target, { current, allowed, signal }) {
        const s = snapshot
        if (!s || target.selectionVersion !== s.selectionVersion || target.id !== s.selected || target.generation !== s.generation || target.conversation !== s.conversation || target.task !== s.taskId || target.round !== s.roundId ||
            target.expires !== s.expires || !s.rows.some(r=>r.id===target.id && r.image===target.image)) throw Error(noSnapshot)
        s.viewed = undefined
        const check = () => {
            ensure(s,current,allowed,signal)
            if (target.id !== s.selected || target.selectionVersion !== s.selectionVersion) throw Error(noSnapshot)
        }
        check()
        const api = await loadApi()
        check()
        await task(api,s,check,signal)
        const before = await api.getSmartPrediction(s.taskId,target.id,signal)
        check()
        if (!validCandidate(s,before?.candidate) || key(before.candidate.id) !== target.id || key(before.candidate.imageId) !== target.image)
            throw Error('该候选已处理或归属已变化，请重新查看待审候选。')
        const blob = await api.fetchSmartPredictionImage(s.taskId,target.id,signal)
        check()
        const item = await api.getSmartPrediction(s.taskId,target.id,signal)
        check()
        if (!validCandidate(s,item?.candidate) || key(item.candidate.id) !== target.id || key(item.candidate.imageId) !== target.image)
            throw Error('该候选已处理或归属已变化，请重新查看待审候选。')
        if (item.reviewRevision !== before.reviewRevision) throw Error('图片或候选在打开期间已变化，请重新查看。')
        const boxes = JSON.parse(item.candidate.boxesJson || 'null')
        if (!Array.isArray(boxes) || !boxes.every(box => box && typeof box === 'object') ||
            !(item.width > 0 && item.height > 0) || !kinds.includes(item.annotationType)) throw Error('原任务未返回可显示的标注或图片尺寸。')
        const detail = await task(api,s,check,signal)
        if (detail.task.annotationType !== item.annotationType) throw Error('标注类型已变化，请重新查看待审候选。')
        const readOnlyReason = detail.task.taskState === 'PILOT_REVIEW' ? '这是试标预览，不会写入正式标注。请先核对预测结果，再决定是否继续处理剩余图片。' : detail.task.taskState !== 'REVIEW' ? '当前任务阶段仅支持预览。'
            : !/^[0-9a-f]{64}$/i.test(item.reviewRevision || '') ? '当前服务仅支持在助手中预览，请前往原任务审核。' : ''
        function markViewed(acceptHint = '') {
            check()
            s.viewed = {target, revision:item.reviewRevision, original:item.candidate.boxesJson, kind:item.annotationType,
                labels:(detail.labels || []).map(({id,name})=>({id,name})), width:item.width,height:item.height, readOnlyReason, acceptHint}
        }
        return {item, blob, labels:detail.labels || [], llm:detail.task.mode === 'llm', review:reviewLabel(item), readOnlyReason, markViewed}
    }
    async function review(target, decision, {current, allowed, signal}) {
        const s = snapshot, viewed = s?.viewed
        if (!viewed || viewed.target.id !== target.id || viewed.target.selectionVersion !== target.selectionVersion || viewed.target.generation !== target.generation ||
            viewed.target.task !== target.task || viewed.target.round !== target.round || viewed.target.image !== target.image ||
            viewed.target.conversation !== target.conversation || target.id !== s.selected) throw Error(chooseViewedCandidate)
        const check = () => ensure(s, current, allowed, signal)
        check()
        if (viewed.readOnlyReason) throw Error(viewed.readOnlyReason)
        if (viewed.busy || viewed.submitted) throw Error('这张候选已有提交，请重新查询原任务核对结果。')
        if (typeof decision?.skip !== 'boolean') throw Error('请选择采纳或跳过当前候选。')
        if (!decision.skip && decision.boxes === undefined && viewed.acceptHint) throw Error(viewed.acceptHint)
        const boxes = decision.skip ? [] : decision.boxes ?? JSON.parse(viewed.original)
        if (!Array.isArray(boxes) || (!decision.skip && !boxes.length)) throw Error('请先在原图上补充标注，或明确选择跳过这张。')
        viewed.busy = true
        try {
            const api = await loadApi()
            check()
            const detail = await task(api, s, check, signal)
            if (detail.task.taskState !== 'REVIEW') throw Error('当前任务阶段只允许查看。请重新查询原任务。')
            const fresh = await api.getSmartPrediction(s.taskId, target.id, signal)
            check()
            if (s.viewed !== viewed || !validCandidate(s,fresh?.candidate) || key(fresh.candidate.id) !== target.id ||
                key(fresh.candidate.imageId) !== target.image || fresh.reviewRevision !== viewed.revision)
                throw Error('候选或标注已变化，请重新打开原图复核。')
            viewed.submitted = true
            try {
                const receipt = await api.reviewSmartPrediction(s.taskId, target.id, {skip:decision.skip, boxes, expectedRevision:viewed.revision})
                if (receipt !== true) throw Error('原服务未返回成功回执。')
            } catch (error) {
                check()
                throw Error('本次提交未获确认，请重新查询该候选。' + (error?.response?.data?.msg || error.message || ''))
            }
            check()
            let saved
            try {
                saved = await api.getSmartPrediction(s.taskId, target.id, signal)
            } catch {
                check()
                throw Error('原服务已受理，当前无法回读候选。请重新查询该候选核对结果。')
            }
            check()
            const expected = decision.skip ? 'SKIPPED' : 'ACCEPTED'
            const result = saved?.candidate
            if (key(result?.taskId) !== s.taskId || key(result?.roundId) !== s.roundId || key(result?.id) !== target.id ||
                key(result.imageId) !== target.image || result.reviewState !== expected) throw Error('原服务回读结果与本次决定不一致，请重新查询该候选。')
            if (decision.verifyLabels) {
                let savedBoxes
                try { savedBoxes=JSON.parse(result.boxesJson) } catch { /* Receipt without comparable geometry. */ }
                if (!Array.isArray(savedBoxes) || savedBoxes.length!==boxes.length || boxes.some((b,i)=>
                    key(b.labelId)!==key(savedBoxes[i]?.labelId) || ['x','y','width','height'].some(k=>b[k]!==savedBoxes[i]?.[k])))
                    throw Error('原服务已受理，回读的类别或检测框与预览不一致，请核对原图，不要重复保存。')
            }
            s.viewed = undefined
            s.selected = undefined
            if (decision.verifyLabels) return '已保存这张图的正式标注，已核对每个目标的类别和位置。'
            return decision.skip ? '已核实这张图片已跳过，未采纳本次预测。' : '已核实这张图片的正式标注已保存。'
        } finally {
            viewed.busy = false
        }
    }
    return {run,preview,review,clear}
}
