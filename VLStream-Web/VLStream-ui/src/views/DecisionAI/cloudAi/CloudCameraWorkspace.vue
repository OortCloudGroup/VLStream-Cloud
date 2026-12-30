<template>
  <section class="camera-workspace">
    <header class="workspace-head">
      <div class="workspace-identity">
        <el-button text :icon="ArrowLeft" class="back-btn" @click="emit('back')">{{ $tp('返回摄像机') }}</el-button>
        <span class="head-divider" aria-hidden="true"></span>
        <div class="identity-main">
          <h2 class="camera-name" :data-i18n-ignore="!camera.unavailable" :title="cameraTitle">{{ cameraTitle }}</h2>
          <el-tag size="small" effect="plain">{{ $tp(protocols[camera.protocol] || camera.protocol) }}</el-tag>
          <el-tag size="small" :type="camera.state === 'ONLINE' ? 'success' : camera.unavailable ? 'warning' : 'info'">
            {{ $tp(cameraStatus(camera)) }}
          </el-tag>
          <span v-if="cameraSubId" class="camera-id" data-i18n-ignore :title="cameraSubId">{{ cameraSubId }}</span>
        </div>
      </div>

      <div class="workspace-actions">
        <el-button type="primary" :icon="Plus" :disabled="!canCreate" @click="emit('create-flow')">{{ $tp('新建检测流程') }}</el-button>
        <el-button :icon="Microphone" :disabled="!canCreate" @click="openAudioCreate">{{ $tp('添加音频监听') }}</el-button>
        <el-dropdown trigger="click" placement="bottom-end">
          <el-button>{{ $tp('更多') }}<el-icon class="el-icon--right"><ArrowDown /></el-icon></el-button>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item :icon="Refresh" @click="refreshAll">{{ $tp('刷新') }}</el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </header>

    <el-alert
      v-if="!canCreate"
      type="info"
      :closable="false"
      show-icon
      class="offline-notice"
      :title="$tp('当前摄像机暂不可取流，可管理存量规则，暂不可新建。')"
    />

    <div class="workspace-sections">
      <!-- Section 1: Detection Flows -->
      <section class="workspace-panel">
        <div class="section-head">
          <div class="section-title-group">
            <h3>{{ $tp('检测流程') }}</h3>
            <span class="section-count">{{ flows.length }}</span>
            <span v-if="flowRunningCount > 0" class="section-running">
              <span class="section-running-dot" aria-hidden="true"></span>
              {{ $tp('检测中') }} {{ flowRunningCount }}
            </span>
          </div>
        </div>

        <el-alert v-if="flowError" type="error" :title="flowError" :closable="false" show-icon class="section-alert">
          <el-button link type="primary" @click="loadFlows()">{{ $tp('重试') }}</el-button>
        </el-alert>

        <div v-if="!flows.length && !flowLoading && !flowError" class="compact-empty">
          <span>{{ $tp('暂无检测流程') }}</span>
        </div>

        <el-table v-else v-loading="flowLoading" :data="flows" row-key="id" stripe class="compact-table">
          <el-table-column :label="$tp('流程名称')" min-width="155">
            <template #default="{ row }">
              <strong class="row-title" data-i18n-ignore>{{ row.name || '—' }}</strong>
              <small class="row-meta">
                {{ $tp('{count} 个节点', { count: (row.steps || []).length }) }}
                <span v-if="row.steps?.[0]?.lineCrossing?.ax != null"> · {{ $tp('双向过线') }}</span>
                <span v-if="row.steps?.[0]?.lineCrossing?.zones?.length">
                  · {{ $tp('{count} 个区域', { count: row.steps[0].lineCrossing.zones.length }) }}
                </span>
              </small>
              <small v-if="hasJevStep(row.steps)" class="row-meta row-meta--jev">
                {{ $tp('含 Jev · 每次发送当前画面和前序结果') }}
              </small>
            </template>
          </el-table-column>

          <el-table-column :label="$tp('流程节点')" min-width="340">
            <template #default="{ row }">
              <el-popover v-if="row.steps?.length" placement="bottom-start" :width="468" trigger="click">
                <template #reference>
                  <div class="flow-chain is-clickable" :title="$tp('点击查看全部节点配置')">
                    <template v-for="(step, idx) in visibleSteps(row.steps)" :key="idx">
                      <span
                        v-if="idx > 0"
                        class="chain-edge"
                        :class="{ 'is-always': step.when === 'ALWAYS' }"
                        :title="$tp(row.steps[idx - 1]?.lineCrossing ? '规则触发后继续' : step.when === 'ALWAYS' ? '始终继续' : '命中后继续')"
                      >
                        <span v-if="row.steps[idx - 1]?.lineCrossing" class="edge-label">{{ $tp('触发') }}</span>
                        <span v-else-if="step.when === 'ALWAYS'" class="edge-label">{{ $tp('始终') }}</span>
                        <el-icon class="edge-arrow" aria-hidden="true"><ArrowRight /></el-icon>
                      </span>
                      <span
                        class="chain-node"
                        :class="'kind-' + String(step.kind || 'SMALL').toLowerCase()"
                        :title="stepTooltip(step, idx)"
                      >
                        <span class="node-dot" aria-hidden="true"></span>
                        <span v-if="step.kind === 'JEV'" class="node-kind-tag">Jev</span>
                        <span class="node-name-text" data-i18n-ignore>{{ stepDisplayName(step) }}</span>
                        <el-icon v-if="step.alert" class="node-alert-icon" :title="$tp('命中告警')"><Bell /></el-icon>
                      </span>
                    </template>
                    <span v-if="row.steps.length > MAX_INLINE_STEPS" class="chain-more">
                      +{{ row.steps.length - MAX_INLINE_STEPS }}
                    </span>
                  </div>
                </template>
                <div class="flow-popover">
                  <div class="flow-popover-head">
                    <strong data-i18n-ignore>{{ row.name }}</strong>
                    <span>{{ $tp('共 {count} 个节点', { count: row.steps.length }) }}</span>
                  </div>
                  <ol class="flow-step-list">
                    <li v-for="(step, idx) in row.steps" :key="idx" class="flow-step-item">
                      <div class="flow-step-top">
                        <span class="step-index">#{{ idx + 1 }}</span>
                        <el-tag size="small" effect="plain" :type="stepKindTagType(step.kind)">
                          {{ $tp(stepKindLabel(step.kind)) }}
                        </el-tag>
                        <strong class="step-model" data-i18n-ignore>{{ stepDisplayName(step) }}</strong>
                        <el-tag v-if="idx > 0" size="small" effect="plain" :type="step.when === 'ALWAYS' ? 'warning' : 'info'">
                          {{ $tp(row.steps[idx - 1]?.lineCrossing ? '规则触发后继续' : step.when === 'ALWAYS' ? '始终继续' : '命中后继续') }}
                        </el-tag>
                        <el-tag v-if="step.alert" size="small" type="danger" effect="light">{{ $tp('告警') }}</el-tag>
                      </div>
                      <div class="flow-step-sub">
                        <span>{{ $tp('置信度') }} {{ formatConfidence(step.confidence) }}</span>
                        <span v-if="step.reportInterval != null">· {{ $tp('间隔 {seconds} 秒', { seconds: step.reportInterval }) }}</span>
                        <span v-if="step.kind === 'JEV'" class="jev-note">· {{ $tp('每次发送当前画面和前序结果') }}</span>
                      </div>
                      <p v-if="step.prompt" class="flow-step-prompt" data-i18n-ignore>{{ step.prompt }}</p>
                    </li>
                  </ol>
                </div>
              </el-popover>
              <span v-else class="muted-dash">—</span>
            </template>
          </el-table-column>

          <el-table-column :label="$tp('运行状态')" min-width="168">
            <template #default="{ row }">
              <el-tag size="small" :type="stateTagType(row.state)">
                {{ $tp(states[row.state] || row.state || '等待应用') }}
              </el-tag>
              <small v-if="row.enabled && row.nodeName" class="row-meta flow-node-meta" :title="row.nodeName">
                <span class="flow-node-label">{{ $tp('算力') }}：</span><span class="flow-node-name" data-i18n-ignore>{{ row.nodeName }}</span>
              </small>
              <small v-if="row.message" class="row-meta">{{ translateUiMessage(row.message) }}</small>
            </template>
          </el-table-column>

          <el-table-column :label="$tp('操作')" width="174" fixed="right">
            <template #default="{ row }">
              <div class="row-actions">
                <el-button link type="primary" :disabled="flowBusyId === row.id" @click="emit('edit-flow', row)">
                  {{ $tp('编辑') }}
                </el-button>
                <el-button
                  link
                  :type="row.enabled ? 'danger' : 'primary'"
                  :disabled="flowBusyId === row.id || row.state === 'STOPPING'"
                  @click="toggleFlow(row)"
                >
                  {{ $tp(row.enabled ? '停用' : '启用') }}
                </el-button>
                <el-button link type="danger" :disabled="flowBusyId === row.id" @click="removeFlow(row)">
                  {{ $tp('删除') }}
                </el-button>
              </div>
            </template>
          </el-table-column>
        </el-table>
      </section>

      <!-- Older bindings remain unchanged until the user explicitly saves the flow. -->
      <section v-if="bindings.length || bindingError" class="workspace-panel">
        <div class="section-head">
          <div class="section-title-group">
            <h3>{{ $tp('小模型检测') }}</h3>
            <span class="section-count">{{ bindingTotal }}</span>
            <span v-if="smallRunningCount > 0" class="section-running">
              <span class="section-running-dot" aria-hidden="true"></span>
              {{ $tp('检测中') }} {{ smallRunningCount }}
            </span>
          </div>
        </div>

        <el-alert v-if="bindingError" type="error" :title="bindingError" :closable="false" show-icon class="section-alert">
          <el-button link type="primary" @click="loadBindings()">{{ $tp('重试') }}</el-button>
        </el-alert>

        <template v-if="bindings.length">
          <el-table
            v-loading="bindingLoading"
            class="compact-table binding-list"
            :data="bindings"
            stripe
            row-key="id"
          >
            <el-table-column :label="$tp('算法模型')" min-width="220">
              <template #default="{ row }">
                <span class="row-title" data-i18n-ignore>{{ row.rule.name }}</span>
                <small class="row-meta">PT · v{{ row.rule.version }}</small>
                <small v-if="row.rule.lineCrossing?.ax != null" class="row-meta">
                  {{ $tp('双向过线') }} · {{ detectionClassLabel(row.rule.labels?.[row.rule.lineCrossing.classId], currentLocale) }}
                </small>
                <small
                  v-if="row.rule.lineCrossing?.zones?.length"
                  class="row-meta zone-summary"
                  data-i18n-ignore
                  :title="zoneNames(row.rule.lineCrossing.zones)"
                >
                  {{ $tp('检测区域') }} ({{ row.rule.lineCrossing.zones.length }}) · {{ zoneNames(row.rule.lineCrossing.zones) }}
                </small>
              </template>
            </el-table-column>
            <el-table-column :label="$tp('算力')" min-width="145">
              <template #default="{ row }">
                <span v-if="row.enabled && row.nodeName" data-i18n-ignore>{{ row.nodeName }}</span>
                <span v-else>—</span>
              </template>
            </el-table-column>
            <el-table-column :label="$tp('运行状态')" min-width="155">
              <template #default="{ row }">
                <el-tag size="small" :type="stateTagType(row.state)">
                  {{ $tp(states[row.state] || row.state || '等待应用') }}
                </el-tag>
                <small v-if="row.message" class="row-meta">{{ translateUiMessage(row.message) }}</small>
              </template>
            </el-table-column>
            <el-table-column :label="$tp('操作')" width="262" fixed="right">
              <template #default="{ row }">
                <div class="row-actions">
                  <el-button link type="primary" :icon="VideoPlay" @click="preview = row">{{ $tp('播放') }}</el-button>
                  <el-button link type="primary" :disabled="!canCreate || (row.reviewEnabled && !canReview)"
                    @click="editBindingFlow(row)">{{ $tp('配置流程') }}</el-button>
                  <el-button
                    link
                    :type="row.enabled ? 'danger' : 'primary'"
                    :disabled="deletingBindingId === row.id"
                    @click="toggleBinding(row)"
                  >
                    {{ $tp(row.enabled ? '停用' : '启用') }}
                  </el-button>
                  <el-button
                    link
                    type="danger"
                    :disabled="deletingBindingId === row.id"
                    @click="removeBinding(row)"
                  >
                    {{ $tp('删除') }}
                  </el-button>
                </div>
              </template>
            </el-table-column>
          </el-table>

          <div v-if="bindingTotal > 0" class="section-pagination">
            <el-pagination
              v-model:current-page="bindingPage"
              background
              :total="bindingTotal"
              :page-size="20"
              :pager-count="5"
              layout="total, prev, pager, next"
              @current-change="handleBindingPageChange"
            />
          </div>
        </template>
      </section>

      <!-- Section 3: Cloud Vision (Large Model) Rules for this camera -->
      <section v-if="canReview" class="legacy-vision">
        <CloudVisionRules ref="visionRulesRef" :camera="camera" @evidence="emit('evidence', $event)" />
      </section>

      <!-- Section 4: Audio Monitor Rules for this camera -->
      <section class="workspace-panel">
        <AudioMonitorPanel
          ref="audioPanelRef"
          mode="camera"
          :camera="camera"
          :protocols="protocols"
          :can-create="canCreate"
          embedded
        />
      </section>
    </div>

    <CloudDetectionPlayback
      v-if="preview"
      :key="preview.id"
      :row="preview"
      engine="yolo"
      :status="states[preview.state]"
      :status-error="!!bindingError"
      @close="preview = null"
      @evidence="emit('evidence', $event)"
    />
  </section>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowDown, ArrowLeft, ArrowRight, Bell, Microphone, Plus, Refresh, VideoPlay } from '@element-plus/icons-vue'
