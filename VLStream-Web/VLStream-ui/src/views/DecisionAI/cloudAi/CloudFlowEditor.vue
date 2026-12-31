<template>
  <!-- Device Review Mode: Full Drawer (append-to-body, no outer dialog) -->
  <el-drawer
    v-if="isDeviceMode"
    :model-value="true"
    append-to-body
    direction="rtl"
    class="cloud-flow-drawer"
    size="min(96vw, 1480px)"
    :show-close="false"
    :close-on-click-modal="false"
    :close-on-press-escape="!saving"
    @close="handleDialogClose"
  >
    <template #header>
      <div class="flow-dialog-header">
        <div class="header-left">
          <strong class="header-title">{{ $tp('配置复核流程') }}</strong>
          <el-tag size="small" type="primary" effect="plain">
            {{ $tp(dispatch ? '待下发' : '已部署') }}
          </el-tag>
          <span class="header-divider" aria-hidden="true" />
          <span class="summary-pill" data-i18n-ignore :title="deviceFlowSummary">
            <el-icon><Lock /></el-icon>
            <span>{{ deviceFlowSummary }}</span>
          </span>
        </div>

        <div class="header-right">
          <el-button :disabled="saving" @click="requestClose">{{ $tp('取消') }}</el-button>
          <el-button type="primary" :loading="saving" :disabled="!canSave" @click="confirmDeviceReview">
            {{ !saveReview ? $tp('确定复核流程') : reviewTargetCount > 1
              ? $tp('应用到 {count} 台设备', { count: reviewTargetCount }) : $tp('保存流程') }}
          </el-button>
          <button
            type="button"
            class="header-close-btn"
            :aria-label="$tp('关闭')"
            @click="requestClose"
          >
            <el-icon><Close /></el-icon>
          </button>
        </div>
      </div>
    </template>

    <div class="flow-dialog-content" :inert="saving || undefined">
      <div class="flow-workspace">
        <CloudFlowCanvas ref="canvasRef" v-bind="canvasProps" v-on="canvasEvents" />
        <CloudFlowInspector v-bind="inspectorProps" v-on="inspectorEvents" />
      </div>
    </div>
  </el-drawer>

  <!-- Cloud Config Mode: Near-Fullscreen Dialog -->
  <el-dialog
    v-else
    :model-value="true"
    append-to-body
    align-center
    class="cloud-flow-dialog"
    width="min(96vw, 1520px)"
    :show-close="false"
    :close-on-click-modal="false"
    :close-on-press-escape="!saving"
    @close="handleDialogClose"
  >
    <template #header>
      <div class="flow-dialog-header">
        <div class="header-left">
          <strong class="header-title">{{ $tp(isEdit ? '编辑算法流程' : '新建算法流程') }}</strong>
          <span class="header-divider" aria-hidden="true" />
          <el-input
            v-model="form.name"
            class="flow-name-input"
            size="default"
            maxlength="64"
            clearable
            :disabled="saving"
            :placeholder="$tp(isEdit ? '请输入流程名称（必填）' : '添加步骤后自动命名')"
            @input="nameEdited = true"
            @blur="restoreAutoName"
            :aria-label="$tp('流程名称')"
          />
          <span class="camera-pill" data-i18n-ignore :title="cameraSummaryTitle">
            <el-icon><VideoCamera /></el-icon>
            <span>{{ cameraSummaryLabel }}</span>
          </span>
          <el-tag v-if="isEdit" size="small" :type="flow.enabled ? 'success' : 'info'" effect="plain">
            {{ $tp(flow.enabled ? '当前启用' : '当前停用') }}
          </el-tag>
        </div>

        <div class="header-right">
          <el-button :disabled="saving" @click="requestClose">{{ $tp('取消') }}</el-button>
          <template v-if="isEdit">
            <el-button
              type="primary"
              :disabled="!canSave || (flow.enabled && computeBlocked)"
              :loading="saving"
              @click="save(Boolean(flow.enabled))"
            >
              {{ $tp(flow.legacyBinding ? '保存为检测流程' : '保存更改') }}
            </el-button>
          </template>
          <template v-else>
            <el-button
              :type="computeBlocked ? 'primary' : 'default'"
              :disabled="!canSave"
              :loading="saving && savingTargetEnabled === false"
              @click="save(false)"
            >
              {{ $tp('保存为停用') }}
            </el-button>
            <el-button
              type="primary"
              :disabled="!canSave || computeBlocked"
              :loading="saving && savingTargetEnabled === true"
              @click="save(true)"
            >
              {{ $tp('保存并启用') }}
            </el-button>
          </template>
          <button
            type="button"
            class="header-close-btn"
            :disabled="saving"
            :aria-label="$tp('关闭')"
            @click="requestClose"
          >
            <el-icon><Close /></el-icon>
          </button>
        </div>
      </div>
    </template>

    <div class="flow-dialog-content">
      <div v-if="flow.legacyBinding" class="flow-banner">
        <el-alert type="info" :closable="false" show-icon
          :title="$tp('保存后用此流程替换原配置。画线或画区域后，只在触发规则时继续，通行计数独立保留。')" />
      </div>
      <div v-if="!saveError && computeBlocked" class="flow-banner">
        <el-alert type="info" :closable="false" show-icon>
          <template #title>
            {{ translateUiMessage(computeNotice) }}
            <el-button link type="primary" :loading="smallModelsLoading" @click="loadFlowModels(true)">{{ $tp('重新检查') }}</el-button>
          </template>
        </el-alert>
      </div>
      <div v-if="saveError" class="flow-banner">
        <el-alert type="error" :title="translateUiMessage(saveError)" :closable="false" show-icon />
      </div>

      <div class="flow-workspace">
        <CloudFlowCanvas ref="canvasRef" v-bind="canvasProps" v-on="canvasEvents" />
        <CloudFlowInspector v-bind="inspectorProps" v-on="inspectorEvents" />
      </div>
    </div>
  </el-dialog>
  <LineCrossingDialog v-if="drawing" :binding="drawing" @apply="applyPassage" @close="drawing = null" />
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Close, Lock, VideoCamera } from '@element-plus/icons-vue'
import { translatePhrase as t, translateUiMessage } from '@/i18n'
import { cloudAi, cloudError } from '@/api/cloudAi'
import { cloudDevice } from '@/api/cloudDevice'
import { authManager } from '@/utils/auth'
import CloudFlowCanvas from './CloudFlowCanvas.vue'
import CloudFlowInspector from './CloudFlowInspector.vue'
import LineCrossingDialog from './LineCrossingDialog.vue'
import { resolvePlayback } from './cloudPlayback.mjs'
import {
  ALLOWED_STEP_KINDS,
  DEFAULT_MIN_AREA_RATIO,
  DEFAULT_SMALL_ANNOTATION_TYPE,
  SMALL_ANNOTATION_META,
  STEP_KIND_META,
  buildDeviceReviewPayload,
  buildFlowPayload,
  createUuid,
  distinctSmallModelIds,
  findSmallModel,
  hasPassage,
  passagePatch,
  stepMembers,
  hydrateDeviceReview,
  hydrateInitialForm,
  hydrateInitialSteps,
  hydrateTargets,
  insertStepAt,
  isSegmentationType,
  moveStep,
  normalizeAnnotationType,
  normalizeModelId,
  normalizeSmallModelSource,
  providersByKind,
  reconcileSteps,
  removeStepAt,
  resolveStepAnnotationType,
  suggestedFlowName,
  targetCameraKey,
  targetDisplayName,
  validateDeviceReview,
  validateFlow
} from './cloudFlowState.mjs'

