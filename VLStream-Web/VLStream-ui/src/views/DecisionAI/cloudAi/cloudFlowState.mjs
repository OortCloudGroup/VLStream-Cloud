export const ALLOWED_STEP_KINDS = ['SMALL', 'MULTIMODAL', 'VISION', 'JEV']

export const SMALL_ANNOTATION_TYPES = [
  'object_detection',
  'image_classification',
  'instance_segmentation',
  'semantic_segmentation'
]

export const DEFAULT_SMALL_ANNOTATION_TYPE = 'object_detection'

export const SMALL_ANNOTATION_META = Object.freeze({
  object_detection: {
    type: 'object_detection',
    label: '目标检测',
    shortLabel: '目标检测',
    tone: 'detection',
    isSegmentation: false
  },
  image_classification: {
    type: 'image_classification',
    label: '图像分类',
    shortLabel: '图像分类',
    tone: 'classification',
    isSegmentation: false
  },
  instance_segmentation: {
    type: 'instance_segmentation',
    label: '实例分割',
    shortLabel: '实例分割',
    tone: 'instance-seg',
    isSegmentation: true
  },
  semantic_segmentation: {
    type: 'semantic_segmentation',
    label: '语义分割',
    shortLabel: '语义分割',
    tone: 'semantic-seg',
    isSegmentation: true
  }
})

export const SMALL_MODEL_SOURCE_META = Object.freeze({
  TRAINING: { source: 'TRAINING', label: '训练产出', tone: 'training' },
  LIBRARY: { source: 'LIBRARY', label: '模型库', tone: 'library' },
  PRESET: { source: 'PRESET', label: '系统预置', tone: 'preset' }
})

export const MAX_STEPS = 32
export const MAX_DEVICE_REVIEW_STEPS = 31
export const MAX_SMALL_WEIGHTS = 16
export const MAX_BATCH_CAMERAS = 20
export const MAX_PROMPT_LENGTH = 2000
export const MIN_CONFIDENCE = 0.01
export const MAX_CONFIDENCE = 1
export const MIN_AREA_RATIO = 0
export const MAX_AREA_RATIO = 1
export const DEFAULT_MIN_AREA_RATIO = 0.01
export const MIN_AREA_PERCENT = 0
export const MAX_AREA_PERCENT = 100
export const DEFAULT_MIN_AREA_PERCENT = 1
export const MIN_INTERVAL = 1
export const MAX_INTERVAL = 86400
export const MIN_SAMPLE_FPS = 0.2
export const MAX_SAMPLE_FPS = 30
export const MIN_PRE_SECONDS = 0
export const MAX_PRE_SECONDS = 60
export const MIN_POST_SECONDS = 1
export const MAX_POST_SECONDS = 120

export const UNIFIED_DEVICE_ALERT_HINT = '任一开启告警的步骤命中，原事件只入库一次。'

export const FLOW_DEFAULTS = Object.freeze({
  detectionMode: 'REALTIME',
  sampleFps: 1,
  preSeconds: 5,
  postSeconds: 10
})

export const STEP_KIND_META = Object.freeze({
  SMALL: {
    kind: 'SMALL',
    label: '小模型',
    shortLabel: '小模型',
    tone: 'small',
    defaultConfidence: 0.5,
    description: '选用当前租户已完成的视觉小模型，支持检测、分类与分割，按需准备文件并分配算力'
  },
  MULTIMODAL: {
    kind: 'MULTIMODAL',
    label: '多模态大模型',
    shortLabel: '多模态',
    tone: 'multimodal',
    defaultConfidence: 0.8,
    description: '结合自然语言条件理解画面语义，适合复杂场景研判与去误报'
  },
  VISION: {
    kind: 'VISION',
    label: '视觉大模型',
    shortLabel: '视觉模型',
    tone: 'vision',
    defaultConfidence: 0.8,
    description: '内置或云端视觉模型，适合行为姿态与场景状态识别'
  },
  JEV: {
    kind: 'JEV',
    label: 'Jev 决策大模型',
    shortLabel: 'Jev 决策',
    tone: 'jev',
    defaultConfidence: 0.8,
    description: '每次发送当前画面和前序结果至外部接口进行综合决策'
  }
})

export const MEDIA_CAPABILITY_LABELS = Object.freeze({
  FRAMES: '连续多帧',
  VIDEO: '无声短片',
  JEV: '外部接口'
})

let stepKeyCounter = 0

export function nextStepKey() {
  stepKeyCounter += 1
  return `step_${Date.now().toString(36)}_${stepKeyCounter}`
}

