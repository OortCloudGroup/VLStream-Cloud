<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<template>
  <div class="video-square" :class="{ 'is-dark': isDarkMode, 'is-video-view': viewMode === 'video', 'is-panel-right': viewMode === 'map', 'is-device-panel-open': !devicePanelCollapsed, 'is-default-video': viewMode === 'video' && presentationMode === 'default', 'is-bg-swap': viewMode !== 'video' }">
    <VideoSquareSharingPanel v-model="showSharing" :initial-owner-id="sharingOwnerId" :owned-devices="currentDevices" />
    <!-- main need to -->
    <div class="main-content" :style="{ '--toolbar-inset': toolbarInset + 'px' }">
      <div class="fullscreen-toolbar-trigger" aria-hidden="true"></div>
      <div ref="bottomWorkspace" class="square-bottom-workspace" :class="{ 'is-bottom': presentationMode === 'bottom' }"
        :style="{ '--toolbar-inset': toolbarInset + 'px' }"></div>
      <div id="square-scene-overlay"></div>
      <!-- info -->
      <div v-if="showDebugInfo" class="debug-panel">
        <div class="debug-header">
          <h4>{{ $tp('调试信息') }}</h4>
          <el-button size="small" text @click="showDebugInfo = false">
            <el-icon><Close /></el-icon>
          </el-button>
        </div>
        <div class="debug-content">
          <div class="debug-item">
            <strong>{{ $tp('API状态:') }}</strong>
            <span :class="{ 'status-success': !loading, 'status-loading': loading }">
              {{ loading ? $tp('加载中...') : $tp('已完成') }}
            </span>
          </div>
          <div class="debug-item">
            <strong>{{ $tp('原始设备数量:') }}</strong> {{ deviceList.length }}
          </div>
          <div class="debug-item">
            <strong>{{ $tp('有效设备数量:') }}</strong> {{ realCameraStreams.length }}
          </div>
          <div class="debug-item">
            <strong>{{ $tp('当前布局:') }}</strong> {{ layoutMode }}
          </div>
          <div class="debug-item">
            <strong>{{ $tp('WebRTC状态:') }}</strong>
            <span :class="{ 'status-success': webrtcConfig.available, 'status-error': !webrtcConfig.available }">
              {{ webrtcConfig.available ? $tp('可用') : $tp('不可用') }}
            </span>
          </div>
        </div>
      </div>

      <!-- - and PTZ -->
      <div class="main-layout">
        <div class="map-area fullscreen-map">
          <!-- controlcomponent -->
          <div ref="floatingTools" class="square-floating-tools">
            <div class="square-view-tools">
              <nav class="square-view-switch" v-floating-drag :aria-label="$tp('视图')">
                <button type="button" class="floating-drag-handle" data-drag-handle aria-label="拖动视图切换栏" title="拖动视图切换栏">⠿</button>
                <button v-for="view in squareViews" :key="view.value" :class="{ active: viewMode === view.value }"
                  :title="$tp(view.label)" :aria-label="$tp(view.label)" :aria-pressed="viewMode === view.value" @click="setSquareView(view.value)">
                  <span class="square-view-icon" :style="{ maskImage: `url(${view.icon})`, WebkitMaskImage: `url(${view.icon})` }" aria-hidden="true"></span>
                </button>
              </nav>
            </div>
            <VideoLayoutControls
            show-presentation
            :presentation-mode="presentationMode"
            :layout-mode="layoutMode"
            :show-extended-layout="showExtendedLayout"
            :is-fullscreen="isFullscreen"
            :open-window-count="openWindowCount"
            panel-side="right"
            :panel-collapsed="devicePanelCollapsed"
            @layout-select="handleLayoutSelect"
            @extended-layout="showExtendedLayoutDialog"
            @custom-layout="openCustomVideoDialogs"
            @close-all-videos="closeAllVideos"
            @toggle-fullscreen="toggleFullscreen"
            @presentation-select="selectPresentation"
            @collapse-panel="collapseDevicePanel"
            @open-devices="devicePanelCollapsed = !devicePanelCollapsed"
            />
          </div>
          <!-- main -->
          <!-- MasterGo 257:28891 / 309:30754 — 画面层在三种视图下都常驻：地图/列表只是把背景换成地图/表格，
               工具栏、缩略图行、播放窗口的位置与尺寸与视频展示完全一致，窗口仍可点选 -->
          <template v-for="mode in sceneModes" :key="mode">
            <VideoSquareSceneWorkspace v-if="visitedScenes[mode]" :key="sceneScope + mode" v-show="viewMode === mode" :active="viewMode === mode"
              :ref="bindSceneWorkspace(mode)"
              :mode="mode" :panel-open="viewMode === mode && assistantOpen" @close-panel="closeAssistant" @play="openDeviceInSingleWindow"
              :toolbar-inset="toolbarInset" :devices="visibleDevices" :catalog-error="catalogError" />
          </template>
          <section class="square-video-stage">
            <!-- 列表视图：设备表格作为画面区背景，视频窗口浮在表格之上 -->
            <VideoSquareCatalogTable v-if="viewMode === 'list'" :devices="visibleDevices" :keyword="mapSearchKeyword" :loading="loading" :error="catalogError" @search="mapSearchKeyword = $event" @play="handleCameraClick" @sharing="openSharing" />
            <Teleport v-for="dialog in layoutDialogs" :key="'layout-' + dialog.id"
              :to="bottomWorkspace || 'body'" :disabled="!bottomWorkspace">
            <VideoLayoutDialog
              :dialog="dialog"
              active
              :presentation-mode="presentationMode"
              :thumbnail-devices="previewDevices" :show-thumbnails="!layoutClosed"
              :auto-preview="defaultAutoPreview"
              embedded
              @close="closeLayoutDialog"
              @minimize="minimizeLayoutDialog"
              @bring-to-front="bringLayoutToFront"
              @start-drag="startLayoutDrag"
              @webrtc-load="handleWebRTCSuccess"
              @webrtc-error="handleWebRTCError"
              @rtsp-connected="handleDialogRtspConnected"
              @rtsp-disconnected="handleDialogRtspDisconnected"
              @rtsp-error="handleDialogRtspError"
              @ptz-control="handlePTZControl"
              @zoom-control="handleZoomControl"
              @control-action="handleControlAction"
              @retry-webrtc="retryWebRTCConnection"
              @copy-stream-url="copyStreamUrl"
              @open-in-vlc="openInVlc"
              @add-device="addDeviceToWindow"
              @remove-device="removeDeviceFromWindow"
              @device-drop="dropCatalogDevice"
              @restore-windows="restoreLayoutWindows"
              @video-window-click="handleVideoWindowClick"
              @video-window-double-click="handleVideoWindowDoubleClick"
              @video-window-swap="handleVideoWindowSwap"
              @select-thumbnail="selectThumbnail(dialog.id, $event)"
            />
            </Teleport>
          </section>
          <div v-show="viewMode === 'map'" class="map-container">

            <!-- Leaflet -->
            <div id="video-square-map" class="leaflet-map-container"></div>

            <!-- control -->
            <div class="map-control-column">
              <div class="map-controls">
              <button class="map-control-btn" @click="fitBounds" :title="$tp('显示全部摄像头')">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor">
                  <path d="M12 5.69l5 4.5V18h-2v-6H9v6H7v-7.81l5-4.5M12 3L2 12h3v8h6v-6h2v6h6v-8h3L12 3z"/>
                </svg>
              </button>
              <button class="map-control-btn" @click="toggleMapView" :title="$tp('切换地图视图')">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor">
                  <path d="M12 2C8.13 2 5 5.13 5 9c0 5.25 7 13 7 13s7-7.75 7-13c0-3.87-3.13-7-7-7zm0 9.5c-1.38 0-2.5-1.12-2.5-2.5s1.12-2.5 2.5-2.5 2.5 1.12 2.5 2.5-1.12 2.5-2.5 2.5z"/>
                </svg>
              </button>
              <button class="map-control-btn" @click="refreshCameraLocations" :title="$tp('刷新摄像头位置')">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor">
                  <path d="M17.65 6.35C16.2 4.9 14.21 4 12 4c-4.42 0-7.99 3.58-7.99 8s3.57 8 7.99 8c3.73 0 6.84-2.55 7.73-6h-2.08c-.82 2.33-3.04 4-5.65 4-3.31 0-6-2.69-6-6s2.69-6 6-6c1.66 0 3.14.69 4.22 1.78L13 11h7V4l-2.35 2.35z"/>
                </svg>
              </button>
              <!-- / -->
              <button class="map-control-btn theme-toggle" @click="toggleDarkMode" :title="isDarkMode ? $tp('切换到白天模式') : $tp('切换到黑夜模式')">
                <svg v-if="!isDarkMode" width="16" height="16" viewBox="0 0 24 24" fill="currentColor">
                  <!--  -->
                  <path d="M12 7c-2.76 0-5 2.24-5 5s2.24 5 5 5 5-2.24 5-5-2.24-5-5-5zM2 13h2c.55 0 1-.45 1-1s-.45-1-1-1H2c-.55 0-1 .45-1 1s.45 1 1 1zm18 0h2c.55 0 1-.45 1-1s-.45-1-1-1h-2c-.55 0-1 .45-1 1s.45 1 1 1zM11 2v2c0 .55.45 1 1 1s1-.45 1-1V2c0-.55-.45-1-1-1s-1 .45-1 1zm0 18v2c0 .55.45 1 1 1s1-.45 1-1v-2c0-.55-.45-1-1-1s-1 .45-1 1zM5.99 4.58c-.39-.39-1.03-.39-1.41 0-.39.39-.39 1.03 0 1.41l1.06 1.06c.39.39 1.03.39 1.41 0s.39-1.03 0-1.41L5.99 4.58zm12.37 12.37c-.39-.39-1.03-.39-1.41 0-.39.39-.39 1.03 0 1.41l1.06 1.06c.39.39 1.03.39 1.41 0 .39-.39.39-1.03 0-1.41l-1.06-1.06zm1.06-10.96c.39-.39.39-1.03 0-1.41-.39-.39-1.03-.39-1.41 0l-1.06 1.06c-.39.39-.39 1.03 0 1.41s1.03.39 1.41 0l1.06-1.06zM7.05 18.36c.39-.39.39-1.03 0-1.41-.39-.39-1.03-.39-1.41 0l-1.06 1.06c-.39.39-.39 1.03 0 1.41s1.03.39 1.41 0l1.06-1.06z"/>
                </svg>
                <svg v-else width="16" height="16" viewBox="0 0 24 24" fill="currentColor">
                  <!--  -->
                  <path d="M9.37 5.51c-.18.64-.27 1.31-.27 1.99 0 4.08 3.32 7.4 7.4 7.4.68 0 1.35-.09 1.99-.27C17.45 17.19 14.93 19 12 19c-3.86 0-7-3.14-7-7 0-2.93 1.81-5.45 4.37-6.49zM12 3c-4.97 0-9 4.03-9 9s4.03 9 9 9 9-4.03 9-9c0-.46-.04-.92-.1-1.36-.98 1.37-2.58 2.26-4.4 2.26-2.98 0-5.4-2.42-5.4-5.4 0-1.81.89-3.42 2.26-4.4-.44-.06-.9-.1-1.36-.1z"/>
                </svg>
              </button>
            </div>

            <!-- controlbutton -->
            <div class="zoom-controls">
              <button class="zoom-btn" @click="zoomIn" :title="$tp('放大')">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor">
                  <path d="M19 13h-6v6h-2v-6H5v-2h6V5h2v6h6v2z"/>
                </svg>
              </button>
              <button class="zoom-btn" @click="zoomOut" :title="$tp('缩小')">
                <svg width="16" height="16" viewBox="0 0 24 24" fill="currentColor">
                  <path d="M19 13H5v-2h14v2z"/>
                </svg>
              </button>
          </div>
            </div>
        </div>
      </div>
      </div>

                <!-- device - in -->
          <VideoSquareDevicePanel
            v-show="!devicePanelCollapsed"
            id="square-device-catalog"
            :style="{ top: '0px', paddingTop: toolbarInset + 'px' }"
            :devices="currentDevices"
            :classification-devices="classificationCandidates"
            :now="statusClock"
            :visible-devices="visibleDevices"
            :selected-id="layoutDialogs[0]?.cameras[layoutDialogs[0]?.activeWindowIndex || 0]?.id || ''"
            :protocols="availableProtocols"
            :selected-protocols="displaySettings.deviceTypes"
            :selected-status="selectedStatus"
            :keyword="mapSearchKeyword"
            :loading="loading"
            :error="catalogError"
            @close="closeDevicePanel"
            @settings="handleSettings"
            @protocols-change="displaySettings.deviceTypes = $event"
            @status-change="selectedStatus = $event"
            @classification-change="classificationDeviceIds = $event"
            @device-click="handleDeviceSelect"
            @search="mapSearchKeyword = $event"
          >
          </VideoSquareDevicePanel>
      <!-- Layout overlays must remain inside the native fullscreen target. -->
      <div v-if="showExtendedLayout" class="extended-layout-overlay" @click="hideExtendedLayoutDialog">
        <div ref="extendedLayoutDialogRef" class="extended-layout-dialog" :style="extendedLayoutPosition" @click.stop>
          <div class="extended-layout-content">
            <button v-for="option in extendedLayouts" :key="option.key" class="extended-layout-option" :class="{ active: isExtendedLayoutActive(option) }" @click="handleExtendedLayoutSelect(option.count, option.variant)">
              <span class="layout-option-icon" aria-hidden="true">
                <span v-for="(cell, index) in option.cells" :key="index" class="layout-icon-cell" :style="layoutPreviewCellStyle(option, cell)"></span>
              </span>
              <span class="layout-option-text">{{ $tp(option.label) }}</span>
            </button>
            <button class="extended-layout-option is-custom" :class="{ active: activeCustomLayout }" @click="openCustomVideoDialogs">
              <span class="layout-option-icon icon-custom" aria-hidden="true"></span>
              <span class="layout-option-text">{{ $tp('自定义') }}</span>
            </button>
          </div>
        </div>
      </div>
      <el-dialog v-model="showCustomLayout" :title="$tp('自定义视图')" width="420px" align-center :append-to-body="false"
        class="square-custom-layout" @open-auto-focus="customRowInput?.focus()" @closed="focusExtendedLayoutButton">
        <form id="square-custom-layout-form" class="custom-layout-form" @submit.prevent="applyCustomLayout">
          <div class="custom-layout-fields">
            <div class="custom-layout-field">
              <label for="square-custom-layout-rows">{{ $tp('行（1–9）') }}</label>
              <el-input id="square-custom-layout-rows" ref="customRowInput" v-model="customRows" size="large" inputmode="numeric"
                :aria-invalid="!isCustomLayoutDimension(customRows)" aria-describedby="square-custom-layout-status" />
            </div>
            <span class="custom-layout-multiply" aria-hidden="true">×</span>
            <div class="custom-layout-field">
              <label for="square-custom-layout-cols">{{ $tp('列（1–9）') }}</label>
              <el-input id="square-custom-layout-cols" v-model="customCols" size="large" inputmode="numeric"
                :aria-invalid="!isCustomLayoutDimension(customCols)" aria-describedby="square-custom-layout-status" />
            </div>
          </div>
          <p id="square-custom-layout-status" class="custom-layout-status" :class="{ 'is-error': !customLayoutCount }" aria-live="polite">
            {{ customLayoutCount ? $tp('共 {count} 个画面', { count: customLayoutCount }) : $tp('行和列都必须是 1–9 的整数') }}
          </p>
        </form>
        <template #footer>
          <div class="dialog-footer">
            <el-button @click="showCustomLayout = false">{{ $tp('取消') }}</el-button>
            <el-button type="primary" native-type="submit" form="square-custom-layout-form" :disabled="!customLayoutCount">
              {{ $tp('确定') }}
            </el-button>
          </div>
        </template>
      </el-dialog>
    </div>

    <!-- Map/list previews reuse the video-mode player and transparent controls. -->
    <div v-for="dialog in videoDialogs" :key="dialog.id" class="video-dialog-overlay" :style="{zIndex:2000 + dialog.id}">
      <div class="video-dialog square-unified-preview" :data-video-dialog-id="dialog.id"
        :style="{left:dialog.position.x + 'px', top:dialog.position.y + 'px', width:dialog.previewWidth ? dialog.previewWidth + 'px' : undefined, height:dialog.previewWidth ? (dialog.previewWidth / (dialog.videoAspect || 16 / 9) + 32) + 'px' : undefined, '--video-aspect':dialog.videoAspect || 16 / 9}"
        @mousedown="bringToFront(dialog.id)"
        @loadedmetadata.capture="updateVideoAspect(dialog, $event)" @resize.capture="updateVideoAspect(dialog, $event)">
        <VideoLayoutDialog :dialog="{id:dialog.id, cameras:[dialog.camera], layoutCount:1, position:dialog.position, minimized:false}"
          presentation-mode="grid" embedded :active="viewMode !== 'video'"
          @remove-device="closeVideoDialog(dialog.id)" />
        <div class="preview-drag-handle" @mousedown="startDrag($event, dialog.id)" data-i18n-ignore>{{ dialog.camera.name }}</div>
      </div>
    </div>
    <!-- device Set dialog -->
    <el-dialog
      v-model="showSettingsDialog"
      :title="$tp('显示设置')"
      width="min(480px, calc(100vw - 32px))"
      center
      :close-on-click-modal="true"
      :show-close="true"
      class="settings-dialog"
    >
      <div class="settings-content">
        <div class="setting-group">
          <h4>{{ $tp('设备类型') }}</h4>
          <div class="setting-items">
            <el-checkbox-group v-model="displaySettings.deviceTypes">
              <el-checkbox
                v-for="option in allDeviceTypeOptions"
                :key="option.value"
                :label="option.value"
              >
                {{ option.label }}
              </el-checkbox>
            </el-checkbox-group>
            </div>
        </div>

        <div class="setting-actions">
          <el-button @click="cancelSettings" class="common_btn">{{ $tp('取消') }}</el-button>
          <el-button type="primary" @click="confirmSettings" class="common_btn">{{ $tp('确定') }}</el-button>
        </div>
      </div>
    </el-dialog>
  </div>

  <Teleport v-if="mapRecordingTarget" :to="mapRecordingTarget.host"><PlatformRecordingActions :key="mapRecordingTarget.source.protocol + mapRecordingTarget.source.rowId" :protocol="mapRecordingTarget.source.protocol" :row-id="mapRecordingTarget.source.rowId" :online="videoSourceOnline(mapRecordingTarget.source)" /></Teleport>
  <VideoSquareDevicePicker v-model="showDevicePicker" :devices="visibleDevices" :loading="loading" :error="catalogError" @select="assignSelectedDevice" />
</template>

<script setup>
import { translatePhrase as uiText } from '@/i18n'

import {computed, defineAsyncComponent, inject, nextTick, onMounted, onUnmounted, ref, watch} from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { assistantKey } from '@/utils/assistantConversation.mjs'
import { authManager as assistantAuth } from '@/utils/auth'
import vFloatingDrag from '@/utils/floatingDrag'
import {ElMessage} from 'element-plus'
import {Close} from '@element-plus/icons-vue'
import videoViewIcon from '@/assets/mastergo/video-square/design-view-video.svg'
import mapViewIcon from '@/assets/mastergo/video-square/design-view-map.svg'
import listViewIcon from '@/assets/mastergo/video-square/design-view-list.svg'
import topologyViewIcon from '@/assets/mastergo/video-square/design-view-topology.svg'
import bimViewIcon from '@/assets/mastergo/video-square/design-view-bim.svg'
import L from 'leaflet'
import 'leaflet/dist/leaflet.css'
import './video-square-loading.css'