const props = defineProps({
  targets: { type: Array, default: () => [] },
  configuredSteps: { type: Array, default: () => [] },
  flow: { type: Object, default: () => ({}) },
  canReview: { type: Boolean, default: false },
  deviceModel: { type: Object, default: null },
  reviewFlow: { type: Object, default: null },
  dispatch: { type: Boolean, default: false },
  saveReview: Function,
  reviewTargetCount: { type: Number, default: 1 }
})

const emit = defineEmits(['close', 'saved', 'confirm'])

const isDeviceMode = computed(() => Boolean(props.deviceModel))
const isEdit = computed(() => !isDeviceMode.value && props.flow?.id != null && props.flow.id !== '')

const identity = authManager.getIdentitySnapshot()
const identityLost = ref(false)
let disposed = false
let completedEmitted = false

const isActive = () => {
  if (disposed) return false
  if (!authManager.isIdentityCurrent(identity)) {
    identityLost.value = true
    return false
  }
  return true
}

const initialDeviceState = isDeviceMode.value ? hydrateDeviceReview(props.reviewFlow) : null
const isCreateBehavior = computed(() => (
  isDeviceMode.value ? Boolean(initialDeviceState?.isCreate) : (!isEdit.value || Boolean(props.flow?.legacyBinding))
))

const canvasRef = ref(null)
const form = reactive(isDeviceMode.value ? {} : hydrateInitialForm(props.flow))
const deviceAlert = ref(initialDeviceState ? initialDeviceState.deviceAlert : false)
const steps = ref(isDeviceMode.value ? initialDeviceState.steps : hydrateInitialSteps(props.flow))
const nameEdited = ref(false)
if (!isDeviceMode.value && !isEdit.value) {
  watch(() => suggestedFlowName(steps.value, t), name => {
    if (!nameEdited.value) form.name = name
  })
}

function restoreAutoName() {
  if (isEdit.value || form.name.trim()) return
  nameEdited.value = false
  form.name = suggestedFlowName(steps.value, t)
}

const cameraTargets = ref(isDeviceMode.value ? [] : hydrateTargets(props.flow, props.targets))
const selectedKey = ref(
  isDeviceMode.value
    ? (steps.value[0]?._key || 'device')
    : (steps.value[0]?._key || 'source')
)

const models = ref([])
const smallModelsLoading = ref(false)
const smallModelsLoaded = ref(false)
const smallModelsError = ref('')

const smallLabelsLoading = ref(false)
const smallLabelsError = ref('')
const smallLabelsTargetId = ref('')

const providers = ref([])
const providerLoading = ref(false)
const providerError = ref('')

const saving = ref(false)
const savingTargetEnabled = ref(null)
const saveError = ref('')
const computeNotice = ref('')
const drawing = ref(null)
let drawingSeq = 0

const streamGenerations = new Map()
const freshlyLoadedLabelIds = new Set()
const staleFallbackLabelIds = new Set()
let providerSeq = 0
let smallModelSeq = 0
let smallLabelSeq = 0
let pendingSubmission = null

const distinctSmallCount = computed(() => distinctSmallModelIds(steps.value).size)

const computeBlocked = computed(() => Boolean(computeNotice.value && distinctSmallCount.value))
const activeSelectedStep = computed(() =>
  steps.value.find(step => step._key === selectedKey.value) || null
)

const activeSmallModelId = ref('')

const cameraSummaryLabel = computed(() => {
  if (!cameraTargets.value.length) return t('未选择摄像机')
  if (cameraTargets.value.length === 1) return targetDisplayName(cameraTargets.value[0])
  return t('共 {count} 台摄像机', { count: cameraTargets.value.length })
})