export function createUuid() {
  if (globalThis.crypto?.randomUUID) return globalThis.crypto.randomUUID()
  const bytes = new Uint8Array(16)
  if (globalThis.crypto?.getRandomValues) {
    globalThis.crypto.getRandomValues(bytes)
  } else {
    for (let i = 0; i < bytes.length; i += 1) bytes[i] = Math.floor(Math.random() * 256)
  }
  bytes[6] = (bytes[6] & 15) | 64
  bytes[8] = (bytes[8] & 63) | 128
  return Array.from(bytes, (b, i) => ([4, 6, 8, 10].includes(i) ? '-' : '') + b.toString(16).padStart(2, '0')).join('')
}

export function targetCameraKey(target) {
  return `${target?.protocol || ''}:${String(target?.id ?? '')}`
}

export function targetDisplayName(target) {
  return target?.deviceName || target?.name || target?.deviceId || String(target?.id ?? '')
}

export function defaultConfidenceForKind(kind) {
  return STEP_KIND_META[kind]?.defaultConfidence ?? 0.8
}

export function normalizeModelId(modelId) {
  if (modelId === null || modelId === undefined) return ''
  return String(modelId).trim()
}

export function hasModelId(modelId) {
  return normalizeModelId(modelId) !== ''
}

export function normalizeAnnotationType(annotationType) {
  const raw = typeof annotationType === 'string' ? annotationType.trim() : ''
  return SMALL_ANNOTATION_TYPES.includes(raw) ? raw : ''
}

export function normalizeSmallModelSource(source) {
  const raw = typeof source === 'string' ? source.trim().toUpperCase() : ''
  return Object.prototype.hasOwnProperty.call(SMALL_MODEL_SOURCE_META, raw) ? raw : ''
}

export function isSegmentationType(annotationType) {
  return annotationType === 'instance_segmentation' || annotationType === 'semantic_segmentation'
}

export function resolveStepAnnotationType(step, models = []) {
  if (!step || step.kind !== 'SMALL') return ''
  const matched = findSmallModel(models, step.modelId)
  const fromModel = normalizeAnnotationType(matched?.annotationType)
  if (fromModel) return fromModel
  return normalizeAnnotationType(step.annotationType)
}

export function areaRatioToPercent(ratio) {
  const num = Number(ratio)
  if (!Number.isFinite(num)) return DEFAULT_MIN_AREA_PERCENT
  const clamped = Math.max(MIN_AREA_RATIO, Math.min(MAX_AREA_RATIO, num))
  return Number((clamped * 100).toFixed(1))
}

export function percentToAreaRatio(percent) {
  const num = Number(percent)
  if (!Number.isFinite(num)) return DEFAULT_MIN_AREA_RATIO
  const clamped = Math.max(MIN_AREA_PERCENT, Math.min(MAX_AREA_PERCENT, num))
  const roundedPercent = Number(clamped.toFixed(1))
  return Number((roundedPercent / 100).toFixed(3))
}

export function formatAreaPercent(ratio) {
  const pct = areaRatioToPercent(ratio)
  return `${Number.isInteger(pct) ? pct : pct.toFixed(1)}%`
}

const TECHNICAL_BACKGROUND_LABELS = new Set([
  'background',
  '__background__',
  '_background_'
])

const BACKGROUND_LABELS = new Set([
  'background',
  '__background__',
  '_background_',
  '背景',
  '背景类',
  '背景区域',
  '背景类别',
  'bg'
])

export function isTechnicalBackgroundLabel(label) {
  if (label == null) return false
  const normalized = String(label).trim().toLowerCase()
  if (!normalized) return false
  if (TECHNICAL_BACKGROUND_LABELS.has(normalized)) return true
  return normalized.replace(/^_+|_+$/g, '').trim() === 'background'
}

export function isBackgroundClassLabel(label) {
  if (label == null) return false
  const normalized = String(label).trim().toLowerCase()
  if (!normalized) return false
  if (BACKGROUND_LABELS.has(normalized)) return true
  const stripped = normalized.replace(/^_+|_+$/g, '').trim()
  return stripped === 'background' || stripped === '背景' || stripped === '背景类'
}

function incomingRule(value) {
  return value === 'HIT' ? 'HIT' : 'ALWAYS'
}

export function suggestedFlowName(steps, t = value => value) {
  const labels = steps.map(step => step.kind === 'SMALL' && step.modelName
    ? step.modelName.trim()
    : t(STEP_KIND_META[step.kind]?.shortLabel || '小模型'))
  const title = labels.join(' → ')
  if (title.length <= 64) return title
  return title.slice(0, 63).replace(/[\uD800-\uDBFF]$/, '').trimEnd() + '…'
}

