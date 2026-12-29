<!-- SPDX-License-Identifier: MIT -->
<template>
  <el-dialog :model-value="true" append-to-body destroy-on-close width="min(748px, 95vw)" align-center
    :title="$tp('大模型复核')" :close-on-click-modal="!saving" :close-on-press-escape="!saving" :show-close="!saving"
    @close="emit('close')">
    <section ref="editor" v-loading="loading" class="device-review" @click.stop>
      <div class="heading">
        <div class="device">
          <el-icon><VideoCamera /></el-icon>
          <strong data-i18n-ignore>{{ label }}</strong>
          <el-tag v-if="saved && form.mode !== (saved.mode || '')" size="small" type="warning">{{ $tp('待保存') }}</el-tag>
          <el-tag v-else-if="saved" size="small" :type="saved.enabled ? 'success' : 'info'">
            {{ $tp(!saved.mode ? '未单独设置' : saved.enabled ? '已开启' : '未开启') }}
          </el-tag>
        </div>
        <span class="device-id" data-i18n-ignore>{{ deviceId }}</span>
      </div>
      <el-alert v-if="error" type="error" :title="error" :closable="false" />
      <template v-if="saved">
        <div class="scope">
          <el-radio-group v-model="form.mode" :disabled="saving" :aria-label="$tp('复核范围')" @change="collapse">
            <el-radio-button value="ALL">{{ $tp('全部开启') }}</el-radio-button>
            <el-radio-button value="SELECTED">{{ $tp('按算法开启') }}</el-radio-button>
            <el-radio-button value="OFF">{{ $tp('全部关闭') }}</el-radio-button>
          </el-radio-group>
          <span class="scope-note">{{ $tp(scopeNote) }}</span>
        </div>
        <div v-if="form.mode !== 'OFF'" class="common">
          <div class="uniform-line">
            <label>{{ $tp('整机复核模型') }}</label>
            <el-select v-model="form.providerId" :aria-label="$tp('整机复核模型')" :placeholder="$tp('请选择模型')" :disabled="saving">
              <el-option v-if="form.providerId && !model({})" :value="form.providerId" :label="$tp('不可用')" disabled />
              <el-option v-for="option in options" :key="option.id" :value="String(option.id)" :disabled="!option.available" :label="modelLabel(option)">
                <el-icon><View v-if="option.visionProvider" /><ChatDotRound v-else /></el-icon> {{ modelLabel(option) }}
              </el-option>
            </el-select>
            <el-button link type="primary" :disabled="saving" :aria-expanded="showPrompt" @click="showPrompt = !showPrompt">
              <el-icon><EditPen /></el-icon>{{ $tp('整机提示词') }}<span v-if="form.promptTemplate.trim()" class="dot" />
            </el-button>
          </div>
          <p v-if="providerError" class="warning">{{ $tp('当前模型不可用，请切换模型或在大模型管理中检查授权。') }}</p>
          <p v-else-if="form.providerId" class="hint" :class="{ free: !paid }">
            {{ $tp(billingHint) }}
          </p>
          <DeviceReviewParameters :value="params()" :name="label" :disabled="saving" @change="(key, value) => form[key] = value" />
          <p class="parameter-note">{{ $tp('低于阈值转人工。调用失败按设置重试，0 次表示不重试。') }}
            <el-button v-if="form.decisionThreshold != null || form.maxRetries != null" link type="primary" :disabled="saving"
              @click="resetParams(form)">{{ $tp('恢复默认参数') }}</el-button>
          </p>
          <el-input v-if="showPrompt" v-model="form.promptTemplate" type="textarea" :rows="2" maxlength="2000" show-word-limit
            :disabled="saving" :aria-label="$tp('整机提示词')" :placeholder="$tp('例如，仅看门内区域，忽略玻璃反光。留空沿用默认判断。')" />
        </div>
        <div class="list-heading">
          <strong>{{ $tp('设备算法') }}</strong>
          <span class="count">{{ $tp('已选 {count} 项', { count: activeRows.length }) }}</span>
          <el-button :icon="Refresh" link type="primary" :loading="refreshing" :disabled="saving" @click="inventory(true)">{{ $tp('刷新') }}</el-button>
        </div>
        <el-alert v-if="inventoryError" type="warning" :title="inventoryError" :closable="false" />
        <div class="algorithm-table">
          <div class="grid labels">
            <span>{{ $tp('算法名称') }}</span>
            <span>{{ $tp('复核模型') }}</span>
            <span>{{ $tp('复核开关') }}</span>
            <span>{{ $tp('操作') }}</span>
          </div>
          <div v-for="row of form.algorithms" :key="row.modelId" class="algorithm" :class="{ editing: editing === row.modelId }">
            <div class="grid row">
              <div class="name">
                <span data-i18n-ignore :title="row.modelName">{{ row.modelName }}</span>
                <small v-if="!row.reported" class="warning">{{ $tp('本次未上报') }}</small>
                <small v-else-if="row.modelName !== row.modelId" data-i18n-ignore :title="row.modelId">{{ row.modelId }}</small>
              </div>
              <div class="name">
                <span v-if="model(row)" class="model" :class="{ muted: !on(row) }" :title="modelLabel(model(row))">
                  <el-icon><View v-if="model(row).visionProvider" /><ChatDotRound v-else /></el-icon>
                  <span data-i18n-ignore>{{ model(row).modelName }}</span>
                </span>
                <span v-else class="muted">{{ row.providerId || form.providerId ? $tp('不可用') : '—' }}</span>
                <small :class="{ custom: hasOverride(row) }">
                  {{ $tp('阈值 {percent}% · 重试 {count} 次', { percent: confidencePercent(params(row).decisionThreshold), count: params(row).maxRetries }) }}
                  <span v-if="hasOverride(row)"> · {{ $tp('单独设置') }}</span>
                </small>
              </div>
              <el-switch :model-value="on(row)" :aria-label="row.modelName + ' · ' + $tp('大模型复核')" :disabled="saving"
                @change="toggle(row, $event)" />
              <el-button link type="primary" :disabled="saving || !on(row)" :aria-expanded="editing === row.modelId"
                :aria-label="row.modelName + ' · ' + $tp('单独设置')" @click="edit(row)">
                {{ $tp(editing === row.modelId ? '收起' : '设置') }}
              </el-button>
            </div>
            <div v-if="editing === row.modelId" class="specific">
              <div class="uniform-line">
                <label>{{ $tp('复核模型') }}</label>
                <el-select v-model="row.providerId" :aria-label="row.modelName + ' · ' + $tp('复核模型')"
                  :placeholder="sharedLabel" :disabled="saving" clearable>
                  <el-option v-if="row.providerId && !model(row)" :value="row.providerId" :label="$tp('不可用')" disabled />
                  <el-option v-for="option in options" :key="option.id" :value="String(option.id)" :label="modelLabel(option)" :disabled="!option.available" />
                </el-select>
                <el-button link type="primary" :disabled="saving || !hasOverride(row)" @click="reset(row)">{{ $tp('恢复整机设置') }}</el-button>
              </div>
              <DeviceReviewParameters :value="params(row)" :name="row.modelName" :disabled="saving" @change="(key, value) => row[key] = value" />
              <el-input v-model="row.promptTemplate" :rows="2" type="textarea" :maxlength="2000" show-word-limit :disabled="saving"
                :aria-label="row.modelName + ' · ' + $tp('补充提示词（可选）')" :placeholder="$tp('只补充该算法的要求，与整机提示词一起生效。')" />
            </div>
          </div>
          <p v-if="!form.algorithms.length && !inventoryError" class="empty">{{ $tp(refreshing ? '加载中' : '设备尚未上报模型信息') }}</p>
        </div>
      </template>
    </section>
    <template #footer>
      <div class="footer">
        <span v-if="saved" class="scope-note">{{ $tp('仅影响本机的新告警，不改变设备上的算法运行状态。') }}</span>
        <el-button :disabled="saving" @click="emit('close')">{{ $tp('取消') }}</el-button>
        <el-button v-if="!loading && (!saved || conflict)" type="primary" @click="load">{{ $tp('重新加载') }}</el-button>
        <el-button v-else type="primary" :loading="saving" :disabled="!canSave" @click="save">
          {{ $tp(form.mode === 'OFF' ? '关闭复核' : saved?.enabled ? '保存更改' : '开启复核') }}
        </el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { VideoCamera, View, ChatDotRound, EditPen, Refresh } from '@element-plus/icons-vue'
