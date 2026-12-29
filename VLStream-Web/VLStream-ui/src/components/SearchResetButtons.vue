<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<template>
  <div class="search-buttons">
    <el-button type="primary" @click="handleSearch">
      <el-icon><Search /></el-icon> {{ $tp('搜索') }} </el-button>
    <el-button @click="handleReset">
      <el-icon><Refresh /></el-icon> {{ $tp('重置') }} </el-button>
  </div>
</template>

<script setup>
import { Search, Refresh } from '@element-plus/icons-vue'

const emit = defineEmits(['search', 'reset'])

const handleSearch = () => {
  emit('search')
}

const handleReset = () => {
  emit('reset')
}
</script>

<style scoped lang="scss">
.search-buttons {
  display: flex;
  gap: 12px;
  flex-shrink: 0;
}
</style>