<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<template>
  <DeviceClassificationLayout
    protocol-type="VLSTREAM"
    :selected-device-keys="classificationDeviceKeys"
    @filter-change="handleClassificationFilter"
    @assigned="loadDevices"
  >
    <template #category-action="{ type, category }">
      <LlmReviewScopeButton :key="type + category.id" :type="type" :target-id="category.id" :label="category.categoryName" />
    </template>
    <div class="protocol-page">
      <section class="device-panel">
        <header class="device-header">
          <div class="device-heading">
            <h2 class="title">{{ $tp('VLStream 设备') }}</h2>
            <span class="media-chip" :class="'is-' + mediaTagType" :title="mediaError"><i class="media-dot" aria-hidden="true"></i>WVP ZLM {{ $tp(mediaLabel) }}</span>
          </div>
          <div class="filters">
            <el-input v-model="query.keyword" clearable :prefix-icon="Search" :placeholder="$tp('设备名称 / ID / 序列号')" @keyup.enter="search" />
            <el-button type="primary" @click="search">{{ $tp('搜索') }}</el-button>
            <el-button @click="reset">{{ $tp('重置') }}</el-button>
          </div>
        </header>

        <div class="device-stats" role="group" :aria-label="$tp('在线状态')">
          <button v-for="option in onlineOptions" :key="option.key" type="button" class="stat-tile"
            :class="['stat-' + option.key, { active: query.online === option.value }]" :aria-pressed="query.online === option.value"
            @click="filterOnline(option.value)">
            <span class="stat-label"><i class="stat-dot" aria-hidden="true"></i>{{ $tp(option.label) }}</span>
            <strong class="stat-value">{{ deviceStats[option.key] ?? '–' }}</strong>
          </button>
        </div>

        <el-alert v-if="serviceError" :title="serviceError" type="error" :closable="false" show-icon class="service-alert" />

        <div class="device-table-wrap">
          <el-table v-loading="loading" :data="devices" height="100%" scrollbar-always-on class="device-table" @selection-change="handleSelectionChange">
            <el-table-column type="selection" width="44" fixed="left" />
            <el-table-column :label="$tp('设备')" min-width="260">
              <template #default="{ row }">
                <div class="device-cell">
                  <div class="device-name-row">
                    <span class="device-name" :title="row.deviceName">{{ row.deviceName || row.deviceId }}</span>
                    <span class="online-status" :class="row.online ? 'is-online' : 'is-offline'">
                      <span class="status-dot" aria-hidden="true" />{{ row.online ? $tp('在线') : $tp('离线') }}
                    </span>
                  </div>
                  <span class="device-id">{{ row.deviceId }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column :label="$tp('设备型号')" min-width="170">
              <template #default="{ row }">
                <div class="stack-cell">
                  <span>{{ row.deviceModel || '–' }}</span>
                  <span v-if="hasDeviceSerial && row.deviceSerial" class="sub-text">{{ $tp('序列号') }} {{ row.deviceSerial }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column label="IP / RootFS" min-width="150">
              <template #default="{ row }">
                <div class="stack-cell">
                  <span class="mono">{{ row.ipAddr || '–' }}</span>
                  <span v-if="row.firmwareVersion" class="sub-text">RootFS {{ row.firmwareVersion }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column :label="$tp('设备能力')" min-width="180">
              <template #default="{ row }"><span class="clamp-text" :title="capabilityText(row.capabilitiesJson)">{{ capabilityText(row.capabilitiesJson) }}</span></template>
            </el-table-column>
            <el-table-column :label="$tp('最后心跳')" min-width="220">
              <template #default="{ row }">
                <div class="stack-cell nowrap-cell">
                  <span>{{ formatDeviceTime(row.lastHeartbeatTime) }}</span>
                  <span class="sub-text">{{ $tp('最近上线') }} {{ formatDeviceTime(row.lastOnlineTime) }}</span>
                </div>
              </template>
            </el-table-column>
            <el-table-column :label="$tp('操作')" width="290" fixed="right">
              <template #default="{ row }">
                <div class="device-actions">
                  <el-button link type="primary" @click="openDetail(row)">{{ $tp('详情') }}</el-button>
                  <el-button link type="primary" :disabled="row.online !== true" @click="openPreview(row)">{{ $tp('播放') }}</el-button>
                  <LlmReviewScopeButton type="DEVICE" :row-id="row.id" :target-id="row.deviceId" :label="row.deviceName || row.deviceId" />
                  <PlatformRecordingActions protocol="VLSTREAM" :row-id="row.id" :online="row.online === true" />
                </div>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <div class="pagination">
          <el-pagination v-model:current-page="query.pageNum" v-model:page-size="query.pageSize" background
            layout="total, sizes, prev, pager, next" :total="total" @change="loadDevices" />
        </div>
      </section>

      <el-dialog v-model="previewVisible" class="locale-dialog locale-dialog--wide" :title="previewDialogTitle"
        destroy-on-close @closed="releasePreview">
        <div class="stream-bar">
          <span>{{ $tp('视频流') }}</span>
          <el-select v-model="selectedStreamId" :placeholder="$tp('请选择视频流')" @change="startPreview">
            <el-option v-for="stream in streams" :key="stream.id" :value="stream.id"
              :label="`${stream.channelId || stream.streamName || stream.id} (${stream.streamType || stream.protocol || '-'})`" />
          </el-select>
        </div>
        <div v-loading="previewLoading" class="player">
          <rtc-player v-if="webrtcUrl" :video-url="webrtcUrl" :hasaudio="true" />
          <camera-rtc-player v-else-if="cameraRtcConfig" :device-id="cameraRtcConfig.cameraId"
            :socket-url="cameraRtcConfig.socketUrl" />
          <el-empty v-else :description="$tp('请选择可用视频流')" />
        </div>
        <PlatformRecordingActions v-if="currentDevice" protocol="VLSTREAM" :row-id="currentDevice.id" :online="currentDevice.online === true" />
      </el-dialog>

      <el-dialog v-model="detailVisible" class="locale-dialog locale-dialog--wide" :title="$tp('设备详情')" destroy-on-close>
        <div v-loading="detailLoading">
        <el-descriptions v-if="detailDevice" :column="2" border>
          <el-descriptions-item :label="$tp('设备名称')">{{ detailDevice.deviceName || '-' }}</el-descriptions-item>
          <el-descriptions-item :label="$tp('设备 ID')">{{ detailDevice.deviceId || '-' }}</el-descriptions-item>
          <el-descriptions-item :label="$tp('设备型号')">{{ detailDevice.deviceModel || '-' }}</el-descriptions-item>
          <el-descriptions-item :label="$tp('在线状态')">{{ detailDevice.online ? $tp('在线') : $tp('离线') }}</el-descriptions-item>
          <el-descriptions-item :label="$tp('IP 地址')">{{ detailDevice.ipAddr || '-' }}</el-descriptions-item>
          <el-descriptions-item :label="$tp('RootFS 版本')">
            <div class="firmware-version-actions">
              <span>{{ detailDevice.firmwareVersion || '-' }}</span>
              <el-button v-if="firmwareDetail?.availableUpgrades?.length > 0" type="primary" link @click="firmwareVisible = true">{{ $tp('固件升级') }}</el-button>
            </div>
          </el-descriptions-item>
          <el-descriptions-item :label="$tp('开机时间')">
            {{ deviceBootTimeText(detailDevice) }}
          </el-descriptions-item>
          <el-descriptions-item :label="$tp('在线时长')">{{ deviceOnlineDurationText(detailDevice, detailClock) }}</el-descriptions-item>
          <el-descriptions-item :label="$tp('最后心跳')" :span="2">{{ formatDeviceTime(detailDevice.lastHeartbeatTime) }}</el-descriptions-item>
          <el-descriptions-item :label="$tp('设备能力')" :span="2">{{ capabilityText(detailDevice.capabilitiesJson) }}</el-descriptions-item>
          <el-descriptions-item :label="$tp('位置坐标')" :span="2">{{ deviceLocationText(detailDevice) }}</el-descriptions-item>
          <el-descriptions-item :label="$tp('设备管理后台')" :span="2">
            <div class="remote-management-entry">
              <div class="remote-management-toolbar">
                <span v-if="remoteManagementVisible" class="remote-management-status"
                  :class="{ 'is-ready': remoteManagementReady, 'is-warning': remoteManagementStatus?.featureEnabled && remoteManagementStatus?.configured && !remoteManagementReady }">
                  <span class="remote-management-status-dot" aria-hidden="true" />
                  {{ remoteManagementReady ? $tp('远程管理可用') : remoteManagementBlockReason }}
                </span>
                <div v-if="remoteManagementStatus?.featureEnabled" class="remote-management-actions">
                  <el-button type="primary" link
                    :loading="remoteManagementOpening" :disabled="!remoteManagementReady"
                    @click="openRemoteManagement"> {{ $tp('打开管理后台') }} </el-button>
                  <el-button type="primary" link :loading="remoteManagementActionBusy"
                    @click="issueRemoteManagementEnrollment">
                    {{ remoteManagementStatus?.configured ? $tp('重新生成激活码') : $tp('生成激活码') }}
                  </el-button>
                  <el-button v-if="remoteManagementStatus?.configured && remoteManagementStatus?.desiredState !== 'REVOKED'"
                    type="primary" link :loading="remoteManagementActionBusy"
                    @click="changeRemoteManagementState(remoteManagementStatus?.desiredState === 'DISABLED' ? 'ENABLED' : 'DISABLED')">
                    {{ remoteManagementStatus?.desiredState === 'DISABLED' ? $tp('启用') : $tp('停用') }}
                  </el-button>
                  <el-button v-if="remoteManagementStatus?.configured && remoteManagementStatus?.desiredState !== 'REVOKED'"
                    type="danger" link :loading="remoteManagementActionBusy"
                    @click="changeRemoteManagementState('REVOKED')"> {{ $tp('吊销') }} </el-button>
                </div>
              </div>
              <span class="remote-management-note" :title="$tp('通过短期安全会话访问，登录仍使用 IPC 自身账号。')">{{ $tp('通过短期安全会话访问，登录仍使用 IPC 自身账号。') }}</span>
            </div>
          </el-descriptions-item>
        </el-descriptions>

        <div class="model-heading">
          <div class="model-heading-title"><h4>{{ $tp('设备运行模型') }}</h4>
            <span v-if="deploymentRows.length" class="device-deployment-status" aria-live="polite">
              <span v-for="task in deploymentRows" :key="task.requestId" class="device-deployment-row">
                {{ task.modelName }} · {{ $tp(task.label) }}
              </span>
            </span>
            <span class="snapshot-note">{{ $tp('每 5 秒自动刷新') }}</span>
          </div>
          <div>
            <el-button type="primary" :disabled="Boolean(modelBusy)" @click="openModelDeploy">{{ detailDevice?.online ? $tp('模型下发') : $tp('查看模型') }}</el-button>
            <el-button :loading="modelBusy === 'query'" :disabled="Boolean(modelBusy)" @click="refreshModelSection(true)">{{ $tp('刷新') }}</el-button>
          </div>
        </div>
        <el-alert v-if="modelTasksError" :title="modelTasksError" type="warning" :closable="false" show-icon />
        <el-alert v-if="modelError" :title="modelError" type="warning" :closable="false" show-icon />
        <el-table v-loading="modelBusy === 'query'" :data="reportedModels" border scrollbar-always-on :empty-text="liveModels !== null ? $tp('设备当前无模型') : detailDevice?.modelsJson == null ? $tp('设备尚未上报模型信息') : $tp('设备上报的模型列表为空')">
          <el-table-column prop="modelId" :label="$tp('模型 ID')" min-width="140" show-overflow-tooltip />
          <el-table-column prop="modelName" :label="$tp('模型名称')" min-width="140" show-overflow-tooltip>
            <template #default="{ row }">{{ displayModelName(row) }}</template>
          </el-table-column>
          <el-table-column prop="format" :label="$tp('格式')" width="90" />
          <el-table-column :label="$tp('状态')" width="100"><template #default="{ row }">{{ modelStatusText(row.status) }}</template></el-table-column>
          <el-table-column :label="$tp('操作')" width="85" fixed="right">
            <template #default="{ row }">
              <el-button link type="danger" :loading="modelBusy === `delete:${row.modelId}`"
                :disabled="!detailDevice?.online || !row.modelId || Boolean(modelBusy)" @click="removeModel(row)">{{ $tp('删除') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <h4>{{ $tp('视频源') }}</h4>
        <el-table :data="detailStreams" border scrollbar-always-on :empty-text="$tp('设备没有上报视频源')">
          <el-table-column prop="channelId" :label="$tp('通道')" min-width="120" />
          <el-table-column prop="streamType" :label="$tp('码流类型')" width="110" />
          <el-table-column prop="protocol" :label="$tp('协议')" width="90" />
          <el-table-column :label="$tp('默认流')" width="90"><template #default="{ row }">{{ row.defaultStream ? $tp('是') : $tp('否') }}</template></el-table-column>
          <el-table-column :label="$tp('视频源地址')" min-width="220" show-overflow-tooltip>
            <template #default="{ row }">{{ row.sourceUrl || row.url || $tp('未上报') }}</template>
          </el-table-column>
        </el-table>
        </div>
      </el-dialog>
      <DeviceModelDrawer v-model="modelDeployVisible" :device="detailDevice"
        @busy="modelBusy = $event ? 'deploy' : ''" @submitted="refreshModelTasks" />
      <el-dialog v-model="enrollmentVisible" class="locale-dialog" :title="$tp('IPC Agent 激活信息')"
        destroy-on-close>
        <el-alert :title="$tp('激活码只在本次显示。请通过安全渠道交给设备端，设备注册成功后立即失效。')"
          type="warning" :closable="false" show-icon />
        <el-descriptions v-if="enrollmentView" :column="1" border class="enrollment-details">
          <el-descriptions-item :label="$tp('设备 ID')">{{ enrollmentView.deviceId }}</el-descriptions-item>
          <el-descriptions-item :label="$tp('一次性激活码')">
            <el-input :model-value="enrollmentView.enrollmentCode" readonly />
          </el-descriptions-item>
          <el-descriptions-item :label="$tp('过期时间')">{{ formatDeviceTime(enrollmentView.expiresAt) }}</el-descriptions-item>
        </el-descriptions>
      </el-dialog>
      <el-dialog v-model="firmwareVisible" class="locale-dialog locale-dialog--wide" :title="$tp('固件升级')" destroy-on-close>
        <el-alert v-if="firmwareDetail?.upgradeBlockedReason" :title="firmwareDetail.upgradeBlockedReason"
          type="info" :closable="false" show-icon class="firmware-alert" />

        <h4>{{ $tp('可用固件升级') }}</h4>
        <el-table :data="firmwareDetail?.availableUpgrades || []" border scrollbar-always-on :empty-text="$tp('没有更高版本的兼容固件')">
          <el-table-column :label="$tp('目标')" width="90"><template #default>RootFS</template></el-table-column>
          <el-table-column prop="currentVersion" :label="$tp('当前版本')" width="120" />
          <el-table-column prop="latestVersion" :label="$tp('最新版本')" width="120" />
          <el-table-column prop="fileName" :label="$tp('固件包')" min-width="220" show-overflow-tooltip />
          <el-table-column :label="$tp('操作')" width="110" align="center">
            <template #default="{ row }">
              <el-button type="primary" size="small" :loading="deployingFirmware"
                :disabled="!firmwareDetail?.canUpgrade" @click="deployFirmware(row)">{{ $tp('固件升级') }}</el-button>
            </template>
          </el-table-column>
        </el-table>

        <template v-if="firmwareDetail?.latestTask">
          <h4>{{ $tp('最近 OTA 任务') }}</h4>
          <el-descriptions :column="2" border>
            <el-descriptions-item :label="$tp('目标')">RootFS</el-descriptions-item>
            <el-descriptions-item :label="$tp('状态')">
              {{ taskStatusText(firmwareDetail.latestTask.deployStatus) }}
              <el-button v-if="isActiveTask(firmwareDetail.latestTask.deployStatus)" link type="danger"
                :loading="cancellingTask" @click="cancelLatestTask">{{ $tp('终止任务') }}</el-button>
            </el-descriptions-item>
            <el-descriptions-item :label="$tp('版本')">{{ firmwareDetail.latestTask.currentVersion }} → {{ firmwareDetail.latestTask.targetVersion }}</el-descriptions-item>
            <el-descriptions-item :label="$tp('任务 ID')">{{ firmwareDetail.latestTask.requestId }}</el-descriptions-item>
            <el-descriptions-item v-if="firmwareDetail.latestTask.failureReason" :label="$tp('说明')" :span="2">
              {{ firmwareDetail.latestTask.failureReason }}
            </el-descriptions-item>
          </el-descriptions>
        </template>

      </el-dialog>
    </div>
  </DeviceClassificationLayout>
</template>

<script setup>
import LlmReviewScopeButton from '@/components/LlmReviewScopeButton.vue'
import { translatePhrase as uiText } from '@/i18n'
import { useWvpMediaStatus } from '@/utils/useWvpMediaStatus'

import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { monitorDevicePreview } from '@/utils/devicePreviewGuard'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import CameraRtcPlayer from '@/components/CameraRtcPlayer.vue'
import DeviceClassificationLayout from '@/components/DeviceClassificationLayout/index.vue'
import PlatformRecordingActions from '@/components/PlatformRecordingActions.vue'
import RtcPlayer from '@/components/rtcPlayer/index.vue'
import { capabilityText, deviceBootTimeText, deviceOnlineDurationText, deviceLocationText, formatDeviceTime, modelStatusText, parseSnapshot } from '@/utils/deviceStateDisplay'
import { parseCameraRtcConfig } from '@/utils/oplayer'
import { queryDeviceModels, deleteDeviceModel } from '@/api/deviceModels'
import { formatModelLabel } from '@/utils/deviceReview.mjs'
import { getDeviceModelTasks } from '@/api/deviceModelCatalog'
import { captureComputeIdentity } from '@/utils/computeIdentityRequest'
import { deviceDeploymentRows } from '@/utils/deviceModelDeployment.mjs'
import {
  changeIpcTunnelDesiredState,
  createIpcTunnelAccessSession,
  getIpcTunnelStatus,
  issueIpcTunnelEnrollment
} from '@/api/ipcTunnel'
import DeviceModelDrawer from './components/DeviceModelDrawer.vue'
import { translatePhrase } from '@/i18n'
import {
  cancelMqttDeviceFirmwareTask,
  createMqttDevicePreview,
  deployMqttDeviceFirmware,
  getMqttDeviceDetail,
  getMqttDeviceMediaStatus,
  getMqttDeviceOnlineCount,
  getMqttDevicePage,
  getMqttDeviceStreams
} from '@/api/vlstreamMqttDevice'

const loading = ref(false)
const devices = ref([])
const hasDeviceSerial = computed(() => devices.value.some(device => String(device.deviceSerial ?? '').trim().length > 0))
const total = ref(0)
const { mediaLabel, mediaTagType, mediaError, loadMediaStatus } = useWvpMediaStatus(getMqttDeviceMediaStatus)
const serviceError = ref('')
const classificationDeviceKeys = ref([])
const previewVisible = ref(false)
const previewLoading = ref(false)
const currentDevice = ref(null)
const previewDialogTitle = computed(() => {
  const name = currentDevice.value?.deviceName || currentDevice.value?.deviceId || ''
  const title = translatePhrase('实时预览')
  return name ? `${name} - ${title}` : title
})
const streams = ref([])
const selectedStreamId = ref(null)
const webrtcUrl = ref('')
const cameraRtcConfig = ref(null)
const firmwareVisible = ref(false)
const detailVisible = ref(false)
const detailClock = ref(Date.now())
let detailClockTimer
watch(detailVisible, (visible) => {
  clearInterval(detailClockTimer)
  if (visible) {
    detailClock.value = Date.now()
    detailClockTimer = setInterval(() => { detailClock.value = Date.now() }, 1000)
  }
})
onBeforeUnmount(() => clearInterval(detailClockTimer))
const detailLoading = ref(false)
const detailStreams = ref([])
const firmwareDetail = ref(null)
const deployingFirmware = ref(false)
const cancellingTask = ref(false)
const remoteManagementOpening = ref(false)
const remoteManagementActionBusy = ref(false)
const remoteManagementVisible = ref(false)
const remoteManagementStatus = ref(null)
const enrollmentVisible = ref(false)
const enrollmentView = ref(null)
const query = reactive({ pageNum: 1, pageSize: 10, keyword: '', online: undefined })
const detailDevice = computed(() => firmwareDetail.value?.device || currentDevice.value)

const liveModels = ref(null)
const modelBusy = ref('')
const modelError = ref('')
const modelDeployVisible = ref(false)
let modelSession = 0
let modelPollTimer, detailIdentity
const modelTasks = ref([])
const modelTasksError = ref('')
let tasksRefreshing = false
let snapshotRefreshing = false
let remoteStatusRequest = 0
const deploymentRows = computed(() => deviceDeploymentRows(modelTasks.value, detailDevice.value?.deviceId, detailClock.value))
const reportedModels = computed(() => liveModels.value ?? parseSnapshot(detailDevice.value?.modelsJson) ?? [])
const remoteManagementReady = computed(() => {
  const status = remoteManagementStatus.value
  return Boolean(detailDevice.value?.online === true
    && status?.configured
    && status.featureEnabled
    && status.desiredState === 'ENABLED'
    && status.agentOnline
    && status.tunnelStatus === 'ONLINE'
    && status.localWebStatus === 'AVAILABLE'
    && status.routeStatus === 'APPLIED')
})
const remoteManagementBlockReason = computed(() => {
  const status = remoteManagementStatus.value
  if (!status?.featureEnabled) return uiText('功能未启用')
  if (!status?.configured) return uiText('尚未激活')
  if (status.desiredState === 'REVOKED') return uiText('已吊销')
  if (status.desiredState === 'DISABLED') return uiText('已停用')
  if (detailDevice.value?.online !== true) return uiText('设备离线')
  if (!status.agentOnline) return uiText('Agent 离线')
  if (status.routeStatus !== 'APPLIED') return status.routeStatus === 'FAILED' ? uiText('路由应用失败') : uiText('路由待生效')
  if (status.tunnelStatus !== 'ONLINE') return uiText('隧道未连接')
  if (status.localWebStatus !== 'AVAILABLE') return uiText('IPC 后台不可用')
  return uiText('暂不可用')
})

watch(detailVisible, visible => {
  clearInterval(modelPollTimer)
  if (!visible) { modelSession++; modelDeployVisible.value = false; modelTasks.value = [] }
  else modelPollTimer = setInterval(() => refreshModelSection(), 5000)
})

function modelSessionCurrent(session) {
  if (session !== modelSession || !detailVisible.value) return false
  try { detailIdentity?.assertCurrent(); return true } catch {
    modelSession++
    modelTasks.value = []; liveModels.value = null; firmwareDetail.value = null
    currentDevice.value = null; detailVisible.value = false
    return false
  }
}

async function refreshModelTasks() {
  const session = modelSession
  if (tasksRefreshing || !modelSessionCurrent(session) || !detailDevice.value?.deviceId) return
  tasksRefreshing = true
  try {
    const result = await getDeviceModelTasks(detailDevice.value.deviceId)
    if (!modelSessionCurrent(session)) return
    if (!Array.isArray(result?.data)) throw new Error(uiText('设备下发状态返回无效'))
    modelTasks.value = result.data
    modelTasksError.value = ''
  } catch (error) {
    if (modelSessionCurrent(session)) modelTasksError.value = uiText('下发状态刷新失败，当前显示上次结果，将在 5 秒后重试')
  } finally { if (session === modelSession) tasksRefreshing = false }
}

async function refreshModelSnapshot() {
  const session = modelSession
  if (snapshotRefreshing || detailLoading.value || !modelSessionCurrent(session) || !currentDevice.value) return
  snapshotRefreshing = true
  try {
    const result = await getMqttDeviceDetail(currentDevice.value.id, { silentError: true })
    if (!modelSessionCurrent(session)) return
    if (result?.data?.device) {
      const device = { ...result.data.device }
      // Missing/invalid model telemetry is not an explicit empty inventory report.
      if (parseSnapshot(device.modelsJson) === null) device.modelsJson = detailDevice.value?.modelsJson
      if (device.modelsJson !== detailDevice.value?.modelsJson) {
        liveModels.value = null
        modelError.value = ''
      }
      firmwareDetail.value = { ...result.data, device }
    }
  } catch { /* Preserve the last snapshot; the next tick retries. */ }
  finally { if (session === modelSession) snapshotRefreshing = false }
}

async function refreshModelSection(queryDevice = false) {
  const session = modelSession
  if (!modelSessionCurrent(session)) return
  // Each channel has its own in-flight guard: a slow device reply must not delay task progress.
  await Promise.allSettled([refreshModelTasks(), refreshModelSnapshot()])
  if (queryDevice && modelSessionCurrent(session) && !modelDeployVisible.value) await refreshModels()
}

async function refreshModels() {
  if (modelBusy.value || !detailDevice.value?.online) return
  const session = modelSession
  const deviceId = detailDevice.value.deviceId
  const snapshotVersion = detailDevice.value.modelsJson
  modelBusy.value = 'query'
  modelError.value = ''
  try {
    const result = await queryDeviceModels(deviceId, { silentError: true })
    if (!modelSessionCurrent(session)) return
    if (!Array.isArray(result?.data)) throw new Error('设备未返回有效模型列表')
    // A query started against an older heartbeat must not replace a newer report.
    if (snapshotVersion !== detailDevice.value?.modelsJson) return
    if (!result.data.length && parseSnapshot(snapshotVersion)?.length) {
      liveModels.value = null
      modelError.value = ''
      return
    }
    liveModels.value = result.data
  } catch (error) {
    if (modelSessionCurrent(session)) modelError.value = modelErrorMessage(error, '查询设备模型失败')
  } finally { if (session === modelSession) modelBusy.value = '' }
}

function displayModelName(model) {
  return model.modelName && model.modelName !== model.modelId
    ? formatModelLabel(model.modelName, uiText('小模型')) : model.modelId
}

async function removeModel(model) {
  const session = modelSession
  const deviceId = detailDevice.value?.deviceId
  if (modelBusy.value || !detailDevice.value?.online || !model.modelId) return
  try {
    await ElMessageBox.confirm(uiText('确认从当前设备删除“{value0}”？运行中的模型将先停止再卸载，平台模型库文件保留。', { value0: displayModelName(model) }), uiText('删除设备模型'), { type: 'warning' })
  } catch { return }
  if (session !== modelSession || modelBusy.value) return
  modelBusy.value = `delete:${model.modelId}`
  modelError.value = ''
  try {
    await deleteDeviceModel(deviceId, model.modelId)
    if (session !== modelSession) return
    liveModels.value = reportedModels.value.filter(item => item.modelId !== model.modelId)
    ElMessage.success(uiText('设备已确认模型删除成功'))
  } catch (error) {
    if (session === modelSession) modelError.value = modelErrorMessage(error, '删除结果未确认，请刷新列表核实')
  } finally { if (session === modelSession) modelBusy.value = '' }
}

function openModelDeploy() {
  if (modelBusy.value || !detailDevice.value) return
  modelDeployVisible.value = true
}

function errorMessage(error, fallback) { return error?.response?.data?.msg || error?.message || fallback }
function modelErrorMessage(error, fallback) {
  return error?.response?.status === 404
    ? uiText('当前后端尚未提供设备模型管理接口，请更新并重启 VLS 后端后重试')
    : errorMessage(error, fallback)
}

async function loadDevices() {
  loadDeviceStats()
  loading.value = true
  serviceError.value = ''
  try {
    const result = await getMqttDevicePage(query)
    devices.value = result?.rows || []
    total.value = Number(result?.total || 0)
  } catch (error) {
    devices.value = []
    total.value = 0
    serviceError.value = errorMessage(error, 'WVP 服务不可用，无法加载 VLStream 设备')
  } finally { loading.value = false }
}

function search() { query.pageNum = 1; loadDevices() }
// Presentation only: online/offline totals for the stat tiles, scoped to the current
// keyword and classification filters. Failures leave the tiles blank, never the table.
const onlineOptions = [
  { key: 'all', value: undefined, label: '全部' },
  { key: 'online', value: true, label: '在线' },
  { key: 'offline', value: false, label: '离线' }
]
const deviceStats = reactive({ all: null, online: null, offline: null })
let statsRequest = 0
async function loadDeviceStats() {
  const current = ++statsRequest
  const [online, offline] = await Promise.allSettled([
    getMqttDeviceOnlineCount({ ...query, online: true }),
    getMqttDeviceOnlineCount({ ...query, online: false })
  ])
  if (current !== statsRequest) return
  const count = result => result.status === 'fulfilled' ? Number(result.value?.total ?? 0) : null
  deviceStats.online = count(online)
  deviceStats.offline = count(offline)
  deviceStats.all = deviceStats.online === null || deviceStats.offline === null ? null : deviceStats.online + deviceStats.offline
}
function filterOnline(value) { query.online = value; search() }
function reset() {
  Object.assign(query, { pageNum: 1, pageSize: 10, keyword: '', online: undefined, categoryType: undefined, categoryId: undefined, unclassified: undefined })
  loadDevices()
}
function handleSelectionChange(selection) { classificationDeviceKeys.value = selection.map(item => String(item.id)) }
function handleClassificationFilter(filter) { Object.assign(query, filter, { pageNum: 1 }); loadDevices() }

async function openDetail(device) {
  const session = ++modelSession
  detailIdentity = captureComputeIdentity()
  modelTasks.value = []; modelTasksError.value = ''; tasksRefreshing = false; snapshotRefreshing = false
  liveModels.value = null
  modelError.value = ''
  modelBusy.value = ''
  modelDeployVisible.value = false
  currentDevice.value = device
  remoteManagementVisible.value = false
  remoteManagementStatus.value = null
  firmwareDetail.value = null
  detailStreams.value = []
  firmwareVisible.value = false
  detailVisible.value = true
  detailLoading.value = true
  try {
    const [streamsResult, detailResult] = await Promise.all([
      getMqttDeviceStreams(device.id),
      getMqttDeviceDetail(device.id)
    ])
    if (!modelSessionCurrent(session)) return
    detailStreams.value = streamsResult?.data || []
    firmwareDetail.value = detailResult?.data || null
    refreshModelTasks()
    // A saved heartbeat can still list an uninstalled model. Reconcile with the
    // online device on every open, independently of tasks and tunnel loading.
    refreshModels()
    await loadRemoteManagementStatus(device.deviceId)
  }
  catch (error) {
    if (!modelSessionCurrent(session)) return
    detailStreams.value = []
    firmwareDetail.value = null
    ElMessage.error(errorMessage(error, uiText('加载设备详情失败')))
  }
  finally { if (session === modelSession) detailLoading.value = false }
}

async function loadRemoteManagementStatus(deviceId = detailDevice.value?.deviceId) {
  const session = modelSession
  const request = ++remoteStatusRequest
  if (!deviceId || !modelSessionCurrent(session)) return
  const isCurrent = () => request === remoteStatusRequest && modelSessionCurrent(session)
  try {
    const result = await getIpcTunnelStatus(deviceId)
    if (!isCurrent()) return
    remoteManagementStatus.value = result?.data || { configured: false, deviceId }
    remoteManagementVisible.value = true
  } catch (error) {
    if (!isCurrent()) return
    remoteManagementStatus.value = null
    remoteManagementVisible.value = false
  }
}

async function issueRemoteManagementEnrollment() {
  const deviceId = detailDevice.value?.deviceId
  if (!deviceId || remoteManagementActionBusy.value) return
  if (remoteManagementStatus.value?.configured) {
    try {
      await ElMessageBox.confirm(
        uiText('重新生成激活码会立即撤销当前 Agent Token 和未过期的浏览器会话。确认继续？'),
        uiText('重新激活远程管理'), { type: 'warning' }
      )
    } catch { return }
  }
  remoteManagementActionBusy.value = true
  try {
    const result = await issueIpcTunnelEnrollment(deviceId)
    enrollmentView.value = result?.data || null
    enrollmentVisible.value = Boolean(enrollmentView.value?.enrollmentCode)
    await loadRemoteManagementStatus(deviceId)
  } catch (error) {
    if (!error?.response) ElMessage.error(errorMessage(error, uiText('生成Agent激活码失败')))
  } finally {
    remoteManagementActionBusy.value = false
  }
}

async function changeRemoteManagementState(state) {
  const deviceId = detailDevice.value?.deviceId
  if (!deviceId || remoteManagementActionBusy.value) return
  if (state === 'REVOKED') {
    try {
      await ElMessageBox.confirm(
        uiText('吊销后当前 Agent Token、隧道和浏览器会话都将失效，恢复时必须重新激活。确认继续？'),
        uiText('吊销远程管理'), { type: 'warning' }
      )
    } catch { return }
  }
  remoteManagementActionBusy.value = true
  try {
    await changeIpcTunnelDesiredState(deviceId, state)
    await loadRemoteManagementStatus(deviceId)
    ElMessage.success(state === 'ENABLED' ? uiText('远程管理已启用') : state === 'DISABLED' ? uiText('远程管理已停用') : uiText('远程管理已吊销'))
  } finally {
    remoteManagementActionBusy.value = false
  }
}

async function reloadFirmwareDetail() {
  if (!currentDevice.value) return
  const session = modelSession
  const result = await getMqttDeviceDetail(currentDevice.value.id)
  if (session === modelSession) firmwareDetail.value = result?.data || null
}

async function openRemoteManagement() {
  const deviceId = detailDevice.value?.deviceId
  if (!deviceId || !remoteManagementReady.value || remoteManagementOpening.value) return
  const targetWindow = window.open('about:blank', '_blank')
  if (!targetWindow) {
    ElMessage.warning(uiText('浏览器已拦截新窗口，请允许本站打开弹窗后重试'))
    return
  }
  targetWindow.opener = null
  targetWindow.document.title = '正在建立安全连接'
  targetWindow.document.body.textContent = '正在建立 IPC 远程管理安全连接…'
  remoteManagementOpening.value = true
  try {
    const result = await createIpcTunnelAccessSession(deviceId)
    const accessUrl = result?.data?.accessUrl
    if (!accessUrl) throw new Error('平台未返回远程管理访问地址')
    targetWindow.location.replace(accessUrl)
  } catch (error) {
    targetWindow.close()
    if (!error?.response) ElMessage.error(errorMessage(error, uiText('创建远程管理会话失败')))
  } finally {
    remoteManagementOpening.value = false
  }
}

async function deployFirmware(candidate) {
  try {
    await ElMessageBox.confirm(
      uiText('确认将设备升级到 RootFS {value0}？升级过程中设备将重启。', { value0: candidate.latestVersion }),
      uiText('固件升级确认'), { type: 'warning' }
    )
  } catch { return }
  deployingFirmware.value = true
  try {
    await deployMqttDeviceFirmware(currentDevice.value.id, candidate.firmwareId)
    ElMessage.success(uiText('OTA 固件升级指令已下发'))
    await reloadFirmwareDetail()
  } catch (error) {
    ElMessage.error(errorMessage(error, uiText('固件升级指令下发失败')))
  } finally { deployingFirmware.value = false }
}

async function cancelLatestTask() {
  const task = firmwareDetail.value?.latestTask
  if (!task) return
  try {
    await ElMessageBox.confirm(
      uiText('终止只会解除 WVP 平台任务锁，不会向设备发送取消指令。请确认设备已经停止升级后再继续。'),
      uiText('终止 OTA 任务'), { type: 'warning' }
    )
  } catch { return }
  cancellingTask.value = true
  try {
    await cancelMqttDeviceFirmwareTask(currentDevice.value.id, task.requestId)
    ElMessage.success(uiText('平台 OTA 任务已终止'))
    await reloadFirmwareDetail()
  } finally { cancellingTask.value = false }
}

function isActiveTask(status) {
  return ['CREATED', 'PUBLISHED', 'ACCEPTED', 'DOWNLOADING', 'VERIFYING', 'INSTALLING', 'REBOOTING'].includes(status)
}

function taskStatusText(status) {
  return ({
    CREATED: uiText('待发布'), PUBLISHED: uiText('已下发'), ACCEPTED: uiText('设备已接收'), DOWNLOADING: uiText('下载中'),
    VERIFYING: uiText('校验中'), INSTALLING: uiText('安装中'), REBOOTING: uiText('重启中'), SUCCESS: uiText('升级成功'),
    FAILED: uiText('升级失败'), CANCELLED: uiText('已终止'), TIMED_OUT: uiText('已超时')
  })[status] || status || '-'
}

async function openPreview(device) {
  if (device.online !== true) return ElMessage.warning(uiText('设备离线，不允许播放'))
  currentDevice.value = device
  try {
    const data = (await getMqttDeviceStreams(device.id))?.data || []
    streams.value = data
    if (!data.length) return ElMessage.warning(uiText('设备没有上报可用视频流'))
    const preferred = data.find(item => item.defaultStream) || data[0]
    selectedStreamId.value = preferred.id
    previewVisible.value = true
    await startPreview(preferred.id)
  } catch (error) { ElMessage.error(errorMessage(error, uiText('加载视频源失败'))) }
}

let previewGeneration = 0
let stopPreviewMonitor = () => {}
watch(previewVisible, visible => { if (!visible) releasePreview() })

async function startPreview(streamId) {
  releasePreview()
  if (!streamId || !currentDevice.value) return
  const generation = previewGeneration
  const id = currentDevice.value.id
  previewLoading.value = true
  try {
    const device = (await getMqttDeviceDetail(id))?.data?.device
    if (generation !== previewGeneration || !previewVisible.value) return
    if (device?.online !== true) {
      currentDevice.value.online = false
      previewVisible.value = false
      return ElMessage.warning(uiText('设备离线，不允许播放'))
    }
    stopPreviewMonitor = monitorDevicePreview(async () => (await getMqttDeviceDetail(id))?.data?.device, () => {
      releasePreview()
      previewVisible.value = false
      ElMessage.warning(uiText('设备离线或状态无法确认，已停止播放'))
    })
    const stream = (await createMqttDevicePreview(currentDevice.value.id, streamId))?.data || {}
    if (generation !== previewGeneration || !previewVisible.value) return
    if (stream.playMode === 'cameraRTC' && stream.url) {
      cameraRtcConfig.value = parseCameraRtcConfig(stream.url)
      return
    }
    webrtcUrl.value = location.protocol === 'https:' ? (stream.rtcs || stream.webrtcUrl) : (stream.rtc || stream.webrtcUrl)
    if (!webrtcUrl.value) ElMessage.error(uiText('WVP 未返回可用播放地址'))
  } catch (error) { ElMessage.error(errorMessage(error, uiText('创建预览失败'))) }
  finally { previewLoading.value = false }
}

function releasePreview() {
  previewGeneration += 1
  stopPreviewMonitor()
  previewLoading.value = false
  cameraRtcConfig.value = null
  webrtcUrl.value = ''
}

onMounted(() => { loadDevices(); loadMediaStatus() })
onBeforeUnmount(releasePreview)
onBeforeUnmount(() => { modelSession++; clearInterval(modelPollTimer) })
</script>

<style scoped>
.protocol-page { height: 100%; min-height: 0; box-sizing: border-box; display: flex; flex-direction: column; padding: 12px 8px 12px 16px; }
.device-panel { flex: 1; min-height: 0; display: flex; flex-direction: column; gap: 16px; }
.device-header { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px 16px; }
.device-heading { display: flex; align-items: center; gap: 12px; min-width: 0; }
.title { margin: 0; color: #172b4d; font-size: 18px; font-weight: 600; line-height: 26px; white-space: nowrap; }
.media-chip { display: inline-flex; align-items: center; gap: 6px; height: 24px; padding: 0 10px; border-radius: 999px; background: #f2f4f8; color: #64748b; font-size: 12px; font-weight: 500; white-space: nowrap; }
.media-dot { width: 7px; height: 7px; border-radius: 50%; background: currentColor; }
.media-chip.is-success { background: #eaf7f0; color: #1f7a4d; }
.media-chip.is-danger { background: #fdeeee; color: #c93b3b; }
.filters { display: flex; align-items: center; gap: 8px; }
.filters .el-input { width: 280px; }
.filters .el-button { margin: 0; }
.device-stats { display: flex; flex-wrap: wrap; gap: 8px; }
.stat-tile { display: inline-flex; align-items: center; gap: 8px; height: 32px; padding: 0 6px 0 12px; border: 1px solid #e3e8f2; border-radius: 999px; background: #fff; color: #526482; font: inherit; cursor: pointer; transition: border-color 0.2s, background-color 0.2s, color 0.2s; }
.stat-tile:hover { border-color: #b5c8ff; color: var(--el-color-primary); }
.stat-tile:focus-visible { outline: 2px solid var(--el-color-primary); outline-offset: 2px; }
.stat-tile.active { border-color: var(--el-color-primary); background: var(--el-color-primary); color: #fff; }
.stat-label { display: inline-flex; align-items: center; gap: 6px; font-size: 13px; line-height: 20px; }
.stat-dot { width: 7px; height: 7px; border-radius: 50%; background: #2454d6; }
.stat-online .stat-dot { background: #22a06b; }
.stat-offline .stat-dot { background: #98a2b3; }
.stat-tile.active .stat-dot { box-shadow: 0 0 0 2px rgba(255, 255, 255, 0.85); }
.stat-all.active .stat-dot { background: #fff; box-shadow: none; }
.stat-value { min-width: 20px; padding: 0 7px; box-sizing: border-box; border-radius: 999px; background: #f0f3f9; color: #526482; font-size: 12px; font-weight: 600; line-height: 20px; text-align: center; font-variant-numeric: tabular-nums; }
.stat-tile.active .stat-value { background: rgba(255, 255, 255, 0.22); color: #fff; }
@media (prefers-reduced-motion: reduce) { .stat-tile { transition: none; } }
.service-alert { flex: none; }
.device-table-wrap { flex: 1; min-height: 240px; }
.device-table { --el-table-header-bg-color: #f7f8fb; }
.device-table :deep(.el-table__cell) { padding: 10px 0; }
.device-table :deep(th.el-table__cell) { color: #64748b; font-size: 13px; font-weight: 500; }
.device-cell, .stack-cell { display: flex; flex-direction: column; min-width: 0; line-height: 20px; }
.device-name-row { display: flex; align-items: center; gap: 8px; min-width: 0; }
.device-name { min-width: 0; overflow: hidden; color: #172b4d; font-weight: 600; white-space: nowrap; text-overflow: ellipsis; }
.device-id { margin-top: 2px; color: #8a93a6; font-family: ui-monospace, SFMono-Regular, Consolas, monospace; font-size: 12px; line-height: 18px; overflow-wrap: anywhere; }
.sub-text { color: #8a93a6; font-size: 12px; line-height: 18px; }
.nowrap-cell > span { white-space: nowrap; }
.clamp-text { display: -webkit-box; overflow: hidden; -webkit-box-orient: vertical; -webkit-line-clamp: 2; line-height: 20px; }
.mono { font-variant-numeric: tabular-nums; }
.online-status { flex: none; display: inline-flex; align-items: center; height: 20px; padding: 0 8px; border-radius: 999px; font-size: 12px; font-weight: 500; line-height: 20px; white-space: nowrap; }
.online-status.is-online { background: #eaf7f0; color: #1f7a4d; }
.online-status.is-offline { background: #f2f4f8; color: #7a8399; }
.status-dot { display: inline-block; width: 7px; height: 7px; margin-right: 6px; border-radius: 50%; background: currentColor; }
.online-status.is-online .status-dot { background: #22a06b; box-shadow: 0 0 0 3px rgba(34, 160, 107, 0.16); }
/* One action style for all five entries (local links and shared components alike):
   same size, same padding, same soft hover chip, no button chrome. */
.device-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 2px; }
.device-actions :deep(.recording-actions) { display: inline-flex; gap: 2px; }
.device-actions :deep(.el-button.el-button) { height: 26px; margin: 0; padding: 0 6px; border: 0; border-radius: 6px; background: transparent; box-shadow: none; color: var(--el-color-primary); font-size: 14px; font-weight: 500; transform: none; }
.device-actions :deep(.el-button.el-button:not(.is-disabled):hover),
.device-actions :deep(.el-button.el-button:not(.is-disabled):focus-visible) { background: #eef3ff; color: var(--el-color-primary); }
.device-actions :deep(.el-button.el-button.is-disabled) { background: transparent; color: var(--el-text-color-placeholder); }
.firmware-alert { margin-top: 14px; }
.pagination { flex: none; display: flex; justify-content: flex-end; padding-top: 4px; }
.stream-bar { display: flex; align-items: center; justify-content: flex-start; gap: 12px; margin-bottom: 12px; }
.stream-bar .el-select { width: 360px; }
.player { min-height: 480px; background: #000; display: flex; align-items: center; justify-content: center; }
.player :deep(#webRtcPlayerBox), .player :deep(#rtcPlayer) { width: 100%; max-height: 520px; }
.camera-rtc-player { width: 100%; height: 480px; }
.model-heading { display: flex; align-items: center; justify-content: space-between; margin-top: 18px; }
.model-heading-title { display: flex; flex: 1; min-width: 0; align-items: baseline; flex-wrap: wrap; gap: 12px; }
.model-heading { gap: 12px; }
.model-heading > div:last-child { flex-shrink: 0; }
.device-deployment-status { display: inline-flex; flex-wrap: wrap; gap: 4px 12px; color: #e6a23c; font-size: 12px; }
.device-deployment-row { overflow-wrap: anywhere; }
.firmware-version-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 12px; }
.remote-management-entry { display: flex; align-items: center; gap: 16px; width: 100%; }
.remote-management-toolbar { display: flex; flex-shrink: 0; align-items: center; gap: 16px; }
.remote-management-status { display: inline-flex; align-items: center; gap: 6px; color: var(--el-text-color-secondary); font-size: 13px; line-height: 22px; }
.remote-management-status.is-ready { color: var(--el-color-success); }
.remote-management-status.is-warning { color: var(--el-color-warning-dark-2); }
.remote-management-status-dot { flex-shrink: 0; width: 6px; height: 6px; border-radius: 50%; background: currentColor; }
.remote-management-actions { display: flex; align-items: center; gap: 20px; }
.remote-management-status + .remote-management-actions { padding-inline-start: 16px; border-inline-start: 1px solid var(--el-border-color-lighter); }
/* Global dialog hover rules add button chrome even to links; keep these actions text-only. */
.remote-management-entry .remote-management-actions > .el-button.is-link { margin: 0; padding: 2px 0; border: 0 !important; background: transparent !important; box-shadow: none !important; font-weight: 400; }
.remote-management-actions > .el-button.is-link:not(.is-disabled):hover { text-decoration: underline; text-underline-offset: 3px; }
.remote-management-note { flex: 1; width: 0; min-width: 0; color: var(--el-text-color-secondary); font-size: 12px; line-height: 18px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.enrollment-details { margin-top: 16px; }
.snapshot-note { color: #909399; font-size: 12px; }
h4 { margin: 18px 0 10px; }
@media (max-width: 1200px) { .filters { width: 100%; } .filters .el-input { flex: 1; width: auto; } }
</style>