export function createDraftStep(kind, overrides = {}) {
  const safeKind = ALLOWED_STEP_KINDS.includes(kind) ? kind : 'SMALL'
  const isSmall = safeKind === 'SMALL'
  const annotationType = isSmall ? normalizeAnnotationType(overrides.annotationType) : ''
  const hasRawRatio = overrides.minAreaRatio !== undefined &&
    overrides.minAreaRatio !== null &&
    overrides.minAreaRatio !== ''
  const rawRatio = hasRawRatio ? Number(overrides.minAreaRatio) : NaN
  let minAreaRatio = null
  if (isSmall) {
    if (isSegmentationType(annotationType)) {
      minAreaRatio = hasRawRatio ? rawRatio : DEFAULT_MIN_AREA_RATIO
    } else if (!annotationType && hasRawRatio) {
      minAreaRatio = rawRatio
    }
  }
  return {
    _key: overrides._key || nextStepKey(),
    ...(overrides.models?.length > 1 ? {
      match: overrides.match === 'ALL' ? 'ALL' : 'ANY',
      others: overrides.models.slice(1).map(item => createDraftStep(safeKind, item))
    } : {}),
    _alertTouched: Boolean(overrides._alertTouched),
    kind: safeKind,
    modelId: isSmall ? normalizeModelId(overrides.modelId) : '',
    providerId: !isSmall && overrides.providerId != null ? String(overrides.providerId) : '',
    modelName: String(overrides.modelName || ''),
    annotationType,
    minAreaRatio,
    ...(isSmall && overrides.lineCrossing ? { lineCrossing: overrides.lineCrossing } : {}),
    classes: isSmall && Array.isArray(overrides.classes)
      ? [...new Set(overrides.classes.map(Number).filter(Number.isInteger))]
      : [],
    confidence: Number.isFinite(Number(overrides.confidence))
      ? Number(overrides.confidence)
      : defaultConfidenceForKind(safeKind),
    reportInterval: Number.isInteger(Number(overrides.reportInterval))
      ? Number(overrides.reportInterval)
      : 30,
    prompt: !isSmall ? String(overrides.prompt ?? '') : '',
    when: incomingRule(overrides.when),
    alert: Boolean(overrides.alert)
  }
}

export function reconcileSteps(steps, options = {}) {
  const { isCreateMode = false, isDeviceMode = false } = options
  return steps.map((step, index) => {
    const triggered = !isDeviceMode && hasPassage(steps[index - 1])
    const nextWhen = triggered ? 'HIT'
      : (!isDeviceMode && index === 0) || step._triggered ? 'ALWAYS' : incomingRule(step.when)
    let nextAlert = Boolean(step.alert)
    if (isCreateMode && !step._alertTouched) {
      nextAlert = index === steps.length - 1
    }
    if (step.when === nextWhen && step.alert === nextAlert && Boolean(step._triggered) === triggered) return step
    return { ...step, when: nextWhen, alert: nextAlert, _triggered: triggered }
  })
}

export function insertStepAt(steps, slotIndex, kind, options = {}) {
  const {
    isCreateMode = false,
    isDeviceMode = false,
    model = null,
    provider = null,
    deviceAlert = false
  } = options
  const maxSteps = isDeviceMode ? MAX_DEVICE_REVIEW_STEPS : MAX_STEPS
  if (steps.length >= maxSteps || (hasPassage(steps[0]) && slotIndex <= 0)) return { steps, inserted: null }

  const clamped = Math.max(0, Math.min(steps.length, slotIndex))
  const isSmall = kind === 'SMALL'
  const isAppendingAtEnd = clamped === steps.length
  const anyAlertEnabled = (isDeviceMode && Boolean(deviceAlert)) || steps.some(item => item.alert)

  const smallAnnotationType = isSmall && model ? normalizeAnnotationType(model.annotationType) : ''
  const newStep = createDraftStep(kind, {
    modelId: isSmall && model ? normalizeModelId(model.modelId) : '',
    providerId: !isSmall && provider ? String(provider.id) : '',
    modelName: isSmall ? (model?.name || '') : (provider?.modelName || provider?.name || ''),
    annotationType: smallAnnotationType,
    minAreaRatio: isSmall && isSegmentationType(smallAnnotationType) ? DEFAULT_MIN_AREA_RATIO : null,
    alert: isCreateMode ? isAppendingAtEnd : (isAppendingAtEnd && !anyAlertEnabled),
    _alertTouched: !isCreateMode
  })

  const next = [...steps]
  next.splice(clamped, 0, newStep)
  return { steps: reconcileSteps(next, { isCreateMode, isDeviceMode }), inserted: newStep }
}

export function moveStep(steps, fromIndex, toIndex, options = {}) {
  const { isCreateMode = false, isDeviceMode = false } = options
  if (hasPassage(steps[0]) && (fromIndex === 0 || toIndex === 0)) return steps
  if (fromIndex < 0 || fromIndex >= steps.length) return steps
  if (toIndex < 0 || toIndex >= steps.length || fromIndex === toIndex) return steps
  const next = [...steps]
  const [moved] = next.splice(fromIndex, 1)
  next.splice(toIndex, 0, moved)
  return reconcileSteps(next, { isCreateMode, isDeviceMode })
}

