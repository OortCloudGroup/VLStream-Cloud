<!-- SPDX-License-Identifier: MIT -->
<template>
  <el-dialog :model-value="true" append-to-body destroy-on-close width="min(520px, 94vw)" top="12vh"
    :title="$tp('大模型复核')" :close-on-click-modal="!saving" :close-on-press-escape="!saving" :show-close="!saving"
    @close="$emit('close')">
    <div v-loading="loading" class="review-editor" @click.stop>
      <div class="target">
        <strong data-i18n-ignore>{{ label }}</strong>
        <el-tag v-if="ready && !once" size="small" :type="enabled ? 'success' : 'info'">{{ $tp(enabled ? '已开启' : '未开启') }}</el-tag>
      </div>
      <p class="note">{{ description }}</p>
      <el-alert v-if="error" type="error" :title="error" :closable="false" />
      <el-form v-if="ready" label-position="top" :disabled="saving">
        <el-form-item :label="$tp('复核模型')" required>
          <el-select v-model="providerId" :aria-label="$tp('复核模型')" :placeholder="$tp('请选择模型')" style="width:100%">
            <el-option v-for="item in options" :key="item.id" :value="String(item.id)" :label="providerLabel(item)" :disabled="!item.available">
              <el-icon class="model-icon"><View v-if="item.visionProvider" /><ChatDotRound v-else /></el-icon>
              {{ providerLabel(item) }}
            </el-option>
          </el-select>
          <span v-if="hint" class="hint" :class="{ warning: unavailable }">{{ hint }}</span>
        </el-form-item>
        <el-form-item :label="$tp('补充提示词（可选）')">
          <el-input v-model="promptTemplate" type="textarea" :rows="4" :maxlength="2000" show-word-limit
            :placeholder="$tp('例如，仅看门内区域，忽略玻璃反光。留空沿用默认判断。')" />
        </el-form-item>
      </el-form>
    </div>
    <template #footer>
      <div class="actions">
        <el-button v-if="enabled && !once" link type="danger" :disabled="saving" @click="save(false)">{{ $tp('关闭复核') }}</el-button>
        <span class="spacer" />
        <el-button :disabled="saving" @click="$emit('close')">{{ $tp('取消') }}</el-button>
        <el-button v-if="!ready && !loading" @click="load">{{ $tp('重试') }}</el-button>
        <el-button v-else type="primary" :disabled="!ready || unavailable" :loading="saving" @click="save(true)">
          {{ $tp(once ? '开始复核' : enabled ? '保存更改' : '开启复核') }}
        </el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { View, ChatDotRound } from '@element-plus/icons-vue'
import { getReviewOptions, reviewScopeSettings, reviewExistingEvent } from '@/api/llmReview'
import { authManager } from '@/utils/auth'
import { translatePhrase as tp } from '@/i18n'

const props = defineProps({ type: String, targetId: [Number, String], label: String })
const emit = defineEmits(['close', 'submitted'])
const { type, targetId } = props
const once = type === 'EVENT'
const identity = authManager.getIdentitySnapshot()
let active = true
const current = () => active && props.type === type && props.targetId === targetId && authManager.isIdentityCurrent(identity)
const loading = ref(true), saving = ref(false), ready = ref(false), enabled = ref(false), error = ref('')
const providerId = ref(''), promptTemplate = ref(''), options = ref([])
const description = computed(() => tp(once ? '只复核本次事件。已经提交过的事件会打开原任务。'
  : type === 'SCENE' ? '仅影响该场景云端检测任务产生的新告警。'
      : '适用于该分类及子节点的新告警。单设备和算法规则优先。'))
const selected = computed(() => options.value.find(item => String(item.id) === providerId.value))
const unavailable = computed(() => !selected.value?.available)
const providerLabel = item => (item.visionProvider ? tp('内置视觉 · 免费') : item.systemProvider ? 'OortCloud LLM' : item.name)
  + ' / ' + item.modelName + (item.available ? '' : ' · ' + tp('不可用'))
const hint = computed(() => {
  if (!providerId.value && options.value.some(item => item.available)) return enabled.value ? tp('请选择模型后保存更改。') : ''
  if (unavailable.value) return tp('当前模型不可用，请切换模型或在大模型管理中检查授权。')
  if (selected.value?.visionProvider) return tp('免费调用，不消耗 OortCloud 额度。')
  return tp('画面将发送给所选模型，可能产生用量费用。')
})
const message = (e, fallback) => e?.response?.data?.msg || e?.message || tp(fallback)
async function load() {
  loading.value = true
  error.value = ''
  try {
    const [list, rule] = await Promise.all([getReviewOptions(identity), once ? null : reviewScopeSettings(type, targetId, identity)])
    if (!current()) return
    if (list.code !== 200 || !Array.isArray(list.data) || (!once && (rule?.code !== 200 || typeof rule.data?.enabled !== 'boolean'))) {
      throw Error(tp('读取复核设置失败'))
    }
    options.value = list.data
    enabled.value = Boolean(rule?.data.enabled)
    const savedId = String(rule?.data.providerId ?? '')
    providerId.value = options.value.some(item => String(item.id) === savedId) ? savedId : ''
    promptTemplate.value = rule?.data.promptTemplate || ''
    ready.value = true
  } catch (e) {
    if (current()) error.value = message(e, '读取复核设置失败')
  } finally { loading.value = false }
}

async function save(next) {
  if (!current() || !ready.value || saving.value || (next && unavailable.value)) return
  saving.value = true
  error.value = ''
  try {
    if (!next) await ElMessageBox.confirm(tp('关闭后会移除此处的设置，其他规则和在途任务不受影响。'), tp('关闭复核'), { type: 'warning' })
    if (!current()) return
    const data = { enabled: next, providerId: next ? providerId.value : null, promptTemplate: promptTemplate.value.trim() }
    const result = once ? await reviewExistingEvent(targetId, data, identity) : await reviewScopeSettings(type, targetId, identity, data)
    if (!current()) return
    if (result.code !== 200 || (once ? !result.data?.id : result.data !== next)) throw Error(result.msg || tp('保存复核设置失败'))
    if (once) emit('submitted', String(result.data.id))
    else ElMessage.success(tp(next ? '复核设置已保存' : '已关闭此处的自动复核'))
    emit('close')
  } catch (e) {
    if (current() && !['cancel', 'close'].includes(e)) error.value = message(e, '保存复核设置失败')
  } finally { saving.value = false }
}
onMounted(load)
onBeforeUnmount(() => { active = false })
</script>

<style scoped>
.review-editor { min-height: 100px; max-height: 62vh; overflow-y: auto; padding: 0 2px; }
.target, .actions { display: flex; align-items: center; gap: 10px; }
.target strong { overflow-wrap: anywhere; font-size: 15px; color: var(--el-text-color-primary); }
.target .el-tag { flex-shrink: 0; }
.note, .hint { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; }
.note { margin: 6px 0 16px; }
.hint { margin-top: 5px; }
.warning { color: var(--el-color-danger); }
.model-icon { vertical-align: middle; margin-right: 5px; }
.spacer { flex: 1; }
.review-editor :deep(.el-form-item:last-child) { margin-bottom: 4px; }
.review-editor :deep(.el-alert) { margin-bottom: 10px; }
.actions .el-button { margin-left: 0; }
.actions .el-button--primary:disabled { opacity: .5; cursor: not-allowed; }
</style>
