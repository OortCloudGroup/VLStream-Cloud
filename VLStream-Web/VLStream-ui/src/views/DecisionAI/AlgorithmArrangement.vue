<template>
  <DeviceClassificationLayout protocol-type="VLSTREAM" readonly @filter-change="classificationFilter" :show-assignment="false">
    <div class="algorithm-arrangement tenant_Page draHeaPB">
      <div class="tenant_content arrangement-shell">
        <div class="arrangement-toolbar">
          <div class="toolbar-title">
            <strong>{{ $tp('算法配置') }}</strong>
          </div>
          <div class="toolbar-actions">
            <span class="selected-count" :class="{ active: selectedDevices.length > 0 && selectedDevices.length <= 20, over: selectedDevices.length > 20 }">
              {{ $tp('已选') }} {{ selectedDevices.length }}/20
            </span>
            <el-button
              v-if="canReview"
              type="primary"
              plain
              :disabled="!selectedDevices.length || selectedDevices.length > 20"
              @click="configureReview(selectedDevices)"
            >
              {{ $tp('批量设置复核') }}
            </el-button>
            <el-button
              type="primary"
              :disabled="!selectedDevices.length || selectedDevices.length > 20"
              @click="configure(selectedDevices, true)"
            >
              {{ $tp('批量下发') }}
            </el-button>
          </div>
        </div>

        <div class="arrangement-filters">
          <el-input v-model="query.keyword" clearable :placeholder="$tp('设备名称 / ID / 序列号')" @keyup.enter="search" />
          <el-button type="primary" plain @click="search">{{ $tp('搜索') }}</el-button>
          <el-button @click="reset">{{ $tp('重置') }}</el-button>
        </div>

        <div v-if="loadError" class="load-error-bar">
          <el-alert :title="loadError" type="error" :closable="false" show-icon />
          <el-button type="primary" plain size="small" @click="loadDevices">{{ $tp('重试') }}</el-button>
        </div>

        <div class="table-wrap">
          <el-table ref="deviceTable" v-loading="loading" :data="devices" row-key="deviceId" stripe height="100%" class="arrangement-table" @selection-change="selectedDevices = $event">
            <el-table-column type="selection" width="40" />
            <el-table-column :label="$tp('设备名称')" min-width="197">
              <template #default="{ row }">
                <div class="device-cell" data-i18n-ignore>
                  <span :title="row.deviceName">{{ row.deviceName || row.deviceId }}</span>
                  <small v-if="row.deviceName" :title="row.deviceId">{{ row.deviceId }}</small>
                </div>
              </template>
            </el-table-column>
            <el-table-column prop="deviceModel" :label="$tp('设备型号')" min-width="125" show-overflow-tooltip />
            <el-table-column :label="$tp('在线状态')" width="76">
              <template #default="{ row }">
                <el-tag size="small" :type="row.online ? 'success' : 'info'" effect="light">{{ $tp(row.online ? '在线' : '离线') }}</el-tag>
              </template>
            </el-table-column>
            <el-table-column :label="$tp('设备已装小模型')" min-width="121" show-overflow-tooltip>
              <template #default="{ row }"><span class="model-cell" data-i18n-ignore>{{ reportedModels(row) }}</span></template>
            </el-table-column>
            <el-table-column :label="$tp('操作')" :width="actionWidth" fixed="right">
              <template #default="{ row }">
                <div class="row-ops">
                  <el-button link type="primary" :disabled="!row.online" @click="playDevice(row)">{{ $tp('播放') }}</el-button>
                  <el-button link type="primary" @click="configure([row])">{{ $tp('下发模型') }}</el-button>
                  <LlmReviewScopeButton v-if="canReview" type="DEVICE" :target-id="row.deviceId" :row-id="row.id" :label="row.deviceName || row.deviceId" />
                </div>
              </template>
            </el-table-column>
          </el-table>
        </div>
        <div class="paginationBox"><el-pagination v-model:current-page="query.pageNum" v-model:page-size="query.pageSize" :page-sizes="[10,20,50]" :total="total" layout="total, prev, pager, next, sizes" @current-change="loadDevices" @size-change="search" /></div>
      </div>
    </div>
    <DeviceModelDrawer v-model="showDeployment" :single-model="batchDeployment" :devices="targets" @submitted="submittedInDrawer = true" />
    <DeviceReviewDialog v-if="canReview && reviewTargets.length" :devices="reviewTargets" @close="reviewTargets = []" />
    <el-dialog
      v-model="videoDialogVisible"
      :title="$tp('视频播放')"
      width="65%"
      top="5vh"
      @close="handleVideoClose"
    >
      <div class="video-dialog-content">
        <div v-if="!currentStreamUrl" class="video-empty">{{ $tp('未配置视频流地址') }}</div>

        <iframe
          v-else-if="currentStreamType === 'youtube'"
          class="video-iframe"
          :src="youtubeEmbedUrl"
          frameborder="0"
          allow="autoplay; encrypted-media"
          allowfullscreen
        />

        <div
          v-else-if="currentStreamType === 'cameraRTC'"
          ref="cameraRtcContainer"
          class="video-element camera-rtc-player"
        ></div>

        <video
          v-else-if="currentStreamType === 'hls'"
          ref="hlsVideoPlayer"
          class="video-element"
          controls
          autoplay
          muted
          playsinline
        />

        <video
          v-else-if="currentStreamType === 'rtsp'"
          id="webrtcDirectPlayer"
          ref="webrtcVideoPlayer"
          class="video-element"
          controls
          autoplay
          muted
          playsinline
        />

        <video
          v-else
          ref="nativeVideoPlayer"
          class="video-element"
          :src="currentStreamUrl"
          controls
          autoplay
          muted
          playsinline
        />
      </div>
    </el-dialog>


  </DeviceClassificationLayout>
