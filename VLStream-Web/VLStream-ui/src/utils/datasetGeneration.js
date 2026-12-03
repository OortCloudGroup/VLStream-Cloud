import request from '@/utils/request'

// Each HTTP request stays short. Long CPU/storage work is performed by the backend worker.
export async function generateTrainingDataset(id, isCancelled = () => false) {
  const base = `/vlsAlgorithmAnnotation/${String(id)}`
  let response = await request.post(`${base}/save-dataset-async`, undefined, { silentError: true })
  return waitForResult(base, response, isCancelled)
}

export async function viewTrainingDatasetReport(id, isCancelled = () => false) {
  const base = `/vlsAlgorithmAnnotation/${String(id)}`
  const response = await request.get(`${base}/dataset-generation-report`, { silentError: true })
  return waitForResult(base, response, isCancelled)
}

export async function checkTrainingReadiness(id, generateIfReady, isCancelled = () => false) {
  const base = `/vlsAlgorithmAnnotation/${String(id)}`
  const response = await request.post(`${base}/training-readiness`, undefined, { params: { generateIfReady }, silentError: true })
  return waitForResult(base, response, isCancelled)
}

export async function generateCheckedDataset(id, checkId, isCancelled = () => false) {
  const base = `/vlsAlgorithmAnnotation/${String(id)}`
  const response = await request.post(`${base}/training-readiness/${encodeURIComponent(checkId)}/generate`, undefined, { silentError: true })
  return waitForResult(base, response, isCancelled)
}

export async function readTrainingJob(id, jobId, isCancelled = () => false) {
  const base = `/vlsAlgorithmAnnotation/${String(id)}`
  const response = await request.get(`${base}/dataset-generation/${encodeURIComponent(jobId)}`, { silentError: true })
  if (response.data?.jobId !== jobId) throw new Error('返回的任务编号已变化，请核对原项目')
  return waitForResult(base, response, isCancelled)
}

async function waitForResult(base, response, isCancelled) {
  const jobId = response.data?.jobId
  while (['QUEUED', 'RUNNING'].includes(response.data?.status)) {
    if (isCancelled()) throw new Error('页面已关闭，后台操作继续执行')
    await new Promise(resolve => setTimeout(resolve, 2000))
    if (isCancelled()) throw new Error('页面已关闭，后台操作继续执行')
    if (!jobId) throw new Error('任务回执缺少编号，请核对原项目')
    try {
      response = await request.get(`${base}/dataset-generation/${encodeURIComponent(jobId)}`, { silentError: true })
    } catch (error) {
      if (!error.response && /network|timeout|fetch|connection|网络|超时/i.test(error.message || '')) error.datasetJobId = jobId
      throw error
    }
    if (response.data?.jobId !== jobId) throw new Error('返回的任务编号已变化，请核对原项目')
  }
  if (response.data?.status === 'FAILED') throw new Error(response.data.message || '训练数据包生成失败')
  return response
}