import { currentLocale, translatePhrase, translateUiMessage } from '@/i18n'
import { detectionClassLabel } from '@/i18n/detectionClasses'
import { cloudError } from '@/api/cloudAi'
import { cloudDevice } from '@/api/cloudDevice'
import { authManager } from '@/utils/auth'
import { cameraKey, cameraStatus, canConfigureCamera } from './managedCameras.mjs'
import CloudVisionRules from './CloudVisionRules.vue'
import AudioMonitorPanel from './AudioMonitorPanel.vue'
import CloudDetectionPlayback from './CloudDetectionPlayback.vue'

const props = defineProps({
  camera: { type: Object, required: true },
  protocols: { type: Object, required: true },
  canReview: { type: Boolean, default: false },
  flowEditorOpen: { type: Boolean, default: false }
})
const emit = defineEmits(['back', 'create-flow', 'edit-flow', 'evidence'])

const MAX_INLINE_STEPS = 5
const states = {
  DISABLED: '已停用',
  QUEUED: '排队中',
  PREPARING: '准备中',
  CONNECTING: '正在连接视频源',
  RUNNING: '检测中',
  DEGRADED: '部分异常',
  UNCERTAIN: '证据不足',
  UNKNOWN: '状态待确认',
  STOPPING: '停止中',
  CANCELLED: '已停止',
  FAILED: '异常，等待重试',
  ERROR: '异常，等待重试'
}
const stateTagType = state => ({
  RUNNING: 'success',
  FAILED: 'danger',
  ERROR: 'danger',
  DEGRADED: 'warning',
  UNCERTAIN: 'warning',
  DISABLED: 'info',
  CANCELLED: 'info'
})[state] || 'primary'

