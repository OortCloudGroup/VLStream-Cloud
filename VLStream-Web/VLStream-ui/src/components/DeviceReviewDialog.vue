<!-- SPDX-License-Identifier: MIT -->
<template>
  <el-dialog
    :model-value="true"
    append-to-body
    destroy-on-close
    align-center
    width="min(720px, 92vw)"
    class="device-review-dialog"
    :title="t(batch ? '批量设置复核' : '复核')"
    :close-on-click-modal="false"
    :close-on-press-escape="!saving && !flowRow"
    :show-close="!saving"
    @close="close"
  >
    <template #header="{ titleId, titleClass }">
      <div class="dialog-header">
        <span :id="titleId" :class="['dialog-title', titleClass]">
          {{ t(batch ? '批量设置复核' : '复核') }}
        </span>
        <span v-if="batch" class="target-count">
          {{ t('已选 {count} 台', { count: targetCount }) }}
        </span>
      </div>
    </template>

    <section
      v-loading="loading || saving"
      class="review-body"
      :class="{ 'is-compact': !groups.length }"
      @click.stop
    >
      <div v-if="error" class="review-error" role="alert">
        <el-alert type="error" :title="error" :closable="false" show-icon />
        <el-button type="primary" plain size="small" :disabled="loading || saving" @click="load">
          {{ t('重试') }}
        </el-button>
      </div>

      <div v-if="groups.length" class="model-list">
        <div class="list-grid list-head">
          <span>{{ t('端侧小模型') }}</span>
          <span>{{ t('复核流程') }}</span>
          <span class="col-action">{{ t('操作') }}</span>
        </div>

        <div
          v-for="row of groups"
          :key="row.modelId"
          class="list-grid list-row"
          :class="{ 'is-configured': !!row.reviewFlow, 'is-mixed': !row.reviewFlow && row.mixed }"
        >
          <div class="model-cell">
            <span class="model-name" data-i18n-ignore :title="row.modelName || row.modelId">
              {{ row.modelName || row.modelId }}
            </span>
            <span v-if="row.disambiguate" class="model-id" data-i18n-ignore :title="row.modelId">
              {{ row.modelId }}
            </span>
          </div>

          <div class="flow-cell">
            <span
              class="flow-dot"
              :class="{ configured: !!row.reviewFlow, mixed: !row.reviewFlow && row.mixed }"
              aria-hidden="true"
            />
            <span
              class="flow-text"
              :class="{
                configured: !!row.reviewFlow,
                mixed: !row.reviewFlow && row.mixed,
                empty: !row.reviewFlow && !row.mixed
              }"
              data-i18n-ignore
              :title="summary(row)"
            >
              {{ summary(row) }}
            </span>
          </div>

          <div class="action-cell">
            <el-button
              size="small"
              :type="row.reviewFlow ? 'default' : 'primary'"
              :plain="!row.reviewFlow"
              class="flow-action-btn"
              :disabled="saving"
              :aria-label="(row.modelName || row.modelId) + ' · ' + t(row.reviewFlow ? '编辑流程' : '配置流程')"
              @click="openFlow(row)"
            >
              {{ t(row.reviewFlow ? '编辑流程' : '配置流程') }}
            </el-button>
            <el-button
              v-if="row.reviewFlow"
              link
              size="small"
              class="remove-action-btn"
              :disabled="saving"
              :aria-label="(row.modelName || row.modelId) + ' · ' + t('移除流程')"
              @click="removeFlow(row)"
            >
              {{ t('移除流程') }}
            </el-button>
          </div>
        </div>
      </div>

      <div v-else-if="!loading && !error" class="review-empty">
        <p>{{ t(batch ? '所选设备没有共同安装的端侧小模型' : '暂无已安装的端侧小模型') }}</p>
      </div>
    </section>
  </el-dialog>

  <CloudFlowEditor
    v-if="flowRow"
    :device-model="flowRow"
    :review-flow="flowRow.reviewFlow || null"
    :can-review="true"
    :review-target-count="targetCount"
    :save-review="receiveReview"
    @close="flowRow = null"
  />
</template>

<script setup>
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { authManager } from '@/utils/auth'
import { translatePhrase as t } from '@/i18n'
import { getDeviceReviewFlows, saveDeviceReviewFlow } from '@/api/llmReview'
import { cloneReviewFlow, commonReviewModels, reviewFlowSummary } from '@/utils/deviceReview.mjs'

