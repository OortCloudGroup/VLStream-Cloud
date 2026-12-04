import { mayRememberNativeQuestion } from './assistantNativeRouter.mjs'

const modelImportEntry = '导入已有模型'
const modelFiles = /模型|权重|类别文件|类别\s*ya?ml|\b(?:pt|weights?|models?)\b|(?:classes|labels)\.ya?ml\b/iu
const modelImportAction = /导入|导进|上传|传上去|传到|加进|加到|放进|放到|存入|录入|入库|\b(?:import|upload)\b/iu
const otherModelDestination = /发布|上架|广场|市场|\bhub\b|modelhub|下发|部署|设备|摄像|相机|推送|训练包|样本集|数据集|\b(?:publish|release|deploy|dispatch|datasets?|samples?|cameras?|devices?)\b/iu
const importInformationOnly = /方法|流程|步骤|文档|示例|咨询|教程|命令|指南|请问.{0,12}(?:能|可|支持)|[？?]|[吗么][。.]?$|尚未|尚待|没(?:有)?(?:叫|说|同意|要|授权)|取消|拒绝|稍后|回头|\b(?:how|whether|why|what|not|never|cancel|explain|steps?|tutorial|documentation|unsupported)\b|\bcan (?:i|we)\b|n['’]t\b/iu
const datasetImportEntries = new Set(['导入本地文件', '从公开链接导入', '从S3导入'])

// The model can nominate a catalog label. Only fixed, parameter-free labels are ever dispatched.
// Each eligible label's first native turn reads data or asks for input; wallet authorization and
// file downloads stay user-initiated even when the catalog returns a single suggestion.
const starters = new Map([
    ['生成训练包', /(?:打包|做|制作|生成|准备|冻结).{0,16}训练(?:数据)?包|把.{1,12}训练数据.{0,6}打包/u],
    ['检查数据集能否训练', /(?:数据集|样本|数据).{0,18}(?:够不够|能否|可以|适合|准备好|够用).{0,8}(?:训|用)|(?:评估|检查|预检|看看).{0,20}训练条件/u],
    ['检查通过后生成训练包', /(?:检查|预检|核对).{0,20}(?:通过|合格|没问题).{0,12}(?:训练包|打包)/u],
    ['查看样本统计', /(?:样本|图片).{0,14}(?:多少|统计|分布|总数)|(?:统计|数一数|数数).{0,10}(?:样本|图片)/u],
    ['导入本地文件', /(?:本地|电脑上|硬盘里).{0,22}(?:导入|上传|传上去|加进|放进)|(?:上传|导入|传一批).{0,18}(?:本地|电脑|图片|文件)/u],
    ['从公开链接导入', /(?:链接|网址|URL).{0,20}(?:导入|导进|加到|拉取|放进)|(?:导入|导进|拉取).{0,16}(?:链接|网址|URL)/iu],
    ['从S3导入', /(?:S3|对象存储|桶里).{0,18}(?:导入|导进|拉取|加到|放进)|(?:导入|导进|拉取).{0,15}(?:S3|对象存储)/iu],
    ['划分样本', /(?:划分|切分|分开|拆分|分一下).{0,12}(?:样本|训练集|验证集)|(?:样本|数据集).{0,12}分.{0,8}(?:训练|验证)/u],
    ['查看历史版本', /(?:看|查|列|找|浏览).{0,12}(?:历史版本|旧版本|以前的版本)/u],
    ['恢复历史版本', /(?:回退|回滚|恢复|切回|退回).{0,12}(?:版本|快照)/u],
    ['视频切图', /(?:视频|录像|短片).{0,18}(?:切图|截帧|抽帧|抽图|截取.*图)|(?:切图|截帧|抽帧).{0,12}(?:视频|录像)/u],
    ['查看视频切图记录', /(?:看|查|找|列).{0,14}(?:切图|抽帧|截帧).{0,8}(?:记录|历史|结果|进度)/u],
    ['重试导入任务', /(?:重新|再来|再试|重试|重跑).{0,10}(?:导入|导一)|导入.{0,18}(?:重试|重跑|再来|再试)/u],
    ['抽检样本', /(?:抽查|抽检|抽取|随机挑).{0,12}(?:样本|图片|数据)/u],
    ['检查样本质量', /(?:查|看|检查|复查|评估|检验).{0,15}(?:质量|脏数据)|(?:样本|图片).{0,10}质量.{0,10}(?:如何|怎样|怎么样)/u],
    ['查看待审核样本', /(?:样本|图片).{0,16}(?:等着审|待审|没审)|(?:待审|没审|要审).{0,10}(?:样本|图片)/u],
    ['查看大模型标注的待审候选', /(?=.*(?:大模型|视觉模型|LLM))(?=.*(?:待审|待确认|没审|等着审|待复核))(?=.*(?:候选|预测|标注))/iu],
    ['查看智能标注待审候选', /(?=.*(?:智能标注|主动学习|指定模型))(?=.*(?:待审|待确认|没审|等着审|待复核))(?=.*(?:候选|预测|标注))/u],
    ['创建训练任务', /(?:建|开|办|发起|新来|想跑|跑一|想训|训个|训一|训练一个).{0,14}(?:训练|模型)|训练任务.{0,8}(?:建一个|建一条|开一个)/u],
    ['查看训练进度', /(?:训练|训练任务).{0,16}(?:进度|状态|跑到哪|跑完|训完|进行到|怎么样了)|(?:看看|查查).{0,12}训得/u],
    ['停止训练任务', /(?:停|中止|终止|取消).{0,16}训练|训练.{0,10}(?:停下来|停掉|中止|终止)/u],
    ['重新训练任务', /(?:重新|再次|重跑|再跑|重训).{0,12}(?:训|模型)|训练任务.{0,10}(?:重来|再跑|重做)/u],
    ['验证训练产物', /(?:检查|校验|验证|验一下|核对).{0,15}(?:训练产物|模型文件|权重文件)/u],
    ['下载训练产物', null],
    [modelImportEntry, modelImportAction],
    ['创建大模型标注', /(?:用|建|发起|开|让).{0,15}(?:大模型|视觉模型|LLM).{0,10}(?:标注|标图|试标)/iu],
    ['创建智能标注', /(?:建|发起|想做|用|做一轮|给我做).{0,14}(?:智能标注|主动学习|指定模型标注)/u],
    ['创建指定模型标注', /(?:指定模型|已有模型|现有模型|自己的模型).{0,15}(?:标注|标图|打标)/u],
    ['查看大模型标注任务', /(?:查|看|找|列).{0,14}(?:大模型|视觉模型|LLM).{0,12}(?:任务|进度|状态)/iu],
    ['重新试标大模型标注', null],
    ['继续大模型标注的批量处理', null],
    ['批量确认大模型标注', null],
    ['批量确认智能标注', null],
    ['继续主动学习下一轮', null],
    ['查看录像状态', /(?:录像|录制).{0,14}(?:状态|还在录|正常|运行|录上)|(?:在不在录|有没有录上)/u],
    ['查看共享设备', /(?:看|列|找|查|有哪些).{0,12}(?:共享|分享).{0,8}(?:设备|摄像头|相机)|共享设备.{0,8}(?:有哪些|清单)/u],
    ['查看可用固件', /(?:固件|RootFS).{0,14}(?:可用|有哪些|版本|有更新)|(?:看|查|列|找).{0,14}(?:固件|RootFS)/iu],
    ['付费开机', null],
    ['查看算力钱包余额', null],
])

export const isGuidedCatalogEntry = entry => starters.has(entry)
// These entry points open a read or a guided form. Entries with no automatic
// starter (wallet, batch approval, download, etc.) remain explicit choices.
export const modelWorkflowEntries = () => [...starters].filter(([,rule])=>rule).map(([entry])=>entry)

const planningOnly = /别|勿|禁止|无[须需]|取消办理|算了|还没决定|只问|了解|只想知道|暂缓|以后|原理|说明|教程|解释|举例|教我|介绍|什么功能|哪些功能|区别|怎么(?!样了)|如何|为什么|如果|假设|假如|或|还是|分别|同时|顺便|然后|以及|并且|还(?:要|想|得)|也(?:要|想)|另一个|再帮我|能做什么|有什么(?:用|功能)|能否(?:直接)?(?:建|创|办)|是否可以|可以.{0,18}吗/u
const changedScope = () => ({data:{answer:'当前页面或账号权限已变化，请重新描述要办理的业务。',tools:[]}})
const unquoted = text => typeof text === 'string' ? text.replace(/[「“"][^」”"]*[」”"]/gu, ' ').trim() : ''
const planningOrRefusal = text => /不|没想|没打算|没让/u.test(text.replace(/够不够|在不在录/g, '')) || planningOnly.test(text)

export function allowsModelImport(text) {
    const question = unquoted(text)
    // “类别” names the required labels file. “类别文件，别导入” must still preserve the second 别.
    const intent = question.replace(/类别/gu, '标签')
        .replace(/分别\s*(?:选择|上传|提供)(?=\s*(?:pt|权重)(?:\s*文件)?\s*(?:和|与|及|以及|、)\s*(?:标签|ya?ml))/giu, '选择')
        .replace(/(pt|权重(?:文件)?)\s*以及\s*(?=标签)/giu, '$1和')
    return modelFiles.test(question) && modelImportAction.test(question)
        && !planningOrRefusal(intent) && !otherModelDestination.test(question) && !importInformationOnly.test(question)
}

export async function startSuggestedWorkflow(response, body, {available, current, start, remember, signal}) {
    if (!current()) return changedScope()
    const proposed = [...new Set(Array.isArray(response.data.workflowStarts) ? response.data.workflowStarts : [])]
    const visible = proposed.filter(entry => isGuidedCatalogEntry(entry) && available(entry))
    if (!visible.length) return {data:{answer:'当前账号的菜单中没有相应的办理入口。',tools:[]}}
    const choices = {...response,data:{...response.data,workflowStarts:visible}}
    if (proposed.length !== 1) return choices
    const entry = visible[0]
    const question = unquoted(body.question)
    const canStart = entry === modelImportEntry ? allowsModelImport(question)
        : !planningOrRefusal(question) && starters.get(entry)?.test(question)
    if (!canStart) return choices
    if (datasetImportEntries.has(entry) && modelFiles.test(question)) return choices

    // Start the original flow with no derived IDs, parameters, approval or previous flow owner.
    const active = () => current() && available(entry)
    if (!active()) return changedScope()
    // Only the native parser can establish which conditions in the original request authorize
    // freezing a package. A model's shorter label cannot carry those conditions across turns.
    const initial = entry === '检查通过后生成训练包' ? '检查数据集能否训练' : entry
    // This hint only selects the visible file picker. Never take it from model output.
    const userWords = body.question.replace(/[「“"][^」”"]*[」”"]/g,' ')
    const pickerMode = entry !== modelImportEntry ? undefined : /\bzip\b|压缩包/i.test(userWords) ? 'zip' :
        /类别文件|类别配置|标签文件|\bya?ml\b/i.test(userWords) ? 'files' : undefined
    const result = await start({question:initial, conversationId:body.conversationId, requestId:body.requestId}, active, pickerMode)
    if (!active()) return changedScope()
    if (!result?.data?.nativeFlow) return choices
    if (response.data.workflowMemoryHandled !== true && remember && mayRememberNativeQuestion(body.question)) {
        try { await remember(body.conversationId, body.question, body.requestId, signal) } catch { /* Preserve the native receipt. */ }
    }
    if (!active()) return changedScope()
    if (initial !== entry) return {...result,data:{...result.data,answer:'先核对数据集的训练条件，生成前请再确认。\n' + result.data.answer}}
    return result
}