export function removeStepAt(steps, index, options = {}) {
  const { isCreateMode = false, isDeviceMode = false } = options
  if (index < 0 || index >= steps.length) return steps
  const next = [...steps]
  next.splice(index, 1)
  return reconcileSteps(next, { isCreateMode, isDeviceMode })
}

export function hydrateTargets(flow, rawTargets) {
  const list = Array.isArray(rawTargets) ? rawTargets : []
  const isEdit = flow?.id != null && flow.id !== ''
  if (isEdit) {
    const cam = flow.camera || {}
    const matched = list.find(
      row => row.protocol === cam.protocol && String(row.id) === String(cam.deviceRowId)
    ) || list[0]
    const protocol = cam.protocol || matched?.protocol || ''
    const id = String(cam.deviceRowId ?? matched?.id ?? '')
    return [{
      protocol,
      id,
      deviceName: cam.name || matched?.deviceName || matched?.name || '',
      deviceId: cam.deviceId || matched?.deviceId || '',
      state: matched?.state || 'ONLINE',
      initialStreamId: cam.streamId ?? null,
      streams: [],
      stream: cam.streamId || 'main',
      streamLoading: false,
      streamError: ''
    }]
  }

  return list.map(row => ({
    protocol: row.protocol || '',
    id: String(row.id ?? ''),
    deviceName: row.deviceName || row.name || '',
    deviceId: row.deviceId || '',
    state: row.state || '',
    initialStreamId: null,
    streams: [],
    stream: null,
    streamLoading: false,
    streamError: ''
  }))
}

export function hydrateInitialForm(flow) {
  const isEdit = flow?.id != null && flow.id !== ''
  if (!isEdit) {
    return { name: '', ...FLOW_DEFAULTS }
  }
  return {
    name: String(flow.name || ''),
    // Pre-existing direct flows use the original ordered queue until explicitly changed.
    detectionMode: hasSmallSteps(flow.steps || []) || flow.detectionMode === 'REALTIME' ? 'REALTIME' : 'COMPLETE',
    sampleFps: Number.isFinite(Number(flow.sampleFps)) ? Number(flow.sampleFps) : FLOW_DEFAULTS.sampleFps,
    preSeconds: Number.isInteger(Number(flow.preSeconds)) ? Number(flow.preSeconds) : FLOW_DEFAULTS.preSeconds,
    postSeconds: Number.isInteger(Number(flow.postSeconds)) ? Number(flow.postSeconds) : FLOW_DEFAULTS.postSeconds
  }
}

export function hydrateInitialSteps(flow) {
  const isEdit = flow?.id != null && flow.id !== ''
  if (isEdit && Array.isArray(flow.steps)) {
    const mapped = flow.steps
      .filter(item => item && ALLOWED_STEP_KINDS.includes(item.kind))
      .map(item => createDraftStep(item.kind, {
        models: item.models,
      match: item.match,
      modelId: item.modelId,
        providerId: item.providerId,
        modelName: item.modelName,
        annotationType: item.annotationType,
        minAreaRatio: item.minAreaRatio,
        classes: item.classes,
        lineCrossing: item.lineCrossing,
        confidence: item.confidence,
        reportInterval: item.reportInterval,
        prompt: item.prompt,
        when: item.when,
        alert: item.alert,
        _alertTouched: !flow.legacyBinding
      }))
    return reconcileSteps(mapped, { isCreateMode: Boolean(flow.legacyBinding), isDeviceMode: false })
  }
  return []
}

export function hydrateDeviceReview(reviewFlow) {
  if (!reviewFlow || typeof reviewFlow !== 'object') {
    return { deviceAlert: false, steps: [], isCreate: true }
  }
  const rawSteps = Array.isArray(reviewFlow.steps) ? reviewFlow.steps : []
  const mapped = rawSteps
    .filter(item => item && ALLOWED_STEP_KINDS.includes(item.kind))
    .map(item => createDraftStep(item.kind, {
      models: item.models,
      match: item.match,
      modelId: item.modelId,
      providerId: item.providerId,
      modelName: item.modelName,
      annotationType: item.annotationType,
      minAreaRatio: item.minAreaRatio,
      classes: item.classes,
      confidence: item.confidence,
      prompt: item.prompt,
      when: item.when,
      alert: item.alert,
      _alertTouched: true
    }))
  return {
    deviceAlert: Boolean(reviewFlow.deviceAlert),
    steps: reconcileSteps(mapped, { isCreateMode: false, isDeviceMode: true }),
    isCreate: mapped.length === 0
  }
}

