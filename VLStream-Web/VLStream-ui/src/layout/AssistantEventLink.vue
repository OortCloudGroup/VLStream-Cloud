<template>
  <RouterLink v-if="allowed" class="event-link" :to="{ path: '/event-management', query: { eventId } }"
    target="_blank" rel="noopener">{{ $tp('查看平台事件') }} #{{ eventId }} ↗</RouterLink>
  <span v-else>{{ $tp('平台事件') }} #{{ eventId }}</span>
  <button v-if="allowed && multi" type="button" :disabled="loading" @click="check">
    {{ $tp(loading ? '正在查询…' : '查询投递状态') }}
  </button>
  <div v-if="receipt" role="status" class="receipt" data-i18n-ignore>{{ receipt }}</div>
</template>

<script setup>
import { onBeforeUnmount, ref } from 'vue'
import { readAssistantDelivery } from '@/api/businessAssistant'
import { assistantErrorMessage } from '@/utils/assistantConversation.mjs'

const props = defineProps({ eventId: String, conversationId: String, allowed: Boolean, multi: Boolean })
const receipt = ref(''), loading = ref(false)
const controller = new AbortController()
async function check() {
  if (loading.value) return
  loading.value = true
  try {
    receipt.value = await readAssistantDelivery(props.conversationId, props.eventId, controller.signal)
  } catch (error) {
    receipt.value = assistantErrorMessage(error, '暂时无法查询投递状态')
  } finally {
    loading.value = false
  }
}
onBeforeUnmount(() => controller.abort())
</script>

<style scoped>
.event-link { display:inline-block; margin-top:6px; color:#2656bc; text-decoration:underline; text-underline-offset:3px; overflow-wrap:anywhere; }
button { border:none; background:none; padding:4px 0; margin-inline-start:10px; cursor:pointer; color:#2656bc; font:inherit; font-size:13px; }
.receipt { margin-top:6px; font-size:13px; color:#584126; line-height:1.55; overflow-wrap:anywhere; }
</style>
