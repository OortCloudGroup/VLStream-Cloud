<!-- SPDX-License-Identifier: MIT -->
<template>
  <div class="review-page tenant_Page">
    <div class="page-card">
      <div class="page-header">
        <div>
          <h2>{{ $tp('大模型复核') }}</h2>
          <p>{{ $tp('查看预警事件的二次判断、失败原因与人工复核记录。') }}</p>
        </div>
        <el-button @click="load">{{ $tp('刷新') }}</el-button>
      </div>

      <el-form :inline="true" class="filters">
        <el-form-item :label="$tp('复核状态')">
          <el-select v-model="query.status" clearable :placeholder="$tp('全部')" style="width: 160px">
            <el-option v-for="item in statusOptions" :key="item.value" :label="item.label" :value="item.value" />
          </el-select>
        </el-form-item>
        <el-form-item :label="$tp('算法 ID')">
          <el-input v-model="query.algorithmId" clearable :placeholder="$tp('请输入算法 ID')" />
        </el-form-item>
        <el-form-item><el-button type="primary" @click="search">{{ $tp('查询') }}</el-button></el-form-item>
      </el-form>

      <el-table v-loading="loading" :data="rows" border>
        <el-table-column prop="deviceEventId" :label="$tp('设备事件 ID')" min-width="180" show-overflow-tooltip>
          <template #default="{ row }">
            <el-tag v-if="row.sourceMessageId?.startsWith('cloud-device:')" size="small">{{ $tp('云端智能') }}</el-tag>
            {{ row.deviceEventId }}
          </template>
        </el-table-column>
        <el-table-column prop="deviceId" :label="$tp('设备 ID')" min-width="160" show-overflow-tooltip />
        <el-table-column prop="algorithmId" :label="$tp('算法 ID')" min-width="130" />
        <el-table-column :label="$tp('状态')" width="110">
          <template #default="scope"><el-tag :type="statusType(scope.row.reviewStatus)">{{ statusLabel(scope.row.reviewStatus) }}</el-tag></template>
        </el-table-column>
        <el-table-column prop="confidence" :label="$tp('置信度')" width="100" />
        <el-table-column prop="attemptCount" :label="$tp('调用次数')" width="100" />
        <el-table-column prop="reason" :label="$tp('判断原因')" min-width="220" show-overflow-tooltip />
        <el-table-column prop="createTime" :label="$tp('接收时间')" min-width="170" />
        <el-table-column :label="$tp('操作')" width="90" fixed="right">
          <template #default="scope"><el-button link type="primary" @click="openDetail(scope.row)">{{ $tp('详情') }}</el-button></template>
        </el-table-column>
      </el-table>

      <div class="pagination">
        <el-pagination background layout="total, sizes, prev, pager, next"
                       v-model:current-page="query.current" v-model:page-size="query.size"
                       :page-sizes="[10, 20, 50]" :total="total" @change="load" />
      </div>
    </div>

    <el-drawer v-model="detailVisible" :title="$tp('复核详情')" size="min(620px, 94vw)">
      <div v-loading="detailLoading" class="detail-content">
        <div v-if="detail" class="detail-toolbar">
          <el-button :loading="detailLoading" @click="openDetail(detail)">{{ $tp('刷新复核结果') }}</el-button>
        </div>
        <video v-if="mediaUrl && snapshot.videoOnly" :src="mediaUrl" controls muted playsinline class="event-image" />
        <el-image v-else-if="mediaUrl" :src="mediaUrl" fit="contain" class="event-image" :preview-src-list="[mediaUrl]" />
        <DetectionStepTrace
          v-if="detail && hasFlowData"
          title="节点判断过程"
          :flow-name="reviewFlow?.flowName || reviewFlow?.name || ''"
          :flow-revision="reviewFlow?.flowRevision ?? reviewFlow?.revision ?? null"
          :steps="reviewTraceSteps"
          max-height="320px"
        />
        <el-descriptions v-if="detail" :column="1" border class="detail-descriptions">
          <el-descriptions-item v-if="detail.sourceMessageId?.startsWith('cloud-device:')" :label="$tp('云端智能')">
            {{ $tp('小模型检测') }} → {{ $tp('大模型复核') }}
          </el-descriptions-item>
          <el-descriptions-item :label="$tp('复核状态')">{{ statusLabel(detail.reviewStatus) }}</el-descriptions-item>
          <el-descriptions-item v-if="snapshot.deviceModelId" :label="$tp('设备模型 ID')">
            <span data-i18n-ignore>{{ snapshot.deviceModelId }}</span>
          </el-descriptions-item>
          <el-descriptions-item v-if="snapshot.modelName" :label="$tp('复核模型')">
            <span data-i18n-ignore>{{ snapshot.providerName }} / {{ snapshot.modelName }}</span>
          </el-descriptions-item>
          <el-descriptions-item v-if="snapshot.evidenceMode" :label="$tp('复核依据')">
            {{ $tp(({ IMAGE: '抓拍图片', FRAMES: '多帧对比', VIDEO: '短视频', TRACK_FRAMES: '跟踪与多帧', TRACK_VIDEO: '跟踪与短视频' })[snapshot.evidenceMode] || snapshot.evidenceMode) }}
          </el-descriptions-item>
          <el-descriptions-item v-if="snapshot.decisionThreshold != null" :label="$tp('复核置信度阈值')">
            {{ Number((snapshot.decisionThreshold * 100).toFixed(2)) }}%
          </el-descriptions-item>
          <el-descriptions-item v-if="snapshot.maxRetries != null" :label="$tp('失败重试次数')">{{ snapshot.maxRetries }}</el-descriptions-item>
          <el-descriptions-item v-if="snapshot.reviewPrompt" :label="$tp('提示词')">
            <details><summary>{{ $tp('查看实际提示词') }}</summary><pre data-i18n-ignore>{{ snapshot.reviewPrompt }}</pre></details>
          </el-descriptions-item>
          <el-descriptions-item :label="$tp('模型结论')">{{ detail.decision || '-' }}</el-descriptions-item>
          <el-descriptions-item :label="$tp('置信度')">{{ detail.confidence ?? '-' }}</el-descriptions-item>
          <el-descriptions-item :label="$tp('判断原因')"><span data-i18n-ignore>{{ detail.reason || '-' }}</span></el-descriptions-item>
          <el-descriptions-item :label="$tp('错误信息')"><span data-i18n-ignore>{{ detail.lastError || '-' }}</span></el-descriptions-item>
          <el-descriptions-item :label="$tp('正式事件 ID')"><span data-i18n-ignore>{{ detail.formalEventId || '-' }}</span></el-descriptions-item>
          <el-descriptions-item :label="$tp('原始响应')">
            <details v-if="hasFlowData && detail.rawResponse" class="raw-details">
              <summary>{{ $tp('查看原始响应') }}</summary>
              <pre data-i18n-ignore>{{ formattedRawResponse }}</pre>
            </details>
            <pre v-else data-i18n-ignore>{{ detail.rawResponse || '-' }}</pre>
          </el-descriptions-item>
        </el-descriptions>
        <div v-if="detail && canManualReview(detail.reviewStatus)" class="manual-actions">
          <el-button type="danger" @click="manual('REJECTED')">{{ $tp('确认误报') }}</el-button>
          <el-button type="success" @click="manual('CONFIRMED')">{{ $tp('确认事件') }}</el-button>
        </div>
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { translatePhrase as uiText } from '@/i18n'

