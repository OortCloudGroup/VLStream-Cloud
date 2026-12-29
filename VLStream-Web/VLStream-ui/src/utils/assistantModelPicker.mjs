/*
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 */

/**
 * Builds the structured model option list for the BusinessAssistant model switcher.
 * Preserves exact business behavior:
 * - LLM option (`value: false`) is included only when `models.llm` is configured/authorized.
 * - Built-in vision option (`value: true`) is shown alongside it and disabled when `models.vision` is absent.
 */
export function buildAssistantModelOptions(models = {}) {
  const llmName = typeof models?.llm === 'string' ? models.llm.trim() : ''
  const visionName = typeof models?.vision === 'string' ? models.vision.trim() : ''
  const options = []

  if (llmName) {
    options.push({
      id: 'llm',
      value: false,
      kind: 'llm',
      title: llmName,
      rawTitle: true,
      badge: 'LLM',
      rawBadge: true,
      modelName: llmName,
      descriptionKey: '通用推理与对话 · 按额度计费',
      disabled: false
    })
  }

  options.push({
    id: 'vision',
    value: true,
    kind: 'vision',
    titleKey: '内置视觉',
    rawTitle: false,
    badgeKey: '免费',
    rawBadge: false,
    modelName: visionName,
    descriptionKey: visionName ? '不消耗额度' : '暂不可用',
    disabled: !visionName
  })

  return options
}

export function resolveActiveAssistantModel(options, useVision) {
  const target = Boolean(useVision)
  return options.find(item => item.value === target) || options[0] || null
}