</template>
<script setup>
import { ref, computed, defineAsyncComponent, onMounted, onUnmounted, nextTick, watch, shallowRef } from 'vue'
import { ElMessage } from 'element-plus'
import Hls from 'hls.js'
import { currentLocale, translatePhrase as uiText } from '@/i18n'
import { canAccessPage } from '@/utils/menuAccess.mjs'
import { menuPermissions } from '@/utils/menuAccessState'
import DeviceClassificationLayout from '@/components/DeviceClassificationLayout/index.vue'
import LlmReviewScopeButton from '@/components/LlmReviewScopeButton.vue'
import DeviceModelDrawer from '@/views/VideoAggregation/components/DeviceModelDrawer.vue'
import { getMqttDevicePage, getMqttDeviceStreams } from '@/api/vlstreamMqttDevice'
import { queryDeviceModels } from '@/api/deviceModels'
import { parseSnapshot } from '@/utils/deviceStateDisplay'
import { formatModelLabel, refreshOnlineInventories } from '@/utils/deviceReview.mjs'
import { captureComputeIdentity } from '@/utils/computeIdentityRequest'
import { ensureWebRTCBackendConfig, WEBRTC_SERVER_BASE_URL } from '@/api/webrtc'
import { getStreamType, getYouTubeEmbedUrl } from '@/views/VideoAggregation/deviceUtils.js'
import { CAMERA_RTC_SOCKET_URL, ensureOPlayer } from '@/utils/oplayer'

