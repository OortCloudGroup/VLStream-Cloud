<template>
  <el-form class="vision-editor" :disabled="busy" label-position="top" @submit.prevent>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-form-item :label="$tp('推理模型')" required>
      <el-select v-model="form.providerId" :aria-label="$tp('推理模型')" :placeholder="$tp('请选择模型')" :loading="loading">
        <el-option v-for="option in options" :key="option.id" :value="option.id" :disabled="!option.available"
          :label="label(option)" />
      </el-select>
      <div v-if="selected?.available" class="input-note" :class="{ free: selected.visionProvider }">
        {{ $tp(selected.visionProvider ? '免费调用，不消耗 OortCloud 额度。' : '持续分析画面，可能产生用量费用。') }}
      </div>
    </el-form-item>
    <el-form-item :label="$tp('告警条件')" required>
      <el-input v-model="form.prompt" type="textarea" :aria-label="$tp('告警条件')" :rows="4" :maxlength="MAX_PROMPT_LENGTH" show-word-limit
        :placeholder="$tp('例如，有人从门外进入房间时告警。')" />
    </el-form-item>
    <section class="watch-summary">
      <div class="watch-title"><el-icon><VideoCamera /></el-icon>{{ $tp('持续分析') }}
        <el-tag v-if="selected?.available" size="small" effect="plain">
          {{ $tp(video ? '无声短片' : '连续多帧') }}
        </el-tag>
      </div>
      <p class="hint">{{ $tp(!selected?.available ? '按所选模型的能力自动处理视频。' :
        video ? '后台连续取流，按模型负载调整短片长度，相邻片段重叠。' : '后台连续取流，每组按时间顺序分析 4 帧画面。') }}</p>
      <div class="watch-field">
        <span>{{ $tp('告警置信度') }}</span>
        <el-input-number v-model="confidencePercent" :min="1" :max="100" :step="1" :precision="0" :value-on-clear="80"
          :aria-label="$tp('告警置信度')">
          <template #suffix>%</template>
        </el-input-number>
        <el-button link type="primary" :disabled="confidencePercent === 80" @click="confidencePercent = 80">
          {{ $tp('恢复默认') }}
        </el-button>
      </div>
      <p class="hint">{{ $tp('达到阈值才告警，持续命中只报一次。') }}</p>
      <template v-if="frames">
        <div class="watch-field">
          <span>{{ $tp('送检间隔') }}</span>
          <el-radio-group v-model="manualInterval" :aria-label="$tp('送检间隔')">
            <el-radio-button :value="false">{{ $tp('自动') }}</el-radio-button>
            <el-radio-button :value="true">{{ $tp('手动') }}</el-radio-button>
          </el-radio-group>
          <el-input-number v-if="manualInterval" v-model="intervalSeconds" :min="1" :max="7" :step="0.5" :precision="1"
            :value-on-clear="2" :aria-label="$tp('目标送检间隔')">
            <template #suffix>{{ $tp('秒') }}</template>
          </el-input-number>
        </div>
        <p class="hint">{{ $tp(manualInterval ? '可设 1 至 7 秒。繁忙时自动放慢，空闲后恢复。' :
          '根据模型速度和当前负载自动调整送检间隔。') }}</p>
      </template>
    </section>
    <div class="vision-buttons">
      <el-button v-if="!row && !square" :disabled="!valid" @click="save(false)">{{ $tp('保存为停用') }}</el-button>
      <el-button type="primary" :disabled="!valid" :loading="busy" @click="save(row ? row.enabled : true)">
        {{ $tp(row ? '保存更改' : square ? '开始后台值守' : '保存并启用') }}
      </el-button>
    </div>
  </el-form>
</template>
<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { VideoCamera } from '@element-plus/icons-vue'
import { translatePhrase as t } from '@/i18n'
import { cloudDevice } from '@/api/cloudDevice'
import { MAX_PROMPT_LENGTH } from './cloudFlowState.mjs'
import { cloudError } from '@/api/cloudAi'
import { getReviewOptions } from '@/api/llmReview'
import { authManager } from '@/utils/auth'

