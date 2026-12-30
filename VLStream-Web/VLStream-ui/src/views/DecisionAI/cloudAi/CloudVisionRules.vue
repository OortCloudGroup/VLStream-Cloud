<template>
  <section class="vision-rules" :class="{ 'is-workspace': isCameraMode, 'is-empty': isCameraMode && !rows.length && !error }">
    <el-alert v-if="error && !isCameraMode" type="error" :title="error" :closable="false" show-icon>
      <el-button link type="primary" @click="load">{{ $tp('重试') }}</el-button>
    </el-alert>

    <template v-if="source">
      <div v-for="row in rows" :key="row.id" class="square-rule">
        <span>{{ $tp('后台值守') }} · {{ $tp(states[row.state]) }}</span>
        <el-button link type="primary" :disabled="busy" @click="toggle(row)">{{ $tp(row.enabled ? '停用' : '启用') }}</el-button>
        <div data-i18n-ignore>{{ row.prompt }}</div>
        <small><span data-i18n-ignore>{{ row.modelName }}</span> · {{ $tp(inputLabel(row)) }}</small>
        <small class="policy">{{ policy(row) }}</small>
      </div>
    </template>

    <div v-else-if="isCameraMode" class="workspace-panel">
      <div class="section-head">
        <div class="section-title-group">
          <h3>{{ $tp('大模型检测') }}</h3>
          <span class="section-count">{{ rows.length }}</span>
          <span v-if="runningCount > 0" class="section-running">
            <span class="section-running-dot" aria-hidden="true"></span>
            {{ $tp('检测中') }} {{ runningCount }}
          </span>
        </div>
      </div>

      <el-alert v-if="error" type="error" :title="error" :closable="false" show-icon class="section-alert">
        <el-button link type="primary" @click="load">{{ $tp('重试') }}</el-button>
      </el-alert>

      <el-table v-if="rows.length" v-loading="loading" class="rule-card-table" :data="rows" row-key="id" stripe>
        <el-table-column :label="$tp('告警条件')" min-width="240">
          <template #default="{ row }">
            <div class="vision-prompt" data-i18n-ignore>{{ row.prompt }}</div>
            <small>
              {{ policy(row) }}
              <span class="origin-sep" aria-hidden="true">·</span>
              {{ $tp(row.origin === 'SQUARE' ? '视频广场' : '云端智能') }}
            </small>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('推理模型')" min-width="155">
          <template #default="{ row }">
            <span data-i18n-ignore>{{ row.modelName }}</span>
            <small>{{ $tp(inputLabel(row)) }}</small>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('状态')" min-width="165">
          <template #default="{ row }">
            <el-tag size="small" :type="row.state === 'RUNNING' ? 'success' : row.state === 'ERROR' ? 'danger' : 'info'">
              {{ $tp(states[row.state] || row.state) }}
            </el-tag>
            <small v-if="row.message" data-i18n-ignore>{{ row.message }}</small>
            <small v-if="row.lastCheck">{{ new Date(Number(row.lastCheck)).toLocaleString() }}</small>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('操作')" width="232" fixed="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button link type="primary" :icon="VideoPlay" @click="preview = row">{{ $tp('播放') }}</el-button>
              <el-button link type="primary" :disabled="busy" @click="editing = row">{{ $tp('编辑') }}</el-button>
              <el-button link :type="row.enabled ? 'danger' : 'primary'" :disabled="busy || row.state === 'STOPPING'" @click="toggle(row)">
                {{ $tp(row.enabled ? '停用' : '启用') }}
              </el-button>
              <el-button link type="danger" :disabled="busy" @click="remove(row)">{{ $tp('删除') }}</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <div v-else-if="rows.length || showEmpty" class="rule-card rule-card--vision">
      <div class="section-head">
        <div class="section-title-group">
          <h3>{{ $tp('大模型检测') }}</h3>
          <span class="section-count">{{ rows.length }}</span>
          <span v-if="runningCount > 0" class="section-running">
            <span class="section-running-dot" aria-hidden="true"></span>
            {{ $tp('检测中') }} {{ runningCount }}
          </span>
        </div>
      </div>

      <el-table v-if="rows.length" class="rule-card-table" :data="rows" row-key="id" stripe>
        <el-table-column :label="$tp('摄像机')" min-width="150">
          <template #default="{ row }">{{ row.camera.name }}<small>{{ row.camera.protocol }} · {{ $tp(row.origin === 'SQUARE' ? '视频广场' : '云端智能') }}</small></template>
        </el-table-column>
        <el-table-column :label="$tp('告警条件')" min-width="220">
          <template #default="{ row }"><div class="vision-prompt" data-i18n-ignore>{{ row.prompt }}</div><small>{{ policy(row) }}</small></template>
        </el-table-column>
        <el-table-column :label="$tp('推理模型')" min-width="150">
          <template #default="{ row }"><span data-i18n-ignore>{{ row.modelName }}</span><small>{{ $tp(inputLabel(row)) }}</small></template>
        </el-table-column>
        <el-table-column :label="$tp('状态')" min-width="175">
          <template #default="{ row }">
            <el-tag size="small" :type="row.state === 'RUNNING' ? 'success' : row.state === 'ERROR' ? 'danger' : 'info'">{{ $tp(states[row.state]) }}</el-tag>
            <small v-if="row.message" data-i18n-ignore>{{ row.message }}</small>
            <small v-if="row.lastCheck">{{ new Date(Number(row.lastCheck)).toLocaleString() }}</small>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('操作')" width="236" fixed="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button link type="primary" :icon="VideoPlay" @click="preview = row">{{ $tp('播放') }}</el-button>
              <el-button link type="primary" :disabled="busy" @click="editing = row">{{ $tp('编辑') }}</el-button>
              <el-button link :type="row.enabled ? 'danger' : 'primary'" :disabled="busy || row.state === 'STOPPING'" @click="toggle(row)">{{ $tp(row.enabled ? '停用' : '启用') }}</el-button>
              <el-button link type="danger" :disabled="busy" @click="remove(row)">{{ $tp('删除') }}</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <div v-else class="compact-empty">
        <span>{{ $tp('暂无大模型检测规则') }}</span>
      </div>
    </div>

    <CloudDetectionPlayback
      v-if="preview"
      :key="preview.id"
      :row="preview"
      engine="vision"
      :status="states[preview.state]"
      :status-error="!!error"
      @close="preview = null"
      @evidence="emit('evidence', $event)"
    />
    <el-dialog
      :model-value="!!editing"
      width="min(520px,94vw)"
      :title="$tp('大模型检测')"
      align-center
      :close-on-click-modal="false"
      :close-on-press-escape="!busy"
      :show-close="!busy"
      @close="editing = null"
    >
      <CloudVisionEditor v-if="editing" :row="editing" @busy="busy = $event" @saved="editing = null; load()" />
    </el-dialog>
  </section>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { translatePhrase as t } from '@/i18n'
