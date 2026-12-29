<template>
  <el-button v-if="canReview" link type="primary" :aria-expanded="visible"
    :aria-label="label + ' · ' + $tp('大模型复核')" @click.stop="visible = true">{{ $tp('大模型复核') }}</el-button>
  <DeviceReviewDialog v-if="canReview && visible && type === 'DEVICE'" :key="targetId" :row-id="rowId"
    :device-id="targetId" :label="label" @close="visible = false" />
  <LlmReviewSettingsDialog v-else-if="canReview && visible" :key="type + ':' + targetId" :type="type" :target-id="targetId"
    :label="label" @close="visible = false" />
</template>

<script setup>
import { computed, ref, defineAsyncComponent } from 'vue'
import { canAccessPage } from '@/utils/menuAccess.mjs'
import { menuPermissions } from '@/utils/menuAccessState'
const DeviceReviewDialog = defineAsyncComponent(() => import('./DeviceReviewDialog.vue'))
const LlmReviewSettingsDialog = defineAsyncComponent(() => import('./LlmReviewSettingsDialog.vue'))

const props = defineProps({
  type: { type: String, required: true },
  targetId: { type: [Number, String], required: true },
  rowId: [Number, String],
  label: { type: String, required: true }
})
const canReview = computed(() => Array.isArray(menuPermissions.value) && canAccessPage('/llm-review-tasks', menuPermissions.value))
const visible = ref(false)
</script>