import { computed, onMounted, reactive, ref, watch } from 'vue'
import { useRoute } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import {
  getEventMediaViewUrl,
  getLlmReviewTask,
  getLlmReviewTasks,
  submitLlmManualDecision
} from '@/api/llmReview'
import DetectionStepTrace from './cloudAi/DetectionStepTrace.vue'

const ACTIVE_REVIEW_STATUSES = new Set(['PENDING', 'PROCESSING', 'RETRY'])
const statusOptions = [
  { label: '待复核', value: 'PENDING' },
  { label: '复核中', value: 'PROCESSING' },
  { label: '等待重试', value: 'RETRY' },
  { label: '确认事件', value: 'CONFIRMED' },
  { label: '确认误报', value: 'REJECTED' },
  { label: '需要人工复核', value: 'MANUAL_REVIEW' },
  { label: '复核失败', value: 'ERROR' }
]
const query = reactive({ current: 1, size: 10, status: '', algorithmId: '' })
const route = useRoute()
const rows = ref([])
const total = ref(0)
const loading = ref(false)
const detailVisible = ref(false)
const detailLoading = ref(false)
const detail = ref(null)
const snapshot = computed(() => {
  const raw = detail.value?.configSnapshotJson
  if (!raw) return {}
  if (typeof raw === 'object' && !Array.isArray(raw)) return raw
  try {
    const parsed = JSON.parse(raw)
    return parsed && typeof parsed === 'object' && !Array.isArray(parsed) ? parsed : {}
  } catch {
    return {}
  }
})
const mediaUrl = ref('')

