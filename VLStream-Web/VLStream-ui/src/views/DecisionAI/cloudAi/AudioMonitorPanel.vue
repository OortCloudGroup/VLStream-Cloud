<template>
  <section class="audio-monitor" :class="{ 'is-embedded': embedded }">
    <div v-if="mode === 'camera'" class="section-head">
      <div class="section-title-group">
        <h3>{{ $tp('音频监听') }}</h3>
        <span class="section-count">{{ totals.rules }}</span>
        <span v-if="runningCount > 0" class="section-running">
          <span class="section-running-dot" aria-hidden="true"></span>
          {{ $tp('运行中') }} {{ runningCount }}
        </span>
      </div>
    </div>

    <div v-else-if="mode === 'simulation'" class="panel-toolbar">
      <div class="toolbar-left">
        <slot name="toolbar-left" />
      </div>
      <div class="toolbar-right">
        <el-button :icon="Refresh" :loading="loading" @click="load()">{{ $tp('刷新') }}</el-button>
        <el-button type="primary" :icon="Plus" @click="openCreate">{{ $tp('新增模拟音频规则') }}</el-button>
      </div>
    </div>

    <div v-else-if="mode === 'events'" class="panel-toolbar">
      <div class="toolbar-left">
        <slot name="toolbar-left" />
      </div>
      <div class="toolbar-right">
        <el-input
          v-model="query"
          class="search-input"
          :placeholder="$tp('规则名称 / 设备名称 / 关键词')"
          clearable
          @clear="search"
          @keyup.enter="search"
        />
        <el-button type="primary" plain @click="search">{{ $tp('搜索') }}</el-button>
        <el-button :icon="Refresh" :loading="loading" @click="load()">{{ $tp('刷新') }}</el-button>
        <slot name="toolbar-right" />
      </div>
    </div>

    <template v-else>
      <div class="panel-toolbar">
        <el-tabs v-model="tab" class="inline-tabs">
          <el-tab-pane name="rules" :label="$tp('监听规则')" />
          <el-tab-pane name="events" :label="$tp('音频告警事件')" />
        </el-tabs>
        <div class="toolbar-right">
          <el-button :icon="Refresh" :loading="loading" @click="load()">{{ $tp('刷新') }}</el-button>
          <el-button v-if="activeView === 'rules'" type="primary" :icon="Plus" @click="openCreate">
            {{ $tp('新增音频监听规则') }}
          </el-button>
        </div>
      </div>
    </template>

    <el-alert v-if="error" :title="translateUiMessage(error)" type="error" :closable="false" show-icon class="panel-alert">
      <el-button link type="primary" @click="load()">{{ $tp('重试') }}</el-button>
    </el-alert>

    <template v-if="activeView === 'rules'">
      <div v-if="mode === 'camera' && !rules.length && !loading && !error" class="compact-empty">
        <span>{{ $tp('暂无音频监听规则') }}</span>
      </div>
      <div v-else :class="{ 'table-shell': !embedded }">
      <el-table v-loading="loading" :data="rules" row-key="id" stripe class="compact-table">
        <el-table-column prop="name" :label="$tp('规则名称')" min-width="125" />
        <el-table-column v-if="mode === 'all'" :label="$tp('来源')" min-width="115">
          <template #default="{ row }">
            {{ $tp(row.sourceMode === 'CAMERA' ? '摄像机音轨' : '模拟测试') }}
            <small v-if="row.camera" data-i18n-ignore>{{ row.camera.name || row.camera.deviceId }}</small>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('算法模型')" min-width="148">
          <template #default="{ row }">
            <el-tag size="small" effect="plain">{{ $tp(getTaskTypeLabel(row.taskType)) }}</el-tag>
            <small data-i18n-ignore>{{ row.model?.modelName || row.model?.name || row.modelId }}</small>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('规则摘要')" min-width="155">
          <template #default="{ row }">
            <span v-if="row.taskType === 'speech_wakeup'" data-i18n-ignore>{{ row.keywordsText }}</span>
            <template v-else>
              <span data-i18n-ignore>{{ labels(row.targetLabels) || $tp('全部类别') }}</span>
              <small>{{ $tp('置信度') }} ≥ {{ formatConfidence(row.confidence) }}</small>
            </template>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('运行状态')" min-width="135">
          <template #default="{ row }">
            <el-tag :type="stateColors[audioStateLabel(row)] || 'info'" size="small">{{ $tp(audioStateLabel(row)) }}</el-tag>
            <small v-if="row.runtimeMessage">{{ translateUiMessage(row.runtimeMessage) }}</small>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('操作')" :width="currentLocale.startsWith('zh') ? 228 : 276" fixed="right">
          <template #default="{ row }">
            <div class="actions">
              <el-button link type="primary" :disabled="busy" @click="testing = row">{{ $tp('测试触发') }}</el-button>
              <el-button link :type="row.enabled ? 'danger' : 'primary'" :disabled="busy" @click="mutate(row, false)">
                {{ $tp(row.enabled ? '停用' : '启用') }}
              </el-button>
              <el-button link type="primary" :disabled="busy" @click="editing = row">{{ $tp('编辑') }}</el-button>
              <el-button link type="danger" :disabled="busy" @click="mutate(row, true)">{{ $tp('删除') }}</el-button>
            </div>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty :image-size="60" :description="$tp(mode === 'simulation' ? '暂无模拟音频规则，可新增规则后上传音频测试触发' : '暂无音频监听规则')" />
        </template>
      </el-table>
      </div>
    </template>

    <template v-else>
      <div v-if="mode === 'all'" class="tools search">
        <el-input
          v-model="query"
          class="search-input"
          :placeholder="$tp('规则名称 / 设备名称 / 关键词')"
          clearable
          @clear="search"
          @keyup.enter="search"
        />
        <el-button type="primary" plain @click="search">{{ $tp('搜索') }}</el-button>
      </div>
      <div :class="{ 'table-shell': !embedded }">
      <el-table v-loading="loading" :data="events" row-key="id" stripe class="compact-table">
        <el-table-column :label="$tp('录音证据')" min-width="228">
          <template #default="{ row }">
            <audio v-if="row.audioUrl" controls preload="none" :src="row.audioUrl" />
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('关键词 / 类别')" min-width="110">
          <template #default="{ row }">
            <span data-i18n-ignore>{{ row.matchedLabel || '—' }}</span>
            <small>{{ formatConfidence(row.confidence) }}</small>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('设备 / 模型')" min-width="135">
          <template #default="{ row }">
            <span data-i18n-ignore>{{ row.deviceName || row.deviceId || row.ruleName }}</span>
            <small data-i18n-ignore>{{ row.modelName || row.detail?.modelName || row.modelId }}</small>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('来源')" width="96">
          <template #default="{ row }">
            <el-tag size="small" :type="row.triggerSource === 'STREAM' ? 'primary' : 'info'">
              {{ $tp(row.triggerSource === 'STREAM' ? '实时流' : '测试触发') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('触发时间')" width="166">
          <template #default="{ row }">
            <span class="time-text">{{ formatTime(row.detectedAt, currentLocale) }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('状态')" width="92">
          <template #default="{ row }">
            {{ $tp(eventStates[String(row.eventStatus).toLowerCase()] || row.eventStatus || '—') }}
          </template>
        </el-table-column>
        <el-table-column :label="$tp('操作')" :width="currentLocale.startsWith('zh') ? 168 : 226" fixed="right">
          <template #default="{ row }">
            <div class="actions">
              <el-button link type="primary" @click="evidenceId = row.id || row.eventId">{{ $tp('查看证据') }}</el-button>
              <el-button link type="primary" :disabled="row.eventId == null" @click="handle(row.eventId)">{{ $tp('前往处置') }}</el-button>
            </div>
          </template>
        </el-table-column>
        <template #empty>
          <el-empty :image-size="60" :description="$tp('暂无音频告警事件')" />
        </template>
      </el-table>
      </div>
    </template>

    <div v-if="showPagination" class="panel-pagination">
      <el-pagination
        v-model:current-page="pages[activeView]"
        :total="totals[activeView]"
        :page-size="20"
        background
        :pager-count="5"
        layout="total, prev, pager, next"
        @current-change="load()"
      />
    </div>

    <AudioRuleEditor
      v-if="editing"
      :rule="editing"
      :protocols="protocols"
      :locked-camera="mode === 'camera' ? camera : null"
      :simulation-only="mode === 'simulation'"
      @close="editing = null"
      @saved="saved"
    />
    <AudioSimulationDialog
      v-if="testing"
      :rule="testing"
      @close="testing = null"
      @created="pages.events = 1"
      @handle="handle"
    />
    <el-dialog
      :model-value="evidenceId != null"
      width="min(700px, 94vw)"
      append-to-body
      align-center
      :title="$tp('录音证据')"
      @close="evidenceId = null"
    >
      <AudioMonitorEvidence v-if="evidenceId != null" :event-id="evidenceId" />
    </el-dialog>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import { currentLocale, translatePhrase, translateUiMessage } from '@/i18n'
import { cloudError } from '@/api/cloudAi'
import { audioMonitor } from '@/api/audioMonitor'
import { authManager } from '@/utils/auth'
import { audioStateLabel, formatConfidence } from '@/utils/audioMonitor.mjs'
import { getTaskTypeLabel } from '@/utils/algorithmTaxonomy.mjs'
import { formatTime } from './presentation'
import AudioMonitorEvidence from './AudioMonitorEvidence.vue'
import AudioRuleEditor from './AudioRuleEditor.vue'
import AudioSimulationDialog from './AudioSimulationDialog.vue'

const props = defineProps({
  protocols: { type: Object, required: true },
  mode: { type: String, default: 'all' },
  camera: { type: Object, default: null },
  canCreate: { type: Boolean, default: true },
  embedded: { type: Boolean, default: false }
})
const emit = defineEmits(['summary'])
const router = useRouter()

const stateColors = { 运行中: 'success', 无音频轨: 'warning', 重连中: 'warning', 异常: 'danger' }
const eventStates = { pending: '待处理', processing: '处理中', completed: '已完成', closed: '已关闭' }
const labels = value => Array.isArray(value) ? value.join(', ') : value

const tab = ref('rules')
const activeView = computed(() => {
  if (props.mode === 'events') return 'events'
  if (props.mode === 'camera' || props.mode === 'simulation') return 'rules'
  return tab.value
})
const pages = reactive({ rules: 1, events: 1 })
const totals = reactive({ rules: 0, events: 0 })
const rules = ref([]), events = ref([]), query = ref('')
const loading = ref(false), error = ref('')
const editing = ref(null), testing = ref(null), evidenceId = ref(null), busy = ref(false)
const runningCount = computed(() => rules.value.filter(row => audioStateLabel(row) === '运行中').length)
const showPagination = computed(() => {
  if (props.mode === 'camera') return totals.rules > 20 || pages.rules > 1
  return totals[activeView.value] > 0
})

const identity = authManager.getIdentitySnapshot()
let requestId = 0, appliedQuery = '', timer, disposed = false, polling = false
const isCurrent = () => !disposed && authManager.isIdentityCurrent(identity)

function openCreate() {
  if (props.mode === 'camera') {
    if (!props.canCreate) return
    editing.value = { sourceMode: 'CAMERA' }
    return
  }
  if (props.mode === 'simulation') {
    editing.value = { sourceMode: 'SIMULATION' }
    return
  }
  editing.value = {}
}

async function load(background = false) {
  if (props.mode === 'camera' && !props.camera) {
    rules.value = []
    totals.rules = 0
    return
  }
  const request = ++requestId
  const type = activeView.value
  const params = { page: pages[type], size: 20 }
  if (type === 'rules') {
    if (props.mode === 'camera') {
      params.protocol = props.camera.protocol
      params.deviceRowId = String(props.camera.id)
    } else if (props.mode === 'simulation') {
      params.sourceMode = 'SIMULATION'
    }
  } else if (appliedQuery) {
    params.search = appliedQuery
  }
  loading.value = !background
  try {
    const data = type === 'rules' ? await audioMonitor.rules(params) : await audioMonitor.events(params)
    if (request !== requestId || !isCurrent()) return
    error.value = ''
    const total = Number(data?.total || 0)
    const records = Array.isArray(data?.records) ? data.records : []
    totals[type] = total
    if (type === 'rules') {
      rules.value = records
      emit('summary', { total, running: runningCount.value })
    } else {
      events.value = records
    }
  } catch (reason) {
    if (request === requestId && isCurrent()) error.value = cloudError(reason)
  } finally {
    if (request === requestId) loading.value = false
  }
}

function search() {
  appliedQuery = query.value.trim()
  pages.events = 1
  load()
}

function saved() {
  if (editing.value?.id == null) pages.rules = 1
  editing.value = null
  if (props.mode === 'all' && tab.value !== 'rules') tab.value = 'rules'
  else load()
}

async function mutate(row, remove) {
  if (busy.value || !isCurrent()) return
  busy.value = true
  try {
    if (remove) {
      await ElMessageBox.confirm(
        translatePhrase('确认删除此监听规则？') + ' ' + row.name,
        translatePhrase('删除'),
        { type: 'warning', confirmButtonText: translatePhrase('删除'), cancelButtonText: translatePhrase('取消'), confirmButtonClass: 'el-button--danger' }
      )
      if (!isCurrent()) return
      await audioMonitor.remove(row.id)
      if (rules.value.length === 1 && pages.rules > 1) pages.rules--
      ElMessage.success(translatePhrase('规则已删除'))
    } else {
      await audioMonitor.toggle(row)
    }
    if (isCurrent()) await load()
  } catch (reason) {
    if (!['cancel', 'close'].includes(reason) && isCurrent()) error.value = cloudError(reason)
  } finally {
    if (!disposed) busy.value = false
  }
}

function handle(eventId) {
  router.push({ path: '/event-management', query: { eventId: String(eventId), from: 'audio-monitor' } })
}

watch(tab, () => {
  if (props.mode === 'all') load()
})

watch(
  () => [props.mode, props.camera?.protocol || '', props.camera?.id ?? ''],
  () => {
    requestId++
    error.value = ''
    rules.value = []
    events.value = []
    totals.rules = 0
    totals.events = 0
    pages.rules = 1
    pages.events = 1
    query.value = ''
    appliedQuery = ''
    editing.value = null
    testing.value = null
    evidenceId.value = null
    load()
  }
)

onMounted(() => {
  load()
  timer = setInterval(() => {
    if (globalThis.document?.hidden || editing.value || testing.value || evidenceId.value || busy.value || loading.value || error.value || polling) return
    polling = true
    load(true).finally(() => { polling = false })
  }, 10000)
})

onBeforeUnmount(() => {
  disposed = true
  requestId++
  clearInterval(timer)
})

defineExpose({ load, openCreate })
</script>

<style scoped>
.audio-monitor { min-width: 0; font-size: 14px; }
.section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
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
  color: #1f2329;
  line-height: 1.4;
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
}
.section-running-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #10b981;
}
.panel-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 12px;
  margin-bottom: 12px;
}
.toolbar-left, .toolbar-right, .tools, .actions {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.toolbar-right :deep(.el-button + .el-button),
.tools :deep(.el-button + .el-button),
.actions :deep(.el-button + .el-button) {
  margin-inline-start: 0;
}
.inline-tabs { flex: 1; min-width: 200px; }
.inline-tabs :deep(.el-tabs__header) { margin-bottom: 0; }
.search-input { width: 250px; max-width: 100%; }
.panel-alert { margin: 8px 14px; }
.audio-monitor:not(.is-embedded) .panel-alert { margin: 0 0 12px; }
.compact-empty {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 16px;
  font-size: 13px;
  color: #8a94a6;
}
.table-shell {
  border: 1px solid #e6ebf2;
  border-radius: 8px;
  background: #ffffff;
  overflow: hidden;
}
.compact-table { width: 100%; }
.compact-table :deep(.el-table__inner-wrapper::before) { display: none; }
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
.audio-monitor :deep(.el-table__body .cell) {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  justify-content: center;
  white-space: normal;
  word-break: normal;
  overflow-wrap: anywhere;
}
.actions {
  gap: 2px;
  width: 100%;
  flex-direction: row;
  flex-wrap: nowrap;
}
.audio-monitor .actions :deep(.el-button.is-link) {
  height: 26px;
  padding: 0 6px;
  white-space: nowrap;
}
.audio-monitor :deep(.el-tag) {
  max-width: 100%;
  height: auto;
  min-height: 22px;
  padding-block: 2px;
  line-height: 1.35;
}
small {
  display: block;
  color: #65758a;
  font-size: 12px;
  line-height: 1.45;
  margin-top: 3px;
}
.time-text {
  font-size: 12.5px;
  color: #475569;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.search { margin: 4px 0 12px; }
audio { display: block; width: 100%; height: 34px; }
.panel-pagination {
  display: flex;
  justify-content: flex-end;
  padding: 10px 14px;
  border-top: 1px solid #eef2f7;
}
.audio-monitor:not(.is-embedded) .panel-pagination {
  padding: 14px 0 0;
  border-top: 0;
}
</style>
