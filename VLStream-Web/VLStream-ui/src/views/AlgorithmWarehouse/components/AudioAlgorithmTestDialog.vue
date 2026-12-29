<template>
  <el-dialog
    :model-value="true"
    append-to-body
    align-center
    width="min(720px, 94vw)"
    :close-on-click-modal="!running && !recording && !requesting"
    @close="close"
  >
    <template #header
      ><div class="line">
        <strong>{{ $tp('在线试跑') }} · {{ algorithm.name }}</strong
        ><el-tag type="success">{{ $tp('音频') }}</el-tag
        ><el-tag>{{ $tp(getCategoryLabel(task)) }}</el-tag>
      </div></template
    >
    <div class="playground">
      <el-form label-position="top" :disabled="running" @submit.prevent>
        <div class="line engine">
          <span>{{ $tp('运行方式') }}</span>
          <el-radio-group v-model="engine" size="small" :aria-label="$tp('运行方式')" @change="changeEngine">
            <el-radio-button value="relay">{{ $tp('大模型中转') }}</el-radio-button>
            <el-radio-button value="local">{{ $tp('本地音频模型（CPU）') }}</el-radio-button>
          </el-radio-group>
          <el-tag v-if="local && runtime" :type="runtime.ready ? 'success' : 'warning'">
            {{ $tp(runtime.ready ? 'CPU 引擎就绪' : 'CPU 引擎未就绪') }}
          </el-tag>
          <small v-if="local && runtime?.missing?.length">{{ runtime.missing.join(', ') }}</small>
        </div>
        <template v-if="local">
          <AudioModelSelect v-if="localLoading || runtime" v-model="localModelId" :models="localModels"
            :loading="localLoading" @update:model-value="resetResult" />
          <el-button v-else link type="primary" @click="changeEngine">{{ $tp('重新加载') }}</el-button>
        </template>
        <div v-else class="pair">
          <el-form-item :label="$tp('中转服务')" required>
            <el-select v-model="providerId" :loading="loading" @change="changeProvider">
              <el-option
                v-for="service in providers"
                :key="service.id"
                :value="String(service.id)"
                :label="serviceName(service) + ' · ' + $tp(status(service))"
              >
                {{ serviceName(service) }}
                <el-tag size="small" :type="usable(service) ? 'success' : 'info'">{{
                  $tp(status(service))
                }}</el-tag>
              </el-option>
            </el-select>
          </el-form-item>
          <el-form-item :label="$tp('模型名称')" required>
            <el-select
              v-model="form.modelName"
              filterable
              allow-create
              default-first-option
              :placeholder="$tp('选择或输入模型名称')"
            >
              <el-option v-for="name in models" :key="name" :value="name" /> </el-select
            ><small>{{ $tp('推荐') }}：{{ hint }}</small>
          </el-form-item>
        </div>
        <el-alert
          v-if="!local && !loading && !error && !usable(provider)"
          type="warning"
          :closable="false"
          :title="$tp('请在大模型管理中启用中转服务并完成授权或配置 API Key。')"
        />
        <template v-if="tts">
          <el-form-item :label="$tp('合成文本')" required
            ><el-input v-model="form.text" type="textarea" :rows="4" maxlength="4000" show-word-limit
          /></el-form-item>
          <div v-if="!local" class="pair">
            <el-form-item :label="$tp('音色')"
              ><el-select v-model="form.voice" filterable allow-create default-first-option
                ><el-option
                  v-for="name in ['alloy', 'nova', 'echo', 'fable', 'onyx', 'shimmer']"
                  :key="name"
                  :value="name" /></el-select
            ></el-form-item>
            <el-form-item :label="$tp('输出格式')"
              ><el-select v-model="form.responseFormat"
                ><el-option
                  v-for="name in ['mp3', 'wav', 'opus', 'flac']"
                  :key="name"
                  :value="name" /></el-select
            ></el-form-item>
          </div>
        </template>
        <template v-else>
          <el-upload
            v-if="!file"
            drag
            :disabled="recording || requesting"
            :accept="AUDIO_ACCEPT"
            :auto-upload="false"
            :show-file-list="false"
            :on-change="(entry) => choose(entry.raw)"
          >
            <strong>{{ $tp('拖入音频或点击选择文件') }}</strong
            ><br /><small>WAV · MP3 · M4A · OGG · FLAC · WebM / ≤ {{ local ? '500 MiB' : '25 MiB' }}</small>
          </el-upload>
          <div v-if="file" class="line">
            <span>{{ file.name }} · {{ (file.size / 1024).toFixed(1) }} KiB</span
            ><el-button link type="danger" @click="choose(null)">{{ $tp('清除') }}</el-button
            ><audio controls :src="preview" />
          </div>
          <div v-else class="line recorder">
            <el-button
              round
              :loading="requesting"
              :type="recording ? 'danger' : 'primary'"
              plain
              @click="toggleRecording"
              >{{ $tp(recording ? '停止录音' : '麦克风录音') }}</el-button
            ><span v-if="recording">{{ formatDurationMs(elapsed) }}</span>
          </div>
          <el-form-item v-if="local && classification" :label="$tp('置信度阈值')" required>
            <el-input-number v-model="confidence" :min="0.01" :max="1" :step="0.05" :precision="2" />
          </el-form-item>
          <div v-if="!classification" :class="{ pair: !local }">
            <el-form-item v-if="!local" :label="$tp('源语言')"
              ><el-input v-model="form.language" clearable :placeholder="$tp('留空自动检测，如 zh、en、ja')"
            /></el-form-item>
            <el-form-item v-if="wake" :label="$tp('唤醒词')" required
              ><el-input v-model="form.wakeWord" :placeholder="$tp('你好小维, 小维同学')"
            /></el-form-item>
            <el-form-item v-if="translation" :label="$tp('目标语言')" required
              ><el-select v-model="form.targetLanguage" filterable allow-create default-first-option
                ><el-option
                  v-for="name in ['zh-CN', 'en', 'ja', 'ko', 'fr', 'de', 'es']"
                  :key="name"
                  :value="name" /></el-select
            ></el-form-item>
          </div>
          <el-form-item v-else :label="$tp(voiceprint ? '候选说话人/标签' : '候选标签')"
            ><el-input
              v-model="form.candidateLabels"
              :placeholder="
                $tp(voiceprint ? '多个候选用逗号分隔' : '警报声, 玻璃破碎, 人声, 车辆鸣笛, 环境噪声')
              "
            /><small v-if="voiceprint">{{
              $tp('确认说话人身份需要参考声纹，仅凭候选名称无法验证身份。')
            }}</small></el-form-item
          >
          <el-form-item
            v-if="!wake && !local"
            :label="$tp(classification ? '附加说明' : translation ? '提示词' : '识别提示词')"
            ><el-input v-model="form.prompt" clearable
          /></el-form-item>
        </template>
      </el-form>
      <div ref="output" aria-live="polite">
        <el-alert v-if="error" type="error" :closable="false" :title="error" />
        <section v-if="result">
          <div class="line">
            <strong>{{ $tp('试跑结果') }}</strong
            ><el-tag>{{ result.durationMs }} ms</el-tag
            >
            <template v-if="local">
              <el-tag>{{ $tp('本地 CPU') }}</el-tag>
              <el-tag :type="result.triggered ? 'success' : 'info'">{{ $tp(result.triggered ? '已触发' : '未触发') }}</el-tag>
              <span>{{ result.modelName }}</span>
            </template>
            <span v-else>{{ result.providerName }} · {{ result.modelName }}</span>
          </div>
          <template v-if="sound"
            ><audio controls :src="sound" /><a
              :href="sound"
              :download="result.audioFilename || 'speech.' + form.responseFormat"
              >{{ $tp('下载音频') }}</a
            ></template
          >
          <AudioMatches v-if="local && (classification || wake) && result.matches?.length" :matches="result.matches" />
          <div v-if="local && voiceprint && result.speaker" class="line">
            <strong>{{ $tp('说话人') }}：</strong><el-tag type="success">{{ result.speaker }}</el-tag>
          </div>
          <div v-if="wake && (local ? result.matches?.length : true)" class="line">
            <el-tag v-if="!local" :type="result.triggered ? 'success' : 'info'">{{
              $tp(result.triggered ? '已触发唤醒' : '未触发')
            }}</el-tag
            ><el-tag v-for="word in result.matchedWords" :key="word">{{ word }}</el-tag>
          </div>
          <div :class="{ pair: translation }">
            <div v-for="field in textFields" :key="field">
              <strong>{{ $tp(field === 'translatedText' ? '译文' : '原转写') }}</strong
              ><el-button type="primary" link @click="copy(result[field])">{{ $tp('复制') }}</el-button>
              <p>{{ result[field] }}</p>
            </div>
          </div>
          <template v-if="classification && !local"
            ><p>{{ result.summary }}</p>
            <div class="line">
              <span v-if="result.speaker">{{ $tp('说话人') }}：{{ result.speaker }}</span
              ><span v-if="result.confidence != null">{{ $tp('置信度') }}：{{ result.confidence }}</span
              ><el-tag v-for="(prediction, index) in result.predictions" :key="index">{{ prediction }}</el-tag>
            </div>
            <details v-if="result.rawText">
              <summary>{{ $tp('原始响应') }}</summary>
              <p>{{ result.rawText }}</p>
            </details></template
          >
        </section>
      </div>
    </div>
    <template #footer
      ><el-button @click="close">{{ $tp('关闭') }}</el-button
      ><el-button
        type="primary"
        :loading="running"
        :disabled="!canRun || recording || requesting"
        @click="run"
        >{{ $tp('开始试跑') }}</el-button
      ></template
    >
  </el-dialog>
