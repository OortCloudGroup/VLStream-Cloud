export const pairKey = (modelId, deviceId) => JSON.stringify([String(modelId), String(deviceId)])

const REVIEW_STATES = {
  WAITING: { tone: 'pending', label: '等待端侧确认后激活复核' },
  APPLIED: { tone: 'success', label: '云端复核已激活' },
  CONFLICT: { tone: 'warning', label: '复核未应用（设备复核配置已变更，端侧模型已生效）' },
  FAILED: { tone: 'warning', label: '复核未应用（请前往设备复核重新配置，端侧模型已生效）' }
}

export function describeReviewState(reviewState, taskState) {
  if (!reviewState || !REVIEW_STATES[reviewState]) return null
  if (taskState === 'FAILED') {
    return { state: reviewState, tone: 'muted', label: '端侧未部署成功，复核未激活' }
  }
  if (taskState !== 'SUCCESS' && reviewState !== 'WAITING') {
    return { state: reviewState, tone: 'pending', label: '等待核实设备部署与复核状态' }
  }
  return { state: reviewState, ...REVIEW_STATES[reviewState] }
}

export function shouldPollAttempt(item) {
  if (!item?.requestId) return false
  if (['pending', 'uncertain'].includes(item.state)) return true
  return item.state === 'success' && item.reviewState === 'WAITING'
}

export function attemptResult(data) {
  if (!data?.requestId || !data?.state) throw new Error('未收到完整下发任务结果，请核实原请求')
  const labels = {
    CREATED: '任务已创建，等待发送', PUBLISHED: '任务已提交，等待设备部署', RECEIVED: '设备已接收',
    DOWNLOADING: '设备正在下载', DOWNLOADED: '下载完成，等待部署', VERIFYING: '设备正在校验',
    DEPLOYING: '设备正在部署', SUCCESS: '设备部署成功', FAILED: '下发失败', UNKNOWN: '结果未确认，请核实原任务'
  }
  const state = data.state === 'SUCCESS' ? 'success' : data.state === 'FAILED' ? 'failed' : data.state === 'UNKNOWN' ? 'uncertain' : 'pending'
  const review = describeReviewState(data.reviewState, data.state)
  return {
    ...data, state, taskState: data.state, retryable: data.state === 'FAILED' && data.retryable === true,
    message: data.message || labels[data.state] || labels.UNKNOWN,
    ...(review ? { reviewStatus: review.tone, reviewMessage: data.reviewMessage || review.label } : {})
  }
}
