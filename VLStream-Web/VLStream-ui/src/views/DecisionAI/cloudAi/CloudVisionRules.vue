<template>
  <section class="vision-rules">
    <el-alert v-if="error" type="error" :title="error" :closable="false" show-icon />
    <template v-if="source">
      <div v-for="row in rows" :key="row.id" class="square-rule">
        <span>{{ $tp('后台值守') }} · {{ $tp(states[row.state]) }}</span>
        <el-button link type="primary" :disabled="busy" @click="toggle(row)">{{ $tp(row.enabled ? '停用' : '启用') }}</el-button>
        <div data-i18n-ignore>{{ row.prompt }}</div>
        <small><span data-i18n-ignore>{{ row.modelName }}</span> · {{ $tp(inputLabel(row)) }}</small>
        <small class="policy">{{ policy(row) }}</small>
      </div>
    </template>
    <div v-else-if="rows.length || showEmpty" class="rule-card rule-card--vision">
      <div class="rule-card-head">
        <div class="rule-card-title-group">
          <span class="rule-card-icon rule-card-icon--vision" aria-hidden="true">
            <svg viewBox="0 0 18 18" fill="none">
              <path d="M2 9C3.5 6.1 6 4.5 9 4.5C12 4.5 14.5 6.1 16 9C14.5 11.9 12 13.5 9 13.5C6 13.5 3.5 11.9 2 9Z" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round" />
              <circle cx="9" cy="9" r="2.4" fill="currentColor" />
            </svg>
          </span>
          <div class="rule-card-heading">
            <div class="rule-card-title-row">
              <h3>{{ $tp('大模型检测') }}</h3>
              <span class="rule-count-pill">{{ rows.length }}</span>
              <span v-if="runningCount > 0" class="rule-running-pill">
                <span class="rule-running-dot" aria-hidden="true"></span>
                {{ $tp('检测中') }} {{ runningCount }}
              </span>
            </div>
            <p class="rule-card-desc">{{ $tp('多模态模型持续分析视频画面，按自然语言条件告警。') }}</p>
          </div>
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
        <el-table-column :label="$tp('操作')" width="244" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" :icon="VideoPlay" @click="preview = row">{{ $tp('播放') }}</el-button>
            <el-button link type="primary" :disabled="busy" @click="editing = row">{{ $tp('编辑') }}</el-button>
            <el-button link :type="row.enabled ? 'danger' : 'primary'" :disabled="busy || row.state === 'STOPPING'" @click="toggle(row)">{{ $tp(row.enabled ? '停用' : '启用') }}</el-button>
            <el-button link type="danger" :disabled="busy" @click="remove(row)">{{ $tp('删除') }}</el-button>
          </template>
        </el-table-column>
      </el-table>

      <div v-else class="rule-card-empty">
        <el-empty :image-size="68" :description="$tp('暂无大模型检测规则，可在「摄像机」页签配置')" />
      </div>
    </div>

    <CloudDetectionPlayback v-if="preview" :key="preview.id" :row="preview" engine="vision"
      :status="states[preview.state]" :status-error="!!error" @close="preview = null" @evidence="emit('evidence', $event)" />
    <el-dialog :model-value="!!editing" width="min(520px,94vw)" :title="$tp('大模型检测')" align-center
      :close-on-click-modal="false" :close-on-press-escape="!busy" :show-close="!busy" @close="editing = null">
      <CloudVisionEditor v-if="editing" :row="editing" @busy="busy = $event" @saved="editing = null; load()" />
    </el-dialog>
  </section>
</template>
<script setup>
import { computed, ref, onMounted, onUnmounted } from 'vue'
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
  showEmpty: {
    type: Boolean,
    default: false
  }
})
const emit = defineEmits(['summary', 'evidence'])
const preview = ref(null)

const rows = ref([]), editing = ref(null), busy = ref(false), error = ref('')
const states = { DISABLED: '已停用', QUEUED: '待启动', CONNECTING: '正在连接视频源', RUNNING: '检测中',
  UNCERTAIN: '证据不足', ERROR: '异常，等待重试', STOPPING: '停止中' }