function isTraceStepObject(item) {
  if (!item || typeof item !== 'object' || Array.isArray(item)) return false
  return (
    'kind' in item ||
    'hit' in item ||
    'uncertain' in item ||
    'modelName' in item ||
    'modelId' in item ||
    'confidence' in item ||
    'reason' in item
  )
}

function normalizeStepWhen(when) {
  const value = typeof when === 'string' ? when.trim().toUpperCase() : ''
  return value === 'ALWAYS' || value === 'HIT' ? value : null
}

function normalizeStepKind(kind) {
  return String(kind || '').trim().toUpperCase()
}

function resolveTraceOutcome(traceItem, fallbackStatus = 'UNKNOWN') {
  if (!traceItem) return fallbackStatus
  if (traceItem.uncertain === true) return 'UNCERTAIN'
  if (traceItem.hit === true) return 'HIT'
  if (traceItem.hit === false) return 'MISS'
  return fallbackStatus
}

const reviewFlow = computed(() => {
  const flow = snapshot.value?.reviewFlow
  return flow && typeof flow === 'object' && !Array.isArray(flow) ? flow : null
})

const reviewFlowSteps = computed(() => (
  Array.isArray(reviewFlow.value?.steps)
    ? reviewFlow.value.steps.filter(step => step && typeof step === 'object' && !Array.isArray(step))
    : []
))

const parsedRawTrace = computed(() => {
  const raw = detail.value?.rawResponse
  if (!raw) return []
  let parsed = null
  if (Array.isArray(raw)) {
    parsed = raw
  } else if (typeof raw === 'string') {
    const trimmed = raw.trim()
    if (!trimmed.startsWith('[')) return []
    try {
      parsed = JSON.parse(trimmed)
    } catch {
      return []
    }
  }
  if (!Array.isArray(parsed) || !parsed.length) return []
  const valid = parsed.some(isTraceStepObject) && parsed.every(item => item == null || isTraceStepObject(item))
  return valid ? parsed : []
})

const hasFlowData = computed(() => (
  reviewFlowSteps.value.length > 0 ||
  parsedRawTrace.value.length > 0 ||
  (reviewFlow.value != null && typeof reviewFlow.value.deviceAlert === 'boolean')
))

const formattedRawResponse = computed(() => {
  const raw = detail.value?.rawResponse
  if (!raw) return '-'
  if (typeof raw !== 'string') {
    try { return JSON.stringify(raw, null, 2) } catch { return String(raw) }
  }
  try {
    return JSON.stringify(JSON.parse(raw), null, 2)
  } catch {
    return raw
  }
})

