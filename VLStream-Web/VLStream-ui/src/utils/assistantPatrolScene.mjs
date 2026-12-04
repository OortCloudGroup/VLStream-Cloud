import { pageSelection } from './assistantShareDecisions.mjs'

const command=/^(?:请|麻烦)?(?:帮我)?(?:新建|创建|配置一个)(?:一个)?(?:巡检|检测|治理)场景(?:「([^」]+)」|“([^”]+)”)?[。！!]?$/u
const tuning=/^(?:把|将)?(采样频率|置信度|告警间隔|录像时长)\s*(?:改为|改成|设为|设置为|调到|调整为)?\s*(.*?)[。！!]?$/u
const protocols={VLSTREAM:'VLStream',ONVIF:'ONVIF',RTSP:'RTSP',ISUP:'ISUP',EHOME:'EHome',GB28181:'国标',DAHUA:'大华',CUSTOM:'自定义'}
const protocolPrompt='请选择摄像机协议：'+Object.values(protocols).join('、')+'。'
export const startsPatrolScene=text=>command.test(text.trim())
const validId=value=>typeof value==='string' && value.length>0 || Number.isSafeInteger(value)
const pick=(rows,text)=>rows[pageSelection(text.replace(/^选第/,'第'))-1] ||
    (rows.filter(r=>r.label===text).length===1?rows.find(r=>r.label===text):null)
