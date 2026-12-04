import test from 'node:test'
import assert from 'node:assert/strict'
import { confirmedReviewId, followupReviewId, reviewFollowupQuestion, listedReviewCheck } from '../src/utils/assistantIncidentFollowup.mjs'

test('delivery follow-up uses the exact server-returned event ID and cannot initiate a retry',()=>{
    const previous={result:{deliveryEventId:'9123456789012345678'}}
    assert.equal(reviewFollowupQuestion('现在上报成功了吗？',previous),'查询事件 9123456789012345678 的上报状态')
    assert.equal(reviewFollowupQuestion('为什么上报失败？',previous),'查询事件 9123456789012345678 的上报状态')
    assert.equal(reviewFollowupQuestion('再上报一次',previous),null)
    assert.equal(reviewFollowupQuestion('现在上报成功了吗？',{result:{answer:'事件 123'}}),null)
})

test('binds explicit manual decisions only to the immediately identified review task', () => {
    const turn = { result:{ reviewTaskId:'9123456789012345678' } }
    for (const q of ['判为误报', '请把这条告警人工改判为误报。']) {
        assert.equal(reviewFollowupQuestion(q,turn), '复核任务 9123456789012345678 人工判定为误报')
    }
    assert.equal(reviewFollowupQuestion('确认为真实告警',turn), '复核任务 9123456789012345678 人工判定为真实告警')
    for (const q of ['不要判为误报','能判为误报吗？','判为误报然后关闭工单','复核任务 31 判为误报']) {
        assert.equal(reviewFollowupQuestion(q,turn), null)
    }
    assert.equal(reviewFollowupQuestion('判为误报',{result:{preview:{id:'review-test'}}}), null)
})

test('tracks the review receipt task ID without reading IDs out of free text', () => {
    const reviewTaskId = confirmedReviewId('review-uuid', {resourceId:'891',message:'告警 123'})
    assert.equal(followupReviewId('结果出来了吗？', {reviewTaskId}), '891')
    assert.equal(followupReviewId('刚才的复核进度如何', {result:{reviewTaskId}}), '891')
    assert.equal(confirmedReviewId('workorder-uuid', {resourceId:'891'}), null)
    assert.equal(confirmedReviewId('review-uuid', {message:'复核任务 891'}), null)
    assert.equal(followupReviewId('结果出来了吗？', {operation:'已取消操作'}), null)
    assert.equal(followupReviewId('训练结果出来了吗？', {reviewTaskId}), null)
    assert.equal(followupReviewId('复核结果呢？然后删除事件', {reviewTaskId}), null)
})

test('another ordinal inherits only an eligibility check bound to the same event list',()=>{
    const prior={reviewListSnapshot:'first'}
    assert.equal(listedReviewCheck('第一条告警能做视觉复核吗？','first'), '第一条告警能做视觉复核吗？')
    assert.equal(listedReviewCheck('那第二条呢？','first',prior),'第二条告警能做视觉复核吗？')
    for(const [q,s,p] of [['那第二条呢？','next',prior],['那第二条呢？','first',{}],['那第二条呢？',null,prior],['立即复核第二条告警','first',prior],['那第二条呢？然后提交','first',prior]]) assert.equal(listedReviewCheck(q,s,p),null)
})
