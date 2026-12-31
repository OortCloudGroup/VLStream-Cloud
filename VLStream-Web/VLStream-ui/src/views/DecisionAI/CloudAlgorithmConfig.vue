<template>
  <main class="cloud-config">
    <el-tabs v-model="tab" class="main-tabs" @tab-click="handleTabClick">
      <el-tab-pane :label="$tp('摄像机')" name="devices" />
      <el-tab-pane :label="$tp('检测事件')" name="events" />
      <el-tab-pane :label="$tp('其他数据')" name="other" />
    </el-tabs>

    <!-- Tab 1: Cameras (List <-> Single-Camera Configuration Workspace) -->
    <template v-if="tab === 'devices'">
      <CloudCameraWorkspace
        v-if="activeCamera"
        :key="cameraKey(activeCamera)"
        ref="workspaceRef"
        v-model:camera="activeCamera"
        :protocols="protocols"
        :can-review="canReview"
        :flow-editor-open="!!editingFlow"
        @back="activeCamera = null"
        @create-flow="openFlowEditor([activeCamera], {})"
        @edit-flow="openFlowEditor([activeCamera], $event)"
        @evidence="evidenceId = $event"
      />
      <CloudCameraList
        v-else
        :protocols="protocols"
        @open="openCameraWorkspace"
        @batch-flow="openFlowEditor($event, {})"
      />
    </template>

    <!-- Tab 2: Detection Events (Video Events / Audio Alerts) -->
    <template v-else-if="tab === 'events'">
      <section v-if="eventChannel === 'video'" class="events-panel">
        <div class="sub-toolbar">
          <div class="sub-toolbar-left">
            <div class="segmented" role="tablist" :aria-label="$tp('事件类型')">
              <button
                type="button"
                role="tab"
                class="segmented-item"
                :class="{ 'is-active': eventChannel === 'video' }"
                :aria-selected="String(eventChannel === 'video')"
                @click="eventChannel = 'video'"
              >
                {{ $tp('视频事件') }}
                <span class="segmented-count">{{ eventTotal }}</span>
              </button>
              <button
                type="button"
                role="tab"
                class="segmented-item"
                :class="{ 'is-active': eventChannel === 'audio' }"
                :aria-selected="String(eventChannel === 'audio')"
                @click="eventChannel = 'audio'"
              >
                {{ $tp('音频告警') }}
              </button>
            </div>
          </div>
          <div class="sub-toolbar-right">
            <el-input
              v-model="eventSearch"
              class="event-keyword-input"
              clearable
              :prefix-icon="Search"
              :placeholder="$tp('事件、摄像机、区域或车辆类别')"
              @keyup.enter="searchEvents"
              @clear="searchEvents"
            />
            <el-button type="primary" plain @click="searchEvents">{{ $tp('搜索') }}</el-button>
            <el-button :icon="Refresh" :loading="eventsLoading" @click="loadEvents()">{{ $tp('刷新') }}</el-button>
            <el-button @click="router.push('/event-management')">{{ $tp('前往主动安全') }}</el-button>
          </div>
        </div>

        <el-alert v-if="eventError" :title="eventError" type="error" :closable="false" show-icon class="panel-alert">
          <el-button link type="primary" @click="loadEvents()">{{ $tp('重试') }}</el-button>
        </el-alert>

        <div class="table-shell">
          <el-table v-loading="eventsLoading" class="compact-table event-list-table" :data="eventRows" stripe row-key="eventId">
            <el-table-column :label="$tp('告警画面')" width="146">
              <template #default="{ row }">
                <div class="event-thumb-frame" :class="{ 'is-empty': !eventThumb(row) }">
                  <template v-if="eventThumb(row)">
                    <el-image
                      class="event-thumb-image"
                      :src="eventThumb(row)"
                      fit="contain"
                      :preview-src-list="[eventThumb(row)]"
                      preview-teleported
                    >
                      <template #error>
                        <span class="event-thumb-fallback" aria-hidden="true"><el-icon><Picture /></el-icon></span>
                      </template>
                    </el-image>
                    <span class="event-thumb-zoom" aria-hidden="true"><el-icon><ZoomIn /></el-icon></span>
                  </template>
                  <span v-else class="event-thumb-fallback" aria-hidden="true"><el-icon><Picture /></el-icon></span>
                </div>
              </template>
            </el-table-column>

            <el-table-column :label="$tp('事件 / 摄像机')" min-width="310">
              <template #default="{ row }">
                <div class="event-info-cell">
                  <div class="event-title-row">
                    <span
                      class="event-engine-dot"
                      :class="isFlowEvent(row) ? 'is-flow' : isCloudVisionEvent(row) ? 'is-vision' : 'is-small'"
                      aria-hidden="true"
                    ></span>
                    <strong class="event-title">{{ formatEventTitle(row) }}</strong>
                    <template v-if="isFlowEvent(row)">
                      <span class="event-chip event-chip--flow">{{ $tp('检测流程') }}</span>
                      <span v-if="row.detail?.stepNumber != null" class="event-chip event-chip--muted">
                        {{ $tp('第 {step} 步', { step: row.detail.stepNumber }) }}
                      </span>
                      <span v-if="cloudVisionConfidenceText(row.detail)" class="event-chip event-chip--vision" data-i18n-ignore>
                        {{ cloudVisionConfidenceText(row.detail) }}
                      </span>
                    </template>
                    <span
                      v-else-if="isCloudVisionEvent(row) && cloudVisionConfidenceText(row.detail)"
                      class="event-chip event-chip--vision"
                      data-i18n-ignore
                    >
                      {{ cloudVisionConfidenceText(row.detail) }}
                    </span>
                    <span v-else-if="isCloudVisionEvent(row)" class="event-chip event-chip--vision">{{ $tp('大模型检测') }}</span>
                    <span v-else class="event-chip event-chip--small">{{ $tp('小模型') }}</span>
                  </div>

                  <p
                    v-if="flowEventSummary(row)"
                    class="event-condition"
                    data-i18n-ignore
                    :title="flowEventSummary(row)"
                  >
                    {{ flowEventSummary(row) }}
                  </p>
                  <p
                    v-else-if="cloudEventConditionSummary(row)"
                    class="event-condition"
                    data-i18n-ignore
                    :title="cloudEventConditionSummary(row)"
                  >
                    {{ cloudEventConditionSummary(row) }}
                  </p>
                  <p
                    v-else-if="row.alertZones"
                    class="event-condition event-condition--zone"
                    data-i18n-ignore
                    :title="row.alertZones"
                  >
                    <span class="event-zone-label">{{ $tp('告警区域') }}</span>{{ row.alertZones }}
                  </p>

                  <div class="event-meta-row">
                    <span class="event-meta-camera" data-i18n-ignore :title="row.detail?.cameraName">
                      <el-icon aria-hidden="true"><VideoCamera /></el-icon>
                      <span>{{ row.detail?.cameraName || '—' }}</span>
                    </span>
                    <span v-if="row.detail?.modelName" class="event-meta-sep" aria-hidden="true">·</span>
                    <span v-if="row.detail?.modelName" class="event-meta-model" data-i18n-ignore :title="row.detail.modelName">
                      {{ row.detail.modelName }}
                    </span>
                  </div>
                </div>
              </template>
            </el-table-column>

            <el-table-column :label="$tp('时间')" width="172">
              <template #default="{ row }">
                <span class="event-time">{{ formatTime(row.detected_at, currentLocale) }}</span>
              </template>
            </el-table-column>

            <el-table-column v-if="canReview" :label="$tp('大模型复核')" width="150">
              <template #default="{ row }">
                <button
                  v-if="row.reviewTaskId"
                  type="button"
                  class="event-review-pill"
                  :class="'is-' + reviewStatusTone(row.reviewStatus)"
                  @click="showReview(row)"
                >
                  <span>{{ $tp(reviewStatus(row.reviewStatus)) }}</span>
                  <el-icon aria-hidden="true"><ArrowRight /></el-icon>
                </button>
                <span v-else-if="isFlowEvent(row)" class="event-source-pill event-source-pill--flow">
                  <span class="event-source-pill-dot" aria-hidden="true"></span>
                  {{ $tp('检测流程') }}
                </span>
                <span v-else-if="isCloudVisionEvent(row)" class="event-source-pill">
                  <span class="event-source-pill-dot" aria-hidden="true"></span>
                  {{ $tp('大模型检测') }}
                </span>
                <span v-else class="event-muted-text">{{ $tp('未开启') }}</span>
              </template>
            </el-table-column>

            <el-table-column :label="$tp('处置状态')" width="118">
              <template #default="{ row }">
                <span v-if="row.reviewPending" class="event-muted-text">—</span>
                <span v-else class="event-status-pill" :class="'is-' + eventStatusMeta(row.event_status).tone">
                  <span class="event-status-dot" aria-hidden="true"></span>
                  {{ $tp(eventStatusMeta(row.event_status).label) }}
                </span>
              </template>
            </el-table-column>

            <el-table-column :label="$tp('操作')" width="166" fixed="right">
              <template #default="{ row }">
                <div class="event-row-actions">
                  <el-button link type="primary" @click="evidenceId = row.eventId">{{ $tp('查看证据') }}</el-button>
                  <el-button v-if="!row.reviewPending" link type="primary" @click="handleEvent(row)">{{ $tp('前往处置') }}</el-button>
                  <el-button v-else-if="canReview" link type="primary" @click="showReview(row)">{{ $tp('复核详情') }}</el-button>
                </div>
              </template>
            </el-table-column>

            <template #empty>
              <el-empty :image-size="64" :description="$tp('暂无检测事件，启用算法后将在此显示真实告警')" />
            </template>
          </el-table>

          <footer v-if="eventTotal > 0" class="table-footer">
            <el-pagination
              v-model:current-page="eventPage"
              background
              :total="eventTotal"
              :page-size="20"
              layout="total, prev, pager, next"
              @current-change="handleEventPageChange"
            />
          </footer>
        </div>
      </section>

      <AudioMonitorPanel v-else mode="events" :protocols="protocols">
        <template #toolbar-left>
          <div class="segmented" role="tablist" :aria-label="$tp('事件类型')">
            <button
              type="button"
              role="tab"
              class="segmented-item"
              :class="{ 'is-active': eventChannel === 'video' }"
              :aria-selected="String(eventChannel === 'video')"
              @click="eventChannel = 'video'"
            >
              {{ $tp('视频事件') }}
            </button>
            <button
              type="button"
              role="tab"
              class="segmented-item"
              :class="{ 'is-active': eventChannel === 'audio' }"
              :aria-selected="String(eventChannel === 'audio')"
              @click="eventChannel = 'audio'"
            >
              {{ $tp('音频告警') }}
            </button>
          </div>
        </template>
        <template #toolbar-right>
          <el-button @click="router.push('/event-management')">{{ $tp('前往主动安全') }}</el-button>
        </template>
      </AudioMonitorPanel>
    </template>

    <!-- Tab 3: Other Data (Passage Daily Report / Standalone Simulation Audio) -->
    <template v-else>
      <template v-if="otherTab === 'passages'">
        <div class="sub-toolbar">
          <div class="sub-toolbar-left">
            <div class="segmented" role="tablist" :aria-label="$tp('其他数据')">
              <button
                type="button"
                role="tab"
                class="segmented-item"
                :class="{ 'is-active': otherTab === 'passages' }"
                :aria-selected="String(otherTab === 'passages')"
                @click="otherTab = 'passages'"
              >
                {{ $tp('通行日报') }}
              </button>
              <button
                type="button"
                role="tab"
                class="segmented-item"
                :class="{ 'is-active': otherTab === 'simulation' }"
                :aria-selected="String(otherTab === 'simulation')"
                @click="otherTab = 'simulation'"
              >
                {{ $tp('模拟音频') }}
              </button>
            </div>
          </div>
        </div>
        <PassageReport />
      </template>

      <AudioMonitorPanel v-else mode="simulation" :protocols="protocols">
        <template #toolbar-left>
          <div class="segmented" role="tablist" :aria-label="$tp('其他数据')">
            <button
              type="button"
              role="tab"
              class="segmented-item"
              :class="{ 'is-active': otherTab === 'passages' }"
              :aria-selected="String(otherTab === 'passages')"
              @click="otherTab = 'passages'"
            >
              {{ $tp('通行日报') }}
            </button>
            <button
              type="button"
              role="tab"
              class="segmented-item"
              :class="{ 'is-active': otherTab === 'simulation' }"
              :aria-selected="String(otherTab === 'simulation')"
              @click="otherTab = 'simulation'"
            >
              {{ $tp('模拟音频') }}
            </button>
          </div>
        </template>
      </AudioMonitorPanel>
    </template>

    <!-- Flow Editor (implemented independently in CloudFlowEditor.vue) -->
    <CloudFlowEditor
      :configured-steps="workspaceRef?.configuredSteps || []"
      v-if="editingFlow"
      :targets="flowTargets"
      :flow="editingFlow"
      :can-review="canReview"
      @close="closeFlowEditor"
      @saved="handleFlowSaved"
    />

    <!-- Video / Flow Evidence Dialog -->
    <el-dialog
      append-to-body
      :model-value="!!evidenceId"
      :title="$tp('云端检测证据')"
      width="min(900px, 96vw)"
      destroy-on-close
      @close="evidenceId = null"
    >
      <CloudDeviceEvidence v-if="evidenceId" :event-id="evidenceId" />
    </el-dialog>

  </main>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ArrowRight, Picture, Refresh, Search, VideoCamera, ZoomIn } from '@element-plus/icons-vue'
