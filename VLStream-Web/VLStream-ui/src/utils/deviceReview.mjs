/* SPDX-License-Identifier: MIT */
import { isAudioAlgorithm, isAudioAnnotationType } from './algorithmTaxonomy.mjs'

export function hasOverride(row) {
  return !!(row.providerId || row.promptTemplate?.trim() || row.decisionThreshold != null || row.maxRetries != null)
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
  const saved = new Map(previous.map(item => [item.modelId, item]))
  const rows = new Map()
  for (const model of inventory) {
    const id = keyOf(model)
    if (!id || rows.has(id) || model.kind === 'audio' || model.modelKind === 'AUDIO' ||
      isAudioAlgorithm(model) || isAudioAnnotationType(model.annotationType)) continue
    const old = saved.get(id)
    rows.set(id, {
      modelId: id, modelName: model.modelName || model.fileName || old?.modelName || id,
      ...settings(old), status: model.status, reported: true, selected: !!old?.selected,
      providerId: String(old?.providerId ?? ''), promptTemplate: old?.promptTemplate || ''
    })
  }
  // A missing report or a temporary unload must never silently discard an existing rule.
  for (const item of previous) {
    if (rows.has(item.modelId) || !(item.selected || hasOverride(item))) continue
    rows.set(item.modelId, { ...item, reported: false, modelName: item.modelName || item.modelId,
      providerId: String(item.providerId ?? ''), promptTemplate: item.promptTemplate || '' })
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

export function validDeviceRule(form, options) {
  if (form.mode === 'OFF') return true
  const valid = row => (row.decisionThreshold == null || (row.decisionThreshold > 0 && row.decisionThreshold <= 1)) &&
    (row.maxRetries == null || (Number.isInteger(row.maxRetries) && row.maxRetries >= 0 && row.maxRetries <= 5))
  if (!valid(form) || !form.algorithms.every(valid)) return false
  const available = id => options.some(item => item.available && String(item.id) === id)
  if (!available(form.providerId) || !['ALL', 'SELECTED'].includes(form.mode)) return false
  const active = form.algorithms.filter(item => isReviewed(form.mode, item))
  return (form.mode === 'ALL' || active.length > 0) &&
    active.every(row => !row.providerId || available(row.providerId))
}

export function deviceRulePayload(form) {
  const { mode, revision } = form
  if (mode === 'OFF') return { enabled: false, mode, revision }
  const algorithms = form.algorithms.map(row => ({
    ...settings(row), modelId: row.modelId, modelName: row.modelName, selected: row.selected,
    providerId: row.providerId || null, promptTemplate: row.promptTemplate.trim()
  })).filter(row => row.selected || hasOverride(row))
  return { ...settings(form), enabled: true, mode, revision, providerId: form.providerId, promptTemplate: form.promptTemplate.trim(), algorithms }
}