let timer, sequence = 0
const identity = authManager.getIdentitySnapshot()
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
async function load() {
  const seq = ++sequence
  try {
    const data = await cloudDevice.visionRules()
    if (seq !== sequence) return
    rows.value = props.source ? data.filter(row => row.camera.protocol === props.source.protocol &&
      row.camera.deviceRowId === String(props.source.rowId)) : data
    if (preview.value) preview.value = rows.value.find(row => row.id === preview.value.id) || null
    error.value = ''
    notifySummary()
  } catch (e) { if (seq === sequence) error.value = cloudError(e) }
}
async function toggle(row) {
  busy.value = true
  try {
    await ElMessageBox.confirm(t(row.enabled ? '停用这条后台检测规则？' : row.providerId === '-1' ?
      '启用这条免费视觉检测规则？' : '启用后会持续发送画面给所选模型，可能产生费用。'), t('大模型检测'),
      { confirmButtonText: t('确认'), cancelButtonText: t('取消') })
    if (!authManager.isIdentityCurrent(identity)) return
    await cloudDevice.changeVision(row, { enabled: !row.enabled })
    await load()
  } catch (e) { if (!['cancel','close'].includes(e)) error.value = cloudError(e) }
  finally { busy.value = false }
}
async function remove(row) {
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
    if (!authManager.isIdentityCurrent(identity)) return
    await cloudDevice.deleteVision(row)
    if (preview.value?.id === row.id) preview.value = null
    ElMessage.success(t('规则已删除'))
    await load()
  } catch (e) { if (!['cancel','close'].includes(e)) error.value = cloudError(e) }
  finally { busy.value = false }
}
onMounted(() => { load(); timer = setInterval(() => { if (!busy.value && !editing.value) load() }, 10000) })
onUnmounted(() => { clearInterval(timer); sequence++ })
defineExpose({ load })
</script>
<style scoped>
.vision-rules { overflow-wrap: anywhere; }
.rule-card {
  border: 1px solid #e4eaf3;
  border-radius: 14px;
  background: #ffffff;
  overflow: hidden;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.03);
}
.rule-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  padding: 13px 18px;
  background: linear-gradient(180deg, #fafcfe 0%, #f5f9fc 100%);
  border-bottom: 1px solid #eaeff6;
}
.rule-card-title-group {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}
.rule-card-icon {
  display: inline-grid;
  place-items: center;
  flex: none;
  width: 32px;
  height: 32px;
  border-radius: 9px;
  color: #ffffff;
}
.rule-card-icon svg {
  width: 17px;
  height: 17px;
  display: block;
}
.rule-card-icon--vision {
  background: linear-gradient(135deg, #10b981 0%, #06b6d4 100%);
  box-shadow: 0 4px 10px -2px rgba(16, 185, 129, 0.34);
}
.rule-card-heading {
  min-width: 0;
}
.rule-card-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.rule-card-title-row h3 {
  margin: 0;
  font-size: 14.5px;
  font-weight: 600;
  line-height: 1.3;
  color: #1f2329;
}
.rule-count-pill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 22px;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  background: #eaf1fb;
  color: #36527a;
  font-size: 11.5px;
  font-weight: 600;
  line-height: 1;
}
.rule-running-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  background: rgba(16, 185, 129, 0.12);
  color: #059669;
  font-size: 11.5px;
  font-weight: 500;
  line-height: 1;
}
.rule-running-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #10b981;
}
.rule-card-desc {
  margin: 3px 0 0;
  font-size: 12px;
  line-height: 1.45;
  color: #6b778c;
}
.rule-card-table {
  width: 100%;
}
.rule-card-table :deep(.el-table__inner-wrapper::before) {
  display: none;
}
.rule-card-table :deep(th.el-table__cell) {
  background: #f8fafd;
  color: #5b677a;
  font-size: 12.5px;
  font-weight: 600;
  padding: 10px 0;
}
.rule-card-table :deep(td.el-table__cell) {
  padding: 12px 0;
  vertical-align: top;
}
.rule-card-empty {
  padding: 12px 16px 20px;
}
.vision-prompt {
  line-height: 1.5;
  color: #1f2329;
}
.square-rule .policy { display: block; }
small { color: var(--el-text-color-secondary); font-size: 12px; }
.el-table small { display: block; line-height: 1.5; margin-top: 4px; }
.vision-rules :deep(.el-table__body .cell:has(>small)) { display: block; }
.square-rule { padding: 8px 0; border-top: 1px solid #dce4f1; font-size: 13px; }
.square-rule span { color: var(--el-color-primary); margin-right: 10px; }
@media (max-width: 900px) {
  .rule-card-head { padding: 12px 14px; }
}
</style>