const stepKindLabels = { SMALL: '小模型', MULTIMODAL: '多模态', VISION: '视觉模型', JEV: 'Jev' }
const stepKindTags = { SMALL: 'primary', MULTIMODAL: 'success', VISION: 'warning', JEV: 'info' }
const stepKindLabel = kind => stepKindLabels[kind] || kind || '—'
const stepKindTagType = kind => stepKindTags[kind] || 'info'
const stepDisplayName = step => step?.modelName || step?.modelId || step?.providerId || '—'
const visibleSteps = steps => Array.isArray(steps) ? steps.slice(0, MAX_INLINE_STEPS) : []
const hasJevStep = steps => Array.isArray(steps) && steps.some(step => step?.kind === 'JEV')

function formatConfidence(value) {
  if (value == null || value === '') return '—'
  const raw = Number(value)
  if (!Number.isFinite(raw)) return '—'
  const pct = raw <= 1 ? raw * 100 : raw <= 100 ? raw : NaN
  return Number.isFinite(pct) ? `${Math.round(pct)}%` : '—'
}

function stepTooltip(step, idx) {
  const parts = [`#${idx + 1} ${translatePhrase(stepKindLabel(step.kind))} · ${stepDisplayName(step)}`]
  if (idx > 0) parts.push(translatePhrase(step.when === 'ALWAYS' ? '始终继续' : '命中后继续'))
  parts.push(`${translatePhrase('置信度')} ${formatConfidence(step.confidence)}`)
  if (step.alert) parts.push(translatePhrase('命中告警'))
  if (step.kind === 'JEV') parts.push(translatePhrase('每次发送当前画面和前序结果'))
  if (step.prompt) parts.push(step.prompt)
  return parts.join(' | ')
}

