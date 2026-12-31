/*
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 */

import { audioStateLabel } from '../../../utils/audioMonitor.mjs'

export const WORKSPACE_CATEGORY_ALL = 'all'

export const WORKSPACE_CATEGORY_META = {
  flow: { label: '流程', filterLabel: '检测流程' },
  audio: { label: '音频', filterLabel: '音频监听' }
}

export function ruleStatusTone(category, row) {
  if (category === 'audio') {
    const label = audioStateLabel(row)
    if (label === '运行中') return 'success'
    if (label === '异常') return 'danger'
    if (label === '无音频轨' || label === '重连中') return 'warning'
    return 'muted'
  }
  const state = row?.state
  if (state === 'RUNNING') return 'success'
  if (state === 'FAILED' || state === 'ERROR') return 'danger'
  if (state === 'DEGRADED' || state === 'UNCERTAIN') return 'warning'
  if (state === 'DISABLED' || state === 'CANCELLED') return 'muted'
  return 'primary'
}

export function isRuleRunning(category, row) {
  if (category === 'audio') return audioStateLabel(row) === '运行中'
  return row?.state === 'RUNNING'
}

export function isRuleDisabled(category, row) {
  if (category === 'audio') return !row?.enabled || audioStateLabel(row) === '已停用'
  return !row?.enabled || row?.state === 'DISABLED' || row?.state === 'CANCELLED'
}

export function buildWorkspaceRows({ flows = [], audioRules = [] } = {}) {
  const rows = []
  for (const raw of flows) {
    rows.push({
      rowKey: `flow:${raw.id}`,
      category: 'flow',
      raw,
      running: isRuleRunning('flow', raw),
      disabled: isRuleDisabled('flow', raw)
    })
  }
  for (const raw of audioRules) {
    rows.push({
      rowKey: `audio:${raw.id}`,
      category: 'audio',
      raw,
      running: isRuleRunning('audio', raw),
      disabled: isRuleDisabled('audio', raw)
    })
  }
  return rows
}

export function buildCategoryTabs({
  flowCount = 0,
  flowRunning = 0,
  audioTotal = 0,
  audioRunning = 0
} = {}) {
  const effectiveFlowCount = Number(flowCount || 0)
  const effectiveAudioCount = Number(audioTotal || 0)
  const totalCount = effectiveFlowCount + effectiveAudioCount
  const totalRunning = Number(flowRunning || 0) + Number(audioRunning || 0)

  return [
    { key: WORKSPACE_CATEGORY_ALL, label: '全部', count: totalCount, running: totalRunning },
    { key: 'flow', label: WORKSPACE_CATEGORY_META.flow.filterLabel, count: effectiveFlowCount, running: Number(flowRunning || 0) },
    { key: 'audio', label: WORKSPACE_CATEGORY_META.audio.filterLabel, count: effectiveAudioCount, running: Number(audioRunning || 0) }
  ]
}

export function filterWorkspaceRows(rows, activeCategory) {
  if (activeCategory === WORKSPACE_CATEGORY_ALL) return rows
  return rows.filter(item => item.category === activeCategory)
}

export function summarizeWorkspaceStatus(rows, totalCount) {
  const total = Math.max(Number(totalCount || 0), rows.length)
  const running = rows.filter(item => item.running).length
  const disabled = rows.filter(item => item.disabled).length
  const allLoadedDisabled = total > 0 && rows.length === total && disabled === total
  return {
    total,
    running,
    disabled,
    allLoadedDisabled
  }
}