const CloudFlowEditor = defineAsyncComponent(() => import('@/views/DecisionAI/cloudAi/CloudFlowEditor.vue'))
const props = defineProps({ deviceId: [String, Number], devices: Array })
const emit = defineEmits(['close'])
const identity = authManager.getIdentitySnapshot()
const batch = Array.isArray(props.devices)
const selectedIds = () => (batch ? props.devices : [props]).map(item => String(item.deviceId ?? ''))
const ids = selectedIds()
const targetCount = ids.length
const inventories = ref([])
const groups = computed(() => commonReviewModels(inventories.value, t('小模型')))
const flowRow = shallowRef(null)
const loading = ref(false)
const saving = ref(false)
const error = ref('')
let alive = true
let identityTimer
const selection = JSON.stringify(ids)

function current() {
  return alive && authManager.isIdentityCurrent(identity) && JSON.stringify(selectedIds()) === selection
}
function close() {
  if (saving.value) return
  alive = false
  emit('close')
}
function summary(row) {
  if (row.mixed) return t('各设备配置不同')
  if (!row.reviewFlow) return t('未配置')
  const name = reviewFlowSummary(row.reviewFlow, t)
  return row.active ? name : t('已停用') + ' · ' + name
}
function message(e, fallback) {
  return e?.response?.data?.msg || e?.data?.msg || e?.msg || e?.message || t(fallback)
}
async function load() {
  if (!current() || loading.value || saving.value) return
  loading.value = true
  error.value = ''
  inventories.value = []
  try {
    if (!targetCount || targetCount > 20 || ids.includes('') || new Set(ids).size !== targetCount) {
      throw Error(t('请重新选择设备'))
    }
    const next = []
    // Limit simultaneous WVP detail reads. Do not expose partial intersections on failure.
    for (let i = 0; i < targetCount; i += 4) {
      const chunk = await Promise.all(ids.slice(i, i + 4).map(async deviceId => {
        const result = await getDeviceReviewFlows(deviceId, identity)
        const data = result?.data
        if (result?.code !== 200 || data?.deviceId !== deviceId || !Array.isArray(data.models)
            || !/^\d+$/.test(String(data.revision))) throw Error(result?.msg || t('设备模型清单已变化，请刷新'))
        return data
      }))
      if (!current()) return
      next.push(...chunk)
    }
    inventories.value = next
  } catch (e) {
    if (current()) error.value = message(e, '读取复核流程失败')
  } finally { loading.value = false }
}

function openFlow(row) {
  if (current() && !loading.value && !saving.value && groups.value.includes(row)) flowRow.value = row
}
function receiveReview(value) {
  const flow = cloneReviewFlow(value)
  if (flow && flowRow.value) return applyFlow(flowRow.value, flow)
}
function removeFlow(row) {
  if (row.reviewFlow) return applyFlow(row, null)
}
async function applyFlow(row, flow) {
  if (!current() || saving.value || loading.value || !groups.value.includes(row)) return
  saving.value = true
  error.value = ''
  const remove = !flow
  let saved = false
  try {
    if (remove || (targetCount > 1 && (row.mixed || row.reviewFlow))) {
      const action = remove ? '移除流程' : '替换流程'
      const question = remove
        ? '移除 {count} 台设备上「{name}」的复核流程？'
        : '将 {count} 台设备上「{name}」的复核流程统一替换为当前流程？'
      await ElMessageBox.confirm(t(question, { count: targetCount, name: row.modelName }), t(action), {
        confirmButtonText: t(action), cancelButtonText: t('取消'), type: 'warning'
      })
    }
    if (!current()) return
    const targets = inventories.value.map(({ deviceId, revision }) => ({ deviceId, revision }))
    const result = await saveDeviceReviewFlow({
      targets, modelId: row.modelId, ...(remove ? { remove: true } : { reviewFlow: flow })
    }, identity)
    if (!current()) return
    if (result?.code !== 200 || Number(result.data) !== targetCount) throw result || Error(t('保存结果未确认'))
    saved = true
    flowRow.value = null
    ElMessage.success(remove ? t('复核流程已移除') : t('已保存 {count} 台设备的复核流程', { count: targetCount }))
  } catch (e) {
    if (!current() || e === 'cancel' || e === 'close') return
    const reason = message(e, '保存结果未确认，请刷新后核对')
    const code = Number(e?.response?.data?.code || e?.data?.code || e?.code || e?.response?.status)
    if (code === 409 || reason.includes('刷新') || !flowRow.value) {
      error.value = reason
      inventories.value = []
      flowRow.value = null
    } else {
      // Keep the draft open for correctable model / provider errors.
      ElMessage.error(reason)
    }
  } finally { saving.value = false }
  if (saved && current()) {
    if (groups.value.length === 1 && !remove) close()
    else await load()
  }
}