const canCreate = computed(() => canConfigureCamera(props.camera))
const cameraTitle = computed(() => props.camera.unavailable
  ? translatePhrase('设备不存在或无权访问')
  : (props.camera.deviceName || props.camera.name || props.camera.deviceId || String(props.camera.id)))
const cameraSubId = computed(() => {
  const raw = props.camera.deviceId || String(props.camera.id ?? '')
  return raw && raw !== cameraTitle.value ? raw : ''
})

const visionRulesRef = ref(null)
const audioPanelRef = ref(null)

// Flows state
const flows = ref([]), flowLoading = ref(false), flowError = ref(''), flowBusyId = ref(null)
const flowRunningCount = computed(() => flows.value.filter(row => row.state === 'RUNNING').length)

// Small-model bindings state (scoped to current camera)
const bindings = ref([]), bindingPage = ref(1), bindingTotal = ref(0), bindingLoading = ref(false), bindingError = ref('')
const deletingBindingId = ref(null)
const preview = ref(null)
const smallRunningCount = computed(() => bindings.value.filter(row => row.state === 'RUNNING').length)

const identity = authManager.getIdentitySnapshot()
let disposed = false, flowSeq = 0, bindingSeq = 0, timer
const isCurrent = () => !disposed && authManager.isIdentityCurrent(identity)

