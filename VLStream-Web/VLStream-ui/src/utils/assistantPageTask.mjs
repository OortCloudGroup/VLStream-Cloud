// One user goal at a time. Page controls are resolved again after every step.
export function createPageTask({ question, singleStep, plan, perform, current, previewId }) {
    const replies = [], history = [], seen = new Set()
    let phase = 'planning', proposal, approval

    function answer(message, extra = {}) {
        return { tools: [], answer: message, ...extra }
    }
    function stop(message) {
        phase = 'done'
        proposal = null
        return answer(message)
    }
    function ask(message, prompt = message) {
        phase = 'asking'
        history.push(('询问：' + prompt).slice(0, 300))
        return answer(message, { action: 'ask_page' })
    }
    async function advance(signal, input, confirmedId) {
        const live = () => current() && !signal.aborted
        if (!live() || phase === 'done') return stop('页面办理已结束。')
        if (phase === 'asking') {
            if (!input?.trim()) return ask('请补充本次办理所需的信息。')
            if (replies.length >= 12) return stop('已保留已执行的步骤。请缩小办理目标后继续。')
            replies.push(input.trim())
        }
        let step
        if (phase === 'confirming') {
            if (!confirmedId || confirmedId !== approval) return stop('操作预览已变化，请重新描述。')
            step = proposal
            approval = null
            proposal = null
        }
        phase = 'planning'
        const updates = []
        const report = message => [...updates, message].filter(Boolean).join('\n')
        while (live() && history.length < 16) {
            if (!step) {
                step = singleStep || await plan({ question, replies: [...replies], history: [...history] }, signal)
                if (!live()) break
                if (!step || step.kind === 'stop') return stop(report(history.length
                    ? '本轮没有可核实的后续步骤。' : '当前页面没有匹配这项请求的可用操作。'))
                if (step.kind === 'ask') return ask(report(step.label), step.label)
                if (step.kind === 'notice') return stop(report(step.summary))
                if (seen.has(step.key || step.summary)) return stop(report('该步骤已经执行过，请先核对上一次的业务结果。'))
                if (step.requiresConfirmation) {
                    phase = 'confirming'
                    proposal = step
                    approval = previewId()
                    return answer(report('请核对本次页面操作。'), {
                        action: 'confirm_page', preview: { id: approval, summary: step.summary },
                    })
                }
            }
            const key = step.key || step.summary
            // Record before dispatch: a lost response must never cause an automatic replay.
            seen.add(key)
            const result = await perform(step, signal, live)
            if (!live()) break
            history.push((step.historyLabel || step.summary).slice(0, 300))
            if (result.message) updates.push(result.message)
            if (singleStep || result.terminal) return stop(report(''))
            if (result.question) {
                return ask(report(result.question), result.question)
            }
            step = null
        }
        return stop(report(live() ? '已达到本轮页面步骤上限，请核对进度。' : '办理页面或登录身份已变化。'))
    }
    return { advance, get phase() { return phase }, get approval() { return approval } }
}