import { authManager } from '@/utils/auth'
import { translatePhrase as t } from '@/i18n'
import { getReviewOptions, reviewScopeSettings } from '@/api/llmReview'
import { getMqttDeviceDetail } from '@/api/vlstreamMqttDevice'
import { queryDeviceModels } from '@/api/deviceModels'
import { parseSnapshot } from '@/utils/deviceStateDisplay'
import DeviceReviewParameters from './DeviceReviewParameters.vue'
import { hasOverride, effectiveParameters, confidencePercent, mergeInventory, isReviewed, setReviewed, validDeviceRule, deviceRulePayload } from '@/utils/deviceReview.mjs'

const props = defineProps({ deviceId: [String, Number], rowId: [String, Number], label: String })
const emit = defineEmits(['close'])
const { deviceId, rowId } = props
const identity = authManager.getIdentitySnapshot()
let alive = true
const current = () => alive && props.deviceId === deviceId && props.rowId === rowId && authManager.isIdentityCurrent(identity)
const form = reactive({ mode: '', providerId: '', promptTemplate: '', algorithms: [], revision: 0 })
const saved = ref(null), options = ref([]), loading = ref(false), refreshing = ref(false), saving = ref(false)
const error = ref(''), inventoryError = ref(''), conflict = ref(false), showPrompt = ref(false), editing = ref('')
const scopeNote = computed(() => ({
  ALL: '所有算法都复核，包括后续新增的算法。',
  SELECTED: '只复核已开启的算法，其他算法直接告警。',
  OFF: '本机不再复核，已保存的模型和提示词会保留。'
}[form.mode] || '尚未单独设置，当前按算法和分类规则处理。'))
const params = row => effectiveParameters(form, row, saved.value?.defaults)
const on = row => isReviewed(form.mode, row)
const activeRows = computed(() => form.algorithms.filter(on))
const model = row => options.value.find(item => String(item.id) === (row.providerId || form.providerId))
const modelLabel = item => (item.visionProvider ? t('内置视觉 · 免费') : item.systemProvider ? 'OortCloud LLM' : item.name)
  + ' / ' + item.modelName + (item.available ? '' : ' · ' + t('不可用'))
