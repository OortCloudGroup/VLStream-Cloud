<template>
  <el-dialog v-model="visible" :title="$tp('通行规则')" class="passage-editor" append-to-body
             width="min(96vw, 1580px)" align-center :show-close="!saving"
             :close-on-press-escape="!saving" :close-on-click-modal="false"
             @close="cancelCapture" @closed="$emit('close')">
    <template #header="{ titleId, titleClass }">
      <div class="heading">
        <strong :id="titleId" :class="titleClass">{{ $tp('通行规则') }}</strong>
        <span data-i18n-ignore><el-icon><VideoCamera /></el-icon>{{ binding.camera.name }}</span>
        <small data-i18n-ignore>{{ binding.rule.name }}</small>
      </div>
    </template>
    <section class="workspace" :inert="saving || !enabled ? '' : null" :class="{ disabled: !enabled }">
      <div class="studio">
        <div class="tools">
          <el-button :icon="Plus" :type="isZone && !selected.closed ? 'primary' : 'default'" plain
                     :disabled="zones.length >= 8" @click="createShape('zone')">{{ $tp('画区域') }}</el-button>
          <el-button :icon="EditPen" :type="selected?.id === 'line' ? 'primary' : 'default'" plain
                     @click="createShape('line')">{{ $tp('画线') }}</el-button>
          <span class="separator" />
          <el-button text :icon="RefreshLeft" :disabled="!history.length" :title="$tp('撤销上一步')"
                     :aria-label="$tp('撤销上一步')" @click="undo" />
          <el-button text :icon="Delete" :disabled="!selected?.points.length" @click="redraw">{{ $tp('重画') }}</el-button>
          <div v-if="source || existing || capturing" class="sources">
            <el-button v-if="canCapture" text :icon="Camera" @click="capturing ? cancelCapture() : startCapture()">
              {{ $tp(capturing ? '取消取帧' : '实时取帧') }}
            </el-button>
            <el-button text :icon="Picture" @click="fileInput.click()">{{ $tp('本机截图') }}</el-button>
          </div>
          <input ref="fileInput" type="file" accept="image/jpeg,image/png,image/webp" hidden @change="chooseImage" />
        </div>
        <div class="stage" v-loading="fetching && !capturing && !source">
          <div v-if="capturing" class="live" @playing.capture="waitForFrame">
            <VlsDevicePlayer v-if="binding.camera.protocol === 'VLSTREAM'"
              :device="{ id: binding.camera.deviceRowId, online: binding.camera.online === true }"
              :stream-id="binding.camera.streamId" />
            <RtspDevicePlayer v-else :device-id="binding.camera.deviceRowId" :protocol="binding.camera.protocol" />
          </div>
          <div v-else-if="source || existing" class="picture" :style="{ '--ratio': aspect }">
            <img v-if="source" :key="source" :src="source" :alt="$tp('摄像机标定画面')" draggable="false" @load="imageLoaded" @error="imageFailed" />
            <PassageOverlay v-if="dimensions || !source" :shapes="shapes" :selected="selected" :colors="colors" :aspect="aspect"
                            @select="select" @add="place" @move="movePoint" @checkpoint="checkpoint" @finish="finish" />
          </div>
          <div v-else-if="!fetching" class="empty">
            <el-icon :size="40"><VideoCamera /></el-icon>
            <strong>{{ $tp('选择标定画面') }}</strong>
            <span>{{ imageMessage || $tp('使用摄像机原图绘制计数线和检测区域') }}</span>
            <div>
              <el-button v-if="canCapture" type="primary" :icon="Camera" @click="startCapture">{{ $tp('实时取帧') }}</el-button>
              <el-button :type="canCapture ? 'default' : 'primary'" :icon="Picture" @click="fileInput.click()">{{ $tp('本机截图') }}</el-button>
            </div>
          </div>
        </div>
        <div class="status" aria-live="polite">
          <el-icon><InfoFilled /></el-icon>
          <span :class="{ warning: !!error || !!geometryError }">{{ error || geometryError || instruction }}</span>
          <el-button v-if="isZone && !selected.closed && selected.points.length >= 3" size="small" type="primary"
                     :disabled="!!geometryError" @click="finish">{{ $tp('完成区域') }}</el-button>
          <small v-else-if="source && !capturing">{{ localUrl ? frameLabel : $tp('最近原图') + (capturedAt ? ' · ' + formatTime(capturedAt, currentLocale) : '') }}</small>
        </div>
      </div>
      <aside class="inspector">
        <div class="list-title"><b>{{ $tp('规则列表') }}</b><small>{{ $tp('区域') }} {{ zones.length }} / 8</small></div>
        <div ref="ruleList" class="rules">
          <div v-for="shape in shapes" :key="shape.id" class="rule" :class="{ selected: shape === selected }">
            <button type="button" :aria-pressed="shape === selected" @click="select(shape)">
              <i :class="{ line: shape.id === 'line' }" :style="{ backgroundColor: colors[shape.id] }" />
              <span data-i18n-ignore :title="shapeName(shape)">{{ shapeName(shape) }}</span>
              <small>{{ detectionClassLabel(binding.rule.labels[shape.classId], currentLocale) }}</small>
            </button>
            <el-button text :icon="Delete" :aria-label="$tp('删除') + ' ' + shapeName(shape)" @click="remove(shape)" />
          </div>
          <p v-if="!shapes.length">{{ $tp('点击画线或画区域添加规则') }}</p>
        </div>
        <el-form v-if="selected" label-position="top" class="settings" @submit.prevent>
          <el-form-item v-if="isZone" :label="$tp('区域名称')">
            <el-input v-model="selected.name" maxlength="32" />
          </el-form-item>
          <el-form-item v-if="isZone && binding.campusRules?.length" :label="$tp('告警规则')">
            <el-select :model-value="selected.campus || ''" :placeholder="$tp('普通入区')" filterable @change="selectCampus">
              <el-option value="" :label="$tp('普通入区')" />
              <el-option-group :label="$tp('智慧校园')">
                <el-option v-for="item in binding.campusRules" :key="item.code" :value="item.code" :label="$tp(item.name)" />
              </el-option-group>
            </el-select>
          </el-form-item>
          <el-form-item :label="$tp('统计对象')">
            <el-select v-model="selected.classId" filterable :placeholder="$tp('请选择统计对象')">
              <el-option v-for="[key, label] in availableLabels" :key="key" :value="Number(key)" :label="detectionClassLabel(label, currentLocale)" />
            </el-select>
          </el-form-item>
          <template v-if="isZone">
            <el-form-item v-if="selected.campus === 'CROWD'" :label="$tp('最少人数')">
              <el-input-number v-model="selected.minPeople" :min="2" :max="300" :precision="0" controls-position="right" />
            </el-form-item>
            <el-form-item v-if="selected.campus === 'HOURS'" :label="$tp('禁入时段（北京时间，可跨夜）')">
              <div class="pair">
                <el-input v-model="selected.startTime" type="time" :aria-label="$tp('开始时间')" />
                <el-input v-model="selected.endTime" type="time" :aria-label="$tp('结束时间')" />
              </div>
            </el-form-item>
            <div class="pair">
              <el-form-item :label="$tp('确认帧数')">
                <el-input-number v-model="selected.inertia" :min="1" :max="10" :precision="0" controls-position="right" />
              </el-form-item>
              <el-form-item :label="$tp(selected.campus ? '持续时间（秒）' : '停留时间（秒）')">
                <el-input-number v-model="selected.loiteringTime" :min="campusRule && campusRule.mode !== 'entry' ? 1 : 0" :max="600" :precision="0" controls-position="right" />
              </el-form-item>
            </div>
            <p v-if="campusRule">{{ $tp(campusRule.event) }} · {{ $tp(campusHints[campusRule.mode] || '连续帧数和停留时间均达标才计入。') }}</p>
            <p v-else>{{ $tp('连续帧数和停留时间均达标才计入。') }}</p>
            <label class="toggle">{{ $tp(selected.campus ? '区域告警' : '入区告警') }}<el-switch v-model="selected.alerts" :aria-label="$tp(selected.campus ? '区域告警' : '入区告警')" /></label>
          </template>
          <template v-else>
            <el-button :icon="Switch" :disabled="!selected.closed" @click="selected.positiveIn = !selected.positiveIn">{{ $tp('翻转方向') }}</el-button>
            <p>{{ $tp('箭头指向进入一侧，反向通过计为离开。') }}</p>
            <details v-if="dimensions || existing">
              <summary>{{ $tp('按坐标设置端点') }}</summary>
              <div v-for="(point, index) in [selected.points[0], selected.points[1]]" :key="index" class="coordinate-row">
                <b>{{ index ? 'B' : 'A' }}</b>
                <label v-for="axis in ['x', 'y']" :key="axis">{{ axis.toUpperCase() }} %
                  <el-input-number :model-value="point ? point[axis] * 100 : undefined" :min="0" :max="100"
                                   :step="1" :precision="2" :controls="false" @change="value => setCoordinate(index, axis, value)" />
                </label>
              </div>
            </details>
          </template>
        </el-form>
        <div class="general">
          <label class="toggle">{{ $tp('保留全画面告警') }}<el-switch v-model="keepAlerts" :aria-label="$tp('保留全画面告警')" /></label>
          <p>{{ $tp(campusRule ? '仅需校园区域告警时，请关闭全画面告警。' : '开启后，区域外也按原检测规则告警。') }}</p>
        </div>
      </aside>
    </section>
    <template #footer>
      <div class="actions">
        <el-switch v-model="enabled" :aria-label="$tp('启用统计')" :disabled="saving" />
        <span>{{ $tp('启用统计') }}</span>
        <small v-if="!enabled">{{ $tp('保存后移除通行规则，恢复原检测告警，历史日报仍可查询。') }}</small>
        <small v-else-if="validation && (selected?.closed || selected?.points.length || shapes.length > 1)">{{ validation }}</small>
        <small v-else-if="!binding.enabled">{{ $tp('算法已停用，启用后开始统计。') }}</small>
        <small v-else>{{ $tp('启用后每秒至少采样 8 帧') }}</small>
        <el-button :disabled="saving" @click="visible = false">{{ $tp('取消') }}</el-button>
        <el-button type="primary" :disabled="!canSave" :loading="saving" @click="save">{{ $tp('保存规则') }}</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed, defineAsyncComponent, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { cloudDevice } from '@/api/cloudDevice'