import { currentLocale, translatePhrase } from '@/i18n'
import { detectionClassForSearch, detectionClassLabel } from '@/i18n/detectionClasses'
import { cloudError } from '@/api/cloudAi'
import { cloudDevice } from '@/api/cloudDevice'
import { authManager } from '@/utils/auth'
import { canAccessPage } from '@/utils/menuAccess.mjs'
import { menuPermissions } from '@/utils/menuAccessState'
import { cameraKey } from './cloudAi/managedCameras.mjs'
import { reviewStatus } from './cloudAi/cloudReview.mjs'
import {
  cloudEventConditionSummary,
  cloudEventSearchClass,
  cloudEventTitle,
  cloudVisionConfidenceText,
  eventStatusMeta,
  isCloudVisionEvent,
  reviewStatusTone
} from './cloudAi/cloudEventDisplay.mjs'
import { formatTime } from './cloudAi/presentation'
import CloudCameraList from './cloudAi/CloudCameraList.vue'
import CloudCameraWorkspace from './cloudAi/CloudCameraWorkspace.vue'
import CloudFlowEditor from './cloudAi/CloudFlowEditor.vue'
import CloudDeviceEvidence from './cloudAi/CloudDeviceEvidence.vue'
import AudioMonitorPanel from './cloudAi/AudioMonitorPanel.vue'
import PassageReport from './cloudAi/PassageReport.vue'

