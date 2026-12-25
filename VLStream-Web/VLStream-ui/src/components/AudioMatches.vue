<template>
  <el-table :data="matches" max-height="220" size="small">
    <el-table-column :label="$tp('关键词 / 类别')" min-width="105">
      <template #default="{ row }"><span data-i18n-ignore>{{ row.label }}</span></template>
    </el-table-column>
    <el-table-column :label="$tp('置信度')" align="right">
      <template #default="{ row }">{{ formatConfidence(row.confidence) }}</template>
    </el-table-column>
    <el-table-column :label="$tp('触发时刻')" align="right">
      <template #default="{ row }">{{ row.offsetMs == null ? '—' : row.offsetMs + ' ms' }}</template>
    </el-table-column>
  </el-table>
</template>

<script setup>
import { formatConfidence } from '@/utils/audioMonitor.mjs'

defineProps({ matches: { type: Array, required: true } })
</script>
