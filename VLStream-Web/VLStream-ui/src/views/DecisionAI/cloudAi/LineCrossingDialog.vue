<template>
  <el-dialog
    v-model="visible"
    title="双向过线统计"
    width="min(860px, 96vw)"
    align-center
    :show-close="!saving"
    :close-on-press-escape="!saving"
    :close-on-click-modal="false"
    @close="cancelCapture"
    @closed="$emit('close')"
  >
    <div class="binding">
      <div><strong>{{ binding.camera.name }}</strong><span>{{ binding.rule.name }}</span></div>
      <el-switch v-model="enabled" aria-label="启用双向过线统计" active-text="启用统计" :disabled="saving" />
    </div>
    <el-form v-if="enabled" label-position="top" :disabled="saving" class="rule-form">
      <el-form-item label="统计对象">
        <el-select v-model="classId" filterable placeholder="选择模型能识别的类别">
          <el-option v-for="(label, key) in binding.rule.labels" :key="key" :value="Number(key)" :label="detectionClassLabel(label, currentLocale)" />
        </el-select>
      </el-form-item>
      <div class="image-toolbar">
        <strong>画面标定</strong>
        <div>
          <el-button v-if="canCapture" size="small" :disabled="saving" @click="capturing ? cancelCapture() : startCapture()">
            {{ capturing ? '取消实时取帧' : '从实时画面取帧' }}
          </el-button>
          <el-button size="small" :disabled="saving" @click="fileInput.click()">选择本机截图</el-button>
        </div>
        <input ref="fileInput" type="file" accept="image/jpeg,image/png,image/webp" hidden @change="chooseImage" />
      </div>
      <div class="canvas-area" v-loading="fetching && !capturing && !source">
        <div v-if="capturing" class="live" @playing.capture="waitForFrame">
          <VlsDevicePlayer
            v-if="binding.camera.protocol === 'VLSTREAM'"
            :device="{ id: binding.camera.deviceRowId, online: binding.camera.online === true }"
            :stream-id="binding.camera.streamId"
          />
          <RtspDevicePlayer v-else :device-id="binding.camera.deviceRowId" :protocol="binding.camera.protocol" />
        </div>
        <div v-else-if="source" class="picture">
          <img :key="source" :src="source" alt="当前摄像机标定参考画面" @load="imageLoaded" @error="imageFailed" />
          <svg
            v-if="dimensions"
            :viewBox="`0 0 1000 ${height}`"
            preserveAspectRatio="none"
            aria-label="计数线，点选两个端点完成画线"
            @click="placePoint"
          >
            <g v-if="drawing">
              <line class="outline" :x1="drawing.a.x" :y1="drawing.a.y" :x2="drawing.b.x" :y2="drawing.b.y" />
              <line class="gate" :x1="drawing.a.x" :y1="drawing.a.y" :x2="drawing.b.x" :y2="drawing.b.y" />
              <path :d="drawing.arrow" class="arrow-outline" />
              <path :d="drawing.arrow" class="arrow" />
            </g>
            <circle v-for="(p, index) in points" :key="index" class="point" :cx="p.x * 1000" :cy="p.y * height" r="6" />
          </svg>
        </div>
        <span v-else class="empty-picture">{{ imageMessage || '可选择这路摄像机的原始截图进行标定' }}</span>
      </div>
      <p v-if="capturing" class="source-note">正在获取所选视频源的首帧。</p>
      <p v-else-if="source" class="source-note">
        {{ localUrl ? frameLabel : `该摄像机最近原图${capturedAt ? ' · ' + formatTime(capturedAt) : ''}` }}
      </p>
      <div class="line-tools">
        <span>{{ instruction }}</span>
        <el-button size="small" :disabled="!points.length || saving" @click="points = []">重画</el-button>
        <el-button size="small" :disabled="!drawing || saving" @click="positiveIn = !positiveIn">翻转进入方向</el-button>
      </div>
      <details v-if="dimensions" class="coordinates">
        <summary>按坐标设置端点</summary>
        <div v-for="(point, index) in coordinates" :key="index" class="coordinate-row">
          <span>端点 {{ index === 0 ? 'A' : 'B' }}</span>
          <label v-for="axis in ['x', 'y']" :key="axis">
            {{ axis.toUpperCase() }} %
            <el-input-number
              :model-value="point ? Math.round(point[axis] * 10000) / 100 : undefined"
              :aria-label="`端点 ${index === 0 ? 'A' : 'B'} ${axis} 百分比`"
              :min="0" :max="100" :step="1" :precision="2" :controls="false"
              @change="value => setCoordinate(index, axis, value)"
            />
          </label>
        </div>
      </details>
      <el-checkbox v-model="keepAlerts">同时保留原有检测告警</el-checkbox>
      <p class="sampling">启用后，本路模型按至少 8 帧/秒处理通行统计。</p>
      <p v-if="!binding.enabled" class="sampling">当前算法已停用。保存规则后可在已配置算法列表启用。</p>
    </el-form>
    <p v-else>关闭后停止记录新的通行。已启用的绑定恢复原检测告警，历史日报仍可查询。</p>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <template #footer>
      <el-button :disabled="saving" @click="visible = false">取消</el-button>
      <el-button type="primary" :disabled="!canSave" :loading="saving" @click="save">保存规则</el-button>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { cloudDevice } from '@/api/cloudDevice'
