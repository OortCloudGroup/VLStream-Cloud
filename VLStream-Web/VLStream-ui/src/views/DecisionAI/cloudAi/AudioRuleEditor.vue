<template>
  <el-drawer class="audio-rule-drawer" :model-value="true" append-to-body size="min(570px, 96vw)" :close-on-click-modal="!saving"
    :close-on-press-escape="!saving" :show-close="!saving" @close="emit('close')"
    :title="$tp(rule.id == null ? '新增音频监听规则' : '编辑音频监听规则')">
    <el-form class="audio-form" label-position="top" :disabled="saving" @submit.prevent>
      <div class="fields name-source">
        <el-form-item :label="$tp('规则名称')" required>
          <el-input v-model="form.name" clearable />
        </el-form-item>
        <el-form-item :label="$tp('来源')">
          <el-radio-group v-model="form.sourceMode" @change="changeSource">
            <el-radio value="SIMULATION">{{ $tp('测试模拟模式') }}</el-radio>
            <el-radio value="CAMERA">{{ $tp('带麦摄像机音轨') }}</el-radio>
          </el-radio-group>
        </el-form-item>
      </div>
      <template v-if="camera">
        <div v-if="form.grantId" class="bound-source">
          <span>{{ rule.camera?.name || rule.camera?.deviceId || $tp('摄像机') }} · {{ rule.camera?.protocol }}</span>
          <el-button link type="primary" @click="replaceCamera">{{ $tp('更换设备') }}</el-button>
        </div>
        <template v-else>
          <div class="fields source">
            <el-form-item :label="$tp('设备协议')" required>
              <el-select v-model="protocol" @change="replaceCamera">
                <el-option v-for="(label, key) in protocols" :key="key" :value="key" :label="$tp(label)" />
              </el-select>
            </el-form-item>
            <el-form-item :label="$tp('摄像机')" required>
              <el-select v-model="deviceId" filterable clearable remote :remote-method="searchDevices"
                :loading="searching" :placeholder="$tp('设备名称')" @change="loadStreams">
                <el-option v-for="device in devices" :key="device.id" :value="String(device.id)"
                  :label="device.deviceName || device.name || device.deviceId"
                  :disabled="protocol === 'VLSTREAM' && device.state !== 'ONLINE'" />
              </el-select>
            </el-form-item>
          </div>
          <el-form-item v-if="deviceId" :label="$tp('视频源')" required>
            <el-select v-model="streamId" :loading="loadingStreams" :placeholder="$tp(streams.length ? '选择视频源' : '无可用视频源')">
              <el-option v-for="stream in streams" :key="stream.streamId || 'main'" :value="stream.streamId || 'main'"
                :label="stream.name || $tp('主码流')" :disabled="!stream.supported" />
            </el-select>
          </el-form-item>
          <el-alert v-if="sourceError" type="error" :closable="false" :title="translateUiMessage(sourceError)" />
        </template>
      </template>
      <div class="fields models">
        <el-form-item :label="$tp('音频算法')" required>
          <el-select v-model="form.algorithmId" filterable :loading="loadingAlgorithms" @change="changeAlgorithm">
            <el-option v-for="algorithm in algorithms" :key="algorithm.id" :value="String(algorithm.id)" :label="algorithm.name" />
          </el-select>
        </el-form-item>
        <AudioModelSelect v-if="form.taskType && !catalogError" v-model="form.modelId" :models="models" :loading="loadingModels" />
      </div>
      <el-alert v-if="catalogError" type="error" :closable="false" :title="translateUiMessage(catalogError)">
        <el-button link type="primary" @click="loadAlgorithms">{{ $tp('重新加载') }}</el-button>
      </el-alert>
      <el-form-item v-if="wake" :label="$tp('唤醒词')" required>
        <el-input v-model="form.keywordsText" type="textarea" :rows="2" :placeholder="$tp('救命, 别打我, 帮帮我')" />
      </el-form-item>
      <div v-else-if="form.taskType" class="fields classification">
        <el-form-item :label="$tp('关注类别')">
          <el-input v-model="form.targetLabels" :placeholder="$tp('多个候选用逗号分隔')" clearable />
        </el-form-item>
        <el-form-item :label="$tp('置信度阈值')" required>
          <el-input-number v-model="form.confidence" :min="0.01" :max="1" :precision="2" :step="0.05" />
        </el-form-item>
      </div>
      <div class="fields seconds">
        <el-form-item :label="$tp('冷却时间（秒）')" required>
          <el-input-number v-model="form.cooldownSeconds" :min="1" :max="3600" :precision="0" />
        </el-form-item>
        <el-form-item :label="$tp('触发前录音（秒）')" required>
          <el-input-number v-model="form.preSeconds" :min="0" :max="30" :precision="0" />
        </el-form-item>
        <el-form-item :label="$tp('触发后录音（秒）')" required>
          <el-input-number v-model="form.postSeconds" :min="1" :max="30" :precision="0" />
        </el-form-item>
      </div>
      <el-switch v-model="form.enabled" :active-text="$tp('保存后立即启用')" />
      <el-alert v-if="error" type="error" :closable="false" :title="translateUiMessage(error)" />
    </el-form>
    <template #footer>
      <el-button :disabled="saving" @click="emit('close')">{{ $tp('取消') }}</el-button>
      <el-button type="primary" :loading="saving" :disabled="!canSave" @click="save">{{ $tp('保存') }}</el-button>
    </template>
  </el-drawer>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { translateUiMessage } from '@/i18n'