const DeviceReviewDialog = defineAsyncComponent(() => import('@/components/DeviceReviewDialog.vue'))
const reviewTargets = ref([])
const batchDeployment = ref(false)
const query = ref({ pageNum: 1, pageSize: 10, keyword: '', protocolType: 'VLSTREAM' })
const devices = ref([]), selectedDevices = ref([]), total = ref(0), loading = ref(false), loadError = ref('')
const deviceTable = ref(null), showDeployment = ref(false), targets = ref([]), submittedInDrawer = ref(false)
const canReview = computed(() => Array.isArray(menuPermissions.value) && canAccessPage('/llm-review-tasks', menuPermissions.value))
const canReadModels = computed(() => Array.isArray(menuPermissions.value) && canAccessPage('/vlstream/device', menuPermissions.value))
const liveModels = ref(new Map())
const actionWidth = computed(() => currentLocale.value.startsWith('zh')
  ? (canReview.value ? 166 : 124)
  : (canReview.value ? 222 : 156))
let listSequence = 0, identityTimer
let identity = captureComputeIdentity()
const errorMessage = ex => ex?.data?.msg || ex?.response?.data?.msg || ex?.message || uiText('设备服务不可用')
function identityCurrent() { try { identity.assertCurrent(); return true } catch { return false } }
function reportedModels(row) {
  const models = (canReadModels.value && row.online && liveModels.value.get(row.deviceId)) || parseSnapshot(row.modelsJson)
  if (!models) return uiText('未上报')
  return models.map(model => {
    const id = model?.modelId ?? model?.algorithmId
    if (model?.modelName && model.modelName !== id) return formatModelLabel(model.modelName, uiText('小模型'))
    return model?.modelName || model?.fileName || (typeof id === 'string' || Number.isSafeInteger(id) ? id : '')
  }).filter(Boolean).join('、') || uiText('无模型')
}
async function loadDevices() {
  const sequence = ++listSequence
  const requestIdentity = captureComputeIdentity()
  selectedDevices.value = []; deviceTable.value?.clearSelection()
  loading.value = true; loadError.value = ''
  try {
    const result = await getMqttDevicePage({ ...query.value })
    requestIdentity.assertCurrent()
    if (sequence !== listSequence) return
    if (!Array.isArray(result?.rows)) throw new Error('设备列表格式不正确')
    liveModels.value.clear()
    devices.value = result.rows; total.value = Number(result.total || 0)
    // Most heartbeats list built-ins only. Paint the rows immediately, then fill in downloaded models.
    void refreshOnlineInventories(devices.value, queryDeviceModels,
      () => sequence === listSequence && identityCurrent() && canReadModels.value,
      (row, models) => liveModels.value.set(row.deviceId, models))
  } catch (ex) { if (sequence === listSequence && identityCurrent()) { devices.value = []; total.value = 0; loadError.value = errorMessage(ex) } }
  finally { if (sequence === listSequence) loading.value = false }
}
function search() { query.value.pageNum = 1; loadDevices() }
function reset() { query.value = { pageNum: 1, pageSize: 10, keyword: '', protocolType: 'VLSTREAM' }; loadDevices() }
function classificationFilter(filter) { Object.assign(query.value, filter, { pageNum: 1 }); loadDevices() }
function configure(rows, batch = false) {
  if (!identityCurrent() || !rows.length || rows.length > 20) return
  submittedInDrawer.value = false
  batchDeployment.value = batch
  targets.value = rows.map(row => ({ ...row }))
  showDeployment.value = true
}
function configureReview(rows) {
  if (!canReview.value || !identityCurrent() || !rows.length || rows.length > 20) return
  reviewTargets.value = rows.map(({ deviceId }) => ({ deviceId }))
}
async function playDevice(device) {
  const requestIdentity = captureComputeIdentity()
  try {
    const result = await getMqttDeviceStreams(device.id)
    requestIdentity.assertCurrent()
    const stream = (result?.data || []).find(item => item.available && item.sourceUrl)
    if (!stream) throw new Error('设备未上报可用视频源')
    await handlePlay({ ...device, streamUrl: stream.sourceUrl })
  } catch (ex) { if (identityCurrent()) ElMessage.error(errorMessage(ex)) }
}
const videoDialogVisible = ref(false)
const currentVideoDevice = ref(null)
const youtubeEmbedUrl = ref('')
const webrtcVideoPlayer = ref(null)
const hlsVideoPlayer = ref(null)
const nativeVideoPlayer = ref(null)
const hlsInstance = ref(null)
const webrtcPlayer = ref(null)
const cameraRtcContainer = ref(null)
const cameraRtcPlayer = shallowRef(null)
const webrtcPlaySeq = ref(0)