const cameraSummaryTitle = computed(() =>
  cameraTargets.value.map(item => targetDisplayName(item)).join('、')
)

const deviceFlowSummary = computed(() => {
  const deviceName = String(props.deviceModel?.modelName || props.deviceModel?.modelId || t('设备端小模型'))
  if (!steps.value.length) {
    return `${t('设备端')}（${deviceName}）→ ${t('待添加云端复核')}`
  }
  const chain = steps.value
    .slice(0, 4)
    .map(step => {
      if (step.kind === 'SMALL') {
        const type = resolveStepAnnotationType(step, models.value)
        if (type && SMALL_ANNOTATION_META[type]) {
          return t(SMALL_ANNOTATION_META[type].label)
        }
      }
      return t(STEP_KIND_META[step.kind]?.shortLabel || step.kind)
    })
    .join(' → ')
  const suffix = steps.value.length > 4 ? ` … (${steps.value.length})` : ''
  return `${t('设备端')}（${deviceName}）→ ${chain}${suffix}`
})

const validation = computed(() => {
  const ctx = {
    isEdit: isEdit.value,
    isDeviceMode: isDeviceMode.value,
    identityCurrent: !identityLost.value && authManager.isIdentityCurrent(identity),
    canReview: props.canReview,
    models: models.value,
    smallModelsLoading: smallModelsLoading.value,
    smallModelsLoaded: smallModelsLoaded.value,
    smallModelsError: smallModelsError.value,
    providers: providers.value,
    providerLoading: providerLoading.value,
    providerError: providerError.value
  }
  if (isDeviceMode.value) {
    return validateDeviceReview({ deviceModel: props.deviceModel, steps: steps.value, ctx, t })
  }
  return validateFlow({ form, steps: steps.value, targets: cameraTargets.value, ctx, t })
})

const canSave = computed(() => !saving.value && validation.value.valid)

const canvasProps = computed(() => ({
  isDeviceMode: isDeviceMode.value,
  deviceModel: props.deviceModel,
  deviceAlert: deviceAlert.value,
  dispatch: props.dispatch,
  steps: steps.value,
  selectedKey: selectedKey.value,
  targets: cameraTargets.value,
  models: models.value,
  smallModelsLoading: smallModelsLoading.value,
  smallModelsLoaded: smallModelsLoaded.value,
  smallModelsError: smallModelsError.value,
  providers: providers.value,
  providerLoading: providerLoading.value,
  providerError: providerError.value,
  canReview: props.canReview,
  disabled: saving.value,
  stepErrors: validation.value.stepErrorsByKey,
  sourceHasError: validation.value.sourceErrors.length > 0,
  validationSummary: validation.value.summaryReason,
  validationTargetKey: validation.value.targetKey
}))

const canvasEvents = {
  select: key => { selectedKey.value = key },
  insert: handleInsert,
  move: handleMove,
  remove: handleRemove,
  'toggle-when': handleToggleWhen,
  'retry-providers': () => loadProviders(),
  'retry-models': () => loadFlowModels(true)
}

const inspectorProps = computed(() => ({
  configuredSteps: props.configuredSteps,
  isDeviceMode: isDeviceMode.value,
  deviceModel: props.deviceModel,
  deviceAlert: deviceAlert.value,
  dispatch: props.dispatch,
  selectedKey: selectedKey.value,
  steps: steps.value,
  targets: cameraTargets.value,
  form,
  isEdit: isEdit.value,
  canReview: props.canReview,
  disabled: saving.value,
  models: models.value,
  smallModelsLoading: smallModelsLoading.value,
  smallModelsLoaded: smallModelsLoaded.value,
  smallModelsError: smallModelsError.value,
  smallLabelsLoading: smallLabelsLoading.value,
  smallLabelsError: smallLabelsError.value,
  smallLabelsTargetId: smallLabelsTargetId.value,
  providers: providers.value,
  providerLoading: providerLoading.value,
  providerError: providerError.value,
  stepErrors: validation.value.stepErrorsByKey,
  distinctSmallCount: distinctSmallCount.value
}))

const inspectorEvents = {
  select: key => { selectedKey.value = key },
  move: handleMove,
  remove: handleRemove,
  'update-step': handleUpdateStep,
  'draw-passage': openPassage,
  'update-device-alert': val => { deviceAlert.value = Boolean(val) },
  'update-form': handleUpdateForm,
  'update-target-stream': handleUpdateTargetStream,
  'retry-stream': retryTargetStream,
  'retry-models': () => loadFlowModels(true),
  'focus-model': modelId => { activeSmallModelId.value = modelId },
  'retry-labels': modelId => loadSmallModelLabels(modelId, { force: true }),
  'retry-providers': () => loadProviders()
}

async function loadTargetStream(target) {
  const key = targetCameraKey(target)
  const seq = (streamGenerations.get(key) || 0) + 1
  streamGenerations.set(key, seq)
  target.streamLoading = true
  target.streamError = ''
  try {
    const data = await cloudAi.streams(target.protocol, target.id)
    if (!isActive() || streamGenerations.get(key) !== seq) return
    const list = Array.isArray(data) ? data : []
    target.streams = list
    const preferredKey = isEdit.value ? (target.initialStreamId || 'main') : null
    const matched = preferredKey
      ? list.find(item => item.supported && (item.streamId || 'main') === preferredKey)
      : null
    if (matched) {
      target.stream = matched.streamId || 'main'
    } else {
      const first = list.find(item => item.supported)
      target.stream = first ? (first.streamId || 'main') : null
    }
  } catch (e) {
    if (!isActive() || streamGenerations.get(key) !== seq) return
    target.streams = []
    target.stream = null
    target.streamError = cloudError(e)
  } finally {
    if (!disposed && streamGenerations.get(key) === seq) {
      target.streamLoading = false
    }
  }
}