export function hasSmallSteps(steps) {
  return steps.some(step => step.kind === 'SMALL')
}

// The first member stays at the root so existing single-model drafts and saved flows round-trip.
export function stepMembers(step) {
  return step ? [step, ...(step.others || [])] : []
}

// Saved nodes expose models; editor drafts keep the first member at the root.
export function passageRules(step) {
  const members = step?.models?.length ? step.models : stepMembers(step)
  return members.map(member => member.lineCrossing).filter(Boolean)
}

export function hasPassage(step) {
  return passageRules(step).length > 0
}

export function passageSummary(step, t) {
  const rules = passageRules(step)
  const lines = rules.filter(rule => rule.ax != null).length
  const zones = rules.reduce((sum, rule) => sum + (rule.zones?.length || 0), 0)
  return [lines === 1 ? t('双向过线') : lines ? t('{count} 条计数线', { count: lines }) : '',
    zones ? t('{count} 个区域', { count: zones }) : ''].filter(Boolean).join(' · ')
}

export function passagePatch(node, index, lineCrossing) {
  const patch = { lineCrossing, classes: [] }
  if (index === 0) return patch
  return { others: node.others.map((item, i) => i + 1 === index ? { ...item, ...patch } : item) }
}

export function memberId(step) {
  return normalizeModelId(step.kind === 'SMALL' ? step.modelId : step.providerId)
}

export function distinctSmallModelIds(steps) {
  const set = new Set()
  for (const step of steps.flatMap(stepMembers)) {
    if (step.kind === 'SMALL') {
      const id = normalizeModelId(step.modelId)
      if (id) set.add(id)
    }
  }
  return set
}

export function findSmallModel(models, modelId) {
  const target = normalizeModelId(modelId)
  if (!target) return null
  return (models || []).find(item => normalizeModelId(item?.modelId) === target) || null
}

export function findFlowProvider(providers, kind, providerId) {
  if (providerId === '' || providerId == null) return null
  return (providers || []).find(
    item => item.kind === kind && String(item.id) === String(providerId)
  ) || null
}

export function providersByKind(providers, kind) {
  return (providers || []).filter(item => item.kind === kind)
}

export function formatProviderLabel(provider, t = value => value) {
  if (!provider) return ''
  const builtIn = String(provider.id) === '-1'
  const head = builtIn ? t('内置视觉') : (provider.name || '')
  const tail = provider.modelName || ''
  const base = head && tail && head !== tail ? `${head} / ${tail}` : (tail || head || String(provider.id))
  return provider.available ? base : `${base} · ${t('不可用')}`
}

export function getKindInsertState(kind, ctx, t = value => value) {
  if (kind === 'SMALL') {
    if (ctx.smallModelsLoading) {
      return { selectable: true, reason: t('正在加载云端小模型目录…') }
    }
    if (ctx.smallModelsError) {
      return { selectable: false, reason: t('云端小模型目录加载失败，请先重试') }
    }
    return { selectable: true, reason: '' }
  }

  if (!ctx.canReview) {
    return { selectable: false, reason: t('当前账号未获大模型编排授权') }
  }
  if (ctx.providerLoading) {
    return { selectable: false, reason: t('正在加载模型目录…') }
  }
  if (ctx.providerError) {
    return { selectable: false, reason: t('模型目录未就绪，请先重试加载') }
  }
  const matching = providersByKind(ctx.providers, kind)
  if (!matching.length) {
    return { selectable: false, reason: t('未配置可用的{name}服务', { name: t(STEP_KIND_META[kind].label) }) }
  }
  if (!matching.some(item => item.available)) {
    return { selectable: false, reason: t('目录中该类型模型均未授权或不可用') }
  }
  return { selectable: true, reason: '' }
}

export function validateStep(step, index, ctx, t = value => value) {
  if (!step.others?.length) return validateMember(step, index, ctx, t)
  const members = stepMembers(step)
  if (members.some(item => item.kind !== step.kind)) return [t('同一节点只能选择同类模型')]
  if (new Set(members.map(memberId)).size !== members.length) return [t('同一节点不可重复选择模型')]
  return members.flatMap(item => validateMember({ ...item, reportInterval: step.reportInterval }, index, ctx, t)
    .map(error => [item.modelName || memberId(item), error].join(' · ')))
}