import { cloudError } from '@/api/cloudAi'
import { formatTime } from './presentation'
import { currentLocale, translatePhrase as t, translateUiMessage } from '@/i18n'
import { detectionClassLabel } from '@/i18n/detectionClasses'

import { Camera, Delete, EditPen, InfoFilled, Picture, Plus, RefreshLeft, Switch, VideoCamera } from '@element-plus/icons-vue'
import PassageOverlay from './PassageOverlay.vue'
import { applyCampusRule, polygonError, readShapes, serializeShapes, shapeError } from './passageRules.mjs'

const VlsDevicePlayer = defineAsyncComponent(() => import('@/components/VlsDevicePlayer.vue'))
const RtspDevicePlayer = defineAsyncComponent(() => import('@/components/RtspDevicePlayer.vue'))

const props = defineProps({ binding: { type: Object, required: true } })
const emit = defineEmits(['saved', 'close'])
const existing = props.binding.rule.lineCrossing
const labels = Object.entries(props.binding.rule.labels || {})
const defaultClass = labels.find(([, name]) => String(name).toLowerCase() === 'person') || labels[0]
const visible = ref(true)
const enabled = ref(true)
const keepAlerts = ref(existing?.keepAlerts ?? false)
const shapes = ref(readShapes(existing))
if (!existing) shapes.value.push({ id: 'line', classId: Number(defaultClass?.[0] ?? 0), points: [], positiveIn: true, closed: false })
const selection = ref(shapes.value[0]?.id)
const ruleList = ref(null)
watch(selection, () => {
  ruleList.value?.querySelector('.rule.selected')?.scrollIntoView({ block: 'nearest' })
}, { flush: 'post' })
const selected = computed(() => shapes.value.find(item => item.id === selection.value))
const isZone = computed(() => !!selected.value && selected.value.id !== 'line')
const campusRule = computed(() => props.binding.campusRules?.find(item => item.code === selected.value?.campus))
const availableLabels = computed(() => labels.filter(([key]) => !campusRule.value || campusRule.value.classIds.includes(Number(key))))
const campusHints = {
  crowd: '区域内人数持续达到阈值后告警。',
  absence: '仅累计连续收到画面且区域内无人的时间。',
  stationary: '同一目标在区域内持续静止后告警。',
  track: '标框图显示单镜头内最近的车辆轨迹。',
  climb: '检测区域内向上移动的人体，需回看核实攀爬行为。',
  change: '用连接后的首个无遮挡画面作参照，持续变化需人工核实。',
  hours: '只在指定时段内检测人员停留。'
}
function selectCampus(code) {
  checkpoint()
  applyCampusRule(selected.value, props.binding.campusRules.find(item => item.code === code))
}
const zones = computed(() => shapes.value.filter(item => item.id !== 'line'))
const palette = ['#20d6a3', '#459fff', '#ff7474', '#c492ff', '#ff994f', '#28d2ed', '#f186bf', '#bbdd39']
const colors = computed(() => {
  const result = { line: '#ffcf53' }
  zones.value.forEach((zone, index) => { result[zone.id] = palette[index] })
  return result
})
const history = ref([])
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
const aspect = computed(() => dimensions.value ? dimensions.value.w / dimensions.value.h : 16 / 9)
const capturedAt = ref(null)
const imageMessage = ref('')
const fetching = ref(true)
const saving = ref(false)
const error = ref('')
let active = true


