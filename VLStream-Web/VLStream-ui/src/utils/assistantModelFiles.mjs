import { selectedArtifactFormats } from './assistantTrainingArtifacts.mjs'
import { artifactReadFailure, verifyArtifactBytes } from './modelArtifactIntegrity.mjs'
import { modelImportId } from './modelImport.mjs'
import { withReplyChoices } from './assistantReplyPresentation.mjs'
import { pageSelection } from './assistantShareDecisions.mjs'

const clean = text => String(text || '').replace(/[「“"][^」”"]*[」”"]/g, ' ').trim()
const verification = /校验|核验|验证|核对|验一下|检查/
const skipDownload = /(?:不要|不需要|不用|无需|别|禁止)\s*(?:保存|下载)/
const negativeAction = /(?:不要|不需要|不用|无需|别|禁止)\s*(?:保存|下载|校验|核验|验证|核对|验一下|检查)/
const previousImport = /(?:刚刚?|刚才|方才|上一步|上轮|刚新)(?:已经?|成功|才|确认|并核对|我|完成)?\s*导入/
const questionWording = /[?？]|如何|怎么|怎样|能否|能不能|可不可以|是否|(?:吗|么)\s*[。！!]?$/u
const versionTokens = text => [...text.matchAll(/(?:版本(?:号)?[\s：:]*[Vv]?|\b[Vv](?=\d))(-?\d+(?:\.\d+)?)(?![A-Za-z0-9_.])/gu)].map(m=>m[1])
const requestedVersion = text => versionTokens(text)[0]
const reply = answer => ({ data: { answer, tools: [], sources: ['算法模型'] } })
const formatsOf = text => selectedArtifactFormats(text.replace(/权重(?!文件)/g, '权重文件').replace(/\bya?ml\b/gi, '类别文件'))
const identifier = text => {
    const ids = [...text.matchAll(/(?:[#＃]\s*|模型\s*(?:ID|编号)\s*[：:#＃]?\s*)([\w.-]+)/gi)].map(match => match[1])
    if (ids.length) return new Set(ids).size === 1 && /^[1-9]\d{0,18}$/.test(ids[0]) ? ids[0] : ''
    return /^[1-9]\d{0,18}$/.test(text) ? text : ''
}

export function startsModelFiles(question) {
    const text = clean(question)
    if (!/模型/.test(text) || questionWording.test(text) || /训练任务|训练产物|数据集|转换|删除|下发|部署/.test(text)) return false
    const action = text.replace(skipDownload, '')
    if (negativeAction.test(action)) return false
    return /下载/.test(action) || (verification.test(action) && (/文件|产物|权重|类别|标签|摘要|\b(?:pt|onnx|om|rknn|ya?ml)\b/i.test(action)
        || /(?:验证|校验|核验)(?:一下)?(?:刚导入的)?模型(?:\s*(?:[#＃]|编号|ID)\s*\d+)?\s*$/i.test(action)))
}

// A prompt for a format or record number accepts just that selection or an explicit file action.
function formatOrIdAnswer(text) {
    const remainder = text.replace(skipDownload, '').replace(previousImport, '')
        .replace(/data\.ya?ml|int8[-\s]*rknn|onnx|rknn|ya?ml|pt|om/gi, '')
        .replace(/版本(?:号)?[\s：:]*[Vv]?\d+/g, '')
        .replace(/(?:模型\s*)?(?:(?:编号|ID)\s*[：:]?\s*)?[#＃]?\s*\d+/gi, '')
        .replace(/(?:模型|文件|类别配置|类目|类别|标签|权重|数据配置|检查|核对|验证|校验|核验|下载|保存|只要|仅需|仅|只|请)/g, '')
        .replace(/以及|还有|加上|和|与|及|的|[\s，、,。+]/g, '')
    return !remainder
}

function chooseVersion(rows, prompt) {
    const options=rows.map((r,i)=>({label:(i+1)+'. '+r.name+' · V'+r.version,value:'#'+r.id}))
    return withReplyChoices(reply(prompt+'\n'+options.map(c=>c.label+' '+c.value).join('\n')),prompt,options)
}

function modelSnapshot(model, id) {
    if (!model || modelImportId(model.id) !== id || !String(model.modelName || '').trim()
        || !/^[1-9]\d*$/.test(String(model.version))) return ''
    return JSON.stringify([id, String(model.version), model.modelName, model.algorithmId, model.annotationType, model.trainingId,
        model.modelPath, model.onnxModelPath, model.omModelOutputPath, model.rknnModelPath, model.int8RknnModelOutputPath])
}

const countingNotice = '模型库会把读取原文件计入下载次数。'

export function createModelFilesFlow(loadApi) {
    let session
    return async (body, ctx) => {
        const text = clean(body.question)
        const start = startsModelFiles(text)
        if (!body.conversationId || (!start && (!body.resume || session?.conversation !== body.conversationId || !session.pending))) return null
        if (!ctx.current() || !ctx.allowed('/algorithm-model')) {
            session = null
            return reply('当前账号无法读取算法模型文件。')
        }
        const api = await loadApi()
        if (!ctx.current()) return null
        if (session) {
            try { session.identity.assertCurrent() } catch { session = null }
        }
        if (!session || session.conversation !== body.conversationId) {
            if (!start) return null
            session = { conversation: body.conversationId, identity: api.captureComputeIdentity(), receipts: new Map() }
        }
        const owner = session
        const guard = () => {
            owner.identity.assertCurrent()
            if (session !== owner || !ctx.current() || ctx.signal?.aborted || !ctx.allowed('/algorithm-model')) throw Error('对话身份或权限已变化。')
        }
        guard()
        const previous = body.requestId && owner.receipts.get(body.requestId)
        if (previous) return previous.text === body.question.trim() ? previous.result : reply('该请求编号已经使用，请重新提问。')
        if (owner.busy) return reply('上一份模型文件仍在读取，请等待回执。')
        const versions=versionTokens(text)
        if (versions.some(v=>!/^\d+$/.test(v) || v.startsWith('0')) || new Set(versions).size>1) {
            owner.pending=null
            return reply('请指定一个有效的模型版本，例如 V2。没有读取或下载文件。')
        }
        if (!start && (/^(?:取消|算了|不用了)[。！!]?$/u.test(text) || (negativeAction.test(text) &&
            !(skipDownload.test(text) && verification.test(text.replace(skipDownload, '')))))) {
            owner.pending = null
            return reply('已取消读取模型文件。')
        }
        if (!start && questionWording.test(text)) {
            owner.pending = null
            return reply('模型库支持校验或下载已归档的文件。需要实际办理时，请说明模型名称和文件类型。')
        }
        const flow = start ? { download: text.includes('下载') && !skipDownload.test(text), formats: [],
            version: requestedVersion(text) } : owner.pending
        if (!flow) return null
        const named=/模型(?:名称|名)?\s*[「“"]([^」”"\n]{1,120})[」”"]/.exec(body.question)?.[1]
        if (!start && named && !/^模型(?:名称|名)?\s*[「“"][^」”"\n]+[」”"]\s*[。！!]?$/u.test(body.question.trim())) {
            owner.pending=null
            return null
        }
        let providedId = identifier(text)
        if (!start && flow.choices) {
            const pos=pageSelection(text.replace(/^选(?!择)/,''))
            const version=/^(?:请)?(?:选(?:择)?|用|要)?\s*(?:版本(?:号)?\s*[：:]?\s*[vV]?|[vV])\s*([1-9]\d*)\s*[。！!]?$/u.exec(text)
            const relative=/^(?:请)?(?:选(?:择)?|用|要)?\s*(最新|最高|最早|最低|最旧)(?:的)?(?:那)?(?:一)?(?:个)?(?:版(?:本)?)?[。！!]?$/u.exec(text)
            let target=version?.[1]
            if (relative) {
                const highest=['最新','最高'].includes(relative[1])
                target=flow.choices.map(r=>r.version).reduce((a,b)=>
                    (highest ? BigInt(b)>BigInt(a) : BigInt(b)<BigInt(a)) ? b : a)
            }
            const matches=target ? flow.choices.filter(r=>r.version===target) : []
            const row=target ? (matches.length===1 ? matches[0] : null)
                : providedId && /^[#＃]/.test(text) ? flow.choices.find(r=>r.id===providedId) : flow.choices[pos-1]
            if (!row) return chooseVersion(flow.choices,matches.length>1 ? '这个版本有多条记录，请点击具体记录或回复列表序号。' :
                '请选择列表中的版本，例如“选 V1”，也可以点击记录或回复列表序号。')
            providedId=row.id
            flow.selectedName=row.name; flow.version=row.version
            delete flow.choices
        }
        if (!start) {
            if (!named && !(providedId && flow.selectedName) && (!formatOrIdAnswer(text) || (!providedId && !formatsOf(text).length && !previousImport.test(text)))) {
                owner.pending = null
                return null
            }
            if (verification.test(text) || text.includes('下载')) flow.download = text.includes('下载') && !skipDownload.test(text)
            if (requestedVersion(text)) flow.version = requestedVersion(text)
        }
        owner.pending = flow
        if (providedId) flow.id = providedId
        else if (/[#＃]|模型\s*(?:ID|编号)/i.test(text)) flow.id = ''
        else if (previousImport.test(text)) flow.id = modelImportId(ctx.importedModelId?.())
        const formats = formatsOf(text)
        if (formats.length) flow.formats = formats
        if (named && /[#＃]|模型\s*(?:ID|编号)/i.test(text)) {
            owner.pending=null
            return reply('请用模型名称或编号中的一种指定目标。')
        }
        if (named && !providedId) {
            owner.busy=true
            try {
                const rows=[], seen=new Set()
                for(let current=1;;current++) {
                    const page=(await api.getModelPage({current,size:50,modelName:named}))?.data
                    guard()
                    if (!Array.isArray(page?.records) || !Number.isSafeInteger(Number(page.total)) || Number(page.total)<0) throw Error()
                    if (current>20 || page.records.some(r=>!modelImportId(r.id) || seen.has(modelImportId(r.id)))) throw Error()
                    for(const r of page.records) {
                        seen.add(modelImportId(r.id))
                        if(r.modelName===named && /^[1-9]\d*$/.test(String(r.version)) && (!flow.version || flow.version===String(r.version)))
                            rows.push({id:modelImportId(r.id),name:named,version:String(r.version)})
                    }
                    if(seen.size===Number(page.total)) break
                    if(!page.records.length || seen.size>Number(page.total)) throw Error()
                }
                if(!rows.length){owner.pending=null;return reply('没有找到当前账号可见且名称、版本匹配的模型「'+named+'」。')}
                if(rows.length>1){
                    flow.id='';flow.choices=rows
                    const prompt='有多个匹配记录，请按版本选择，或回复列表序号。'
                    return chooseVersion(rows,prompt)
                }
                flow.id=rows[0].id;flow.selectedName=named;flow.version=rows[0].version
            } catch { guard();owner.pending=null;return reply('模型目录暂时无法完整读取，还不能确认这个版本是否存在。请稍后重试。') }
            finally {owner.busy=false}
        }
        if (!flow.id) return reply('请提供一个模型名称，例如“模型「夜巡」”。')
        if (!flow.formats.length || flow.formats.length > 2) {
            return reply('请为所选模型指定本次读取的一至两份文件，例如“PT 和类别文件”。也可选择 ONNX、OM 或 RKNN。')
        }
        owner.busy = true
        owner.pending = null
        let result
        try {
            const model = (await api.getModelById(flow.id))?.data
            guard()
            const snapshot = modelSnapshot(model, flow.id)
            if (!snapshot) return reply('未能从当前账号核对模型编号或版本，请检查原模型详情。')
            if (flow.selectedName && model.modelName!==flow.selectedName) return reply('模型名称已经变化，请重新选择。')
            if (flow.version && String(model.version) !== flow.version) return reply('模型「' + model.modelName + '」当前版本为 V' + model.version + '，与指定版本不符。')
            const files = []
            for (const format of flow.formats) {
                guard()
                try {
                    const artifact = await api.readModelArtifact(flow.id, format.type, ctx.signal)
                    guard()
                    const proof = await verifyArtifactBytes(artifact, api.hashArtifact, ctx.signal)
                    guard()
                    files.push({ format, ...proof, blob: flow.download ? artifact.blob : undefined })
                } catch (error) {
                    guard()
                    const unavailable=format.type==='om' && !model.omModelOutputPath
                        ? '这个版本尚未登记 OM 文件，也未从模型库读到可校验的产物。' : '原模型接口未能读取并校验这份文件。'
                    files.push({ format, failure: artifactReadFailure(error, unavailable) })
                }
            }
            const latest = (await api.getModelById(flow.id))?.data
            guard()
            if (modelSnapshot(latest, flow.id) !== snapshot) return reply('读取期间模型版本或文件归档已变化，请重新选择。')
            const canDownload = flow.download && files.every(file => !file.failure)
            const lines = ['模型「' + model.modelName + '」，版本 V' + model.version + '。']
            for (const file of files) {
                guard()
                if (file.failure) { lines.push(file.format.label + '：' + file.failure); continue }
                let line = file.format.label + ' 已核对 ' + file.size + ' 字节，SHA-256 ' + file.digest + '。'
                if (canDownload) {
                    const filename = flow.id + '-' + file.format.file
                    await api.download(file.blob, filename)
                    line += '已交给浏览器下载。'
                }
                lines.push(line)
            }
            if (flow.download && !canDownload) lines.push('本次文件未全部通过核验，未交给浏览器下载。')
            lines.push(countingNotice)
            result = reply(lines.join('\n'))
        } catch {
            guard()
            result = reply('未能核实本次模型文件读取结果，请核对模型详情与当前权限。')
        } finally { owner.busy = false }
        guard()
        if (body.requestId) {
            owner.receipts.set(body.requestId, { text:body.question.trim(), result })
            if (owner.receipts.size > 64) owner.receipts.delete(owner.receipts.keys().next().value)
        }
        return result
    }
}