const sharedLabel = computed(() => model({}) ? modelLabel(model({})) : t('请选择模型'))
const providerError = computed(() => (!!form.providerId && !model({})?.available) ||
  activeRows.value.some(row => row.providerId && !model(row)?.available))
const paid = computed(() => !model({})?.visionProvider || activeRows.value.some(row => !model(row)?.visionProvider))
const billingHint = computed(() => {
  if (!paid.value) return '免费调用，不消耗 OortCloud 额度。'
  if (model({})?.visionProvider) return '整机模型免费，单独设置的其他模型可能产生费用。'
  return '画面将发送给所选模型，可能产生用量费用。'
})
const canSave = computed(() => !!saved.value && !refreshing.value && !saving.value && !conflict.value &&
  validDeviceRule(form, options.value) && !(saved.value.mode === 'OFF' && form.mode === 'OFF'))
const message = (e, fallback) => e?.response?.data?.msg || e?.message || t(fallback)
function collapse() { editing.value = '' }
function toggle(row, next) {
  setReviewed(form, row, next)
  if (!next && editing.value === row.modelId) collapse()
}
function resetParams(row) {
  row.decisionThreshold = null
  row.maxRetries = null
}
function reset(row) {
  resetParams(row)
  row.providerId = ''
  row.promptTemplate = ''
}
async function edit(row) {
  editing.value = editing.value === row.modelId ? '' : row.modelId
  await nextTick()
  editor.value?.querySelector('.editing')?.scrollIntoView({ block: 'nearest' })
}
const editor = ref(null)