import { cloudError } from '@/api/cloudAi'
import { formatTime } from './presentation'
import { currentLocale } from '@/i18n'
import { detectionClassLabel } from '@/i18n/detectionClasses'

const VlsDevicePlayer = defineAsyncComponent(() => import('@/components/VlsDevicePlayer.vue'))
const RtspDevicePlayer = defineAsyncComponent(() => import('@/components/RtspDevicePlayer.vue'))

const props = defineProps({ binding: { type: Object, required: true } })
const emit = defineEmits(['saved', 'close'])
const existing = props.binding.rule.lineCrossing
const labels = Object.entries(props.binding.rule.labels || {})
const initialCategory = labels.length === 1 ? labels[0] : props.binding.rule.systemPreset
  ? labels.find(([, name]) => String(name).toLowerCase() === 'person')
  : null
const visible = ref(true)
const enabled = ref(true)
const classId = ref(existing?.classId ?? (initialCategory ? Number(initialCategory[0]) : null))
const positiveIn = ref(existing?.positiveIn ?? true)
const keepAlerts = ref(existing?.keepAlerts ?? false)
const points = ref(existing ? [{ x: existing.ax, y: existing.ay }, { x: existing.bx, y: existing.by }] : [])
const coordinates = computed(() => [points.value[0], points.value[1]])
const fileInput = ref(null)
const remoteUrl = ref('')
const localUrl = ref('')
const frameLabel = ref('')
const capturing = ref(false)
let captureTimer
let captureVersion = 0
let stopWaitingForFrame = () => {}
const canCapture = computed(() => {
  const camera = props.binding.camera
  if (!camera.deviceRowId) return false
  if (camera.protocol === 'VLSTREAM') return camera.streamId != null && camera.online === true
  return ['RTSP', 'ONVIF'].includes(camera.protocol) && camera.type === 'RTSP' && camera.streamId == null
})
const source = computed(() => localUrl.value || remoteUrl.value)
const dimensions = ref(null)
const height = computed(() => dimensions.value ? 1000 * dimensions.value.h / dimensions.value.w : 1000)
const capturedAt = ref(null)
const imageMessage = ref('')
const fetching = ref(false)
const saving = ref(false)
const error = ref('')
let active = true