const router = useRouter()
const protocols = {
  VLSTREAM: 'VLStream',
  ONVIF: 'ONVIF',
  RTSP: 'RTSP',
  CUSTOM: '自定义',
  GB28181: 'GB28181',
  ISUP: 'ISUP',
  EHOME: 'EHome',
  DAHUA: '大华'
}

const tab = ref('devices')
const activeCamera = ref(null)
const workspaceRef = ref(null)
const eventChannel = ref('video')
const otherTab = ref('passages')

// Flow Editor state
const editingFlow = ref(null)
const flowTargets = ref([])

// Events state
const eventRows = ref([]), eventPage = ref(1), eventTotal = ref(0)
const eventsLoading = ref(false), eventError = ref('')
const eventSearch = ref(''), evidenceId = ref(null)
let appliedSearch = '', eventGeneration = 0

const canReview = computed(() => Array.isArray(menuPermissions.value) && canAccessPage('/llm-review-tasks', menuPermissions.value))
const identity = authManager.getIdentitySnapshot()
let disposed = false, timer
const isCurrent = () => !disposed && authManager.isIdentityCurrent(identity)

function handleTabClick(pane) {
  if (pane?.paneName === 'devices' && tab.value === 'devices' && activeCamera.value) {
    activeCamera.value = null
  }
}