async function inventory(query = false) {
  if (!current() || refreshing.value || saving.value) return
  refreshing.value = true
  inventoryError.value = ''
  try {
    const result = await getMqttDeviceDetail(rowId, { silentError: true })
    if (!current()) return
    const device = result?.data?.device
    if (!device || String(device.id) !== String(rowId) || String(device.deviceId) !== String(deviceId))
      throw Error(t('设备不存在或无权访问'))
    let list = parseSnapshot(device.modelsJson)
    if (query && device.online) {
      const reply = await queryDeviceModels(deviceId, { silentError: true })
      if (!current()) return
      const models = reply?.data
      if (!Array.isArray(models)) throw Error(t('查询设备模型失败'))
      if (models.length || !list?.length) list = models
    }
    form.algorithms = mergeInventory(list || [], form.algorithms)
    if (!list && form.algorithms.length) inventoryError.value = t('设备尚未上报模型信息')
  } catch (e) {
    if (current()) inventoryError.value = message(e, '查询设备模型失败')
  } finally { refreshing.value = false }
}

async function load() {
  if (!current() || loading.value) return
  loading.value = true
  error.value = ''
  saved.value = null
  conflict.value = false
  collapse()
  try {
    const [list, response] = await Promise.all([getReviewOptions(identity), reviewScopeSettings('DEVICE', deviceId, identity)])
    if (!current()) return
    const rule = response?.data
    if (list?.code !== 200 || !Array.isArray(list.data) || response?.code !== 200 ||
      typeof rule?.enabled !== 'boolean' || rule.revision == null || !Array.isArray(rule.algorithms)) throw Error(t('读取复核设置失败'))
    options.value = list.data
    saved.value = rule
    form.mode = rule.mode || ''
    form.revision = rule.revision
    form.decisionThreshold = rule.decisionThreshold == null ? null : Number(rule.decisionThreshold)
    form.maxRetries = rule.maxRetries == null ? null : Number(rule.maxRetries)
    form.providerId = String(rule.providerId ?? '')
    form.promptTemplate = rule.promptTemplate || ''
    form.algorithms = mergeInventory([], rule.algorithms)
    showPrompt.value = !!form.promptTemplate
    await inventory()
  } catch (e) {
    if (current()) error.value = message(e, '读取复核设置失败')
  } finally { loading.value = false }
}

async function save() {
  if (!current() || !canSave.value) return
  saving.value = true
  error.value = ''
  try {
    const body = deviceRulePayload(form)
    if (!body.enabled) await ElMessageBox.confirm(t('关闭后，本机新告警将跳过算法和分类复核。已在复核的告警不受影响。'),
      t('关闭复核'), { type: 'warning', confirmButtonText: t('关闭复核'), cancelButtonText: t('取消') })
    if (!current()) return
    const result = await reviewScopeSettings('DEVICE', deviceId, identity, body)
    if (!current()) return
    if (result?.code !== 200 || result.data !== body.enabled) throw Error(result?.msg || t('保存复核设置失败'))
    ElMessage.success(t('复核设置已保存'))
    emit('close')
  } catch (e) {
    if (current() && !['cancel', 'close'].includes(e)) {
      error.value = message(e, '保存复核设置失败')
      conflict.value = Number(e?.code || e?.response?.data?.code) === 409 || error.value.includes('刷新')
      if (editor.value) editor.value.scrollTop = 0
    }
  } finally { saving.value = false }
}
onMounted(load)
onBeforeUnmount(() => { alive = false })
</script>