onMounted(() => {
  identityTimer = setInterval(() => { if (!current()) emit('close') }, 500)
  load()
})
onBeforeUnmount(() => {
  alive = false
  clearInterval(identityTimer)
})
</script>

<style scoped>
.dialog-header { display: flex; align-items: center; gap: 8px; min-width: 0; padding-right: 24px; }
.dialog-title { font-size: 16px; line-height: 1.4; font-weight: 600; color: #182538; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.target-count { flex: none; font-size: 12px; line-height: 20px; padding: 0 8px; border-radius: 999px; background: #eef4ff; color: #2463eb; font-weight: 500; font-variant-numeric: tabular-nums; white-space: nowrap; }

.review-body { color: #1f2d3d; }
.review-body.is-compact { min-height: 132px; display: flex; flex-direction: column; justify-content: center; }

.review-error { display: flex; align-items: center; gap: 10px; }
.review-error:not(:last-child) { margin-bottom: 12px; }
.review-error .el-alert { flex: 1; min-width: 0; }

.model-list { border: 1px solid #e2eaf6; border-radius: 10px; background: #fff; max-height: min(440px, calc(100dvh - 180px)); overflow-y: auto; }
.list-grid { display: grid; grid-template-columns: minmax(0, 1fr) minmax(0, 1.35fr) 168px; align-items: center; gap: 14px; padding: 10px 16px; }
.list-head { position: sticky; top: 0; z-index: 1; background: #f6f9fe; border-bottom: 1px solid #e6edf7; font-size: 12px; font-weight: 600; color: #64748b; }
.col-action { text-align: right; }

.list-row { min-height: 54px; font-size: 13px; transition: background-color 0.15s ease; }
.list-row + .list-row { border-top: 1px solid #eef2f8; }
.list-row:hover { background: #f8fbff; }
.list-row.is-configured { background: #fcfdff; }
.list-row.is-configured:hover { background: #f4f8ff; }

.model-cell { min-width: 0; display: flex; flex-direction: column; gap: 2px; }
.model-name { font-size: 13.5px; line-height: 1.4; font-weight: 500; color: #182538; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.model-id { font-size: 11.5px; line-height: 1.35; color: #8594aa; font-family: ui-monospace, SFMono-Regular, Menlo, monospace; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }

.flow-cell { min-width: 0; display: flex; align-items: center; gap: 7px; }
.flow-dot { flex: none; width: 6px; height: 6px; border-radius: 50%; background: #cbd5e1; }
.flow-dot.configured { background: #2f74ff; }
.flow-dot.mixed { background: #d9822b; }
.flow-text { min-width: 0; font-size: 13px; line-height: 1.4; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.flow-text.configured { color: #1e3a5f; font-weight: 500; }
.flow-text.mixed { color: #a86416; font-weight: 500; }
.flow-text.empty { color: #8594aa; }

.action-cell { display: flex; align-items: center; justify-content: flex-end; flex-wrap: wrap; gap: 8px; }
.action-cell .el-button { margin-left: 0; }
.flow-action-btn { border-radius: 6px; font-weight: 500; }
.remove-action-btn { color: #7c8aa0; font-weight: 400; padding: 4px 2px; }
.remove-action-btn:not(.is-disabled):hover,
.remove-action-btn:not(.is-disabled):focus-visible { color: #dc2626; }

.review-empty { padding: 34px 20px; border: 1px dashed #dbe5f4; border-radius: 10px; background: #f9fbff; text-align: center; }
.review-empty p { margin: 0; font-size: 13px; line-height: 1.5; color: #75849a; }

@media (max-width: 640px) {
  .list-head { display: none; }
  .list-grid { grid-template-columns: minmax(0, 1fr); gap: 8px; padding: 12px 14px; }
  .action-cell { justify-content: flex-start; padding-top: 2px; }
}
</style>