function loadAllStreams() {
  if (isDeviceMode.value) return Promise.resolve()
  return Promise.all(cameraTargets.value.map(target => loadTargetStream(target)))
}

function retryTargetStream(targetKey) {
  const target = cameraTargets.value.find(item => targetCameraKey(item) === targetKey)
  if (target) loadTargetStream(target)
}

function normalizeLabelsMap(raw, { allowEmpty = false } = {}) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) return null
  const result = {}
  let count = 0
  for (const [key, value] of Object.entries(raw)) {
    const trimmedKey = String(key).trim()
    if (trimmedKey === '' || !Number.isInteger(Number(trimmedKey))) continue
    result[trimmedKey] = value == null ? '' : String(value)
    count += 1
  }
  if (count === 0 && !allowEmpty) return null
  return result
}

function normalizeCatalogModel(raw, prevModel = null) {
  if (!raw || typeof raw !== 'object') return null
  const modelId = normalizeModelId(raw.modelId)
  if (!modelId) return null
  const annotationType = normalizeAnnotationType(raw.annotationType) || DEFAULT_SMALL_ANNOTATION_TYPE
  const source = normalizeSmallModelSource(raw.source)
  const rawVersion = raw.version
  const version = rawVersion !== null && rawVersion !== undefined && rawVersion !== '' && Number.isFinite(Number(rawVersion))
    ? Number(rawVersion)
    : null
  const incomingLabels = normalizeLabelsMap(raw.labels, { allowEmpty: false })
  const prevLabels = prevModel?.labels && typeof prevModel.labels === 'object' ? prevModel.labels : undefined
  return {
    ...raw,
    modelId,
    name: String(raw.name || ''),
    trainingId: raw.trainingId != null ? String(raw.trainingId) : '',
    trainingName: String(raw.trainingName || ''),
    version,
    annotationType,
    source,
    available: Boolean(raw.available),
    reason: String(raw.reason || ''),
    labels: incomingLabels || prevLabels
  }
}

function attachLabelsToModel(modelId, labelsMap) {
  const normalizedId = normalizeModelId(modelId)
  if (!normalizedId) return
  const idx = models.value.findIndex(item => normalizeModelId(item.modelId) === normalizedId)
  if (idx >= 0) {
    const next = [...models.value]
    next[idx] = { ...next[idx], labels: labelsMap }
    models.value = next
  }
}

async function loadSmallModelLabels(modelId, { force = false } = {}) {
  const normalizedId = normalizeModelId(modelId)
  const seq = ++smallLabelSeq
  smallLabelsTargetId.value = normalizedId
  smallLabelsError.value = ''

  if (!normalizedId) {
    smallLabelsLoading.value = false
    return
  }

  const matched = findSmallModel(models.value, normalizedId)
  if (!matched?.available) {
    smallLabelsLoading.value = false
    return
  }

  if (!force) {
    if (freshlyLoadedLabelIds.has(normalizedId)) {
      smallLabelsLoading.value = false
      return
    }
    if (!staleFallbackLabelIds.has(normalizedId)) {
      const existingLabels = normalizeLabelsMap(matched.labels, { allowEmpty: false })
      if (existingLabels) {
        freshlyLoadedLabelIds.add(normalizedId)
        smallLabelsLoading.value = false
        return
      }
    }
  }

  if (!isActive()) {
    smallLabelsLoading.value = false
    return
  }

  smallLabelsLoading.value = true
  try {
    const data = await cloudDevice.flowModelLabels(normalizedId)
    if (!isActive() || seq !== smallLabelSeq) return
    const normalizedLabels = normalizeLabelsMap(data, { allowEmpty: true }) || {}
    staleFallbackLabelIds.delete(normalizedId)
    freshlyLoadedLabelIds.add(normalizedId)
    attachLabelsToModel(normalizedId, normalizedLabels)
    smallLabelsError.value = ''
  } catch (e) {
    if (!isActive() || seq !== smallLabelSeq) return
    smallLabelsError.value = cloudError(e)
  } finally {
    if (!disposed && seq === smallLabelSeq) {
      smallLabelsLoading.value = false
    }
  }
}

let smallModelInFlight = false
let providerInFlight = false
let lastCatalogRefreshAt = 0
let catalogRefreshTimer = null
const CATALOG_AUTO_REFRESH_MS = 15000
const CATALOG_FOCUS_COOLDOWN_MS = 3000

function catalogModelsSignature(list) {
  return JSON.stringify((list || []).map(item => [
    item.modelId,
    item.name,
    item.trainingId,
    item.trainingName,
    item.version,
    item.annotationType,
    item.source,
    item.available,
    item.reason,
    item.labels || null
  ]))
}

function catalogProvidersSignature(list) {
  return JSON.stringify((list || []).map(item => [
    item.id,
    item.kind,
    item.name,
    item.modelName,
    item.mediaCapability,
    item.available,
    item.reason,
    item.visionProvider
  ]))
}