const getDeviceStreamUrl = (device) => {
  return (
    device?.originalRtspUrl ||
    device?.streamUrl ||
    device?.rtspUrl ||
    device?.rtsp ||
    device?.url ||
    ''
  )
}

const currentStreamUrl = computed(() => getDeviceStreamUrl(currentVideoDevice.value))
const currentStreamType = computed(() => getStreamType(currentStreamUrl.value))

// WebRTC ( RTSP )
let WEBRTC_STREAMER_BASE = WEBRTC_SERVER_BASE_URL
// configuration after Generate , Initialize value .
const getWebRtcScriptUrls = () => [
  `${WEBRTC_STREAMER_BASE}/libs/adapter.min.js`,
  `${WEBRTC_STREAMER_BASE}/webrtcstreamer.js`
]
let webrtcScriptLoader = null

const loadScriptTag = (src) => {
  return new Promise((resolve, reject) => {
    if (document.querySelector(`script[src="${src}"]`)) {
      resolve()
      return
    }

    const script = document.createElement('script')
    script.src = src
    script.async = true
    script.onload = () => resolve()
    script.onerror = () => reject(new Error(`Failed to load ${src}`))
    document.head.appendChild(script)
  })
}

const ensureWebRtcStreamerScripts = async () => {
  if (webrtcScriptLoader) return webrtcScriptLoader
  await ensureWebRTCBackendConfig()
  WEBRTC_STREAMER_BASE = WEBRTC_SERVER_BASE_URL
  webrtcScriptLoader = Promise.all(getWebRtcScriptUrls().map(loadScriptTag)).catch((error) => {
    webrtcScriptLoader = null
    throw error
  })
  return webrtcScriptLoader
}

const cleanupWebRTCStream = async () => {
  if (webrtcVideoPlayer.value) {
    webrtcVideoPlayer.value.srcObject = null
    webrtcVideoPlayer.value.onerror = null
    webrtcVideoPlayer.value.onloadeddata = null
  }

  if (webrtcPlayer.value) {
    try {
      if (typeof webrtcPlayer.value.disconnect === 'function') {
        await webrtcPlayer.value.disconnect()
      } else if (typeof webrtcPlayer.value.stop === 'function') {
        await webrtcPlayer.value.stop()
      }
    } catch (error) {
      console.error('Failed to stop WebRTC stream:', error)
    } finally {
      webrtcPlayer.value = null
    }
  }
}

const cleanupHLSStream = () => {
  if (hlsInstance.value) {
    try {
      hlsInstance.value.destroy()
    } catch (error) {
      console.warn('Failed to destroy HLS instance:', error)
    } finally {
      hlsInstance.value = null
    }
  }
  if (hlsVideoPlayer.value) {
    hlsVideoPlayer.value.pause?.()
    hlsVideoPlayer.value.removeAttribute?.('src')
    hlsVideoPlayer.value.load?.()
  }
}

const cleanupNativeStream = () => {
  if (!nativeVideoPlayer.value) return
  nativeVideoPlayer.value.pause?.()
  nativeVideoPlayer.value.removeAttribute?.('src')
  nativeVideoPlayer.value.load?.()
}

const cleanupCameraRTCPlayer = () => {
  if (cameraRtcPlayer.value?.compInstance?.$destroy) {
    cameraRtcPlayer.value.compInstance.$destroy()
  }
  cameraRtcPlayer.value = null

  if (cameraRtcContainer.value) {
    cameraRtcContainer.value.innerHTML = ''
  }
}

