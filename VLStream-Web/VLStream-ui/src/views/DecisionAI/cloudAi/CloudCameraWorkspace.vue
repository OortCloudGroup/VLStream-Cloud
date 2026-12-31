<template>
  <section class="camera-workspace">
    <header class="workspace-head">
      <div class="workspace-identity">
        <el-button text :icon="ArrowLeft" class="back-btn" @click="emit('back')">{{ $tp('返回摄像机') }}</el-button>
        <span class="head-divider" aria-hidden="true"></span>
        <div class="identity-main">
          <div class="identity-top">
            <h2 class="camera-name" :data-i18n-ignore="!camera.unavailable" :title="cameraTitle">{{ cameraTitle }}</h2>
            <span class="protocol-pill">{{ $tp(protocols[camera.protocol] || camera.protocol) }}</span>
            <span class="camera-state-pill" :class="'is-' + cameraStateTone">
              <span class="status-dot" aria-hidden="true"></span>
              {{ $tp(cameraStatus(camera)) }}
            </span>
          </div>
          <span v-if="cameraSubId" class="camera-id" data-i18n-ignore :title="cameraSubId">{{ cameraSubId }}</span>
        </div>
      </div>

      <div class="workspace-actions">
        <el-button type="primary" :icon="Plus" :disabled="!canCreate" @click="emit('create-flow')">{{ $tp('新建检测流程') }}</el-button>
        <el-button :icon="Microphone" :disabled="!canCreate" @click="openAudioCreate">{{ $tp('添加音频监听') }}</el-button>
        <el-button :icon="Refresh" :loading="anyLoading" @click="refreshAll">{{ $tp('刷新') }}</el-button>
      </div>
    </header>

    <el-alert
      v-if="!canCreate"
      type="info"
      :closable="false"
      show-icon
      class="workspace-alert"
      :title="$tp('当前摄像机暂不可取流，可管理存量规则，暂不可新建。')"
    />

    <!-- Unified Filter & Summary Bar -->
    <div class="workspace-toolbar">
      <div class="segmented" role="tablist" :aria-label="$tp('规则与类型')">
        <button
          v-for="item in categoryTabs"
          :key="item.key"
          type="button"
          role="tab"
          class="segmented-item"
          :class="{ 'is-active': activeCategory === item.key }"
          :aria-selected="String(activeCategory === item.key)"
          @click="activeCategory = item.key"
        >
          <span v-if="item.key !== WORKSPACE_CATEGORY_ALL && item.running > 0" class="segmented-running-dot" aria-hidden="true"></span>
          <span>{{ $tp(item.label) }}</span>
          <span
            class="segmented-count"
            :class="{ 'is-zero': item.count === 0, 'is-active': activeCategory === item.key }"
          >
            {{ item.count }}
          </span>
        </button>
      </div>

      <div class="workspace-summary" aria-live="polite">
        <template v-if="workspaceSummary.running > 0">
          <span class="summary-running">
            <span class="status-dot" aria-hidden="true"></span>
            {{ $tp('运行中 {count}', { count: workspaceSummary.running }) }}
          </span>
          <span class="summary-sep" aria-hidden="true">·</span>
        </template>
        <span class="summary-total">{{ $tp('共 {count} 条规则', { count: workspaceSummary.total }) }}</span>
        <template v-if="workspaceSummary.running === 0 && workspaceSummary.allLoadedDisabled">
          <span class="summary-sep" aria-hidden="true">·</span>
          <span class="summary-muted">{{ $tp('已停用 {count}', { count: workspaceSummary.disabled }) }}</span>
        </template>
      </div>
    </div>

    <!-- Scoped Source Errors (rendered inline only on failure) -->
    <div v-if="visibleErrors.length" class="workspace-errors">
      <el-alert
        v-for="err in visibleErrors"
        :key="err.key"
        type="error"
        :title="err.message"
        :closable="false"
        show-icon
        class="workspace-alert"
      >
        <el-button link type="primary" @click="err.retry()">{{ $tp('重试') }}</el-button>
      </el-alert>
    </div>

    <!-- Single Unified Rule Table Surface -->
    <div class="table-shell" v-loading="activeTableLoading">
      <el-table
        v-if="visibleRows.length"
        :data="visibleRows"
        row-key="rowKey"
        class="unified-table"
      >
        <!-- Column 1: Rule Name & Type -->
        <el-table-column :label="$tp('规则名称')" min-width="260">
          <template #default="{ row }">
            <div class="rule-cell">
              <span class="type-pill" :class="'type-pill--' + row.category">
                {{ $tp(WORKSPACE_CATEGORY_META[row.category].label) }}
              </span>
              <div class="rule-body">
                <!-- Detection Flow -->
                <template v-if="row.category === 'flow'">
                  <strong class="row-title" data-i18n-ignore :title="row.raw.name">{{ row.raw.name || '—' }}</strong>
                  <div class="row-meta">
                    <span>{{ $tp('{count} 个节点', { count: (row.raw.steps || []).length }) }}</span>
                    <span v-if="hasPassage(row.raw.steps?.[0])"> · {{ passageSummary(row.raw.steps[0], $tp) }}</span>
                  </div>
                  <div v-if="hasJevStep(row.raw.steps)" class="row-meta row-meta--jev">
                    {{ $tp('含 Jev · 每次发送当前画面和前序结果') }}
                  </div>
                </template>

                <!-- Audio Monitor -->
                <template v-else>
                  <strong class="row-title" data-i18n-ignore :title="row.raw.name">{{ row.raw.name || '—' }}</strong>
                  <div class="row-meta">
                    <span>{{ $tp(getTaskTypeLabel(row.raw.taskType)) }}</span>
                    <template v-if="row.raw.model?.modelName || row.raw.model?.name || row.raw.modelId">
                      <span class="meta-sep" aria-hidden="true">·</span>
                      <span data-i18n-ignore>{{ row.raw.model?.modelName || row.raw.model?.name || row.raw.modelId }}</span>
                    </template>
                  </div>
                </template>
              </div>
            </div>
          </template>
        </el-table-column>

        <!-- Column 2: Configuration Details -->
        <el-table-column :label="$tp('配置详情')" min-width="320">
          <template #default="{ row }">
            <!-- Flow: clickable visual node chain -->
            <template v-if="row.category === 'flow'">
              <el-popover v-if="row.raw.steps?.length" placement="bottom-start" :width="468" trigger="click">
                <template #reference>
                  <div class="flow-chain is-clickable" :title="$tp('点击查看全部节点配置')">
                    <template v-for="(step, idx) in visibleSteps(row.raw.steps)" :key="idx">
                      <span
                        v-if="idx > 0"
                        class="chain-edge"
                        :class="{ 'is-always': step.when === 'ALWAYS' }"
                        :title="$tp(hasPassage(row.raw.steps[idx - 1]) ? '规则触发后继续' : step.when === 'ALWAYS' ? '始终继续' : '命中后继续')"
                      >
                        <span v-if="hasPassage(row.raw.steps[idx - 1])" class="edge-label">{{ $tp('触发') }}</span>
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
                    <span v-if="row.raw.steps.length > MAX_INLINE_STEPS" class="chain-more">
                      +{{ row.raw.steps.length - MAX_INLINE_STEPS }}
                    </span>
                  </div>
                </template>
                <div class="flow-popover">
                  <div class="flow-popover-head">
                    <strong data-i18n-ignore>{{ row.raw.name }}</strong>
                    <span>{{ $tp('共 {count} 个节点', { count: row.raw.steps.length }) }}</span>
                  </div>
                  <ol class="flow-step-list">
                    <li v-for="(step, idx) in row.raw.steps" :key="idx" class="flow-step-item">
                      <div class="flow-step-top">
                        <span class="step-index">#{{ idx + 1 }}</span>
                        <el-tag size="small" effect="plain" :type="stepKindTagType(step.kind)">
                          {{ $tp(stepKindLabel(step.kind)) }}
                        </el-tag>
                        <strong class="step-model" data-i18n-ignore>{{ stepDisplayName(step) }}</strong>
                        <el-tag v-if="idx > 0" size="small" effect="plain" :type="step.when === 'ALWAYS' ? 'warning' : 'info'">
                          {{ $tp(hasPassage(row.raw.steps[idx - 1]) ? '规则触发后继续' : step.when === 'ALWAYS' ? '始终继续' : '命中后继续') }}
                        </el-tag>
                        <el-tag v-if="step.alert" size="small" type="danger" effect="light">{{ $tp('告警') }}</el-tag>
                      </div>
                      <div class="flow-step-sub">
                        <span v-if="step.models?.length">{{ $tp(step.match === 'ALL' ? '全部命中' : '任一命中') }}</span>
                        <span v-else>{{ $tp('置信度') }} {{ formatConfidence(step.confidence) }}</span>
                        <span v-if="step.reportInterval != null">· {{ $tp('间隔 {seconds} 秒', { seconds: step.reportInterval }) }}</span>
                        <span v-if="step.kind === 'JEV'" class="jev-note">· {{ $tp('每次发送当前画面和前序结果') }}</span>
                      </div>
                      <template v-if="step.models?.length">
                        <p v-for="model in step.models" :key="model.modelId || model.providerId" class="flow-step-prompt" data-i18n-ignore>
                          {{ model.modelName }} · {{ formatConfidence(model.confidence) }} {{ model.prompt }}
                        </p>
                      </template>
                      <p v-else-if="step.prompt" class="flow-step-prompt" data-i18n-ignore>{{ step.prompt }}</p>
                    </li>
                  </ol>
                </div>
              </el-popover>
              <span v-else class="config-muted">—</span>
              <div v-if="row.raw.enabled && row.raw.nodeName" class="row-meta flow-node-meta" :title="row.raw.nodeName">
                <span class="flow-node-label">{{ $tp('算力') }}：</span>
                <span class="flow-node-name" data-i18n-ignore>{{ row.raw.nodeName }}</span>
              </div>
            </template>

            <!-- Audio Monitor: wake words or target classes + confidence -->
            <template v-else>
              <template v-if="row.raw.taskType === 'speech_wakeup'">
                <div class="config-primary" data-i18n-ignore>{{ row.raw.keywordsText || '—' }}</div>
                <div class="row-meta">{{ $tp('语音唤醒') }}</div>
              </template>
              <template v-else>
                <div class="config-primary" data-i18n-ignore>{{ audioLabels(row.raw.targetLabels) || $tp('全部类别') }}</div>
                <div class="row-meta">{{ $tp('置信度') }} ≥ {{ formatAudioConfidence(row.raw.confidence) }}</div>
              </template>
            </template>
          </template>
        </el-table-column>

        <!-- Column 3: Running Status -->
        <el-table-column :label="$tp('运行状态')" :width="currentLocale.startsWith('zh') ? 208 : 248">
          <template #default="{ row }">
            <div class="status-cell" :class="'is-' + rowTone(row)">
              <span class="status-pill">
                <span class="status-dot" aria-hidden="true"></span>
                <span>{{ $tp(rowStatusText(row)) }}</span>
              </span>
              <el-tooltip v-if="rowStatusNote(row)" :content="rowStatusNote(row)" placement="top-start"
                :show-after="300" popper-class="status-note-tooltip">
                <div class="status-note">{{ rowStatusNote(row) }}</div>
              </el-tooltip>
            </div>
          </template>
        </el-table-column>

        <!-- Column 4: Actions -->
        <el-table-column :label="$tp('操作')" :width="currentLocale.startsWith('zh') ? 240 : 284" align="right" header-align="right" fixed="right">
          <template #default="{ row }">
            <div class="row-actions">
              <!-- Flow Actions -->
              <template v-if="row.category === 'flow'">
                <el-button link type="primary" :title="$tp('运行详情')" @click="detailFlow = row.raw">
                  {{ $tp('运行详情') }}
                </el-button>
                <el-button link type="primary" :disabled="flowBusyId === row.raw.id" @click="emit('edit-flow', row.raw)">
                  {{ $tp('编辑') }}
                </el-button>
                <el-button
                  link
                  :type="row.raw.enabled ? 'danger' : 'primary'"
                  :disabled="flowBusyId === row.raw.id || row.raw.state === 'STOPPING'"
                  @click="toggleFlow(row.raw)"
                >
                  {{ $tp(row.raw.enabled ? '停用' : '启用') }}
                </el-button>
                <el-button link type="danger" :disabled="flowBusyId === row.raw.id" @click="removeFlow(row.raw)">
                  {{ $tp('删除') }}
                </el-button>
              </template>

              <!-- Audio Monitor Actions -->
              <template v-else>
                <el-button link type="primary" :disabled="audioBusy" @click="testingAudio = row.raw">
                  {{ $tp('测试触发') }}
                </el-button>
                <el-button link type="primary" :disabled="audioBusy" @click="editingAudio = row.raw">
                  {{ $tp('编辑') }}
                </el-button>
                <el-button
                  link
                  :type="row.raw.enabled ? 'danger' : 'primary'"
                  :disabled="audioBusy"
                  @click="toggleAudio(row.raw)"
                >
                  {{ $tp(row.raw.enabled ? '停用' : '启用') }}
                </el-button>
                <el-button link type="danger" :disabled="audioBusy" @click="removeAudio(row.raw)">
                  {{ $tp('删除') }}
                </el-button>
              </template>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <!-- Clean Single Empty State inside the Table Shell -->
      <div v-else-if="!activeTableLoading" class="workspace-empty">
        <div class="workspace-empty-icon" aria-hidden="true">
          <el-icon v-if="activeCategory === 'audio'" :size="22"><Microphone /></el-icon>
          <el-icon v-else :size="22"><VideoCamera /></el-icon>
        </div>
        <strong class="workspace-empty-title">{{ $tp(emptyTitle) }}</strong>
        <p class="workspace-empty-desc">{{ $tp(emptySubtitle) }}</p>
        <div v-if="canCreate" class="workspace-empty-actions">
          <el-button
            v-if="activeCategory === 'all' || activeCategory === 'flow'"
            type="primary"
            :icon="Plus"
            @click="emit('create-flow')"
          >
            {{ $tp('新建检测流程') }}
          </el-button>
          <el-button
            v-if="activeCategory === 'all' || activeCategory === 'audio'"
            :type="activeCategory === 'audio' ? 'primary' : 'default'"
            :icon="Microphone"
            @click="openAudioCreate"
          >
            {{ $tp('添加音频监听') }}
          </el-button>
        </div>
      </div>

      <!-- Pagination Footer (rendered only when audio rules exceed one page) -->
      <div v-if="activeCategory === 'audio' && (audioTotal > 20 || audioPage > 1)" class="table-footer">
        <el-pagination
          v-model:current-page="audioPage"
          background
          :total="audioTotal"
          :page-size="20"
          :pager-count="5"
          layout="total, prev, pager, next"
          @current-change="handleAudioPageChange"
        />
      </div>

      <div v-else-if="activeCategory === 'all' && audioTotal > audioRules.length" class="table-footer table-footer--hint">
        <span>{{ $tp('更多音频规则请切换至「音频监听」查看') }}</span>
        <el-button link type="primary" @click="activeCategory = 'audio'">{{ $tp('查看全部') }} ({{ audioTotal }})</el-button>
      </div>
    </div>

    <!-- Audio Rule Editor Drawer -->
    <AudioRuleEditor
      v-if="editingAudio"
      :rule="editingAudio"
      :protocols="protocols"
      :locked-camera="camera"
      @close="editingAudio = null"
      @saved="handleAudioSaved"
    />

    <CloudDetectionDetails v-if="detailFlow" :flow="detailFlow" @close="detailFlow = null" />
    <!-- Audio Simulation Test Dialog -->
    <AudioSimulationDialog
      v-if="testingAudio"
      :rule="testingAudio"
      @close="testingAudio = null"
      @handle="handleAudioEvent"
    />
  </section>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { ArrowLeft, ArrowRight, Bell, Microphone, Plus, Refresh, VideoCamera } from '@element-plus/icons-vue'