import { audioMonitor } from '@/api/audioMonitor'
import { cloudAi, cloudError } from '@/api/cloudAi'
import { authManager } from '@/utils/auth'
import { audioTaskType, buildAudioRulePayload } from '@/utils/audioMonitor.mjs'
import AudioModelSelect from '@/components/AudioModelSelect.vue'

const props = defineProps({ rule: { type: Object, required: true }, protocols: { type: Object, required: true } })
const emit = defineEmits(['close', 'saved'])
const rule = props.rule
const form = reactive({
  id: rule.id, revision: rule.revision, name: rule.name || '', sourceMode: rule.sourceMode || 'SIMULATION',
  grantId: rule.grantId, algorithmId: String(rule.algorithmId ?? ''), modelId: String(rule.modelId ?? ''),
  taskType: rule.taskType, keywordsText: rule.keywordsText || '',
  targetLabels: Array.isArray(rule.targetLabels) ? rule.targetLabels.join(', ') : rule.targetLabels || '',
  confidence: rule.confidence ?? 0.5, cooldownSeconds: rule.cooldownSeconds ?? 30,
  preSeconds: rule.preSeconds ?? 5, postSeconds: rule.postSeconds ?? 10, enabled: rule.enabled ?? true
})
const camera = computed(() => form.sourceMode === 'CAMERA')
const wake = computed(() => form.taskType === 'speech_wakeup')
const algorithms = ref([]), models = ref([]), loadingAlgorithms = ref(false), loadingModels = ref(false)
const protocol = ref(rule.camera?.protocol || 'VLSTREAM'), deviceId = ref(''), streamId = ref('')
const devices = ref([]), streams = ref([]), searching = ref(false), loadingStreams = ref(false)
const catalogError = ref(''), sourceError = ref(''), error = ref(''), saving = ref(false)
const identity = authManager.getIdentitySnapshot()
let deviceRequest = 0, streamRequest = 0, modelRequest = 0, disposed = false
const canSave = computed(() => form.name.trim() && form.algorithmId && form.taskType && !catalogError.value &&
  !loadingAlgorithms.value && !loadingModels.value && models.value.some(model => model.ready && String(model.id) === form.modelId) &&
  (!camera.value || form.grantId || (deviceId.value && streamId.value)) &&
  (wake.value ? /[^,，\s]/.test(form.keywordsText) : form.confidence >= 0.01 && form.confidence <= 1) &&
  [form.cooldownSeconds, form.preSeconds, form.postSeconds].every(Number.isInteger))

