/* SPDX-License-Identifier: MIT */
import { isAudioAlgorithm, isAudioAnnotationType } from './algorithmTaxonomy.mjs'

function clonePlain(value) {
  if (value === null || typeof value !== 'object') return value
  if (Array.isArray(value)) return value.map(clonePlain)
  const copy = {}
  for (const [key, item] of Object.entries(value)) {
    if (item !== undefined) copy[key] = clonePlain(item)
  }
  return copy
}

export function isValidReviewFlow(flow) {
  if (!flow || typeof flow !== 'object' || Array.isArray(flow)) return false
  if (!Array.isArray(flow.steps) || flow.steps.length === 0) return false
  return flow.steps.every(step =>
    step &&
    typeof step === 'object' &&
    !Array.isArray(step) &&
    (Boolean(String(step.kind || '').trim()) || Boolean(String(step.modelName || '').trim()))
  )
}

export function cloneReviewFlow(flow) {
  if (!isValidReviewFlow(flow)) return null
  const copy = clonePlain(flow)
  copy.deviceAlert = Boolean(copy.deviceAlert)
  copy.steps = Array.isArray(copy.steps)
    ? copy.steps.filter(step => step && typeof step === 'object' && !Array.isArray(step))
    : []
  return copy.steps.length ? copy : null
}

export function hasReviewFlow(row) {
  return isValidReviewFlow(row?.reviewFlow)
}

export function hasLegacyOverride(row) {
  return !!(row?.providerId || row?.promptTemplate?.trim() || row?.decisionThreshold != null || row?.maxRetries != null)
}

export function hasOverride(row) {
  return hasLegacyOverride(row) || hasReviewFlow(row)
}

export function reviewFlowStepLabel(step, translate = text => text) {
  const name = typeof step?.modelName === 'string' ? step.modelName.trim() : ''
  if (name) return name
  const kind = String(step?.kind || '').trim().toUpperCase()
  if (kind === 'SMALL') return translate('小模型')
  if (kind === 'MULTIMODAL') return translate('多模态模型')
  if (kind === 'VISION') return translate('视觉模型')
  if (kind === 'JEV') return 'JEV'
  return translate('云端节点')
}

export function reviewFlowSummary(flow, translate = text => text) {
  if (!isValidReviewFlow(flow)) return ''
  return flow.steps.map(step => (step.models || [step]).map(item => reviewFlowStepLabel(item, translate))
    .join(step.match === 'ALL' ? ' + ' : ' / ')).join(' → ')
}

// Format firmware labels only. A filename or the wire id must stay copyable verbatim.
export function formatModelLabel(name, label = '小模型') {
  const text = String(name ?? '')
  if (/\.(om|pt|onnx|bin|rknn|engine|tflite)$/i.test(text.trim())) return text
  return text.replace(/(^|[^a-z0-9_.-])yolo(v?\d+(?:-?[a-z])?)?(?=$|[^a-z0-9_.-])/gi,
    (_, prefix, version) => prefix + label + (version ? ' ' + version : ''))
}

// Keep list loading independent of older firmware that may not implement modelQuery.
export async function refreshOnlineInventories(rows, queryDeviceModels, current, accept) {
  const tasks = rows.filter(row => row?.online && row.deviceId)
    .map(row => ({ row, deviceId: row.deviceId, snapshot: row.modelsJson }))
  let cursor = 0
  async function worker() {
    while (cursor < tasks.length && current()) {
      const { row, deviceId, snapshot } = tasks[cursor++]
      const unchanged = () => row.online && row.deviceId === deviceId && row.modelsJson === snapshot
      if (!unchanged()) continue
      let result
      try {
        result = await queryDeviceModels(deviceId, { silentError: true })
      } catch {
        continue // Leave the last heartbeat visible on a timeout.
      }
      if (!current()) return
      if (unchanged() && result?.code === 200 && Array.isArray(result.data) && result.data.length) {
        accept(row, result.data)
      }
    }
  }
  await Promise.all(Array.from({ length: Math.min(2, tasks.length) }, worker))
}

// Batch review is one shared start model. Never infer identity from a translated model name.
export function commonReviewModels(inventories, smallLabel) {
  if (!inventories.length) return []
  const maps = inventories.map(({ models }) => new Map(models.map(entry => [entry.modelId, entry])))
  const rows = []
  const names = new Map()
  for (const [modelId, first] of maps[0]) {
    if (typeof modelId !== 'string' || !modelId || !maps.every(map => map.has(modelId))) continue
    const modelName = first.modelName && first.modelName !== modelId
      ? formatModelLabel(first.modelName, smallLabel) : modelId
    const signature = entry => JSON.stringify([!!entry.active, entry.reviewFlow ?? null])
    const original = signature(first)
    const mixed = maps.some(map => signature(map.get(modelId)) !== original)
    names.set(modelName, (names.get(modelName) || 0) + 1)
    rows.push({ modelId, modelName, mixed, active: !!first.active,
      reviewFlow: mixed ? null : cloneReviewFlow(first.reviewFlow) })
  }
  return rows.map(row => ({ ...row, disambiguate: names.get(row.modelName) > 1 }))
}

