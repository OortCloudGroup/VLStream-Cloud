<!-- SPDX-License-Identifier: MIT -->
<template>
  <div class="parameters">
    <label>
      <span>{{ $tp('复核置信度阈值') }}</span>
      <el-input-number :model-value="confidencePercent(value.decisionThreshold)" :min="1" :max="100" :step="1"
        :disabled="disabled" :aria-label="name + ' · ' + $tp('复核置信度阈值')" :value-on-clear="confidencePercent(value.decisionThreshold)"
        @change="change('decisionThreshold', $event)">
        <template #suffix>%</template>
      </el-input-number>
    </label>
    <label>
      <span>{{ $tp('失败重试次数') }}</span>
      <el-input-number :model-value="Number(value.maxRetries)" :min="0" :max="5" :step="1" :precision="0"
        :disabled="disabled" :aria-label="name + ' · ' + $tp('失败重试次数')" :value-on-clear="Number(value.maxRetries)"
        @change="change('maxRetries', $event)" />
    </label>
  </div>
</template>

<script setup>
import { confidencePercent } from '@/utils/deviceReview.mjs'
defineProps({ value: { type: Object, required: true }, name: String, disabled: Boolean })
const emit = defineEmits(['change'])
function change(key, value) {
  if (!Number.isFinite(value)) return
  emit('change', key, key === 'decisionThreshold' ? Math.round(value * 100) / 10000 : value)
}
</script>

<style scoped>
.parameters, label { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; }
.parameters { margin-top: 10px; column-gap: 26px; }
label { font-size: 13px; }
label > span { min-width: 96px; }
.el-input-number { width: 130px; }
</style>