<style scoped>
.device-review { min-height: 126px; max-height: calc(100dvh - 178px); overflow-y: auto; padding: 0 4px; color: var(--el-text-color-primary); }
.heading,.device,.scope,.list-heading,.footer,.model { display: flex; align-items: center; gap: 10px; }
.heading,.scope { justify-content: space-between; flex-wrap: wrap; }
.heading { padding-bottom: 15px; }
.device { font-size: 16px; }
.device .el-icon { color: var(--el-color-primary); font-size: 19px; }
.device strong { overflow-wrap: anywhere; }
.device-id,.scope-note,.count,.name small,.hint,.empty { font-size: 12px; line-height: 1.55; color: var(--el-text-color-secondary); }
.device-id { font-family: ui-monospace, monospace; overflow-wrap: anywhere; }
.scope { padding: 13px 0; border-top: 1px solid var(--el-border-color-lighter); }
.common { background: var(--el-fill-color-lighter); padding: 12px 14px; border-radius: 9px; }
.uniform-line { display: grid; grid-template-columns: 96px minmax(0,1fr) auto; align-items: center; gap: 12px; }
.uniform-line label { font-size: 13px; font-weight: 500; }
.uniform-line .el-select { width: 100%; }
.uniform-line .el-icon { margin-right: 4px; }
.dot { width: 5px; height: 5px; border-radius: 50%; background: var(--el-color-primary); margin-left: 4px; }
.device-review .el-textarea { margin-top: 10px; }
.hint { margin: 4px 0 0 108px; }
.parameter-note { margin: 6px 0 0; color: var(--el-text-color-secondary); font-size: 12px; line-height: 1.5; }
.parameter-note .el-button { font-size: inherit; vertical-align: baseline; }
.free { color: var(--el-color-success-dark-2); }
.warning,.name .warning { color: var(--el-color-warning-dark-2); }
.list-heading { margin: 14px 0 8px; }
.count { color: var(--el-color-primary); }
.list-heading .el-button { margin-left: auto; min-height: 24px; }
.algorithm-table { border-radius: 8px; border: 1px solid var(--el-border-color-lighter); overflow: clip; }
.grid { display: grid; grid-template-columns: minmax(0,1.08fr) minmax(0,1fr) 80px 56px; align-items: center; gap: 12px; padding: 9px 15px; }
.labels { background: var(--el-fill-color-lighter); font-size: 13px; color: var(--el-text-color-secondary); }
.row { min-height: 52px; font-size: 13px; }
.grid > :nth-child(n+3) { justify-self: center; }
.algorithm + .algorithm { border-top: 1px solid var(--el-border-color-lighter); }
.algorithm:hover,.editing { background: var(--el-color-primary-light-9); }
.name > span,.name small,.model > span { display: block; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.name .model { display: flex; gap: 6px; }
.model .el-icon { flex-shrink: 0; }
.muted { color: var(--el-text-color-placeholder); }
.name .custom { color: var(--el-color-primary); }
.specific { padding: 4px 15px 14px; }
.empty { text-align: center; margin: 18px; }
.footer { flex-wrap: wrap; }
.footer .scope-note { text-align: left; margin-right: auto; }
.footer .el-button { margin-left: 0; }
@media (max-width: 660px) {
  .grid { grid-template-columns: minmax(0,1fr) 56px 48px; gap: 6px; padding: 8px; }
  .grid > :nth-child(2) { grid-column: 1; grid-row: 2; }
  .grid > :nth-child(n+3) { grid-row: 1 / 3; }
  .labels > :nth-child(2) { display: none; }
  .uniform-line { grid-template-columns: 1fr auto; gap: 6px; }
  .uniform-line .el-select { grid-column: 1 / -1; grid-row: 2; }
  .hint { margin-left: 0; }
}
</style>