async function loadFlowModels(force = false, options = {}) {
  const silent = Boolean(options?.silent)
  if (silent && (smallModelsLoading.value || smallModelInFlight || saving.value)) return
  if (!silent && smallModelsLoading.value && !force) return
  if (!isActive()) return
  const seq = ++smallModelSeq
  smallModelInFlight = true
  lastCatalogRefreshAt = Date.now()
  if (force && !silent) {
    smallLabelSeq += 1
    smallLabelsLoading.value = false
    smallLabelsError.value = ''
  }
  if (!silent) {
    smallModelsLoading.value = true
    smallModelsError.value = ''
  }
  try {
    if (!isDeviceMode.value) {
      if (!silent) computeNotice.value = ''
      cloudDevice.flowCompute().then(info => {
        if (!isActive() || seq !== smallModelSeq) return
        const nextNotice = info?.notice || ''
        if (nextNotice !== computeNotice.value) computeNotice.value = nextNotice
      }).catch(() => { /* Activation rechecks admission. A failed preview never blocks the editor. */ })
    }
    const data = await cloudDevice.flowModels(force, !isDeviceMode.value)
    if (!isActive() || seq !== smallModelSeq) return
    const prevById = new Map(models.value.map(item => [normalizeModelId(item.modelId), item]))
    if (force && !silent) {
      freshlyLoadedLabelIds.clear()
      staleFallbackLabelIds.clear()
    }
    const rawList = Array.isArray(data) ? data : []
    const normalizedList = []
    for (const raw of rawList) {
      const id = normalizeModelId(raw?.modelId)
      if (!id) continue
      const prevModel = prevById.get(id) || null
      const incomingLabels = normalizeLabelsMap(raw.labels, { allowEmpty: false })
      const normalized = normalizeCatalogModel(raw, prevModel)
      if (!normalized) continue
      if (incomingLabels) {
        staleFallbackLabelIds.delete(id)
        freshlyLoadedLabelIds.add(id)
      } else if (force && !silent && prevModel?.labels) {
        staleFallbackLabelIds.add(id)
      }
      normalizedList.push(normalized)
    }
    const changed = !smallModelsLoaded.value ||
      catalogModelsSignature(normalizedList) !== catalogModelsSignature(models.value)
    if (changed) {
      models.value = normalizedList
      syncSmallStepsFromCatalog()
    }
    smallModelsLoaded.value = true
    smallModelsError.value = ''
    if (activeSmallModelId.value && !freshlyLoadedLabelIds.has(activeSmallModelId.value)) {
      loadSmallModelLabels(activeSmallModelId.value, { force: false })
    }
  } catch (e) {
    if (!isActive() || seq !== smallModelSeq) return
    if (silent && smallModelsLoaded.value) return
    if (!smallModelsLoaded.value) {
      models.value = []
    }
    smallModelsError.value = cloudError(e)
  } finally {
    if (seq === smallModelSeq) {
      smallModelInFlight = false
    }
    if (!disposed && seq === smallModelSeq && !silent) {
      smallModelsLoading.value = false
    }
  }
}

function syncSmallStepsFromCatalog() {
  const sync = step => {
    if (step.kind !== 'SMALL') return step
    const id = normalizeModelId(step.modelId)
    if (!id) return step
    const matched = findSmallModel(models.value, id)
    if (!matched) return step

    const nextModelName = matched.name || step.modelName || ''
    const nextAnnotationType = normalizeAnnotationType(matched.annotationType) ||
      step.annotationType ||
      DEFAULT_SMALL_ANNOTATION_TYPE
    const nextSegmentation = isSegmentationType(nextAnnotationType)
    let nextMinAreaRatio = step.minAreaRatio
    if (nextSegmentation) {
      if (nextMinAreaRatio === null || nextMinAreaRatio === undefined || nextMinAreaRatio === '') {
        nextMinAreaRatio = DEFAULT_MIN_AREA_RATIO
      }
    } else {
      nextMinAreaRatio = null
    }

    if (
      nextModelName === step.modelName &&
      nextAnnotationType === step.annotationType &&
      nextMinAreaRatio === step.minAreaRatio
    ) {
      return step
    }
    return {
      ...step,
      modelName: nextModelName,
      annotationType: nextAnnotationType,
      minAreaRatio: nextMinAreaRatio
    }
  }
  steps.value = steps.value.map(step => step.others?.length
    ? { ...sync(step), others: step.others.map(sync) } : sync(step))
}

watch(activeSmallModelId, modelId => {
  if (!modelId) {
    smallLabelSeq += 1
    smallLabelsTargetId.value = ''
    smallLabelsLoading.value = false
    smallLabelsError.value = ''
    return
  }
  if (smallModelsLoaded.value && !smallModelsLoading.value) {
    loadSmallModelLabels(modelId, { force: false })
  }
})

async function loadProviders(options = {}) {
  const silent = Boolean(options?.silent)
  if (!props.canReview) {
    providerSeq += 1
    providerInFlight = false
    providers.value = []
    providerError.value = ''
    providerLoading.value = false
    return
  }
  if (silent && (providerLoading.value || providerInFlight || saving.value)) return
  if (!isActive()) return
  const seq = ++providerSeq
  providerInFlight = true
  lastCatalogRefreshAt = Date.now()
  if (!silent) {
    providerLoading.value = true
    providerError.value = ''
  }
  try {
    const data = await cloudDevice.flowProviders()
    if (!isActive() || seq !== providerSeq) return
    const list = Array.isArray(data) ? data : []
    const nextProviders = list
      .filter(item => item && ALLOWED_STEP_KINDS.includes(item.kind) && item.kind !== 'SMALL')
      .map(item => ({ ...item, id: String(item.id) }))
    if (!silent || catalogProvidersSignature(nextProviders) !== catalogProvidersSignature(providers.value)) {
      providers.value = nextProviders
    }
    providerError.value = ''
  } catch (e) {
    if (!isActive() || seq !== providerSeq) return
    if (silent && providers.value.length > 0) return
    providers.value = []
    providerError.value = cloudError(e)
  } finally {
    if (seq === providerSeq) {
      providerInFlight = false
    }
    if (!disposed && seq === providerSeq && !silent) {
      providerLoading.value = false
    }
  }
}