</template>
<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import AudioModelSelect from '@/components/AudioModelSelect.vue'
import AudioMatches from '@/components/AudioMatches.vue'
import { localAudioFields, validAudioFile } from '@/utils/audioMonitor.mjs'
import { translatePhrase as uiText } from '@/i18n'
import {
  getAudioLocalModels,
  getAudioTestProviders,
  getAudioTestProviderModels,
  runAudioAlgorithmTest
} from '@/api/algorithmManagement'
import {
  getCategoryLabel,
  AUDIO_ACCEPT,
  formatDurationMs
} from '@/utils/algorithmTaxonomy.mjs'
const props = defineProps({ algorithm: { type: Object, required: true } })
const emit = defineEmits(['close'])
const task = props.algorithm.category
const tts = task === 'speechSynthesis',
  wake = task === 'speechWakeup',
  translation = task === 'speechTranslation'
const voiceprint = task === 'voiceprintRecognition',
  classification = voiceprint || task === 'soundClassification'
const hint = tts
  ? 'tts-1'
  : classification
    ? 'gpt-4o-audio-preview / qwen-omni'
    : 'whisper-1 / gpt-4o-mini-transcribe'
const campusWake = wake && props.algorithm.catalogSeed && props.algorithm.name === '防欺凌关键词告警'
const asrModel = /sensevoice|whisper|funasr|paraformer|transcribe|asr/i
const form = reactive({
  modelName: '',
  ...(campusWake && { wakeWord: '救命,别打我,帮帮我' }),
  ...(tts && { text: '', voice: 'alloy', responseFormat: 'mp3' }),
  ...(translation && { targetLanguage: 'zh-CN' })
})
const providers = ref([]),
  providerId = ref(''),
  models = ref([]),
  loading = ref(true)
