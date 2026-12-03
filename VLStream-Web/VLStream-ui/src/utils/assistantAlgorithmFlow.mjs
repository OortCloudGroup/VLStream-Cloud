import { algorithmRepositoryOptions } from './algorithmRepositoryOptions.mjs'

const types = {detect:'目标检测',segment:'实例分割',semanticSeg:'语义分割',classify:'图像分类',pose:'关键点检测',obb:'旋转目标检测'}
const reply = answer => ({data:{answer,tools:[],sources:['算法管理']}})
const idOf = value => (typeof value === 'string' || Number.isSafeInteger(value)) && /^\d+$/.test(String(value)) ? String(value) : ''
const unquote = value => String(value || '').trim().replace(/^[「“"]|[」”"]$/g,'')
const quoted = text => [...text.matchAll(/[「“"]([^」”"]+)[」”"]/g)].map(m=>m[1].trim())
const confirm = /^(确认(?:执行|删除|生成)?|确定执行)$/
const typesText = Object.values(types).join('、')
const typeFrom = text => Object.keys(types).find(k => k === text || types[k] === text.replace(/算法$/,''))

function parse(question) {
    let text=question.trim().replace(/^(?:请|麻烦)?(?:帮我|给我)?/,'').replace(/[。！？?]$/,'')
    const instruction=text.replace(/[「“"][^」”"]*[」”"]/g,'')
    if (/不要|无需|如何|为什么|能不能|怎么|需要什么/.test(instruction) ||
        /训练任务|模型下发/.test(instruction)) return null
    let library, category
    const inLibrary=/^在(?:算法库)?[「“"]([^」”"]+)[」”"](?:算法库)?(?:中|里)?\s*(?=新增|新建|添加|创建|生成|一键生成)/.exec(text)
    if (inLibrary) {library=inLibrary[1];text=text.slice(inLibrary[0].length)}
    const createType=/^(新增|新建|添加|创建)(一个)?(旋转目标检测|目标检测|实例分割|语义分割|图像分类|关键点检测)算法/.exec(text)
    if (createType) {category=typeFrom(createType[3]);text=createType[1]+'算法'+text.slice(createType[0].length)}
    const names=quoted(text)
    const change=/^(?:把|将)算法(?!分类|库|仓库)(.+?)(移到|移入|移至|移动到|改名为|重命名为|的描述(?:改为|更新为|修改为)|的类型(?:改为|修改为))(.+)$/.exec(text)
    if (change) {
        const action=change[2]
        const op=action.startsWith('移') ? 'move' : action.startsWith('的描述') ? 'description' : action.startsWith('的类型') ? 'category' : 'rename'
        return {op,target:unquote(change[1]),next:unquote(change[3].replace(/^算法库\s*/,''))}
    }
    const command=/^(新增|新建|添加|创建|删除|移除|查看|查询|移动|编辑|修改|更新|重命名|生成|一键生成)(?:一个|一条)?(?:本租户)?算法(?!分类|库|仓库)(.*)$/.exec(text)
    if (!command) return null
    const opByVerb={新增:'create',新建:'create',添加:'create',创建:'create',删除:'delete',移除:'delete',查看:'get',查询:'get',
        移动:'move',编辑:'edit',修改:'edit',更新:'edit',重命名:'rename',生成:'draft',一键生成:'draft'}
    const tail=command[2]
    const op=/^草稿/.test(tail) ? 'draft' : opByVerb[command[1]]
    const target=names[0] || tail.replace(/^(?:详情|草稿|名称为|名为)/,'').trim()
    if (op==='get' && ((!target && !tail) || !names.length && /^(?:有多少|有哪些|数量|总数|列表|个数|统计|训练|任务|模型)/.test(tail))) return null
    if(op==='create' || op==='draft') {
        library ||= /(?:放到|放入|保存到|所属库(?:是|为)?|所属算法库(?:是|为)?)(?:算法库)?[「“"]([^」”"]+)[」”"]/.exec(tail)?.[1]
        const statedType=/类型(?:是|为|用)?[：:\s]*(旋转目标检测|目标检测|实例分割|语义分割|图像分类|关键点检测)/.exec(instruction)?.[1]
        if(statedType) category=typeFrom(statedType)
    }
    return {op,target,next:names[1],library,category}
}
export const startsAlgorithmFlow = text => Boolean(parse(text))

function select(rows, value, offered=[]) {
    const ordinal = /^第(\d+)(?:项|个|条)?$/.exec(value || '')
    const key = ordinal ? offered[Number(ordinal[1])-1] : unquote(value).replace(/^#/,'')
    if (!key) return null
    const matches = rows.filter(row => idOf(row.id) === key || row.name === key || row.path === key)
    return matches.length===1 ? matches[0] : null
}

function catalogOptions(rows) {
    if (!Array.isArray(rows)) throw Error('未取得授权算法库目录。')
    const result=[]
    const visit=(nodes,parent)=>{ for(const node of nodes) {
        const path=parent ? parent+' / '+node.name : node.name
        if (!node.disabled && idOf(node.id)) result.push({id:node.id,name:node.name,path})
        visit(node.children,path)
    }}
    visit(algorithmRepositoryOptions(rows),'')
    return result
}

function listChoices(flow, rows, question) {
    const shown=rows.slice(0,20)
    flow.offered=shown.map(row=>idOf(row.id))
    return reply(question+'\n'+shown.map((row,i)=>(i+1)+'. '+(row.path || row.name)+' (#'+row.id+')').join('\n'))
}

async function matchingAlgorithms(api, name, check, options) {
    const matches=[]
    for(let page=1;;page++) {
        check()
        const result=(await api.getAlgorithmCatalogPage({keyword:name,current:page,size:64},options)).data
        check()
        if (!Array.isArray(result?.records) || !Number.isSafeInteger(Number(result.total))) throw Error('未取得算法目录。')
        matches.push(...result.records.filter(row=>row.name===name && idOf(row.id)))
        if (page*64>=Number(result.total)) return matches
        if (!result.records.length) throw Error('算法目录已发生变化，请重新查询。')
    }
}

function draftFile(result) {
    const mime=result?.imageMimeType
    if (!['image/jpeg','image/png','image/webp'].includes(mime) || !result.description?.trim() ||
        typeof result.imageBase64!=='string' || !result.imageBase64.length || result.imageBase64.length>4*Math.ceil(5*1024*1024/3))
        throw Error('草稿服务未返回完整的说明与封面。')
    const bytes=Uint8Array.from(atob(result.imageBase64),ch=>ch.charCodeAt(0))
    if (!bytes.length || bytes.length>5*1024*1024) throw Error('草稿封面大小无效。')
    return new File([bytes],'cover.'+mime.split('/')[1],{type:mime})
}

export function createAssistantAlgorithmFlow(loadApi) {
    let active
    return async (body,ctx)=>{
        const text=body.question.trim(), start=parse(text)
        if (start) active={...start,conversation:body.conversationId,stage:'target',expires:Date.now()+300000}
        else if (!body.resume || active?.conversation!==body.conversationId || active?.expires<Date.now()) active=null
        if (!active) return null
        const flow=active
        let op=flow.op
        const done=message=>{if(active===flow) active=null;return reply(message)}
        if (!ctx.allowed('/algorithm-management')) return done('当前账号没有算法管理权限。')
        if (/^(?:取消|取消本次操作|算了)$/.test(text)) return done('已取消本次算法办理。')
        const check=()=>{if(active!==flow || !ctx.current() || !ctx.allowed('/algorithm-management')) throw Error('当前身份或算法办理对象已变化。')}
        const api=await loadApi()
        const options={signal:ctx.signal,silentError:true}
        check()
        const setStage=(stage,question)=>{flow.stage=stage;return reply(question)}
        const currentInput=stage=>!start && flow.stage===stage ? text : ''
        try {
            const creating=op==='create' || op==='draft'
            let name=flow.target || currentInput('target')
            if (!name) return setStage('target',creating?'新算法的名称是什么？':'请给出算法的完整名称或 #ID。')
            name=unquote(name)
            let algorithm
            if (creating) {
                if (name.length<2 || name.length>50) {flow.target='';return setStage('target','请输入 2 至 50 个字符的算法名称。')}
                flow.target=name
            } else {
                let id=flow.objectId || (/^#\d+$/.test(name) ? name.slice(1) : '')
                if (!id) {
                    const found=await matchingAlgorithms(api,flow.lookupName || name,check,options)
                    if (!found.length) return done('当前可访问的目录中没有名为「'+name+'」的算法。')
                    const selected=found.length===1?found[0]:select(found,currentInput('choose'),flow.offered)
                    if (!selected) { flow.lookupName=name;flow.target=name;flow.stage='choose';return listChoices(flow,found,'有多个同名算法，请回复 #ID 或序号。') }
                    id=idOf(selected.id)
                }
                algorithm=(await api.getAlgorithmById(id)).data
                check()
                if (!algorithm || idOf(algorithm.id)!==id) return done('无法核对所选算法的详情。')
                flow.objectId=id;flow.target='#'+id
                const title='「'+algorithm.name+'」(#'+id+')'
                if (op==='get') return done(title+' · 算法库 #'+algorithm.repositoryId+' · '+(types[algorithm.category]||algorithm.category)+'\n'+(algorithm.description || '尚未填写描述。'))
                if (algorithm.catalogReadOnly || algorithm.catalogSeed) return done(title+' 是只读预置算法。')
                if (op==='edit') {
                    const fields={'名称':'rename','名字':'rename','描述':'description','算法类型':'category','类型':'category','所属库':'move','所属算法库':'move'}
                    const field=fields[currentInput('field')]
                    if (!field) return setStage('field','想修改'+title+'的哪一项？可选名称、描述、类型或所属库。')
                    flow.op=op=field
                }
                if (op==='delete') {
                    const target=[id,algorithm.repositoryId,algorithm.name,algorithm.updateTime].join('|')
                    if (flow.stamp!==target || !confirm.test(currentInput('confirm'))) {
                        flow.stamp=target;return setStage('confirm','将从算法库 #'+algorithm.repositoryId+' 删除'+title+'。请回复“确认删除”或“取消”。')
                    }
                    flow.stage='writing'
                    await api.deleteAlgorithm(id);check()
                    const remaining=await matchingAlgorithms(api,algorithm.name,check,options)
                    return done(remaining.some(r=>idOf(r.id)===id)?'删除已提交，目录仍显示原算法。':'已删除'+title+'，原算法已从目录移除。')
                }
            }
            let fields={}
            if (creating || op==='move') {
                const libraries=catalogOptions((await api.getAlgorithmCatalogCategories(options)).data)
                check()
                if (!libraries.length) return done('没有已启用且可选的算法库。')
                const selected=select(libraries,flow.library || (op==='move' && flow.next) || currentInput('library'),flow.offered)
                if (!selected) { flow.library='';flow.next='';flow.stage='library';return listChoices(flow,libraries,'请选择目标算法库，可回复名称、#ID 或序号。') }
                flow.library=idOf(selected.id);fields.repositoryId=flow.library
                if (creating) {
                    flow.category ||= typeFrom(currentInput('type'))
                    if (!flow.category) return setStage('type','这个算法属于哪种类型？可选'+typesText+'。')
                    fields={...fields,name:flow.target,category:flow.category,isSystem:'YES',inputFormat:'image',outputFormat:'json',gpuRequired:0}
                    if (op==='draft') {
                        if (!flow.cover) {
                            if (!confirm.test(currentInput('generate'))) return setStage('generate','将调用已配置的模型生成「'+flow.target+'」的说明和封面，服务可能计费。请回复“确认生成”或“取消”。')
                            flow.stage='generating'
                            const language=globalThis.document?.documentElement?.lang || 'zh-CN'
                            const result=(await api.generateAlgorithmDraft({name:flow.target,category:flow.category,description:'',language},ctx.signal)).data
                            check();flow.cover=draftFile(result);flow.description=result.description.trim()
                            return setStage('save','已生成草稿封面与说明：\n'+flow.description+'\n回复“保存草稿”可将其创建为算法，或回复“取消”。')
                        }
                        if (currentInput('save')!=='保存草稿') return setStage('save','请回复“保存草稿”或“取消”。')
                        fields.description=flow.description
                    }
                    const locate=async()=>(await matchingAlgorithms(api,flow.target,check,options)).filter(r=>String(r.repositoryId)===flow.library)
                    if ((await locate()).length) return done('目标算法库已有同名算法，未重复创建。')
                    flow.stage='writing'
                    await api.createAlgorithm(fields,flow.cover);check()
                    const rows=await locate()
                    if (rows.length!==1) return done('创建已提交，尚未在目标库核实唯一记录。请查询目录。')
                    const saved=(await api.getAlgorithmById(rows[0].id)).data
                    if (saved?.name!==fields.name || saved.category!==fields.category || String(saved.repositoryId)!==flow.library ||
                        (op==='draft' && (!saved.imageUrl || saved.description!==fields.description))) return done('创建已提交，尚未取得与请求一致的算法详情。')
                    return done('已创建「'+saved.name+'」(#'+saved.id+')，所属库「'+selected.name+'」，类型为'+types[saved.category]+'。')
                }
            } else {
                const field=op==='rename'?'name':op==='category'?'category':'description'
                const value=flow.next || currentInput('value')
                if(field==='category' && !typeFrom(value)) { flow.next='';return setStage('value','请指定算法类型，可选'+typesText+'。') }
                if (!value || (field==='name' && (value.length<2 || value.length>50))) {
                    flow.next=''
                    return setStage('value',field==='name'?'请给出 2 至 50 个字符的新名称。':'请输入算法的新描述。')
                }
                fields[field]=field==='category'?typeFrom(value):value
            }
            check();flow.stage='writing'
            await api.updateAlgorithm(flow.objectId,fields);check()
            const saved=(await api.getAlgorithmById(flow.objectId)).data
            if(idOf(saved?.id)!==flow.objectId || !Object.entries(fields).every(([k,v])=>String(saved[k])===String(v))) return done('修改已提交，尚未取得与请求一致的算法详情。')
            return done('已更新「'+saved.name+'」(#'+saved.id+')，所属算法库 #'+saved.repositoryId+'。'+(fields.description?'\n'+saved.description:''))
        } catch(error) {
            if(active===flow) active=null
            if(flow.stage==='writing') throw Error('请先查询原算法的最新记录，再决定是否重试。'+(error?.response?.data?.msg||error?.message||''))
            throw error
        }
    }
}