function silentRefreshCatalog() {
  if (disposed || saving.value || globalThis.document?.hidden || !isActive()) return
  loadFlowModels(false, { silent: true })
  if (props.canReview) loadProviders({ silent: true })
}

function handleWindowFocusOrVisible() {
  if (globalThis.document?.hidden) return
  if (Date.now() - lastCatalogRefreshAt < CATALOG_FOCUS_COOLDOWN_MS) return
  silentRefreshCatalog()
}

watch(
  () => props.canReview,
  allowed => {
    if (allowed) loadProviders()
    else {
      providerSeq += 1
      providers.value = []
      providerError.value = ''
      providerLoading.value = false
    }
  }
)

async function openPassage(memberIndex = 0) {
  const node = steps.value[0]
  const step = stepMembers(node)[memberIndex]
  const target = cameraTargets.value[0]
  if (isDeviceMode.value || saving.value || !step || activeSelectedStep.value !== node ||
      cameraTargets.value.length !== 1 || !target.stream || step.kind !== 'SMALL') return
  const model = findSmallModel(models.value, step.modelId)
  if (!model?.available || !model.labels || model.annotationType !== 'object_detection') return
  const seq = ++drawingSeq
  const camera = { name: target.deviceName, protocol: target.protocol, deviceRowId: target.id,
    streamId: target.stream === 'main' ? null : target.stream, online: target.state === 'ONLINE' }
  const stream = target.stream
  try {
    const [campusRules, playback] = await Promise.all([
      cloudDevice.passageRules(step.modelId),
      resolvePlayback(camera, async () => target.streams)
    ])
    if (!isActive() || seq !== drawingSeq || activeSelectedStep.value !== node || stream !== target.stream) return
    drawing.value = {
      id: props.flow?.enabled || props.flow?.legacyBinding ? props.flow.id : null, camera, playback, campusRules,
      stepKey: node._key, modelId: step.modelId, stream,
      rule: { name: model.name, labels: model.labels, lineCrossing: step.lineCrossing }
    }
  } catch (e) {
    if (isActive() && seq === drawingSeq) ElMessage.error(translateUiMessage(cloudError(e)))
  }
}

function applyPassage(lineCrossing) {
  const node = steps.value[0]
  if (!node || node._key !== drawing.value?.stepKey || cameraTargets.value[0]?.stream !== drawing.value.stream) return
  const member = stepMembers(node).findIndex(item => item.modelId === drawing.value.modelId)
  if (member >= 0) handleUpdateStep({ index: 0, patch: passagePatch(node, member, lineCrossing) })
}

function handleInsert({ slotIndex, kind }) {
  if (hasPassage(steps.value[0]) && slotIndex === 0) {
    ElMessage.info(t('过线与区域需要连续跟踪，请在此节点后添加模型'))
    return
  }
  const defaultProvider = kind !== 'SMALL'
    ? (providersByKind(providers.value, kind).find(p => p.available) || null)
    : null
  const { steps: nextSteps, inserted } = insertStepAt(steps.value, slotIndex, kind, {
    isCreateMode: isCreateBehavior.value,
    isDeviceMode: isDeviceMode.value,
    model: null,
    provider: defaultProvider,
    deviceAlert: deviceAlert.value
  })
  if (!inserted) return
  steps.value = nextSteps
  selectedKey.value = inserted._key
  nextTick(() => canvasRef.value?.scrollToKey(inserted._key, true))
}

function handleMove({ fromIndex, toIndex }) {
  const movedKey = steps.value[fromIndex]?._key
  const nextSteps = moveStep(steps.value, fromIndex, toIndex, {
    isCreateMode: isCreateBehavior.value,
    isDeviceMode: isDeviceMode.value
  })
  if (nextSteps === steps.value) return
  steps.value = nextSteps
  if (movedKey) {
    selectedKey.value = movedKey
    nextTick(() => canvasRef.value?.scrollToKey(movedKey, true))
  }
}

function handleRemove(index) {
  const removed = steps.value[index]
  if (!removed) return
  const nextSteps = removeStepAt(steps.value, index, {
    isCreateMode: isCreateBehavior.value,
    isDeviceMode: isDeviceMode.value
  })
  steps.value = nextSteps
  if (selectedKey.value === removed._key) {
    const fallback = nextSteps[Math.min(index, nextSteps.length - 1)]
    selectedKey.value = fallback ? fallback._key : (isDeviceMode.value ? 'device' : 'source')
  }
}

function handleToggleWhen(index) {
  if (hasPassage(steps.value[index - 1])) return
  if (index < 0 || index >= steps.value.length) return
  if (!isDeviceMode.value && index === 0) return
  const step = steps.value[index]
  const nextWhen = step.when === 'ALWAYS' ? 'HIT' : 'ALWAYS'
  const nextSteps = [...steps.value]
  nextSteps[index] = { ...step, when: nextWhen }
  steps.value = reconcileSteps(nextSteps, {
    isCreateMode: isCreateBehavior.value,
    isDeviceMode: isDeviceMode.value
  })
}

