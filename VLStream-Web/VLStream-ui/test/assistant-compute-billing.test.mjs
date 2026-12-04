import test from 'node:test'
import assert from 'node:assert/strict'
import { createAssistantComputeBilling } from '../src/utils/assistantComputeBilling.mjs'

function fixture(wait) {
    const history = []
    const nodes = [
        { id: '-6000', name: '官方实例', billingType: 'POINTS', paidAdmissionEnabled: true, claimState: 'FREE', powerState: 'STOPPED' },
        { id: 22, name: '免费实例', billingType: 'FREE' }
    ]
    let identity = 1
    const run = { runId: 'order-1', nodeId: '-6000', state: 'QUOTED', reserveQuota: '9007199254740993',
        hourlyPrice: '13.00', currency: 'CNY', quotaUnit: 'quota', quoteUntilMs: Date.now() + 120000,
        maximumRunSeconds: 300, chargedQuota: '0', remainingQuota: null, archiveRecovery: false }
    const api = {
        captureComputeIdentity: () => {
            const atStart = identity
            return { assertCurrent() { assert.equal(identity, atStart) } }
        },
        requireComputePlatformAuthorization: async () => identity,
        isComputeAuthorizationCurrent: proof => identity === proof,
        getComputeBillingCapabilities: async () => ({ data: { paidAdmissionEnabled: true } }),
        listComputeMarket: async () => ({ data: nodes }),
        listComputePaidRuns: async () => ({ data: [run] }),
        getComputePaidRun: async id => {
            history.push('get:' + id)
            return { data: { ...run } }
        },
        quoteComputePaidRun: async node => { history.push('quote:' + node); return { data: { ...run } } },
        acceptComputePaidRun: async id => { history.push('accept:' + id); run.state = 'STARTING'; return { data: { ...run } } },
        stopComputePaidRun: async id => { history.push('stop:' + id); run.state = 'STOPPING'; return { data: { ...run } } },
        resumeComputeSettlement: async id => { history.push('resume:' + id); run.state = 'COMPLETED'; return { data: { ...run } } }
    }
    const handler = createAssistantComputeBilling(async () => api, wait)
    let convo = 'a'
    const send = async question => (await handler({ question, conversationId: convo }, true, () => true))?.data.answer
    const prepare = async () => {
        await send('请帮我给「官方实例」付费开机')
        return send('同意查询并报价')
    }
    return { api, history, run, send, prepare, changeActor: () => identity++, newChat: () => { convo = 'b' } }
}

test('quotes only after consent, keeps quota exact, rechecks the exact order and shows its observed state', async () => {
    const f = fixture()
    assert.match(await f.send('付费开机'), /官方实例/)
    assert.match(await f.send('#-6000'), /钱包余额/)
    assert.deepEqual(f.history, [])
    const quote = await f.send('同意查询并报价')
    assert.match(quote, /9007199254740993 quota/)
    assert.match(quote, /CNY.*300 秒.*报价有效至/)
    assert.match(await f.send('确认付费开机'), /order-1.*厂商开机处理中/)
    assert.deepEqual(f.history, ['quote:-6000', 'get:order-1', 'accept:order-1', 'get:order-1'])
    assert.equal(await f.send('确认付费开机'), undefined)
    f.run.state = 'RUNNING'
    assert.match(await f.send('查询原单'), /实例运行中/)
})

test('expired or changed quote, change of actor/chat, or different confirmation never accept payment', async () => {
    for (const change of [f => f.changeActor(), f => f.newChat(), f => { f.run.quoteUntilMs = Date.now() - 1 },
        f => { f.run.reserveQuota = '444' }]) {
        const f = fixture()
        await f.prepare()
        change(f)
        await f.send('确认付费开机').catch(() => {})
        assert.ok(!f.history.some(call => call.startsWith('accept:')))
    }
    const f = fixture()
    await f.prepare()
    await f.send('确认停止并结算')
    assert.ok(!f.history.some(call => call.startsWith('accept:')))
})