function validateMember(step, index, ctx, t) {
  const errors = []
  if (!ALLOWED_STEP_KINDS.includes(step.kind)) {
    errors.push(t('不支持的节点类型'))
    return errors
  }

  if (step.kind === 'SMALL') {
    const selectedId = normalizeModelId(step.modelId)
    if (ctx.smallModelsLoading) {
      errors.push(t('正在加载云端小模型目录'))
    } else if (ctx.smallModelsError) {
      errors.push(t('云端小模型目录加载失败，请重试'))
    } else if (!ctx.smallModelsLoaded) {
      errors.push(t('正在准备云端小模型目录'))
    } else if (!selectedId) {
      if (!(ctx.models || []).length) {
        errors.push(t('当前目录暂无可选小模型，请完成训练后刷新或更换其他模型'))
      } else {
        errors.push(t('请选择小模型'))
      }
    } else {
      const model = findSmallModel(ctx.models, selectedId)
      if (!model) {
        errors.push(t('所选小模型不在当前目录中，请重新选择'))
      } else if (!model.available) {
        errors.push(model.reason
          ? t('所选小模型暂不可选：{reason}', { reason: model.reason })
          : t('所选小模型暂不可用，请重新选择'))
      } else {
        const annotationType = resolveStepAnnotationType(step, ctx.models)
        if (!annotationType) {
          errors.push(t('所选小模型缺少有效的任务类型'))
        }
      }
    }
  } else {
    if (!ctx.canReview) {
      errors.push(t('当前账号未获大模型编排授权，请移除此节点'))
    } else if (ctx.providerLoading) {
      errors.push(t('正在加载模型目录'))
    } else if (ctx.providerError) {
      errors.push(t('模型目录加载失败，请重试'))
    } else if (step.providerId === '' || step.providerId == null) {
      errors.push(t('请选择模型服务'))
    } else {
      const provider = findFlowProvider(ctx.providers, step.kind, step.providerId)
      if (!provider || !provider.available) {
        errors.push(t('所选模型未授权或不可用，请重新选择'))
      }
    }
    const promptLen = String(step.prompt || '').trim().length
    if (promptLen < 1) {
      errors.push(t('请填写判断条件'))
    } else if (promptLen > MAX_PROMPT_LENGTH) {
      errors.push(t('判断条件不能超过 {max} 字', { max: MAX_PROMPT_LENGTH }))
    }
  }

  const segmentation = step.kind === 'SMALL' && isSegmentationType(resolveStepAnnotationType(step, ctx.models))
  return errors.concat(stepSettingErrors(step, segmentation, ctx.isDeviceMode, t))
}

export function stepSettingErrors(step, segmentation, isDeviceMode, t = value => value) {
  const errors = []
  if (segmentation) {
    const ratio = step.minAreaRatio == null || step.minAreaRatio === '' ? NaN : Number(step.minAreaRatio)
    if (!Number.isFinite(ratio) || ratio < MIN_AREA_RATIO || ratio > MAX_AREA_RATIO) {
      errors.push(t('最小画面占比须在 {min}% 至 {max}% 之间', {
        min: MIN_AREA_PERCENT,
        max: MAX_AREA_PERCENT
      }))
    }
  }

  const conf = Number(step.confidence)
  if (!Number.isFinite(conf) || conf < MIN_CONFIDENCE || conf > MAX_CONFIDENCE) {
    errors.push(t('置信度须在 {min} 至 {max} 之间', { min: MIN_CONFIDENCE, max: MAX_CONFIDENCE }))
  }

  if (!isDeviceMode) {
    const interval = Number(step.reportInterval)
    if (!Number.isInteger(interval) || interval < MIN_INTERVAL || interval > MAX_INTERVAL) {
      errors.push(t('上报间隔须为 {min} 至 {max} 秒的整数', { min: MIN_INTERVAL, max: MAX_INTERVAL }))
    }
  }

  return errors
}

export function sourceSettingErrors(form, t = value => value) {
  const sourceErrors = []
  const fps = Number(form.sampleFps)
  if (!Number.isFinite(fps) || fps < MIN_SAMPLE_FPS || fps > MAX_SAMPLE_FPS) {
    sourceErrors.push(t('采样频率须在 {min} 至 {max} 帧/秒之间', { min: MIN_SAMPLE_FPS, max: MAX_SAMPLE_FPS }))
  }
  const pre = Number(form.preSeconds)
  if (!Number.isInteger(pre) || pre < MIN_PRE_SECONDS || pre > MAX_PRE_SECONDS) {
    sourceErrors.push(t('告警前录像须为 {min} 至 {max} 秒的整数', { min: MIN_PRE_SECONDS, max: MAX_PRE_SECONDS }))
  }
  const post = Number(form.postSeconds)
  if (!Number.isInteger(post) || post < MIN_POST_SECONDS || post > MAX_POST_SECONDS) {
    sourceErrors.push(t('告警后录像须为 {min} 至 {max} 秒的整数', { min: MIN_POST_SECONDS, max: MAX_POST_SECONDS }))
  }
  return sourceErrors
}