function handleUpdateStep({ index, patch, alertTouched }) {
  if (index < 0 || index >= steps.value.length) return
  const nextSteps = [...steps.value]
  if (index === 0 && nextSteps[0].lineCrossing && 'modelId' in patch && !('lineCrossing' in patch) &&
      normalizeModelId(patch.modelId) !== nextSteps[0].modelId) {
    patch = { ...patch, lineCrossing: null }
    ElMessage.info(t('小模型已更换，请重新确认过线与区域'))
  }
  nextSteps[index] = {
    ...nextSteps[index],
    ...patch,
    ...(alertTouched ? { _alertTouched: true } : {})
  }
  steps.value = reconcileSteps(nextSteps, {
    isCreateMode: isCreateBehavior.value,
    isDeviceMode: isDeviceMode.value
  })
}

function handleUpdateForm(patch) {
  Object.assign(form, patch)
}

function handleUpdateTargetStream({ targetKey, stream }) {
  const target = cameraTargets.value.find(item => targetCameraKey(item) === targetKey)
  if (!target || target.stream === stream) return
  if (hasPassage(steps.value[0])) {
    const others = steps.value[0].others?.map(model => ({ ...model, lineCrossing: null }))
    handleUpdateStep({ index: 0, patch: { lineCrossing: null, others } })
    ElMessage.info(t('视频源已更换，请重新设置过线与区域'))
  }
  target.stream = stream
}

async function confirmDeviceReview() {
  if (!isDeviceMode.value || !canSave.value || saving.value || completedEmitted) return
  const payload = buildDeviceReviewPayload({
    deviceAlert: deviceAlert.value,
    steps: steps.value,
    models: models.value,
    providers: providers.value
  })
  if (props.saveReview) {
    saving.value = true
    try { await props.saveReview(payload) } finally { saving.value = false }
    return
  }
  completedEmitted = true
  emit('confirm', payload)
}

function buildSubmissionSignature(targetEnabled) {
  const payloadWithoutGrants = buildFlowPayload({
    form,
    steps: steps.value,
    enabled: targetEnabled,
    operationId: '',
    cameras: [],
    revision: props.flow?.revision,
    isEdit: isEdit.value,
    models: models.value,
    providers: providers.value
  })
  return JSON.stringify({
    mode: isEdit.value ? 'edit' : 'create',
    id: isEdit.value ? props.flow.id : null,
    targets: cameraTargets.value.map(item => ({
      protocol: item.protocol,
      deviceRowId: String(item.id),
      streamId: item.stream === 'main' ? null : item.stream
    })),
    payload: payloadWithoutGrants
  })
}

async function save(targetEnabled) {
  if (isDeviceMode.value || saving.value || !canSave.value || (targetEnabled && computeBlocked.value)) return
  if (!authManager.isIdentityCurrent(identity)) {
    identityLost.value = true
    pendingSubmission = null
    saveError.value = t('登录身份已变化，请关闭后重新打开')
    return
  }

  saving.value = true
  savingTargetEnabled.value = targetEnabled
  saveError.value = ''

  try {
    const signature = buildSubmissionSignature(targetEnabled)
    const reusePending = pendingSubmission &&
      pendingSubmission.signature === signature &&
      pendingSubmission.identityToken === identity.token

    let operationId
    let cameras

    if (reusePending) {
      operationId = pendingSubmission.operationId
      cameras = pendingSubmission.cameras
    } else {
      pendingSubmission = null
      const bindTargets = isEdit.value ? cameraTargets.value.slice(0, 1) : cameraTargets.value
      const grants = await Promise.all(
        bindTargets.map(target => cloudDevice.bind({
          protocol: target.protocol,
          deviceRowId: String(target.id),
          streamId: target.stream === 'main' ? null : target.stream
        }))
      )
      if (!isActive()) {
        saveError.value = t('登录身份已变化，已取消提交')
        return
      }
      const grantIds = grants.map(item => (typeof item?.grantId === 'string' ? item.grantId.trim() : ''))
      if (grantIds.length !== bindTargets.length || grantIds.some(id => !id)) {
        throw new Error(t('视频源授权失败，未获得有效访问凭证，请重试'))
      }
      operationId = createUuid()
      cameras = grantIds
      pendingSubmission = {
        signature,
        operationId,
        cameras,
        identityToken: identity.token
      }
    }

    const payload = buildFlowPayload({
      form,
      steps: steps.value,
      enabled: targetEnabled,
      operationId,
      cameras,
      revision: props.flow?.revision,
      isEdit: isEdit.value,
      models: models.value,
      providers: providers.value
    })

    if (!isActive()) {
      pendingSubmission = null
      saveError.value = t('登录身份已变化，已取消提交')
      return
    }

    if (props.flow?.legacyBinding) payload.legacyBinding = true
    const result = isEdit.value
      ? await cloudDevice.updateFlow(props.flow.id, payload)
      : await cloudDevice.saveFlow(payload)

    if (!isActive()) return
    if (result && result.accepted === false) {
      pendingSubmission = null
      throw new Error(result.message || t('配置已被其他操作更新，请刷新后重试'))
    }

    pendingSubmission = null
    completedEmitted = true
    ElMessage.success(t(
      isEdit.value
        ? '算法流程已更新'
        : targetEnabled ? '算法流程已保存并启用' : '算法流程已保存为停用'
    ))
    emit('saved', result)
  } catch (e) {
    const httpStatus = Number(e?.response?.status ?? e?.status)
    const bizCode = Number(e?.data?.code ?? e?.code)
    const isClientOrConflict =
      (Number.isFinite(httpStatus) && httpStatus >= 400 && httpStatus < 500) ||
      (Number.isFinite(bizCode) && bizCode >= 400 && bizCode < 500)
    if (isClientOrConflict || !authManager.isIdentityCurrent(identity)) {
      if (!authManager.isIdentityCurrent(identity)) identityLost.value = true
      pendingSubmission = null
    }
    if (!disposed) {
      saveError.value = cloudError(e)
    }
  } finally {
    if (!disposed) {
      saving.value = false
      savingTargetEnabled.value = null
    }
  }
}

