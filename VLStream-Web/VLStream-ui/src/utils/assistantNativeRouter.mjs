// A short follow-up such as “确认” belongs only to the immediately displayed prompt.
// Each router is scoped to one mounted assistant; opaque turn handles are never sent to the model.
export const startsNewAssistantRequest = text => /^(?:请|麻烦)?(?:帮我|给我)?(?:查看|查询|统计|打开|进入|创建|新增|删除|修改|启动|停止(?:训练|录像)|复核|认领|审批|终止|下发|我有多少|有多少|how many|open |create |delete )/i.test(text)

// Send only the initiating utterance. Form answers, URLs, credentials and approval clicks stay out of memory.
export function mayRememberNativeQuestion(text) {
    if (typeof text !== 'string' || text.trim().length < 4 || text.length > 1000) return false
    if (/^(?:确认|确定|同意|取消办理|第\s*\d+|#|\d+$)/.test(text.trim())) return false
    return !/(?:[a-z][a-z0-9+.-]*:\/\/|www\.|https?\b|(?:[a-z0-9-]+\.)+[a-z]{2,}(?:[/?#:\s]|$)|\b(?:\d{1,3}\.){3}\d{1,3}\b|[\r\n]|密码|口令|密钥|令牌|验证码|授权码|私钥|token|bearer|password|passwd|api[ _-]?key|secret|authorization|-----BEGIN|[a-z0-9_/+=-]{40,})/i.test(text)
}

export function createNativeRouter(domains) {
    let previous, sequence = 0
    return async function dispatch(body, lastResult, context) {
        const turn = ++sequence
        const owner = previous?.conversation === body.conversationId && lastResult?.nativeContinuation === previous?.handle
            ? previous?.domain : null
        previous = null
        if (body.boxMove && owner?.id !== 'predictions')
            return {data:{tools:[],answer:'请重新打开要调整的候选原图。'}}
        const requested = body.boxMove ? [] : domains.filter(d => d.starts(body.question))
        if (requested.length > 1) return {data:{tools:[],answer:'这条指令同时匹配多个业务，请先描述其中一项。'}}
        // An explicit new command can start another domain or return to the backend.
        const newIntent = startsNewAssistantRequest(body.question)
        const continuation = !newIntent || owner?.continues?.(body.question, lastResult)
        const domain = requested[0] || (continuation && !body.clarificationId && owner)
        if (!domain) return null
        const live = () => sequence === turn && context.current()
        const resume = domain === owner && (!requested.length || Boolean(domain.continues?.(body.question, lastResult)))
        const result = await domain.run({...body, resume}, {...context,current:live})
        if (!result || !live()) return null
        if (requested.length && !body.clarificationId && context.rememberQuestion && mayRememberNativeQuestion(body.originalQuestion || body.question)) {
            try {
                await context.rememberQuestion(body.conversationId, body.originalQuestion || body.question, body.requestId, context.signal)
            } catch { /* The native operation already has a business receipt. */ }
            if (!live()) return null
        }
        previous = {domain, conversation:body.conversationId, handle:turn}
        return {...result,data:{...result.data,nativeFlow:domain.id,nativeContinuation:turn}}
    }
}