import { currentLocale, translatePhrase, translateUiMessage } from '@/i18n'
import { cloudError } from '@/api/cloudAi'
import { cloudDevice } from '@/api/cloudDevice'
import { audioMonitor } from '@/api/audioMonitor'
import { authManager } from '@/utils/auth'
import { audioStateLabel, formatConfidence as formatAudioConfidence } from '@/utils/audioMonitor.mjs'
import { getTaskTypeLabel } from '@/utils/algorithmTaxonomy.mjs'
import { cameraKey, cameraStatus, canConfigureCamera } from './managedCameras.mjs'
import { hasPassage, passageSummary } from './cloudFlowState.mjs'
import { WORKSPACE_CATEGORY_ALL, WORKSPACE_CATEGORY_META, buildCategoryTabs, buildWorkspaceRows, filterWorkspaceRows, ruleStatusTone, summarizeWorkspaceStatus } from './cloudWorkspaceRows.mjs'
import CloudDetectionDetails from './CloudDetectionDetails.vue'
import AudioRuleEditor from './AudioRuleEditor.vue'
import AudioSimulationDialog from './AudioSimulationDialog.vue'

const props = defineProps({
  camera: { type: Object, required: true },
  protocols: { type: Object, required: true },
  canReview: { type: Boolean, default: false },
  flowEditorOpen: { type: Boolean, default: false }
})
const emit = defineEmits(['update:camera', 'back', 'create-flow', 'edit-flow', 'evidence'])
const router = useRouter()