// Import controlcomponent
import VideoLayoutControls from '@/components/VideoLayoutControls.vue'
import { applyVideoPresentation } from '@/utils/videoSquarePresentation.mjs'
import { readVideoSquarePreferences, saveVideoSquarePreferences } from '@/utils/videoSquareWorkspacePreferences.mjs'
import { toggleVideoFullscreen, videoFullscreenContext } from '@/utils/videoSquareFullscreen.mjs'

// Import dialogcomponent
import VideoLayoutDialog from '@/components/VideoLayoutDialog.vue'

// Import PTZcontrolcomponent
// Import device component
import VideoSquareDevicePanel from './components/VideoSquareDevicePanel.vue'
import VideoSquareCatalogTable from './components/VideoSquareCatalogTable.vue'
import VideoSquareSharingPanel from './components/VideoSquareSharingPanel.vue'
import VideoSquareDevicePicker from './components/VideoSquareDevicePicker.vue'
import { catalogVideoCamera, assignVideoWindow, resizeVideoLayout, videoGridStyle, createEmptyVideoLayout, closeVideoWindow, fillLayoutWindows, customLayoutDimensions, VIDEO_LAYOUT_OPTIONS } from '@/utils/videoSquareLayout.mjs'
import { useCustomAvailabilityClock } from '@/utils/useCustomAvailabilityClock'
import PlatformRecordingActions from '@/components/PlatformRecordingActions.vue'
import { defaultVideoSource, videoSourceOnline } from '@/utils/videoSquareCatalog'
import VideoSquareDevicePlayer from './components/VideoSquareDevicePlayer.vue'
import { getVideoDeviceCatalog } from '@/api/videoDeviceCatalog'
import { VIDEO_PROTOCOLS, videoDeviceCoordinates, matchesVideoDevice, normalizeVideoDevice, videoDeviceForProtocols } from '@/utils/videoSquareCatalog'
import VlsDevicePlayer from '@/components/VlsDevicePlayer.vue'
import {ensureWebRTCBackendConfig, WEBRTC_SERVER_BASE_URL} from "@/api/webrtc";
import { ensureOPlayer, isCameraRtcStream, parseCameraRtcConfig } from '@/utils/oplayer'
import { getStreamType } from './deviceUtils.js'
import { setSidebarDeviceStats, clearSidebarDeviceStats } from '@/utils/sidebarDeviceStats.mjs'
import { reverseGeocode } from '@/utils/osmGeocoding'
import { createVideoAddressResolver, createVideoDeviceLocationPopup } from '@/utils/videoDeviceAddress.mjs'

const resolveDeviceAddress = createVideoAddressResolver(reverseGeocode)
const VideoSquareSceneWorkspace = defineAsyncComponent(() => import('./components/VideoSquareSceneWorkspace.vue'))

// related
const currentPage = ref(1)
const pageSize = ref(20)

//
const loading = ref(false)
const showDebugInfo = ref(false)
const isDarkMode = ref(false)
const isFullscreen = ref(false)
const workspacePreferences = readVideoSquarePreferences()
const layoutChoice = ref(workspacePreferences.layout)
const layoutMode = computed(() => {
  const { count, variant } = layoutChoice.value
  if (customLayoutDimensions(variant)) return variant
  return ({1:'1x1',4:'2x2',6:'3x3',8:'4x4',9:'5x5',16:'6x6'})[count] || `custom-${count}`
})
// MasterGo 257:28183 默认态为「视频展示」
const viewMode = ref('video')
const sceneModes = ['topology', 'bim']
const isSceneView = computed(() => sceneModes.includes(viewMode.value))
const visitedScenes = ref({})
const assistantOpen = ref(false)
const businessAssistant = inject(assistantKey, null)
const sceneScope = businessAssistant?.sceneScope || ref(0)
const sceneAllowed = () => !businessAssistant || businessAssistant.sceneAllowed()
const sceneDraftCurrent = draft => draft.scope === sceneScope.value && sceneAllowed() && assistantAuth.isIdentityCurrent(draft.identity)
const sceneWorkspaces = {}
let pendingScenePrompt
function applyScenePrompt(mode) {
  const draft = pendingScenePrompt
  const workspace = sceneWorkspaces[mode]
  if (!workspace || !draft || draft.mode !== mode || mode !== viewMode.value || !assistantOpen.value) return
  pendingScenePrompt = null
  if (sceneDraftCurrent(draft)) workspace.prefillPrompt(draft.text, draft.selectDevices)
}
function bindSceneWorkspace(mode) {
  return component => {
    sceneWorkspaces[mode] = component
    if (component && pendingScenePrompt) nextTick(() => applyScenePrompt(mode))
  }
}
function openSceneEditor(text, selectDevices = false) {
  if (!isSceneView.value || !sceneAllowed()) return
  assistantOpen.value = true
  pendingScenePrompt = text ? { text, mode:viewMode.value, selectDevices, scope: sceneScope.value, identity: assistantAuth.getIdentitySnapshot() } : null
  nextTick(() => applyScenePrompt(viewMode.value))
}
if (businessAssistant) {
  watch(sceneScope, () => {
    pendingScenePrompt = null
    assistantOpen.value = false
    visitedScenes.value = isSceneView.value && sceneAllowed() ? { [viewMode.value]: true } : {}
  }, { flush: 'sync' })
  watch(assistantOpen, open => { businessAssistant.scenePanelOpen.value = open }, { flush: 'sync' })
  watch(viewMode, mode => {
    if (pendingScenePrompt?.mode !== mode) pendingScenePrompt = null
    businessAssistant.sceneEditor.value = isSceneView.value ? openSceneEditor : null
    businessAssistant.sceneMode.value = isSceneView.value ? mode : null
  }, { immediate: true, flush: 'sync' })
  watch(businessAssistant.visible, open => { if (open) assistantOpen.value = false })
  onMounted(() => watch(businessAssistant.sceneDraft, async draft => {
    if (!draft) return
    businessAssistant.sceneDraft.value = null
    if (!sceneDraftCurrent(draft)) return
    if (sceneModes.includes(draft.mode) && viewMode.value !== draft.mode) await setSquareView(draft.mode)
    if (sceneDraftCurrent(draft)) openSceneEditor(draft.text, draft.selectDevices)
  }, { immediate: true }))
  onUnmounted(() => {
    if (businessAssistant.sceneEditor.value === openSceneEditor) {
      businessAssistant.scenePanelOpen.value = false
      businessAssistant.sceneEditor.value = null
      businessAssistant.sceneMode.value = null
    }
  })
}
function closeAssistant() {
  assistantOpen.value = false
  businessAssistant?.restoreFocus()
}
const showSharing = ref(false)
const sharingOwnerId = ref('')
const openSharing = device => {
  sharingOwnerId.value = String(device?.sources?.find(source=>source.protocol==='VLSTREAM')?.rowId || '')
  showSharing.value = true
}
// MasterGo 257:28183 — 视图切换 5 项，默认选中「视频展示」
const squareViews = [
  { value: 'video', label: '视频展示', icon: videoViewIcon },
  { value: 'map', label: '地图模式', icon: mapViewIcon },
  { value: 'list', label: '列表', icon: listViewIcon },
  { value: 'topology', label: '拓扑视图', icon: topologyViewIcon },
  { value: 'bim', label: 'BIM视图', icon: bimViewIcon },
]
const setSquareView = async value => {
  const view = squareViews.find(item => item.value === value)
  if (!view) return
  if (sceneModes.includes(value)) visitedScenes.value[value] = true
  if (viewMode.value === 'map' && value !== 'map') mapInstance?.closePopup()
  if (viewMode.value !== value) assistantOpen.value = false
  viewMode.value = value
  devicePanelCollapsed.value = true
  devicePanelFront.value = false
  await nextTick()
  if (value !== 'map' || viewMode.value !== 'map' || !isComponentMounted) return
  if (!mapInitialized) initMap()
  else updateMapMarkers()
  mapInstance?.invalidateSize()
}
const bottomWorkspace = ref(null)
const floatingTools = ref(null)
const toolbarInset = ref(82)
const devicePanelCollapsed = ref(true)
const devicePanelFront = ref(false)
const collapseDevicePanel = side => {
  if (side !== 'right') return
  devicePanelCollapsed.value = !devicePanelCollapsed.value
  devicePanelFront.value = !devicePanelCollapsed.value
}
/** Close the floating panel and return keyboard focus to its toolbar toggle. */
const closeDevicePanel = async () => {
  if (devicePanelCollapsed.value) return
  collapseDevicePanel('right')
  await nextTick()
  if (devicePanelCollapsed.value) {
    floatingTools.value?.querySelector('[aria-controls="square-device-catalog"]')?.focus({ preventScroll: true })
  }
}
let toolbarObserver
onMounted(() => {
  toolbarObserver = new ResizeObserver(() => {
    toolbarInset.value = Math.ceil(floatingTools.value?.offsetHeight || 0) + 40
  })
  if (floatingTools.value) toolbarObserver.observe(floatingTools.value)
})
onUnmounted(() => toolbarObserver?.disconnect())
const handleDeviceSelect = device => {
  if (devicePickerTarget.value) {
    const target = devicePickerTarget.value
    devicePickerTarget.value = null
    if (assignVideoWindow(layoutDialogs.value, target, device, visibleDevices.value)) {
      closedPreviewIds.value.delete(device.id)
      layoutDialogs.value.find(item => item.id === target.dialogId).activeWindowIndex = target.windowIndex
    } else ElMessage.warning(uiText('窗口已变化，请重新点击添加设备'))
    return
  }
  closedPreviewIds.value.delete(device.id)
  const active = layoutDialogs.value[0]?.layoutCount ? layoutDialogs.value[0] : restoreLayoutWindows(undefined, 1)
  const existing = active?.cameras.findIndex(camera => camera?.id === device.id) ?? -1
  if (existing >= 0) { active.activeWindowIndex = existing; return }
  if (presentationMode.value === 'bottom' && layoutDialogs.value[0]) {
    const dialog = layoutDialogs.value[0]
    const empty = dialog.cameras.findIndex(camera => !camera)
    if (empty >= 0) { dialog.cameras[empty] = catalogVideoCamera(device); dialog.activeWindowIndex = empty }
    else if (dialog.layoutCount < MAX_BOTTOM_VIDEO_WINDOWS) {
      resizeVideoLayout(dialog, dialog.layoutCount + 1, 'grid', {resetPositions:false})
      dialog.cameras[dialog.layoutCount - 1] = catalogVideoCamera(device)
      dialog.activeWindowIndex = dialog.layoutCount - 1
    }
    else ElMessage.warning(uiText('最多支持25个视频窗口，请先关闭一个视频'))
    return
  }
  if (presentationMode.value === 'grid' && active) {
    const empty = active.cameras.findIndex(camera => !camera)
    const index = empty >= 0 ? empty : (active.activeWindowIndex || 0)
    active.cameras[index] = catalogVideoCamera(device)
    active.activeWindowIndex = index
    return
  }
  active.cameras[0] = catalogVideoCamera(device)
  active.activeWindowIndex = 0
}
// A map or scene point selects a single live feed in the shared playback workspace.
const openDeviceInSingleWindow = device => {
  collapsedVideoWorkspace = null
  defaultAutoPreview.value = false
  closedPreviewIds.value.delete(device.id)
  devicePickerTarget.value = null
  presentationMode.value = 'grid'
  layoutChoice.value = {count:1, variant:'grid'}
  const dialog = ensureLayoutDialog()
  resizeVideoLayout(dialog, 1, 'grid', { resetPositions: !dialog.pointPreview })
  dialog.pointPreview = true
  dialog.cameras[0] = catalogVideoCamera(device)
  dialog.activeWindowIndex = 0
  layoutClosed.value = false
  return dialog
}
const showDevicePicker = ref(false)
const presentationMode = ref('default')
const defaultAutoPreview = ref(false)
const closedPreviewIds = ref(new Set())
const previewDevices = computed(() => visibleDevices.value.filter(device => !closedPreviewIds.value.has(device.id)))
const layoutClosed = ref(false)
watch([viewMode, presentationMode, layoutChoice, layoutClosed], ([view, presentation, layout, closed]) => {
  saveVideoSquarePreferences({view, presentation, layout, closed})
}, {deep:true, flush:'sync'})
const BOTTOM_DEFAULT_WINDOW_COUNT = 4
const MAX_BOTTOM_VIDEO_WINDOWS = 25
const selectPresentation = mode => {
  if (!['default', 'bottom'].includes(mode)) return
  if (mode === 'default') closedPreviewIds.value = new Set()
  presentationMode.value = mode
  if (!layoutDialogs.value[0]?.layoutCount) restoreLayoutWindows()
  const dialog = layoutDialogs.value[0] || ensureLayoutDialog()
  applyVideoPresentation(dialog, mode)
  dialog.pointPreview = false
  defaultAutoPreview.value = mode === 'default'
  if (mode === 'default' && visibleDevices.value.length && !visibleDevices.value.some(device => device.id === dialog.cameras[0]?.id)) {
    dialog.cameras[0] = catalogVideoCamera(visibleDevices.value[0])
    dialog.activeWindowIndex = 0
  }
  if (mode === 'bottom') {
    loadBottomLayout(dialog)
  }
}
const selectThumbnail = (dialogId, deviceId) => {
  const device = currentDevices.value.find(item => item.id === deviceId)
  if (device && !layoutDialogs.value[0]?.layoutCount) restoreLayoutWindows(dialogId, 1)
  if(layoutDialogs.value.find(item=>item.id===dialogId)?.cameras[0]?.id===deviceId)return
  if (device) assignVideoWindow(layoutDialogs.value, {dialogId, windowIndex:0}, device, currentDevices.value)
}
const devicePickerTarget = ref(null)
watch(devicePanelCollapsed, collapsed => { if (collapsed) devicePickerTarget.value = null }, { flush: 'sync' })
const dropCatalogDevice = (dialogId, windowIndex, deviceId) => {
  const device = visibleDevices.value.find(item => String(item.id) === String(deviceId))
  if (!device) return
  closedPreviewIds.value.delete(device.id)
  assignVideoWindow(layoutDialogs.value, { dialogId, windowIndex }, device, currentDevices.value)
  devicePickerTarget.value = null
}
const showCustomLayout = ref(false)
const customRowInput = ref(null)
const customRows = ref('1')
const customCols = ref('1')
const isCustomLayoutDimension = value => /^[1-9]$/.test(value)
const activeCustomLayout = computed(() => presentationMode.value === 'grid' && customLayoutDimensions(layoutChoice.value.variant))
const customLayoutCount = computed(() => {
  if (!isCustomLayoutDimension(customRows.value) || !isCustomLayoutDimension(customCols.value)) return 0
  return Number(customRows.value) * Number(customCols.value)
})
const extendedLayouts = VIDEO_LAYOUT_OPTIONS
const isExtendedLayoutActive = option => layoutChoice.value.count === option.count && layoutChoice.value.variant === option.variant
const layoutPreviewCellStyle = (option, cell) => ({
  left: `calc(${(cell.col / option.cols) * 100}% + 0.5px)`,
  top: `calc(${(cell.row / option.rows) * 100}% + 0.5px)`,
  width: `calc(${(cell.colSpan / option.cols) * 100}% - 1px)`,
  height: `calc(${(cell.rowSpan / option.rows) * 100}% - 1px)`,
})
const assignSelectedDevice = device => {
  if (!assignVideoWindow(layoutDialogs.value, devicePickerTarget.value, device, currentDevices.value)) {
    ElMessage.warning(uiText('设备或窗口已变化，请重新选择'))
  }
  devicePickerTarget.value = null
}
const showExtendedLayout = ref(false)
const extendedLayoutPosition = ref({
  top: '0px',
  left: '0px'
})
const mapViewMode = ref('normal') // 'normal' | 'satellite'

// devicerelated
const deviceList = ref([])
const realCameraStreams = ref([])
const mapSearchKeyword = ref('')
const selectedStatus = ref('')
const availableProtocols = ref([])
const catalogError = ref('')
let catalogGeneration = 0
const statusClock = useCustomAvailabilityClock(() => deviceList.value)
const CATALOG_REFRESH_MS = 30000
let statusTimer
let catalogCheckedAt = 0
let catalogRequest
const schedulePresenceRefresh = () => {
  window.clearTimeout(statusTimer)
  if (document.hidden || loading.value || !isComponentMounted) return
  const delay = Math.max(0, catalogCheckedAt + CATALOG_REFRESH_MS - Date.now())
  statusTimer = window.setTimeout(loadDeviceList, delay)
}
const onCatalogVisibilityChange = () => {
  if (!document.hidden) statusClock.value = Date.now()
  schedulePresenceRefresh()
}


// dialog
const videoDialogs = ref([])
const nextDialogId = ref(1)

// dialog
const initialLayoutCount = 1
const initialLayoutVariant = 'grid'
const layoutDialogs = ref([createEmptyVideoLayout({id:1000,count:initialLayoutCount,variant:initialLayoutVariant,zIndex:3001,closed:layoutClosed.value})])
const openWindowCount = computed(() => layoutDialogs.value.reduce((total, dialog) => total + (dialog.layoutCount || 0), 0))
const nextLayoutDialogId = ref(1001)
const maxLayoutZIndex = ref(3001)
const ensureLayoutDialog = () => {
  if (!layoutDialogs.value.length) {
    const count = presentationMode.value === 'default' ? 1 : layoutChoice.value.count
    const variant = presentationMode.value === 'default' ? 'grid' : layoutChoice.value.variant
    layoutDialogs.value = [createEmptyVideoLayout({id:nextLayoutDialogId.value++,count,variant,zIndex:++maxLayoutZIndex.value,closed:layoutClosed.value})]
  }
  return layoutDialogs.value[0]
}
const restoreLayoutWindows = (dialogId, requestedCount) => {
  const dialog = layoutDialogs.value.find(item => item.id === dialogId) || ensureLayoutDialog()
  const count = requestedCount || (presentationMode.value === 'default' ? 1 : layoutChoice.value.count)
  const variant = count === layoutChoice.value.count && presentationMode.value !== 'default' ? layoutChoice.value.variant : 'grid'
  resizeVideoLayout(dialog, count, variant)
  if (requestedCount && presentationMode.value !== 'default') {
    layoutChoice.value = {count,variant}
  }
  layoutClosed.value = false
  return dialog
}

// service
const webrtcConfig = ref({
  serverUrl: WEBRTC_SERVER_BASE_URL,
  available: false,
  enabled: true
})
const dialogOPlayerContainers = ref(new Map())
const dialogOPlayerInstances = ref(new Map())
const dialogOPlayerTasks = ref(new Map())

// relatedvariable
let mapInstance = null
const mapRecordingTarget = ref(null)
let mapMarkers = []
let mapInitialized = false
let isComponentMounted = false
let currentTileLayer = null

/**
 * record OPlayer .
 */
const setDialogOPlayerContainer = (dialogId, element) => {
  if (element) {
    dialogOPlayerContainers.value.set(dialogId, element)
    return
  }

  cleanupDialogOPlayer(dialogId)
  dialogOPlayerContainers.value.delete(dialogId)
}

/**
 * OPlayer instance.
 */
const cleanupDialogOPlayer = (dialogId) => {
  dialogOPlayerTasks.value.delete(dialogId)

  const player = dialogOPlayerInstances.value.get(dialogId)
  if (player?.compInstance?.$destroy) {
    player.compInstance.$destroy()
  }
  dialogOPlayerInstances.value.delete(dialogId)

  const container = dialogOPlayerContainers.value.get(dialogId)
  if (container) {
    container.innerHTML = ''
  }
}