function zoneNames(zones) {
  return zones.map(zone => zone.name).join(' · ')
}

function openAudioCreate() {
  if (!canCreate.value) return
  audioPanelRef.value?.openCreate()
}

async function loadFlows(background = false) {
  const seq = ++flowSeq
  if (!background) flowLoading.value = true
  try {
    const data = await cloudDevice.flows({
      protocol: props.camera.protocol,
      deviceRowId: String(props.camera.id)
    })
    if (seq !== flowSeq || !isCurrent()) return
    flows.value = Array.isArray(data) ? data : []
    flowError.value = ''
  } catch (e) {
    if (seq === flowSeq && isCurrent()) flowError.value = cloudError(e)
  } finally {
    if (seq === flowSeq) flowLoading.value = false
  }
}

async function toggleFlow(row) {
  if (flowBusyId.value || !isCurrent()) return
  flowBusyId.value = row.id
  try {
    await ElMessageBox.confirm(
      translatePhrase(row.enabled ? '停用此检测流程？' : '启用此检测流程？'),
      translatePhrase('确认配置'),
      { confirmButtonText: translatePhrase('确认'), cancelButtonText: translatePhrase('取消') }
    )
    if (!isCurrent()) return
    await cloudDevice.toggleFlow(row)
    if (isCurrent()) await loadFlows()
  } catch (e) {
    if (!['cancel', 'close'].includes(e) && isCurrent()) flowError.value = cloudError(e)
  } finally {
    if (!disposed) flowBusyId.value = null
  }
}

async function removeFlow(row) {
  if (flowBusyId.value || !isCurrent()) return
  flowBusyId.value = row.id
  try {
    const notice = row.enabled || row.state === 'STOPPING'
      ? '删除后将自动停用此检测流程，历史告警与证据仍会保留，是否继续？'
      : '删除此检测流程？历史告警与证据仍会保留。'
    await ElMessageBox.confirm(translatePhrase(notice), translatePhrase('删除流程'), {
      confirmButtonText: translatePhrase('删除'),
      cancelButtonText: translatePhrase('取消'),
      type: 'warning',
      confirmButtonClass: 'el-button--danger'
    })
    if (!isCurrent()) return
    await cloudDevice.deleteFlow(row)
    ElMessage.success(translatePhrase('流程已删除'))
    if (isCurrent()) await loadFlows()
  } catch (e) {
    if (!['cancel', 'close'].includes(e) && isCurrent()) flowError.value = cloudError(e)
  } finally {
    if (!disposed) flowBusyId.value = null
  }
}