const provider = computed(() => providers.value.find((item) => String(item.id) === providerId.value))
const serviceName = (item) => (item.systemProvider ? uiText('内置 · OortCloud') : item.name)
const usable = (item) =>
  item?.enabled && item.apiKeyConfigured && (item.systemProvider ? item.authorized : item.authorized !== false)
const status = (item) => (!item.enabled ? '未启用' : usable(item) ? '已授权' : '未授权')
const file = ref(null),
  preview = ref(''),
  sound = ref(''),
  result = ref(null),
  error = ref(''),
  output = ref(null)
const recording = ref(false),
  requesting = ref(false),
  elapsed = ref(0),
  running = ref(false)
const engine = ref('relay')
const local = computed(() => engine.value === 'local')
const runtime = ref(null), localModels = ref([]), localModelId = ref(''), localLoading = ref(false)
const confidence = ref(0.5)
const canRun = computed(() => local.value
  ? runtime.value?.ready && localModels.value.some(model => String(model.id) === localModelId.value && model.ready)
    && (!classification || (confidence.value >= 0.01 && confidence.value <= 1))
  : usable(provider.value))
let localVersion = 0
async function changeEngine() {
  resetResult()
  const request = ++localVersion
  if (!local.value) return
  localLoading.value = true
  runtime.value = null
  localModels.value = []
  localModelId.value = ''
  try {
    const { data } = await getAudioLocalModels({ category: task })
    if (disposed || request !== localVersion) return
    runtime.value = data.runtime
    localModels.value = data.models || []
    const first = localModels.value.find(model => model.ready)
    if (first) localModelId.value = String(first.id)
  } catch (reason) {
    if (!disposed && request === localVersion) error.value = message(reason)
  } finally {
    if (request === localVersion) localLoading.value = false
  }
}
const textFields = computed(() =>
  ['transcript', 'translatedText'].filter((field) => result.value?.[field] != null)
)
let disposed = false,
  version = 0,
  recorder,
  timer