/**
 * Generate OPlayer parameter.
 */
const createDialogOPlayerOptions = async (streamUrl) => {
  const streamType = getStreamType(streamUrl)
  const playerConfig = {
    debuggerMode: false,
    autoSize: true,
    backgroundColor: '#000000',
    showHeader: true
  }

  if (streamType === 'cameraRTC') {
    const { cameraId, socketUrl } = parseCameraRtcConfig(streamUrl)
    playerConfig.webRTCSocketURL = socketUrl
    return { playerConfig, playConfig: { type: 'cameraRTC', src: cameraId } }
  }

  if (streamType === 'rtsp') {
    await ensureWebRTCBackendConfig()
    playerConfig.rtspServerURL = WEBRTC_SERVER_BASE_URL
    return {
      playerConfig,
      playConfig: {
        type: 'rtsp',
        src: streamUrl,
        transport: 'tcp',
        timeout: 60,
        preferredMime: 'video/H264'
      }
    }
  }

  const playTypeMap = { flv: 'flv', hls: 'm3u8', video: 'mp4', http: 'mp4' }
  const playType = playTypeMap[streamType]
  if (!playType) throw new Error(`暂不支持该视频流类型：${streamType}`)

  return { playerConfig, playConfig: { type: playType, src: streamUrl } }
}

/**
 * .
 */
const playDialogOPlayer = async (dialog) => {
  const deviceData = dialog?.camera?.deviceData
  if (['VLSTREAM', 'VIDEO_SQUARE'].includes(deviceData?.catalogSource)) return
  if (!deviceData?.streamUrl) {
    ElMessage.warning(uiText('缺少流地址'))
    return
  }

  const taskId = Symbol(`dialog-oplayer-${dialog.id}`)
  dialogOPlayerTasks.value.set(dialog.id, taskId)

  try {
    exitAnyFullscreen()
    await Promise.all([ensureOPlayer(), nextTick()])
    const { playerConfig, playConfig } = await createDialogOPlayerOptions(deviceData.streamUrl)
    const container = dialogOPlayerContainers.value.get(dialog.id)
    if (!container || dialogOPlayerTasks.value.get(dialog.id) !== taskId) return

    cleanupDialogOPlayer(dialog.id)
    dialogOPlayerTasks.value.set(dialog.id, taskId)

    const player = new window.OToolBox.OPlayer(container, playerConfig)
    dialogOPlayerInstances.value.set(dialog.id, player)
    deviceData.playMode = 'oplayer'
    player.play({ ...playConfig, name: dialog?.camera?.name || '' })
  } catch (error) {
    if (dialogOPlayerTasks.value.get(dialog.id) !== taskId) return
    cleanupDialogOPlayer(dialog.id)
    console.error('OPlayer 播放失败:', error)
    ElMessage.error(uiText('播放失败: {value0}', { value0: error.message || error }))
  }
}

// device Set


const showSettingsDialog = ref(false)
const displaySettings = ref({
  deviceTypes: VIDEO_PROTOCOLS.map(protocol => protocol.value),
  showOnline: true,
  showOffline: true
})

const allDeviceTypeOptions = computed(() => VIDEO_PROTOCOLS.filter(protocol => availableProtocols.value.includes(protocol.value)))

const getDeviceCoordinates = videoDeviceCoordinates
const isDeviceOnline = status => status === 'ONLINE'
const currentDevices = computed(() => deviceList.value.map(device => normalizeVideoDevice(device, statusClock.value)))
const squareRoute = useRoute()
const squareRouter = useRouter()
let previewRouteReady = false
let handledPreview = null
function openRequestedPreview() {
  const id = squareRoute.query.assistantPreview
  if (typeof id !== 'string' || !id) { handledPreview = null; return }
  if (!previewRouteReady || loading.value || !isComponentMounted) return
  const request = squareRoute.query.assistantPreviewRequest
  if (handledPreview?.id === id && handledPreview.request === request) return
  handledPreview = {id, request}
  const device = currentDevices.value.find(item => String(item.id) === id)
  if (device) {
    const dialog = openDeviceInSingleWindow(device)
    Object.assign(handledPreview, { dialogId: dialog.id, windowId: dialog.windowIds[0], camera: dialog.cameras[0] })
  }
  else ElMessage.warning(uiText('未找到当前账号可见的设备。'))
}
async function closeAssistantPreview({id, request}) {
  const opened = handledPreview
  if (!request || squareRoute.query.assistantPreview !== id || squareRoute.query.assistantPreviewRequest !== request ||
      opened?.request !== request || opened.id !== id || !opened.windowId) return false
  const dialog = layoutDialogs.value.find(item => item.id === opened.dialogId)
  const i = dialog?.windowIds.indexOf(opened.windowId) ?? -1
  if (i < 0 || dialog.cameras[i] !== opened.camera || String(opened.camera.id) !== id) return false
  removeDeviceFromWindow(dialog.id, i, opened.windowId)
  if (dialog.windowIds.includes(opened.windowId)) return false
  const query = { ...squareRoute.query }
  delete query.assistantPreview
  delete query.assistantPreviewRequest
  await squareRouter.replace({path:squareRoute.path,query,hash:squareRoute.hash})
  return true
}
onMounted(() => { if (businessAssistant) businessAssistant.closeSquarePreview.value = closeAssistantPreview })
onUnmounted(() => {
  if (businessAssistant?.closeSquarePreview.value === closeAssistantPreview) businessAssistant.closeSquarePreview.value = null
})
watch([() => squareRoute.query.assistantPreview, () => squareRoute.query.assistantPreviewRequest, loading], openRequestedPreview)
const classificationDeviceIds = ref(null)
const classificationCandidates = computed(() => !displaySettings.value.deviceTypes.length ? [] : currentDevices.value.map(device =>
  videoDeviceForProtocols(device, displaySettings.value.deviceTypes, statusClock.value)).filter(Boolean))
const onlineDeviceCount = computed(() => currentDevices.value.filter(device => device.status === 'ONLINE').length)
const offlineDeviceCount = computed(() => currentDevices.value.filter(device => device.status === 'OFFLINE').length)
const unknownDeviceCount = computed(() => currentDevices.value.filter(device => device.status === 'UNKNOWN').length)
// 设备统计同步到左侧导航侧栏底部（离开页面时清空）
watch([currentDevices, onlineDeviceCount, offlineDeviceCount, unknownDeviceCount], () => {
  setSidebarDeviceStats({
    total: currentDevices.value.length,
    online: onlineDeviceCount.value,
    offline: offlineDeviceCount.value,
    unknown: unknownDeviceCount.value,
  })
}, {immediate: true})
const visibleDevices = computed(() => classificationCandidates.value.filter(device =>
  (classificationDeviceIds.value === null || classificationDeviceIds.value.includes(device.id)) &&
  (!selectedStatus.value || device.status === selectedStatus.value) &&
  matchesVideoDevice(device, mapSearchKeyword.value)
))
watch(visibleDevices, () => updateMapMarkers())
watch(visibleDevices, (devices, previous) => {
  const dialog = layoutDialogs.value[0]
  if (presentationMode.value !== 'bottom' || layoutClosed.value || !dialog?.layoutCount) return
  const count = Math.min(devices.length, MAX_BOTTOM_VIDEO_WINDOWS)
  if (count === Math.min(previous.length, MAX_BOTTOM_VIDEO_WINDOWS) && devices.slice(0, count).every((device, index) => device.id === previous[index].id)) return
  loadBottomLayout(dialog)
})
watch(() => displaySettings.value.deviceTypes, () => {
  const allowed = new Map(classificationCandidates.value.map(device => [device.id, device]))
  for (const dialog of layoutDialogs.value) {
    dialog.cameras = dialog.cameras.map(camera => camera && allowed.has(camera.id) ? catalogVideoCamera(allowed.get(camera.id)) : null)
  }
}, { deep: true })
watch(previewDevices, devices => {
  const dialog = layoutDialogs.value[0]
  if (!defaultAutoPreview.value || presentationMode.value !== 'default' || !dialog?.layoutCount) return
  if (!dialog.cameras[0]) return
  if (!devices.some(device => device.id === dialog.cameras[0]?.id)) {
    dialog.cameras[0] = devices.length ? catalogVideoCamera(devices[0]) : null
    dialog.activeWindowIndex = 0
  }
})

const deviceMapMarkers = computed(() => {
  const markers = []
  const { showOnline, showOffline } = displaySettings.value

  visibleDevices.value.forEach(device => {
    const coords = getDeviceCoordinates(device)
    if (!coords) return

    const isOnline = isDeviceOnline(device.status)
    if ((isOnline && !showOnline) || (!isOnline && !showOffline)) {
      return
    }

    const hasStream = !!device.sources?.length

    markers.push({
      id: device.id,
      type: 'camera',
      name: device.deviceName || `设备${device.id}`,
      lat: coords.lat,
      lng: coords.lng,
      hasVideo: hasStream,
      deviceData: device
    })
  })

  return markers
})

const filteredCameraMarkers = computed(() => deviceMapMarkers.value)

// devicedata
const getFixedRealDevices = () => {
  return [
    {
      id: 14,
      deviceName: "测试127",
      deviceId: "127",
      streamUrl: "rtsp://admin:oort301301@192.168.88.127/Streaming/Channels/101?transportmode=unicast&profile=Profile_1",
      originalRtspUrl: "rtsp://admin:oort301301@192.168.88.127/Streaming/Channels/101?transportmode=unicast&profile=Profile_1",
      rtspUrl: "rtsp://admin:oort301301@192.168.88.127/Streaming/Channels/101?transportmode=unicast&profile=Profile_1",
      status: "在线",
      deviceType: "摄像头",
      brand: "HIKVISION",
      ipAddress: "192.168.88.127",
      username: "admin",
      password: "oort301301",
      longitude: "114.114707",
      latitude: "22.558356",
      heightPosition: "地面",
      tag: "摄像头"
    },
    {
      id: 13,
      deviceName: "测试129",
      deviceId: "129",
      streamUrl: "rtsp://admin:oort301301@192.168.88.129/Streaming/Channels/101?transportmode=unicast&profile=Profile_1",
      originalRtspUrl: "rtsp://admin:oort301301@192.168.88.129/Streaming/Channels/101?transportmode=unicast&profile=Profile_1",
      rtspUrl: "rtsp://admin:oort301301@192.168.88.129/Streaming/Channels/101?transportmode=unicast&profile=Profile_1",
      status: "在线",
      deviceType: "球机",
      brand: "HIKVISION",
      ipAddress: "192.168.88.129",
      username: "admin",
      password: "oort301301",
      longitude: "114.114857",
      latitude: "22.558321",
      heightPosition: "地面",
      tag: "摄像头"
    },
    {
      id: 12,
      deviceName: "全球164个摄像头",
      deviceId: "CAM_GLOBAL_164_005",
      streamUrl: "https://www.youtube.com/embed/2BLqhS59Elc?autoplay=1&mute=1&controls=0&showinfo=0&rel=0&modestbranding=1",
      status: "在线",
      deviceType: "云台",
      brand: "YouTube直播",
      heightPosition: "地面",
      tag: "枪机"
    },
    {
      id: 11,
      deviceName: "西武新宿站前广场",
      deviceId: "CAM_SEIBU_SHINJUKU_004",
      streamUrl: "https://www.youtube.com/embed/lA6TaaMGgDo?autoplay=1&mute=1&controls=0&showinfo=0&rel=0&modestbranding=1",
      status: "在线",
      deviceType: "球机",
      brand: "YouTube直播",
      heightPosition: "地面",
      tag: "摄像头"
    },
    {
      id: 10,
      deviceName: "东京新宿歌舞伎町",
      deviceId: "CAM_TOKYO_KABUKICHO_003",
      streamUrl: "https://www.youtube.com/embed/DjdUEyjx8GM?autoplay=1&mute=1&controls=0&showinfo=0&rel=0&modestbranding=1",
      status: "在线",
      deviceType: "枪机",
      brand: "YouTube直播",
      heightPosition: "地面",
      tag: "云台"
    }
  ]
}

// method
const initMap = () => {
  // component in
  if (!isComponentMounted || !document.getElementById('video-square-map')) {
    console.log('组件未挂载或地图容器不存在，跳过地图初始化')
    return
  }

  if (mapInstance) {
    try {
      mapInstance.remove()
    } catch (error) {
      console.warn('清理旧地图时出错:', error)
    }
    mapInstance = null
  }

  try {
    mapInstance = L.map('video-square-map', {
      zoomControl: false //
    }).setView([35.8617, 104.1954], 6) // in

    // Initialize layer
    updateMapLayer()

    mapInitialized = true
    console.log('地图初始化成功')

    // Initialize after, if devicedata already Load ,
    if (deviceList.value.length > 0) {
      updateMapMarkers()
      // full
      nextTick(() => {
        setTimeout(() => {
          fitBounds()
        }, 200) // already DOM
      })
    }
  } catch (error) {
    console.error('地图初始化失败:', error)
    mapInitialized = false
  }
}

// new layer
const updateMapLayer = () => {
  if (!mapInstance) return

  // current layer
  if (currentTileLayer) {
    mapInstance.removeLayer(currentTileLayer)
  }

  // service
  const lightTileServers = [
  {
      url: 'https://tile.openstreetmap.de/{z}/{x}/{y}.png',
      name: 'OpenStreetMap DE'
    },
    {
      url: 'https://{s}.basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}{r}.png',
      name: 'CartoDB Voyager (深蓝色)'
    },
    {
      url: 'https://tile.openstreetmap.de/{z}/{x}/{y}.png',
      name: 'OpenStreetMap DE'
    },
    {
      url: 'https://tiles.wmflabs.org/osm/{z}/{x}/{y}.png',
      name: 'OpenStreetMap Wikimedia'
    },
    {
      url: 'https://{s}.basemaps.cartocdn.com/positron/{z}/{x}/{y}{r}.png',
      name: 'CartoDB Positron (蓝色)'
    },
    {
      url: 'https://tile.openstreetmap.org/{z}/{x}/{y}.png',
      name: 'OpenStreetMap (蓝色)'
    }
  ]

  const darkTileServers = [
  {
      url: 'https://tile.openstreetmap.de/{z}/{x}/{y}.png',
      name: 'OpenStreetMap DE (蓝色)'
    },
    {
      url: 'https://{s}.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}{r}.png',
      name: 'CartoDB Dark Matter (推荐)'
    },
    {
      url: 'https://{s}.basemaps.cartocdn.com/dark_nolabels/{z}/{x}/{y}{r}.png',
      name: 'CartoDB Dark No Labels'
    },
    {
      url: 'https://{s}.basemaps.cartocdn.com/light_all/{z}/{x}/{y}{r}.png',
      name: 'CartoDB Light'
    },
    {
      url: 'https://{s}.basemaps.cartocdn.com/rastertiles/voyager/{z}/{x}/{y}{r}.png',
      name: 'CartoDB Voyager (深蓝色)'
    },
    {
      url: 'https://tile.openstreetmap.de/{z}/{x}/{y}.png',
      name: 'OpenStreetMap DE (蓝色)'
    }
  ]

  const satelliteServers = [
    {
      url: 'https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}',
      name: 'Esri World Imagery'
    },
    {
      url: 'https://mt1.google.com/vt/lyrs=s&x={x}&y={y}&z={z}',
      name: 'Google Satellite'
    }
  ]

  // service
  const tileServers = isDarkMode.value ? darkTileServers : lightTileServers

  // layer
  if (mapViewMode.value === 'satellite') {
    // layer
    const server = satelliteServers[0]
    currentTileLayer = L.tileLayer(server.url, {
      attribution: '&copy; <a href="https://www.esri.com/">Esri</a> contributors',
      maxZoom: 18
    }).addTo(mapInstance)
  } else {
    // layer
    const server = tileServers[0]

    // to CartoDB service sub configuration
    const tileLayerOptions = {
      maxZoom: 18
    }

    // serviceSet attribution
    if (server.url.includes('cartodb') || server.url.includes('cartocdn')) {
      tileLayerOptions.subdomains = 'abcd'
      if (server.url.includes('dark_all')) {
        tileLayerOptions.attribution = '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors &copy; <a href="https://carto.com/attributions">CARTO</a>'
      } else if (server.url.includes('voyager')) {
        tileLayerOptions.attribution = '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors &copy; <a href="https://carto.com/attributions">CARTO</a>'
      } else if (server.url.includes('positron')) {
        tileLayerOptions.attribution = '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors &copy; <a href="https://carto.com/attributions">CARTO</a>'
      } else {
        tileLayerOptions.attribution = '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors &copy; <a href="https://carto.com/attributions">CARTO</a>'
      }
    } else {
      tileLayerOptions.attribution = '&copy; <a href="https://www.openstreetmap.org/copyright">OpenStreetMap</a> contributors'
    }

    currentTileLayer = L.tileLayer(server.url, tileLayerOptions).addTo(mapInstance)
  }

  console.log(`地图服务已更新: ${mapViewMode.value === '卫星' ? '卫星' : '标准'}视图，${isDarkMode.value ? '深色' : '浅色'}主题`)
}

const updateMapMarkers = () => {
  if (!mapInstance || viewMode.value !== 'map') return

  //
  mapMarkers.forEach(marker => {
    mapInstance.removeLayer(marker)
  })
  mapMarkers = []

  mapRecordingTarget.value = null
  // device -
  const deviceIcon = L.icon({
    iconUrl: new URL('@/assets/人员备份 2.png', import.meta.url).href,
    iconSize: [40, 40], // ,
    iconAnchor: [20, 20],
    popupAnchor: [0, -20]
  })

  // device
  filteredCameraMarkers.value.forEach(markerData => {
    const popup = createVideoDeviceLocationPopup(markerData, resolveDeviceAddress, uiText)
    const device = markerData.deviceData
    const [heading, address, fallbackCoordinates] = [...popup.element.children]
    heading.className = 'map-device-heading'
    const row = (icon, label, value) => {
      const item = document.createElement('div')
      item.className = 'map-device-row'
      const glyph = document.createElement('span')
      glyph.className = 'map-device-glyph'
      glyph.setAttribute('aria-hidden', 'true')
      glyph.textContent = icon
      const caption = document.createElement('span')
      caption.className = 'map-device-label'
      caption.textContent = uiText(label)
      const content = typeof value === 'string' ? document.createElement('span') : value
      if (typeof value === 'string') content.textContent = value
      item.append(glyph, caption, content)
      return item
    }
    const status = document.createElement('span')
    status.className = 'map-device-status ' + (device.status === 'ONLINE' ? 'online' : 'offline')
    status.textContent = uiText(({ ONLINE: '在线', OFFLINE: '离线' })[device.status] || '未知状态')
    popup.element.replaceChildren(heading,
      row('▣', '名称', markerData.name || '—'),
      row('☑', '是否在线', status),
      row('≋', '协议', device.protocols?.join(' / ') || device.protocol || device.sourceType || '—'),
      row('⌖', '当前位置', address),
      row('◎', '坐标', markerData.lng.toFixed(6) + ', ' + markerData.lat.toFixed(6)), fallbackCoordinates)
    const play = document.createElement('button')
    play.type = 'button'
    play.className = 'map-device-play'
    play.textContent = uiText('实时画面')
    play.addEventListener('click', () => {
      openDeviceInSingleWindow(markerData.deviceData)
      marker.closePopup()
    })
    const recordingHost = document.createElement('div')
    const actions = document.createElement('div')
    actions.className = 'map-device-actions'
    actions.append(play, recordingHost)
    popup.element.append(actions)
    const marker = L.marker([markerData.lat, markerData.lng], { icon: deviceIcon })
      .bindPopup(popup.element, { minWidth: 280, maxWidth: 320, className: 'square-device-popup' })
      .on('popupopen', async () => {
        const sources = device.preferredProtocols?.length ? device.sources?.filter(source => device.preferredProtocols.includes(source.protocol)) : device.sources
        const source = defaultVideoSource(sources)
        mapRecordingTarget.value = source ? { host: recordingHost, source } : null
        // A refresh/filter/unmount may have removed this marker while resolving.
        if (await popup.resolve(() => mapInstance?.hasLayer(marker) && marker.isPopupOpen())) marker.getPopup().update()
      })
      .on('popupclose', () => {
        if (mapRecordingTarget.value?.host === recordingHost) mapRecordingTarget.value = null
      })
      .addTo(mapInstance)

    mapMarkers.push(marker)
  })
}