const props = defineProps({ targets: Array, row: Object, square: Boolean, initial: Object })
const emit = defineEmits(['saved', 'busy'])
const identity = authManager.getIdentitySnapshot()
const options = ref([]), busy = ref(false), loading = ref(true), error = ref('')
const source = props.row || props.initial || {}
const form = reactive({ providerId: String(source.providerId || ''), prompt: source.prompt || '' })
const selected = computed(() => options.value.find(item => item.id === form.providerId))
const video = computed(() => selected.value?.mediaCapability === 'VIDEO')
const frames = computed(() => selected.value?.mediaCapability === 'FRAMES')
const confidencePercent = ref(Number(source.confidencePercent ?? 80))
const manualInterval = ref(Number(source.targetIntervalMs) > 0)
const intervalSeconds = ref(manualInterval.value ? Number(source.targetIntervalMs) / 1000 : 2)
const valid = computed(() => !busy.value && selected.value?.available && form.prompt.trim() &&
  Number.isInteger(confidencePercent.value) && confidencePercent.value >= 1 && confidencePercent.value <= 100 &&
  (!frames.value || !manualInterval.value || (intervalSeconds.value >= 1 && intervalSeconds.value <= 7)) &&
  (props.row || (props.targets?.length && props.targets.every(target => target.stream))))
const label = item => (item.visionProvider ? t('内置视觉 · 免费') : item.systemProvider ? 'OortCloud LLM' : item.name) + ' / ' + item.modelName
onMounted(async () => {
  try {
    const result = await getReviewOptions(identity)
    if (result.code !== 200 || !Array.isArray(result.data)) throw Error(t('读取复核设置失败'))
    options.value = result.data.filter(item => item.available && ['VIDEO', 'FRAMES'].includes(item.mediaCapability))
    if (form.providerId && !selected.value) form.providerId = ''
    if (props.square) form.providerId = options.value.find(item => item.systemProvider && !!item.visionProvider === !!source.visionProvider)?.id || ''
  } catch (e) { error.value = cloudError(e) }
  finally { loading.value = false }
})
async function save(enabled) {
  if (!valid.value || !authManager.isIdentityCurrent(identity)) return
  busy.value = true
  emit('busy', true)
  error.value = ''
  try {
    const data = {
      ...form, prompt: form.prompt.trim(), enabled, confidencePercent: confidencePercent.value,
      targetIntervalMs: frames.value && manualInterval.value ? Math.round(intervalSeconds.value * 1000) : 0
    }
    if (props.row) await cloudDevice.changeVision(props.row, data)
    else {
      const grants = await Promise.all(props.targets.map(target => cloudDevice.bind({
        protocol: target.protocol, deviceRowId: String(target.id), streamId: target.stream === 'main' ? null : target.stream
      })))
      if (!authManager.isIdentityCurrent(identity)) return
      await cloudDevice.saveVision({ ...data, cameras: grants.map(item => item.grantId), origin: props.square ? 'SQUARE' : 'CLOUD' })
    }
    ElMessage.success(t(enabled ? '后台检测已提交，可在对应摄像机的配置中管理' : '配置已停用'))
    emit('saved')
  } catch (e) { error.value = t(cloudError(e)) }
  finally { busy.value = false; emit('busy', false) }
}
</script>
<style scoped>
.vision-editor { max-width:560px; }
.input-note,.hint { font-size:13px; line-height:1.6; color:var(--el-text-color-secondary); margin:5px 0 0; }
.input-note.free { color:#128155; }
.watch-summary { background:var(--el-bg-color); border:1px solid var(--el-border-color-lighter); border-radius:10px; padding:14px 16px; }
.watch-title { display:flex; align-items:center; gap:8px; font-size:14px; font-weight:600; color:var(--el-text-color-primary); }
.watch-title .el-tag { margin-left:auto; font-weight:400; }
.watch-title .el-icon { color:var(--el-color-primary); font-size:18px; }
.watch-field { display:flex; align-items:center; flex-wrap:wrap; gap:8px 12px; margin-top:12px; }
.watch-field > span { min-width:5em; font-size:14px; color:var(--el-text-color-regular); }
.watch-field .el-input-number { width:144px; max-width:100%; }
.watch-field .el-button { margin-left:0; font-size:13px; }
.vision-buttons { display:flex; justify-content:flex-end; gap:8px; flex-wrap:wrap; margin-top:18px; }
.vision-buttons .el-button { margin:0; }
.el-alert { margin-bottom:12px; }
</style>