async function loadBindings(options = {}) {
  const { background = false } = options
  const seq = ++bindingSeq
  if (!background) bindingLoading.value = true
  try {
    const result = await cloudDevice.list({
      page: bindingPage.value,
      size: 20,
      protocol: props.camera.protocol,
      deviceRowId: String(props.camera.id)
    })
    if (seq !== bindingSeq || !isCurrent()) return
    bindingError.value = ''
    const records = Array.isArray(result?.records) ? result.records : []
    if (preview.value) preview.value = records.find(row => row.id === preview.value.id) || null
    bindings.value = records
    bindingTotal.value = Number(result?.total || 0)
  } catch (e) {
    if (seq === bindingSeq && isCurrent()) bindingError.value = cloudError(e)
  } finally {
    if (seq === bindingSeq) bindingLoading.value = false
  }
}

function handleBindingPageChange(nextPage) {
  if (typeof nextPage === 'number' && nextPage > 0) bindingPage.value = nextPage
  loadBindings()
}

async function toggleBinding(row) {
  if (deletingBindingId.value || !isCurrent()) return
  deletingBindingId.value = row.id
  try {
    await ElMessageBox.confirm(
      translatePhrase(row.enabled ? '停用此小模型规则？' : '启用此小模型规则？系统将自动分配空闲算力，繁忙时自动排队。'),
      translatePhrase('确认配置'),
      { confirmButtonText: translatePhrase('确认'), cancelButtonText: translatePhrase('取消') }
    )
    if (!isCurrent()) return
    await cloudDevice.toggle(row)
    if (isCurrent()) await loadBindings()
  } catch (e) {
    if (!['cancel', 'close'].includes(e) && isCurrent()) bindingError.value = cloudError(e)
  } finally {
    if (!disposed) deletingBindingId.value = null
  }
}

async function removeBinding(row) {
  if (deletingBindingId.value || !isCurrent()) return
  deletingBindingId.value = row.id
  try {
    const notice = row.enabled
      ? '删除后将自动停用此小模型规则，历史告警与通行日报仍会保留，是否继续？'
      : '删除此小模型规则？历史告警与通行日报仍会保留。'
    await ElMessageBox.confirm(translatePhrase(notice), translatePhrase('删除规则'), {
      confirmButtonText: translatePhrase('删除'),
      cancelButtonText: translatePhrase('取消'),
      type: 'warning',
      confirmButtonClass: 'el-button--danger'
    })
    if (!isCurrent()) return
    await cloudDevice.deleteBinding(row)
    if (preview.value?.id === row.id) preview.value = null
    if (bindings.value.length === 1 && bindingPage.value > 1) bindingPage.value--
    ElMessage.success(translatePhrase('规则已删除'))
    if (isCurrent()) await loadBindings()
  } catch (e) {
    if (!['cancel', 'close'].includes(e) && isCurrent()) bindingError.value = cloudError(e)
  } finally {
    if (!disposed) deletingBindingId.value = null
  }
}

async function editBindingFlow(row) {
  if (!isCurrent() || (row.reviewEnabled && !props.canReview)) return
  const rule = row.rule
  const steps = [{
    kind: 'SMALL', modelId: String(rule.modelId), modelName: rule.name, annotationType: 'object_detection',
    confidence: rule.confidence, classes: rule.lineCrossing ? [] : rule.classes,
    reportInterval: rule.reportInterval, alert: !row.reviewEnabled, lineCrossing: rule.lineCrossing
  }]
  if (row.reviewEnabled) {
    try {
      const providers = await cloudDevice.flowProviders()
      if (!isCurrent() || !props.canReview) return
      const provider = providers.find(item => String(item.id) === String(row.reviewProviderId))
      steps.push({ kind: provider?.kind || 'VISION', modelName: provider?.modelName, providerId: row.reviewProviderId,
        when: 'HIT', alert: true, prompt: row.reviewPrompt || '', reportInterval: rule.reportInterval })
    } catch (e) {
      if (isCurrent()) bindingError.value = cloudError(e)
      return
    }
  }
  emit('edit-flow', { id: row.id, revision: row.revision, legacyBinding: true, enabled: row.enabled,
    camera: row.camera, name: rule.name, steps, sampleFps: rule.sampleFps,
    preSeconds: rule.preSeconds, postSeconds: rule.postSeconds })
}

