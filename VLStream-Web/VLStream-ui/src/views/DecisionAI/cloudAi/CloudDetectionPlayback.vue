<template>
  <el-dialog :model-value="true" append-to-body align-center destroy-on-close width="min(1120px, 95vw)"
    :title="$tp('检测画面')" class="cloud-playback-dialog" @close="emit('close')">
    <template #header>
      <div class="playback-title">
        <el-icon><VideoCamera /></el-icon>
        <strong data-i18n-ignore>{{ row.camera.name }}</strong>
        <span>{{ row.camera.protocol }}</span>
      </div>
    </template>
    <div class="playback-layout">
      <section class="live">
        <div class="screen" v-loading="loading" element-loading-background="#111827">
          <div v-if="error" class="failure" role="status">
            <el-icon :size="32"><VideoCamera /></el-icon>
            <span>{{ $tp(error) }}</span>
          </div>
          <template v-else-if="source">
            <VlsDevicePlayer v-if="source.protocol === 'VLSTREAM'" :device="{ id: source.rowId, online: true }"
              :stream-id="source.streamId" />
            <SquareProtocolDevicePlayer v-else-if="source.protocol === 'CUSTOM' || source.square" :source="source"
              :device-name="row.camera.name" />
            <RtspDevicePlayer v-else-if="source.local" :device-id="source.rowId" :protocol="source.protocol" />
            <CloudChannelPlayer v-else :source="source" />
          </template>
        </div>
        <footer>
          <el-icon><VideoPlay /></el-icon><span>{{ $tp('实时画面') }}</span>
          <span v-if="source?.name" class="channel" data-i18n-ignore>{{ source.name }}</span>
          <el-button link :icon="Refresh" :disabled="loading" @click="connect">{{ $tp('重新连接') }}</el-button>
        </footer>
      </section>
      <aside>
        <section class="rule-summary">
          <div class="heading">
            <strong>{{ $tp(vision ? '大模型检测' : 'YOLO 检测') }}</strong>
            <el-tag :type="tag" size="small">{{ $tp(statusError ? '状态待确认' : stopped ? '检测已停用' : status || '等待应用') }}</el-tag>
          </div>
          <p class="model" data-i18n-ignore>{{ vision ? row.modelName : row.rule.name }}</p>
          <p v-if="vision" class="condition" data-i18n-ignore>{{ row.prompt }}</p>
          <p v-if="stopped && !statusError" class="muted">{{ $tp('仅预览，不会启动检测。') }}</p>
          <p v-else-if="statusError" class="muted">{{ $tp('暂时无法更新规则状态') }}</p>
          <p v-else-if="row.message && (!vision || !hasDecision)" class="muted">{{ translateUiMessage(row.message) }}</p>
        </section>
        <section v-if="vision" class="result">
          <strong>{{ $tp('最近检测结果') }}</strong>
          <template v-if="hasDecision">
            <p data-i18n-ignore>{{ row.message }}</p>
            <time>{{ formatTime(Number(row.lastCheck), currentLocale) }}</time>
          </template>
          <p v-else class="muted">{{ $tp('暂无检测结果') }}</p>
        </section>
        <section class="result">
          <strong>{{ $tp(vision ? '最近告警' : '最近检测事件') }}</strong>
          <p v-if="eventFailed" class="muted">{{ $tp('暂时无法获取检测事件') }}
            <el-button link type="primary" @click="loadLatest">{{ $tp('重试') }}</el-button>
          </p>
          <template v-else-if="latest?.eventId">
            <p>{{ cloudEventTitle(latest, currentLocale, detectionClassLabel, translatePhrase) || $tp('检测事件') }}
              <el-tag v-if="latest.reviewPending" size="small" type="warning">{{ $tp(reviewStatus(latest.reviewStatus)) }}</el-tag>
            </p>
            <time>{{ formatTime(Number(latest.detectedAt), currentLocale) }}</time>
            <el-button type="primary" plain :icon="Picture" @click="emit('evidence', latest.eventId)">{{ $tp('查看证据') }}</el-button>
          </template>
          <p v-else class="muted">{{ $tp(latest ? '暂无检测事件' : '加载中') }}</p>
        </section>
      </aside>
    </div>
  </el-dialog>
</template>

<script setup>
import { computed, onBeforeUnmount, onDeactivated, ref, watch } from 'vue'
import { VideoCamera, VideoPlay, Picture, Refresh } from '@element-plus/icons-vue'
import { currentLocale, translatePhrase, translateUiMessage } from '@/i18n'
import { detectionClassLabel } from '@/i18n/detectionClasses'
import { cloudEventTitle } from './cloudEventDisplay.mjs'
import { cloudDevice } from '@/api/cloudDevice'
import { cloudAi } from '@/api/cloudAi'
import { authManager } from '@/utils/auth'
import VlsDevicePlayer from '@/components/VlsDevicePlayer.vue'
import RtspDevicePlayer from '@/components/RtspDevicePlayer.vue'
import SquareProtocolDevicePlayer from '@/views/VideoAggregation/components/SquareProtocolDevicePlayer.vue'
import CloudChannelPlayer from './CloudChannelPlayer.vue'
import { resolvePlayback, sourceKey } from './cloudPlayback.mjs'
import { formatTime } from './presentation'
import { reviewStatus } from './cloudReview.mjs'

