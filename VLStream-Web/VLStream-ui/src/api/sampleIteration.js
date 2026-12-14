import request from '@/utils/request'

const call = async (id, path, options = {}) => {
  const result = await request({ url: `/vlsData/projects/${id}/iteration/${path}`, ...options })
  if (result.code !== 200 || result.success === false) throw new Error(result.msg || '操作失败')
  return result.data
}

export const augment = (id, data) => call(id, 'augment', { method: 'post', data })
export const markReturns = (id, data) => call(id, 'returns', { method: 'post', data })
export const uploadCandidate = (id, file, kind) => {
  const data = new FormData()
  data.append('file', file)
  data.append('kind', kind)
  return call(id, 'upload', { method: 'post', data, headers: { 'Content-Type': 'multipart/form-data' } })
}
export const syntheticList = (id, params) => call(id, 'synthetic', { params })
export const reviewSynthetic = (id, reviewId, data) => call(id, `synthetic/${reviewId}`, { method: 'post', data })
export const returnStats = id => call(id, 'quality')
export const trainingRuns = id => call(id, 'runs')
export const compareRuns = (id, before, after) => call(id, 'compare', { params: { before, after } })