const reviewTraceSteps = computed(() => {
  if (!hasFlowData.value) return []
  const flow = reviewFlow.value
  const configuredSteps = reviewFlowSteps.value
  const trace = parsedRawTrace.value
  const unrunStatus = ACTIVE_REVIEW_STATUSES.has(detail.value?.reviewStatus) ? 'PENDING' : 'SKIPPED'
  const result = []

  const deviceTrace = trace[0] || null
  const deviceStatus = deviceTrace ? resolveTraceOutcome(deviceTrace, 'HIT') : 'HIT'
  let deviceAlertState = null
  if (typeof flow?.deviceAlert === 'boolean') {
    if (!flow.deviceAlert) {
      deviceAlertState = 'NO_ALERT'
    } else if (deviceStatus === 'MISS' || deviceStatus === 'UNCERTAIN') {
      deviceAlertState = 'NOT_TRIGGERED'
    } else {
      deviceAlertState = deviceTrace ? 'TRIGGERED' : 'CONFIGURED'
    }
  } else if (deviceTrace && (deviceStatus === 'MISS' || deviceStatus === 'UNCERTAIN')) {
    deviceAlertState = 'NOT_TRIGGERED'
  }

  result.push({
    stepNumber: 1,
    origin: 'DEVICE',
    kind: deviceTrace?.kind || 'SMALL',
    modelName: deviceTrace?.modelName || '',
    modelId: deviceTrace?.modelId || snapshot.value?.deviceModelId || '',
    status: deviceStatus,
    score: deviceTrace?.confidence ?? null,
    threshold: deviceTrace?.threshold ?? deviceTrace?.confidenceThreshold ?? null,
    alertState: deviceAlertState,
    when: null,
    reason: deviceTrace?.reason || '',
    prompt: '',
    isTriggerStep: deviceAlertState === 'TRIGGERED'
  })

  const cloudTrace = trace.slice(1)
  // The runtime stops at the first closed edge. A trace is always a prefix, even for repeated models.
  for (let i = 0; i < configuredSteps.length; i++) {
    const cfg = configuredSteps[i]
    const cfgWhen = normalizeStepWhen(cfg.when)
    const traceItem = cloudTrace[i]
    const executed = traceItem != null
    const status = executed ? resolveTraceOutcome(traceItem) : unrunStatus

    const alertCfg = typeof cfg.alert === 'boolean'
      ? cfg.alert
      : (typeof traceItem?.alert === 'boolean' ? traceItem.alert : null)
    let alertState = null
    if (alertCfg === false) {
      alertState = 'NO_ALERT'
    } else if (alertCfg === true) {
      if (!executed) alertState = 'CONFIGURED'
      else if (status === 'HIT') alertState = 'TRIGGERED'
      else if (status === 'MISS' || status === 'UNCERTAIN') alertState = 'NOT_TRIGGERED'
      else alertState = 'CONFIGURED'
    } else if (executed && (status === 'MISS' || status === 'UNCERTAIN')) {
      alertState = 'NOT_TRIGGERED'
    }

    result.push({
      stepNumber: i + 2,
      origin: 'CLOUD',
      kind: traceItem?.kind || cfg.kind || '',
      modelName: traceItem?.modelName || cfg.modelName || '',
      modelId: traceItem?.modelId || cfg.modelId || '',
      status,
      score: executed ? (traceItem.confidence ?? null) : null,
      threshold: cfg.confidence ?? traceItem?.threshold ?? traceItem?.confidenceThreshold ?? null,
      alertState,
      when: cfgWhen,
      reason: executed ? (traceItem.reason || '') : '',
      prompt: typeof cfg.prompt === 'string' ? cfg.prompt : '',
      isTriggerStep: alertState === 'TRIGGERED'
    })
  }

  let traceCursor = configuredSteps.length
  while (traceCursor < cloudTrace.length) {
    const traceItem = cloudTrace[traceCursor]
    traceCursor += 1
    if (!traceItem) continue
    const status = resolveTraceOutcome(traceItem, 'UNKNOWN')
    let alertState = null
    if (typeof traceItem.alert === 'boolean') {
      if (!traceItem.alert) alertState = 'NO_ALERT'
      else if (status === 'HIT') alertState = 'TRIGGERED'
      else if (status === 'MISS' || status === 'UNCERTAIN') alertState = 'NOT_TRIGGERED'
    } else if (status === 'MISS' || status === 'UNCERTAIN') {
      alertState = 'NOT_TRIGGERED'
    }
    result.push({
      stepNumber: result.length + 1,
      origin: 'CLOUD',
      kind: traceItem.kind || '',
      modelName: traceItem.modelName || '',
      modelId: traceItem.modelId || '',
      status,
      score: traceItem.confidence ?? null,
      threshold: traceItem.threshold ?? traceItem.confidenceThreshold ?? null,
      alertState,
      when: null,
      reason: traceItem.reason || '',
      prompt: '',
      isTriggerStep: alertState === 'TRIGGERED'
    })
  }

  return result
})