const props = defineProps({ row: { type: Object, required: true }, engine: { type: String, required: true },
  status: String, statusError: Boolean })
const emit = defineEmits(['close', 'evidence'])
const source = ref(null), loading = ref(false), error = ref('')
const latest = ref(null), eventFailed = ref(false)
const identity = authManager.getIdentitySnapshot()
const vision = computed(() => props.engine === 'vision')
const stopped = computed(() => !props.row.enabled && props.row.state !== 'STOPPING')
const hasDecision = computed(() => props.row.lastCheck && props.row.message && ['RUNNING', 'UNCERTAIN'].includes(props.row.state))
const tag = computed(() => props.statusError || stopped.value ? 'info' : ({
  RUNNING: 'success', ERROR: 'danger', FAILED: 'danger', DEGRADED: 'warning', UNCERTAIN: 'warning'
})[props.row.state] || 'info')

let connection = 0, query = 0
async function connect() {
  if (!authManager.isIdentityCurrent(identity)) return emit('close')
  const request = ++connection
  source.value = null
  loading.value = true
  error.value = ''
  try {
    const selected = await resolvePlayback(props.row.camera, cloudAi.streams)
    if (request !== connection) return
    if (!authManager.isIdentityCurrent(identity)) return emit('close')
    if (selected) source.value = selected
    else error.value = '绑定的视频源已不可用'
  } catch {
    if (request === connection) error.value = '无法访问视频源，请检查设备状态和播放权限。'
  } finally {
    if (request === connection) loading.value = false
  }
}
async function loadLatest() {
  const request = ++query
  try {
    const result = await cloudDevice.latestEvent(props.engine, props.row.id)
    if (request !== query) return
    latest.value = result || {}
    eventFailed.value = false
  } catch {
    if (request === query) eventFailed.value = true
  }
}

// Follow the list's refresh cadence. A new decision must never restart an unchanged stream.
watch(() => sourceKey(props.row.camera), connect, { immediate: true })
watch(() => props.row, () => {
  if (!authManager.isIdentityCurrent(identity)) return emit('close')
  loadLatest()
}, { immediate: true })
onDeactivated(() => emit('close'))
onBeforeUnmount(() => { connection++; query++ })
</script>

<style scoped>
.playback-title, .heading, footer { display: flex; align-items: center; gap: 10px; }
.playback-title { padding-right: 32px; font-size: 17px; color: var(--el-text-color-primary); }
.playback-title .el-icon { color: var(--el-color-primary); font-size: 20px; }
.playback-title strong, .channel { overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.playback-title span, .muted, time { color: var(--el-text-color-secondary); font-size: 13px; }
.playback-layout { display: grid; grid-template-columns: minmax(0, 1fr) minmax(270px, 29%); gap: 18px; align-items: start; }
.live { min-width: 0; border-radius: 10px; overflow: hidden; background: #101829; color: #f3f6fc; }
.screen { width: 100%; aspect-ratio: 16 / 9; max-height: 65vh; background: #080e17; display: grid; grid-template: minmax(0, 1fr) / minmax(0, 1fr); place-items: center; overflow: hidden; }
.screen :deep(.rtsp-device-player), .screen :deep(.square-protocol-player), .screen :deep(video) {
  width: 100%; height: 100%; min-height: 0; max-height: none; object-fit: contain;
}
.screen :deep(.el-empty) { height: 100%; }
.screen :deep(.el-empty__description p) { color: #d5dbe6; }
.failure { display: grid; gap: 12px; justify-items: center; padding: 18px; text-align: center; color: #c3cfe1; }
footer { padding: 6px 12px; min-height: 32px; font-size: 13px; }
footer span:first-of-type { flex-shrink: 0; }
.channel { color: #a4b3c8; }
footer .el-button { font-size: 13px; color: #d3def1; margin-left: auto; padding: 4px; }
footer .el-button:hover { color: white; }
aside { background: var(--el-fill-color-lighter); border: 1px solid var(--el-border-color-lighter); border-radius: 10px;
  min-width: 0; max-height: min(65vh + 44px, 485px); overflow: auto; padding: 0 16px; }
aside section { padding: 16px 0; overflow-wrap: anywhere; }
aside section + section { border-top: 1px solid var(--el-border-color-lighter); }
.heading { flex-wrap: wrap; justify-content: space-between; }
strong { color: var(--el-text-color-primary); font-weight: 600; }
p { margin: 8px 0 0; line-height: 1.6; }
.condition { max-height: 5em; overflow: auto; }
.model { font-size: 13px; color: var(--el-text-color-secondary); }
time { display: block; margin-top: 6px; font-size: 12px; font-variant-numeric: tabular-nums; }
.result > .el-button { margin-top: 12px; }
@media (max-width: 920px) {
  .playback-layout { grid-template-columns: 1fr; gap: 12px; max-height: 76vh; overflow: auto; }
  aside { max-height: none; }
  .screen { max-height: 47vh; }
}
</style>