export function validateFlow({ form, steps, targets, ctx, t = value => value }) {
  const sourceErrors = []
  const flowErrors = []
  const stepErrorsByKey = {}

  if (!ctx.identityCurrent) {
    flowErrors.push(t('登录身份已变化，请关闭后重新打开'))
  }
  if ((ctx.isEdit || steps.length) && !String(form.name || '').trim()) {
    flowErrors.push(t('请填写流程名称'))
  }
  if (!targets.length) {
    sourceErrors.push(t('未指定目标摄像机'))
  } else if (!ctx.isEdit && targets.length > MAX_BATCH_CAMERAS) {
    sourceErrors.push(t('单次批量最多配置 {max} 路摄像机', { max: MAX_BATCH_CAMERAS }))
  }

  const loadingStreams = targets.some(item => item.streamLoading)
  const failedStreams = targets.some(item => Boolean(item.streamError))
  const missingStreams = targets.some(item => !item.stream)
  if (loadingStreams) {
    sourceErrors.push(t('正在读取视频源'))
  } else if (failedStreams) {
    sourceErrors.push(t('部分摄像机视频源读取失败，请重试'))
  } else if (missingStreams) {
    sourceErrors.push(t('请为所有摄像机选择可用视频源'))
  }

  sourceErrors.push(...sourceSettingErrors(form, t))

  if (steps.length < 1) {
    flowErrors.push(t('请至少添加 1 个模型节点'))
  } else if (steps.length > MAX_STEPS) {
    flowErrors.push(t('单个流程最多支持 {max} 个节点', { max: MAX_STEPS }))
  }

  if (steps.some((step, index) => stepMembers(step).some(item => item.lineCrossing && (index !== 0 || targets.length !== 1 ||
    resolveStepAnnotationType(item, ctx.models) !== 'object_detection')))) {
    flowErrors.push(t('请在单台摄像机的首个目标检测节点画线或画区域'))
  }
  if (passageRules(steps[0]).some(trigger => trigger.ax == null && !trigger.zones?.some(zone => zone.alerts)) &&
      (steps.length > 1 || steps[0].alert)) {
    flowErrors.push(t('请至少选择一个区域触发流程，或绘制计数线'))
  }

  const smallWeights = distinctSmallModelIds(steps)
  if (smallWeights.size > MAX_SMALL_WEIGHTS) {
    flowErrors.push(t('同一流程最多使用 {max} 种小模型权重（当前 {count} 种）', {
      max: MAX_SMALL_WEIGHTS,
      count: smallWeights.size
    }))
  }

  let firstInvalidStepKey = ''
  steps.forEach((step, index) => {
    const errs = validateStep(step, index, { ...ctx, isDeviceMode: false }, t)
    if (errs.length) {
      stepErrorsByKey[step._key] = errs
      if (!firstInvalidStepKey) firstInvalidStepKey = step._key
    }
  })

  const allErrors = [...flowErrors, ...sourceErrors]
  if (firstInvalidStepKey) {
    const idx = steps.findIndex(s => s._key === firstInvalidStepKey)
    allErrors.push(t('步骤 {num}：{reason}', {
      num: String(idx + 1).padStart(2, '0'),
      reason: stepErrorsByKey[firstInvalidStepKey][0]
    }))
  }

  let targetKey = ''
  if (sourceErrors.length) targetKey = 'source'
  else if (firstInvalidStepKey) targetKey = firstInvalidStepKey

  return {
    valid: allErrors.length === 0,
    sourceErrors,
    flowErrors,
    stepErrorsByKey,
    summaryReason: allErrors[0] || '',
    targetKey
  }
}

export function validateDeviceReview({ deviceModel, steps, ctx, t = value => value }) {
  const flowErrors = []
  const stepErrorsByKey = {}

  if (!ctx.identityCurrent) {
    flowErrors.push(t('登录身份已变化，请关闭后重新打开'))
  }
  if (!deviceModel || String(deviceModel.modelId ?? '').trim() === '') {
    flowErrors.push(t('缺少设备端小模型信息'))
  }
  if (steps.length < 1) {
    flowErrors.push(t('请至少添加 1 个云端复核节点'))
  } else if (steps.length > MAX_DEVICE_REVIEW_STEPS) {
    flowErrors.push(t('最多支持 {max} 个云端复核节点', { max: MAX_DEVICE_REVIEW_STEPS }))
  }

  const smallWeights = distinctSmallModelIds(steps)
  if (smallWeights.size > MAX_SMALL_WEIGHTS) {
    flowErrors.push(t('同一流程最多使用 {max} 种云端小模型权重（当前 {count} 种）', {
      max: MAX_SMALL_WEIGHTS,
      count: smallWeights.size
    }))
  }

  let firstInvalidStepKey = ''
  steps.forEach((step, index) => {
    const errs = validateStep(step, index, { ...ctx, isDeviceMode: true }, t)
    if (errs.length) {
      stepErrorsByKey[step._key] = errs
      if (!firstInvalidStepKey) firstInvalidStepKey = step._key
    }
  })

  const allErrors = [...flowErrors]
  if (firstInvalidStepKey) {
    const idx = steps.findIndex(s => s._key === firstInvalidStepKey)
    allErrors.push(t('步骤 {num}：{reason}', {
      num: String(idx + 2).padStart(2, '0'),
      reason: stepErrorsByKey[firstInvalidStepKey][0]
    }))
  }

  return {
    valid: allErrors.length === 0,
    sourceErrors: [],
    flowErrors,
    stepErrorsByKey,
    summaryReason: allErrors[0] || '',
    targetKey: firstInvalidStepKey || (steps.length ? '' : 'device')
  }
}