function openCameraWorkspace(camera) {
  activeCamera.value = camera
}

function openFlowEditor(rows, flow = {}) {
  if (!Array.isArray(rows) || !rows.length) return
  flowTargets.value = [...rows]
  editingFlow.value = flow
}

function closeFlowEditor() {
  editingFlow.value = null
  flowTargets.value = []
}

function handleFlowSaved() {
  const inWorkspace = Boolean(activeCamera.value)
  closeFlowEditor()
  if (inWorkspace) {
    workspaceRef.value?.reloadFlows()
  } else {
    ElMessage.success(translatePhrase('检测流程已保存'))
  }
}

function isFlowEvent(row) {
  const detail = row?.detail
  if (!detail) return false
  return Boolean(detail.flowName || detail.stepNumber != null || (Array.isArray(detail.trace) && detail.trace.length) || detail.source === 'CLOUD_FLOW')
}

function eventThumb(row) {
  return row?.media?.annotated || row?.media?.original || ''
}

function flowEventSummary(row) {
  if (!isFlowEvent(row)) return ''
  const detail = row.detail || {}
  const parts = []
  if (detail.flowName) parts.push(detail.flowName)
  const note = (typeof detail.condition === 'string' && detail.condition.trim()) ||
    (typeof detail.reason === 'string' && detail.reason.trim()) || ''
  if (note) parts.push(note)
  return parts.join(' · ')
}