const statusLabel = status => statusOptions.find(item => item.value === status)?.label || status
const statusType = status => ({ CONFIRMED: 'success', REJECTED: 'info', ERROR: 'danger', MANUAL_REVIEW: 'warning' }[status] || 'primary')
const canManualReview = status => ['MANUAL_REVIEW', 'ERROR', 'RETRY', 'REJECTED'].includes(status)

async function load() {
  loading.value = true
  try {
    const params = { current: query.current, size: query.size }
    if (query.status) params.status = query.status
    if (query.algorithmId) params.algorithmId = query.algorithmId
    const response = await getLlmReviewTasks(params)
    rows.value = response.data?.records || []
    total.value = response.data?.total || 0
  } finally {
    loading.value = false
  }
}

function search() {
  query.current = 1
  load()
}

async function openDetail(row) {
  detailVisible.value = true
  detailLoading.value = true
  detail.value = null
  mediaUrl.value = ''
  try {
    const taskResponse = await getLlmReviewTask(row.id)
    detail.value = taskResponse.data
    const mediaResponse = detail.value?.mediaId
      ? await getEventMediaViewUrl(detail.value.mediaId).catch(() => null)
      : null
    mediaUrl.value = mediaResponse?.data || ''
  } finally {
    detailLoading.value = false
  }
}

async function manual(decision) {
  const text = decision === 'CONFIRMED' ? '确认该事件并进入主动安全流程' : '确认该事件为误报'
  await ElMessageBox.confirm(uiText('确定{value0}吗？', { value0: text }), uiText('人工复核'), { type: 'warning' })
  const response = await submitLlmManualDecision(detail.value.id, decision)
  if (response.code !== 200) throw new Error(response.message || '人工复核失败')
  detail.value = response.data
  ElMessage.success(uiText('人工复核已提交'))
  await load()
}

watch(() => route.query.taskId, taskId => {
  if (typeof taskId === 'string' && /^\d+$/.test(taskId)) openDetail({ id: taskId })
}, { immediate: true })
onMounted(load)
</script>

<style scoped>
.review-page { padding: 0; background: transparent; }
.page-card { background: #fff; border-radius: 10px; padding: 16px 20px; min-height: calc(100vh - 105px); }
.page-header { display: flex; align-items: center; justify-content: space-between; gap: 12px 16px; margin-bottom: 12px; padding-bottom: 0; border-bottom: 0; }
.page-header > div { display: flex; align-items: baseline; flex-wrap: wrap; gap: 4px 12px; min-width: 0; }
.page-header h2 { margin: 0; font-size: 17px; font-weight: 600; line-height: 24px; color: #1F2329; white-space: nowrap; }
.page-header p { margin: 0; font-size: 12.5px; line-height: 20px; color: #8A8F99; }
.filters { margin-bottom: 8px; }
.filters :deep(.el-form-item) { margin-bottom: 8px; }
.pagination { display: flex; justify-content: flex-end; margin-top: 14px; }
.detail-content { min-height: 300px; display: flex; flex-direction: column; gap: 14px; }
.detail-toolbar { display: flex; align-items: center; justify-content: flex-start; gap: 8px; }
.event-image { width: 100%; height: 260px; background: #f5f7fa; border-radius: 6px; }
.detail-descriptions :deep(.el-descriptions__table) { table-layout: fixed; width: 100%; }
.detail-descriptions :deep(.el-descriptions__label) { width: 124px; word-break: break-word; }
.detail-descriptions :deep(.el-descriptions__content) { overflow-wrap: anywhere; word-break: break-word; }
.raw-details summary { cursor: pointer; color: #2563eb; user-select: none; }
.raw-details pre { margin-top: 6px; max-height: 220px; overflow: auto; padding: 8px; border-radius: 6px; background: #f8fafc; border: 1px solid #e2e8f0; font-size: 12px; line-height: 1.45; }
.manual-actions { display: flex; justify-content: flex-end; flex-wrap: wrap; gap: 8px; margin-top: 4px; }
pre { margin: 0; white-space: pre-wrap; word-break: break-word; overflow-wrap: anywhere; }

@media (max-height: 820px) {
  .event-image { height: 210px; }
}

@media (max-width: 560px) {
  .event-image { height: 190px; }
  .detail-descriptions :deep(.el-descriptions__label) { width: 96px; }
}
</style>
