<template>
  <div v-loading="loading" class="cloud-ai-evidence-detail">
    <el-alert v-if="error" :title="error" type="error" :closable="false">
      <el-button link type="primary" @click="load">{{ $tp('重新加载') }}</el-button>
    </el-alert>
    <template v-if="event">
      <div class="cloud-ai-inline evidence-head">
        <el-tag>{{ eventTitle }}</el-tag>
        <el-tag v-if="isFlow && detail.flowName" type="info" effect="plain" class="evidence-flow-tag" data-i18n-ignore>{{ detail.flowName }}</el-tag>
        <span class="evidence-meta-text" data-i18n-ignore>{{ headerMeta }}</span>
        <span class="cloud-ai-secondary evidence-time">{{ formatTime(event.detected_at, currentLocale) }}</span>
      </div>

      <div class="cloud-ai-evidence" :class="{ 'cloud-ai-evidence--single': singleImage }">
        <figure v-for="(label, role) in imageRoles" :key="role">
          <el-image
            v-if="event.media?.[role]"
            :src="event.media[role]"
            :preview-src-list="[event.media[role]]"
            fit="contain"
            class="evidence-image"
          >
            <template #error>
              <span class="cloud-ai-help">{{ $tp('图片暂不可用，请刷新') }}</span>
            </template>
          </el-image>
          <el-empty v-else :description="$tp('{label}暂不可用', { label: $tp(label) })" :image-size="55" />
          <figcaption>{{ $tp(label) }}</figcaption>
        </figure>
      </div>

      <section class="cloud-ai-section">
        <h3>
          {{ $tp('告警录像') }}
          <el-tag size="small" :type="event.media_state === 'READY' ? 'success' : event.media_state === 'FAILED' ? 'danger' : 'warning'">
            {{ $tp(mediaLabels[event.media_state] || event.media_state) }}
          </el-tag>
        </h3>
        <video
          v-if="event.media?.video"
          :key="event.media.video"
          class="cloud-ai-video"
          :src="event.media.video"
          controls
          preload="metadata"
          playsinline
          @error="videoError = true"
        />
        <p v-if="videoError" class="cloud-ai-error">{{ $tp('视频暂无法播放，请刷新证据或检查存储服务。') }}</p>
        <p v-if="event.media_state === 'PENDING'" class="cloud-ai-note">
          {{ $tp('正在生成告警后的视频，完成后会补齐到这条事件。') }}
          <el-button link type="primary" @click="load">{{ $tp('刷新证据') }}</el-button>
        </p>
        <p v-else-if="event.media_state === 'FAILED'" class="cloud-ai-error">
          {{ translateUiMessage(detail.mediaError || '录像生成失败，截图与检测结果已保留。') }}
        </p>
        <p v-else-if="!isVision && detail.requestedPreSeconds != null" class="cloud-ai-help">
          {{ $tp('请求前') }} {{ detail.requestedPreSeconds }} {{ $tp('秒 / 后') }} {{ detail.requestedPostSeconds }}
          {{ $tp('秒；实际前') }} {{ Number(detail.actualPreSeconds || 0).toFixed(1) }}
          {{ $tp('秒 / 后') }} {{ Number(detail.actualPostSeconds || 0).toFixed(1) }} {{ $tp('秒。') }}
          {{ event.media_state === 'PARTIAL' ? $tp('启动时间或视频中断导致片段不完整。') : '' }}
        </p>
      </section>

      <section v-if="isFlow" class="cloud-ai-section flow-evidence">
        <DetectionStepTrace
          title="节点判断过程"
          :flow-name="detail.flowName || ''"
          :flow-revision="detail.flowRevision"
          :trigger-step-number="detail.stepNumber"
          :condition="detail.condition || ''"
          :fallback-kind="detail.kind || ''"
          :fallback-reason="detail.reason || ''"
          :fallback-confidence="detail.confidence"
          :steps="flowTraceSteps"
          max-height="340px"
        />
      </section>

      <section v-if="isVision && !isFlow" class="cloud-ai-section">
        <h3>{{ $tp('告警条件') }}</h3>
        <p data-i18n-ignore>{{ detail.condition }}</p>
        <p data-i18n-ignore>{{ detail.reason }} · {{ formatScore(detail.confidence) }}</p>
      </section>

      <section v-else-if="showDetectionSection" class="cloud-ai-section">
        <p v-if="detail.observation" class="cloud-ai-help">
          {{ detail.observation.zoneName }} · {{ $tp(detail.observation.mode === 'absence' ? '连续无人' : '画面持续变化') }}
          {{ (detail.observation.durationMs / 1000).toFixed(1) }} {{ $tp('秒') }}
        </p>
        <template v-else>
          <h3>{{ $tp('检测目标') }}</h3>
          <el-table :data="detections" max-height="250" size="small">
            <el-table-column :label="$tp('类别')">
              <template #default="{ row }">{{ detectionClassLabel(detail.labels?.[row.classId], currentLocale) ?? row.classId }}</template>
            </el-table-column>
            <el-table-column v-if="detections.some(item => item.zoneName)" :label="$tp('告警区域')" min-width="140">
              <template #default="{ row }"><span data-i18n-ignore>{{ row.zoneName || '—' }}</span></template>
            </el-table-column>
            <el-table-column :label="$tp('置信度')">
              <template #default="{ row }">{{ formatScore(row.confidence) }}</template>
            </el-table-column>
            <el-table-column v-if="detections.some(item => item.areaRatio != null)" :label="$tp('画面占比')">
              <template #default="{ row }">{{ formatScore(row.areaRatio) }}</template>
            </el-table-column>
            <el-table-column v-if="detections.some(item => Array.isArray(item.box))" :label="$tp('目标位置')" min-width="175">
              <template #default="{ row }">{{ Array.isArray(row.box) && row.box.length ? row.box.join(', ') : '—' }}</template>
            </el-table-column>
          </el-table>
        </template>
      </section>

      <p class="cloud-ai-help">
        {{ $tp('事件编号：') }}{{ event.eventId }}
        <template v-if="event.reviewPending"> · {{ $tp('大模型复核') }} · {{ $tp(reviewStatus(event.reviewStatus)) }}</template>
        <template v-else>{{ $tp('· 与主动安全共用事件及处置状态。') }}</template>
      </p>
    </template>
  </div>