function formatEventTitle(row) {
  const title = cloudEventTitle(row, currentLocale.value, detectionClassLabel, translatePhrase)
  if (title) return title
  return isFlowEvent(row) ? translatePhrase('检测流程') : translatePhrase('检测事件')
}

function showReview(row) {
  router.push({ path: '/llm-review-tasks', query: { taskId: row.reviewTaskId } })
}

const handleEvent = row => router.push({ path: '/event-management', query: { eventId: row.eventId, from: 'cloud-device' } })

function searchEvents() {
  appliedSearch = eventSearch.value.trim()
  handleEventPageChange(1)
}

function handleEventPageChange(nextPage) {
  if (typeof nextPage === 'number' && nextPage > 0) eventPage.value = nextPage
  loadEvents()
}

async function loadEvents(background = false) {
  const seq = ++eventGeneration
  if (!background) eventsLoading.value = true
  try {
    const data = await cloudDevice.events({
      page: eventPage.value,
      size: 20,
      search: appliedSearch || undefined,
      detectionClass: cloudEventSearchClass(appliedSearch, currentLocale.value, detectionClassForSearch)
    })
    if (seq !== eventGeneration || !isCurrent()) return
    const records = Array.isArray(data?.records) ? data.records : []
    eventRows.value = records.map(row => {
      const detail = row.detail || {}
      const zones = (detail.detections || []).map(item => item.zoneName).filter(Boolean)
      if (detail.observation?.zoneName) zones.push(detail.observation.zoneName)
      return { ...row, detail, alertZones: [...new Set(zones)].join(' · ') }
    })
    eventTotal.value = Number(data?.total || 0)
    eventError.value = ''
  } catch (e) {
    if (seq === eventGeneration && isCurrent()) eventError.value = cloudError(e)
  } finally {
    if (seq === eventGeneration) eventsLoading.value = false
  }
}

watch([tab, eventChannel], ([nextTab, nextChannel]) => {
  if (nextTab === 'events' && nextChannel === 'video') loadEvents()
})

function poll() {
  if (globalThis.document?.hidden) return
  if (tab.value === 'events' && eventChannel.value === 'video' && !evidenceId.value) loadEvents(true)
}

onMounted(() => {
  timer = setInterval(poll, 10000)
})

onUnmounted(() => {
  disposed = true
  eventGeneration++
  clearInterval(timer)
})
</script>

