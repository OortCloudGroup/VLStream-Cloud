import { billingCurrency, paidRunQuoteText, paidRunState, paidRunErrorPresentation } from './computeBillingPresentation.mjs'
import { marketDisplayResources, marketResourceName } from './computeMarketPresentation.js'

const reply = answer => ({ data: { answer, sources: ['VLS 算力市场个人订单'], tools: [] } })
const runIdPattern = /^[A-Za-z0-9][A-Za-z0-9._-]{0,127}$/
const terminal = run => ['COMPLETED', 'CANCELLED'].includes(run.state)
const identifier = raw => raw == null || (typeof raw === 'number' && !Number.isSafeInteger(raw)) ? '' : String(raw)
const quota = value => typeof value === 'string' && /^(0|[1-9]\d*)$/.test(value)
const quoted = /[「“"]([^「」“”"]{1,128})[」”"]/
const cancel = /^(?:取消|取消本次办理|算了|不办了|停止办理|cancel)$/i
const confirmation = {
    quote: '同意查询并报价', start: '确认付费开机', archive: '确认付费开机',
    stop: '确认停止并结算', resume: '确认恢复结算', account: '同意查询余额', accept: '确认付费开机'
}
const types = [
    ['account', /(?:查询|查看|看下|看看|查一下).*(?:算力|钱包|计费).*余额/],
    ['accept', /(?:继续确认|接受|重新核对)(?:原单|订单|开机)?报价/],
    ['watch', /(?:等到|等待|跟踪|等)(?:这笔|本笔|此笔|这个)?(?:算力订单|付费订单|原订单|原单).*(?:开机|运行|关机|停止|结算)/],
    ['archive', /(?:付费恢复归档|恢复(?:原订单|原任务)?归档|取回原任务产物)/],
    ['resume', /(?:恢复|继续|重新授权)(?:原单|订单)?结算/],
    ['stop', /(?:关机|停机|停止并结算|停止(?:这笔|本次|付费|收费)(?:开机|算力|实例|订单))/],
    ['status', /(?:查|核对|列出|查看|看下).*(?:付费订单|算力订单|计费订单|开机订单|原单|原订单|冻结状态|结算状态)/],
    ['start', /(?:(?:付费|收费)开机|(?:租用|启动|开启)(?:一台)?(?:付费|收费)(?:算力|实例|GPU)|(?:算力|实例)(?:开机)?报价)/i],
]

function parseIntent(text) {
    if (/^(?:别|不要|取消|确认|同意)|(?:不要|禁止|无需|别帮我)|(?:怎么|如何|为什么)/.test(text)) return null
    const jobLookup = /^(?:查询|核对|查找)执行轮次\s*#([A-Za-z0-9][A-Za-z0-9._-]{0,127})\s*的归档恢复订单[。？?]?$/u.exec(text)
    if (jobLookup) return {type:'archiveLookup',target:jobLookup[1],original:text}
    const command = text.replace(quoted, ' ')
    const type = types.find(([, pattern]) => pattern.test(command))?.[0]
    // A bare "关机" could target a private node or camera instead of a paid compute order.
    if (!type || (type === 'stop' && !/(?:付费|收费|结算|算力订单|开机订单)/.test(command))) return null
    const target = quoted.exec(text)?.[1] || /(?:#|订单(?:号)?[：:\s]+)([A-Za-z0-9._-]+)/.exec(text)?.[1]
    return { type, target, original: text }
}

export const startsBillingFlow = question => Boolean(parseIntent(String(question || '').trim()))

function matched(options, target, text, names) {
    const all = options.filter(row => names(row).filter(Boolean).some(name => target
        ? name === target : text.includes(name) && !/^-?\d+$/.test(name)))
    return all.length === 1 ? all[0] : null
}

function orderSummary(run) {
    const amount = quota(run.chargedQuota) && run.quotaUnit ? run.chargedQuota + ' ' + run.quotaUnit : '待核实'
    const held = quota(run.remainingQuota) && run.quotaUnit ? run.remainingQuota + ' ' + run.quotaUnit : '待核实'
    let label = paidRunState(run)
    if (terminal(run) && !run.usageId && run.state === 'CANCELLED') label = '未启用的订单已取消'
    else if (terminal(run) && (run.remainingQuota !== '0' || !quota(run.chargedQuota))) label = '订单状态 ' + run.state + '，资金终态待核实'
    return '订单 ' + run.runId + '，实例 #' + run.nodeId + '，' + label +
        '。已结算用量 ' + amount + '，账本观察到的剩余冻结 ' + held + '。' +
        (paidRunErrorPresentation(run)?.message || '')
}

function checkOrder(run, id, nodeId) {
    if (typeof run?.runId !== 'string' || !runIdPattern.test(run.runId) || (id && run.runId !== id)
        || !identifier(run.nodeId) || (nodeId && identifier(run.nodeId) !== nodeId))
        throw Error('订单回执与本次办理对象不一致，请查询原单。')
    return run
}

function quoteSummary(run, source, nodeId) {
    checkOrder(run, null, nodeId)
    const recovery = Boolean(source)
    if (run.state !== 'QUOTED' || !Number.isSafeInteger(run.quoteUntilMs) || run.quoteUntilMs <= Date.now()
        || !quota(run.reserveQuota) || BigInt(run.reserveQuota) <= 0n || !run.quotaUnit
        || (run.archiveRecovery === true) !== recovery
        || (recovery && (run.runId === source || run.archiveRecoverySourceRunId !== source
            || !Array.isArray(run.archiveRecoveryJobIds) || !run.archiveRecoveryJobIds.length
            || !run.archiveRecoveryJobIds.every(job => typeof job === 'string' && job.trim()))))
        throw Error('原单报价资料不完整、已变化或已过期，请查询原单并重新报价。')
    return ['订单 ' + run.runId + '，实例 #' + nodeId + '。', paidRunQuoteText(run),
        '本次计划冻结 ' + run.reserveQuota + ' ' + run.quotaUnit + '（含停机预留），价格币种 ' + run.currency +
            '，运行时限 ' + run.maximumRunSeconds + ' 秒，报价有效至 ' + new Date(run.quoteUntilMs).toLocaleString() + '。',
        recovery ? '本单仅取回原单 ' + source + ' 的产物，涉及任务 ' + run.archiveRecoveryJobIds.join('、') + '。' : '',
        '确认后允许平台冻结并按实际用量扣费，余额在关机对账后释放。回复“确认付费开机”接受本单报价，或回复“取消”。'
    ].filter(Boolean).join('\n')
}

function quoteTerms(run) {
    return JSON.stringify([run.runId, run.nodeId, run.hourlyPrice, run.currency, run.reserveQuota, run.quotaUnit,
        run.maximumRunSeconds, run.quoteUntilMs, run.archiveRecoverySourceRunId, run.archiveRecoveryJobIds])
}

function resourceReady(node) {
    return node.paidAdmissionEnabled === true && !node.operationPending && ['FREE', 'MINE'].includes(node.claimState)
        && (node.powerState === 'STOPPED' || (node.configurationManaged === true && node.provider === 'autodl' && node.powerState === 'UNKNOWN'))
}

export function createAssistantComputeBilling(loadApi, wait = ms => new Promise(resolve => setTimeout(resolve, ms))) {
    let scope
    const reset = () => { scope = null }

    async function handle(body, canAccess, current) {
        if (!canAccess) { reset(); return null }
        if (scope && body.conversationId !== scope.conversation) reset()
        if (scope && body.resume === false) scope.pending = null
        if (scope) {
            try { scope.identity.assertCurrent() } catch { reset() }
        }
        const text = body.question.trim().replace(/[。！!？?]$/, '')
        const start = parseIntent(text)
        if (!start && !scope?.pending) return null
        if (!current() || !body.conversationId) return null
        const api = await loadApi()
        if (!current()) throw Error('当前对话身份已变化。')
        if (!scope) scope = { conversation: body.conversationId, identity: api.captureComputeIdentity() }
        const state = scope
        const check = () => {
            state.identity.assertCurrent()
            if (!current() || scope !== state) throw Error('本次对话已变化，请重新选择订单。')
        }
        if (state.busy) return reply('本次订单请求正在办理，请等待原单回执。')
        if (cancel.test(text)) { state.pending = null; return reply('已取消后续办理。') }
        if (state.pending?.expires < Date.now()) {
            state.pending = null
            if (!start) return reply('上一次预览或报价已经过期，请重新选择订单。')
        }
        if (start) state.pending = { ...start, stage: 'select', expires: Date.now() + 300000 }
        const flow = state.pending
        if (!flow) return null
        if (flow.stage !== 'select' && text !== confirmation[flow.stage === 'quote' ? 'quote' : flow.type]
            && !/^(?:确认执行|确认|confirm)$/i.test(text)) {
            state.pending = null
            return null
        }
        state.busy = true
        try {
            const proof = await api.requireComputePlatformAuthorization()
            check()
            if (!proof || !api.isComputeAuthorizationCurrent(proof)) {
                state.pending = null
                return reply('本次未取得有效的平台算力授权，请完成授权后重新办理。')
            }
            const live = () => {
                check()
                if (!api.isComputeAuthorizationCurrent(proof)) throw Error('算力付款身份已变化，请重新选择。')
            }
            const detail = async (id, node) => {
                live()
                const run = (await api.getComputePaidRun(id)).data
                live()
                return checkOrder(run, id, node)
            }
            if (flow.stage === 'select') {
                const target = start ? flow.target : text.replace(/^#/, '').replace(/^[「“"]|[」”"]$/g, '')
                if (flow.type === 'archiveLookup') {
                    const rows = (await api.listComputePaidRuns()).data
                    live()
                    state.pending = null
                    if (!Array.isArray(rows)) return reply('未取得当前付款人的订单目录。')
                    const sources = [...new Set(rows.filter(row => row.archiveRecoveryAvailable === true &&
                        Array.isArray(row.recoverableJobIds) && row.recoverableJobIds.includes(target))
                        .map(row => row.archiveRecoverySourceRunId || row.runId).filter(value => typeof value === 'string' && runIdPattern.test(value)))]
                    if (sources.length !== 1) return reply('未能为执行轮次 #' + target + ' 核实唯一可恢复的个人原订单。未发起报价。')
                    const original = await detail(sources[0])
                    if (!original.archiveRecoveryAvailable || !Array.isArray(original.recoverableJobIds) || !original.recoverableJobIds.includes(target))
                        return reply('原订单可恢复的执行轮次已变化，请重新查询。未发起报价。')
                    return reply('执行轮次 #' + target + ' 的原订单为 ' + original.runId +
                        '。回复“付费恢复归档「' + original.runId + '」”可核对恢复报价。尚未询价、冻结或开机。')
                }
                if (flow.type === 'account') {
                    const cap = (await api.getComputeBillingCapabilities()).data
                    live()
                    if (!cap?.accountAvailable) { state.pending = null; return reply(cap?.unavailableReason || '当前无法核对平台钱包。') }
                    flow.stage = 'balance'
                    return reply('查询算力钱包时，平台可能为 VLS 保存可撤销的余额查询和 GPU 用量扣费授权。回复“同意查询余额”后读取可用及冻结额度。')
                }
                if (flow.type === 'start') {
                    const response = await api.listComputeMarket()
                    live()
                    if (!Array.isArray(response.data)) throw Error('算力市场目录暂不可用。')
                    const nodes = marketDisplayResources(response.data).filter(row => row.billingType === 'POINTS' && identifier(row.id))
                    const node = matched(nodes, target, flow.original, row => [identifier(row.id), row.name, marketResourceName(row)])
                    if (!node) return reply('请选择要报价的收费算力，回复完整名称或 #编号。\n' +
                        (nodes.map(row => marketResourceName(row) + ' #' + row.id).join('\n') || '当前目录没有收费实例。'))
                    if (!resourceReady(node)) { state.pending = null; return reply(node.paidUnavailableReason || '该实例暂不接受新的付费开机。') }
                    flow.node = identifier(node.id)
                } else {
                    let id = target
                    if (!id && state.lastId && /原单|原订单|刚才|这笔|这单/.test(flow.original)) id = state.lastId
                    if (!id) {
                        const rows = (await api.listComputePaidRuns()).data
                        live()
                        if (!Array.isArray(rows)) throw Error('个人订单列表暂不可用。')
                        const row = matched(rows, '', flow.original, run => [run.runId])
                        if (!row) return reply((rows.length ? '请回复要办理的订单号。\n' + rows.slice(0, 20).map(run => orderSummary(run)).join('\n') : '当前没有可见的个人付费订单。'))
                        id = row.runId
                    }
                    if (!runIdPattern.test(id)) return reply('请提供完整的个人算力订单号。')
                    const run = await detail(id)
                    flow.node = identifier(run.nodeId)
                    flow.id = state.lastId = run.runId
                    if (flow.type === 'accept' && run.state === 'QUOTED') {
                        flow.source = run.archiveRecoverySourceRunId
                        const preview = quoteSummary(run, flow.source, flow.node)
                        Object.assign(flow, { terms: quoteTerms(run), stage: 'commit', expires: run.quoteUntilMs })
                        return reply(preview)
                    }
                    if (flow.type === 'watch') {
                        state.pending = null
                        let snapshot = run
                        const waitingForStart = /开机|运行/.test(flow.original)
                        while (!terminal(snapshot) && !snapshot.settlementAuthorizationRequired
                            && !(waitingForStart && snapshot.state === 'RUNNING') && snapshot.state !== 'QUOTED') {
                            await wait(5000)
                            snapshot = await detail(id, flow.node)
                        }
                        return reply(orderSummary(snapshot) + (snapshot.settlementAuthorizationRequired
                            ? ' 原付款人可回复“恢复原单结算”继续授权。' : ''))
                    }
                    if (['status', 'accept'].includes(flow.type) || (terminal(run) && flow.type !== 'archive')) {
                        state.pending = null
                        return reply(orderSummary(run))
                    }
                    if (flow.type === 'resume' && !(run.physicallyStopped && run.settlementAuthorizationRequired)) {
                        state.pending = null
                        return reply(orderSummary(run) + ' 此单当前没有需要重新授权的结算。')
                    }
                    if (flow.type === 'archive' && !run.archiveRecoveryAvailable) {
                        state.pending = null
                        return reply(orderSummary(run) + ' 当前没有可恢复的归档。')
                    }
                    if (flow.type === 'archive') flow.source = run.archiveRecoverySourceRunId || id
                }
                flow.stage = ['start', 'archive'].includes(flow.type) ? 'quote' : 'commit'
                if (flow.stage === 'quote') return reply('为实例 #' + flow.node + (flow.source ? ' 的原单 ' + flow.source + ' 恢复归档' : '') +
                    '准备报价需要查询平台钱包余额。平台可能保存可在平台撤销的余额查询与按用量扣费授权。报价后会列出价格、冻结额度和有效期，接受该单报价后才开始冻结。回复“同意查询并报价”继续。')
                return reply('订单 ' + flow.id + '，实例 #' + flow.node + '。' + (flow.type === 'resume'
                    ? '将重新授权处理该原单的结算，按已确认用量扣费并释放剩余额度。回复“确认恢复结算”继续。'
                    : '将结束本单任务并按策略等待产物回存。实际关机前仍可能计费，关机对账后释放未消费冻结。回复“确认停止并结算”继续。'))
            }
            if (flow.stage === 'balance') {
                state.pending = null
                const account = (await api.checkComputeBillingAccount()).data
                live()
                if (!account?.quotaUnit || !quota(account.heldQuota) || !quota(account.availableQuota)
                    || !/^[A-Z]{3}$/.test(account.currency)) throw Error('钱包余额或换算口径尚未确认。')
                return reply('当前可用 ' + account.availableQuota + ' ' + account.quotaUnit + '（' +
                    billingCurrency(account.availableQuota, account.numerator, account.denominator) + ' ' + account.currency +
                    '），已冻结 ' + account.heldQuota + ' ' + account.quotaUnit + '。')
            }
            if (flow.stage === 'quote') {
                const cap = (await api.getComputeBillingCapabilities()).data
                live()
                if (!cap?.paidAdmissionEnabled) { state.pending = null; return reply(cap?.unavailableReason || '当前未开放新的付费算力订单。') }
                // Consume the query permission before the POST. An uncertain answer is reconciled
                // against the payer's orders; retrying a chat turn must never create another quote.
                state.pending = null
                let run
                try {
                    run = (flow.type === 'archive' ? await api.quoteComputeArchiveRecovery(flow.id) : await api.quoteComputePaidRun(flow.node)).data
                } catch (error) {
                    live()
                    return reply('未取得有效报价。' + (error.data?.msg || '请先查询个人算力订单核对本次报价。'))
                }
                live()
                checkOrder(run, null, flow.node)
                state.lastId = run.runId
                const preview = quoteSummary(run, flow.source, flow.node)
                state.pending = { ...flow, id: run.runId, terms: quoteTerms(run), stage: 'commit', expires: run.quoteUntilMs }
                return reply(preview)
            }
            const original = await detail(flow.id, flow.node)
            live()
            state.pending = null
            if (flow.terms) {
                if (original.state !== 'QUOTED') return reply(orderSummary(original))
                quoteSummary(original, flow.source, flow.node)
                if (quoteTerms(original) !== flow.terms) return reply('原单的报价条件已变化，该确认已失效。')
            } else if (terminal(original) || (flow.type === 'resume' && !original.settlementAuthorizationRequired)) {
                return reply(orderSummary(original))
            }
            state.lastId = flow.id
            try {
                const response = flow.terms ? await api.acceptComputePaidRun(flow.id)
                    : flow.type === 'resume' ? await api.resumeComputeSettlement(flow.id) : await api.stopComputePaidRun(flow.id)
                live()
                checkOrder(response.data, flow.id, flow.node)
            } catch (error) {
                live()
                // Look up the identical run even if the response was lost after the action.
                const originalStatus = await detail(flow.id, flow.node).catch(() => null)
                live()
                return reply('本次提交结果需核对原单 ' + flow.id + '。' + (error.data?.msg || '') +
                    (originalStatus ? '\n' + orderSummary(originalStatus) : ' 暂未取得该单状态。'))
            }
            const result = await detail(flow.id, flow.node)
            return reply(orderSummary(result) + (terminal(result) ? '' : ' 可回复“查询原单”查看后续进度。'))
        } finally { state.busy = false }
    }
    handle.reset = reset
    return handle
}