function refreshAll() {
  loadFlows()
  loadBindings()
  visionRulesRef.value?.load()
  audioPanelRef.value?.load()
}

function pollWorkspace() {
  if (globalThis.document?.hidden || props.flowEditorOpen) return
  if (!flowBusyId.value) loadFlows(true)
  if (!deletingBindingId.value) loadBindings({ background: true })
}

watch(() => props.canReview, () => loadBindings())

watch(() => cameraKey(props.camera), () => {
  flowSeq++
  bindingSeq++
  flows.value = []
  bindings.value = []
  bindingTotal.value = 0
  bindingPage.value = 1
  flowError.value = ''
  bindingError.value = ''
  preview.value = null
  loadFlows()
  loadBindings()
})

onMounted(() => {
  loadFlows()
  loadBindings()
  timer = setInterval(pollWorkspace, 10000)
})

onUnmounted(() => {
  disposed = true
  flowSeq++
  bindingSeq++
  clearInterval(timer)
})

defineExpose({
  reloadFlows: () => Promise.all([loadFlows(), loadBindings()]),
  reloadBindings: () => loadBindings(),
  refreshAll
})
</script>

<style scoped>
.legacy-vision:has(.vision-rules.is-empty) {
  display: none;
}
.camera-workspace {
  min-width: 0;
  font-size: 14px;
}
.workspace-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 14px;
  padding: 6px 0 14px;
  margin-bottom: 12px;
  border-bottom: 1px solid #e6ebf2;
}
.workspace-identity {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 10px;
  min-width: 0;
  flex: 1 1 360px;
}
.back-btn {
  padding: 4px 8px;
  font-weight: 500;
  color: #475569;
}
.back-btn:hover {
  color: var(--el-color-primary);
}
.head-divider {
  width: 1px;
  height: 16px;
  background: #dce2ec;
  flex: none;
}
.identity-main {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 7px;
  min-width: 0;
}
.camera-name {
  margin: 0;
  font-size: 15px;
  font-weight: 600;
  line-height: 1.35;
  color: #1f2329;
  max-width: 340px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.camera-id {
  font-size: 12.5px;
  color: #6b778c;
  font-variant-numeric: tabular-nums;
  max-width: 240px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.workspace-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.workspace-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}
.offline-notice {
  margin-bottom: 12px;
}
.workspace-sections {
  display: flex;
  flex-direction: column;
  gap: 12px;
}
.workspace-panel {
  border: 1px solid #e6ebf2;
  border-radius: 10px;
  background: #ffffff;
  overflow: hidden;
}
.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  padding: 10px 14px;
  background: #f8fafd;
  border-bottom: 1px solid #eaedf3;
}
.section-title-group {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.section-title-group h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.4;
  color: #1f2329;
}
.section-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  height: 18px;
  padding: 0 6px;
  border-radius: 999px;
  background: #edf2f9;
  color: #475569;
  font-size: 12px;
  font-weight: 600;
  line-height: 1;
}
.section-running {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  background: #ecfdf5;
  color: #059669;
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
}
.section-running-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #10b981;
}
.section-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.section-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}
.section-alert {
  margin: 8px 14px;
}
.compact-empty {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 13px 16px;
  font-size: 13px;
  color: #8a94a6;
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
  padding: 8px 0;
}
.compact-table :deep(td.el-table__cell) {
  padding: 9px 0;
  vertical-align: middle;
}
.binding-list :deep(td.el-table__cell) {
  vertical-align: top;
}
.binding-list :deep(.el-table__body .cell:has(>small)) {
  display: block;
}
.row-title {
  color: #1f2329;
  font-weight: 600;
  font-size: 13.5px;
}
.row-meta {
  display: block;
  margin-top: 3px;
  font-size: 12px;
  line-height: 1.45;
  color: #6b778c;
}
.row-meta--jev {
  color: #6d28d9;
}
.flow-node-meta {
  margin-top: 4px;
  font-size: 11.5px;
  line-height: 1.4;
  color: #526075;
  white-space: normal;
  word-break: break-word;
  overflow-wrap: anywhere;
}
.flow-node-label {
  color: #8a94a6;
}
.flow-node-name {
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}
.zone-summary {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.model-detail {
  max-width: 100%;
  white-space: nowrap;
  text-overflow: ellipsis;
  overflow: hidden;
  display: block;
  margin-top: 3px;
  font-size: 12px;
  color: #6b778c;
}
.row-actions {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  white-space: nowrap;
}
.row-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}
/* Flow chain node pills inspired by processui/flow */
.flow-chain {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px 4px;
  min-width: 0;
}
.flow-chain.is-clickable {
  cursor: pointer;
}
.node-kind-tag {
  flex: none;
  padding: 1px 4px;
  border-radius: 3px;
  background: #ede9fe;
  color: #6d28d9;
  font-size: 10.5px;
  font-weight: 600;
  line-height: 1.2;
}
.chain-edge {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  color: #94a3b8;
  font-size: 11px;
  flex: none;
}
.chain-edge.is-always {
  color: #2563eb;
}
.edge-label {
  padding: 0 4px;
  border-radius: 3px;
  background: #eff6ff;
  color: #2563eb;
  font-size: 10.5px;
  line-height: 16px;
}
.edge-arrow {
  font-size: 12px;
}
.chain-node {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 24px;
  padding: 0 8px;
  border-radius: 6px;
  background: #f5f8fc;
  border: 1px solid #dfe7f2;
  color: #1f2329;
  font-size: 12px;
  line-height: 1;
  max-width: 156px;
}
.chain-node.kind-small {
  background: #f2f7ff;
  border-color: #d3e3fd;
}
.chain-node.kind-multimodal {
  background: #f0fdf8;
  border-color: #cceee0;
}
.chain-node.kind-vision {
  background: #f0f9ff;
  border-color: #cde8fb;
}
.chain-node.kind-jev {
  background: #f5f3ff;
  border-color: #ddd6fe;
}
.node-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex: none;
  background: #4086f5;
}
.chain-node.kind-multimodal .node-dot { background: #10b981; }
.chain-node.kind-vision .node-dot { background: #0284c7; }
.chain-node.kind-jev .node-dot { background: #7c3aed; }
.node-name-text {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.node-alert-icon {
  flex: none;
  font-size: 12px;
  color: #d97706;
}
.chain-more {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 24px;
  padding: 0 7px;
  border: 1px solid #d5dfed;
  border-radius: 6px;
  background: #ffffff;
  color: #4086f5;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
}
.chain-more:hover {
  background: #eff6ff;
  border-color: #93c5fd;
}
.muted-dash {
  color: #94a3b8;
}
.flow-popover-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding-bottom: 8px;
  margin-bottom: 8px;
  border-bottom: 1px solid #edf0f5;
  font-size: 13px;
  color: #1f2329;
}
.flow-popover-head span {
  font-size: 12px;
  color: #6b778c;
}
.flow-step-list {
  list-style: none;
  margin: 0;
  padding: 0;
  max-height: 320px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
  gap: 8px;
}
.flow-step-item {
  padding: 8px 10px;
  border-radius: 6px;
  background: #f8fafd;
  border: 1px solid #eaedf3;
}
.flow-step-top {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}
.step-index {
  font-size: 12px;
  font-weight: 600;
  color: #475569;
  font-variant-numeric: tabular-nums;
}
.step-model {
  font-size: 13px;
  color: #1f2329;
  font-weight: 600;
}
.flow-step-sub {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
  margin-top: 4px;
  font-size: 12px;
  color: #64748b;
}
.jev-note {
  color: #6d28d9;
}
.flow-step-prompt {
  margin: 4px 0 0;
  font-size: 12px;
  line-height: 1.45;
  color: #334155;
  overflow-wrap: anywhere;
}
.section-pagination {
  display: flex;
  justify-content: flex-end;
  padding: 10px 14px;
  border-top: 1px solid #eef2f7;
}
</style>