function shapeName(shape) {
  return shape.id === 'line' ? t('计数线') : shape.name || t('区域')
}

function checkpoint() {
  history.value.push(JSON.stringify({ shapes: shapes.value, selection: selection.value }))
  if (history.value.length > 60) history.value.shift()
  error.value = ''
}

function undo() {
  if (!history.value.length) return
  const snapshot = JSON.parse(history.value.pop())
  shapes.value = snapshot.shapes
  selection.value = snapshot.selection
  error.value = ''
}

function select(shape) {
  selection.value = shape.id
  error.value = ''
}

function zoneId() {
  if (crypto.randomUUID) return crypto.randomUUID()
  // HTTP camera consoles on a LAN can lack the secure-context randomUUID API.
  const bytes = crypto.getRandomValues(new Uint8Array(16))
  bytes[6] = (bytes[6] & 15) | 64
  bytes[8] = (bytes[8] & 63) | 128
  return Array.from(bytes, (b, i) => ([4, 6, 8, 10].includes(i) ? '-' : '') + b.toString(16).padStart(2, '0')).join('')
}

function createShape(type) {
  const current = selected.value
  const line = shapes.value.find(item => item.id === 'line')
  if (type === 'line' && line) return select(line)
  if (type === 'zone' && zones.value.length >= 8) return
  if (current && !current.closed && current.points.length) {
    if (!isZone.value || current.points.length < 3 || geometryError.value) {
      error.value = t('请先完成或删除当前规则')
      return
    }
    finish()
  }
  checkpoint()
  if (current && !current.points.length) shapes.value.splice(shapes.value.indexOf(current), 1)
  const classId = current?.classId ?? Number(defaultClass?.[0] ?? 0)
  const shape = { id: 'line', points: [], closed: false, classId }
  if (type === 'line') {
    shape.positiveIn = true
  } else {
    let index = 1
    const prefix = t('区域') + ' '
    while (zones.value.some(zone => zone.name === prefix + index)) index++
    Object.assign(shape, { id: zoneId(), name: prefix + index, inertia: 3, loiteringTime: 0, alerts: true })
  }
  shapes.value.push(shape)
  select(shape)
}

