<template>
  <div v-loading="loading" class="audio-evidence">
    <el-alert v-if="error" type="error" :title="translateUiMessage(error)" :closable="false">
      <el-button link type="primary" @click="load">{{ $tp('重新加载') }}</el-button>
    </el-alert>
    <template v-if="event">
      <div class="cloud-ai-inline">
        <el-tag type="success" data-i18n-ignore>{{ event.matchedLabel || '—' }}</el-tag>
        <el-tag :type="event.triggerSource === 'STREAM' ? 'primary' : 'info'">
          {{ $tp(event.triggerSource === 'STREAM' ? '实时流' : '测试触发') }}
        </el-tag>
        <span>{{ event.deviceName || event.deviceId || $tp('模拟测试') }} · {{ event.modelName || detail.modelName || event.modelId }}</span>
        <span class="cloud-ai-secondary">{{ formatTime(event.detectedAt, currentLocale) }}</span>
      </div>
      <section class="cloud-ai-section">
        <div class="cloud-ai-inline">
          <strong>{{ $tp('录音证据') }}</strong>
          <a v-if="event.audioUrl" :href="event.audioUrl" download>{{ $tp('下载音频') }}</a>
        </div>
        <audio v-if="event.audioUrl" controls preload="metadata" :src="event.audioUrl" @error="playbackFailed = true" />
        <el-button v-if="!event.audioUrl || playbackFailed" link type="primary" @click="load">{{ $tp('刷新证据') }}</el-button>
        <p class="cloud-ai-help">
          {{ $tp('触发前录音（秒）') }}: {{ formatSeconds(detail.actualPreSeconds ?? event.actualPreSeconds) }} ·
          {{ $tp('触发后录音（秒）') }}: {{ formatSeconds(detail.actualPostSeconds ?? event.actualPostSeconds) }} ·
          {{ $tp('时长') }}: {{ event.audioDurationMs ?? detail.audioDurationMs ?? '—' }} ms
        </p>
      </section>
      <AudioMatches :matches="detail.matches || event.matches || []" />
      <p class="cloud-ai-help">{{ $tp('事件编号：') }}{{ event.eventId ?? event.id }}</p>
    </template>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { currentLocale, translateUiMessage } from '@/i18n'
import { audioMonitor } from '@/api/audioMonitor'
import { cloudError } from '@/api/cloudAi'
import { formatSeconds } from '@/utils/audioMonitor.mjs'
import AudioMatches from '@/components/AudioMatches.vue'
import { formatTime } from './presentation'
import './cloud-ai.css'

const props = defineProps({ eventId: { type: [String, Number], required: true } })
const event = ref(null), loading = ref(false), error = ref(''), playbackFailed = ref(false)
const detail = computed(() => event.value?.detail || {})
let generation = 0
async function load() {
  const request = ++generation
  loading.value = true
  error.value = ''
  event.value = null
  playbackFailed.value = false
  try {
    const data = await audioMonitor.event(props.eventId)
    if (request === generation) event.value = data
  } catch (reason) {
    if (request === generation) error.value = cloudError(reason)
  } finally {
    if (request === generation) loading.value = false
  }
}
watch(() => props.eventId, load, { immediate: true })
onBeforeUnmount(() => generation++)
</script>

<style scoped>
.audio-evidence { min-width: 0; min-height: 64px; width: 100%; overflow-wrap: anywhere; }
.cloud-ai-inline { flex-wrap: wrap; }
audio { width: 100%; margin-top: 10px; }
a { color: var(--el-color-primary); }
</style>
