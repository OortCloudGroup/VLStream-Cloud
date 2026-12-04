const uuid='[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}'
const opaque='(?:'+uuid+'|[0-9]{15,21}|(?=[0-9a-f]{10}(?![a-z0-9]))(?=[0-9a-f]*[a-f])(?=[0-9a-f]*[0-9])[0-9a-f]{10})'
const end='(?![a-zA-Z0-9_./-])'
const tagged=new RegExp('[#＃](-?\\d{1,21}|'+uuid+'|'+opaque+')'+end,'gi')
const parentheticalId=new RegExp('[（(]\\s*(?:编号|ID)(?:\\s*[:：=]\\s*|\\s+)('+opaque+'|[1-9]\\d{0,18})\\s*[）)]','gi')
const labelled=new RegExp('(?:[（(]\\s*)?(?:业务|记录|对象|任务|事件|工单|数据集|模型|运行|设备|版本|项目)?(?:编号|ID)\\s*[:：=]\\s*('+opaque+')'+end+'(?:\\s*[）)])?','gi')
// Remove a trailing metadata field as a unit, including its separator. Only
// match complete field values so counts, addresses and versions stay intact.
const metadata=new RegExp('([，,；;])\\s*(?:用户|租户|申请|记录|任务|工单|事件|数据集|模型|运行|设备|轮次|项目)(?:编号|ID)\\s*(?:[:：=]\\s*)?#?([a-z0-9_-]*\\d[a-z0-9_-]*)(?=\\s*[,，。；;！!\\n]|\\s*$)','gi')
const packageRef=new RegExp('固定引用\\s+vls-dataset://'+uuid+end,'gi')
const leading=new RegExp('^(\\s*(?:\\d+[.、]\\s*)?)('+opaque+')(?=\\s*(?:[·|｜]|　))','gim')
const bareContext=new RegExp('((?:执行轮次|轮次|下发批次|批次|请求|任务|工单|运行|数据集|事件|版本|模型|项目)(?:编号|ID)?\\s+)('+opaque+')'+end,'gi')
const eventOrderReceipt = new RegExp('^事件 [^\\s，。]+ (已确认并创建|已关联)工单 [a-zA-Z0-9_-]+，流程实例 ' + uuid + '。$', 'gmi')
const recordingSourceKey = /（(?:VLSTREAM|ONVIF|RTSP|CUSTOM|GB28181|GB|DAHUA|EHOME|ISUP):\d+）\s*(?=在北京时间|的(?:录像)?片段)/gi
const recordingRow = new RegExp('^(\\d+\\. \\d{2}:\\d{2}:\\d{2} – \\d{2}:\\d{2}:\\d{2}) · '+uuid+'$', 'gmi')
const recordingReceipt = new RegExp('的片段 '+uuid+' (?=正在回放|已在回放页选中|已读取并解码视频帧)', 'gi')
const protectedParts=/(https?:\/\/[^\s「」“”<>]+|`[^`\n]*`|「[^」\n]*」|“[^”\n]*”|#[0-9a-f]{6}(?![a-zA-Z0-9])(?=\s*(?:色|颜色)))/gi
const states={PILOT_REVIEW:'试标待复查',REVIEW:'待审核',QUEUED:'排队中',LLM_QUEUED:'排队中',RUNNING:'运行中',LLM_RUNNING:'运行中',FAILED:'失败',COMPLETED:'已完成',CANCELLED:'已取消',PENDING:'待处理',ACCEPTED:'已采纳'}
// Device reporters can supply a protocol identifier when no display name is available.
function shortenEventDeviceIds(text) {
    const field = /(上报设备(?:为|是|[：:])?[ \t]*)(AETY-(?:[A-Z0-9]+-){2,}[A-Z0-9]{4,})(?![A-Z0-9_-])/gi
    const ids = [...new Set(Array.from(text.matchAll(field), match => match[2]))]
    return ids.length ? text.replace(field, (_, label, value) => {
        let length = 4
        while (length < value.length && ids.some(other => other !== value && other.endsWith(value.slice(-length)))) length++
        return label.replace(/(?:为|是|[：:])?[ \t]*$/, '') + '（尾号 ' + value.slice(-length) + '）'
    }) : text
}
export function readableReply(original,{explicit=false,confirmation=false,showDigests=false,question=''}={}) {
    if(typeof original!=='string'||!original)return {text:'',original:''}
    const saved=[]
    let s=original.replace(protectedParts,m=>{saved.push(m);return '\uE000'+(saved.length-1)+'\uE001'})
    const raw=s
    if(!showDigests) s=s.replace(/(已核对\s*\d+\s*字节)，SHA-256 [a-f\d]{64}(?=。)/gi,'$1')
        .replace(/(已从当前 VLS 实际读取 \d+ 字节)，SHA-256 [a-f\d]{64}(?=。)/gi,'$1，文件校验通过')
    if(!explicit){
        if (!confirmation) s=s.replace(recordingSourceKey,'').replace(recordingRow, (_,span)=>span).replace(recordingReceipt,'的录像片段')
        if (!confirmation) s=s.replace(eventOrderReceipt, (_,action)=>'事件'+action+'工单。')
        // The WVP summary contains names and statuses only. Keep its original order.
        const summaryRow=/^([^\n]+?)(（(?:在线|离线|状态未知)）| \((?:online|offline|unknown)\))$/gim
        if (/^(?:列出 \d+ 台|Showing \d+ devices?)$/im.test(s)) {
            const devices=[...s.matchAll(summaryRow)].map(row=>row[1])
            let position=Number(/^继续上一份设备列表，从第 (\d+) 台开始。/u.exec(s)?.[1] || 1)-1
            s=s.replace(summaryRow,(_,name,state)=>{
                position++
                if (/^AETY-(?:[A-Z0-9]+-){2,}[A-Z0-9]{4,}$/i.test(name)) {
                    let length=4
                    while (length<name.length && devices.some(other=>other!==name && other.endsWith(name.slice(-length)))) length++
                    name='设备（尾号 '+name.slice(-length)+'）'
                }
                return position+'. '+name+state
            })
        }
        s=s.replace(/^(刚才列表的第 \d+ 台是)\uE000(\d+)\uE001(，当前(?:在线|离线|状态未知)。)$/u,(all,label,index,state)=>{
            const match=/^“(AETY-(?:[A-Z0-9]+-){2,}[A-Z0-9]{4,})”$/iu.exec(saved[index] || '')
            return match ? label+'设备（尾号 '+match[1].slice(-4)+'）'+state : all
        })
        const directoryRow=/^(\d+\. )([^\n]+?) · ([^\s\[\]]+) · (在线|离线|状态未知)[ \t]+\[(?:VLSTREAM|CUSTOM|ONVIF|RTSP|DAHUA|EHOME|ISUP|GB28181|GB):\d+\]$/gm
        const rows=Array.from(s.matchAll(directoryRow))
        s=s.replace(directoryRow,(_,position,name,device,state)=>{
            const label=name===device?'设备':name
            const similar=rows.filter(row=>(row[2]===row[3]?'设备':row[2])===label && row[3]!==device)
            let length=4
            while (length<device.length && similar.some(row=>row[3].endsWith(device.slice(-length)))) length++
            return position+label+(name===device || similar.length?'（尾号 '+device.slice(-length)+'）':'')+' · '+state
        })
        // A delete requested by exact name was resolved by the business service.
        // Ordinal and identifier selections still need their disambiguating hint.
        if (confirmation && typeof question==='string') {
            s=s.replace(/^(删除(?:数据集|算法分类))(\uE000(\d+)\uE001)（ID \d+）(?=。)/u,(all,verb,marker,index)=>{
                const name=saved[index]?.slice(1,-1)
                return name && [verb+'「'+name+'」',verb+'“'+name+'”',verb+'"'+name+'"'].includes(question.trim().replace(/[。！!]$/u,'')) ? verb+marker : all
            })
        }
        s=s.replace(/(已导入并核对，版本 V\d+)，模型 #\d+，所属算法 #\d+。/g,'$1。')
        if (!confirmation) s=s.replace(/^(\d+\. )[\p{L}\p{N}_.-]+-\d{8}(?:-\d+)? · (?=\d{4}-\d\d-\d\d [^\n]+ · 上报设备 )/gmu,'$1')
        s=shortenEventDeviceIds(s)
        const alias=id=>confirmation?'（尾号 '+id.slice(-4)+'）':''
        if (!confirmation) {
            s=s.replace(new RegExp('(?:下发)?批次\\s+'+opaque+'[，,]\\s*请求\\s+'+opaque+'(?:[，,]\\s*|[。.]|$)','gi'),'已登记下发请求。')
                .replace(new RegExp('执行轮次\\s+'+opaque+'(?:\\s*·\\s*|。|$)','gi'),(match)=>match.includes('·')?'本轮执行状态：':'已有执行记录。')
        }
        if(s.includes('训练包已就绪。')) s=s.replace(packageRef,'可在训练任务中选择这个训练包。')
        s=s.replace(metadata,(all,sep,id)=>confirmation?sep+alias(id):'')
        const rawLines=s.split('\n')
        s=s.replace(parentheticalId,(_,id)=>alias(id)).replace(bareContext,(_,noun,id)=>noun.trimEnd()+alias(id)).replace(labelled,(_,id)=>alias(id)).replace(leading,(_,prefix,id)=>prefix+alias(id)).replace(tagged,(all,id,offset,line)=>{
            if(id.length<10 && offset && /[\p{L}\d_-]/u.test(line[offset-1]) && !/(?:任务|模型|工单|数据集|运行|记录|设备|版本|编号|ID)$/i.test(line.slice(0,offset)))return all
            return alias(id)
        })
        if(s!==raw)s=s.split('\n').map((line,i)=>{
            if(line===rawLines[i])return line
            return line.replace(/[（(]\s*[）)]/g,'').replace(/\s*·\s*·\s*/g,' · ').replace(/^(\s*(?:\d+[.、]\s*)?)\s*[·|｜　]\s*/,'$1')
                .replace(/^(\s*\d+[.、]) {2,}/,'$1 ').replace(/\s+([，。；、：）])/g,'$1').replace(/(」|[\u3400-\u9fff]) +(?=[\u3400-\u9fff])/g,'$1').replace(/\s*·\s*$/,'').trimEnd() || '记录（编号见详情）'
        }).join('\n')
    }
    s=s.replace(/(当前状态|当前为|状态为|运行状态[：:]?)\s*([A-Z][A-Z_]+)\b/g,(all,p,key)=>states[key]?p+' '+states[key]:all)
    s=s.replace(/\uE000(\d+)\uE001/g,(match,n)=>saved[n]??match)
    return {text:s,original:s!==original?original:''}
}
export const wantsIdentifiers=text=>/(?:列出|显示|查看|查询|告诉我|输出|给我|提供).{0,18}(?:完整|原始)?(?:编号|ID|固定引用)(?:列表|是多少|是什么|有哪些|[？?。!！]|$)|(?:编号|ID|固定引用)(?:是多少|是什么|有哪些)/iu.test(text||'')

export function previousTurnSummary(turn, question) {
    if (!turn) return ''
    const answer = readableReply(turn.result?.answer, { explicit: wantsIdentifiers(question) }).text
    return [turn.displayQuestion || turn.question, turn.result?.nativeFlow, turn.result?.action, answer]
        .filter(Boolean).join(' · ').slice(0, 500)
}

export function withReplyChoices(result,prompt,rows) {
    if (!rows.length) return result
    const labels=new Map()
    for(const row of rows) labels.set(row.label,(labels.get(row.label)||0)+1)
    return { ...result,data:{...result.data,choicePrompt:prompt,replyChoices:rows.map(({label,value},i)=>({
        label:labels.get(label)>1?label+'（选项 '+(i+1)+'）':label,value
    }))}}
}

export function annotationTaskMenu(reply, f, hint='') {
    const prompt = hint + '第 '+f.page+' 页。请选择任务，也可以回复任务全名或“第几个”。' +
        (f.more ? '回复“下一页”查看更多。' : '') + (f.page>1 ? '可回复“上一页”。' : '')
    if (!f.rows.length) return reply(hint+'第 '+f.page+' 页没有符合条件的标注任务。'+(f.more?'可回复“下一页”。':'')+(f.page>1?'可回复“上一页”。':''))
    const choices=f.rows.map((r,i)=>({label:(i+1)+'. '+r.taskName+(f.rows.some((other,j)=>i!==j && other.taskName===r.taskName) && r.createTime?' · '+r.createTime:''),value:'#'+String(r.id)}))
    return withReplyChoices(reply(prompt+'\n'+choices.map(c=>c.label+' '+c.value).join('\n')),prompt,choices)
}