function remove(shape) {
  checkpoint()
  shapes.value.splice(shapes.value.indexOf(shape), 1)
  if (selection.value === shape.id) selection.value = shapes.value.at(-1)?.id
}

function redraw() {
  checkpoint()
  selected.value.points = []
  selected.value.closed = false
}

function place(point) {
  if (!selected.value || selected.value.closed || (!dimensions.value && !existing)) return
  if (selected.value.points.length >= 32) {
    error.value = t('每个区域最多 32 个顶点')
    return
  }
  checkpoint()
  selected.value.points.push(point)
  if (!isZone.value && selected.value.points.length === 2) selected.value.closed = true
}

function movePoint(index, point) {
  selected.value.points[index] = point
}

function finish() {
  if (!isZone.value || polygonError(selected.value.points)) return
  checkpoint()
  selected.value.closed = true
}

function setCoordinate(index, axis, value) {
  if (!Number.isFinite(value)) return
  checkpoint()
  const points = selected.value.points
  while (points.length <= index) points.push({ x: 0.5, y: 0.5 })
  points[index][axis] = value / 100
  selected.value.closed = points.length === 2
}

const geometryError = computed(() => {
  if (isZone.value && selected.value.points.length >= 3) return t(polygonError(selected.value.points))
  return ''
})
const instruction = computed(() => {
  if (capturing.value || (fetching.value && !source.value)) return t('正在获取摄像机画面…')
  if (!source.value && existing) return imageMessage.value || t('仅显示规则轮廓，请取帧或选择截图进行标定')
  if (!source.value) return t('本机截图仅用于本次标定')
  if (!selected.value) return t('点击画线或画区域添加规则')
  if (selected.value.closed) return t('拖动顶点调整位置')
  if (isZone.value) return t('依次点击画面，点击首点闭合区域')
  return t(selected.value.points.length ? '点击第二个端点完成画线' : '在通道两侧各点一次，画出计数线')
})
const validation = computed(() => {
  if (!shapes.value.length) return t('点击画线或画区域添加规则')
  for (const shape of shapes.value) {
    const reason = shapeError(shape, shapes.value)
    if (reason) return shapeName(shape) + ' · ' + t(reason)
  }
  return ''
})
const canSave = computed(() => !capturing.value && (enabled.value ? !validation.value : !!existing))