</template>

<script setup>
import { computed, onUnmounted, ref, watch } from 'vue'
import { currentLocale, translatePhrase, translateUiMessage } from '@/i18n'
import { detectionClassLabel } from '@/i18n/detectionClasses'
import { cloudError } from '@/api/cloudAi'
import { cloudDevice } from '@/api/cloudDevice'
import { authManager } from '@/utils/auth'
import { cloudEventTitle } from './cloudEventDisplay.mjs'
import { formatTime } from './presentation'
import { reviewStatus } from './cloudReview.mjs'
import DetectionStepTrace from './DetectionStepTrace.vue'
import './cloud-ai.css'

const props = defineProps({ eventId: { type: [String, Number], required: true } })
const event = ref(null), error = ref(''), loading = ref(false), videoError = ref(false)
const mediaLabels = { PENDING: '生成中', READY: '完整片段', PARTIAL: '部分片段', FAILED: '录像失败' }
const identity = authManager.getIdentitySnapshot()
let generation = 0

const detail = computed(() => event.value?.detail || {})
const isVision = computed(() => detail.value.source === 'CLOUD_VISION')
const flowTrace = computed(() => Array.isArray(detail.value.trace) ? detail.value.trace : [])
const flowTraceSteps = computed(() => {
  const triggerNo = detail.value.stepNumber != null && String(detail.value.stepNumber).trim() !== ''
    ? Number(detail.value.stepNumber)
    : NaN
  return flowTrace.value
    .filter(item => item && typeof item === 'object' && !Array.isArray(item))
    .map((item, index) => {
      const stepNumber = index + 1
      const status = item.uncertain === true
        ? 'UNCERTAIN'
        : item.hit === true
          ? 'HIT'
          : item.hit === false
            ? 'MISS'
            : 'UNKNOWN'
      const isTrigger = Number.isFinite(triggerNo) && stepNumber === triggerNo
      let alertState = null
      if (isTrigger) {
        alertState = 'TRIGGERED'
      } else if (typeof item.alert === 'boolean') {
        if (!item.alert) alertState = 'NO_ALERT'
        else if (status === 'HIT') alertState = 'CONFIGURED'
        else if (status === 'MISS' || status === 'UNCERTAIN') alertState = 'NOT_TRIGGERED'
        else alertState = 'CONFIGURED'
      } else if (status === 'MISS' || status === 'UNCERTAIN') {
        alertState = 'NOT_TRIGGERED'
      }
      const when = typeof item.when === 'string' ? item.when.trim().toUpperCase() : ''
      return {
        stepNumber,
        origin: '',
        kind: item.kind || '',
        modelName: item.modelName || '',
        modelId: item.modelId || '',
        status,
        score: item.confidence ?? null,
        threshold: item.threshold ?? item.confidenceThreshold ?? null,
        alertState,
        when: when === 'ALWAYS' || when === 'HIT' ? when : null,
        reason: item.reason || '',
        prompt: typeof item.prompt === 'string' ? item.prompt : '',
        isTriggerStep: isTrigger
      }
    })
})
const isFlow = computed(() => Boolean(
  String(detail.value.flowName || '').trim() ||
  (detail.value.flowRevision != null && String(detail.value.flowRevision).trim() !== '') ||
  (detail.value.stepNumber != null && String(detail.value.stepNumber).trim() !== '') ||
  flowTraceSteps.value.length ||
  detail.value.source === 'CLOUD_FLOW'
))
const detections = computed(() => Array.isArray(detail.value.detections) ? detail.value.detections : [])
const showDetectionSection = computed(() => {
  if (detail.value.observation) return true
  if (isFlow.value) return detections.value.length > 0
  return true
})
const imageRoles = computed(() => {
  if (isVision.value) return { original: '原始画面' }
  if (isFlow.value && !event.value?.media?.annotated) return { original: '原始画面' }
  return { annotated: '算法标框', original: '原始画面' }
})
const singleImage = computed(() => Object.keys(imageRoles.value).length === 1)
const eventTitle = computed(() => {
  const title = cloudEventTitle(event.value, currentLocale.value, detectionClassLabel, translatePhrase)
  if (title) return title
  return isFlow.value ? translatePhrase('检测流程') : translatePhrase('检测事件')
})
const headerMeta = computed(() => [detail.value.cameraName, detail.value.modelName].filter(Boolean).join(' · '))