const drawing = computed(() => {
  if (points.value.length !== 2) return null
  const [a, b] = points.value.map(p => ({ x: p.x * 1000, y: p.y * height.value }))
  const dx = b.x - a.x
  const dy = b.y - a.y
  const length = Math.hypot(dx, dy)
  if (!length) return null
  const sign = positiveIn.value ? 1 : -1
  const nx = -sign * dy / length
  const ny = sign * dx / length
  const span = Math.min(42, height.value * 0.1)
  const cx = (a.x + b.x) / 2
  const cy = (a.y + b.y) / 2
  const tip = [cx + nx * span, cy + ny * span]
  const wing = offset => [tip[0] - span * (0.38 * nx + offset * ny), tip[1] - span * (0.38 * ny - offset * nx)]
  const arrow = `M ${cx - nx * span} ${cy - ny * span} L ${tip} M ${wing(0.25)} L ${tip} L ${wing(-0.25)}`
  return { a, b, arrow }
})
const validLine = computed(() => {
  if (points.value.length !== 2) return false
  const [a, b] = points.value
  return Math.hypot(b.x - a.x, b.y - a.y) >= 0.05
})
const instruction = computed(() => {
  if (!points.value.length) return '在通道两边依次点击计数线的两个端点。'
  if (points.value.length === 1) return '请点击计数线的第二个端点。'
  return validLine.value ? '箭头指向进入一侧，反向通过计为离开。' : '两个端点过近，请延长计数线。'
})
const canSave = computed(() => !capturing.value && (enabled.value
  ? classId.value != null && validLine.value
  : Boolean(existing)))

onMounted(async () => {
  fetching.value = true
  try {
    const frame = await cloudDevice.calibration(props.binding.id)
    if (!active) return
    remoteUrl.value = frame?.url || ''
    capturedAt.value = frame?.detectedAt
  } catch (cause) {
    if (active) imageMessage.value = `${cloudError(cause)}。也可选择本机截图。`
  } finally {
    if (active) fetching.value = false
  }
})

function chooseImage(event) {
  const file = event.target.files[0]
  event.target.value = ''
  if (!file) return
  if (!['image/jpeg', 'image/png', 'image/webp'].includes(file.type)) {
    error.value = '请选择 JPG、PNG 或 WebP 图片'
    return
  }
  cancelCapture()
  useImage(file, '本机截图，仅用于本次标定')
}

function useImage(blob, label) {
  if (localUrl.value) URL.revokeObjectURL(localUrl.value)
  dimensions.value = null
  error.value = ''
  frameLabel.value = label
  localUrl.value = URL.createObjectURL(blob)
}

function cancelCapture() {
  captureVersion++
  clearTimeout(captureTimer)
  stopWaitingForFrame()
  stopWaitingForFrame = () => {}
  capturing.value = false
}

function startCapture() {
  cancelCapture()
  error.value = ''
  capturing.value = true
  captureTimer = setTimeout(() => {
    cancelCapture()
    error.value = '取帧超时，请核对视频源连接或选择该摄像机的本机截图'
  }, 45000)
}

function waitForFrame(event) {
  const video = event.target
  if (!capturing.value || video.tagName !== 'VIDEO') return
  stopWaitingForFrame()
  const version = captureVersion
  const read = () => {
    if (version === captureVersion && capturing.value && video.videoWidth && video.videoHeight) captureFrame(video)
  }
  if (typeof video.requestVideoFrameCallback === 'function') {
    const id = video.requestVideoFrameCallback(read)
    stopWaitingForFrame = () => video.cancelVideoFrameCallback(id)
  } else {
    video.addEventListener('timeupdate', read, { once: true })
    stopWaitingForFrame = () => video.removeEventListener('timeupdate', read)
  }
}

function captureFrame(video) {
  const frame = document.createElement('canvas')
  frame.width = video.videoWidth
  frame.height = video.videoHeight
  const version = captureVersion
  try {
    frame.getContext('2d').drawImage(video, 0, 0)
    frame.toBlob(blob => {
      if (version !== captureVersion || !active) return
      if (blob) useImage(blob, '当前视频源实时取帧')
      else error.value = '取帧失败，可选择本机截图'
    }, 'image/jpeg', 0.9)
  } catch {
    error.value = '浏览器未能读取此视频帧，可选择本机截图'
  } finally {
    clearTimeout(captureTimer)
    stopWaitingForFrame = () => {}
    capturing.value = false
  }
}