export function flowCoversAllSelected(form) {
  if (form?.mode !== 'SELECTED' || !Array.isArray(form?.algorithms)) return false
  const active = form.algorithms.filter(item => isReviewed(form.mode, item))
  return active.length > 0 && active.every(hasReviewFlow)
}

function settings(item) {
  const fields = {}
  if (item?.decisionThreshold != null) fields.decisionThreshold = Number(item.decisionThreshold)
  if (item?.maxRetries != null) fields.maxRetries = Number(item.maxRetries)
  return fields
}

export function effectiveParameters(form, row, defaults) {
  const base = defaults?.[row?.modelId]
  return {
    decisionThreshold: row?.decisionThreshold ?? form.decisionThreshold ?? base?.decisionThreshold ?? 0.8,
    maxRetries: row?.maxRetries ?? form.maxRetries ?? base?.maxRetries ?? 2
  }
}

export const confidencePercent = ratio => Math.round(Number(ratio) * 10000) / 100

// A device may report the same display name for different models. Keep exact wire IDs.
function keyOf(item) {
  const id = item?.modelId || item?.algorithmId
  if (typeof id === 'number' && Number.isSafeInteger(id)) return String(id)
  return typeof id === 'string' && id.trim() === id && id.length <= 128 ? id : ''
}

export function mergeInventory(inventory, previous = []) {
  const saved = new Map()
  for (const item of previous) {
    const id = keyOf(item) || (item?.modelId == null ? '' : String(item.modelId))
    if (id && !saved.has(id)) saved.set(id, item)
  }
  const rows = new Map()
  for (const model of inventory) {
    const id = keyOf(model)
    if (!id || rows.has(id) || model.kind === 'audio' || model.modelKind === 'AUDIO' ||
      isAudioAlgorithm(model) || isAudioAnnotationType(model.annotationType)) continue
    const old = saved.get(id)
    const reviewFlow = cloneReviewFlow(old?.reviewFlow)
    rows.set(id, {
      modelId: id, modelName: model.modelName || model.fileName || old?.modelName || id,
      ...settings(old), status: model.status, reported: true, selected: !!old?.selected,
      providerId: String(old?.providerId ?? ''), promptTemplate: old?.promptTemplate || '',
      ...(reviewFlow ? { reviewFlow } : {})
    })
  }
  // A missing report or a temporary unload must never silently discard an existing rule.
  for (const item of previous) {
    const id = keyOf(item) || (item?.modelId == null ? '' : String(item.modelId))
    if (!id || rows.has(id) || !(item.selected || hasOverride(item))) continue
    const reviewFlow = cloneReviewFlow(item.reviewFlow)
    const next = {
      ...item, modelId: id, reported: false, modelName: item.modelName || id,
      providerId: String(item.providerId ?? ''), promptTemplate: item.promptTemplate || ''
    }
    if (reviewFlow) next.reviewFlow = reviewFlow
    else delete next.reviewFlow
    rows.set(id, next)
  }
  return Array.from(rows.values())
}

export function isReviewed(mode, item) {
  return mode === 'ALL' || (mode === 'SELECTED' && item.selected)
}

export function setReviewed(form, item, next) {
  if (form.mode !== 'SELECTED') {
    for (const row of form.algorithms) row.selected = form.mode === 'ALL'
    form.mode = 'SELECTED'
  }
  item.selected = next
  if (!form.algorithms.some(row => row.selected)) form.mode = 'OFF'
}

export function validDeviceRule(form, options = []) {
  if (form.mode === 'OFF') return true
  const valid = row => (row.decisionThreshold == null || (row.decisionThreshold > 0 && row.decisionThreshold <= 1)) &&
    (row.maxRetries == null || (Number.isInteger(row.maxRetries) && row.maxRetries >= 0 && row.maxRetries <= 5))
  if (!valid(form) || !form.algorithms.every(valid)) return false
  if (!['ALL', 'SELECTED'].includes(form.mode)) return false
  const active = form.algorithms.filter(item => isReviewed(form.mode, item))
  if (form.mode === 'SELECTED' && active.length > 0 && active.every(hasReviewFlow)) return true
  const list = Array.isArray(options) ? options : []
  const available = id => !!id && list.some(item => item.available && String(item.id) === String(id))
  if (!available(form.providerId)) return false
  return (form.mode === 'ALL' || active.length > 0) &&
    active.every(row => hasReviewFlow(row) || !row.providerId || available(row.providerId))
}

export function deviceRulePayload(form) {
  const { mode, revision } = form
  if (mode === 'OFF') return { enabled: false, mode, revision }
  const algorithms = form.algorithms.map(row => {
    const reviewFlow = cloneReviewFlow(row.reviewFlow)
    return {
      ...settings(row), modelId: row.modelId, modelName: row.modelName, selected: !!row.selected,
      providerId: row.providerId || null, promptTemplate: (row.promptTemplate || '').trim(),
      ...(reviewFlow ? { reviewFlow } : {})
    }
  }).filter(row => row.selected || hasOverride(row))
  return {
    ...settings(form), enabled: true, mode, revision,
    providerId: form.providerId || null, promptTemplate: (form.promptTemplate || '').trim(), algorithms
  }
}
