<!-- SPDX-License-Identifier: MIT -->
<template>
  <button v-if="canReview" class="event-review-button" type="button" :disabled="submitting"
          :aria-busy="submitting" :aria-label="$tp('大模型复核')" @click.stop="review">
    <el-icon><Loading v-if="submitting" class="is-loading" /><ChatDotRound v-else /></el-icon>
    <span>{{ $tp('大模型复核') }}</span>
  </button>
  <LlmReviewSettingsDialog v-if="canReview && submitting" :key="eventId" type="EVENT" :target-id="eventId"
    :label="$tp('事件') + ' · ' + eventId" @close="submitting = false" @submitted="showTask" />
</template>

<script setup>
import { computed, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ChatDotRound, Loading } from '@element-plus/icons-vue'
import LlmReviewSettingsDialog from '@/components/LlmReviewSettingsDialog.vue'
import { canAccessPage } from '@/utils/menuAccess.mjs'
import { menuPermissions } from '@/utils/menuAccessState'

defineProps({ eventId: { type: [String, Number], required: true } })
const router = useRouter()
const submitting = ref(false)
const canReview = computed(() => Array.isArray(menuPermissions.value) && canAccessPage('/llm-review-tasks', menuPermissions.value))

function review() { submitting.value = true }
function showTask(taskId) {
  router.push({ path: '/llm-review-tasks', query: { taskId } })
}
</script>

<style scoped>
.event-review-button {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 28px;
  padding: 4px;
  border: 0;
  border-radius: 4px;
  color: var(--el-color-primary);
  background: transparent;
  font: inherit;
  white-space: nowrap;
  cursor: pointer;
}
.event-review-button:hover {
  background: var(--el-color-primary-light-9);
}
.event-review-button:disabled { opacity: 0.6; cursor: wait; }
.event-review-button:focus-visible {
  outline: 2px solid var(--el-color-primary);
  outline-offset: 2px;
}
</style>
