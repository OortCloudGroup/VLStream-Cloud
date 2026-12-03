import CryptoJS from 'crypto-js'
import HashWorker from '@/utils/datasetHash.worker.js?worker'
import * as api from '@/api/datasetImport'

export function hashFile(file, signal, progress = () => {}, pausedMessage = '已暂停，已上传的分片保留。') {
  return new Promise((resolve, reject) => {
    const worker = new HashWorker()
    const finish = (result, error) => {
      signal.removeEventListener('abort', abort)
      worker.terminate()
      if (error) reject(error)
      else resolve(result)
    }
    const abort = () => finish(null, new Error(pausedMessage))
    signal.addEventListener('abort', abort, { once: true })
    if (signal.aborted) return abort()
    worker.onmessage = ({ data }) => {
      if (data.error) finish(null, new Error(data.error))
      else if (data.sha256) finish(data.sha256)
      else progress('正在校验文件', data.progress * 100)
    }
    worker.onerror = () => finish(null, new Error('文件校验失败，请重试'))
    worker.postMessage(file)
  })
}

export async function uploadDatasetFile({ file, datasetId, annotationFormat, limits, signal, progress = () => {}, current = () => true }) {
  function check() {
    if (signal.aborted || !current()) throw Error('上传已暂停，已上传的分片保留。')
  }
  check()
  if (!file || !Number.isSafeInteger(file.size) || !file.size || file.size > Number(limits.maxFileBytes)) throw Error('文件为空或超过允许容量')
  if (annotationFormat !== 'none' && !/\.zip$/i.test(file.name)) throw Error('带标注的媒体须以 ZIP 归档导入')
  const sha256 = await hashFile(file, signal, progress)
  check()
  const state = await api.beginDatasetUpload({ datasetId, filename: file.name, fileSize: file.size, sha256, annotationFormat, sourceName: 'local' })
  check()
  const job = state.job
  if (['QUEUED', 'PROCESSING', 'COMPLETING', 'COMPLETED', 'PARTIAL'].includes(job.jobState)) return job
  if (job.jobState === 'FAILED') { await api.retryDatasetImport(job.id); return job }
  const chunkSize = Number(job.chunkSize)
  if (!Number.isSafeInteger(chunkSize) || chunkSize <= 0 || job.jobState !== 'UPLOADING') throw Error('上传任务当前状态不支持接收分片')
  const received = new Set(state.parts.map(part => Number(part.partNumber)))
  let uploaded = Number(state.uploadedBytes || 0)
  for (let offset = 0, number = 1; offset < file.size; offset += chunkSize, number++) {
    if (received.has(number)) continue
    const chunk = file.slice(offset, offset + chunkSize)
    const digest = CryptoJS.SHA256(CryptoJS.lib.WordArray.create(new Uint8Array(await chunk.arrayBuffer()))).toString()
    for (let attempt = 1; ; attempt++) {
      check()
      try {
        await api.uploadDatasetPart(job.id, number, chunk, digest, signal, event =>
          progress('正在上传', (uploaded + Math.min(event.loaded, chunk.size)) / file.size * 100))
        break
      } catch (error) { if (attempt >= 3) throw error }
    }
    uploaded += chunk.size
    progress('正在上传', uploaded / file.size * 100)
  }
  check()
  await api.completeDatasetUpload(job.id)
  return job
}
