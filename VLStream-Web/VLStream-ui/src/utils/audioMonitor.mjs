import { AUDIO_EXTENSIONS, AUDIO_TASK_TYPES } from './algorithmTaxonomy.mjs'

const states = {
  RUNNING: '运行中', NO_AUDIO: '无音频轨', NO_AUDIO_TRACK: '无音频轨', RECONNECTING: '重连中',
  STARTING: '准备中', PREPARING: '准备中', PENDING: '准备中', SIMULATION: '待模拟测试',
  WAITING_SIMULATION: '待模拟测试', READY_SIMULATION: '待模拟测试', DISABLED: '已停用', STOPPED: '已停用', ERROR: '异常', FAILED: '异常'
}

export function audioStateLabel(rule) {
  if (rule.enabled === false) return '已停用'
  return states[rule.runtimeState] || (rule.sourceMode === 'SIMULATION' ? '待模拟测试' : '准备中')
}

export function isMonitorSource(value) {
  try {
    return (typeof value === 'string' ? JSON.parse(value) : value)?.source === 'AUDIO_MONITOR'
  } catch {
    return false
  }
}

export const hasEventAudio = row => Boolean(row?.audioUrl || row?.audioMediaId || row?.audio?.length)
export const isAudioEvent = row => hasEventAudio(row) || Boolean(row?.audioMonitorEventId) || isMonitorSource(row?.eventData)

export function formatConfidence(value) {
  if (value == null || String(value).trim() === '' || !Number.isFinite(Number(value))) return '—'
  return (Number(value) * 100).toFixed(1) + '%'
}

export function formatSeconds(value) {
  if (value == null || String(value).trim() === '' || !Number.isFinite(Number(value))) return '—'
  return String(Number(Number(value).toFixed(2)))
}

export const audioTaskType = category => AUDIO_TASK_TYPES.find(task => task.categories.includes(category))?.value
export const validAudioFile = (file, maxBytes = 500 * 1024 * 1024) => Boolean(file?.size && file.size <= maxBytes &&
  AUDIO_EXTENSIONS.includes(file.name.split('.').pop().toLowerCase()))

export function buildAudioRulePayload(form) {
  const wake = form.taskType === 'speech_wakeup'
  return {
    name: form.name.trim(), sourceMode: form.sourceMode,
    grantId: form.sourceMode === 'CAMERA' ? form.grantId : null,
    algorithmId: String(form.algorithmId), modelId: String(form.modelId),
    keywordsText: wake ? form.keywordsText.trim() : '',
    targetLabels: wake ? '' : form.targetLabels.trim(),
    confidence: form.confidence, cooldownSeconds: form.cooldownSeconds,
    preSeconds: form.preSeconds, postSeconds: form.postSeconds, enabled: form.enabled,
    ...(form.id != null && { revision: form.revision })
  }
}

export function localAudioFields(task, modelId, form, confidence) {
  const fields = { engine: 'local', modelId: String(modelId) }
  if (task === 'speechWakeup') return { ...fields, wakeWord: (form.wakeWord || '').trim() }
  if (task === 'speechSynthesis') return { ...fields, text: (form.text || '').trim() }
  if (task === 'speechRecognition' || task === 'speechTranslation') {
    return { ...fields, ...(form.targetLanguage && { targetLanguage: form.targetLanguage }) }
  }
  return { ...fields, confidence: String(confidence), candidateLabels: form.candidateLabels?.trim() }
}