const loadDeviceList = async () => {
  window.clearTimeout(statusTimer)
  catalogRequest?.abort()
  const request = new AbortController()
  catalogRequest = request
  const generation = ++catalogGeneration
  loading.value = true
  catalogError.value = ''
  try {
    const catalog = await getVideoDeviceCatalog({ signal: request.signal, timeout: 15000, silentError: true })
    if (generation !== catalogGeneration || !isComponentMounted) return
    deviceList.value = catalog.devices
    statusClock.value = Date.now()
    realCameraStreams.value = catalog.devices
    availableProtocols.value = catalog.protocols
  } catch (error) {
    if (generation !== catalogGeneration || !isComponentMounted) return
    deviceList.value = []
    realCameraStreams.value = []
    availableProtocols.value = []
    catalogError.value = error?.message || '加载设备列表失败'
  } finally {
    if (generation === catalogGeneration && isComponentMounted) {
      catalogRequest = null
      catalogCheckedAt = Date.now()
      loading.value = false
      schedulePresenceRefresh()
    }
  }
}

const loadLayoutCameras = dialog => {
  dialog.cameras = Array.from({ length: dialog.layoutCount }, (_, index) =>
    visibleDevices.value[index] ? catalogVideoCamera(visibleDevices.value[index]) : null)
  dialog.activeWindowIndex = 0
  devicePickerTarget.value = null
}

const loadBottomLayout = dialog => {
  const count = Math.max(BOTTOM_DEFAULT_WINDOW_COUNT, Math.min(visibleDevices.value.length, MAX_BOTTOM_VIDEO_WINDOWS))
  resizeVideoLayout(dialog, count, 'grid')
  loadLayoutCameras(dialog)
}

const openVideoDialogs = (count, variant = 'grid') => {
  videoGridStyle(count, variant)
  if (count > 1) presentationMode.value = 'grid'
  layoutChoice.value = {count, variant}
  const dialog = ensureLayoutDialog()
  resizeVideoLayout(dialog, count, variant)
  loadLayoutCameras(dialog)
  layoutClosed.value = false
}

const openCustomVideoDialogs = () => {
  const { rows = 1, cols = 1 } = activeCustomLayout.value || {}
  customRows.value = String(rows)
  customCols.value = String(cols)
  if (showExtendedLayout.value) hideExtendedLayoutDialog()
  showCustomLayout.value = true
}

const applyCustomLayout = () => {
  if (!customLayoutCount.value) return
  presentationMode.value = 'grid'
  openVideoDialogs(customLayoutCount.value, `custom-${customRows.value}x${customCols.value}`)
  showCustomLayout.value = false
}

const focusExtendedLayoutButton = () => {
  document.querySelector('.extended-layout-btn')?.focus({ preventScroll: true })
}

const showExtendedLayoutDialog = () => {
  // if dialog already ,
  if (showExtendedLayout.value) {
    showExtendedLayout.value = false
    console.log('隐藏扩展布局弹窗')
    return
  }

  // button
  nextTick(() => {
    const button = document.querySelector('.extended-layout-btn')
    if (button) {
      const rect = button.getBoundingClientRect()
      const dialogWidth = Math.min(392, window.innerWidth - 24)

      // dialog : button , in
      const left = Math.max(12, Math.min(window.innerWidth - dialogWidth - 12, rect.right - dialogWidth))
      const top = rect.bottom + 8 // button 8px
      const dialogHeight = document.querySelector('.extended-layout-dialog')?.offsetHeight || 0
      extendedLayoutPosition.value = {
        top: `${Math.max(12, Math.min(top, window.innerHeight - dialogHeight - 12))}px`,
        left: `${left}px`
      }
    }
  })

  showExtendedLayout.value = true
  console.log('显示扩展布局弹窗')

  // dialog in after
  nextTick(() => {
    setTimeout(() => {
      applyExtendedLayoutDarkMode()
    }, 50)
  })
}

const hideExtendedLayoutDialog = () => {
  showExtendedLayout.value = false
  console.log('隐藏扩展布局弹窗')
}

// dialog outside/Esc : dialog contains , button toggle ; capture map/canvas handler stopPropagation
const extendedLayoutDialogRef = ref(null)
const handleExtendedLayoutOutside = event => {
  const dialog = extendedLayoutDialogRef.value
  if (!dialog || dialog.contains(event.target)) return
  if (event.target.closest?.('.extended-layout-btn')) return
  hideExtendedLayoutDialog()
}
// Esc fullscreen Esc fullscreen
const handleExtendedLayoutEsc = event => {
  if (event.key === 'Escape' && !isFullscreen.value) hideExtendedLayoutDialog()
}
watch(showExtendedLayout, visible => {
  const method = visible ? 'addEventListener' : 'removeEventListener'
  document[method]('pointerdown', handleExtendedLayoutOutside, true)
  document[method]('keydown', handleExtendedLayoutEsc)
})

// Process item
const handleExtendedLayoutSelect = (count, variant = 'grid') => {
  // dialog
  showExtendedLayout.value = false

  // after dialog
  openVideoDialogs(count, variant)

  console.log('选择扩展布局:', count)
}

// dialog
const applyExtendedLayoutDarkMode = () => {
  if (!isDarkMode.value) return

  const extendedLayoutDialog = document.querySelector('.extended-layout-dialog')
  if (extendedLayoutDialog) {
    // dialog
    extendedLayoutDialog.style.setProperty('background', 'rgba(40, 44, 52, 0.95)', 'important')
    extendedLayoutDialog.style.setProperty('border', '1px solid rgba(100, 149, 237, 0.3)', 'important')
    extendedLayoutDialog.style.setProperty('box-shadow', '0 8px 24px rgba(0, 0, 0, 0.5)', 'important')
    extendedLayoutDialog.style.setProperty('backdrop-filter', 'blur(8px)', 'important')

    // item
    const layoutOptions = extendedLayoutDialog.querySelectorAll('.extended-layout-option')
    layoutOptions.forEach(option => {
      option.style.setProperty('color', '#ffffff', 'important')
    })

    // item
    const layoutOptionTexts = extendedLayoutDialog.querySelectorAll('.layout-option-text')
    layoutOptionTexts.forEach(text => {
      text.style.setProperty('color', '#ffffff', 'important')
    })

    console.log('强制应用扩展布局弹窗深色模式样式')
  }
}

const bringLayoutToFront = (dialogId) => {
  const dialog = layoutDialogs.value.find(d => d.id === dialogId)
  if (dialog) {
    maxLayoutZIndex.value++
    dialog.zIndex = maxLayoutZIndex.value
    console.log('布局弹窗置顶:', dialogId, 'zIndex:', dialog.zIndex)
  }
}

const startLayoutDrag = (event, dialogId) => {
  console.log('开始拖拽布局弹窗:', dialogId)

  const dialog = layoutDialogs.value.find(d => d.id === dialogId)
  if (!dialog) return

  // to
  event.preventDefault()

  // Get dialog
  const rect = event.currentTarget.closest('.layout-dialog').getBoundingClientRect()
  const offsetX = event.clientX - rect.left
  const offsetY = event.clientY - rect.top

  // Process
  const handleMouseMove = (e) => {
    const newX = e.clientX - offsetX
    const newY = e.clientY - offsetY

    // , dialog will
    const maxX = Math.max(0, window.innerWidth - rect.width)
    const maxY = Math.max(0, window.innerHeight - rect.height)

    dialog.position.x = Math.max(0, Math.min(newX, maxX))
    dialog.position.y = Math.max(0, Math.min(newY, maxY))
  }

  // Process
  const handleMouseUp = () => {
    document.removeEventListener('mousemove', handleMouseMove)
    document.removeEventListener('mouseup', handleMouseUp)
    console.log('结束拖拽布局弹窗:', dialogId)
  }

  // eventlistener
  document.addEventListener('mousemove', handleMouseMove)
  document.addEventListener('mouseup', handleMouseUp)
}

const minimizeLayoutDialog = (dialogId) => {
  const dialog = layoutDialogs.value.find(d => d.id === dialogId)
  if (dialog) {
    dialog.minimized = !dialog.minimized
    console.log('布局弹窗最小化状态:', dialog.minimized)
  }
}

// 关闭窗口＝清空相机与窗口 ID，播放器组件随 v-for 卸载自行停流（与单窗关闭同一条清理路径）。
const clearLayoutWindows = dialog => {
  if (!dialog) return false
  dialog.cameras = []
  dialog.windowIds = []
  dialog.layoutCount = 0
  dialog.activeWindowIndex = 0
  return true
}

const closeLayoutDialog = (dialogId) => {
  const dialog = layoutDialogs.value.find(item => item.id === dialogId)
  if (!dialog) return

  //
  // if (dialog.recording?.timer) {
  //   clearInterval(dialog.recording.timer)
  // }

  clearLayoutWindows(dialog)
  layoutClosed.value = true
  console.log('关闭布局弹窗:', dialogId)
}

// Save bindings, not playback URLs; restore only devices still in the authorized filtered catalog.
let collapsedVideoWorkspace = null
const closeAllVideos = () => {
  const open = layoutDialogs.value.filter(dialog => dialog.layoutCount > 0)
  if (!open.length) {
    if (collapsedVideoWorkspace) {
      const allowed = new Map(visibleDevices.value.map(device => [device.id, device]))
      presentationMode.value = collapsedVideoWorkspace.presentation
      for (const saved of collapsedVideoWorkspace.dialogs) {
        const dialog = layoutDialogs.value.find(item => item.id === saved.id)
        if (!dialog) continue
        resizeVideoLayout(dialog, saved.count, saved.variant)
        dialog.cameras = saved.cameraIds.map(id => allowed.has(id) ? catalogVideoCamera(allowed.get(id)) : null)
        dialog.activeWindowIndex = saved.active
      }
      defaultAutoPreview.value = collapsedVideoWorkspace.autoPreview
      collapsedVideoWorkspace = null
      layoutClosed.value = false
    } else {
      restoreLayoutWindows()
      if (presentationMode.value === 'default') selectPresentation('default')
    }
    return
  }
  collapsedVideoWorkspace = {
    presentation: presentationMode.value,
    autoPreview: defaultAutoPreview.value,
    dialogs: open.map(dialog => ({ id: dialog.id, count: dialog.layoutCount, variant: dialog.layoutVariant,
      active: dialog.activeWindowIndex || 0, cameraIds: dialog.cameras.map(camera => camera?.id) })),
  }
  defaultAutoPreview.value = false
  open.forEach(clearLayoutWindows)
  layoutClosed.value = true
  ElMessage.success(uiText('已收起所有视频'))
}

// Process
const handleVideoWindowClick = (dialogId, windowIndex) => {
  const dialog = layoutDialogs.value.find(d => d.id === dialogId)
  if (!dialog) return
  dialog.activeWindowIndex = windowIndex

  console.log('点击视频窗口:', dialogId, '窗口索引:', windowIndex)
}

// Process
const handleVideoWindowDoubleClick = (dialogId, windowIndex) => {
  const dialog = layoutDialogs.value.find(item => item.id === dialogId)
  const camera = dialog?.cameras[windowIndex]
  if (!camera) return
  // The double-click explicitly selects this source; never replace it with the first catalog row.
  presentationMode.value = 'grid'
  layoutChoice.value = {count:1,variant:'grid'}
  dialog.cameras = [camera]
  dialog.windowIds = [dialog.windowIds[windowIndex]]
  dialog.layoutCount = 1
  dialog.layoutVariant = 'grid'
  dialog.activeWindowIndex = 0
}

const handleLayoutSelect = (count) => {
  presentationMode.value = 'grid'
  console.log('主文件收到布局选择事件，count:', count)
  openVideoDialogs(count)
}

//
const handleVideoWindowSwap = (sourceDialogId, sourceIndex, targetDialogId, targetIndex) => {
  const sourceDialog = layoutDialogs.value.find(d => d.id === sourceDialogId)
  const targetDialog = layoutDialogs.value.find(d => d.id === targetDialogId)

  if (!sourceDialog || !targetDialog) return

  // Get and data
  const sourceCamera = sourceDialog.cameras[sourceIndex]
  const targetCamera = targetDialog.cameras[targetIndex]

  // Execute
  sourceDialog.cameras[sourceIndex] = targetCamera
  targetDialog.cameras[targetIndex] = sourceCamera
  // In-dialog reordering keeps the keyed player, source selection and AI session together.
  if (sourceDialog === targetDialog && sourceDialog.windowIds) {
    const ids = sourceDialog.windowIds
    const from = ids[sourceIndex]
    ids[sourceIndex] = ids[targetIndex]
    ids[targetIndex] = from
  }

  console.log('视频窗口交换完成:', {
    source: { dialogId: sourceDialogId, windowIndex: sourceIndex, camera: sourceCamera?.name },
    target: { dialogId: targetDialogId, windowIndex: targetIndex, camera: targetCamera?.name }
  })

  ElMessage.success(uiText('视频窗口位置已交换'))
}



const toggleFullscreen = () => {
  console.log('切换视频播放器全屏')

  // whether ( dialog and dialog)
  const hasOpenDialogs = videoDialogs.value.length > 0 || layoutDialogs.value.length > 0

  if (!hasOpenDialogs) {
    ElMessage.warning(uiText('请先打开视频播放器'))
    return
  }

  if (!isFullscreen.value) {
    // full
    enterVideoPlayerFullscreen()
  } else {
    // exit full
    exitVideoPlayerFullscreen()
  }
}

// full
const enterVideoPlayerFullscreen = async () => {
  // find all dialog
  const videoDialogs = document.querySelectorAll('.video-dialog, .layout-dialog')

  // 视频工作区通过 Teleport 放在地图容器旁边，全屏必须包含二者和设备目录。
  const target = bottomWorkspace.value?.parentElement || videoDialogs[0]

  if (!target) {
    ElMessage.error(uiText('未找到视频播放器'))
    return
  }

  const context = videoFullscreenContext(target)
  try {
    await toggleVideoFullscreen(target)
    handleFullscreenChange()
  } catch (cause) {
    console.warn('视频广场全屏失败',{name:cause?.name,message:cause?.message,...context})
    ElMessage.warning(uiText('当前无法进入全屏'))
  }
}

// exit full
const exitVideoPlayerFullscreen = async () => {
  const context = videoFullscreenContext(document.fullscreenElement)
  try {
    if (document.fullscreenElement) await document.exitFullscreen()
    handleFullscreenChange()
  } catch (cause) {
    console.warn('视频广场退出全屏失败',{name:cause?.name,message:cause?.message,...context})
    ElMessage.warning(uiText('当前无法退出全屏'))
  }
}

// ESC Process
const handleEscKey = (event) => {
  if (event.key === 'Escape' && isFullscreen.value) {
    exitVideoPlayerFullscreen()
  }
}

// full
const handleFullscreenChange = () => {
  // full
  const isCurrentlyFullscreen = !!(
    document.fullscreenElement ||
    document.webkitFullscreenElement ||
    document.mozFullScreenElement ||
    document.msFullscreenElement
  )

  const current = document.fullscreenElement
  if (current === bottomWorkspace.value?.parentElement && !isFullscreen.value) {
    devicePanelCollapsed.value = true
    document.activeElement?.blur?.()
  }
  isFullscreen.value = !!current && (
    current === bottomWorkspace.value?.parentElement ||
    !!current.closest('.video-dialog, .layout-dialog')
  )
  if (!isCurrentlyFullscreen) {
    // user ESC exit full
    const videoDialogs = document.querySelectorAll('.video-dialog, .layout-dialog')
    videoDialogs.forEach(dialog => {
      dialog.classList.remove('fullscreen-active')
    })
    isFullscreen.value = false
    document.removeEventListener('keydown', handleEscKey)
  }
}

//
const handlePTZControl = (action, camera) => {
  console.log('PTZ控制:', action, camera)
  ElMessage.info(uiText('PTZ控制: {value0}', { value0: action }))
}

const handleZoomControl = (action, camera) => {
  console.log('缩放控制:', action, camera)
  ElMessage.info(uiText('缩放控制: {value0}', { value0: action }))
}

const handleControlAction = (action, camera) => {
  console.log('控制动作:', action, camera)
  ElMessage.info(uiText('控制动作: {value0}', { value0: action }))
}

const handleSettings = () => {
  showSettingsDialog.value = true
}

const handleMapSearch = () => {
  console.log('地图搜索:', mapSearchKeyword.value)
  updateMapMarkers()

  if (filteredCameraMarkers.value.length === 0) {
    ElMessage.warning(uiText('未找到匹配的设备'))
  } else {
    ElMessage.success(uiText('找到 {value0} 个匹配的设备', { value0: filteredCameraMarkers.value.length }))
  }
}



function fitVideoDialog(dialog, element) {
  if (!element?.isConnected) return
  const area = document.querySelector(viewMode.value === 'map' ? '.video-square .map-container' : '.video-square .map-area')?.getBoundingClientRect()
  const left = Math.max(0,area?.left || 0), top = Math.max(80,area?.top || 80)
  const width = Math.min(window.innerWidth - left, area?.width || window.innerWidth)
  const height = Math.min(window.innerHeight - top, area?.height || window.innerHeight)
  const ratio = dialog.videoAspect || 16 / 9
  dialog.previewWidth = Math.max(1,Math.min(480,width - 16,(height - 16) * ratio))
  dialog.position.x = Math.max(left + 8,Math.min(dialog.position.x,left + width - dialog.previewWidth - 8))
  dialog.position.y = Math.max(top + 8,Math.min(dialog.position.y,top + height - dialog.previewWidth / ratio - 8))
}

async function updateVideoAspect(dialog, event) {
  const video = event.target
  if (video?.tagName !== 'VIDEO' || !video.videoWidth || !video.videoHeight) return
  const element = event.currentTarget.closest('.video-dialog')
  dialog.videoAspect = video.videoWidth / video.videoHeight
  await nextTick()
  fitVideoDialog(dialog, element)
}

const resizeVideoDialogs = () => {
  for (const dialog of videoDialogs.value) {
    fitVideoDialog(dialog, document.querySelector(`[data-video-dialog-id="${dialog.id}"]`))
  }
}

// All view backgrounds share one window collection, selection and playback path.
const handleCameraClick = device => handleDeviceSelect(device.deviceData || device)

const handleTreeNodeClick = (node) => {
  if (node.type === 'device') {
    console.log('选择设备:', node.label)

    // find devicedata
    if (node.id === 14 || node.id === 13) {
      const deviceData = deviceList.value.find(device => device.id === node.id)
      if (deviceData) {
        const coords = getDeviceCoordinates(deviceData) || {}
        const cameraMarker = {
          id: deviceData.id,
          name: deviceData.deviceName,
          lat: coords.lat,
          lng: coords.lng,
          hasVideo: true,
          deviceData: deviceData
        }

        handleCameraClick(cameraMarker)
        ElMessage.success(uiText('正在播放设备: {value0}', { value0: node.label }))
        return
      }
    }

    ElMessage.info(uiText('选择演示设备: {value0}', { value0: node.label }))
  } else if (node.type === 'group') {
    node.expanded = !node.expanded
  }
}

