import test from 'node:test'
import assert from 'node:assert/strict'
import { createPageTask } from '../src/utils/assistantPageTask.mjs'

const signal = new AbortController().signal
const goal = '创建一条区域配置并保存'
const fill = { kind: 'fill', summary: '填写区域', key: 'region:north' }
const save = { kind: 'click', summary: '保存区域配置', key: 'save:north', requiresConfirmation: true }

test('continues the same goal after clarification, then waits for approval and shows the page receipt', async () => {
    const actions = []
    const task = createPageTask({
        question: goal, current: () => true, previewId: () => 'specific-preview',
        plan({ question, replies, history }) {
            assert.equal(question, goal)
            if (!replies.length) return { kind: 'ask', label: '哪个区域？' }
            assert.equal(replies[0], '北区')
            assert.ok(history.includes('询问：哪个区域？'))
            return actions.length ? save : fill
        },
        perform(step) {
            actions.push(step.key)
            return { message: step === save ? '业务页面提示：保存成功' : '已填写区域。', terminal: step === save }
        },
    })
    assert.equal((await task.advance(signal)).action, 'ask_page')
    const preview = await task.advance(signal, '北区')
    assert.equal(preview.preview.id, task.approval)
    assert.deepEqual(actions, [fill.key])
    assert.equal((await task.advance(signal, null, preview.preview.id)).answer, '业务页面提示：保存成功')
    await task.advance(signal, null, preview.preview.id)
    assert.deepEqual(actions, [fill.key, save.key])
})

test('does not apply a revoked plan or a stale confirmation', async () => {
    let live = true, executed = 0
    const options = { question: goal, current: () => live, previewId: () => 'new',
        perform() { executed++ }, plan: () => save }
    const stale = createPageTask(options)
    await stale.advance(signal)
    await stale.advance(signal, null, 'old')
    const task = createPageTask({ ...options, plan() { live = false; return fill } })
    await task.advance(signal)
    assert.equal(executed, 0)
})

test('an unchanged action cannot be replayed and a planner stop cannot invent success', async () => {
    let executed = 0
    const options = { question: goal, current: () => true, plan: () => fill, previewId: () => '1',
        perform() { executed++; return { message: '已尝试填写。', terminal: false } } }
    const repeated = await createPageTask(options).advance(signal)
    assert.equal(executed, 1)
    assert.match(repeated.answer, /已经执行过/)
    const stopped = await createPageTask({ ...options, plan: () => ({ kind: 'stop', label: '训练已完成' }) }).advance(signal)
    assert.doesNotMatch(stopped.answer, /训练已完成/)
})
