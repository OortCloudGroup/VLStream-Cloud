<template>
  <el-dialog :model-value="true" append-to-body align-center :title="$tp('测试触发') + ' · ' + rule.name"
    width="min(600px, 94vw)" :close-on-click-modal="!running" :close-on-press-escape="!running"
    :show-close="!running" @close="emit('close')">
    <div class="simulation">
      <el-upload drag :accept="AUDIO_ACCEPT" :auto-upload="false" :show-file-list="false" :disabled="running" @change="choose">
        <strong>{{ file?.name || $tp('拖入音频或点击选择文件') }}</strong>
        <div>WAV · MP3 · M4A · OGG · FLAC · WebM / ≤ 500 MiB</div>
      </el-upload>
      <el-switch v-model="createEvent" :disabled="running" :active-text="$tp('命中后写入事件中心（验证完整闭环）')" />
      <el-alert v-if="error" type="error" :title="translateUiMessage(error)" :closable="false" />
      <template v-if="result">
        <div>
          <el-tag :type="result.triggered ? 'success' : 'info'">{{ $tp(result.triggered ? '已触发' : '未触发') }}</el-tag>
          {{ result.durationMs }} ms
        </div>
        <AudioMatches v-if="result.matches?.length" :matches="result.matches" />
        <audio v-if="clip" controls :src="clip" />
        <el-alert v-if="result.eventId != null" type="success" :closable="false" show-icon :title="$tp('已写入事件中心')">
          <el-button link type="primary" @click="emit('handle', result.eventId)">{{ $tp('前往事件处置') }}</el-button>
        </el-alert>
      </template>
    </div>
    <template #footer>
      <el-button :disabled="running" @click="emit('close')">{{ $tp('关闭') }}</el-button>
      <el-button type="primary" :loading="running" :disabled="!file" @click="detect">{{ $tp('开始检测') }}</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { onBeforeUnmount, ref } from 'vue'
import { translatePhrase, translateUiMessage } from '@/i18n'
import { audioMonitor } from '@/api/audioMonitor'
import { cloudError } from '@/api/cloudAi'
import { AUDIO_ACCEPT } from '@/utils/algorithmTaxonomy.mjs'
import { validAudioFile } from '@/utils/audioMonitor.mjs'
import AudioMatches from '@/components/AudioMatches.vue'

const props = defineProps({ rule: { type: Object, required: true } })
const emit = defineEmits(['close', 'handle', 'created'])
const createEvent = ref(true), running = ref(false), file = ref(null)
const error = ref(''), result = ref(null), clip = ref('')
let disposed = false
function reset() {
  if (clip.value) URL.revokeObjectURL(clip.value)
  clip.value = ''
  error.value = ''
  result.value = null
}
function choose(entry) {
  reset()
  file.value = validAudioFile(entry.raw, 500 * 1024 * 1024) ? entry.raw : null
  if (!file.value) error.value = translatePhrase('请选择支持的非空音频文件，最大 500 MiB')
}
async function detect() {
  if (running.value || !file.value) return
  running.value = true
  reset()
  try {
    const { audioBase64, ...data } = await audioMonitor.simulate(props.rule.id, file.value, createEvent.value)
    if (disposed) return
    result.value = data
    if (data.eventId != null) emit('created')
    if (audioBase64) {
      const bytes = Uint8Array.from(atob(audioBase64), char => char.charCodeAt(0))
      clip.value = URL.createObjectURL(new Blob([bytes], { type: data.audioMimeType || 'audio/wav' }))
    }
  } catch (reason) {
    error.value = cloudError(reason)
  } finally {
    running.value = false
  }
}
onBeforeUnmount(() => { disposed = true; reset() })
</script>

<style scoped>
.simulation { display: grid; grid-template-columns: minmax(0, 1fr); gap: 14px; max-height: 65vh; overflow: auto; }
.simulation :deep(.el-upload-dragger) { padding: 25px 10px; line-height: 1.8; overflow-wrap: anywhere; }
.simulation :deep(.el-switch) { height: auto; white-space: normal; }
.simulation :deep(.el-switch__label) { height: auto; }
audio { width: 100%; }
</style>