const stopPlayback = async () => {
  cleanupHLSStream()
  cleanupNativeStream()
  cleanupCameraRTCPlayer()
  await cleanupWebRTCStream()
}

const playWithWebRTC = async (rtspUrl) => {
  await ensureWebRtcStreamerScripts()
  if (!window.WebRtcStreamer) {
    throw new Error('WebRtcStreamer library not available')
  }

  await nextTick()
  const videoEl = webrtcVideoPlayer.value
  if (!videoEl) {
    throw new Error('Video element not ready')
  }

  await cleanupWebRTCStream()
  webrtcPlayer.value = new window.WebRtcStreamer(videoEl.id, WEBRTC_STREAMER_BASE)
  if (typeof webrtcPlayer.value.connect !== 'function') {
    throw new Error('WebRtcStreamer.connect is not available')
  }
  webrtcPlayer.value.connect(rtspUrl, '', 'rtptransport=tcp&timeout=60')
}

const playWithCameraRTC = async (device) => {
  await ensureOPlayer()
  await nextTick()

  const container = cameraRtcContainer.value
  if (!container) {
    throw new Error('CameraRTC container not ready')
  }

  const deviceId = device?.deviceId || device?.id
  if (!deviceId) {
    throw new Error('CameraRTC requires deviceId')
  }

  cleanupCameraRTCPlayer()
  cameraRtcPlayer.value = new window.OToolBox.OPlayer(container, {
    debuggerMode: false,
    autoSize: true,
    backgroundColor: '#000000',
    showHeader: true,
    webRTCSocketURL: CAMERA_RTC_SOCKET_URL
  })
  cameraRtcPlayer.value.play({
    type: 'cameraRTC',
    src: String(deviceId),
    name: device?.deviceName || device?.name || ''
  })
}

const initHlsPlayer = async (streamUrl) => {
  await nextTick()
  const videoEl = hlsVideoPlayer.value
  if (!videoEl) return

  cleanupHLSStream()

  if (Hls.isSupported()) {
    const hls = new Hls({
      lowLatencyMode: true,
      enableWorker: true
    })
    hls.loadSource(streamUrl)
    hls.attachMedia(videoEl)
    hlsInstance.value = hls
    videoEl.play?.().catch(() => {})
    return
  }

  if (videoEl.canPlayType('application/vnd.apple.mpegurl')) {
    videoEl.src = streamUrl
    videoEl.play?.().catch(() => {})
    return
  }

  throw new Error('HLS not supported in this browser')
}

const playNative = async () => {
  await nextTick()
  nativeVideoPlayer.value?.play?.().catch(() => {})
}

const handlePlay = async (row) => {
  const deviceForPlay = { ...(row || {}) }
  const streamUrl = getDeviceStreamUrl(deviceForPlay)
  if (!streamUrl || !String(streamUrl).trim()) {
    ElMessage.warning(uiText('未配置视频流地址'))
    return
  }

  await stopPlayback()

  currentVideoDevice.value = deviceForPlay
  youtubeEmbedUrl.value = ''
  videoDialogVisible.value = true

  const seq = ++webrtcPlaySeq.value
  await nextTick()
  if (seq !== webrtcPlaySeq.value) return

  try {
    const type = getStreamType(streamUrl)
    if (type === 'youtube') {
      const embedUrl = getYouTubeEmbedUrl(streamUrl)
      if (!embedUrl) {
        throw new Error('Invalid YouTube URL')
      }
      youtubeEmbedUrl.value = embedUrl
      return
    }

    if (type === 'cameraRTC') {
      await playWithCameraRTC(deviceForPlay)
      return
    }

    if (type === 'rtsp') {
      await playWithWebRTC(streamUrl)
      return
    }

    if (type === 'hls') {
      await initHlsPlayer(streamUrl)
      return
    }

    await playNative()
  } catch (error) {
    console.error('Play failed:', error)
    ElMessage.error(uiText('播放失败: {value0}', { value0: error.message || error }))
  }
}