<style scoped>
main.cloud-config {
  min-width: 0;
  flex: 1 0 auto;
  height: auto;
  padding: 12px 20px 64px;
  background: #ffffff;
  border-radius: 12px;
  color: #1f2329;
  font-size: 14px;
}
.main-tabs :deep(.el-tabs__header) {
  margin-bottom: 12px;
}
.main-tabs :deep(.el-tabs__item) {
  font-size: 14px;
  font-weight: 500;
  height: 38px;
}
.sub-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 12px;
  margin-bottom: 12px;
}
.sub-toolbar-left,
.sub-toolbar-right {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.sub-toolbar-right :deep(.el-button + .el-button) {
  margin-left: 0;
}
.segmented {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  padding: 3px;
  border-radius: 8px;
  background: #f1f4f9;
  border: 1px solid #e4eaf3;
}
.segmented-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 12px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: #5b677a;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease, box-shadow 0.15s ease;
}
.segmented-item:hover:not(.is-active) {
  color: #1f2329;
  background: rgba(255, 255, 255, 0.6);
}
.segmented-item.is-active {
  background: #ffffff;
  color: #1f2329;
  font-weight: 600;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
}
.segmented-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 17px;
  padding: 0 5px;
  border-radius: 999px;
  background: #eaf2ff;
  color: #2563eb;
  font-size: 11px;
  font-weight: 600;
}
.event-keyword-input {
  width: 256px;
  max-width: 100%;
}
.panel-alert {
  margin-bottom: 12px;
}
.table-shell {
  border: 1px solid #e6ebf2;
  border-radius: 8px;
  background: #ffffff;
  overflow: hidden;
}
.compact-table {
  width: 100%;
}
.compact-table :deep(.el-table__inner-wrapper::before) {
  display: none;
}
.compact-table :deep(th.el-table__cell) {
  background: #f8fafd;
  color: #5b677a;
  font-size: 12.5px;
  font-weight: 600;
  padding: 9px 0;
}
.compact-table.event-list-table :deep(td.el-table__cell) {
  padding: 10px 0;
  vertical-align: middle;
}
.compact-table.event-list-table :deep(th.el-table__cell:first-child .cell),
.compact-table.event-list-table :deep(td.el-table__cell:first-child .cell) {
  padding-left: 14px;
}
.compact-table.event-list-table :deep(th.el-table__cell:last-child .cell),
.compact-table.event-list-table :deep(td.el-table__cell:last-child .cell) {
  padding-right: 14px;
}
.compact-table.event-list-table :deep(.el-table__body .cell) {
  display: block;
}
.table-footer {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  padding: 10px 14px;
  border-top: 1px solid #eef2f7;
  background: #fafcfe;
}
.event-thumb-frame {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 118px;
  height: 66px;
  border-radius: 7px;
  overflow: hidden;
  background: #0f172a;
  border: 1px solid #dbe3ef;
  transition: border-color 0.15s ease;
}
.event-thumb-frame:not(.is-empty):hover {
  border-color: #93c5fd;
}
.event-thumb-frame.is-empty {
  background: #f1f5f9;
  border-style: dashed;
}
.event-thumb-image {
  width: 100%;
  height: 100%;
  display: block;
}
.event-thumb-fallback {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 100%;
  color: #94a3b8;
  font-size: 18px;
}
.event-thumb-zoom {
  position: absolute;
  right: 4px;
  bottom: 4px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 20px;
  height: 20px;
  border-radius: 5px;
  background: rgba(15, 23, 42, 0.68);
  color: #f8fafc;
  font-size: 11px;
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.15s ease;
}
.event-thumb-frame:hover .event-thumb-zoom {
  opacity: 1;
}
.event-info-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
}
.event-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
}
.event-engine-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex: none;
}
.event-engine-dot.is-vision { background: #10b981; }
.event-engine-dot.is-small { background: #4086f5; }
.event-engine-dot.is-flow { background: #6366f1; }
.event-title {
  font-size: 14px;
  font-weight: 600;
  line-height: 1.35;
  color: #1f2329;
}
.event-chip {
  display: inline-flex;
  align-items: center;
  height: 19px;
  padding: 0 7px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  line-height: 1;
}
.event-chip--vision {
  background: #ecfdf5;
  color: #059669;
  border: 1px solid rgba(16, 185, 129, 0.22);
}
.event-chip--small {
  background: #eff6ff;
  color: #2563eb;
  border: 1px solid rgba(59, 130, 246, 0.2);
}
.event-chip--flow {
  background: #eef2ff;
  color: #4f46e5;
  border: 1px solid rgba(99, 102, 241, 0.22);
}
.event-chip--muted {
  background: #f1f5f9;
  color: #475569;
}
.event-condition {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.45;
  color: #334155;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.event-condition--zone {
  color: #475569;
}
.event-zone-label {
  display: inline-flex;
  align-items: center;
  margin-right: 6px;
  padding: 1px 6px;
  border-radius: 4px;
  background: #f1f5f9;
  color: #475569;
  font-size: 11px;
  font-weight: 500;
}
.event-meta-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
  font-size: 12px;
  line-height: 1.4;
  color: #64748b;
}
.event-meta-camera {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
  max-width: 100%;
  color: #475569;
  font-weight: 500;
}
.event-meta-camera .el-icon {
  flex: none;
  font-size: 13px;
  color: #94a3b8;
}
.event-meta-camera span,
.event-meta-model {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.event-meta-sep {
  color: #cbd5e1;
  flex: none;
}
.event-time {
  font-size: 12.5px;
  color: #475569;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.event-review-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 24px;
  padding: 0 9px;
  border-radius: 999px;
  border: 1px solid transparent;
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;
}
.event-review-pill .el-icon { font-size: 12px; }
.event-review-pill:hover { filter: brightness(0.96); box-shadow: 0 0 0 1px currentColor; }
.event-review-pill.is-success { background: #ecfdf5; color: #059669; border-color: rgba(16, 185, 129, 0.22); }
.event-review-pill.is-warning { background: #fffbeb; color: #b45309; border-color: rgba(245, 158, 11, 0.28); }
.event-review-pill.is-danger { background: #fef2f2; color: #dc2626; border-color: rgba(239, 68, 68, 0.24); }
.event-review-pill.is-muted { background: #f1f5f9; color: #475569; border-color: #e2e8f0; }
.event-review-pill.is-primary { background: #eff6ff; color: #2563eb; border-color: rgba(59, 130, 246, 0.22); }
.event-source-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  background: #f0fdf4;
  border: 1px solid rgba(16, 185, 129, 0.2);
  color: #047857;
  font-size: 12px;
  font-weight: 500;
  white-space: nowrap;
}
.event-source-pill--flow {
  background: #eef2ff;
  border-color: rgba(99, 102, 241, 0.22);
  color: #4f46e5;
}
.event-source-pill-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
}
.event-status-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
  white-space: nowrap;
}
.event-status-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
}
.event-status-pill.is-primary { background: #eff6ff; color: #2563eb; }
.event-status-pill.is-warning { background: #fffbeb; color: #b45309; }
.event-status-pill.is-success { background: #ecfdf5; color: #059669; }
.event-status-pill.is-muted { background: #f1f5f9; color: #64748b; }
.event-muted-text { color: #94a3b8; font-size: 12.5px; }
.event-row-actions {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  white-space: nowrap;
}
.cloud-config :deep(.el-table .el-button.is-link) {
  height: 26px;
  margin: 0 !important;
  padding: 0 6px !important;
  border: 0 !important;
  border-radius: 6px;
  background: transparent !important;
  box-shadow: none !important;
  transform: none !important;
}
.cloud-config :deep(.el-table .el-button.is-link:not(.is-disabled):hover),
.cloud-config :deep(.el-table .el-button.is-link:not(.is-disabled):focus-visible) {
  border: 0 !important;
  background-color: var(--el-color-primary-hb) !important;
  color: var(--el-color-primary) !important;
}
.cloud-config :deep(.el-table .el-button.is-link.is-disabled) {
  background: transparent !important;
  color: var(--el-text-color-placeholder) !important;
}
@media (max-width: 1440px) {
  main.cloud-config { padding: 12px 16px 64px; }
}
</style>