const getDeviceStatusClass = (status) => {
  return isDeviceOnline(status) ? 'status-online' : 'status-offline'
}

const getDeviceStatusText = (status) => {
  return isDeviceOnline(status) ? uiText('在线') : uiText('离线')
}

const fitBounds = () => {
  if (mapInstance && mapInitialized && isComponentMounted) {
    try {
      if (filteredCameraMarkers.value.length === 0 || mapMarkers.length === 0) {
        // device ,
        mapInstance.setView([35.8617, 104.1954], 6) // in in
        console.log('没有摄像头标记，显示默认地图视图')
        ElMessage.info(uiText('已重置地图视图'))
      } else {
        // device , all
        const group = new L.featureGroup(mapMarkers)

        // Get all
        const bounds = group.getBounds()

        // if only ,
        if (mapMarkers.length === 1) {
          const center = bounds.getCenter()
          mapInstance.setView([center.lat, center.lng], 18) // device
        } else {
          // , all device
          mapInstance.fitBounds(bounds, {
            padding: [10, 10], // , null / empty
            maxZoom: 20 // non-
          })
        }
        // console.log(` all , ${mapMarkers.length} `)
        // ElMessage.success(` already all ${filteredCameraMarkers.value.length} `)
      }
    } catch (error) {
      console.error('调整地图视图失败:', error)
      ElMessage.error(uiText('调整地图视图失败'))
      // failed
      try {
        mapInstance.setView([35.8617, 104.1954], 6) // in
      } catch (fallbackError) {
        console.error('回退到默认视图也失败:', fallbackError)
      }
    }
  } else {
    console.warn('地图未初始化或组件未挂载')
    ElMessage.warning(uiText('地图未初始化'))
  }
}

const toggleMapView = () => {
  mapViewMode.value = mapViewMode.value === 'normal' ? 'satellite' : 'normal'
  updateMapLayer()
  ElMessage.success(uiText('已切换到{value0}地图', { value0: mapViewMode.value === 'normal' ? uiText('标准') : uiText('卫星') }))
}

const refreshCameraLocations = () => loadDeviceList()

const toggleDarkMode = () => {
  isDarkMode.value = !isDarkMode.value

  // new layer to / main
  updateMapLayer()

  // to main ( controlall )
  const mapArea = document.querySelector('.map-area')
  if (mapArea) {
    if (isDarkMode.value) {
      mapArea.classList.add('dark-mode')
      // body also dark-mode , full dialog
      document.body.classList.add('dark-mode')
      console.log('添加深色模式类，当前类名:', mapArea.className)
      // layer
      addDarkOverlay()
    } else {
      mapArea.classList.remove('dark-mode')
      // body dark-mode
      document.body.classList.remove('dark-mode')
      console.log('移除深色模式类，当前类名:', mapArea.className)
      // layer
      removeDarkOverlay()
    }
  } else {
    console.error('未找到.map-area元素')
  }

  //
  setTimeout(() => {
    // if dialog in ,
    if (showExtendedLayout.value) {
      applyExtendedLayoutDarkMode()
    }
    const layoutButtonGroup = document.querySelector('.layout-button-group')
    const deviceStats = document.querySelector('.device-stats')
    const deviceListPanel = document.querySelector('.device-list-panel')
    const extendedLayoutBtn = document.querySelector('.extended-layout-btn')
    const extendedLayoutDialog = document.querySelector('.extended-layout-dialog')

    console.log('布局按钮组元素:', layoutButtonGroup)
    console.log('设备统计元素:', deviceStats)
    console.log('设备列表面板元素:', deviceListPanel)
    console.log('扩展布局按钮元素:', extendedLayoutBtn)
    console.log('扩展布局弹窗元素:', extendedLayoutDialog)

    if (isDarkMode.value) {
      //
      if (layoutButtonGroup) {
        layoutButtonGroup.style.background = 'rgba(40, 44, 52, 0.95)'
        layoutButtonGroup.style.border = '1px solid rgba(100, 149, 237, 0.3)'
        layoutButtonGroup.style.boxShadow = '0 4px 12px rgba(0, 0, 0, 0.3)'
        layoutButtonGroup.style.backdropFilter = 'blur(8px)'
        console.log('强制应用布局按钮组深色样式')
      }
      if (deviceStats) {
        deviceStats.style.background = 'rgba(40, 44, 52, 0.95)'
        deviceStats.style.border = '1px solid rgba(100, 149, 237, 0.3)'
        deviceStats.style.boxShadow = '0 4px 12px rgba(0, 0, 0, 0.3)'
        deviceStats.style.backdropFilter = 'blur(8px)'
        deviceStats.style.color = '#e8f4fd'
        console.log('强制应用设备统计深色样式')
      }

      // button
      if (extendedLayoutBtn) {
        extendedLayoutBtn.style.background = 'rgba(40, 44, 52, 0.95)'
        extendedLayoutBtn.style.borderColor = 'rgba(100, 149, 237, 0.3)'
        extendedLayoutBtn.style.color = '#ffffff'
        extendedLayoutBtn.style.boxShadow = '0 2px 8px rgba(0, 0, 0, 0.3)'
        console.log('强制应用扩展布局按钮深色样式')
      }

      // dialog
      if (extendedLayoutDialog) {
        extendedLayoutDialog.style.background = 'rgba(40, 44, 52, 0.95)'
        extendedLayoutDialog.style.border = '1px solid rgba(100, 149, 237, 0.3)'
        extendedLayoutDialog.style.boxShadow = '0 8px 24px rgba(0, 0, 0, 0.5)'
        extendedLayoutDialog.style.backdropFilter = 'blur(8px)'

        // dialog item
        const layoutOptions = extendedLayoutDialog.querySelectorAll('.extended-layout-option')
        layoutOptions.forEach(option => {
          option.style.color = '#ffffff'
        })

        const layoutOptionTexts = extendedLayoutDialog.querySelectorAll('.layout-option-text')
        layoutOptionTexts.forEach(text => {
          text.style.color = '#ffffff'
        })

        console.log('强制应用扩展布局弹窗深色样式')
      }

      if (deviceListPanel) {
        deviceListPanel.style.background = 'rgba(40, 44, 52, 0.95)'
        deviceListPanel.style.border = '1px solid rgba(100, 149, 237, 0.3)'
        deviceListPanel.style.boxShadow = '0 8px 32px rgba(0, 0, 0, 0.3)'
        deviceListPanel.style.backdropFilter = 'blur(8px)'

        // device element
        const deviceListContent = deviceListPanel.querySelector('.device-list-content')
        const deviceListItems = deviceListPanel.querySelector('.device-list-items')
        const deviceListHeader = deviceListPanel.querySelector('.device-list-header')
        const selectedDisplayItems = deviceListPanel.querySelector('.selected-display-items')
        const deviceSearchContainer = deviceListPanel.querySelector('.device-search-container')

        if (deviceListContent) {
          deviceListContent.style.background = 'rgba(40, 44, 52, 0.95)'
        }
        if (deviceListItems) {
          deviceListItems.style.background = 'rgba(40, 44, 52, 0.95)'
        }
        if (deviceListHeader) {
          deviceListHeader.style.background = 'rgba(30, 34, 42, 0.95)'
          deviceListHeader.style.borderBottom = '1px solid rgba(100, 149, 237, 0.3)'
        }
        if (selectedDisplayItems) {
          selectedDisplayItems.style.background = 'rgba(30, 34, 42, 0.8)'
          selectedDisplayItems.style.borderBottom = '1px solid rgba(100, 149, 237, 0.3)'
        }
                 if (deviceSearchContainer) {
           deviceSearchContainer.style.background = 'rgba(30, 34, 42, 0.8)'
           deviceSearchContainer.style.borderBottom = '1px solid rgba(100, 149, 237, 0.3)'
         }

         //
         const deviceListTitle = deviceListPanel.querySelector('.device-list-title')
         const deviceNames = deviceListPanel.querySelectorAll('.device-name')
         const deviceDetails = deviceListPanel.querySelectorAll('.device-details')
         const tagLabels = deviceListPanel.querySelectorAll('.tag-label')
         const displayItemsTitle = deviceListPanel.querySelector('.display-items-title')
         const deviceSearchInput = deviceListPanel.querySelector('.device-search-input')
         // relatedelement
         const treeDeviceNames = deviceListPanel.querySelectorAll('.tree-device-name')
         const treeDeviceDetails = deviceListPanel.querySelectorAll('.tree-device-details')
         const treeGroupLabels = deviceListPanel.querySelectorAll('.tree-group-label')

         if (deviceListTitle) {
           deviceListTitle.style.color = '#ffffff'
         }
         if (displayItemsTitle) {
           displayItemsTitle.style.color = '#ffffff'
         }
         if (deviceSearchInput) {
           deviceSearchInput.style.color = '#ffffff'
         }

         deviceNames.forEach(name => {
           name.style.setProperty('color', '#ffffff', 'important')
           name.style.setProperty('font-weight', '500', 'important')
         })

         deviceDetails.forEach(detail => {
           detail.style.setProperty('color', '#a0a0a0', 'important')
         })

         tagLabels.forEach(label => {
           label.style.color = '#ffffff'
         })

         //
         treeDeviceNames.forEach(name => {
           name.style.setProperty('color', '#ffffff', 'important')
           name.style.setProperty('font-weight', '500', 'important')
         })

         treeDeviceDetails.forEach(detail => {
           detail.style.setProperty('color', '#a0a0a0', 'important')
         })

         treeGroupLabels.forEach(label => {
           label.style.setProperty('color', '#ffffff', 'important')
           label.style.setProperty('font-weight', '600', 'important')
         })

         console.log('强制应用设备列表面板深色样式')
      }
    } else {
      //
      if (layoutButtonGroup) {
        layoutButtonGroup.style.background = 'rgba(255, 255, 255, 0.95)'
        layoutButtonGroup.style.border = '1px solid rgba(255, 255, 255, 0.2)'
        layoutButtonGroup.style.boxShadow = '0 4px 12px rgba(0, 0, 0, 0.15)'
        console.log('恢复布局按钮组浅色样式')
      }
      if (deviceStats) {
        deviceStats.style.background = 'rgba(255, 255, 255, 0.95)'
        deviceStats.style.border = '1px solid rgba(255, 255, 255, 0.2)'
        deviceStats.style.boxShadow = '0 4px 12px rgba(0, 0, 0, 0.15)'
        deviceStats.style.color = ''
        console.log('恢复设备统计浅色样式')
      }

      // button
      if (extendedLayoutBtn) {
        extendedLayoutBtn.style.background = '#f8f9fa'
        extendedLayoutBtn.style.borderColor = '#ddd'
        extendedLayoutBtn.style.color = '#666'
        extendedLayoutBtn.style.boxShadow = ''
        console.log('恢复扩展布局按钮浅色样式')
      }

      // dialog
      if (extendedLayoutDialog) {
        extendedLayoutDialog.style.background = 'white'
        extendedLayoutDialog.style.border = '1px solid #e0e0e0'
        extendedLayoutDialog.style.boxShadow = '0 8px 24px rgba(0, 0, 0, 0.2)'
        extendedLayoutDialog.style.backdropFilter = ''

        // dialog item
        const layoutOptions = extendedLayoutDialog.querySelectorAll('.extended-layout-option')
        layoutOptions.forEach(option => {
          option.style.color = '#333'
        })

        const layoutOptionTexts = extendedLayoutDialog.querySelectorAll('.layout-option-text')
        layoutOptionTexts.forEach(text => {
          text.style.color = '#333'
        })

        console.log('恢复扩展布局弹窗浅色样式')
      }

      if (deviceListPanel) {
         deviceListPanel.style.background = 'rgba(255, 255, 255, 0.95)'
         deviceListPanel.style.border = '1px solid rgba(255, 255, 255, 0.2)'
         deviceListPanel.style.boxShadow = '0 8px 32px rgba(0, 0, 0, 0.1)'

         // device element
         const deviceListContent = deviceListPanel.querySelector('.device-list-content')
         const deviceListItems = deviceListPanel.querySelector('.device-list-items')
         const deviceListHeader = deviceListPanel.querySelector('.device-list-header')
         const selectedDisplayItems = deviceListPanel.querySelector('.selected-display-items')
         const deviceSearchContainer = deviceListPanel.querySelector('.device-search-container')

         if (deviceListContent) {
           deviceListContent.style.background = ''
         }
         if (deviceListItems) {
           deviceListItems.style.background = ''
         }
         if (deviceListHeader) {
           deviceListHeader.style.background = 'rgba(248, 249, 250, 0.8)'
           deviceListHeader.style.borderBottom = '1px solid #e4e7ed'
         }
         if (selectedDisplayItems) {
           selectedDisplayItems.style.background = 'rgba(248, 249, 250, 0.8)'
           selectedDisplayItems.style.borderBottom = '1px solid #e4e7ed'
         }
                   if (deviceSearchContainer) {
            deviceSearchContainer.style.background = 'rgba(248, 249, 250, 0.8)'
            deviceSearchContainer.style.borderBottom = '1px solid #e4e7ed'
          }

          //
          const deviceListTitle = deviceListPanel.querySelector('.device-list-title')
          const deviceNames = deviceListPanel.querySelectorAll('.device-name')
          const deviceDetails = deviceListPanel.querySelectorAll('.device-details')
          const tagLabels = deviceListPanel.querySelectorAll('.tag-label')
          const displayItemsTitle = deviceListPanel.querySelector('.display-items-title')
          const deviceSearchInput = deviceListPanel.querySelector('.device-search-input')
          // relatedelement
          const treeDeviceNames = deviceListPanel.querySelectorAll('.tree-device-name')
          const treeDeviceDetails = deviceListPanel.querySelectorAll('.tree-device-details')
          const treeGroupLabels = deviceListPanel.querySelectorAll('.tree-group-label')

          if (deviceListTitle) {
            deviceListTitle.style.color = '#303133'
          }
          if (displayItemsTitle) {
            displayItemsTitle.style.color = '#606266'
          }
          if (deviceSearchInput) {
            deviceSearchInput.style.color = '#606266'
          }

                     deviceNames.forEach(name => {
             name.style.setProperty('color', '#303133', 'important')
             name.style.setProperty('font-weight', '500', 'important')
           })

           deviceDetails.forEach(detail => {
             detail.style.setProperty('color', '#909399', 'important')
           })

          tagLabels.forEach(label => {
            label.style.color = '#606266'
          })

                     //
           treeDeviceNames.forEach(name => {
             name.style.setProperty('color', '#303133', 'important')
             name.style.setProperty('font-weight', '500', 'important')
           })

           treeDeviceDetails.forEach(detail => {
             detail.style.setProperty('color', '#909399', 'important')
           })

           treeGroupLabels.forEach(label => {
             label.style.setProperty('color', '#606266', 'important')
             label.style.setProperty('font-weight', '600', 'important')
           })

          console.log('恢复设备列表面板浅色样式')
       }
    }

    // Process dialog - find all can dialogelement
    const popover = document.querySelector('.device-stats-popover') ||
                    document.querySelector('.el-popper.device-stats-popover') ||
                    document.querySelector('.el-popper[data-popper-placement]') ||
                    document.querySelector('.el-popper') ||
                    document.querySelector('[data-popper-placement]')

    if (popover) {
      if (isDarkMode.value) {
        // dialog
        popover.style.setProperty('background', 'rgba(40, 44, 52, 0.95)', 'important')
        popover.style.setProperty('border', 'none', 'important')
        popover.style.setProperty('box-shadow', '0 4px 12px rgba(0, 0, 0, 0.3)', 'important')
        popover.style.setProperty('color', '#e8f4fd', 'important')

        // element
        const content = popover.querySelector('.device-stats-content')
        if (content) content.style.color = '#e8f4fd'

        const typeTitle = popover.querySelector('.device-type-title')
        if (typeTitle) typeTitle.style.color = '#e8f4fd'

        const deviceIcon = popover.querySelector('.device-icon')
        if (deviceIcon) deviceIcon.style.color = '#7db8ff'

        const totalCount = popover.querySelector('.total-count')
        if (totalCount) {
          totalCount.style.background = 'rgba(30, 34, 42, 0.6)'
          totalCount.style.borderBottom = '1px solid rgba(100, 149, 237, 0.3)'
        }

        const countLabel = popover.querySelector('.count-label')
        if (countLabel) countLabel.style.color = '#b0c4de'

        const countNumber = popover.querySelector('.count-number')
        if (countNumber) countNumber.style.color = '#7db8ff'

        const locationTitles = popover.querySelectorAll('.location-title')
        locationTitles.forEach(title => {
          title.style.color = '#e8f4fd'
        })

        const checkboxLabels = popover.querySelectorAll('.el-checkbox__label')
        checkboxLabels.forEach(label => {
          label.style.color = '#e8f4fd'
        })

        const checkboxInners = popover.querySelectorAll('.el-checkbox__inner')
        checkboxInners.forEach(inner => {
          inner.style.backgroundColor = 'rgba(30, 34, 42, 0.8)'
          inner.style.borderColor = 'rgba(100, 149, 237, 0.5)'
        })

        const checkedInners = popover.querySelectorAll('.el-checkbox__input.is-checked .el-checkbox__inner')
        checkedInners.forEach(inner => {
          inner.style.backgroundColor = '#7db8ff'
          inner.style.borderColor = '#7db8ff'
        })

        console.log('强制应用弹窗深色样式')
      } else {
        // dialog
        popover.style.background = ''
        popover.style.border = 'none'
        popover.style.boxShadow = ''
        popover.style.color = ''

        const content = popover.querySelector('.device-stats-content')
        if (content) content.style.color = ''

        const typeTitle = popover.querySelector('.device-type-title')
        if (typeTitle) typeTitle.style.color = ''

        const deviceIcon = popover.querySelector('.device-icon')
        if (deviceIcon) deviceIcon.style.color = ''

        const totalCount = popover.querySelector('.total-count')
        if (totalCount) {
          totalCount.style.background = ''
          totalCount.style.borderBottom = ''
        }

        const countLabel = popover.querySelector('.count-label')
        if (countLabel) countLabel.style.color = ''

        const countNumber = popover.querySelector('.count-number')
        if (countNumber) countNumber.style.color = ''

        const locationTitles = popover.querySelectorAll('.location-title')
        locationTitles.forEach(title => {
          title.style.color = ''
        })

        const checkboxLabels = popover.querySelectorAll('.el-checkbox__label')
        checkboxLabels.forEach(label => {
          label.style.color = ''
        })

        const checkboxInners = popover.querySelectorAll('.el-checkbox__inner')
        checkboxInners.forEach(inner => {
          inner.style.backgroundColor = ''
          inner.style.borderColor = ''
        })

        console.log('恢复弹窗浅色样式')
      }
    }
  }, 100)

  ElMessage.success(uiText('已切换到{value0}模式', { value0: isDarkMode.value ? uiText('夜晚') : uiText('白天') }))
}

// layer
const addDarkOverlay = () => {
  // already in layer
  removeDarkOverlay()

  // layer
  const overlay = document.createElement('div')
  overlay.id = 'dark-mode-overlay'
  overlay.style.cssText = `
    position: absolute;
    top: 0;
    left: 0;
    width: 100%;
    height: 100%;
    background: linear-gradient(135deg,
      rgba(0, 20, 60, 0.6) 0%,
      rgba(0, 40, 100, 0.4) 50%,
      rgba(0, 60, 120, 0.3) 100%);
    pointer-events: none;
    z-index: 1000;
    border-radius: 8px;
    backdrop-filter: brightness(0.7) contrast(1.2);
    transition: all 0.3s ease;
  `

  // layer
  const mapContainer = document.querySelector('.leaflet-container')
  if (mapContainer) {
    mapContainer.style.position = 'relative'
    mapContainer.appendChild(overlay)

    //
    setTimeout(() => {
      overlay.style.opacity = '1'
    }, 10)
  }
}