function formatScore(value) {
  if (value == null || value === '') return '—'
  const raw = Number(value)
  if (!Number.isFinite(raw)) return '—'
  const pct = raw <= 1 ? raw * 100 : raw <= 100 ? raw : NaN
  return Number.isFinite(pct) ? `${pct.toFixed(1)}%` : '—'
}

async function load() {
  const request = ++generation
  loading.value = true
  error.value = ''
  videoError.value = false
  try {
    const data = await cloudDevice.event(props.eventId)
    if (request === generation && authManager.isIdentityCurrent(identity)) event.value = data
  } catch (failure) {
    if (request === generation) error.value = cloudError(failure)
  } finally {
    if (request === generation) loading.value = false
  }
}

watch(() => props.eventId, () => {
  event.value = null
  load()
}, { immediate: true })
onUnmounted(() => generation++)
</script>

<style scoped>
.evidence-head {
  flex-wrap: wrap;
  gap: 6px 8px;
  margin-bottom: 16px;
}
.evidence-flow-tag {
  max-width: 100%;
  height: auto;
  white-space: normal;
  overflow-wrap: anywhere;
}
.evidence-meta-text {
  min-width: 0;
  overflow-wrap: anywhere;
  word-break: break-word;
}
.evidence-time {
  margin-top: 0;
  margin-inline-start: auto;
}
.evidence-image {
  width: 100%;
  aspect-ratio: 16 / 9;
  background: #152033;
  border-radius: 6px;
}
.flow-evidence {
  min-width: 0;
}
</style>