import { cloudDevice } from '@/api/cloudDevice'
import { cloudError } from '@/api/cloudAi'
import { authManager } from '@/utils/auth'
import { VideoPlay } from '@element-plus/icons-vue'
import CloudDetectionPlayback from './CloudDetectionPlayback.vue'
import CloudVisionEditor from './CloudVisionEditor.vue'

const props = defineProps({
  source: Object,
  camera: Object,
  showEmpty: {
    type: Boolean,
    default: false
  }
})
const emit = defineEmits(['summary', 'evidence'])
const preview = ref(null)

const rows = ref([]), editing = ref(null), busy = ref(false), loading = ref(false), error = ref('')
const states = {
  DISABLED: '已停用',
  QUEUED: '待启动',
  CONNECTING: '正在连接视频源',
  RUNNING: '检测中',
  UNCERTAIN: '证据不足',
  ERROR: '异常，等待重试',
  STOPPING: '停止中'
}
let timer, sequence = 0, disposed = false
const identity = authManager.getIdentitySnapshot()
const isCurrent = () => !disposed && authManager.isIdentityCurrent(identity)
const isCameraMode = computed(() => !props.source && Boolean(props.camera))
const runningCount = computed(() => rows.value.filter(row => row.state === 'RUNNING').length)
const inputLabel = row => row.inputMode === 'VIDEO' ? '无声短片' : row.inputMode === 'FRAMES' ? '连续多帧' : '持续分析'

function policy(row) {
  const threshold = t('告警阈值 {percent}%', { percent: row.confidencePercent ?? 80 })
  if (row.inputMode !== 'FRAMES') return threshold
  const cadence = row.targetIntervalMs > 0 ? t('目标间隔 {seconds} 秒', { seconds: row.targetIntervalMs / 1000 }) : t('自动送检')
  return threshold + ' · ' + cadence
}

function notifySummary() {
  emit('summary', { total: rows.value.length, running: runningCount.value })
}