watch(enabled, value => { if (!value) cancelCapture() })
function imageLoaded(event) {
  dimensions.value = { w: event.target.naturalWidth, h: event.target.naturalHeight }
}

function imageFailed() {
  dimensions.value = null
  if (localUrl.value) {
    URL.revokeObjectURL(localUrl.value)
    localUrl.value = ''
    error.value = '本机截图读取失败，请重新选择'
  } else {
    remoteUrl.value = ''
    imageMessage.value = '最近原图暂时无法读取，可选择本机截图'
  }
}

function placePoint(event) {
  if (saving.value || points.value.length === 2) return
  const rect = event.currentTarget.getBoundingClientRect()
  const norm = (position, origin, extent) => Math.min(1, Math.max(0, (position - origin) / extent))
  points.value.push({ x: norm(event.clientX, rect.left, rect.width), y: norm(event.clientY, rect.top, rect.height) })
}

function setCoordinate(index, axis, value) {
  if (!Number.isFinite(value)) return
  while (points.value.length <= index) points.value.push({ x: 0.5, y: 0.5 })
  points.value[index][axis] = value / 100
}

async function save() {
  if (saving.value || !canSave.value) return
  saving.value = true
  error.value = ''
  try {
    const [a, b] = points.value
    const rule = enabled.value ? {
      classId: classId.value, ax: a.x, ay: a.y, bx: b.x, by: b.y,
      positiveIn: positiveIn.value, keepAlerts: keepAlerts.value
    } : null
    await cloudDevice.setLineCrossing(props.binding.id, props.binding.revision, rule)
    ElMessage.success('通行规则已保存')
    emit('saved')
    visible.value = false
  } catch (cause) {
    error.value = cloudError(cause)
  } finally {
    saving.value = false
  }
}

onBeforeUnmount(() => {
  active = false
  cancelCapture()
  if (localUrl.value) URL.revokeObjectURL(localUrl.value)
})
</script>

<style scoped>
.binding, .image-toolbar, .line-tools, .coordinate-row { display: flex; gap: 12px; align-items: center; flex-wrap: wrap; }
.binding { justify-content: space-between; padding-bottom: 14px; border-bottom: 1px solid var(--el-border-color-lighter); }
.binding strong { color: var(--el-text-color-primary); }
.binding span { margin-left: 10px; color: var(--el-text-color-secondary); }
.rule-form { margin-top: 14px; }
.rule-form .el-select { width: min(300px, 100%); }
.image-toolbar { justify-content: space-between; margin-bottom: 8px; }
.canvas-area { display: grid; place-items: center; min-height: 180px; background: #17222e; border-radius: 6px; overflow: hidden; }
.picture { position: relative; max-width: 100%; line-height: 0; }
.live { width: 100%; max-height: 38vh; overflow: auto; }
.picture img { display: block; max-width: 100%; max-height: 38vh; width: auto; height: auto; }
.picture svg { position: absolute; inset: 0; width: 100%; height: 100%; cursor: crosshair; }
.picture line, .picture path, .picture circle { vector-effect: non-scaling-stroke; }
.outline, .arrow-outline { stroke: #17222e; stroke-width: 5px; }
.gate { stroke: #fff; stroke-width: 2px; }
.arrow, .arrow-outline { fill: none; stroke-linecap: round; stroke-linejoin: round; }
.arrow { stroke: #4de7b2; stroke-width: 3px; }
.point { fill: #fff; stroke: #17222e; stroke-width: 2px; }
.empty-picture { color: #d9e3ee; padding: 24px; text-align: center; }
.source-note, .sampling { margin: 6px 0; color: var(--el-text-color-secondary); font-size: 13px; }
.line-tools { margin: 12px 0; }
.line-tools span { flex: 1 1 240px; }
.line-tools .el-button { margin: 0; }
.coordinates summary { width: fit-content; cursor: pointer; color: var(--el-text-color-secondary); }
.coordinates { margin-bottom: 12px; }
.coordinate-row { margin-top: 8px; }
.coordinate-row .el-input-number { width: 85px; margin-left: 4px; }
</style>
