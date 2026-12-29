<!-- SPDX-License-Identifier: MIT -->
<template>
  <section class="cloud-review" :class="{ compact, active: modelValue.enabled }">
    <div class="review-heading">
      <span class="review-title"><el-icon><View /></el-icon>{{ $tp('大模型复核') }}</span>
      <el-switch :model-value="modelValue.enabled" :aria-label="$tp('大模型复核')" :disabled="disabled"
        @change="update('enabled', $event)" />
    </div>
    <div class="review-flow" v-if="!compact">
      <span><el-icon><Aim /></el-icon> {{ $tp('YOLO 检测') }}</span>
      <el-icon><ArrowRight /></el-icon>
      <span v-if="modelValue.enabled" class="step-review"><el-icon><View /></el-icon> {{ $tp('大模型复核') }}</span>
      <el-icon v-if="modelValue.enabled"><ArrowRight /></el-icon>
      <span><el-icon><Bell /></el-icon> {{ $tp(modelValue.enabled ? '确认后告警' : '直接告警') }}</span>
    </div>
    <p v-if="help" class="help" data-i18n-ignore>{{ help }}</p>
    <template v-if="modelValue.enabled">
      <p v-if="rule?.confidence && rule.reportInterval" class="help">{{ $tp('复核告警录像，按模型能力使用短片或连续多帧。') }}</p>
      <div v-if="error" class="review-error" role="alert">
        {{ error }} <el-button link type="primary" @click="$emit('retry')">{{ $tp('重试') }}</el-button>
      </div>
      <el-form v-else label-position="top" :disabled="disabled">
        <el-form-item :label="$tp('复核模型')" required>
          <el-select :model-value="modelValue.providerId || undefined" :loading="loading" :aria-label="$tp('复核模型')"
            :placeholder="$tp('请选择模型')" style="width:100%" @change="update('providerId', $event)">
            <el-option v-for="option in options" :key="option.id" :label="label(option)" :value="String(option.id)" :disabled="!option.available">
              <el-icon class="model-icon"><View v-if="option.visionProvider" /><ChatDotRound v-else /></el-icon>{{ label(option) }}
            </el-option>
          </el-select>
          <span class="notice" v-if="!loading && (modelValue.providerId || !options.some(o => o.available))"
            :class="{ free: selected?.visionProvider && selected.available, warning: !selected?.available }">
            {{ $tp(!selected?.available ? '当前模型不可用，请切换模型或在大模型管理中检查授权。'
              : selected.visionProvider ? '免费调用，不消耗 OortCloud 额度。' : '画面将发送给所选模型，可能产生用量费用。') }}
          </span>
        </el-form-item>
        <el-form-item :label="$tp('补充提示词（可选）')">
          <el-input type="textarea" :model-value="modelValue.promptTemplate" :rows="compact ? 3 : 4" :maxlength="2000"
            show-word-limit :placeholder="$tp('例如，仅看门内区域，忽略玻璃反光。留空沿用默认判断。')" @input="update('promptTemplate', $event)" />
        </el-form-item>
      </el-form>
    </template>
  </section>
</template>
<script setup>
import { computed } from 'vue'
import { Aim, ArrowRight, Bell, ChatDotRound, View } from '@element-plus/icons-vue'
import { currentLocale, translatePhrase as t } from '@/i18n'
import { detectionClassLabel } from '@/i18n/detectionClasses'
import { selectedReviewModel } from './cloudReview.mjs'

const props = defineProps({ modelValue: { type: Object, required: true }, options: { type: Array, required: true },
  loading: Boolean, disabled: Boolean, compact: Boolean, rule: Object, error: String })
const emit = defineEmits(['update:modelValue', 'retry'])
const help = computed(() => {
  if (!props.modelValue.enabled) return props.compact ? '' : t('只运行 YOLO 检测，命中后直接告警。')
  const rule = props.rule
  if (!rule?.confidence || !rule.reportInterval) {
    return t('复核告警录像，确认后才告警，存疑或重试失败转人工。')
  }
  const classes = rule.classes.length ? rule.classes : Object.keys(rule.labels)
  const label = classes.length === 1 && detectionClassLabel(rule.labels[classes[0]], currentLocale.value)
  return t('YOLO 检出「{target}」且置信度达 {threshold}% 时送审。确认后才告警，存疑转人工。同类上报间隔 {seconds} 秒。', {
    target: label || t(rule.classes.length ? '所选类别' : '全部类别'),
    threshold: Number((rule.confidence * 100).toFixed(2)),
    seconds: rule.reportInterval
  })
})
const selected = computed(() => selectedReviewModel(props.modelValue, props.options))
const update = (key, value) => emit('update:modelValue', { ...props.modelValue, [key]: value })
const label = item => (item.visionProvider ? t('内置视觉 · 免费') : item.systemProvider ? 'OortCloud LLM' : item.name)
  + ' / ' + item.modelName + (item.available ? '' : ' · ' + t('不可用'))
</script>
<style scoped>
.cloud-review { color: var(--el-text-color-primary); }
.review-heading, .review-title, .review-flow, .review-flow span { display: flex; align-items: center; gap: 7px; }
.review-heading { justify-content: space-between; }
.review-title { font-size: 14px; font-weight: 600; }
.review-title .el-icon { font-size: 17px; color: var(--el-color-primary); }
.review-flow { justify-content: space-evenly; flex-wrap: wrap; padding: 13px 8px; margin: 8px 0; border-radius: 8px; background: var(--el-fill-color-light); font-size: 13px; }
.step-review { color: var(--el-color-primary); font-weight: 600; }
.help, .notice, .review-error { margin: 5px 0 0; line-height: 1.55; color: var(--el-text-color-secondary); font-size: 13px; }
.free { color: #168055; }
.warning, .review-error { color: var(--el-color-danger); }
.cloud-review :deep(.el-form-item) { margin: 15px 0 0; }
.compact { background: white; border: 1px solid var(--el-border-color-lighter); padding: 8px 13px 13px; border-radius: 9px; }
.compact.active { border-color: var(--el-color-primary-light-7); }
.compact:not(.active) { padding-bottom: 8px; }
.compact .help {
  font-size: 12px;
  line-height: 1.65;
  color: var(--el-text-color-regular);
  overflow-wrap: anywhere;
  text-wrap: balance;
  word-break: keep-all;
}
.model-icon { vertical-align: middle; margin-right: 6px; }
</style>