function tryAutoCapture() {
  // A manual capture, file selection or cancellation takes precedence over late image responses.
  if (active && visible.value && enabled.value && !saving.value && !source.value && !captureVersion && canCapture.value) {
    startCapture()
  }
}

onMounted(async () => {
  try {
    const frame = await cloudDevice.calibration(props.binding.id)
    if (!active || !visible.value) return
    remoteUrl.value = frame?.url || ''
    capturedAt.value = frame?.detectedAt
  } catch (cause) {
    if (active) imageMessage.value = t('{message}。也可选择本机截图。', { message: translateUiMessage(cloudError(cause)) })
  } finally {
    if (active) {
      fetching.value = false
      tryAutoCapture()
    }
  }
})

function chooseImage(event) {
  const file = event.target.files[0]
  event.target.value = ''
  if (!file) return
  if (!['image/jpeg', 'image/png', 'image/webp'].includes(file.type)) {
    error.value = t('请选择 JPG、PNG 或 WebP 图片')
    return
  }
  cancelCapture()
  useImage(file, '本机截图')
}

function useImage(blob, label) {
  if (localUrl.value) URL.revokeObjectURL(localUrl.value)
  dimensions.value = null
  error.value = ''
  frameLabel.value = t(label)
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
    error.value = t('取帧超时，请核对视频源连接或选择该摄像机的本机截图')
  }, 30000)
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
      cancelCapture()
      if (blob) useImage(blob, '当前视频源实时取帧')
      else error.value = t('取帧失败，可选择本机截图')
    }, 'image/jpeg', 0.9)
  } catch {
    cancelCapture()
    error.value = t('浏览器未能读取此视频帧，可选择本机截图')
  }
}

watch(enabled, value => { if (!value) cancelCapture() })
function imageLoaded(event) {
  dimensions.value = { w: event.target.naturalWidth, h: event.target.naturalHeight }
}

function imageFailed(event) {
  if (event.target.getAttribute('src') !== source.value) return
  dimensions.value = null
  if (localUrl.value) {
    URL.revokeObjectURL(localUrl.value)
    localUrl.value = ''
    error.value = t('本机截图读取失败，请重新选择')
  } else {
    remoteUrl.value = ''
    imageMessage.value = t('最近原图暂时无法读取，可选择本机截图')
    tryAutoCapture()
  }
}