// layer
const removeDarkOverlay = () => {
  const existingOverlay = document.getElementById('dark-mode-overlay')
  if (existingOverlay) {
    //
    existingOverlay.style.opacity = '0'
    existingOverlay.style.transition = 'opacity 0.3s ease'

    setTimeout(() => {
      if (existingOverlay.parentNode) {
        existingOverlay.remove()
      }
    }, 300)
  }
}

// control method
const zoomIn = () => {
  if (mapInstance && mapInitialized && isComponentMounted) {
    try {
      mapInstance.zoomIn()
      ElMessage.success(uiText('地图已放大'))
    } catch (error) {
      console.error('地图放大失败:', error)
      ElMessage.error(uiText('地图放大失败'))
    }
  } else {
    ElMessage.warning(uiText('地图未初始化'))
  }
}

const zoomOut = () => {
  if (mapInstance && mapInitialized && isComponentMounted) {
    try {
      mapInstance.zoomOut()
      ElMessage.success(uiText('地图已缩小'))
    } catch (error) {
      console.error('地图缩小失败:', error)
      ElMessage.error(uiText('地图缩小失败'))
    }
  } else {
    ElMessage.warning(uiText('地图未初始化'))
  }
}

const cancelSettings = () => {
  showSettingsDialog.value = false
}

const confirmSettings = () => {
  showSettingsDialog.value = false
  ElMessage.success(uiText('设置已保存'))
}

// dialogrelated method
const closeVideoDialog = (id) => {
  const index = videoDialogs.value.findIndex(dialog => dialog.id === id)
  if (index > -1) {
    exitAnyFullscreen()
    cleanupDialogOPlayer(id)
    videoDialogs.value.splice(index, 1)
  }
}

const minimizeDialog = (id) => {
  const dialog = videoDialogs.value.find(d => d.id === id)
  if (dialog) {
    dialog.minimized = !dialog.minimized
  }
}

const bringToFront = (id) => {
  //
}

const startDrag = (event, id) => {
  event.preventDefault()
  const dialog = videoDialogs.value.find(d => d.id === id)
  if (!dialog) return

  const startX = event.clientX - dialog.position.x
  const startY = event.clientY - dialog.position.y

  const handleMouseMove = (e) => {
    dialog.position.x = e.clientX - startX
    dialog.position.y = e.clientY - startY

    // in
    fitVideoDialog(dialog, document.querySelector(`[data-video-dialog-id="${dialog.id}"]`))
  }

  const handleMouseUp = () => {
    document.removeEventListener('mousemove', handleMouseMove)
    document.removeEventListener('mouseup', handleMouseUp)
  }

  document.addEventListener('mousemove', handleMouseMove)
  document.addEventListener('mouseup', handleMouseUp)
}

const exitAnyFullscreen = () => {
  try {
    const dialogs = document.querySelectorAll('.video-dialog, .layout-dialog')
    dialogs.forEach(d => d.classList.remove('fullscreen-active'))
    if (document.fullscreenElement && document.exitFullscreen) {
      document.exitFullscreen().catch(() => {})
    }
  } catch (e) {
    console.warn('退出全屏时出错:', e)
  }
}

const handleWebRTCSuccess = () => {
  exitAnyFullscreen()
  ElMessage.success(uiText('WebRTC直连成功'))
}

const handleWebRTCError = () => {
  ElMessage.error(uiText('WebRTC直连失败'))
}

const handleDialogRtspConnected = () => {
  ElMessage.success(uiText('RTSP连接成功'))
}

const handleDialogRtspDisconnected = () => {
  ElMessage.warning(uiText('RTSP连接断开'))
}

const handleDialogRtspError = (error) => {
  ElMessage.error(uiText('RTSP连接错误: {value0}', { value0: error }))
}

const retryWebRTCConnection = async (camera) => {
  if (!camera?.deviceData?.streamUrl) {
    ElMessage.warning(uiText('缺少流地址，无法重试WebRTC'))
    return
  }

  const dialog = videoDialogs.value.find(d => d.camera === camera)
  if (dialog) {
    await playDialogOPlayer(dialog)
  } else {
    ElMessage.info(uiText('重试连接摄像头: {value0}', { value0: camera.name }))
  }
}

const copyStreamUrl = (url) => {
  if (url) {
    navigator.clipboard.writeText(url).then(() => {
      ElMessage.success(uiText('流地址已复制到剪贴板'))
    }).catch(() => {
      ElMessage.error(uiText('复制失败'))
    })
  } else {
    ElMessage.warning(uiText('暂无流地址'))
  }
}

const openInVlc = (url) => {
  if (url) {
    window.open(`vlc://${url}`)
    ElMessage.info(uiText('尝试在VLC中打开'))
  }
}

const addDeviceToWindow = (dialogId, windowIndex) => {
  devicePickerTarget.value = { dialogId, windowIndex, windowId:layoutDialogs.value.find(item => item.id === dialogId)?.windowIds[windowIndex] }
  devicePanelCollapsed.value = false
  devicePanelFront.value = true
}

const removeDeviceFromWindow = (dialogId, windowIndex, windowId) => {
  const dialog = layoutDialogs.value.find(item => item.id === dialogId)
  if (!closeVideoWindow(dialog, windowIndex, windowId)) return
  layoutClosed.value = presentationMode.value !== 'default' && dialog.layoutCount === 0
  if (!dialog.layoutCount) dialog.activeWindowIndex = 0
  else if (presentationMode.value !== 'default') {
    layoutChoice.value = {count:dialog.layoutCount, variant:'grid'}
  }
}

//
onMounted(async () => {
  try {
    isComponentMounted = true
    loading.value = true

    // etc. DOM full
    await nextTick()

    // componentwhether
    if (!isComponentMounted) {
      console.log('组件在初始化过程中被卸载')
      return
    }

    // Load device
    await loadDeviceList()
    if (!isComponentMounted) return
    // Enter the square ready to watch, after the authorized device catalog has arrived.
    selectPresentation('default')
    previewRouteReady = true
    openRequestedPreview()
    window.addEventListener('resize', resizeVideoDialogs)
    document.addEventListener('visibilitychange', onCatalogVisibilityChange)

    // full
    document.addEventListener('fullscreenchange', handleFullscreenChange)
    document.addEventListener('webkitfullscreenchange', handleFullscreenChange)
    document.addEventListener('mozfullscreenchange', handleFullscreenChange)
    document.addEventListener('MSFullscreenChange', handleFullscreenChange)

    // ElMessage.success('VideoSquareLoad ')
  } catch (error) {
    console.error('初始化失败:', error)
    if (isComponentMounted) {
    ElMessage.error(uiText('初始化失败'))
    }
  } finally {
    if (isComponentMounted) {
    loading.value = false
    }
  }
})

onUnmounted(() => {
  window.clearTimeout(statusTimer)
  catalogRequest?.abort()
  window.removeEventListener('resize', resizeVideoDialogs)
  document.removeEventListener('visibilitychange', onCatalogVisibilityChange)
  clearSidebarDeviceStats()
  catalogGeneration += 1
  console.log('VideoSquareRefactored组件开始卸载')
  isComponentMounted = false
  mapInitialized = false

  // full
  document.removeEventListener('fullscreenchange', handleFullscreenChange)
  document.removeEventListener('webkitfullscreenchange', handleFullscreenChange)
  document.removeEventListener('mozfullscreenchange', handleFullscreenChange)
  document.removeEventListener('MSFullscreenChange', handleFullscreenChange)
  document.removeEventListener('keydown', handleEscKey)
  document.removeEventListener('pointerdown', handleExtendedLayoutOutside, true)
  document.removeEventListener('keydown', handleExtendedLayoutEsc)

  //
  if (mapInstance) {
    try {
      mapInstance.remove()
      console.log('地图清理成功')
    } catch (error) {
      console.warn('地图清理时出错:', error)
    } finally {
      mapInstance = null
    }
  }

  // all
  Array.from(dialogOPlayerInstances.value.keys()).forEach(id => {
    cleanupDialogOPlayer(id)
  })

  console.log('VideoSquareRefactored组件卸载完成')
})
</script>

<style>
.video-device-location { overflow-wrap: anywhere; line-height: 1.6; }
.video-device-location > :first-child { font-weight: 600; }
.video-device-location > :last-child { color: #606266; font-size: 12px; }
/* full */
html, body {
  overflow-x: hidden !important;
  overflow-y: auto !important;
  scrollbar-width: none !important; /* Firefox */
  -ms-overflow-style: none !important; /* Internet Explorer 10+ */
}

html::-webkit-scrollbar,
body::-webkit-scrollbar {
  display: none !important; /* Chrome, Safari, Opera */
}

/* , */
*:not(.leaflet-control-attribution):not(.leaflet-control-attribution *) {
  scrollbar-width: none !important;
  -ms-overflow-style: none !important;
}

*:not(.leaflet-control-attribution):not(.leaflet-control-attribution *)::-webkit-scrollbar {
  display: none !important;
}

/*  */
.leaflet-control-attribution {
  display: block !important;
  visibility: visible !important;
  opacity: 1 !important;
  position: fixed !important;
  bottom: 10px !important;
  right: 10px !important;
  z-index: 9999 !important;
  background: rgba(255, 255, 255, 0.9) !important;
  padding: 3px 6px !important;
  border-radius: 3px !important;
  font-size: 11px !important;
  color: #333 !important;
  box-shadow: 0 1px 3px rgba(0,0,0,0.3) !important;
}

.leaflet-control-attribution a {
  display: inline !important;
  visibility: visible !important;
  color: #0078A8 !important;
  text-decoration: none !important;
}

.leaflet-control-attribution a:hover {
  text-decoration: underline !important;
}
</style>

<style scoped>

/* main */
.video-square {
  height: 100vh;
  display: flex;
  flex-direction: column;
  background: #f5f7fa;
  overflow: hidden;
}

.main-content {
  flex: 1;
  display: flex;
  flex-direction: column;
  overflow: visible;
}

.main-layout {
  flex: 1;
  display: flex;
  overflow: visible;
}

.map-area {
  flex: 1;
  position: relative;
  display: flex;
  flex-direction: column;
  overflow: visible;
}

/*  */
.debug-panel {
  position: absolute;
  top: 20px;
  left: 20px;
  width: 300px;
  background: white;
  border-radius: 8px;
  box-shadow: 0 4px 20px rgba(0, 0, 0, 0.1);
  z-index: 1000;
  border: 1px solid #e0e0e0;
}

.debug-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 12px 16px;
  border-bottom: 1px solid #f0f0f0;
  background: #fafafa;
  border-radius: 8px 8px 0 0;
}

.debug-header h4 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: #333;
}

.debug-content {
  padding: 16px;
  max-height: 300px;
  overflow-y: auto;
}

.debug-item {
  margin-bottom: 12px;
  font-size: 13px;
  line-height: 1.4;
}

.debug-item:last-child {
  margin-bottom: 0;
}

.status-success {
  color: #52c41a;
}

.status-loading {
  color: #1890ff;
}

.status-error {
  color: #ff4d4f;
}

/* control */
.video-layout-controls {
  position: absolute;
  top: 20px;
  left: 50%;
  transform: translateX(-50%);
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 40px;
  z-index: 500;
  background: white;
  padding: 16px 24px;
  border-radius: 12px;
  box-shadow: 0 4px 20px rgba(0, 0, 0, 0.1);
  border: 1px solid #e0e0e0;
  min-width: 600px;
}

.layout-buttons {
  display: flex;
  gap: 8px;
  align-items: center;
}

.layout-btn {
  width: 40px;
  height: 40px;
  border: 2px solid #e4e7ed;
  border-radius: 8px;
  background: white;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  transition: all 0.3s ease;
}

.layout-btn:hover {
  border-color: #1A53FF;
  transform: translateY(-1px);
  box-shadow: 0 2px 8px rgba(26, 83, 255, 0.2);
}

.layout-btn.active {
  border-color: #1A53FF;
  background: #1A53FF;
  color: white;
}

.layout-btn img {
  width: 100%;
  height: 100%;
  object-fit: contain;
}

.extended-layout-btn {
  width: 40px;
  height: 40px;
  border: 2px solid #e4e7ed;
  border-radius: 8px;
  background: white;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  transition: all 0.3s ease;
}

.extended-layout-btn:hover {
  border-color: #1A53FF;
  transform: translateY(-1px);
  box-shadow: 0 2px 8px rgba(26, 83, 255, 0.2);
}

.dots {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  width: 16px;
  height: 16px;
}

.dot {
  width: 3px;
  height: 3px;
  background-color: currentColor;
  border-radius: 50%;
  transition: all 0.3s ease;
}

.extended-layout-btn:hover .dot {
  background-color: #000000;
}

.extended-layout-btn.active .dot {
  background-color: #ffffff;
}









.device-list-title {
  font-size: 16px;
  font-weight: 600;
  color: #333;
}

.device-list-actions {
  display: flex;
  gap: 8px;
}

.device-action-btn {
  width: 28px;
  height: 28px;
  border: none;
  background: rgba(0, 0, 0, 0.7);
  cursor: pointer;
  border-radius: 4px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #ffffff;
  transition: all 0.2s ease;
  padding: 2px;
}

.device-action-btn:hover {
  background: rgba(0, 0, 0, 0.9);
  color: #ffffff;
}

.device-action-btn.active {
  background: rgba(24, 144, 255, 0.8);
  color: #ffffff;
}

.device-action-btn img {
  opacity: 0.7;
  transition: opacity 0.2s ease;
}

.device-action-btn:hover img,
.device-action-btn.active img {
  opacity: 1;
}

/* operationbutton */
.map-area.dark-mode .device-action-btn {
  background: rgba(26, 35, 50, 0.9);
  color: #ffffff;
}

.map-area.dark-mode .device-action-btn:hover {
  background: rgba(26, 35, 50, 1);
  color: #ffffff;
}

  .map-area.dark-mode .device-action-btn.active {
    background: rgba(65, 105, 225, 0.8);
    color: #ffffff;
  }

  /* in item */
  .selected-display-items {
    padding: 12px;
    border-bottom: 1px solid #e4e7ed;
    background: rgba(248, 249, 250, 0.8);
    margin: 0;
  }

  /* in item */
  .map-area.dark-mode .selected-display-items {
    background: rgba(15, 20, 25, 0.8);
    border-bottom: 1px solid rgba(100, 149, 237, 0.3);
  }

  .display-items-list {
    display: flex !important;
    flex-direction: row !important;
    flex-wrap: nowrap !important;
    gap: 16px;
    width: 100%;
    align-items: center;
    overflow-x: auto;
  }

  .display-item-tag {
    display: flex;
    align-items: center;
    gap: 8px;
    background: rgba(255, 255, 255, 0.9);
    border: 1px solid #e4e7ed;
    border-radius: 6px;
    padding: 6px 12px;
  font-size: 12px;
    color: #606266;
    white-space: nowrap;
    flex-shrink: 0;
    transition: all 0.2s ease;
  }

  .display-item-tag:hover {
    border-color: #1A53FF;
    background: rgba(26, 83, 255, 0.05);
  }

  /*  */
  .map-area.dark-mode .display-item-tag {
    background: rgba(26, 35, 50, 0.9);
    border-color: rgba(100, 149, 237, 0.3);
    color: #a8c8ec;
  }

  .map-area.dark-mode .display-item-tag:hover {
    border-color: #87ceeb;
    background: rgba(135, 206, 235, 0.1);
  }

  .tag-content {
    display: flex;
    align-items: center;
    gap: 6px;
  }

  .tag-label {
  font-weight: 500;
  }

  .tag-stats-btn {
    background: none;
    border: none;
    cursor: pointer;
    padding: 2px;
    border-radius: 3px;
    color: #909399;
    transition: all 0.2s ease;
    display: flex;
    align-items: center;
    justify-content: center;
  }

  .tag-stats-btn:hover {
    background: rgba(144, 147, 153, 0.1);
    color: #606266;
  }

  .tag-stats-btn svg.rotated {
    transform: rotate(180deg);
  }

  /* device dialog */
  .device-stats-content {
    padding: 0;
  }

  .device-stats-expanded {
    background: white;
    border-radius: 6px;
    overflow: hidden;
  }

  .stats-header {
    display: flex;
    align-items: center;
    gap: 8px;
    padding: 12px 16px;
    background: #f8f9fa;
    border-bottom: 1px solid #e4e7ed;
  }

  .device-icon {
    color: #1A53FF;
  }

  .device-type-title {
    font-weight: 600;
    color: #303133;
    font-size: 14px;
  }

  .total-count {
    display: flex;
    justify-content: space-between;
    align-items: center;
    padding: 12px 16px;
    border-bottom: 1px solid #f0f0f0;
  }

  .count-label {
    font-size: 13px;
    color: #606266;
  }

  .count-number {
    font-size: 16px;
    font-weight: 600;
    color: #1A53FF;
  }

  .location-stats {
    padding: 12px 16px;
  }

  .location-group {
    margin-bottom: 12px;
  }

  .location-group:last-child {
    margin-bottom: 0;
  }

  .location-title {
    font-size: 12px;
    font-weight: 600;
    color: #303133;
    margin-bottom: 8px;
  }

  .status-options {
    display: flex;
    gap: 16px;
  }

  .status-item {
    display: flex;
    align-items: center;
  }

  .status-checkbox {
    font-size: 12px;
  }

