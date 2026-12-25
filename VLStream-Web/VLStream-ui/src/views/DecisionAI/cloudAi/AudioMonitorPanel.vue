<template>
  <section class="audio-monitor">
    <div class="status-bar">
      <div class="tools" v-loading="runtimeLoading">
        <el-tag :type="runtime.ready ? 'success' : 'warning'">
          {{ $tp(runtime.ready ? 'CPU 引擎就绪' : 'CPU 引擎未就绪') }}
        </el-tag>
        <el-tag v-for="(label, key) in capabilities" :key="key" effect="plain"
          :type="runtime.capabilities?.[key] ? 'success' : 'info'">
          {{ runtime.capabilities?.[key] ? '✓' : '–' }} {{ $tp(label) }}
        </el-tag>
      </div>
      <div class="tools">
        <el-button :icon="Refresh" :loading="loading || runtimeLoading" @click="refresh">{{ $tp('刷新') }}</el-button>
        <el-button type="primary" :icon="Plus" @click="editing = {}">{{ $tp('新增音频监听规则') }}</el-button>
      </div>
    </div>
    <small v-if="runtime.missing?.length">{{ runtime.missing.join(', ') }}</small>
    <el-alert v-if="runtimeError || error" :title="translateUiMessage(error || runtimeError)" type="error" :closable="false" />
    <el-tabs v-model="tab">
      <el-tab-pane name="rules" :label="$tp('监听规则')" />
      <el-tab-pane name="events" :label="$tp('音频告警事件')" />
    </el-tabs>
    <el-table v-if="tab === 'rules'" v-loading="loading" :data="rules" row-key="id" stripe>
      <el-table-column prop="name" :label="$tp('规则名称')" min-width="115" />
      <el-table-column :label="$tp('来源')" min-width="110">
        <template #default="{ row }">
          {{ $tp(row.sourceMode === 'CAMERA' ? '摄像机音轨' : '模拟测试') }}
          <small v-if="row.camera">{{ row.camera.name || row.camera.deviceId }}</small>
        </template>
      </el-table-column>
      <el-table-column :label="$tp('算法模型')" min-width="140">
        <template #default="{ row }">
          <el-tag size="small" effect="plain">{{ $tp(getTaskTypeLabel(row.taskType)) }}</el-tag>
          <small>{{ row.model?.modelName || row.model?.name || row.modelId }}</small>
        </template>
      </el-table-column>
      <el-table-column :label="$tp('规则摘要')" min-width="140">
        <template #default="{ row }">
          <span v-if="row.taskType === 'speech_wakeup'" data-i18n-ignore>{{ row.keywordsText }}</span>
          <template v-else>
            {{ labels(row.targetLabels) || $tp('全部类别') }}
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
      <el-table-column :label="$tp('操作')" :width="currentLocale.startsWith('zh') ? 235 : 284">
        <template #default="{ row }">
          <div class="actions">
            <el-button link type="primary" :disabled="busy" @click="testing = row">{{ $tp('测试触发') }}</el-button>
            <el-button link type="primary" :disabled="busy" @click="mutate(row, false)">{{ $tp(row.enabled ? '停用' : '启用') }}</el-button>
            <el-button link type="primary" :disabled="busy" @click="editing = row">{{ $tp('编辑') }}</el-button>
            <el-button link type="danger" :disabled="busy" @click="mutate(row, true)">{{ $tp('删除') }}</el-button>
          </div>
        </template>
      </el-table-column>
    </el-table>
    <template v-else>
      <div class="tools search">
        <el-input v-model="query" :placeholder="$tp('规则名称 / 设备名称 / 关键词')" clearable
          @clear="search" @keyup.enter="search" />
        <el-button type="primary" @click="search">{{ $tp('搜索') }}</el-button>
      </div>
      <el-table v-loading="loading" :data="events" row-key="id" stripe>
        <el-table-column :label="$tp('录音证据')" min-width="236">
          <template #default="{ row }">
            <audio v-if="row.audioUrl" controls preload="none" :src="row.audioUrl" />
            <span v-else>—</span>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('关键词 / 类别')" min-width="105">
          <template #default="{ row }">{{ row.matchedLabel }}<small>{{ formatConfidence(row.confidence) }}</small></template>
        </el-table-column>
        <el-table-column :label="$tp('设备 / 模型')" min-width="115">
          <template #default="{ row }">
            {{ row.deviceName || row.deviceId || row.ruleName }}
            <small>{{ row.modelName || row.detail?.modelName || row.modelId }}</small>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('来源')" min-width="96">
          <template #default="{ row }">
            <el-tag size="small" :type="row.triggerSource === 'STREAM' ? 'primary' : 'info'">
              {{ $tp(row.triggerSource === 'STREAM' ? '实时流' : '测试触发') }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('触发时间')" min-width="122">
          <template #default="{ row }">{{ formatTime(row.detectedAt, currentLocale) }}</template>
        </el-table-column>
        <el-table-column :label="$tp('状态')" min-width="85">
          <template #default="{ row }">{{ $tp(eventStates[String(row.eventStatus).toLowerCase()] || row.eventStatus || '—') }}</template>
        </el-table-column>
        <el-table-column :label="$tp('操作')" :width="currentLocale.startsWith('zh') ? 170 : 232">
          <template #default="{ row }">
            <div class="actions">
              <el-button link type="primary" @click="evidenceId = row.id || row.eventId">{{ $tp('查看证据') }}</el-button>
              <el-button link type="primary" :disabled="row.eventId == null" @click="handle(row.eventId)">{{ $tp('前往处置') }}</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </template>
    <el-pagination v-model:current-page="pages[tab]" :total="totals[tab]" :page-size="20" background
      :pager-count="5" layout="total, prev, pager, next" @current-change="load()" />
    <AudioRuleEditor v-if="editing" :rule="editing" :protocols="protocols" @close="editing = null" @saved="saved" />
    <AudioSimulationDialog v-if="testing" :rule="testing" @close="testing = null" @created="pages.events = 1" @handle="handle" />
    <el-dialog :model-value="evidenceId != null" width="min(700px, 94vw)" append-to-body align-center
      :title="$tp('录音证据')" @close="evidenceId = null">
      <AudioMonitorEvidence v-if="evidenceId != null" :event-id="evidenceId" />
    </el-dialog>
  </section>
</template>

<script setup>
import { onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import { currentLocale, translatePhrase, translateUiMessage } from '@/i18n'
import { cloudError } from '@/api/cloudAi'
import { audioMonitor } from '@/api/audioMonitor'
import { audioStateLabel, formatConfidence } from '@/utils/audioMonitor.mjs'
import { getTaskTypeLabel } from '@/utils/algorithmTaxonomy.mjs'
import { formatTime } from './presentation'
import AudioMonitorEvidence from './AudioMonitorEvidence.vue'
import AudioRuleEditor from './AudioRuleEditor.vue'
import AudioSimulationDialog from './AudioSimulationDialog.vue'

defineProps({ protocols: { type: Object, required: true } })
const router = useRouter()
const capabilities = { kws: '关键词唤醒', onnxClassifier: '声音分类', streamDecode: '流式解码' }
const stateColors = { 运行中: 'success', 无音频轨: 'warning', 重连中: 'warning', 异常: 'danger' }
const eventStates = { pending: '待处理', processing: '处理中', completed: '已完成', closed: '已关闭' }
const labels = value => Array.isArray(value) ? value.join(', ') : value
const runtime = ref({}), runtimeLoading = ref(false), runtimeError = ref('')
const tab = ref('rules'), pages = reactive({ rules: 1, events: 1 }), totals = reactive({ rules: 0, events: 0 })
const rules = ref([]), events = ref([]), query = ref(''), loading = ref(false), error = ref('')
const editing = ref(null), testing = ref(null), evidenceId = ref(null), busy = ref(false)
let requestId = 0, appliedQuery = '', timer, disposed = false, polling = false
async function refresh() {
  load()
  runtimeLoading.value = true
  runtimeError.value = ''
  try {
    runtime.value = await audioMonitor.runtime()
  } catch (reason) {
    runtime.value = {}
    runtimeError.value = cloudError(reason)
  } finally {
    runtimeLoading.value = false
  }
}
async function load(background = false) {
  const request = ++requestId
  const type = tab.value
  const params = { page: pages[type], size: 20 }
  loading.value = !background
  try {
    const data = type === 'rules' ? await audioMonitor.rules(params)
      : await audioMonitor.events({ ...params, search: appliedQuery })
    if (request !== requestId) return
    error.value = ''
    totals[type] = Number(data.total)
    if (type === 'rules') rules.value = data.records
    else events.value = data.records
  } catch (reason) {
    if (request === requestId) error.value = cloudError(reason)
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
  if (editing.value.id == null) pages.rules = 1
  editing.value = null
  if (tab.value !== 'rules') tab.value = 'rules'
  else load()
}
async function mutate(row, remove) {
  if (busy.value) return
  busy.value = true
  try {
    if (remove) {
      await ElMessageBox.confirm(translatePhrase('确认删除此监听规则？') + ' ' + row.name, translatePhrase('删除'), { type: 'warning' })
      if (disposed) return
      await audioMonitor.remove(row.id)
      if (rules.value.length === 1 && pages.rules > 1) pages.rules--
    } else {
      await audioMonitor.toggle(row)
    }
    if (!disposed) await load()
  } catch (reason) {
    if (!['cancel', 'close'].includes(reason)) error.value = cloudError(reason)
  } finally {
    busy.value = false
  }
}
function handle(eventId) {
  router.push({ path: '/event-management', query: { eventId: String(eventId), from: 'audio-monitor' } })
}
watch(tab, () => load())
onMounted(() => {
  refresh()
  timer = setInterval(() => {
    if (tab.value !== 'rules' || editing.value || testing.value || busy.value || loading.value || error.value || polling) return
    polling = true
    load(true).finally(() => { polling = false })
  }, 10000)
})
onBeforeUnmount(() => { disposed = true; requestId++; clearInterval(timer) })
</script>

<style scoped>
.audio-monitor { min-width: 0; }
.status-bar, .tools, .actions { display: flex; align-items: center; flex-wrap: wrap; gap: 10px; }
.status-bar { justify-content: space-between; margin: 0 0 12px; }
.tools .el-button + .el-button, .actions .el-button + .el-button { margin-inline-start: 0; }
.actions { gap: 2px; }
.audio-monitor :deep(.el-table__body .cell) { flex-direction: column; align-items: flex-start; justify-content: center; }
.actions { width: 100%; }
.audio-monitor .actions :deep(.el-button.is-link) {
  max-width: 100%; min-height: 28px; height: auto; line-height: 1.35; white-space: normal; overflow-wrap: anywhere;
}
.audio-monitor :deep(.el-tag) { max-width: 100%; height: auto; min-height: 22px; padding-block: 3px; white-space: normal; line-height: 1.35; }
.audio-monitor :deep(.cell) { white-space: normal; word-break: normal; overflow-wrap: anywhere; }
small { display: block; color: #65758a; font-size: 12px; line-height: 1.5; margin-top: 4px; }
.search { margin: 4px 0 16px; }
.search .el-input { width: min(340px, 100%); }
audio { display: block; width: 100%; height: 36px; }
.el-pagination { justify-content: end; flex-wrap: wrap; margin-top: 18px; }
</style>