async function save() {
  if (saving.value || !canSave.value) return
  saving.value = true
  error.value = ''
  try {
    const rule = enabled.value ? serializeShapes(shapes.value, keepAlerts.value) : null
    await cloudDevice.setLineCrossing(props.binding.id, props.binding.revision, rule)
    ElMessage.success(t('通行规则已保存'))
    emit('saved')
    visible.value = false
  } catch (cause) {
    error.value = cloudError(cause)
    if (!enabled.value) ElMessage.error(error.value)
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

<style>
body:has(.passage-editor) > .assistant-capsule { visibility: hidden; }
.el-dialog.passage-editor { padding: 0; border-radius: 14px; color: var(--el-text-color-primary); }
.passage-editor > .el-dialog__header { padding: 0 58px 0 22px !important; min-height: 54px; border-bottom: 1px solid var(--el-border-color-lighter) !important; }
.passage-editor > .el-dialog__body { padding: 0; }
.passage-editor > .el-dialog__footer { padding: 12px 20px; border-top: 1px solid var(--el-border-color-lighter); }
</style>

<style scoped>
.heading, .heading span, .tools, .sources, .status, .actions, .rule, .rule button, .toggle, .list-title, .coordinate-row {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}
.heading { flex: 1; gap: 14px; }
.heading strong { flex: none; font-weight: 600; font-size: 17px; }
.heading span { border-left: 1px solid var(--el-border-color); padding-left: 14px; color: var(--el-text-color-regular); gap: 7px; }
.heading span, .heading small, .rule span, .rule small, .status small { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
small, p, .status { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.55; }
.workspace { display: grid; grid-template-columns: minmax(0, 1fr) clamp(290px, 22vw, 338px); height: min(65vw, 100dvh - 152px, 810px); }
.workspace.disabled { opacity: 0.48; }
.studio { display: grid; grid-template-rows: auto minmax(0, 1fr) auto; padding: 0 18px; background: var(--el-fill-color-lighter); min-width: 0; }
.tools { min-height: 54px; gap: 6px; flex-wrap: wrap; padding: 8px 0; }
.tools .el-button, .actions .el-button, .rule .el-button { margin: 0; }
.tools .el-button { padding: 7px 11px; }
.sources { margin-left: auto; gap: 0; }
.separator { width: 1px; height: 17px; background: var(--el-border-color); margin: 0 4px; }
.stage { display: grid; place-items: center; border-radius: 9px; background: #101b29; overflow: hidden; container-type: size; }
.picture { position: relative; width: min(100cqw, 100cqh * var(--ratio)); aspect-ratio: var(--ratio); }
.picture img, .live { display: block; width: 100%; height: 100%; }
.live { overflow: hidden; display: grid; align-items: center; }
.live :deep(video) { object-fit: contain; width: 100%; max-height: 100cqh; }
.empty { display: grid; justify-items: center; gap: 12px; padding: 16px; color: #adbed3; font-size: 13px; text-align: center; }
.empty strong { color: #eff6ff; font-size: 17px; font-weight: 500; }
.empty > div { margin-top: 8px; }
.status { min-height: 42px; gap: 7px; padding: 5px 0; color: var(--el-text-color-regular); }
.status small { margin-left: auto; min-width: 0; }
.status .el-icon { color: var(--el-color-primary); }
.warning { color: var(--el-color-danger); }
.inspector { min-height: 0; display: flex; flex-direction: column; padding: 0 18px 12px; overflow-y: auto; border-left: 1px solid var(--el-border-color-lighter); }
.inspector > * { flex: none; }
.list-title, .toggle { justify-content: space-between; }
.list-title { min-height: 54px; font-size: 15px; }
.rules { max-height: 156px; overflow: auto; }
.rule { border-radius: 7px; padding: 0 4px 0 10px; height: 38px; gap: 2px; }
.rule:hover { background: var(--el-fill-color-light); }
.rule.selected { background: var(--el-color-primary-light-9); color: var(--el-color-primary); }
.rule button:first-child { flex: 1; height: 100%; font: inherit; text-align: left; background: transparent; border: 0; padding: 0; color: inherit; cursor: pointer; }
.rule i { width: 11px; height: 11px; border-radius: 3px; flex: none; }
.rule .line { transform: rotate(-42deg); height: 3px; }
.rule span { flex: 1; }
.rule small { max-width: 40%; }
.rule .el-button { padding: 7px; color: var(--el-text-color-secondary); }
.settings, .general { border-top: 1px solid var(--el-border-color-lighter); margin-top: 15px; padding-top: 14px; }
.settings { padding-bottom: 14px; }
.settings .el-form-item { margin-bottom: 13px; }
.settings :deep(.el-form-item__label) { margin: 0 0 6px; line-height: 20px; font-size: 13px; }
.settings .el-select, .settings .el-input-number { width: 100%; }
.pair { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px; align-items: end; }
.inspector p { margin: 4px 0; font-size: 12px; }
.toggle { margin-top: 8px; color: var(--el-text-color-primary); font-size: 14px; }
.general { margin-top: auto; padding: 5px 0 2px; }
details { margin-top: 14px; }
summary { cursor: pointer; font-size: 13px; }
.coordinate-row { margin-top: 10px; font-size: 12px; }
.coordinate-row .el-input-number { width: 72px; }
.actions { gap: 10px; text-align: left; }
.actions small { flex: 1; }
.actions .el-button:first-of-type { margin-left: auto; }
.actions .el-button--primary.is-disabled { opacity: 0.5; }
.actions > span { flex: none; }
@media (max-width: 1000px) {
  .workspace { height: calc(100dvh - 148px); grid-template-columns: minmax(0, 1fr) 266px; }
  .studio { padding: 0 10px; }
  .sources { margin-left: 0; }
}
@media (max-width: 760px) {
  .workspace { display: block; overflow: auto; }
  .stage { height: min(54vw, 47vh); min-height: 202px; }
  .inspector { overflow: visible; border: none; }
  .actions, .status { flex-wrap: wrap; }
  .heading small, .status small { display: none; }
  .actions small { font-size: 11px; }
}
</style>