function filterRows(data) {
  const list = Array.isArray(data) ? data : []
  if (props.source) {
    return list.filter(row => row.camera?.protocol === props.source.protocol &&
      String(row.camera?.deviceRowId) === String(props.source.rowId))
  }
  if (props.camera) {
    return list.filter(row => row.camera?.protocol === props.camera.protocol &&
      String(row.camera?.deviceRowId) === String(props.camera.id))
  }
  return list
}

async function load(background = false) {
  const seq = ++sequence
  if (!background) loading.value = true
  try {
    const data = await cloudDevice.visionRules()
    if (seq !== sequence || !isCurrent()) return
    rows.value = filterRows(data)
    if (preview.value) preview.value = rows.value.find(row => row.id === preview.value.id) || null
    error.value = ''
    notifySummary()
  } catch (e) {
    if (seq === sequence && isCurrent()) error.value = cloudError(e)
  } finally {
    if (seq === sequence) loading.value = false
  }
}

async function toggle(row) {
  if (busy.value || !isCurrent()) return
  busy.value = true
  try {
    await ElMessageBox.confirm(t(row.enabled ? '停用这条后台检测规则？' : row.providerId === '-1' ?
      '启用这条免费视觉检测规则？' : '启用后会持续发送画面给所选模型，可能产生费用。'), t('大模型检测'),
      { confirmButtonText: t('确认'), cancelButtonText: t('取消') })
    if (!isCurrent()) return
    await cloudDevice.changeVision(row, { enabled: !row.enabled })
    if (isCurrent()) await load()
  } catch (e) {
    if (!['cancel', 'close'].includes(e) && isCurrent()) error.value = cloudError(e)
  } finally {
    if (!disposed) busy.value = false
  }
}

async function remove(row) {
  if (busy.value || !isCurrent()) return
  busy.value = true
  try {
    const notice = row.enabled || row.state === 'STOPPING'
      ? '删除后将自动停用该大模型检测规则，历史告警与证据仍会保留，是否继续？'
      : '删除该大模型检测规则？历史告警与证据仍会保留。'
    await ElMessageBox.confirm(t(notice), t('删除规则'), {
      confirmButtonText: t('删除'),
      cancelButtonText: t('取消'),
      type: 'warning',
      confirmButtonClass: 'el-button--danger'
    })
    if (!isCurrent()) return
    await cloudDevice.deleteVision(row)
    if (preview.value?.id === row.id) preview.value = null
    ElMessage.success(t('规则已删除'))
    if (isCurrent()) await load()
  } catch (e) {
    if (!['cancel', 'close'].includes(e) && isCurrent()) error.value = cloudError(e)
  } finally {
    if (!disposed) busy.value = false
  }
}

watch(
  () => props.source
    ? `s:${props.source.protocol}:${props.source.rowId}`
    : props.camera
      ? `c:${props.camera.protocol}:${props.camera.id}`
      : '',
  () => {
    sequence++
    rows.value = []
    preview.value = null
    editing.value = null
    error.value = ''
    load()
  }
)

onMounted(() => {
  load()
  timer = setInterval(() => {
    if (!busy.value && !editing.value && !globalThis.document?.hidden) load(true)
  }, 10000)
})
onUnmounted(() => {
  disposed = true
  clearInterval(timer)
  sequence++
})
defineExpose({ load })
</script>

<style scoped>
.vision-rules { overflow-wrap: anywhere; font-size: 14px; }
.rule-card {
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
.section-alert { margin: 8px 14px; }
.compact-empty {
  padding: 12px 16px;
  font-size: 13px;
  color: #8a94a6;
}
.rule-card-table { width: 100%; }
.rule-card-table :deep(.el-table__inner-wrapper::before) { display: none; }
.rule-card-table :deep(th.el-table__cell) {
  background: #f8fafd;
  color: #5b677a;
  font-size: 12.5px;
  font-weight: 600;
  padding: 8px 0;
}
.rule-card-table :deep(td.el-table__cell) {
  padding: 9px 0;
  vertical-align: top;
}
.row-actions {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  white-space: nowrap;
}
.row-actions :deep(.el-button + .el-button) { margin-left: 0; }
.vision-prompt {
  line-height: 1.45;
  color: #1f2329;
}
.origin-sep { margin: 0 4px; color: #cbd5e1; }
.square-rule .policy { display: block; }
small { color: var(--el-text-color-secondary); font-size: 12px; }
.el-table small { display: block; line-height: 1.45; margin-top: 3px; }
.vision-rules :deep(.el-table__body .cell:has(>small)) { display: block; }
.square-rule { padding: 8px 0; border-top: 1px solid #dce4f1; font-size: 13px; }
.square-rule span { color: var(--el-color-primary); margin-right: 10px; }
</style>