const MAX_INLINE_STEPS = 5
const states = {
  DISABLED: '已停用',
  PAUSED_OFFLINE: '离线暂停',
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

const stepKindLabels = { SMALL: '小模型', MULTIMODAL: '多模态', VISION: '视觉模型', JEV: 'Jev' }
const stepKindTags = { SMALL: 'primary', MULTIMODAL: 'success', VISION: 'warning', JEV: 'info' }
const stepKindLabel = kind => stepKindLabels[kind] || kind || '—'
const stepKindTagType = kind => stepKindTags[kind] || 'info'
const stepDisplayName = step => step?.models?.length
  ? step.models.map(item => item.modelName).join(step.match === 'ALL' ? ' + ' : ' / ')
  : step?.modelName || step?.modelId || step?.providerId || '—'
const visibleSteps = steps => Array.isArray(steps) ? steps.slice(0, MAX_INLINE_STEPS) : []
const hasJevStep = steps => Array.isArray(steps) && steps.some(step => step?.kind === 'JEV')
const audioLabels = value => Array.isArray(value) ? value.join(', ') : value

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
const cameraStateTone = computed(() => (
  props.camera.state === 'ONLINE' ? 'success' : props.camera.unavailable ? 'warning' : 'muted'
))

// Filter state
const activeCategory = ref(WORKSPACE_CATEGORY_ALL)

// Flows state
const flows = ref([]), flowLoading = ref(false), flowError = ref(''), flowBusyId = ref(null)
const flowRunningCount = computed(() => props.camera.state === 'OFFLINE' ? 0 : flows.value.filter(row => row.state === 'RUNNING').length)

// Audio rules state (scoped to current camera)
const audioRules = ref([]), audioPage = ref(1), audioTotal = ref(0), audioLoading = ref(false), audioError = ref(''), audioBusy = ref(false)
const editingAudio = ref(null), testingAudio = ref(null)
const audioRunningCount = computed(() => audioRules.value.filter(row => audioStateLabel(row) === '运行中').length)

// Unified view computations
const categoryTabs = computed(() => buildCategoryTabs({
  flowCount: flows.value.length,
  flowRunning: flowRunningCount.value,
  audioTotal: audioTotal.value,
  audioRunning: audioRunningCount.value
}))

const allRows = computed(() => buildWorkspaceRows({
  flows: flows.value,
  audioRules: audioRules.value
}))

const visibleRows = computed(() => filterWorkspaceRows(allRows.value, activeCategory.value))

const totalRuleCount = computed(() => categoryTabs.value[0]?.count || 0)

const workspaceSummary = computed(() => summarizeWorkspaceStatus(allRows.value, totalRuleCount.value))

const cameraLoading = ref(false)
const anyLoading = computed(() => cameraLoading.value || flowLoading.value || audioLoading.value)

const activeTableLoading = computed(() => {
  if (activeCategory.value === 'flow') return flowLoading.value
  if (activeCategory.value === 'audio') return audioLoading.value
  return anyLoading.value
})

const visibleErrors = computed(() => {
  const list = []
  const cat = activeCategory.value
  if (flowError.value && (cat === WORKSPACE_CATEGORY_ALL || cat === 'flow')) {
    list.push({ key: 'flow', message: flowError.value, retry: () => loadFlows() })
  }
  if (audioError.value && (cat === WORKSPACE_CATEGORY_ALL || cat === 'audio')) {
    list.push({ key: 'audio', message: translateUiMessage(audioError.value), retry: () => loadAudioRules() })
  }
  return list
})

const emptyTitle = computed(() => {
  if (activeCategory.value === 'flow') return '暂无检测流程'
  if (activeCategory.value === 'audio') return '暂无音频监听规则'
  return '暂无检测规则'
})

const emptySubtitle = computed(() => {
  if (activeCategory.value === 'flow') return '支持串联视觉模型并配置过线或区域触发条件'
  if (activeCategory.value === 'audio') return '支持语音唤醒、声音分类与声纹识别，可实时监听或上传测试'
  return '可新建视觉检测流程，或为当前摄像机添加音频监听规则'
})

const detailFlow = ref(null)

function paused(row) {
  return row.raw.enabled && (row.raw.state === 'PAUSED_OFFLINE' || row.raw.runtimeState === 'PAUSED_OFFLINE' ||
    props.camera.state === 'OFFLINE')
}
function rowStatusText(row) {
  if (paused(row)) return '离线暂停'
  if (row.category === 'audio') return audioStateLabel(row.raw)
  return states[row.raw.state] || row.raw.state || '等待应用'
}

function rowTone(row) {
  return paused(row) ? 'muted' : ruleStatusTone(row.category, row.raw)
}

function rowStatusNote(row) {
  if (paused(row)) return translatePhrase('设备上线后自动恢复')
  if (row.category === 'audio') {
    return row.raw.runtimeMessage ? translateUiMessage(row.raw.runtimeMessage) : ''
  }
  return row.raw.message ? translateUiMessage(row.raw.message) : ''
}

const identity = authManager.getIdentitySnapshot()
let disposed = false, flowSeq = 0, audioSeq = 0, timer, audioPolling = false
const isCurrent = () => !disposed && authManager.isIdentityCurrent(identity)

let cameraSeq = 0, cameraPending = false
async function loadCamera(background = false) {
  if (!isCurrent() || (background && cameraPending)) return
  const seq = ++cameraSeq
  const { protocol } = props.camera
  const id = String(props.camera.id)
  const targetKey = cameraKey(props.camera)
  const current = () => seq === cameraSeq && isCurrent() && cameraKey(props.camera) === targetKey
  cameraPending = true
  if (!background) cameraLoading.value = true
  try {
    const rows = await cloudDevice.cameraDetails(protocol, [id])
    if (!current()) return
    // WVP scopes the lookup by protocol and may omit it from individual rows.
    const detail = rows.find(row => row && String(row.id) === id && (!row.protocol || row.protocol === protocol))
    emit('update:camera', detail
      ? { ...props.camera, ...detail, protocol, id, state: detail.state ?? null, unavailable: false }
      : { protocol, id, state: null, unavailable: true })
  } catch {
    if (current()) emit('update:camera', { ...props.camera, state: null })
  } finally {
    if (seq === cameraSeq) {
      cameraPending = false
      cameraLoading.value = false
    }
  }
}

function openAudioCreate() {
  if (!canCreate.value) return
  editingAudio.value = { sourceMode: 'CAMERA' }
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

async function loadAudioRules(background = false) {
  const seq = ++audioSeq
  if (!background) audioLoading.value = true
  try {
    const data = await audioMonitor.rules({
      page: audioPage.value,
      size: 20,
      protocol: props.camera.protocol,
      deviceRowId: String(props.camera.id)
    })
    if (seq !== audioSeq || !isCurrent()) return
    audioError.value = ''
    audioTotal.value = Number(data?.total || 0)
    audioRules.value = Array.isArray(data?.records) ? data.records : []
  } catch (reason) {
    if (seq === audioSeq && isCurrent()) audioError.value = cloudError(reason)
  } finally {
    if (seq === audioSeq) audioLoading.value = false
  }
}

function handleAudioPageChange(nextPage) {
  if (typeof nextPage === 'number' && nextPage > 0) audioPage.value = nextPage
  loadAudioRules()
}

function handleAudioSaved() {
  if (editingAudio.value?.id == null) audioPage.value = 1
  editingAudio.value = null
  loadAudioRules()
}

async function toggleAudio(row) {
  if (audioBusy.value || !isCurrent()) return
  audioBusy.value = true
  try {
    await audioMonitor.toggle(row)
    if (isCurrent()) await loadAudioRules()
  } catch (reason) {
    if (!['cancel', 'close'].includes(reason) && isCurrent()) audioError.value = cloudError(reason)
  } finally {
    if (!disposed) audioBusy.value = false
  }
}

async function removeAudio(row) {
  if (audioBusy.value || !isCurrent()) return
  audioBusy.value = true
  try {
    await ElMessageBox.confirm(
      translatePhrase('确认删除此监听规则？') + ' ' + row.name,
      translatePhrase('删除'),
      {
        type: 'warning',
        confirmButtonText: translatePhrase('删除'),
        cancelButtonText: translatePhrase('取消'),
        confirmButtonClass: 'el-button--danger'
      }
    )
    if (!isCurrent()) return
    await audioMonitor.remove(row.id)
    if (audioRules.value.length === 1 && audioPage.value > 1) audioPage.value--
    ElMessage.success(translatePhrase('规则已删除'))
    if (isCurrent()) await loadAudioRules()
  } catch (reason) {
    if (!['cancel', 'close'].includes(reason) && isCurrent()) audioError.value = cloudError(reason)
  } finally {
    if (!disposed) audioBusy.value = false
  }
}

function handleAudioEvent(eventId) {
  router.push({ path: '/event-management', query: { eventId: String(eventId), from: 'audio-monitor' } })
}

function refreshAll() {
  loadCamera()
  loadFlows()
  loadAudioRules()
}

function pollWorkspace() {
  if (globalThis.document?.hidden || props.flowEditorOpen) return
  loadCamera(true)
  if (!flowBusyId.value) loadFlows(true)
  if (!audioBusy.value && !editingAudio.value && !testingAudio.value && !audioLoading.value && !audioError.value && !audioPolling) {
    audioPolling = true
    loadAudioRules(true).finally(() => { audioPolling = false })
  }
}

watch(() => cameraKey(props.camera), () => {
  flowSeq++
  audioSeq++
  activeCategory.value = WORKSPACE_CATEGORY_ALL
  flows.value = []
  audioRules.value = []
  audioTotal.value = 0
  audioPage.value = 1
  flowError.value = ''
  audioError.value = ''
  editingAudio.value = null
  testingAudio.value = null
  refreshAll()
})

onMounted(() => {
  refreshAll()
  timer = setInterval(pollWorkspace, 10000)
})

onUnmounted(() => {
  disposed = true
  flowSeq++
  audioSeq++
  clearInterval(timer)
})

defineExpose({
  configuredSteps: computed(() => flows.value.flatMap(flow => flow.steps || [])),
  reloadFlows: () => loadFlows(),
  refreshAll
})
</script>

<style scoped>
.camera-workspace {
  min-width: 0;
  font-size: 14px;
}
.workspace-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  padding: 6px 0 16px;
  margin-bottom: 16px;
  border-bottom: 1px solid #edf1f7;
}
.workspace-identity {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 10px;
  min-width: 0;
  flex: 1 1 380px;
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
  height: 28px;
  background: #dce3ee;
  flex: none;
}
.identity-main {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 3px;
  min-width: 0;
}
.identity-top {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  min-width: 0;
}
.camera-name {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  line-height: 1.3;
  color: #1f2329;
  max-width: 340px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.protocol-pill {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 9px;
  border-radius: 6px;
  background: #eef4ff;
  color: #3b6fd8;
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
}
.camera-state-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 22px;
  padding: 0 9px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
}
.camera-state-pill.is-success {
  background: #ecfdf5;
  color: #059669;
}
.camera-state-pill.is-warning {
  background: #fffbeb;
  color: #b45309;
}
.camera-state-pill.is-muted {
  background: #f1f5f9;
  color: #64748b;
}
.status-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex: none;
  background: currentColor;
}
.camera-id {
  font-size: 12px;
  line-height: 1.35;
  color: #6b778c;
  font-variant-numeric: tabular-nums;
  max-width: 320px;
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
.workspace-alert {
  margin-bottom: 12px;
}
.workspace-errors {
  display: flex;
  flex-direction: column;
}
.workspace-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  margin-bottom: 14px;
}
.segmented {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 3px;
  padding: 3px;
  border-radius: 9px;
  background: #f1f4f9;
  border: 1px solid #e4eaf3;
}
.segmented-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 30px;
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
  background: rgba(255, 255, 255, 0.65);
}
.segmented-item.is-active {
  background: #ffffff;
  color: #1f2329;
  font-weight: 600;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
}
.segmented-running-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #10b981;
  flex: none;
}
.segmented-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 19px;
  height: 18px;
  padding: 0 6px;
  border-radius: 999px;
  background: #e3ecfc;
  color: #2563eb;
  font-size: 11.5px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  line-height: 1;
}
.segmented-count.is-zero {
  background: #e6ebf2;
  color: #7c889b;
}
.segmented-count.is-active:not(.is-zero) {
  background: #eaf2ff;
  color: #2563eb;
}
.workspace-summary {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  font-size: 13px;
  color: #64748b;
  font-variant-numeric: tabular-nums;
}
.summary-running {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: #059669;
  font-weight: 500;
}
.summary-sep {
  color: #cbd5e1;
}
.summary-muted {
  color: #8a94a6;
}
.table-shell {
  border: 1px solid #e6ebf2;
  border-radius: 10px;
  background: #ffffff;
  overflow: hidden;
}
.unified-table {
  width: 100%;
  --el-table-bg-color: #ffffff;
  --el-table-tr-bg-color: #ffffff;
  --el-table-row-hover-bg-color: #f8fafd;
  --td-min-height: 0;
}
.unified-table :deep(.el-table__inner-wrapper::before) {
  display: none;
}
.unified-table :deep(th.el-table__cell) {
  background: #f8fafd !important;
  color: #5b677a !important;
  font-size: 12.5px !important;
  font-weight: 600 !important;
  padding: 8px 0 !important;
  border-bottom: 1px solid #eaedf3;
}
.unified-table :deep(th.el-table__cell .cell) {
  min-height: 22px !important;
  font-size: 12.5px !important;
  font-weight: 600 !important;
  color: #5b677a !important;
}
.unified-table :deep(th.is-right .cell) {
  justify-content: flex-end;
  text-align: right;
}
.unified-table :deep(td.el-table__cell) {
  padding: 15px 0 !important;
  vertical-align: middle;
  border-bottom: 1px solid #eef2f7;
  background-color: #ffffff;
}
.unified-table :deep(tr:last-child td.el-table__cell) {
  border-bottom: 0;
}
.unified-table :deep(th.el-table__cell:first-child .cell),
.unified-table :deep(td.el-table__cell:first-child .cell) {
  padding-left: 16px;
}
.unified-table :deep(th.el-table__cell:last-child .cell),
.unified-table :deep(td.el-table__cell:last-child .cell) {
  padding-right: 16px;
}
.unified-table :deep(.el-table__body .cell) {
  display: block;
  min-height: 0;
}
.rule-cell {
  display: grid;
  grid-template-columns: 52px minmax(0, 1fr);
  align-items: start;
  gap: 12px;
  min-width: 0;
}
.type-pill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 52px;
  height: 24px;
  margin-top: 1px;
  border-radius: 6px;
  font-size: 12px;
  font-weight: 600;
  line-height: 1;
  white-space: nowrap;
}
.type-pill--flow {
  background: #eef2ff;
  color: #4f46e5;
  border: 1px solid rgba(99, 102, 241, 0.2);
}
.type-pill--audio {
  background: #f5f3ff;
  color: #7c3aed;
  border: 1px solid rgba(124, 58, 237, 0.2);
}
.rule-body {
  min-width: 0;
}
.row-title {
  display: block;
  color: #1f2329;
  font-weight: 600;
  font-size: 14px;
  line-height: 1.45;
  overflow-wrap: anywhere;
}
.row-meta {
  display: block;
  margin-top: 4px;
  font-size: 12px;
  line-height: 1.45;
  color: #6b778c;
}
.row-meta--jev {
  color: #6d28d9;
}
.meta-sep {
  margin: 0 5px;
  color: #cbd5e1;
}
.config-primary {
  font-size: 13.5px;
  font-weight: 500;
  line-height: 1.45;
  color: #1f2329;
  overflow-wrap: anywhere;
}
.config-muted {
  font-size: 13px;
  color: #8a94a6;
}
.flow-node-meta {
  margin-top: 5px;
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
.status-cell {
  --status-fg: #64748b;
  --status-bg: #f1f5f9;
  --status-note-bg: #f8fafc;
  --status-note-border: #cbd5e1;
  display: flex;
  flex-direction: column;
  align-items: stretch;
  gap: 6px;
  min-width: 0;
}
.status-cell.is-success {
  --status-fg: #059669;
  --status-bg: #ecfdf5;
  --status-note-bg: #f3fbf7;
  --status-note-border: #6ee7b7;
}
.status-cell.is-primary {
  --status-fg: #2563eb;
  --status-bg: #eff6ff;
  --status-note-bg: #f5f8ff;
  --status-note-border: #93c5fd;
}
.status-cell.is-warning {
  --status-fg: #b45309;
  --status-bg: #fffbeb;
  --status-note-bg: #fffcf2;
  --status-note-border: #fcd34d;
}
.status-cell.is-danger {
  --status-fg: #dc2626;
  --status-bg: #fef2f2;
  --status-note-bg: #fff7f7;
  --status-note-border: #fca5a5;
}
.status-cell > .status-pill {
  align-self: flex-start;
  max-width: 100%;
}
.status-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 24px;
  padding: 0 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
  min-width: 0;
  background: var(--status-bg);
  color: var(--status-fg);
}
.status-pill > span:last-child {
  overflow: hidden;
  text-overflow: ellipsis;
}
.status-note {
  display: -webkit-box;
  -webkit-box-orient: vertical;
  -webkit-line-clamp: 2;
  line-clamp: 2;
  overflow: hidden;
  padding: 5px 8px;
  border-left: 2px solid var(--status-note-border);
  border-radius: 0 6px 6px 0;
  background: var(--status-note-bg);
  font-size: 12px;
  line-height: 1.5;
  color: #5b6577;
  overflow-wrap: anywhere;
  cursor: default;
}
.row-actions {
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  gap: 4px;
  white-space: nowrap;
}
.row-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}
.workspace-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 56px 24px;
  text-align: center;
}
.workspace-empty-icon {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 48px;
  height: 48px;
  margin-bottom: 4px;
  border-radius: 12px;
  background: #f1f5f9;
  color: #64748b;
}
.workspace-empty-title {
  font-size: 15px;
  font-weight: 600;
  color: #1f2329;
  line-height: 1.4;
}
.workspace-empty-desc {
  margin: 0;
  max-width: 420px;
  font-size: 13px;
  line-height: 1.6;
  color: #64748b;
}
.workspace-empty-actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  justify-content: center;
  gap: 10px;
  margin-top: 12px;
}
.workspace-empty-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}
.table-footer {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  padding: 10px 16px;
  border-top: 1px solid #eef2f7;
  background: #fafcfe;
}
.table-footer--hint {
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 16px;
  font-size: 12.5px;
  color: #64748b;
}
/* Flow chain node pills */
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
  height: 25px;
  padding: 0 9px;
  border-radius: 6px;
  background: #f5f8fc;
  border: 1px solid #dfe7f2;
  color: #1f2329;
  font-size: 12px;
  line-height: 1;
  max-width: 224px;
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
</style>

<style>
.status-note-tooltip.el-popper {
  max-width: 320px;
  line-height: 1.6;
}
</style>
