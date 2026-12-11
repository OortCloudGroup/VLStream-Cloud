import request from '@/utils/request'

const call = async (path = '', method = 'get', data, params, signal, options) => {
  const response = await request({ url: `/vlsData/smart-annotation${path}`, method, data, params, signal, ...options })
  if (response.code !== 200 || response.success === false) throw new Error(response.msg || '智能标注操作失败')
  return response.data
}

export const listSmartTasks = (params, signal) => call('', 'get', undefined, params, signal)
export const smartOptions = (datasetId, forActiveLearning = false) =>
  call(`/options/${datasetId}`, 'get', undefined, forActiveLearning ? { forActiveLearning: true } : undefined)
export const listSmartLlmProviders = () => call('/llm/providers')
export const listSmartLlmModels = providerId => call(`/llm/providers/${encodeURIComponent(providerId)}/models`)
export const createSmartTask = data => call('', 'post', data)
export const getSmartTask = (id, signal, options) => call(`/${id}`, 'get', undefined, undefined, signal, options)
export const smartPredictions = (id, params, signal) => call(`/${id}/predictions`, 'get', undefined, params, signal)
export const getSmartPrediction = (id, candidateId, signal) => call(`/${id}/predictions/${candidateId}`, 'get', undefined, undefined, signal)
export async function fetchSmartPredictionImage(id, candidateId, signal) {
  const blob = await request({
    url: `/vlsData/smart-annotation/${id}/predictions/${candidateId}/content`,
    method: 'get',
    responseType: 'blob',
    signal
  })
  if (!(blob instanceof Blob) || !blob.size || blob.type.includes('json')) {
    throw new Error('图片读取失败')
  }
  return blob
}
export const reviewSmartPrediction = (id, candidateId, data) => call(`/${id}/predictions/${candidateId}`, 'post', data)
export const confirmSmartBatch = (id, ids) => call(`/${id}/confirm`, 'post', { ids })
export const confirmAllSmartPredictions = (id, expectedRoundId) => call(`/${id}/confirm-all`, 'post', undefined,
  expectedRoundId ? { expectedRoundId } : undefined)
export const nextSmartRound = (id, expectedRoundId) => call(`/${id}/next`, 'post', undefined,
  expectedRoundId ? { expectedRoundId } : undefined)
export const continueSmartLlm = (id, data) => call(`/${id}/continue-llm`, 'post', data)
export const rerunSmartLlmPilot = (id, data) => call(`/${id}/rerun-llm-pilot`, 'post', data)
export const finishSmartTask = (id, expectedReviewRevision) => call(`/${id}/finish`, 'post', undefined, typeof expectedReviewRevision === 'string' ? { expectedReviewRevision, versionReceipt:true } : undefined)
export const retrySmartTask = id => call(`/${id}/retry`, 'post')
export const cancelSmartTask = id => call(`/${id}/cancel`, 'post')
export const smartTaskLogs = id => call(`/${id}/logs`)