export function serializeFlowSteps(steps, models, providers, options = {}) {
  const { isDeviceMode = false } = options
  return steps.map((node, index) => {
    const members = stepMembers(node).map(item => serializeMember({ ...item, when: node.when,
      alert: node.alert, reportInterval: node.reportInterval }, index))
    return members.length === 1 ? members[0] : {
      ...members[0], match: node.match === 'ALL' ? 'ALL' : 'ANY', models: members
    }
  })

  function serializeMember(step, index) {
    const when = !isDeviceMode && index === 0
      ? 'ALWAYS'
      : !isDeviceMode && hasPassage(steps[index - 1]) ? 'HIT' : incomingRule(step.when)
    const confidence = Number(Number(step.confidence).toFixed(2))
    const alert = Boolean(step.alert)
    const intervalPart = isDeviceMode ? {} : { reportInterval: Math.trunc(Number(step.reportInterval)) }

    if (step.kind === 'SMALL') {
      const modelId = normalizeModelId(step.modelId)
      const model = findSmallModel(models, modelId)
      const annotationType = resolveStepAnnotationType(step, models) || DEFAULT_SMALL_ANNOTATION_TYPE
      const payloadStep = {
        kind: 'SMALL',
        modelId,
        providerId: null,
        modelName: model?.name || step.modelName || '',
        annotationType,
        ...(!isDeviceMode && index === 0 && step.lineCrossing
          ? { lineCrossing: { ...step.lineCrossing, keepAlerts: false } } : {}),
        classes: step.lineCrossing ? [] : Array.isArray(step.classes)
          ? [...new Set(step.classes.map(Number).filter(Number.isInteger))]
          : [],
        confidence,
        ...intervalPart,
        prompt: null,
        when,
        alert
      }
      if (isSegmentationType(annotationType)) {
        const rawRatio = Number(step.minAreaRatio)
        const clampedRatio = Number.isFinite(rawRatio)
          ? Math.max(MIN_AREA_RATIO, Math.min(MAX_AREA_RATIO, rawRatio))
          : DEFAULT_MIN_AREA_RATIO
        payloadStep.minAreaRatio = Number(clampedRatio.toFixed(4))
      }
      return payloadStep
    }

    const provider = findFlowProvider(providers, step.kind, step.providerId)
    return {
      kind: step.kind,
      modelId: null,
      providerId: String(step.providerId),
      modelName: provider?.modelName || provider?.name || step.modelName || '',
      classes: [],
      confidence,
      ...intervalPart,
      prompt: String(step.prompt || '').trim(),
      when,
      alert
    }
  }
}

export function buildFlowPayload({ form, steps, enabled, operationId, cameras, revision, isEdit, models, providers }) {
  const payload = {
    operationId,
    cameras,
    name: String(form.name || '').trim(),
    enabled: Boolean(enabled),
    sampleFps: Number(form.sampleFps),
    preSeconds: Math.trunc(Number(form.preSeconds)),
    postSeconds: Math.trunc(Number(form.postSeconds)),
    steps: serializeFlowSteps(steps, models, providers, { isDeviceMode: false })
  }
  if (!hasSmallSteps(steps)) payload.detectionMode = form.detectionMode || FLOW_DEFAULTS.detectionMode
  if (isEdit) {
    payload.revision = revision
  }
  return payload
}

export function buildDeviceReviewPayload({ deviceAlert, steps, models, providers }) {
  return {
    deviceAlert: Boolean(deviceAlert),
    steps: serializeFlowSteps(steps, models, providers, { isDeviceMode: true })
  }
}

// A camera slot is shared. A later hit within one second may have no saved picture of its own.
export function isFeedbackFrame(record) {
  const point = Number(record.feedbackAt ?? record.capturedAt)
  return point > 0 && Number(record.previewAt) === point && Number(record.frames) > 0
}
