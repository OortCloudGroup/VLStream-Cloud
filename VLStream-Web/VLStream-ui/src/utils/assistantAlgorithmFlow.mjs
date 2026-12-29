import { algorithmRepositoryOptions } from './algorithmRepositoryOptions.mjs'

import { MODALITY_GROUPS, getDefaultFormats, isAudioAlgorithm } from './algorithmTaxonomy.mjs'
const types = Object.fromEntries(MODALITY_GROUPS.flatMap(group => group.items.map(item => [item.value, item.shortLabel])))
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
    const toggle=/^(开启|启用|关闭|停用)(它|这个算法|该算法|算法)(.*?)的?自动复核$/.exec(text)
    if (toggle && !/[?？]|如果|然后|同时|是否|不要/.test(instruction) && !/[?？]\s*$/.test(question))
        return {op:'reviewToggle',target:unquote(toggle[3]),enabled:/开启|启用/.test(toggle[1]),refersBack:toggle[2]!=='算法'}
    const review=/^(?:查一下|查看|查询|看看)?(?:这个|该)?算法\s*(.*?)\s*(?:的)?(?:自动复核配置|视觉复核配置|大模型复核配置|开了自动复核吗|是否开启自动复核|自动复核用的是哪个模型|复核用的是哪个模型)$/.exec(text)
    if (review) return {op:'reviewConfig',target:unquote(review[1])}
    if (/^(?:它|这个算法)(?:开了自动复核吗|复核用的是哪个模型)$/.test(text)) return {op:'reviewConfig'}
    if (/不要|无需|如何|为什么|能不能|怎么|需要什么/.test(instruction) ||
        /训练任务|模型下发/.test(instruction)) return null
    if (/封面/.test(instruction) && /算法/.test(instruction)) {
        const verb='(删除|移除|清除|清空|去掉|更换|替换|设置|上传|修改|更新)'
        const direct=new RegExp('^'+verb+'算法(.*?)的封面$').exec(text) ||
            new RegExp('^'+verb+'算法封面(?:[：:]?(.+))?$').exec(text)
        const inverted=new RegExp('^(?:把|将)算法(.*?)的封面'+verb+'$').exec(text)
        if (direct || inverted) {
            const action=direct ? direct[1] : inverted[2]
            return {op:/删除|移除|清除|清空|去掉/.test(action)?'clearCover':'replaceCover',target:unquote(direct ? direct[2] : inverted[1])}
        }
        // Never interpret an unrecognized cover instruction as deletion of the whole algorithm.
        if (/删除|移除|清除|更换|替换|上传/.test(instruction)) return {op:'coverHelp'}
    }
    let library, category
    const inLibrary=/^在(?:算法库)?[「“"]([^」”"]+)[」”"](?:算法库)?(?:中|里)?\s*(?=新增|新建|添加|创建|生成|一键生成)/.exec(text)
    if (inLibrary) {library=inLibrary[1];text=text.slice(inLibrary[0].length)}
    const createType=/^(新增|新建|添加|创建)(一个)?(旋转目标检测|目标检测|实例分割|语义分割|图像分类|关键点检测|语音识别|语音合成|声音分类|声纹识别|语音唤醒|语音翻译)算法/.exec(text)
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
    if (op==='delete' && names.length && !/^\s*[「“"][^」”"]+[」”"]\s*$/.test(tail)) return {op:'deleteHelp'}
    const target=names[0] || tail.replace(/^(?:详情|草稿|名称为|名为)/,'').trim()
    if (op==='get' && ((!target && !tail) || !names.length && /^(?:有多少|有哪些|数量|总数|列表|个数|统计|训练|任务|模型)/.test(tail))) return null
    if(op==='create' || op==='draft') {
        library ||= /(?:放到|放入|保存到|所属库(?:是|为)?|所属算法库(?:是|为)?)(?:算法库)?[「“"]([^」”"]+)[」”"]/.exec(tail)?.[1]
        const statedType=/类型(?:是|为|用)?[：:\s]*(旋转目标检测|目标检测|实例分割|语义分割|图像分类|关键点检测|语音识别|语音合成|声音分类|声纹识别|语音唤醒|语音翻译)/.exec(instruction)?.[1]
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
        if (op==='coverHelp') return done('请说明要更换还是清除封面，并给出算法名称，例如“更换算法「夜巡」的封面”。没有修改算法。')
        if (op==='deleteHelp') return done('这条指令还包含算法以外的内容。请单独说明要移除的对象。没有删除算法。')
        const check=()=>{if(active!==flow || !ctx.current() || !ctx.allowed('/algorithm-management')) throw Error('当前身份或算法办理对象已变化。')}
        const api=await loadApi()
        const options={signal:ctx.signal,silentError:true}
        check()
        const setStage=(stage,question)=>{flow.stage=stage;return reply(question)}
        const currentInput=stage=>!start && flow.stage===stage ? text : ''
        try {
            const creating=op==='create' || op==='draft'
            const ref=start && (flow.refersBack || op==='reviewConfig' && /^(?:它|这个算法|该算法)/.test(text)) && ctx.lastAlgorithmId?.()
            let name=flow.target || currentInput('target') || (ref ? '#'+ref : '')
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
                    const choosing=flow.stage==='choose'
                    const selected=!choosing && found.length===1?found[0]:select(found,currentInput('choose'),flow.offered)
                    if (!selected) {
                        const libraries=catalogOptions((await api.getAlgorithmCatalogCategories(options)).data)
                        check()
                        const paths=new Map(libraries.map(library=>[idOf(library.id),library.path]))
                        const choices=found.map(row=>({...row,path:row.name+' · '+(paths.get(idOf(row.repositoryId)) ||
                            (idOf(row.repositoryId)?'算法库 #'+row.repositoryId:'所属库未知'))}))
                        flow.lookupName=name;flow.target=name;flow.stage='choose'
                        return listChoices(flow,choices,found.length===1?'当前可选算法已变化，请重新选择 #ID 或序号。':'有多个同名算法，请回复 #ID 或序号。')
                    }
                    id=idOf(selected.id)
                }
                algorithm=(await api.getAlgorithmById(id)).data
                check()
                if (!algorithm || idOf(algorithm.id)!==id) return done('无法核对所选算法的详情。')
                flow.objectId=id;flow.target='#'+id
                const title='「'+algorithm.name+'」(#'+id+')'
                const described=message=>{const response=done(message);response.data.algorithmRef=id;return response}
                if (op==='get') return described(title+' · 算法库 #'+algorithm.repositoryId+' · '+(types[algorithm.category]||algorithm.category)+'\n'+(algorithm.description || '尚未填写描述。'))
                if (op==='reviewConfig' || op==='reviewToggle') {
                    if (isAudioAlgorithm(algorithm)) return done('音频算法不支持视觉复核。')
                    if (op==='reviewToggle' && (algorithm.catalogReadOnly || algorithm.catalogSeed)) return done(title+' 是只读算法，不能修改复核设置。')
                    const [cfg,providers]=await Promise.all([api.getAlgorithmLlmReviewConfig(id),api.getLlmProviders()])
                    check()
                    const c=cfg?.data
                    if (idOf(c?.algorithmId)!==id || typeof c.enabled!=='boolean' || !Array.isArray(providers?.data))
                        return done('未能核对当前算法的复核配置。')
                    const provider=providers.data.find(p=>p.id != null && String(p.id)===String(c.providerId))
                    const usable=provider?.enabled && provider.apiKeyConfigured && (!provider.systemProvider || provider.authorized)
                    if (op==='reviewToggle') {
                        const action=flow.enabled?'开启':'关闭'
                        if (c.enabled===flow.enabled) return described(title+' 的算法级自动复核已'+action+'，无需重复修改。')
                        if (flow.enabled && !usable) return done('原配置的视觉模型当前不可用，请先检查提供商和授权。没有切换模型或开启复核。')
                        const fields=['providerId','promptTemplate','decisionThreshold','maxRetries','failureStrategy','imageMode']
                        const settings=Object.fromEntries(fields.map(k=>[k,c[k]]))
                        if (fields.some(k=>c[k]==null)) return done('未能完整读取原复核参数，没有修改配置。')
                        const stamp=JSON.stringify([id,algorithm.name,c.id,c.enabled,settings,provider?.name,provider?.modelName])
                        if (flow.reviewStamp!==stamp || currentInput('toggle')!=='确认'+action) {
                            flow.reviewStamp=stamp
                            return setStage('toggle','将'+action+title+'的算法级自动复核。'+(flow.enabled?'后续匹配告警的抓拍会发送给 '+provider.name+' / '+provider.modelName+(provider.visionProvider?'，视觉分析免费。':'，可能持续产生用量费用。'):'设备、分类和场景规则仍独立生效，已提交的任务不会取消。')+'阈值、提示词及其他参数保持原值。请回复“确认'+action+'”或“取消”。')
                        }
                        flow.stage='writing'
                        await api.toggleAlgorithmLlmReviewConfig(id,flow.enabled,{...settings,enabled:c.enabled,id:c.id,algorithmId:id},provider?.modelName);check()
                        const saved=(await api.getAlgorithmLlmReviewConfig(id)).data
                        check()
                        if (idOf(saved?.algorithmId)!==id || saved.enabled!==flow.enabled || fields.some(k=>String(saved[k])!==String(c[k])))
                            return done('复核设置已提交，尚未核实开关和原参数。请重新查询。')
                        return described(title+' 的算法级自动复核已'+action+'，已核实原复核参数。')
                    }
                    return described(title+' 的算法级自动复核已'+(c.enabled?'开启':'关闭')+'。'+(c.id?'':'尚未单独保存配置，以下为当前租户默认值。')+
                        '\n视觉模型：'+(provider?.modelName || '未查到')+'；自动判定阈值：'+c.decisionThreshold+'；最多重试 '+c.maxRetries+' 次。'+
                        (usable?'':'当前提供商未就绪。')+'设备或场景的独立复核开关仍按各自配置生效。')
                }
                if (algorithm.catalogReadOnly || algorithm.catalogSeed) return done(title+' 是只读预置算法。')
                if (op==='edit') {
                    const fields={'名称':'rename','名字':'rename','描述':'description','算法类型':'category','类型':'category','所属库':'move','所属算法库':'move','封面':'replaceCover','清除封面':'clearCover'}
                    const field=fields[currentInput('field')]
                    if (!field) return setStage('field','想修改'+title+'的哪一项？可选名称、描述、类型、所属库或封面。')
                    flow.op=op=field
                }
                if (op==='clearCover' || op==='replaceCover') {
                    const old=algorithm.imageUrl || ''
                    if (op==='clearCover' && !old) return done(title+' 已使用默认封面。')
                    const pick=message=>{flow.stage='file';return {data:{...reply(message).data,chooseAlgorithmCover:true}}}
                    if (op==='replaceCover' && !flow.file) {
                        const file=currentInput('file')==='使用所选封面' && ctx.coverFile?.()
                        if (!file) return pick('请选择'+title+'的新封面。支持 JPG、PNG、WEBP，最大 5 MB。')
                        if (!['image/jpeg','image/png','image/webp'].includes(file.type) || file.size<=0 || file.size>5*1024*1024)
                            return pick('所选图片的格式或大小不符合要求，请重新选择。')
                        flow.file=file
                    }
                    const key=JSON.stringify([id,algorithm.name,old])
                    const prompt=op==='clearCover'?'将清除'+title+'的封面并恢复默认图片。算法会保留。':'将把所选图片保存为'+title+'的封面。'
                    if (flow.coverKey!==key || currentInput('saveCover')!=='确认保存') {
                        flow.coverKey=key
                        if (flow.file) ctx.previewCover?.(flow.file)
                        return setStage('saveCover',prompt+'请回复“确认保存”或“取消”。')
                    }
                    flow.stage='writing'
                    let imageUrl=''
                    if (flow.file) {
                        const uploaded=(await api.uploadAlgorithmCover(id,flow.file)).data
                        check()
                        if (!uploaded?.imageUrl?.startsWith('minio://')) throw Error('未取得有效的封面存储引用。')
                        const fresh=(await api.getAlgorithmById(id)).data
                        check()
                        if (idOf(fresh?.id)!==id || fresh.catalogReadOnly || fresh.catalogSeed || fresh.name!==algorithm.name || (fresh.imageUrl||'')!==old)
                            return done('上传期间算法或原封面发生变化，未绑定新封面，请重新办理。')
                        imageUrl=uploaded.imageUrl
                    }
                    await api.updateAlgorithm(id,{imageUrl});check()
                    const saved=(await api.getAlgorithmById(id)).data
                    check()
                    if (idOf(saved?.id)!==id || (saved.imageUrl||'')!==imageUrl) return done('已提交封面更新，尚未核实保存结果。')
                    return done(title+(imageUrl?' 已更换封面。':' 已恢复默认封面，算法已保留。'))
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
                    fields={...fields,name:flow.target,category:flow.category,isSystem:'YES',...getDefaultFormats(flow.category),gpuRequired:0}
                    if (op==='draft') {
                        if (!flow.cover) {
                            if (!confirm.test(currentInput('generate')) || flow.draftVision !== !!body.visionProvider) {
                                flow.draftVision = !!body.visionProvider
                                return setStage('generate','将调用已配置的模型生成「'+flow.target+'」的说明和封面'+(flow.draftVision?'，内置视觉模型免费。':'，服务可能计费。')+'请回复“确认生成”或“取消”。')
                            }
                            flow.stage='generating'
                            const language=globalThis.document?.documentElement?.lang || 'zh-CN'
                            const result=(await api.generateAlgorithmDraft({name:flow.target,category:flow.category,description:'',language,...(flow.draftVision?{visionProvider:true}:{})},ctx.signal)).data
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
                if (field==='category') Object.assign(fields,getDefaultFormats(fields.category))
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