async function loadAlgorithms() {
  loadingAlgorithms.value = true
  catalogError.value = ''
  try {
    algorithms.value = await audioMonitor.algorithms()
    if (disposed) return
    if (!form.algorithmId && algorithms.value.length) form.algorithmId = String(algorithms.value[0].id)
    await changeAlgorithm(form.algorithmId, form.modelId)
  } catch (reason) {
    catalogError.value = cloudError(reason)
  } finally {
    loadingAlgorithms.value = false
  }
}
async function changeAlgorithm(id, savedModelId = '') {
  const request = ++modelRequest
  const algorithm = algorithms.value.find(item => String(item.id) === id)
  form.taskType = audioTaskType(algorithm?.category)
  form.modelId = ''
  models.value = []
  catalogError.value = ''
  if (!form.taskType) return
  loadingModels.value = true
  try {
    const data = await audioMonitor.models(form.taskType)
    if (request !== modelRequest) return
    models.value = data
    const selected = savedModelId ? data.find(model => model.ready && String(model.id) === savedModelId)
      : data.find(model => model.ready)
    if (selected) form.modelId = String(selected.id)
  } catch (reason) {
    if (request === modelRequest) catalogError.value = cloudError(reason)
  } finally {
    if (request === modelRequest) loadingModels.value = false
  }
}
function changeSource() {
  if (camera.value && !form.grantId) replaceCamera()
}
function replaceCamera() {
  form.grantId = null
  deviceId.value = ''
  loadStreams()
  searchDevices('')
}
async function searchDevices(name) {
  const request = ++deviceRequest
  searching.value = true
  sourceError.value = ''
  devices.value = []
  try {
    const data = await cloudAi.devices(protocol.value, { pageNum: 1, pageSize: 50, name })
    if (request === deviceRequest) devices.value = data.rows || data.records || data.list || []
  } catch (reason) {
    if (request === deviceRequest) sourceError.value = cloudError(reason)
  } finally {
    if (request === deviceRequest) searching.value = false
  }
}
async function loadStreams() {
  const request = ++streamRequest
  streamId.value = ''
  streams.value = []
  sourceError.value = ''
  loadingStreams.value = Boolean(deviceId.value)
  if (!deviceId.value) return
  try {
    const data = await cloudAi.streams(protocol.value, deviceId.value)
    if (request !== streamRequest) return
    streams.value = data
    const first = data.find(stream => stream.supported)
    if (first) streamId.value = first.streamId || 'main'
  } catch (reason) {
    if (request === streamRequest) sourceError.value = cloudError(reason)
  } finally {
    if (request === streamRequest) loadingStreams.value = false
  }
}
async function save() {
  if (!canSave.value || saving.value || !authManager.isIdentityCurrent(identity)) return
  saving.value = true
  error.value = ''
  try {
    const payload = buildAudioRulePayload(form)
    if (camera.value && !payload.grantId) {
      const grant = await audioMonitor.bindSource({
        protocol: protocol.value, deviceRowId: deviceId.value, streamId: streamId.value === 'main' ? null : streamId.value
      })
      if (disposed || !authManager.isIdentityCurrent(identity)) return
      payload.grantId = grant.grantId
    }
    if (form.id == null) await audioMonitor.create(payload)
    else await audioMonitor.update(form.id, payload)
    if (!disposed) emit('saved')
  } catch (reason) {
    error.value = cloudError(reason)
  } finally {
    saving.value = false
  }
}
onMounted(() => { loadAlgorithms(); changeSource() })
onBeforeUnmount(() => { disposed = true; deviceRequest++; streamRequest++; modelRequest++ })
</script>

<style scoped>
.fields { display: grid; gap: 0 12px; align-items: end; }
.fields > * { min-width: 0; }
.models { grid-template-columns: minmax(0, 2fr) minmax(0, 3fr); align-items: start; }
.name-source { grid-template-columns: minmax(0, 1fr) minmax(0, 1.4fr); }
.audio-form :deep(.el-radio) { margin-inline-end: 12px; height: auto; min-height: 32px; white-space: normal; }
.audio-form :deep(.el-radio__label) { line-height: 1.35; }
:global(.el-drawer.audio-rule-drawer) { padding-bottom: 0; }
.source { grid-template-columns: 32% 1fr; }
.classification { grid-template-columns: 1fr 36%; }
.seconds { grid-template-columns: repeat(auto-fit, minmax(140px, 1fr)); }
.bound-source { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; overflow-wrap: anywhere; }
.audio-form :deep(.el-input-number) { width: 100%; }
.audio-form :deep(.el-form-item__label) { height: auto; line-height: 1.4; }
.audio-form :deep(.el-form-item), .bound-source, .el-alert { margin-bottom: 12px; }
@media (max-width: 460px) { .fields { grid-template-columns: 1fr; } }
</style>