const numbered=rows=>rows.map((r,i)=>(i+1)+'. '+r.label).join('\n')
const sameStream=(a,b)=>String(a??'')===String(b??'')
export function createPatrolScene(load) {
    let flow
    return async(body,ctx)=>{
        const text=body.question.trim(),m=command.exec(text)
        if(m) flow={conversation:body.conversationId,owner:ctx.identityCurrent,expires:Date.now()+900000,
            phase:'name',name:m[1]||m[2],cameras:[],confidence:0.5,interval:30,pre:5,post:10,fps:2}
        else if(!body.resume || flow?.conversation!==body.conversationId) flow=null
        const f=flow
        if(!f)return null
        const reply=answer=>({data:{answer,tools:[],sources:['场景治理']}})
        const finish=answer=>{if(flow===f)flow=null;return reply(answer)}
        const check=()=>{if(flow!==f||!ctx.current()||!f.owner()||Date.now()>=f.expires||!ctx.allowed('/scene-governance'))
            throw Error('会话或场景治理权限已变化，请重新发起创建。')}
        try {
            check()
            if(/^(取消|算了)$/.test(text))return finish('已取消创建场景。')
            const api=await load();check()
            const devices=async()=>{
                const d=await api.devices(f.protocol,{pageNum:f.page,pageSize:10,name:f.search,deviceName:f.search});check()
                const rows=d?.rows||d?.records||d?.list
                if(!Array.isArray(rows)||!Number.isSafeInteger(Number(d.total)))throw Error('未取得设备目录。')
                f.options=rows.filter(r=>validId(r.id)&&(f.protocol!=='VLSTREAM'||r.state==='ONLINE')).map(r=>({id:String(r.id),label:r.deviceName||r.name||String(r.deviceId)}))
                f.more=f.page*10<Number(d.total);f.phase='device'
                return reply('第 '+f.page+' 页，请选择摄像机。可回复“搜索 名称”“更换协议”'+(f.more?'或“下一页”':'')+'。\n'+(numbered(f.options)||'本页没有可选设备。'))
            }
            if(f.phase==='name'){
                if(!f.name&&m)return reply('请填写新巡检场景的名称。')
                f.name=f.name||text
                if(f.name.length>100)return finish('场景名称最多 100 字，请重新发起创建。')
                const nodes=await api.nodes();check()
                f.options=nodes.filter(r=>r.enabled&&validId(r.id)).map(r=>({id:String(r.id),label:r.name}))
                if(!f.options.length)return finish('当前账号没有可选择的免费 GPU。')
                f.phase='node';return reply('为「'+f.name+'」选择免费 GPU，请回复序号。\n'+numbered(f.options))
            }
            if(f.phase==='node'){
                const node=pick(f.options,text);if(!node)return reply('请从上面列出的 GPU 中选择。')
                f.node=node;const models=await api.models(node.id);check()
                f.options=models.filter(r=>r.available&&validId(r.modelId)).map(r=>({id:String(r.modelId),algorithm:r.algorithmId,label:r.name+' · v'+r.version}))
                if(!f.options.length)return finish('此 GPU 没有可用的已归档 PT 模型。')
                f.phase='model';return reply('请选择固定模型版本，可用顿号分隔多个序号。\n'+numbered(f.options))
            }
            if(f.phase==='model'){
                const models=text.split(/[、，,]/).map(v=>pick(f.options,v.trim()))
                if(models.length>16||models.some(r=>!r)||new Set(models.map(r=>r.algorithm||r.id)).size!==models.length)return reply('请选 1 至 16 个固定模型，同一算法只选一个版本。')
                f.models=models;f.phase='protocol';return reply(protocolPrompt)
            }
            if(f.phase==='protocol'){
                f.protocol=Object.keys(protocols).find(k=>k===text.toUpperCase()||protocols[k]===text)
                if(!f.protocol)return reply(protocolPrompt)
                f.page=1;f.search='';return await devices()
            }
            if(f.phase==='device'){
                if(text==='更换协议'){f.phase='protocol';return reply(protocolPrompt)}
                if(text==='下一页'&&f.more){f.page++;return await devices()}
                if(text==='上一页'&&f.page>1){f.page--;return await devices()}
                const search=/^搜索\s*(.+)$/.exec(text)
                if(search){f.search=search[1].trim();f.page=1;return await devices()}
                f.camera=pick(f.options,text);if(!f.camera)return reply('请按本页的设备序号选择，或回复“搜索 名称”。')
                const streams=await api.streams(f.protocol,f.camera.id);check()
                f.options=streams.filter(s=>s.supported&&(s.streamId==null||validId(s.streamId))).map(s=>({id:s.streamId??null,label:(s.name||'主码流')+' · '+(s.type||'视频源')}))
                if(!f.options.length)return await devices()
                f.phase='stream';return reply('请选择「'+f.camera.label+'」的视频源。\n'+numbered(f.options))
            }
            if(f.phase==='stream'){
                const stream=pick(f.options,text);if(!stream)return reply('请按序号选择视频源。')
                const camera={protocol:f.protocol,deviceRowId:f.camera.id,streamId:stream.id}
                if(!f.cameras.some(c=>c.protocol===camera.protocol&&c.deviceRowId===camera.deviceRowId&&sameStream(c.streamId,camera.streamId)))
                    f.cameras.push({...camera,label:f.camera.label+' / '+stream.label})
                f.phase='confirm'
            }else if(f.phase==='confirm'&&text==='继续添加'&&f.cameras.length<32){
                f.phase='protocol';return reply(protocolPrompt)
            }else if(f.phase==='confirm' && tuning.test(text)){
                const [,field,value]=tuning.exec(text)
                if(field==='录像时长'){
                    const pair=/^前\s*(\d+)\s*秒[，,、\s]*后\s*(\d+)\s*秒$/.exec(value)
                    if(!pair||+pair[1]>60||+pair[2]<1||+pair[2]>120)return reply('请填写录像前 0 至 60 秒、后 1 至 120 秒，例如“录像时长前5秒后10秒”。')
                    f.pre=+pair[1];f.post=+pair[2]
                }else{
                    const match=/^(\d+(?:\.\d+)?)(?:\s*(帧(?:\s*\/\s*秒)?|秒|%))?$/.exec(value)
                    const n=match?Number(match[1])/(match[2]==='%'?100:1):NaN
                    if(field==='采样频率' && match && (!match[2]||match[2].startsWith('帧')) && n>=0.2 && n<=30)f.fps=n
                    else if(field==='置信度' && match && (!match[2]||match[2]==='%') && n>0 && n<=1)f.confidence=n
                    else if(field==='告警间隔' && match && (!match[2]||match[2]==='秒') && Number.isInteger(n) && n>=1 && n<=86400)f.interval=n
                    else return reply('请核对参数：采样频率为每秒 0.2 至 30 帧，置信度大于 0 且不超过 1，告警间隔为 1 至 86400 秒的整数。')
                }
            }else if(f.phase==='confirm'&&text==='确认创建'){
                if(f.sent)return reply('已提交，请先核对场景目录。')
                f.sent=true;const grants=[]
                for(const {label,...camera} of f.cameras){
                    check();const grant=await api.bind(camera);check()
                    if(!grant?.grantId||grant.protocol!==camera.protocol||String(grant.deviceRowId)!==camera.deviceRowId||!sameStream(grant.streamId,camera.streamId))
                        return finish('摄像机授权回执与所选视频源不一致，未提交场景。')
                    grants.push(grant.grantId)
                }
                const data={name:f.name,nodeId:f.node.id,enabled:true,preSeconds:f.pre,postSeconds:f.post,sampleFps:f.fps,cameras:grants,
                    models:f.models.map(m=>({modelId:m.id,confidence:f.confidence,reportInterval:f.interval,classes:[]}))}
                let saved,actual
                try{saved=await api.save('scenes',null,data);check()
                    if(saved?.id)actual=await api.get('scenes',saved.id)
                }catch{check()}
                check()
                const c=actual?.config
                if(!actual?.id||actual.id!==saved?.id||actual.name!==f.name||![true,1].includes(actual.enabled)||String(c?.nodeId)!==f.node.id||
                    c?.cameras?.length!==grants.length||!grants.every(id=>c.cameras.some(x=>x.grantId===id))||
                    c?.models?.length!==data.models.length||!data.models.every(m=>c.models.some(x=>String(x.modelId)===m.modelId&&Number(x.confidence)===f.confidence&&Number(x.reportInterval)===f.interval&&!x.classes?.length))||
                    Number(c.sampleFps)!==f.fps||Number(c.preSeconds)!==f.pre||Number(c.postSeconds)!==f.post)
                    return finish('场景保存结果尚未核实，请先在场景治理中核对「'+f.name+'」，不要重复创建。')
                return finish('已创建并启用场景「'+f.name+'」 #'+actual.id+'。尚未启动巡检。可输入“立即运行场景「'+f.name+'」巡检1分钟”。')
            }
            return reply('将创建并启用「'+f.name+'」，使用 '+f.node.label+'。\n模型：'+f.models.map(m=>m.label).join('、')+'\n摄像机：'+f.cameras.map(c=>c.label+'（'+c.protocol+' #'+c.deviceRowId+'）').join('、')+
                '\n按全部类别检测，置信度 '+f.confidence+'，每秒采样 '+f.fps+' 帧，同类告警间隔 '+f.interval+' 秒，录像保留前 '+f.pre+' 秒和后 '+f.post+' 秒。可回复“置信度设为80%”等调整参数。保存不会启动巡检。回复“确认创建”“继续添加”或“取消”。')
        }catch(error){if(flow===f)flow=null;throw error}
    }
}
