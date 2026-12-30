export const LEGACY_VISION_EVENT_TYPE = '大模型直检'
export const VISION_EVENT_TYPE = '大模型检测'

// Both camera inference engines store their evidence in the cloud device event service.
export function hasCloudDeviceEvidence(eventData) {
  try {
    const data = typeof eventData === 'string' ? JSON.parse(eventData) : eventData
    return data?.source === 'CLOUD_DEVICE' || data?.source === 'CLOUD_VISION'
  } catch {
    return false
  }
}

export function normalizeCloudEventType(eventType, detail = null) {
  const raw = typeof eventType === 'string' ? eventType.trim() : ''
  if (raw === LEGACY_VISION_EVENT_TYPE) return VISION_EVENT_TYPE
  if (!raw && detail?.source === 'CLOUD_VISION') return VISION_EVENT_TYPE
  return eventType
}

export function isCloudVisionEvent(row) {
  if (!row) return false
  if (row.detail?.source === 'CLOUD_VISION') return true
  const raw = typeof row.event_type === 'string' ? row.event_type.trim()
    : typeof row.eventType === 'string' ? row.eventType.trim() : ''
  return raw === VISION_EVENT_TYPE || raw === LEGACY_VISION_EVENT_TYPE
}

export function cloudEventTitle(row, locale, detectionClassLabelFn, translatePhraseFn = value => value) {
  const normalized = normalizeCloudEventType(row?.event_type ?? row?.eventType, row?.detail)
  if (!normalized) return ''
  if (normalized === VISION_EVENT_TYPE) return translatePhraseFn(VISION_EVENT_TYPE)
  return typeof detectionClassLabelFn === 'function' ? detectionClassLabelFn(normalized, locale) : normalized
}

export function cloudEventSearchClass(query, locale, detectionClassForSearchFn) {
  const term = String(query || '').trim()
  if (!term) return undefined
  const lower = term.toLowerCase()
  if (term === VISION_EVENT_TYPE || term === '大模型' || lower === 'llm detection') {
    return LEGACY_VISION_EVENT_TYPE
  }
  return typeof detectionClassForSearchFn === 'function' ? detectionClassForSearchFn(term, locale) : undefined
}

export function cloudVisionConfidenceText(detail) {
  const raw = Number(detail?.confidence)
  if (!Number.isFinite(raw) || raw <= 0) return ''
  const percent = raw <= 1 ? raw * 100 : raw <= 100 ? raw : NaN
  if (!Number.isFinite(percent)) return ''
  const rounded = Math.round(percent * 10) / 10
  return `${Number.isInteger(rounded) ? rounded.toFixed(0) : rounded.toFixed(1)}%`
}

export function cloudEventConditionSummary(row) {
  if (!isCloudVisionEvent(row)) return ''
  const condition = typeof row?.detail?.condition === 'string' ? row.detail.condition.trim() : ''
  if (condition) return condition
  return typeof row?.detail?.reason === 'string' ? row.detail.reason.trim() : ''
}

export function eventStatusMeta(status) {
  return ({
    pending: { label: '待处理', tone: 'warning' },
    processing: { label: '正在处理', tone: 'primary' },
    completed: { label: '已完成', tone: 'success' },
    closed: { label: '已关闭', tone: 'muted' }
  })[status] || { label: status || '—', tone: 'muted' }
}

export function reviewStatusTone(status) {
  return ({
    CONFIRMED: 'success',
    MANUAL_REVIEW: 'warning',
    REJECTED: 'muted',
    ERROR: 'danger'
  })[status] || 'primary'
}