function requestClose() {
  if (saving.value || completedEmitted) return
  emit('close')
}

function handleDialogClose() {
  if (saving.value || completedEmitted) return
  emit('close')
}

onMounted(() => {
  if (!isDeviceMode.value) loadAllStreams()
  if (props.canReview) loadProviders()
  loadFlowModels(false)
  catalogRefreshTimer = setInterval(silentRefreshCatalog, CATALOG_AUTO_REFRESH_MS)
  globalThis.window?.addEventListener?.('focus', handleWindowFocusOrVisible)
  globalThis.document?.addEventListener?.('visibilitychange', handleWindowFocusOrVisible)
})

onBeforeUnmount(() => {
  disposed = true
  clearInterval(catalogRefreshTimer)
  catalogRefreshTimer = null
  globalThis.window?.removeEventListener?.('focus', handleWindowFocusOrVisible)
  globalThis.document?.removeEventListener?.('visibilitychange', handleWindowFocusOrVisible)
  providerSeq += 1
  smallModelSeq += 1
  smallLabelSeq += 1
  streamGenerations.clear()
  freshlyLoadedLabelIds.clear()
  staleFallbackLabelIds.clear()
  pendingSubmission = null
})
</script>

<style>
body:has(.cloud-flow-dialog) > .assistant-capsule,
body:has(.cloud-flow-drawer) > .assistant-capsule {
  visibility: hidden;
}

.el-dialog.cloud-flow-dialog {
  padding: 0;
  margin: auto !important;
  border-radius: 12px;
  max-width: calc(100vw - 24px);
  height: min(92dvh, 860px);
  max-height: calc(100dvh - 24px);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  color: var(--el-text-color-primary);
}

.cloud-flow-dialog > .el-dialog__header {
  padding: 0 !important;
  margin: 0 !important;
  flex: none;
  border-bottom: 1px solid #e4eaf3;
}

.cloud-flow-dialog > .el-dialog__body {
  padding: 0 !important;
  flex: 1;
  min-height: 0;
  min-width: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}

.el-drawer.cloud-flow-drawer {
  padding: 0;
  max-width: 100vw;
  overflow: hidden;
  color: var(--el-text-color-primary);
}

.cloud-flow-drawer > .el-drawer__header {
  padding: 0 !important;
  margin: 0 !important;
  flex: none;
  border-bottom: 1px solid #e4eaf3;
}

.cloud-flow-drawer > .el-drawer__body {
  padding: 0 !important;
  flex: 1;
  min-height: 0;
  min-width: 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}
</style>

<style scoped>
.flow-dialog-header {
  min-height: 54px;
  padding: 8px 14px 8px 18px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  background: #ffffff;
  min-width: 0;
  width: 100%;
}

.header-left {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
  flex: 1;
}

.header-title {
  font-size: 15px;
  font-weight: 600;
  color: #1f2329;
  white-space: nowrap;
  flex: none;
}

.header-divider {
  width: 1px;
  height: 18px;
  background: #e4eaf3;
  flex: none;
}

.flow-name-input {
  width: clamp(180px, 22vw, 280px);
  min-width: 150px;
  flex: 0 1 260px;
}

.camera-pill,
.summary-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 28px;
  padding: 0 9px;
  border-radius: 6px;
  background: #f4f7fc;
  border: 1px solid #e4eaf3;
  color: #4b5563;
  font-size: 12.5px;
  min-width: 0;
}

.camera-pill {
  max-width: 240px;
}

.summary-pill {
  max-width: min(520px, 46vw);
}

.camera-pill .el-icon,
.summary-pill .el-icon {
  color: #4086f5;
  flex: none;
}

.camera-pill span,
.summary-pill span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.header-right {
  display: flex;
  align-items: center;
  gap: 8px;
  flex: none;
}

.header-right :deep(.el-button + .el-button) {
  margin-left: 0;
}

.header-close-btn {
  width: 30px;
  height: 30px;
  border-radius: 6px;
  border: 0;
  background: transparent;
  color: #6b778c;
  display: inline-grid;
  place-items: center;
  cursor: pointer;
  margin-left: 2px;
  transition: background-color 0.14s, color 0.14s;
}

.header-close-btn:hover:not(:disabled) {
  background: #f1f4f9;
  color: #1f2329;
}

.header-close-btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

.flow-dialog-content {
  flex: 1;
  min-height: 0;
  min-width: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.flow-banner {
  flex: none;
  padding: 8px 16px 0;
  background: #f8fafd;
}

.flow-workspace {
  flex: 1;
  min-height: 0;
  min-width: 0;
  display: grid;
  grid-template-columns: minmax(0, 1fr) clamp(412px, 34vw, 552px);
  grid-template-rows: minmax(0, 1fr);
  overflow: hidden;
}

@media (max-width: 960px) {
  .flow-dialog-header {
    flex-wrap: wrap;
    gap: 8px;
  }

  .camera-pill,
  .summary-pill {
    display: none;
  }

  .flow-workspace {
    grid-template-columns: minmax(0, 1fr);
    grid-template-rows: minmax(250px, 46%) minmax(0, 1fr);
  }

  .flow-workspace :deep(.inspector-pane) {
    border-left: 0;
    border-top: 1px solid #e4eaf3;
  }
}
</style>