function message(reason) {
  const body = reason?.response?.data
  return body?.msg || body?.message || reason?.msg || reason?.message || String(reason)
}
onMounted(async () => {
  try {
    const response = await getAudioTestProviders()
    if (disposed) return
    providers.value = response.data || []
    const first = providers.value.find(usable) || providers.value[0]
    if (first) {
      providerId.value = String(first.id)
      changeProvider()
    }
  } catch (reason) {
    if (!disposed && !local.value) error.value = message(reason)
  } finally {
    loading.value = false
  }
})
async function changeProvider() {
  const current = ++version
  if (!local.value) resetResult()
  models.value = []
  form.modelName = provider.value?.modelName || ''
  if (campusWake && !asrModel.test(form.modelName)) form.modelName = ''
  const initialModel = form.modelName
  if (!usable(provider.value)) return
  try {
    const response = await getAudioTestProviderModels(providerId.value)
    if (current === version && Array.isArray(response.data)) {
      models.value = response.data
      if (form.modelName === initialModel) {
        const pattern = tts
          ? /tts|speech|cosyvoice/i
          : classification
            ? /audio|omni/i
            : asrModel
        const match = models.value.find(name => pattern.test(name))
        if (match) form.modelName = match
      }
    }
  } catch {
    if (current === version) models.value = []
  }
}
function resetResult() {
  error.value = ''
  result.value = null
  if (sound.value) URL.revokeObjectURL(sound.value)
  sound.value = ''
}
function choose(input) {
  resetResult()
  const maxBytes = local.value ? 500 * 1024 * 1024 : 25 * 1024 * 1024
  if (input && !validAudioFile(input, maxBytes)) {
    choose(null)
    error.value = uiText(local.value ? '请选择支持的非空音频文件，最大 500 MiB' : '请选择支持的非空音频文件，最大 25 MiB')
    return
  }
  if (preview.value) URL.revokeObjectURL(preview.value)
  file.value = input
  preview.value = input ? URL.createObjectURL(input) : ''
}
function release(stream) {
  stream?.getTracks().forEach((track) => track.stop())
  clearInterval(timer)
  recording.value = false
}
async function toggleRecording() {
  if (recording.value) {
    if (recorder.state === 'inactive') return
    recorder.stop()
    requesting.value = true
    return
  }
  requesting.value = true
  error.value = ''
  let stream
  try {
    const mimeType = ['audio/webm', 'audio/ogg', 'audio/mp4'].find((type) =>
      MediaRecorder.isTypeSupported(type)
    )
    if (!mimeType) throw new Error()
    stream = await navigator.mediaDevices.getUserMedia({ audio: true })
    if (disposed) return release(stream)
    recorder = new MediaRecorder(stream, { mimeType })
    const chunks = []
    let size = 0
    recorder.ondataavailable = (event) => {
      size += event.data.size
      if (size <= 25 * 1024 * 1024) chunks.push(event.data)
      else if (recorder.state === 'recording') recorder.stop()
    }
    recorder.onerror = () => {
      recorder.onstop = null
      release(stream)
      requesting.value = false
      error.value = uiText('录音失败，请检查麦克风或上传音频文件。')
    }
    recorder.onstop = () => {
      release(stream)
      requesting.value = false
      if (disposed) return
      if (size > 25 * 1024 * 1024) {
        error.value = uiText('录音超过 25 MiB，请重新录制')
        return
      }
      choose(
        new File(chunks, 'recording.' + (mimeType === 'audio/mp4' ? 'm4a' : mimeType.slice(6)), {
          type: mimeType
        })
      )
    }
    recorder.start(1000)
    recording.value = true
    elapsed.value = 0
    const start = Date.now()
    timer = setInterval(() => {
      elapsed.value = Date.now() - start
    }, 500)
  } catch {
    release(stream)
    error.value = uiText('无法录音，请检查浏览器支持、HTTPS 和麦克风权限，或上传音频文件。')
  } finally {
    requesting.value = false
  }
}
async function copy(text) {
  try {
    await navigator.clipboard.writeText(text)
    ElMessage.success(uiText('已复制'))
  } catch {
    ElMessage.warning(uiText('无法访问剪贴板，请手动复制'))
  }
}
async function run() {
  if (running.value || !canRun.value || recording.value || requesting.value) return
  resetResult()
  try {
    if (!local.value && !form.modelName.trim()) throw new Error(uiText('请输入模型名称'))
    if (tts ? !form.text.trim() : !file.value)
      throw new Error(uiText(tts ? '请输入合成文本' : '请上传或录制音频'))
    if (wake && !/[^,，\s]/.test(form.wakeWord || '')) throw new Error(uiText('请输入唤醒词'))
    if (translation && !form.targetLanguage?.trim()) throw new Error(uiText('请选择目标语言'))
    running.value = true
    const data = new FormData()
    const fields = local.value
      ? localAudioFields(task, localModelId.value, form, confidence.value)
      : { providerId: providerId.value, ...form }
    for (const [key, value] of Object.entries(fields)) if (value?.trim()) data.append(key, value.trim())
    if (file.value) data.append('file', file.value)
    const response = await runAudioAlgorithmTest(String(props.algorithm.id), data)
    if (disposed) return
    if (!response.data || response.success === false || (response.code && response.code !== 200))
      throw new Error(response.msg || response.message || uiText('试跑失败'))
    const payload = response.data
    if (tts) {
      if (!payload.audioBase64) throw new Error(uiText(local.value ? '本地合成未返回音频' : '中转服务未返回音频'))
      const bytes = Uint8Array.from(atob(payload.audioBase64), (char) => char.charCodeAt(0))
      sound.value = URL.createObjectURL(new Blob([bytes], { type: payload.audioMimeType || 'audio/wav' }))
    }
    result.value = payload
  } catch (reason) {
    if (!disposed) error.value = message(reason)
  } finally {
    running.value = false
    await nextTick()
    output.value?.scrollIntoView({ block: 'nearest' })
  }
}
function cleanup() {
  disposed = true
  version++
  if (recorder?.state === 'recording') recorder.stop()
  release(recorder?.stream)
  choose(null)
}
function close() {
  cleanup()
  emit('close')
}
onBeforeUnmount(cleanup)
</script>
<style scoped>
.playground {
  max-height: calc(90vh - 144px);
  overflow: auto;
  padding: 4px 8px;
  overflow-wrap: anywhere;
}
.pair {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
}
.line {
  display: flex;
  align-items: center;
  gap: 10px;
  flex-wrap: wrap;
  overflow-wrap: anywhere;
}
.line > * {
  min-width: 0;
  max-width: 100%;
}
.engine { margin-bottom: 14px; }
.recorder {
  justify-content: center;
  margin: 12px 0;
}
small {
  color: #63718a;
  line-height: 22px;
}
section {
  background: #f5f8ff;
  padding: 16px;
  border-radius: 12px;
}
section :is(.line, details),
.el-alert {
  margin-bottom: 12px;
}
section :deep(.el-tag) {
  height: auto;
  white-space: normal;
  padding: 5px;
}
p {
  white-space: pre-wrap;
}
audio {
  width: 100%;
  margin: 8px 0;
}
@media (max-width: 580px) {
  .pair {
    grid-template-columns: 1fr;
    gap: 0;
  }
}
</style>