test('lost paid acceptance reads original order and never replays a charge or stop', async () => {
    const f = fixture()
    await f.prepare()
    f.api.acceptComputePaidRun = async id => {
        f.history.push('accept:' + id)
        f.run.state = 'FUNDING'
        throw Error('lost response')
    }
    assert.match(await f.send('确认付费开机'), /正在预冻结/)
    assert.equal(await f.send('确认执行'), undefined)
    assert.match(await f.send('查询原单'), /order-1/)
    assert.equal(f.history.filter(call => call.startsWith('accept:')).length, 1)
})

test('stop and settlement remain separate from released funds; watching queries only the same run', async () => {
    let waits = 0
    const f = fixture(async () => {
        waits++
        Object.assign(f.run, { state: 'COMPLETED', remainingQuota: '0', chargedQuota: '42', usageId: 'usage-1' })
    })
    f.run.state = 'RUNNING'
    assert.match(await f.send('请停止并结算订单「order-1」'), /实际关机前/)
    assert.match(await f.send('确认停止并结算'), /关机处理中/)
    assert.match(await f.send('等待原单结算'), /已停止并完成结算.*42 quota.*0 quota/)
    assert.equal(waits, 1)
    assert.equal(f.history.filter(call => call.startsWith('stop:')).length, 1)
    assert.ok(f.history.every(call => call.endsWith(':order-1')))
})

test('archive recovery requires a new bound quote with an explicit list of original jobs', async () => {
    const f = fixture()
    const source = { ...f.run, runId: 'source-1', state: 'COMPLETED', archiveRecoveryAvailable: true }
    f.api.getComputePaidRun = async id => ({ data: id === source.runId ? source : f.run })
    f.api.quoteComputeArchiveRecovery = async id => {
        assert.equal(id, 'source-1')
        Object.assign(f.run, { archiveRecovery: true, archiveRecoverySourceRunId: id, archiveRecoveryJobIds: ['job-1'] })
        return { data: f.run }
    }
    await f.send('帮我恢复归档「source-1」')
    assert.match(await f.send('同意查询并报价'), /原单 source-1.*job-1/)
    f.run.archiveRecoveryJobIds = ['job-2']
    assert.match(await f.send('确认付费开机'), /报价条件已变化/)
    assert.ok(!f.history.some(call => call.startsWith('accept:')))
})

test('resume a still-valid existing quote by id without requesting a second quote', async () => {
    const f = fixture()
    assert.match(await f.send('接受报价「order-1」'), /9007199254740993/)
    assert.match(await f.send('确认付费开机'), /厂商开机处理中/)
    assert.equal(f.history.filter(call => call.startsWith('quote:')).length, 0)
})

test('the account grant is requested explicitly before any balance API and never spends funds', async () => {
    const f = fixture()
    f.api.getComputeBillingCapabilities = async () => ({data: {accountAvailable: true}})
    f.api.checkComputeBillingAccount = async () => {
        f.history.push('account')
        return {data: {availableQuota: '1000', heldQuota: '200', quotaUnit: 'quota', numerator: '100', denominator: '1', currency: 'CNY'}}
    }
    assert.match(await f.send('帮我查看钱包余额'), /可撤销/)
    assert.deepEqual(f.history, [])
    assert.match(await f.send('同意查询余额'), /1000 quota（10 CNY），已冻结 200 quota/)
    assert.deepEqual(f.history, ['account'])
})

test('a paused training job finds its own original order without requesting a quote or reserving funds',async()=>{
    const f=fixture(),target='job-100',question='查询执行轮次 #job-100 的归档恢复订单'
    Object.assign(f.run,{state:'COMPLETED',archiveRecoveryAvailable:true,recoverableJobIds:[target]})
    const older={...f.run,runId:'prior-attempt',archiveRecoverySourceRunId:f.run.runId}
    const other={...f.run,runId:'another-order',recoverableJobIds:['job-1000']}
    f.api.listComputePaidRuns=async()=>({data:[older,other,f.run]})
    assert.match(await f.send(question),/付费恢复归档「order-1」/)
    assert.deepEqual(f.history,['get:order-1'])
    f.api.listComputePaidRuns=async()=>({data:[older,{...other,recoverableJobIds:[target]}]})
    assert.match(await f.send(question),/未能.*唯一/)
    f.run.recoverableJobIds=[]
    f.api.listComputePaidRuns=async()=>({data:[older]})
    assert.match(await f.send(question),/已变化/)
    assert.deepEqual(f.history,['get:order-1','get:order-1'])
})