.device-list-content {
  flex: 1;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

/*  */
.device-search-container {
  padding: 16px;
  border-bottom: 1px solid #f0f0f0;
}

.device-search-wrapper {
  position: relative;
  display: flex;
}

.device-search-input {
  flex: 1;
  height: 36px;
  padding: 0 40px 0 12px;
  border: 1px solid #ddd;
  border-radius: 6px;
  font-size: 14px;
  outline: none;
  transition: border-color 0.2s;
}

.device-search-input:focus {
  border-color: #1A53FF;
}

.device-search-btn {
  position: absolute;
  right: 8px;
  top: 50%;
  transform: translateY(-50%);
  width: 24px;
  height: 24px;
  background: none;
  border: none;
  cursor: pointer;
  color: #666;
  transition: color 0.2s;
}

.device-search-btn:hover {
  color: #1A53FF;
}

/* device */
.device-list-items {
  flex: 1;
  overflow-y: auto;
  padding: 8px;
}

.device-item {
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 12px;
  border-radius: 6px;
  cursor: pointer;
  transition: all 0.2s;
  margin-bottom: 4px;
}

.device-item:hover {
  background: #f8f9fa;
}

.device-icon {
  width: 32px;
  height: 32px;
  background: #e8f4ff;
  border-radius: 6px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #1A53FF;
}

.device-info {
  flex: 1;
  min-width: 0;
}

.device-name {
  font-size: 14px;
  font-weight: 600;
  color: #333;
  margin-bottom: 4px;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.device-details {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.device-type-tag {
  padding: 2px 6px;
  background: #e8f4ff;
  color: #1A53FF;
  border-radius: 4px;
  font-size: 11px;
  font-weight: 500;
}

.device-status {
  padding: 2px 6px;
  border-radius: 4px;
  font-size: 11px;
  font-weight: 500;
}

.device-status.status-online {
  background: #e8f5e8;
  color: #52c41a;
}

.device-status.status-offline {
  background: #fff2f0;
  color: #ff4d4f;
}

.device-ip {
  font-size: 11px;
  color: #999;
}

/*  */
.tree-view {
  padding: 8px;
}

.tree-group {
  margin-bottom: 8px;
}

.tree-group-header {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  background: #f8f9fa;
  border-radius: 6px;
  cursor: pointer;
  transition: all 0.2s;
}

.tree-group-header:hover {
  background: #e9ecef;
}

.tree-expand-icon {
  transition: transform 0.2s;
}

.tree-expand-icon.expanded {
  transform: rotate(90deg);
}

.tree-group-icon {
  color: #1A53FF;
}

.tree-group-label {
  font-size: 14px;
  font-weight: 600;
  color: #333;
}

.tree-group-count {
  font-size: 12px;
  color: #666;
}

.tree-device {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 12px;
  margin-left: 16px;
  border-radius: 6px;
  cursor: pointer;
  transition: all 0.2s;
}

.tree-device:hover {
  background: #f8f9fa;
}

.tree-device-indent {
  width: 16px;
}

.tree-device-icon {
  color: #1A53FF;
}

.tree-device-info {
  flex: 1;
  min-width: 0;
}

.tree-device-name {
  font-size: 13px;
  font-weight: 600;
  color: #333;
  margin-bottom: 2px;
}

.tree-device-details {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
}

/*  */
.map-container {
  flex: 1;
  position: relative;
  overflow: visible;
}

/*  */
.map-container .leaflet-control-attribution {
  position: absolute !important;
  bottom: 0 !important;
  right: 0 !important;
  z-index: 1000 !important;
  background: rgba(255, 255, 255, 0.8) !important;
  padding: 2px 5px !important;
  font-size: 11px !important;
  line-height: 1.4 !important;
  color: #333 !important;
  border-radius: 3px 0 0 0 !important;
}

.leaflet-map-container {
  width: 100%;
  height: 100%;
}

/* control */
/* 地图控件列统一负责定位与纵向间距，两组控件在列内顺序排列，避免各自绝对定位后互相压叠 */
.map-control-column {
  position: absolute;
  top: 20px;
  left: 20px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  z-index: 500;
}

.map-controls {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

/* controlbutton */
.zoom-controls {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.zoom-btn {
  width: 32px;
  height: 32px;
  background: white;
  border: 1px solid #ddd;
  border-radius: 4px;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #666;
  transition: all 0.2s;
  box-shadow: 0 2px 4px rgba(0, 0, 0, 0.1);
}

.zoom-btn:hover {
  border-color: #1A53FF;
  color: #1A53FF;
  box-shadow: 0 2px 8px rgba(26, 83, 255, 0.2);
}

.map-control-btn {
  width: 40px;
  height: 40px;
  background: white;
  border: 1px solid #ddd;
  border-radius: 6px;
  cursor: pointer;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #666;
  transition: all 0.2s;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
}

.map-control-btn:hover {
  border-color: #1A53FF;
  color: #1A53FF;
  transform: translateY(-1px);
}

/* dialog */
.video-dialog-overlay {
  position: fixed;
  top: 0;
  left: 0;
  width: 100%;
  height: 100%;
  pointer-events: none;
  z-index: 2000;
}

.video-dialog {
  position: fixed;
  background: white;
  border-radius: 8px;
  box-shadow: 0 8px 32px rgba(0, 0, 0, 0.3);
  min-width: 0;
  min-height: 0;
  pointer-events: all;
  overflow: hidden;
}

.video-dialog-overlay:has(.square-unified-preview) { backdrop-filter:none !important; background:transparent !important; }
.square-unified-preview { width:min(480px, calc(100vw - 32px), calc((100dvh - 100px) * var(--video-aspect))); aspect-ratio:var(--video-aspect); height:auto; background:transparent; }
.square-unified-preview > :deep(.layout-dialog-overlay) { height:100%; }
.preview-drag-handle { position:absolute; inset:auto 8px 6px; width:fit-content; max-width:80%; color:white; background:transparent; text-shadow:0 1px 3px #000; cursor:move; font-size:12px; }
.video-dialog-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 12px 16px;
  background: #f8f9fa;
  border-bottom: 1px solid #e9ecef;
  cursor: move;
}

.video-dialog-title {
  font-size: 14px;
  font-weight: 600;
  color: #333;
}

.dialog-controls {
  display: flex;
  gap: 8px;
}

.dialog-control-btn {
  width: 24px;
  height: 24px;
  background: none;
  border: none;
  cursor: pointer;
  border-radius: 4px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #666;
  transition: all 0.2s;
}

.dialog-control-btn:hover {
  background: #e9ecef;
  color: #333;
}

.close-btn:hover {
  background: #ff4d4f;
  color: white;
}

.video-dialog-content {
  width: min(860px, calc(100vw - 32px), calc((100dvh - 136px) * var(--video-aspect, 1.777778)));
  height: auto;
}

.video-player {
  width: 100%;
  height: auto;
}

.video-placeholder-player {
  width: 100%;
  height: auto;
  position: relative;
  background: #000;
  display: block;
}

.video-dialog-content :deep(.square-device-player) { height: auto; }
.video-dialog-content :deep(.vls-device-player),
.video-dialog-content :deep(.rtsp-device-player),
.video-dialog-content :deep(.square-protocol-player),
.video-dialog-content > .video-player > .video-placeholder-player > .oplayer-container {
  height: auto;
  min-height: 0;
  aspect-ratio: var(--video-aspect, 1.777778);
  flex: none;
}
.video-dialog-content :deep(video) { width: 100%; height: 100%; max-height: none; object-fit: contain; }
.video-dialog-content :deep(.camera-rtc-player) { min-height: 0; }

.oplayer-container {
  width: 100%;
  height: 100%;
  position: relative;
  background: #000;
  overflow: hidden;
}

.webrtc-iframe-container,
.rtsp-player-container,
.camera-rtc-container {
  width: 100%;
  height: 100%;
  position: relative;
}

.webrtc-video {
  width: 100%;
  height: 100%;
  background: #000;
  object-fit: contain;
  border-radius: 6px;
}

.camera-rtc-player {
  width: 100%;
  height: 100%;
}

.webrtc-iframe-container iframe {
  width: 100%;
  height: 100%;
  border: none;
}

.webrtc-info {
  position: absolute;
  bottom: 8px;
  left: 8px;
  background: rgba(0, 0, 0, 0.7);
  color: white;
  padding: 4px 8px;
  border-radius: 4px;
  font-size: 12px;
}

.video-placeholder {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: #1a1a1a;
  color: white;
}

.placeholder-content {
  text-align: center;
}

.placeholder-icon {
  font-size: 48px;
  margin-bottom: 16px;
}

.placeholder-text {
  font-size: 18px;
  font-weight: 600;
  margin-bottom: 16px;
}

.placeholder-details {
  margin-bottom: 24px;
  color: #ccc;
}

.placeholder-actions {
  display: flex;
  gap: 12px;
  justify-content: center;
}

.action-btn {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 16px;
  border: none;
  border-radius: 6px;
  cursor: pointer;
  font-size: 14px;
  transition: all 0.2s;
}

.action-btn.primary {
  background: #1A53FF;
  color: white;
}

.action-btn.primary:hover {
  background: #3d70ff;
}

.action-btn.secondary {
  background: #6c757d;
  color: white;
}

.action-btn.secondary:hover {
  background: #5a6268;
}

/* Set dialog */
.settings-content {
  padding: 16px;
}

.setting-group {
  margin-bottom: 24px;
}

.setting-group h4 {
  margin: 0 0 12px 0;
  font-size: 16px;
  font-weight: 600;
  color: #333;
}

.setting-items {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.setting-actions {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
  margin-top: 24px;
}

/*  */
.map-area.dark-mode .video-layout-controls {
  background: rgba(40, 44, 52, 0.95);
  border-bottom: 1px solid rgba(100, 149, 237, 0.3);
  backdrop-filter: blur(8px);
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.3);
}

.map-area.dark-mode .layout-btn {
  background: rgba(40, 44, 52, 0.95);
  border-color: rgba(100, 149, 237, 0.3);
  color: #ffffff;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.3);
}

.map-area.dark-mode .layout-btn:hover {
  border-color: #1A53FF;
  background: rgba(26, 83, 255, 0.2);
  box-shadow: 0 2px 12px rgba(26, 83, 255, 0.4);
}

.map-area.dark-mode .layout-btn.active {
  border-color: #1A53FF;
  background: #1A53FF;
  box-shadow: 0 2px 12px rgba(26, 83, 255, 0.6);
}

.map-area.dark-mode .extended-layout-btn {
  background: rgba(40, 44, 52, 0.95) !important;
  border-color: rgba(100, 149, 237, 0.3) !important;
  color: #ffffff !important;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.3) !important;
}

.map-area.dark-mode .extended-layout-btn:hover {
  border-color: #1A53FF !important;
  background: rgba(26, 83, 255, 0.2) !important;
  box-shadow: 0 2px 12px rgba(26, 83, 255, 0.4) !important;
}

.map-area.dark-mode .extended-layout-btn.active {
  background: #1A53FF !important;
  border-color: #1A53FF !important;
}



















.map-area.dark-mode .stats-label {
  color: #ffffff;
  font-weight: 500;
}

.map-area.dark-mode .stats-value.online {
  background: rgba(40, 44, 52, 0.8);
  border: 1px solid rgba(26, 83, 255, 0.4);
  color: #7db8ff;
  box-shadow: 0 2px 8px rgba(26, 83, 255, 0.2);
}

.map-area.dark-mode .stats-value.offline {
  background: rgba(40, 44, 52, 0.8);
  border: 1px solid rgba(245, 108, 108, 0.4);
  color: #f78989;
  box-shadow: 0 2px 8px rgba(245, 108, 108, 0.2);
}

.map-area.dark-mode .stats-value.total {
  background: rgba(40, 44, 52, 0.8);
  border: 1px solid rgba(100, 149, 237, 0.3);
  color: #ffffff;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.3);
}

.map-area.dark-mode .map-control-btn,
.map-area.dark-mode .zoom-btn {
  background: rgba(40, 44, 52, 0.95);
  border-color: rgba(100, 149, 237, 0.3);
  color: #ffffff;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.3);
}

.map-area.dark-mode .map-control-btn:hover,
.map-area.dark-mode .zoom-btn:hover {
  border-color: #1A53FF;
  color: #1A53FF;
  background: rgba(26, 83, 255, 0.2);
  box-shadow: 0 2px 12px rgba(26, 83, 255, 0.4);
}

/* main button */
.map-area.dark-mode .theme-toggle {
  background: rgba(40, 44, 52, 0.95);
  border-color: rgba(100, 149, 237, 0.3);
  color: #ffd700;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.3);
}

.map-area.dark-mode .theme-toggle:hover {
  border-color: #ffd700;
  color: #ffd700;
  background: rgba(255, 215, 0, 0.1);
  box-shadow: 0 2px 12px rgba(255, 215, 0, 0.3);
}

/* control */
.map-area.dark-mode .map-controls {
  background: rgba(40, 44, 52, 0.1);
  border-radius: 8px;
  padding: 4px;
  backdrop-filter: blur(4px);
}

.map-area.dark-mode .zoom-controls {
  background: rgba(40, 44, 52, 0.1);
  border-radius: 8px;
  padding: 4px;
  backdrop-filter: blur(4px);
}

.map-area.dark-mode .device-stats {
  background: rgba(40, 44, 52, 0.95);
  border-color: rgba(100, 149, 237, 0.3);
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.3);
  backdrop-filter: blur(8px);
}

/*  */
@media (max-width: 768px) {
  .video-layout-controls {
    position: static;
    transform: none;
    margin: 20px;
    flex-wrap: wrap;
    min-width: auto;
  }

  .device-list-panel {
    position: static;
    width: 100%;
    height: 300px;
    margin: 20px;
  }

  .layout-buttons {
    flex-wrap: wrap;
  }

  .device-stats {
    flex-wrap: wrap;
  }
}

.custom-layout-fields {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto minmax(0, 1fr);
  align-items: end;
  gap: 12px;
}

.custom-layout-field {
  display: grid;
  gap: 8px;
}

.custom-layout-field label {
  color: var(--el-text-color-primary);
  font-weight: 500;
}

.custom-layout-field :deep(.el-input__wrapper:has(input[aria-invalid='true'])) {
  box-shadow: 0 0 0 1px var(--el-color-danger) inset;
}

.custom-layout-multiply {
  display: grid;
  place-items: center;
  height: var(--el-component-size-large, 40px);
  color: var(--el-text-color-secondary);
}

.custom-layout-status {
  margin: 12px 0 0;
  color: var(--el-text-color-secondary);
  font-size: 13px;
}

.custom-layout-status.is-error {
  color: var(--el-color-danger-dark-2);
}

.extended-layout-overlay {
  position: fixed;
  top: 0;
  left: 0;
  width: 100vw;
  height: 100vh;
  background: transparent;
  pointer-events: none;
  z-index: 4000;
}

.extended-layout-dialog {
  position: fixed;
  width: 392px;
  max-width: calc(100vw - 24px);
  background: #ffffff;
  border-radius: 8px;
  box-shadow: 0 0 10px rgba(0, 0, 0, 0.06);
  pointer-events: auto;
  z-index: 4001;
}

.extended-layout-content {
  padding: 16px;
  display: flex;
  flex-wrap: wrap;
  align-content: flex-start;
  row-gap: 12px;
  max-height: min(70vh, 560px);
  overflow-y: auto;
}

.extended-layout-option {
  display: flex;
  align-items: center;
  gap: 8px;
  width: 180px;
  flex: none;
  box-sizing: border-box;
  padding: 0 4px;
  border: 0;
  border-radius: 4px;
  background: transparent;
  cursor: pointer;
  transition: background 0.2s ease;
  color: #333;
}

.extended-layout-option:hover {
  background: rgba(26, 83, 255, 0.08);
}

.extended-layout-option.active .layout-option-text {
  color: #1A53FF;
}

.extended-layout-option.active .layout-option-icon {
  color: #1A53FF;
}

.layout-option-icon {
  position: relative;
  display: block;
  width: 24px;
  height: 24px;
  flex: none;
  color: #718096;
}

.layout-icon-cell {
  position: absolute;
  box-sizing: border-box;
  background: currentColor;
  border-radius: 0.5px;
}

.layout-option-icon.icon-custom {
  border: 1px dashed currentColor;
  border-radius: 2px;
}

.layout-option-icon.icon-custom::after {
  content: '';
  position: absolute;
  left: 2px;
  top: 2px;
  width: 9px;
  height: 9px;
  background: currentColor;
  border-radius: 1px;
}

.layout-option-text {
  font-size: 14px;
  line-height: 22px;
  font-family: 'Microsoft YaHei', sans-serif;
  color: #333333;
  white-space: nowrap;
}

/* dialog */
.map-area.dark-mode .extended-layout-dialog {
  background: rgba(40, 44, 52, 0.95) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.5) !important;
  backdrop-filter: blur(8px) !important;
}

.map-area.dark-mode .extended-layout-option {
  color: #ffffff !important;
}

.map-area.dark-mode .extended-layout-option:hover {
  background: rgba(100, 149, 237, 0.2) !important;
}

.map-area.dark-mode .extended-layout-option.active .layout-option-text,
.map-area.dark-mode .extended-layout-option.active .layout-option-icon {
  color: #7db8ff !important;
}

.map-area.dark-mode .layout-option-icon {
  color: #a0aec0 !important;
}

.map-area.dark-mode .layout-option-text {
  color: #ffffff !important;
}

/* full - all component can correct main */
.map-area.dark-mode .layout-button-group {
  background: rgba(40, 44, 52, 0.95) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.3) !important;
  backdrop-filter: blur(8px) !important;
}

.map-area.dark-mode .device-stats {
  background: rgba(40, 44, 52, 0.95) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  color: #e8f4fd !important;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.3) !important;
  backdrop-filter: blur(8px) !important;
}

.map-area.dark-mode .device-list-panel {
  background: rgba(40, 44, 52, 0.95) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  box-shadow: 0 8px 32px rgba(0, 0, 0, 0.3) !important;
  backdrop-filter: blur(8px) !important;
}

/* device */
.map-area.dark-mode .device-list-panel {
  background: rgba(40, 44, 52, 0.95) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.3) !important;
  backdrop-filter: blur(8px) !important;
}

.map-area.dark-mode .device-list-panel .device-list-header {
  background: rgba(30, 34, 42, 0.95) !important;
  border-bottom: 1px solid rgba(100, 149, 237, 0.3) !important;
}

.map-area.dark-mode .device-list-panel .device-list-title {
  color: #ffffff !important;
}

.map-area.dark-mode .device-list-panel .device-action-btn {
  background: rgba(40, 44, 52, 0.8) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  color: #ffffff !important;
}

.map-area.dark-mode .device-list-panel .device-action-btn:hover {
  background: rgba(26, 83, 255, 0.2) !important;
  border-color: #1A53FF !important;
}

.map-area.dark-mode .device-list-panel .device-action-btn.active {
  background: #1A53FF !important;
  border-color: #1A53FF !important;
}

.map-area.dark-mode .device-list-panel .selected-display-items {
  background: rgba(30, 34, 42, 0.8) !important;
  border: 1px solid rgba(100, 149, 237, 0.2) !important;
}

.map-area.dark-mode .device-list-panel .display-item-tag {
  background: rgba(40, 44, 52, 0.8) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  color: #ffffff !important;
}

.map-area.dark-mode .device-list-panel .device-search-input {
  background: rgba(40, 44, 52, 0.8) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  color: #ffffff !important;
}

.map-area.dark-mode .device-list-panel .device-search-input::placeholder {
  color: #a0a0a0 !important;
}

.map-area.dark-mode .device-list-panel .device-item {
  background: rgba(40, 44, 52, 0.5) !important;
  border: 1px solid rgba(100, 149, 237, 0.2) !important;
  color: #ffffff !important;
}

.map-area.dark-mode .device-list-panel .device-item:hover {
  background: rgba(26, 83, 255, 0.1) !important;
  border-color: rgba(100, 149, 237, 0.4) !important;
}

/* device and */
.map-area.dark-mode .device-list-panel .device-type-tag {
  background: rgba(26, 83, 255, 0.2) !important;
  color: #7db8ff !important;
  border: 1px solid rgba(26, 83, 255, 0.4) !important;
}

.map-area.dark-mode .device-list-panel .device-status.status-online {
  color: #7db8ff !important;
}

.map-area.dark-mode .device-list-panel .device-status.status-offline {
  color: #f78989 !important;
}

.map-area.dark-mode .device-list-panel .total-count {
  background: rgba(30, 34, 42, 0.8) !important;
  border-bottom: 1px solid rgba(100, 149, 237, 0.3) !important;
}

.map-area.dark-mode .device-list-panel .count-label {
  color: #a0a0a0 !important;
}

.map-area.dark-mode .device-list-panel .count-number {
  color: #7db8ff !important;
}

.map-area.dark-mode .device-list-panel .location-title {
  color: #ffffff !important;
}

.map-area.dark-mode .device-list-panel .device-name {
  color: #ffffff !important;
}

.map-area.dark-mode .device-list-panel .device-ip {
  color: #a0a0a0 !important;
}

.map-area.dark-mode .device-list-panel .device-location {
  color: #a0a0a0 !important;
}

/* device */
.map-area.dark-mode .device-list-panel .el-checkbox__input.is-checked .el-checkbox__inner {
  background-color: #1A53FF !important;
  border-color: #1A53FF !important;
}

.map-area.dark-mode .device-list-panel .el-checkbox__inner {
  background-color: rgba(40, 44, 52, 0.8) !important;
  border-color: rgba(100, 149, 237, 0.3) !important;
}

.map-area.dark-mode .device-list-panel .el-checkbox__label {
  color: #ffffff !important;
}
</style>

<!-- full - -->
<style>
.map-area.dark-mode .layout-button-group {
  background: rgba(40, 44, 52, 0.95) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.3) !important;
  backdrop-filter: blur(8px) !important;
}