const handleVideoClose = async () => {
  await stopPlayback()
  youtubeEmbedUrl.value = ''
  currentVideoDevice.value = null
}

watch(showDeployment, open => {
  if (!open && submittedInDrawer.value) {
    submittedInDrawer.value = false
    if (identityCurrent()) loadDevices()
  }
})
watch(videoDialogVisible, visible => { if (!visible) stopPlayback() })
onMounted(() => {
  loadDevices()
  identityTimer = setInterval(() => {
    if (identityCurrent()) return
    listSequence++; devices.value = []; selectedDevices.value = []
    liveModels.value.clear()
    reviewTargets.value = []
    targets.value = []; total.value = 0; loading.value = false; showDeployment.value = false; submittedInDrawer.value = false
    videoDialogVisible.value = false; stopPlayback(); identity = captureComputeIdentity()
    loadError.value = uiText('登录身份或租户已变化，请重新加载设备；已发送任务请回原账号核实')
  }, 500)
})
onUnmounted(() => { listSequence++; clearInterval(identityTimer); stopPlayback() })
</script>
<style scoped>
.algorithm-arrangement { padding: 0; box-sizing: border-box; min-width: 0; background: #fff; }
.arrangement-shell { display: flex; flex-direction: column; gap: 12px; min-width: 0; }
.arrangement-toolbar,.toolbar-title,.toolbar-actions,.arrangement-filters,.load-error-bar,.row-ops { display: flex; align-items: center; }
.arrangement-toolbar { justify-content: space-between; gap: 12px; flex-wrap: wrap; min-height: 36px; }
.toolbar-title { min-width: 0; }
.toolbar-title strong { font-size: 18px; line-height: 1.35; color: #182538; font-weight: 600; letter-spacing: -0.01em; }
.toolbar-actions { gap: 10px; flex-wrap: wrap; }
.toolbar-actions .el-button,.arrangement-filters .el-button { margin-left: 0; }
.selected-count { font-size: 13px; color: #64748b; font-variant-numeric: tabular-nums; white-space: nowrap; margin-right: 2px; }
.selected-count.active { color: #2463eb; font-weight: 500; }
.selected-count.over { color: #d13b3b; font-weight: 500; }
.arrangement-filters { gap: 8px; flex-wrap: wrap; }
.arrangement-filters .el-input { width: 260px; max-width: 100%; }
.load-error-bar { gap: 10px; }
.load-error-bar .el-alert { flex: 1; }
.table-wrap { min-width: 0; width: 100%; flex: 1; min-height: 170px; overflow: hidden; }
.device-cell { display: grid; gap: 2px; width: 100%; line-height: 18px; min-width: 0; }
.device-cell span { font-weight: 500; }
.device-cell small { font-size: 11px; color: #697a91; font-family: ui-monospace, Consolas, monospace; }
.device-cell > *, .model-cell { min-width: 0; white-space: nowrap; text-overflow: ellipsis; overflow: hidden; }
.table-wrap :deep(.el-table .cell) { padding: 0 8px; }
.table-wrap :deep(.el-table .cell.el-tooltip) { display: block; line-height: var(--td-min-height); text-overflow: ellipsis; }
.row-ops { gap: 8px; flex-wrap: nowrap; }
.row-ops :deep(.el-button.is-link) { margin: 0 !important; padding-inline: 2px; }
.paginationBox { display: flex; justify-content: flex-end; flex: 0 0 auto; margin-top: 4px; }
.video-dialog-content { height: 60vh; background: #000; display: flex; align-items: center; justify-content: center; }
.video-element { width: 100%; height: 100%; border: 0; }
.video-empty { color: #fff; }

@media (max-width: 760px) {
  .arrangement-filters .el-input { width: 100%; flex: 1 1 200px; }
}
</style>