.map-area.dark-mode .device-stats {
  background: rgba(40, 44, 52, 0.95) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  color: #e8f4fd !important;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.3) !important;
  backdrop-filter: blur(8px) !important;
}

.map-area.dark-mode .device-list-panel {
  background: rgba(40, 44, 52, 0.95) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  box-shadow: 0 8px 32px rgba(0, 0, 0, 0.3) !important;
  backdrop-filter: blur(8px) !important;
}

.map-area.dark-mode .device-list-header {
  background: rgba(30, 34, 42, 0.95) !important;
  border-bottom: 1px solid rgba(100, 149, 237, 0.3) !important;
}

.map-area.dark-mode .device-list-title {
  color: #ffffff !important;
}

.map-area.dark-mode .device-list-content {
  background: rgba(40, 44, 52, 0.95) !important;
}

.map-area.dark-mode .device-list-items {
  background: rgba(40, 44, 52, 0.95) !important;
}

.map-area.dark-mode .selected-display-items {
  background: rgba(30, 34, 42, 0.8) !important;
  border-bottom: 1px solid rgba(100, 149, 237, 0.3) !important;
}

.map-area.dark-mode .display-item-tag {
  background: rgba(40, 44, 52, 0.8) !important;
  border: none !important;
  color: #ffffff !important;
}

.map-area.dark-mode .device-search-container {
  background: rgba(30, 34, 42, 0.8) !important;
  border-bottom: 1px solid rgba(100, 149, 237, 0.3) !important;
}

.map-area.dark-mode .device-search-input {
  background: rgba(40, 44, 52, 0.8) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  color: #ffffff !important;
}

.map-area.dark-mode .device-search-input::placeholder {
  color: #a0a0a0 !important;
}

.map-area.dark-mode .device-item {
  background: rgba(50, 54, 62, 0.6) !important;
  border-bottom: 1px solid rgba(100, 149, 237, 0.2) !important;
  color: #ffffff !important;
}

.map-area.dark-mode .device-item:hover {
  background: rgba(26, 83, 255, 0.1) !important;
}

.map-area.dark-mode .device-name {
  color: #ffffff !important;
}

/*  */
body.dark-mode .device-name,
.dark-mode .device-name,
.map-area.dark-mode .device-item .device-name,
.map-area.dark-mode .device-list-panel .device-item .device-name {
  color: #ffffff !important;
  font-weight: 500 !important;
}

body.dark-mode .device-details,
.dark-mode .device-details,
.map-area.dark-mode .device-item .device-details,
.map-area.dark-mode .device-list-panel .device-item .device-details {
  color: #a0a0a0 !important;
}

body.dark-mode .device-ip,
.dark-mode .device-ip,
.map-area.dark-mode .device-item .device-ip,
.map-area.dark-mode .device-list-panel .device-item .device-ip {
  color: #a0a0a0 !important;
}

.map-area.dark-mode .device-action-btn {
  background: rgba(40, 44, 52, 0.8) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  color: #ffffff !important;
}

.map-area.dark-mode .device-action-btn:hover {
  background: rgba(26, 83, 255, 0.2) !important;
  border-color: #1A53FF !important;
}

.map-area.dark-mode .device-action-btn.active {
  background: #1A53FF !important;
  border-color: #1A53FF !important;
}

.map-area.dark-mode .device-type-tag {
  background: rgba(26, 83, 255, 0.2) !important;
  color: #7db8ff !important;
  border: 1px solid rgba(26, 83, 255, 0.4) !important;
}

/* data - */
.selected-display-items .display-item-tag {
  background: transparent !important;
  border: none !important;
  padding: 0 !important;
}

.map-area.dark-mode .selected-display-items .display-item-tag {
  background: transparent !important;
  border: none !important;
  color: #ffffff !important;
  padding: 0 !important;
}

.map-area.dark-mode .device-status.online {
  color: #7db8ff !important;
}

.map-area.dark-mode .device-status.offline {
  color: #f78989 !important;
}

.map-area.dark-mode .device-ip {
  color: #a0a0a0 !important;
}

.map-area.dark-mode .device-location {
  color: #a0a0a0 !important;
}

.map-area.dark-mode .device-details {
  color: #a0a0a0 !important;
}

.map-area.dark-mode .tag-label {
  color: #ffffff !important;
}

.map-area.dark-mode .tag-stats-btn {
  color: #a0a0a0 !important;
}

.map-area.dark-mode .tag-stats-btn:hover {
  background: rgba(100, 149, 237, 0.1) !important;
  color: #7db8ff !important;
}

/* dialog - full */
.map-area.dark-mode :deep(.device-stats-popover) {
  background: rgba(40, 44, 52, 0.95) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.3) !important;
  color: #e8f4fd !important;
}

.map-area.dark-mode :deep(.device-stats-popover .device-stats-content) {
  color: #e8f4fd !important;
}

.map-area.dark-mode :deep(.device-stats-popover .device-stats-expanded) {
  background: transparent !important;
  color: #e8f4fd !important;
}

.map-area.dark-mode :deep(.device-stats-popover .stats-header) {
  color: #e8f4fd !important;
}

.map-area.dark-mode :deep(.device-stats-popover .device-icon) {
  color: #7db8ff !important;
}

.map-area.dark-mode :deep(.device-stats-popover .device-type-title) {
  color: #e8f4fd !important;
}

.map-area.dark-mode :deep(.device-stats-popover .total-count) {
  background: rgba(30, 34, 42, 0.6) !important;
  border-bottom: 1px solid rgba(100, 149, 237, 0.3) !important;
}

.map-area.dark-mode :deep(.device-stats-popover .count-label) {
  color: #b0c4de !important;
}

.map-area.dark-mode :deep(.device-stats-popover .count-number) {
  color: #7db8ff !important;
}

.map-area.dark-mode :deep(.device-stats-popover .location-title) {
  color: #e8f4fd !important;
}

.map-area.dark-mode :deep(.device-stats-popover .status-checkbox) {
  color: #e8f4fd !important;
}

.map-area.dark-mode :deep(.device-stats-popover .el-checkbox__label) {
  color: #e8f4fd !important;
}

.map-area.dark-mode :deep(.device-stats-popover .el-checkbox__inner) {
  background-color: rgba(30, 34, 42, 0.8) !important;
  border-color: rgba(100, 149, 237, 0.5) !important;
}

.map-area.dark-mode :deep(.device-stats-popover .el-checkbox__input.is-checked .el-checkbox__inner) {
  background-color: #7db8ff !important;
  border-color: #7db8ff !important;
}

.map-area.dark-mode :deep(.device-stats-popover .el-checkbox__input.is-checked .el-checkbox__inner::after) {
  border-color: rgba(30, 34, 42, 0.95) !important;
}

/* full dialog - Element Plus */
body :deep(.el-popper.device-stats-popover) {
  background: rgba(40, 44, 52, 0.95) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.3) !important;
  color: #e8f4fd !important;
}

/* page dialog */
.dark-mode ~ * .el-popper.device-stats-popover,
html.dark-mode .el-popper.device-stats-popover,
body.dark-mode .el-popper.device-stats-popover,
body.dark-mode .el-popper[data-popper-placement],
body.dark-mode .device-stats-popover {
  background: rgba(40, 44, 52, 0.95) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.3) !important;
  color: #e8f4fd !important;
}

/* dialog */
body.dark-mode .device-stats-popover * {
  color: #e8f4fd !important;
}

body.dark-mode .device-stats-popover .device-type-title {
  color: #e8f4fd !important;
}

body.dark-mode .device-stats-popover .device-icon {
  color: #7db8ff !important;
}

body.dark-mode .device-stats-popover .total-count {
  background: rgba(30, 34, 42, 0.6) !important;
  border-bottom: 1px solid rgba(100, 149, 237, 0.3) !important;
}

body.dark-mode .device-stats-popover .count-label {
  color: #b0c4de !important;
}

body.dark-mode .device-stats-popover .count-number {
  color: #7db8ff !important;
}

body.dark-mode .device-stats-popover .location-title {
  color: #e8f4fd !important;
}

body.dark-mode .device-stats-popover .el-checkbox__label {
  color: #e8f4fd !important;
}

body.dark-mode .device-stats-popover .el-checkbox__inner {
  background-color: rgba(30, 34, 42, 0.8) !important;
  border-color: rgba(100, 149, 237, 0.5) !important;
}

body.dark-mode .device-stats-popover .el-checkbox__input.is-checked .el-checkbox__inner {
  background-color: #7db8ff !important;
  border-color: #7db8ff !important;
}

/* all - in dialog */
body.dark-mode .device-stats-popover div:not(.leaflet-container):not(.leaflet-map-pane):not([class*="leaflet"]) {
  background-color: rgba(40, 44, 52, 0.95) !important;
}

body.dark-mode .device-stats-popover .total-count {
  background-color: rgba(30, 34, 42, 0.6) !important;
}

body.dark-mode .device-stats-popover .el-checkbox__inner {
  background-color: rgba(30, 34, 42, 0.8) !important;
}

body.dark-mode .device-stats-popover .el-checkbox__input.is-checked .el-checkbox__inner {
  background-color: #7db8ff !important;
}

/* Element Plus dialog - */
body.dark-mode .el-popper.device-stats-popover,
body.dark-mode .el-popover.device-stats-popover {
  background: rgba(40, 44, 52, 0.95) !important;
  background-color: rgba(40, 44, 52, 0.95) !important;
  border: none !important;
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.3) !important;
  color: #e8f4fd !important;
}

body.dark-mode .el-popper.device-stats-popover *,
body.dark-mode .el-popover.device-stats-popover * {
  background: rgba(40, 44, 52, 0.95) !important;
  background-color: rgba(40, 44, 52, 0.95) !important;
  color: #e8f4fd !important;
}

body.dark-mode .el-popper .el-popper__arrow::before {
  background: rgba(40, 44, 52, 0.95) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
}

/* dialog */
body.dark-mode .device-stats-popover .device-stats-content,
body.dark-mode .el-popper .device-stats-content,
body.dark-mode .el-popover .device-stats-content {
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  border-radius: 8px !important;
  padding: 12px !important;
}

/* element */
body.dark-mode .el-popper.device-stats-popover .total-count,
body.dark-mode .el-popover.device-stats-popover .total-count {
  background: rgba(30, 34, 42, 0.6) !important;
  background-color: rgba(30, 34, 42, 0.6) !important;
  border: 1px solid rgba(100, 149, 237, 0.2) !important;
  border-radius: 6px !important;
}

body.dark-mode .el-popper.device-stats-popover .el-checkbox__inner,
body.dark-mode .el-popover.device-stats-popover .el-checkbox__inner {
  background: rgba(30, 34, 42, 0.8) !important;
  background-color: rgba(30, 34, 42, 0.8) !important;
  border-color: rgba(100, 149, 237, 0.5) !important;
}

body.dark-mode .el-popper.device-stats-popover .el-checkbox__input.is-checked .el-checkbox__inner,
body.dark-mode .el-popover.device-stats-popover .el-checkbox__input.is-checked .el-checkbox__inner {
  background: #7db8ff !important;
  background-color: #7db8ff !important;
  border-color: #7db8ff !important;
}

/* dialog - , */
.el-popper.device-stats-popover,
.el-popover.device-stats-popover {
  border: none !important;
}

/* dialog */
.device-stats-popover .device-stats-content,
.el-popper.device-stats-popover .device-stats-content,
.el-popover.device-stats-popover .device-stats-content {
  border: 1px solid #e4e7ed !important;
  border-radius: 8px !important;
  padding: 12px !important;
}

.device-stats-popover .total-count,
.el-popper.device-stats-popover .total-count,
.el-popover.device-stats-popover .total-count {
  border: 1px solid #f0f0f0 !important;
  border-radius: 6px !important;
}

.map-area.dark-mode .display-items-title {
  color: #ffffff !important;
}

.map-area.dark-mode .count-label {
  color: #a0a0a0 !important;
}

.map-area.dark-mode .count-number {
  color: #7db8ff !important;
}

.map-area.dark-mode .location-title {
  color: #ffffff !important;
}

.map-area.dark-mode .tree-device-name {
  color: #ffffff !important;
}

.map-area.dark-mode .tree-device-details {
  color: #a0a0a0 !important;
}

.map-area.dark-mode .tree-group-label {
  color: #ffffff !important;
}

/*  */
.map-area.dark-mode .device-list-panel .tree-device-name {
  color: #ffffff !important;
}

/* full dialog */
.map-area.dark-mode .extended-layout-dialog {
  background: rgba(40, 44, 52, 0.95) !important;
  border: 1px solid rgba(100, 149, 237, 0.3) !important;
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.5) !important;
  backdrop-filter: blur(8px) !important;
}

.map-area.dark-mode .extended-layout-option {
  color: #ffffff !important;
}

.map-area.dark-mode .extended-layout-option:hover {
  background: rgba(100, 149, 237, 0.2) !important;
}

.map-area.dark-mode .layout-option-text {
  color: #ffffff !important;
}

.map-area.dark-mode .device-list-panel .tree-device-details {
  color: #a0a0a0 !important;
}

.map-area.dark-mode .device-list-panel .tree-group-label {
  color: #ffffff !important;
}

/*  */
body.dark-mode .tree-device-name,
.dark-mode .tree-device-name,
.map-area.dark-mode .tree-device-item .tree-device-name,
.map-area.dark-mode .device-list-panel .tree-device-item .tree-device-name {
  color: #ffffff !important;
  font-weight: 500 !important;
}

body.dark-mode .tree-device-details,
.dark-mode .tree-device-details,
.map-area.dark-mode .tree-device-item .tree-device-details,
.map-area.dark-mode .device-list-panel .tree-device-item .tree-device-details {
  color: #a0a0a0 !important;
}

body.dark-mode .tree-group-label,
.dark-mode .tree-group-label,
.map-area.dark-mode .tree-group .tree-group-label,
.map-area.dark-mode .device-list-panel .tree-group .tree-group-label {
  color: #ffffff !important;
  font-weight: 600 !important;
}

.map-area.dark-mode .tree-group-count {
  color: #a0a0a0 !important;
}

.map-area.dark-mode .stat-label {
  color: #a0a0a0 !important;
}

.map-area.dark-mode .stat-value {
  color: #ffffff !important;
}

/* dialog full */
.video-dialog.fullscreen-active,
.layout-dialog.fullscreen-active {
  width: 100vw !important;
  height: 100vh !important;
  max-width: 100vw !important;
  max-height: 100vh !important;
  top: 0 !important;
  left: 0 !important;
  right: 0 !important;
  bottom: 0 !important;
  margin: 0 !important;
  border-radius: 0 !important;
  background: #000 !important;
  z-index: 9999 !important;
  position: fixed !important;
}

/* full */
.video-dialog.fullscreen-active .video-dialog-content,
.layout-dialog.fullscreen-active .layout-dialog-content {
  width: 100% !important;
  height: 100% !important;
  padding: 0 !important;
  background: #000 !important;
}

/* full */
.video-dialog.fullscreen-active .video-dialog-header,
.layout-dialog.fullscreen-active .layout-dialog-header {
  position: absolute !important;
  top: 0 !important;
  left: 0 !important;
  right: 0 !important;
  z-index: 10 !important;
  background: rgba(0, 0, 0, 0.8) !important;
  backdrop-filter: blur(10px) !important;
  border-bottom: none !important;
}

/* full main */
.video-dialog.fullscreen-active .video-dialog-body,
.layout-dialog.fullscreen-active .layout-dialog-body {
  width: 100% !important;
  height: 100% !important;
  padding: 0 !important;
  background: #000 !important;
  display: flex !important;
  flex-direction: column !important;
}

/* full */
.video-dialog.fullscreen-active .video-dialog-content,
.layout-dialog.fullscreen-active .layout-dialog-content {
  width: 100% !important;
  height: 100% !important;
  padding: 0 !important;
  background: #000 !important;
  display: flex !important;
  flex-direction: column !important;
}

/* full main need to */
.video-dialog.fullscreen-active .dialog-main-content,
.layout-dialog.fullscreen-active .dialog-main-content {
  width: 100% !important;
  height: 100% !important;
  display: flex !important;
  flex-direction: row !important;
  background: #000 !important;
}

/* full */
.video-dialog.fullscreen-active .video-player-section,
.layout-dialog.fullscreen-active .video-player-section {
  flex: 1 !important;
  width: 100% !important;
  height: 100% !important;
  display: flex !important;
  flex-direction: column !important;
  background: #000 !important;
}

/* full */
.video-dialog.fullscreen-active .video-area,
.layout-dialog.fullscreen-active .video-area {
  flex: 1 !important;
  width: 100% !important;
  height: 100% !important;
  display: flex !important;
  flex-direction: column !important;
  background: #000 !important;
}

/* full */
.video-dialog.fullscreen-active .video-grid,
.layout-dialog.fullscreen-active .video-grid {
  width: 100% !important;
  height: 100% !important;
  gap: 2px !important;
  padding: 0 !important;
  flex: 1 !important;
}

/* full */
.video-dialog.fullscreen-active .video-window,
.layout-dialog.fullscreen-active .video-window {
  border: 1px solid rgba(255, 255, 255, 0.2) !important;
  background: #000 !important;
}

/* full */
.video-dialog.fullscreen-active .video-player-container,
.layout-dialog.fullscreen-active .video-player-container {
  width: 100% !important;
  height: 100% !important;
}

/* full */
.video-dialog.fullscreen-active .video-content,
.layout-dialog.fullscreen-active .video-content {
  width: 100% !important;
  height: 100% !important;
}

/* full iframe */
.video-dialog.fullscreen-active .stream-iframe,
.layout-dialog.fullscreen-active .stream-iframe {
  width: 100% !important;
  height: 100% !important;
  object-fit: cover !important;
}

/* full HLS */
.video-dialog.fullscreen-active .hls-video,
.layout-dialog.fullscreen-active .hls-video {
  width: 100% !important;
  height: 100% !important;
  object-fit: cover !important;
}

/* full HTTP and YouTube */
.video-dialog.fullscreen-active .http-stream-player,
.video-dialog.fullscreen-active .youtube-stream-player,
.video-dialog.fullscreen-active .hls-stream-player,
.layout-dialog.fullscreen-active .http-stream-player,
.layout-dialog.fullscreen-active .youtube-stream-player,
.layout-dialog.fullscreen-active .hls-stream-player {
  width: 100% !important;
  height: 100% !important;
}

/* full RTSP info */
.video-dialog.fullscreen-active .rtsp-stream-info,
.layout-dialog.fullscreen-active .rtsp-stream-info {
  width: 100% !important;
  height: 100% !important;
}

/* full PTZ - */
.video-dialog.fullscreen-active .ptz-panel,
.layout-dialog.fullscreen-active .ptz-panel,
.video-dialog.fullscreen-active .ptz-control-section,
.layout-dialog.fullscreen-active .ptz-control-section {
  display: none !important;
}

/* full null / empty */
.video-dialog.fullscreen-active .video-placeholder,
.layout-dialog.fullscreen-active .video-placeholder {
  background: #1a1a1a !important;
  border: 1px solid rgba(255, 255, 255, 0.2) !important;
  color: rgba(255, 255, 255, 0.6) !important;
}
</style>

<style scoped src="./video-square-design.css"></style>
