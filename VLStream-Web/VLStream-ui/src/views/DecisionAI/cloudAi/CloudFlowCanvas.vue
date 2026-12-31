<template>
  <section class="canvas-pane">
    <div class="canvas-topbar">
      <div class="canvas-meta-group">
        <span class="meta-pill tabular">
          <template v-if="isDeviceMode">
            {{ $tp('设备端 + {count} 步云端复核', { count: steps.length }) }}
          </template>
          <template v-else>
            {{ $tp('{count} 个步骤', { count: steps.length }) }}
          </template>
          <i class="meta-sep" aria-hidden="true" />
          {{ $tp('{count} 处告警', { count: totalAlertCount }) }}
          <template v-if="distinctSmallCount >= MAX_SMALL_WEIGHTS">
            <i class="meta-sep" aria-hidden="true" />
            <span :class="{ 'is-warn': distinctSmallCount > MAX_SMALL_WEIGHTS }">
              {{ $tp('小模型 {used}/{max}', { used: distinctSmallCount, max: MAX_SMALL_WEIGHTS }) }}
            </span>
          </template>
        </span>

        <span v-if="isDeviceMode && selectedKey === 'device'" class="locked-pill">
          <el-icon><Lock /></el-icon>
          <span>{{ $tp('设备端第一步已锁定') }}</span>
        </span>

        <div v-else-if="selectedStepIndex >= 0" class="step-quick-actions" role="group" :aria-label="$tp('节点顺序操作')">
          <el-button
            size="small"
            text
            :icon="ArrowLeft"
            :disabled="disabled || selectedStepIndex <= 0 || (selectedStepIndex === 1 && hasPassage(steps[0]))"
            :title="$tp('前移一步')"
            @click="emit('move', { fromIndex: selectedStepIndex, toIndex: selectedStepIndex - 1 })"
          >
            {{ $tp('前移') }}
          </el-button>
          <el-button
            size="small"
            text
            :icon="ArrowRight"
            :disabled="disabled || hasPassage(steps[selectedStepIndex]) || selectedStepIndex >= steps.length - 1"
            :title="$tp('后移一步')"
            @click="emit('move', { fromIndex: selectedStepIndex, toIndex: selectedStepIndex + 1 })"
          >
            {{ $tp('后移') }}
          </el-button>
          <el-button
            size="small"
            text
            type="danger"
            :icon="Delete"
            :disabled="disabled"
            :title="$tp('删除此节点')"
            @click="emit('remove', selectedStepIndex)"
          >
            {{ $tp('删除') }}
          </el-button>
        </div>
      </div>

      <div class="zoom-toolbar" role="group" :aria-label="$tp('画布缩放')">
        <button
          type="button"
          class="zoom-btn"
          :disabled="zoom <= 60"
          :title="$tp('缩小')"
          :aria-label="$tp('缩小')"
          @click="setZoom(zoom - 10)"
        >
          <el-icon><ZoomOut /></el-icon>
        </button>
        <span class="zoom-val tabular">{{ zoom }}%</span>
        <button
          type="button"
          class="zoom-btn"
          :disabled="zoom >= 150"
          :title="$tp('放大')"
          :aria-label="$tp('放大')"
          @click="setZoom(zoom + 10)"
        >
          <el-icon><ZoomIn /></el-icon>
        </button>
        <span class="zoom-sep" aria-hidden="true" />
        <button type="button" class="zoom-btn zoom-text-btn" :title="$tp('适应画布')" @click="fitToViewport">
          {{ $tp('适应') }}
        </button>
        <button
          type="button"
          class="zoom-btn"
          :title="$tp('重置缩放')"
          :aria-label="$tp('重置缩放')"
          @click="setZoom(100)"
        >
          <el-icon><RefreshLeft /></el-icon>
        </button>
      </div>
    </div>

    <div
      ref="viewportRef"
      class="canvas-viewport"
      :class="{ 'is-panning': panning }"
      @mousedown="onViewportMouseDown"
      @scroll="closeInsertMenu"
    >
      <div class="canvas-stage-spacer" :class="{ 'is-measured': trackSize.width > 0 }" :style="spacerStyle">
        <div ref="trackRef" class="flow-track" :style="trackStyle" role="list" :aria-label="$tp('算法处理流程')">
          <!-- Fixed First Card: Locked Device Model (Device Mode) OR Camera Source (Cloud Mode) -->
          <div
            v-if="isDeviceMode"
            class="flow-node is-device-locked"
            :class="{ 'is-selected': selectedKey === 'device' }"
            role="listitem"
            data-node-key="device"
            data-type="device"
            draggable="false"
            tabindex="0"
            @click="selectNode('device')"
            @keydown.enter.prevent="selectNode('device')"
          >
            <div class="node-head">
              <div class="node-role-group">
                <span class="node-role-icon"><el-icon><Lock /></el-icon></span>
                <span class="node-role-label">{{ $tp('设备端') }}</span>
              </div>
              <span class="node-step-num tabular">01</span>
            </div>
            <div class="node-body">
              <div class="node-title" data-i18n-ignore :title="deviceModelTitle">{{ deviceModelTitle }}</div>
              <div class="node-sub">{{ $tp(dispatch ? '待下发小模型 · 已锁定' : '已部署小模型 · 已锁定') }}</div>
              <div class="node-foot">
                <span v-if="deviceAlert" class="node-chip is-alert">
                  <el-icon><Bell /></el-icon>
                  {{ $tp('告警') }}
                </span>
                <span v-else class="node-chip is-muted">{{ $tp('不告警') }}</span>
                <span class="node-chip is-accent">{{ $tp('设备执行') }}</span>
              </div>
            </div>
          </div>

          <div
            v-else
            class="flow-node is-endpoint"
            :class="{
              'is-selected': selectedKey === 'source',
              'is-invalid': sourceHasError
            }"
            role="listitem"
            data-node-key="source"
            data-type="source"
            tabindex="0"
            @click="selectNode('source')"
            @keydown.enter.prevent="selectNode('source')"
          >
            <div class="node-head">
              <div class="node-role-group">
                <span class="node-role-icon"><el-icon><VideoCamera /></el-icon></span>
                <span class="node-role-label">{{ $tp('摄像机源') }}</span>
              </div>
              <span class="node-step-num">{{ $tp('起点') }}</span>
            </div>
            <div class="node-body">
              <div class="node-title" data-i18n-ignore :title="sourceTitle">{{ sourceTitle }}</div>
              <div class="node-sub" data-i18n-ignore :title="sourceSub">{{ sourceSub }}</div>
              <div class="node-foot">
                <span v-if="sourceHasError" class="node-chip is-error">{{ $tp('待配置') }}</span>
                <span v-else class="node-chip" :title="sourceChip">{{ sourceChip }}</span>
              </div>
            </div>
          </div>

          <!-- Connector 0 (After Device Step 01 in Device mode, or after Camera Source in Cloud mode) -->
          <div
            class="flow-connector"
            :class="{
              'is-edge': !(isDeviceMode && steps.length > 0),
              'is-empty': !steps.length,
              'is-between': isDeviceMode && steps.length > 0,
              'is-popover-open': openSlot === 0,
              'is-drop-active': isDropSlotActive(0),
              'is-drop-target': dropSlot === 0
            }"
            @dragover="onConnectorDragOver($event, 0)"
            @dragleave="onConnectorDragLeave(0)"
            @drop="onConnectorDrop($event, 0)"
          >
            <span class="drop-slot-bar" aria-hidden="true" />
            <button
              v-if="isDeviceMode && steps.length > 0"
              type="button"
              class="when-pill"
              :class="isStepHitWhen(steps[0]) ? 'is-hit' : 'is-always'"
              :disabled="disabled"
              :title="$tp(isStepHitWhen(steps[0])
                ? '命中后继续：仅设备端命中时进入云端复核（点击切换为始终继续）'
                : '始终继续：收到设备上报后始终进入云端复核（点击切换为命中后继续）')"
              @click.stop="emit('toggle-when', 0)"
            >
              {{ $tp(isStepHitWhen(steps[0]) ? '命中' : '始终') }}
            </button>
            <button
              v-if="!hasPassage(steps[0])"
              type="button"
              class="add-circle-btn"
              :disabled="disabled || steps.length >= maxStepCount"
              :title="steps.length >= maxStepCount
                ? $tp('最多支持 {max} 个节点', { max: maxStepCount })
                : $tp(isDeviceMode ? '添加云端复核节点' : '插入推理节点')"
              :aria-label="$tp(isDeviceMode ? '在设备端步骤后插入云端复核节点' : '在起点后插入节点')"
              @click.stop="toggleInsertMenu($event, 0)"
            >
              <el-icon><Plus /></el-icon>
              <span v-if="!steps.length">{{ $tp(isDeviceMode ? '添加云端复核' : '添加检测节点') }}</span>
            </button>
          </div>

          <!-- Dynamic Step Nodes & Connectors -->
          <template v-for="(step, idx) in steps" :key="step._key">
            <div
              class="flow-node"
              :class="{
                'is-selected': selectedKey === step._key,
                'is-dragging': dragIndex === idx,
                'is-invalid': Boolean(stepErrors[step._key]?.length)
              }"
              role="listitem"
              :data-node-key="step._key"
              :data-type="STEP_KIND_META[step.kind]?.tone || 'small'"
              :draggable="!disabled && !hasPassage(step)"
              tabindex="0"
              @click="selectNode(step._key)"
              @keydown.enter.prevent="selectNode(step._key)"
              @dragstart="onNodeDragStart($event, idx)"
              @dragend="onNodeDragEnd"
            >
              <button
                type="button"
                class="node-del-btn"
                :disabled="disabled"
                :title="$tp('删除节点')"
                :aria-label="$tp('删除步骤 {num}', { num: stepDisplayNum(idx) })"
                @click.stop="emit('remove', idx)"
              >
                <el-icon><Close /></el-icon>
              </button>

              <div class="node-head">
                <div class="node-role-group">
                  <span v-if="!hasPassage(step)" class="node-drag-grip" :title="$tp('拖动调整顺序')" aria-hidden="true">
                    <el-icon><Rank /></el-icon>
                  </span>
                  <span class="node-role-icon">
                    <el-icon><component :is="kindIcon(step.kind)" /></el-icon>
                  </span>
                  <span class="node-role-label">{{ $tp(STEP_KIND_META[step.kind]?.shortLabel || step.kind) }}</span>
                </div>
                <span class="node-step-num tabular">{{ stepDisplayNum(idx) }}</span>
              </div>

              <div class="node-body">
                <div v-if="isDeviceMode || stepCardMeta(step).smallTypeMeta" class="node-scope-row">
                  <span v-if="isDeviceMode" class="scope-badge">{{ $tp('云端复核') }}</span>
                  <span
                    v-if="stepCardMeta(step).smallTypeMeta"
                    class="type-badge"
                    :class="'is-' + stepCardMeta(step).smallTypeMeta.tone"
                  >
                    {{ $tp(stepCardMeta(step).smallTypeMeta.label) }}
                  </span>
                </div>
                <div
                  class="node-title"
                  :class="{ 'is-placeholder': !stepCardMeta(step).title.configured }"
                  data-i18n-ignore
                  :title="stepCardMeta(step).title.text"
                >
                  {{ stepCardMeta(step).title.text }}
                </div>
                <div
                  class="node-sub"
                  :class="{ 'is-placeholder': stepCardMeta(step).sub.placeholder }"
                  data-i18n-ignore
                  :title="stepCardMeta(step).sub.title"
                >
                  {{ stepCardMeta(step).sub.text }}
                </div>
                <div class="node-foot">
                  <span v-if="stepErrors[step._key]?.length" class="node-chip is-error" :title="stepErrors[step._key][0]">
                    {{ $tp('待完善') }}
                  </span>
                  <span v-else-if="step.alert" class="node-chip is-alert">
                    <el-icon><Bell /></el-icon>
                    {{ $tp('告警') }}
                  </span>
                  <span v-else class="node-chip is-muted">{{ $tp('不告警') }}</span>
                  <span v-if="stepCardMeta(step).secondaryChip" class="node-chip" :class="stepCardMeta(step).secondaryChip.cls">
                    {{ stepCardMeta(step).secondaryChip.text }}
                  </span>
                </div>
              </div>
            </div>

            <!-- Connector after Step idx -->
            <div
              class="flow-connector"
              :class="{
                'is-edge': idx === steps.length - 1,
                'is-between': idx < steps.length - 1,
                'is-popover-open': openSlot === idx + 1,
                'is-drop-active': isDropSlotActive(idx + 1),
                'is-drop-target': dropSlot === idx + 1
              }"
              @dragover="onConnectorDragOver($event, idx + 1)"
              @dragleave="onConnectorDragLeave(idx + 1)"
              @drop="onConnectorDrop($event, idx + 1)"
            >
              <span class="drop-slot-bar" aria-hidden="true" />
              <button
                v-if="idx < steps.length - 1"
                type="button"
                class="when-pill"
                :class="isStepHitWhen(steps[idx + 1]) ? 'is-hit' : 'is-always'"
                :disabled="disabled || hasPassage(step)"
                :title="$tp(hasPassage(step) ? '过线、入区或区域条件成立后继续' : isStepHitWhen(steps[idx + 1])
                  ? '命中后继续：仅上一步命中时继续（点击切换为始终继续）'
                  : '始终继续：无论上一步是否命中均继续（点击切换为命中后继续）')"
                @click.stop="emit('toggle-when', idx + 1)"
              >
                {{ $tp(hasPassage(step) ? '触发' : isStepHitWhen(steps[idx + 1]) ? '命中' : '始终') }}
              </button>
              <button
                type="button"
                class="add-circle-btn"
                :disabled="disabled || steps.length >= maxStepCount"
                :title="steps.length >= maxStepCount
                  ? $tp('最多支持 {max} 个节点', { max: maxStepCount })
                  : $tp('在此处插入节点')"
                :aria-label="$tp('在步骤 {num} 后插入节点', { num: stepDisplayNum(idx) })"
                @click.stop="toggleInsertMenu($event, idx + 1)"
              >
                <el-icon><Plus /></el-icon>
              </button>
            </div>
          </template>

          <!-- Fixed End Node -->
          <div
            class="flow-node is-endpoint"
            :class="{ 'is-selected': selectedKey === 'end' }"
            role="listitem"
            data-node-key="end"
            data-type="end"
            tabindex="0"
            @click="selectNode('end')"
            @keydown.enter.prevent="selectNode('end')"
          >
            <div class="node-head">
              <div class="node-role-group">
                <span class="node-role-icon"><el-icon><CircleCheck /></el-icon></span>
                <span class="node-role-label">{{ $tp('结束') }}</span>
              </div>
              <span class="node-step-num">{{ $tp('终点') }}</span>
            </div>
            <div class="node-body">
              <div class="node-title">{{ $tp('告警输出') }}</div>
              <div class="node-sub tabular">
                <template v-if="isDeviceMode">
                  {{ $tp('{count} 步云端复核', { count: steps.length }) }}
                </template>
                <template v-else>
                  {{ $tp('共 {count} 个步骤', { count: steps.length }) }}
                </template>
              </div>
              <div class="node-foot">
                <span class="node-chip" :class="totalAlertCount > 0 ? 'is-alert' : 'is-muted'">
                  {{ totalAlertCount > 0 ? $tp('{count} 处告警', { count: totalAlertCount }) : $tp('未开告警') }}
                </span>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>

    <div class="canvas-footer">
      <div class="canvas-footer-left">
        <el-icon class="hint-icon"><InfoFilled /></el-icon>
        <span class="canvas-hint">
          {{ $tp(isDeviceMode
            ? '点击「+」添加云端复核步骤，设备上的小模型保持不变'
            : '点击「+」添加步骤，拖动卡片排序，点击连线可改为命中后继续') }}
        </span>
      </div>
      <div class="canvas-footer-right">
        <button
          v-if="validationSummary"
          type="button"
          class="footer-status is-warn"
          @click="validationTargetKey && selectNode(validationTargetKey)"
        >
          <el-icon><WarningFilled /></el-icon>
          <span>{{ validationSummary }}</span>
        </button>
        <span v-else class="footer-status is-ok">
          <el-icon><CircleCheck /></el-icon>
          <span>{{ $tp('配置已就绪') }}</span>
        </span>
      </div>
    </div>

    <Teleport to="body">
      <div
        v-if="openSlot !== null"
        ref="popoverRef"
        class="cloud-flow-insert-popover"
        :style="popoverStyle"
        role="dialog"
        :aria-label="$tp(isDeviceMode ? '插入云端复核节点' : '插入推理节点')"
        @click.stop
      >
        <div class="insert-pop-head">
          <span>{{ insertHeading }}</span>
          <small>{{ $tp('可重复添加 · 最多 {max} 步', { max: maxStepCount }) }}</small>
        </div>

        <button
          v-for="item in insertOptions"
          :key="item.kind"
          type="button"
          class="insert-option"
          :class="{ 'is-disabled': !item.state.selectable }"
          :disabled="!item.state.selectable"
          @click="pickInsertKind(item.kind)"
        >
          <span class="insert-opt-icon" :class="'is-' + item.meta.tone">
            <el-icon><component :is="kindIcon(item.kind)" /></el-icon>
          </span>
          <span class="insert-opt-text">
            <strong>
              {{ $tp(item.meta.label) }}
              <em v-if="!item.state.selectable" class="insert-opt-tag">{{ $tp('不可选') }}</em>
            </strong>
            <span v-if="!item.state.selectable" class="is-reason">{{ item.state.reason }}</span>
            <span v-else>{{ $tp(item.meta.description) }}</span>
          </span>
        </button>

        <div v-if="providerError && canReview" class="insert-pop-retry">
          <span>{{ $tp('大模型目录加载失败') }}</span>
          <el-button link type="primary" size="small" :loading="providerLoading" @click="emit('retry-providers')">
            {{ $tp('重试') }}
          </el-button>
        </div>
        <div v-if="smallModelsError" class="insert-pop-retry">
          <span>{{ $tp('云端小模型目录加载失败') }}</span>
          <el-button link type="primary" size="small" :loading="smallModelsLoading" @click="emit('retry-models')">
            {{ $tp('重试') }}
          </el-button>
        </div>
        <div v-else-if="smallModelsLoaded && !hasAvailableSmall" class="insert-pop-note">
          <span>{{ $tp(models.length ? '目录中暂无可直接选用的小模型，可添加后查看原因' : '当前目录暂无已完成的小模型，可添加后刷新') }}</span>
          <el-button link type="primary" size="small" :loading="smallModelsLoading" @click="emit('retry-models')">
            {{ $tp('刷新') }}
          </el-button>
        </div>
      </div>
    </Teleport>
  </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, unref, watch } from 'vue'
import {
  Aim,
  ArrowLeft,
  ArrowRight,
  Bell,
  CircleCheck,
  Close,
  Connection,
  Delete,
  InfoFilled,
  Lock,
  MagicStick,
  Plus,
  Rank,
  RefreshLeft,
  VideoCamera,
  View,
  WarningFilled,
  ZoomIn,
  ZoomOut
} from '@element-plus/icons-vue'
import { currentLocale, translatePhrase as t } from '@/i18n'
import { detectionClassLabel } from '@/i18n/detectionClasses'
import {
  ALLOWED_STEP_KINDS,
  MAX_DEVICE_REVIEW_STEPS,
  MAX_SMALL_WEIGHTS,
  MAX_STEPS,
  SMALL_ANNOTATION_META,
  STEP_KIND_META,
  distinctSmallModelIds,
  findFlowProvider,
  findSmallModel,
  getKindInsertState,
  hasModelId,
  hasPassage,
  passageSummary,
  isBackgroundClassLabel,
  isSegmentationType,
  isTechnicalBackgroundLabel,
  resolveStepAnnotationType,
  targetDisplayName
} from './cloudFlowState.mjs'

const props = defineProps({
  isDeviceMode: { type: Boolean, default: false },
  deviceModel: { type: Object, default: null },
  deviceAlert: { type: Boolean, default: false },
  dispatch: { type: Boolean, default: false },
  steps: { type: Array, required: true },
  selectedKey: { type: String, required: true },
  targets: { type: Array, default: () => [] },
  models: { type: Array, default: () => [] },
  smallModelsLoading: { type: Boolean, default: false },
  smallModelsLoaded: { type: Boolean, default: false },
  smallModelsError: { type: String, default: '' },
  providers: { type: Array, default: () => [] },
  providerLoading: { type: Boolean, default: false },
  providerError: { type: String, default: '' },
  canReview: { type: Boolean, default: false },
  disabled: { type: Boolean, default: false },
  stepErrors: { type: Object, default: () => ({}) },
  sourceHasError: { type: Boolean, default: false },
  validationSummary: { type: String, default: '' },
  validationTargetKey: { type: String, default: '' }
})

const emit = defineEmits([
  'select',
  'insert',
  'move',
  'remove',
  'toggle-when',
  'retry-providers',
  'retry-models'
])

const viewportRef = ref(null)
const trackRef = ref(null)
const popoverRef = ref(null)

const zoom = ref(100)
const trackSize = ref({ width: 0, height: 0 })
const openSlot = ref(null)
const popoverPos = ref({ left: 0, top: 0 })

const dragIndex = ref(null)
const dropSlot = ref(null)

const panning = ref(false)
let panStartX = 0
let panStartY = 0
let panInitScrollLeft = 0
let panInitScrollTop = 0
let resizeObserver = null

const maxStepCount = computed(() => (props.isDeviceMode ? MAX_DEVICE_REVIEW_STEPS : MAX_STEPS))
const hasAvailableSmall = computed(() => props.models.some(item => item.available))
const distinctSmallCount = computed(() => distinctSmallModelIds(props.steps).size)
const selectedStepIndex = computed(() => props.steps.findIndex(step => step._key === props.selectedKey))

const totalAlertCount = computed(() => {
  const cloudAlerts = props.steps.filter(step => step.alert).length
  return cloudAlerts + (props.isDeviceMode && props.deviceAlert ? 1 : 0)
})

const deviceModelTitle = computed(() =>
  String(props.deviceModel?.modelName || props.deviceModel?.modelId || t('设备端小模型'))
)

const sourceTitle = computed(() => {
  if (!props.targets.length) return t('未选择摄像机')
  if (props.targets.length === 1) return targetDisplayName(props.targets[0])
  return t('{count} 台摄像机', { count: props.targets.length })
})

const sourceSub = computed(() => {
  if (!props.targets.length) return t('未指定目标摄像机')
  if (props.targets.length === 1) {
    const target = props.targets[0]
    if (target.streamLoading) return t('读取视频源中…')
    if (target.streamError) return t('视频源读取失败')
    const matchedStream = target.streams?.find(s => (s.streamId || 'main') === target.stream)
    return target.stream
      ? (matchedStream?.name || (target.stream === 'main' ? t('主码流') : target.stream))
      : t('待选视频源')
  }
  return t('{count} 路视频源', { count: props.targets.length })
})

const sourceChip = computed(() => {
  if (!props.targets.length) return t('未选摄像机')
  if (props.targets.length > 1) return t('批量接入')
  return props.targets[0]?.stream ? t('视频源已选') : t('待选视频源')
})

const spacerStyle = computed(() => {
  const scale = zoom.value / 100
  if (!trackSize.value.width || !trackSize.value.height) return {}
  return {
    width: `${Math.ceil(trackSize.value.width * scale)}px`,
    height: `${Math.ceil(trackSize.value.height * scale)}px`
  }
})

const trackStyle = computed(() => ({
  transform: `scale(${zoom.value / 100})`
}))

const popoverStyle = computed(() => ({
  left: `${popoverPos.value.left}px`,
  top: `${popoverPos.value.top}px`
}))

const insertHeading = computed(() => {
  if (openSlot.value === 0) {
    return t(props.isDeviceMode ? '在「设备端」后插入云端复核' : '在「摄像机源」后插入节点')
  }
  if (openSlot.value != null && openSlot.value > 0) {
    const prev = props.steps[openSlot.value - 1]
    const prevLabel = prev ? t(STEP_KIND_META[prev.kind]?.shortLabel || prev.kind) : ''
    return t('在步骤 {num}（{name}）后插入', {
      num: stepDisplayNum(openSlot.value - 1),
      name: prevLabel
    })
  }
  return t(props.isDeviceMode ? '插入云端复核节点' : '插入推理节点')
})

const insertOptions = computed(() => {
  const ctx = {
    canReview: props.canReview,
    providers: props.providers,
    providerLoading: props.providerLoading,
    providerError: props.providerError,
    models: props.models,
    smallModelsLoading: props.smallModelsLoading,
    smallModelsLoaded: props.smallModelsLoaded,
    smallModelsError: props.smallModelsError
  }
  return ALLOWED_STEP_KINDS.map(kind => ({
    kind,
    meta: STEP_KIND_META[kind],
    state: getKindInsertState(kind, ctx, t)
  }))
})

function stepDisplayNum(idx) {
  return String(idx + (props.isDeviceMode ? 2 : 1)).padStart(2, '0')
}

function kindIcon(kind) {
  switch (kind) {
    case 'SMALL': return Aim
    case 'MULTIMODAL': return MagicStick
    case 'VISION': return View
    case 'JEV': return Connection
    default: return Aim
  }
}

function stepSmallTypeMeta(step) {
  if (step.kind !== 'SMALL') return null
  const annotationType = resolveStepAnnotationType(step, props.models)
  return annotationType ? SMALL_ANNOTATION_META[annotationType] || null : null
}

function stepDisplayTitle(step) {
  if (step.others?.length) return {
    text: t('{count} 个模型', { count: step.others.length + 1 }) + ' · ' + t(step.match === 'ALL' ? '全部命中' : '任一命中'),
    configured: true
  }
  if (step.kind === 'SMALL') {
    const model = findSmallModel(props.models, step.modelId)
    if (model?.name) return { text: model.name, configured: true }
    if (step.modelName) return { text: step.modelName, configured: true }
    return { text: t('请选择小模型'), configured: false }
  }
  const provider = findFlowProvider(props.providers, step.kind, step.providerId)
  if (provider?.modelName || provider?.name) {
    return { text: provider.modelName || provider.name, configured: true }
  }
  if (step.modelName) return { text: step.modelName, configured: true }
  return { text: t('请选择模型服务'), configured: false }
}

function isStepHitWhen(step) {
  return step?.when === 'HIT'
}

function resolveSmallClassLabel(rawLabel, classId) {
  const rawStr = rawLabel == null ? '' : String(rawLabel)
  if (isBackgroundClassLabel(rawStr) && isTechnicalBackgroundLabel(rawStr)) {
    return t('背景')
  }
  return detectionClassLabel(rawStr, unref(currentLocale)) || rawStr || t('类别 #{id}', { id: classId })
}

function resolveStepClassesSummary(step) {
  if (step.kind !== 'SMALL' || !Array.isArray(step.classes) || !step.classes.length) {
    return { names: [], resolved: false }
  }
  const model = findSmallModel(props.models, step.modelId)
  const rawLabels = model?.labels
  const hasLabelMap = Boolean(rawLabels && typeof rawLabels === 'object' && !Array.isArray(rawLabels) && Object.keys(rawLabels).length)
  if (!hasLabelMap) {
    return { names: [], resolved: false }
  }
  const names = []
  let resolvedCount = 0
  for (const id of step.classes) {
    const key = String(id)
    if (Object.prototype.hasOwnProperty.call(rawLabels, key)) {
      resolvedCount += 1
      names.push(resolveSmallClassLabel(rawLabels[key], id))
    } else {
      names.push(t('类别 #{id}', { id }))
    }
  }
  return { names, resolved: resolvedCount > 0 }
}

function stepDisplaySub(step, classesSummary) {
  if (step.kind === 'SMALL') {
    if (!hasModelId(step.modelId)) {
      const text = t('选择模型后配置类别')
      return { text, title: text, placeholder: true }
    }
    if (hasPassage(step)) {
      const text = passageSummary(step, t)
      return { text, title: text, placeholder: false }
    }
    const count = step.classes?.length || 0
    if (count) {
      if (classesSummary.resolved) {
        const joined = classesSummary.names.join('、')
        return {
          text: t('类别：{names}', { names: joined }),
          title: t('关注类别：{names}', { names: joined }),
          placeholder: false
        }
      }
      const fallback = t('已选 {count} 个类别', { count })
      return { text: fallback, title: fallback, placeholder: false }
    }
    const smallType = resolveStepAnnotationType(step, props.models)
    if (isSegmentationType(smallType)) {
      return {
        text: t('关注全部前景类别'),
        title: t('默认匹配全部前景类别（排除背景）'),
        placeholder: false
      }
    }
    return {
      text: t('关注全部类别'),
      title: t('匹配全部类别'),
      placeholder: false
    }
  }

  const promptText = String(step.prompt || '').replace(/\s+/g, ' ').trim()
  if (promptText) {
    return { text: promptText, title: promptText, placeholder: false }
  }
  const placeholderText = t('待填写判断条件')
  return { text: placeholderText, title: placeholderText, placeholder: true }
}

function stepSecondaryChip(step, classesSummary) {
  if (step.kind === 'SMALL') {
    if (!hasModelId(step.modelId)) return null
    const count = step.classes?.length || 0
    if (!count) return null
    return classesSummary.resolved ? { text: t('{count} 类别', { count }), cls: '' } : null
  }
  if (step.kind === 'JEV') {
    return { text: t('外部服务'), cls: 'is-accent' }
  }
  if (step.kind === 'VISION' && String(step.providerId) === '-1') {
    return { text: t('内置视觉'), cls: 'is-accent' }
  }
  return null
}

const stepCardMetaMap = computed(() => {
  const map = new Map()
  for (const step of props.steps) {
    const classesSummary = resolveStepClassesSummary(step)
    map.set(step._key, {
      smallTypeMeta: stepSmallTypeMeta(step),
      title: stepDisplayTitle(step),
      sub: stepDisplaySub(step, classesSummary),
      secondaryChip: stepSecondaryChip(step, classesSummary)
    })
  }
  return map
})

function stepCardMeta(step) {
  return stepCardMetaMap.value.get(step._key) || {
    smallTypeMeta: null,
    title: { text: '', configured: false },
    sub: { text: '', title: '', placeholder: false },
    secondaryChip: null
  }
}

function selectNode(key) {
  closeInsertMenu()
  emit('select', key)
}

function measureTrack() {
  const el = trackRef.value
  if (!el) return
  trackSize.value = { width: el.offsetWidth, height: el.offsetHeight }
}

function setZoom(next) {
  zoom.value = Math.max(60, Math.min(150, Math.round(next / 5) * 5))
  closeInsertMenu()
}

function fitToViewport() {
  const vp = viewportRef.value
  const tr = trackRef.value
  if (!vp || !tr || !tr.offsetWidth) return
  const available = Math.max(240, vp.clientWidth - 48)
  const ratio = Math.floor((available / tr.offsetWidth) * 100)
  zoom.value = Math.max(60, Math.min(100, ratio))
  closeInsertMenu()
}

function scrollToKey(key, forceCenter = false) {
  const vp = viewportRef.value
  if (!vp || !key) return
  const card = vp.querySelector(`[data-node-key="${CSS.escape ? CSS.escape(key) : key}"]`)
  if (!card) return
  const vpRect = vp.getBoundingClientRect()
  const cardRect = card.getBoundingClientRect()
  if (!forceCenter && cardRect.left >= vpRect.left + 20 && cardRect.right <= vpRect.right - 20) return
  const centerInContent = vp.scrollLeft + (cardRect.left - vpRect.left) + cardRect.width / 2
  const left = Math.max(0, centerInContent - vp.clientWidth / 2)
  vp.scrollTo({ left, behavior: 'smooth' })
}

function toggleInsertMenu(event, slotIndex) {
  if (props.disabled || props.steps.length >= maxStepCount.value) return
  if (openSlot.value === slotIndex) {
    closeInsertMenu()
    return
  }
  const rect = event.currentTarget.getBoundingClientRect()
  const popW = 316
  const popH = 340
  let left = rect.left + rect.width / 2 - popW / 2
  left = Math.max(12, Math.min(window.innerWidth - popW - 12, left))
  let top = rect.bottom + 10
  if (top + popH > window.innerHeight - 12) {
    top = Math.max(12, rect.top - popH - 10)
  }
  popoverPos.value = { left, top }
  openSlot.value = slotIndex
}

function closeInsertMenu() {
  openSlot.value = null
}

function pickInsertKind(kind) {
  if (openSlot.value === null) return
  const slotIndex = openSlot.value
  closeInsertMenu()
  emit('insert', { slotIndex, kind })
}

function isDropSlotActive(slot) {
  if (dragIndex.value === null) return false
  return slot !== dragIndex.value && slot !== dragIndex.value + 1
}

function onNodeDragStart(event, idx) {
  if (props.disabled) return
  closeInsertMenu()
  dragIndex.value = idx
  dropSlot.value = null
  if (event.dataTransfer) {
    event.dataTransfer.effectAllowed = 'move'
    event.dataTransfer.setData('text/plain', String(idx))
  }
}

function onNodeDragEnd() {
  dragIndex.value = null
  dropSlot.value = null
}

function onConnectorDragOver(event, slot) {
  if (!isDropSlotActive(slot)) return
  event.preventDefault()
  if (event.dataTransfer) event.dataTransfer.dropEffect = 'move'
  dropSlot.value = slot
}

function onConnectorDragLeave(slot) {
  if (dropSlot.value === slot) dropSlot.value = null
}

function onConnectorDrop(event, slot) {
  event.preventDefault()
  const from = dragIndex.value
  dragIndex.value = null
  dropSlot.value = null
  if (from === null || !isDropSlotActive(slot)) return
  const to = slot > from ? slot - 1 : slot
  emit('move', { fromIndex: from, toIndex: to })
}

function onViewportMouseDown(event) {
  if (event.button !== 0) return
  if (event.target.closest('.flow-node, .add-circle-btn, .when-pill')) return
  const vp = viewportRef.value
  if (!vp) return
  closeInsertMenu()
  panning.value = true
  panStartX = event.clientX
  panStartY = event.clientY
  panInitScrollLeft = vp.scrollLeft
  panInitScrollTop = vp.scrollTop
}

function onWindowMouseMove(event) {
  if (!panning.value || !viewportRef.value) return
  viewportRef.value.scrollLeft = panInitScrollLeft - (event.clientX - panStartX)
  viewportRef.value.scrollTop = panInitScrollTop - (event.clientY - panStartY)
}

function onWindowMouseUp() {
  panning.value = false
}

function onDocumentClick(event) {
  if (openSlot.value === null) return
  if (popoverRef.value?.contains(event.target)) return
  if (event.target.closest?.('.add-circle-btn')) return
  closeInsertMenu()
}

function onKeyDown(event) {
  if (event.key === 'Escape' && openSlot.value !== null) {
    event.stopPropagation()
    closeInsertMenu()
  }
}

watch(() => props.selectedKey, key => {
  nextTick(() => scrollToKey(key, false))
})

watch(() => props.steps.length, () => {
  nextTick(() => {
    measureTrack()
    scrollToKey(props.selectedKey, true)
  })
})

onMounted(() => {
  nextTick(measureTrack)
  if (typeof ResizeObserver !== 'undefined' && trackRef.value) {
    resizeObserver = new ResizeObserver(measureTrack)
    resizeObserver.observe(trackRef.value)
  }
  window.addEventListener('mousemove', onWindowMouseMove)
  window.addEventListener('mouseup', onWindowMouseUp)
  document.addEventListener('click', onDocumentClick)
  document.addEventListener('keydown', onKeyDown, true)
})

onBeforeUnmount(() => {
  resizeObserver?.disconnect()
  window.removeEventListener('mousemove', onWindowMouseMove)
  window.removeEventListener('mouseup', onWindowMouseUp)
  document.removeEventListener('click', onDocumentClick)
  document.removeEventListener('keydown', onKeyDown, true)
})

defineExpose({ scrollToKey, fitToViewport })
</script>

<style scoped>
.canvas-pane {
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  background-color: #f8fafd;
  background-image: radial-gradient(#d7e1ef 1px, transparent 1px);
  background-size: 20px 20px;
  overflow: hidden;
  position: relative;
}

.canvas-topbar {
  min-height: 44px;
  flex: none;
  padding: 6px 14px;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  flex-wrap: wrap;
}

.canvas-meta-group {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  flex-wrap: wrap;
}

.meta-pill,
.locked-pill {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 30px;
  padding: 0 11px;
  border-radius: 7px;
  background: rgba(255, 255, 255, 0.94);
  border: 1px solid #e4eaf3;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
  font-size: 12.5px;
  color: #4b5563;
  white-space: nowrap;
}

.locked-pill {
  color: #345b96;
  background: #f1f5fb;
  border-color: #cfdcf0;
  font-weight: 500;
}

.meta-pill .is-warn {
  color: #dc2626;
  font-weight: 600;
}

.meta-sep {
  display: inline-block;
  width: 1px;
  height: 12px;
  background: #d5dde9;
}

.step-quick-actions {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  height: 30px;
  padding: 0 4px;
  border-radius: 7px;
  background: rgba(255, 255, 255, 0.94);
  border: 1px solid #e4eaf3;
}

.step-quick-actions :deep(.el-button) {
  margin: 0;
  height: 24px;
  padding: 0 7px;
  font-size: 12px;
}

.zoom-toolbar {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  height: 30px;
  padding: 0 4px;
  border-radius: 7px;
  background: rgba(255, 255, 255, 0.95);
  border: 1px solid #e4eaf3;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04);
  flex: none;
}

.zoom-btn {
  height: 22px;
  min-width: 24px;
  padding: 0 6px;
  border: 0;
  border-radius: 5px;
  background: transparent;
  color: #4b5563;
  font-size: 12px;
  cursor: pointer;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  transition: background-color 0.14s, color 0.14s;
}

.zoom-text-btn {
  padding: 0 7px;
}

.zoom-btn:hover:not(:disabled) {
  background: #eef5ff;
  color: #4086f5;
}

.zoom-btn:disabled {
  opacity: 0.35;
  cursor: not-allowed;
}

.zoom-val {
  min-width: 38px;
  text-align: center;
  font-size: 12px;
  font-weight: 500;
  color: #4b5563;
}

.zoom-sep {
  width: 1px;
  height: 14px;
  background: #e4eaf3;
  margin: 0 2px;
}

.tabular {
  font-variant-numeric: tabular-nums;
}

/* Scrollable canvas viewport */
.canvas-viewport {
  flex: 1;
  min-width: 0;
  min-height: 0;
  overflow: auto;
  display: flex;
  padding: 20px 24px 24px;
  cursor: grab;
}

.canvas-viewport.is-panning {
  cursor: grabbing;
  user-select: none;
}

.canvas-stage-spacer {
  position: relative;
  flex: none;
  margin: auto;
}

.canvas-stage-spacer.is-measured {
  overflow: hidden;
}

.canvas-stage-spacer.is-measured > .flow-track {
  position: absolute;
  top: 0;
  left: 0;
  width: max-content;
}

.flow-track {
  display: inline-flex;
  flex-direction: row;
  align-items: center;
  flex-wrap: nowrap;
  padding: 18px 14px;
  transform-origin: 0 0;
  transition: transform 0.14s ease;
}

/* Flow Node Card */
.flow-node {
  position: relative;
  flex: none;
  width: 164px;
  background: #ffffff;
  border: 1.5px solid #dbe4f0;
  border-radius: 10px;
  box-shadow: 0 2px 6px rgba(15, 23, 42, 0.04);
  cursor: pointer;
  user-select: none;
  transition: border-color 0.15s, box-shadow 0.15s, transform 0.15s, opacity 0.15s;
  display: flex;
  flex-direction: column;
  outline: none;
}

.flow-node.is-endpoint {
  width: 134px;
}

.flow-node.is-device-locked {
  width: 168px;
  background: #fbfdff;
}

.flow-node::before {
  content: "";
  position: absolute;
  top: -1.5px;
  left: 10px;
  right: 10px;
  height: 3px;
  border-radius: 0 0 3px 3px;
  background: var(--node-accent, #4086f5);
  opacity: 0.92;
}

.flow-node[data-type="source"]     { --node-accent: #345b96; --node-tint: #f1f5fb; --node-tint-bd: #cfdcf0; }
.flow-node[data-type="device"]     { --node-accent: #345b96; --node-tint: #eef4fc; --node-tint-bd: #c8daf5; }
.flow-node[data-type="small"]      { --node-accent: #4086f5; --node-tint: #eef5ff; --node-tint-bd: #c5dcfe; }
.flow-node[data-type="multimodal"] { --node-accent: #5b68eb; --node-tint: #f1f2fe; --node-tint-bd: #d1d5fa; }
.flow-node[data-type="vision"]     { --node-accent: #0d9488; --node-tint: #ecfaf8; --node-tint-bd: #b7eae4; }
.flow-node[data-type="jev"]        { --node-accent: #d97706; --node-tint: #fff7e6; --node-tint-bd: #f8dca8; }
.flow-node[data-type="end"]        { --node-accent: #475569; --node-tint: #f1f5f9; --node-tint-bd: #cbd5e1; }

.flow-node:hover {
  border-color: #aac7f7;
  box-shadow: 0 6px 16px -6px rgba(37, 99, 235, 0.16);
  transform: translateY(-1px);
}

.flow-node:focus-visible {
  outline: 2px solid #4086f5;
  outline-offset: 2px;
}

.flow-node.is-invalid {
  border-color: #f3b3b3;
}

.flow-node.is-selected {
  border-color: #4086f5;
  box-shadow: 0 0 0 3px rgba(64, 134, 245, 0.15), 0 8px 18px -6px rgba(37, 99, 235, 0.18);
}

.flow-node.is-dragging {
  opacity: 0.42;
  border-style: dashed;
  border-color: #4086f5;
  transform: scale(0.98);
  box-shadow: none;
}

.node-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 4px;
  padding: 9px 9px 6px;
  border-bottom: 1px solid #f0f4fa;
}

.node-role-group {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
}

.node-drag-grip {
  color: #b7c4d6;
  display: inline-flex;
  align-items: center;
  font-size: 12px;
  cursor: grab;
  flex: none;
  margin-left: -2px;
}

.flow-node:hover .node-drag-grip {
  color: #64748b;
}

.node-role-icon {
  width: 22px;
  height: 22px;
  border-radius: 6px;
  background: var(--node-tint);
  color: var(--node-accent);
  display: inline-grid;
  place-items: center;
  font-size: 13px;
  flex: none;
}

.node-role-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--node-accent);
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.node-step-num {
  font-size: 11px;
  font-weight: 600;
  color: #8c97a8;
  flex: none;
}

.node-del-btn {
  position: absolute;
  top: -8px;
  right: -8px;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  border: 1.5px solid #ffffff;
  background: #ef4444;
  color: #ffffff;
  display: none;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  box-shadow: 0 2px 6px rgba(220, 38, 38, 0.28);
  z-index: 3;
  padding: 0;
  font-size: 11px;
  transition: transform 0.12s;
}

.node-del-btn:hover:not(:disabled) {
  transform: scale(1.1);
}

.node-del-btn:disabled {
  opacity: 0.45;
  cursor: not-allowed;
}

.flow-node:hover .node-del-btn,
.flow-node.is-selected .node-del-btn {
  display: inline-flex;
}

.node-body {
  padding: 8px 10px 10px;
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-height: 76px;
}

.node-scope-row {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: wrap;
}

.scope-badge {
  display: inline-flex;
  align-items: center;
  height: 17px;
  padding: 0 5px;
  border-radius: 4px;
  font-size: 10.5px;
  font-weight: 600;
  color: #2563eb;
  background: #eef5ff;
  border: 1px solid #d4e5fe;
}

.type-badge {
  display: inline-flex;
  align-items: center;
  height: 17px;
  padding: 0 5px;
  border-radius: 4px;
  font-size: 10.5px;
  font-weight: 600;
  border: 1px solid #d4e5fe;
  background: #eef5ff;
  color: #2563eb;
  white-space: nowrap;
}

.type-badge.is-classification {
  background: #f2f5ff;
  border-color: #d4defc;
  color: #3b5ccc;
}

.type-badge.is-instance-seg {
  background: #edf7ff;
  border-color: #c2e2fc;
  color: #0b69a3;
}

.type-badge.is-semantic-seg {
  background: #eef8f9;
  border-color: #c3e4e8;
  color: #0f766e;
}

.node-title {
  font-size: 13px;
  font-weight: 600;
  color: #1f2329;
  line-height: 1.35;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.node-title.is-placeholder {
  color: #94a3b8;
  font-weight: 500;
}

.node-sub {
  font-size: 11.5px;
  color: #6b778c;
  line-height: 1.4;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.node-sub.is-placeholder {
  color: #94a3b8;
}

.node-foot {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-wrap: nowrap;
  overflow: hidden;
  margin-top: auto;
}

.node-chip {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  height: 20px;
  padding: 0 6px;
  border-radius: 4px;
  font-size: 11px;
  font-weight: 500;
  color: #4b5563;
  background: #f3f6fb;
  border: 1px solid #e6ecf5;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
  max-width: 100%;
}

.node-chip.is-accent {
  background: var(--node-tint);
  border-color: var(--node-tint-bd);
  color: var(--node-accent);
}

.node-chip.is-alert {
  background: #fff7e6;
  border-color: #f8dca8;
  color: #b45309;
  flex: none;
}

.node-chip.is-muted {
  background: #f4f6fa;
  border-color: #e6ecf5;
  color: #8c97a8;
  flex: none;
}

.node-chip.is-error {
  background: #fef2f2;
  border-color: #fecaca;
  color: #dc2626;
  flex: none;
}

/* Connectors */
.flow-connector {
  position: relative;
  flex: none;
  height: 98px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  transition: width 0.16s ease;
}

.flow-connector.is-edge {
  width: 54px;
}

.flow-connector.is-between {
  width: 78px;
}

.flow-connector::before {
  content: "";
  position: absolute;
  left: 0;
  right: 7px;
  top: 50%;
  height: 2px;
  margin-top: -1px;
  background: #b9cae3;
  transition: background-color 0.15s;
}

.flow-connector::after {
  content: "";
  position: absolute;
  right: 0;
  top: 50%;
  transform: translateY(-50%);
  border-style: solid;
  border-width: 5px 0 5px 7px;
  border-color: transparent transparent transparent #9db4d6;
  transition: border-color 0.15s;
}

.flow-connector:hover::before,
.flow-connector.is-drop-target::before,
.flow-connector.is-popover-open::before {
  background: #4086f5;
}

.flow-connector:hover::after,
.flow-connector.is-drop-target::after,
.flow-connector.is-popover-open::after {
  border-color: transparent transparent transparent #4086f5;
}

.flow-connector.is-drop-active.is-edge {
  width: 74px;
}

.flow-connector.is-drop-active.is-between {
  width: 96px;
}

.flow-connector.is-drop-target::before {
  height: 3px;
}

.drop-slot-bar {
  position: absolute;
  top: 8px;
  bottom: 8px;
  width: 3px;
  border-radius: 999px;
  background: #4086f5;
  box-shadow: 0 0 0 4px rgba(64, 134, 245, 0.18);
  display: none;
  pointer-events: none;
}

.flow-connector.is-drop-target .drop-slot-bar {
  display: block;
}

.flow-connector.is-drop-target .add-circle-btn,
.flow-connector.is-drop-target .when-pill {
  opacity: 0;
}

.when-pill {
  position: absolute;
  top: 10px;
  left: 50%;
  transform: translateX(-50%);
  z-index: 2;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;
  border: 1px solid transparent;
  transition: transform 0.12s, box-shadow 0.14s, background-color 0.14s;
}

.when-pill.is-hit {
  background: #eef5ff;
  border-color: #bdd6fc;
  color: #2563eb;
}

.when-pill.is-always {
  background: #f1f5f9;
  border-color: #cbd5e1;
  color: #475569;
}

.when-pill:hover:not(:disabled) {
  transform: translateX(-50%) translateY(-1px);
  box-shadow: 0 2px 6px rgba(37, 99, 235, 0.16);
}

.when-pill:focus-visible {
  outline: 2px solid #4086f5;
  outline-offset: 2px;
}

.when-pill:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

.add-circle-btn {
  position: relative;
  z-index: 2;
  width: 24px;
  height: 24px;
  border-radius: 50%;
  border: 1.5px solid #8eb8f8;
  background: #ffffff;
  color: #4086f5;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  padding: 0;
  font-size: 13px;
  box-shadow: 0 1px 4px rgba(64, 134, 245, 0.16);
  transition: all 0.15s ease;
}

.flow-connector.is-empty {
  width: 236px;
}
.flow-connector.is-empty .add-circle-btn {
  width: auto;
  min-height: 36px;
  padding: 0 14px;
  gap: 5px;
  border-radius: 8px;
  font-size: 14px;
  font-weight: 500;
  border: 1px dashed #4685f3;
  background: #eff6ff;
  color: #2864dc;
}
.add-circle-btn:hover:not(:disabled),
.flow-connector.is-popover-open .add-circle-btn {
  background: #4086f5;
  border-color: #4086f5;
  color: #ffffff;
  transform: scale(1.1);
  box-shadow: 0 0 0 4px rgba(64, 134, 245, 0.16);
}

.add-circle-btn:disabled {
  opacity: 0.4;
  cursor: not-allowed;
}

/* Bottom status bar */
.canvas-footer {
  min-height: 36px;
  flex: none;
  padding: 6px 14px;
  background: rgba(255, 255, 255, 0.92);
  border-top: 1px solid #e4eaf3;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  font-size: 12px;
  color: #6b778c;
}

.canvas-footer-left {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.hint-icon {
  color: #4086f5;
  flex: none;
  font-size: 14px;
}

.canvas-hint {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.canvas-footer-right {
  flex: none;
  min-width: 0;
  max-width: 48%;
}

.footer-status {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  font-size: 12px;
  font-weight: 500;
  border: 0;
  background: transparent;
  padding: 2px 6px;
  border-radius: 5px;
  max-width: 100%;
}

.footer-status span {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.footer-status.is-warn {
  color: #d97706;
  cursor: pointer;
}

.footer-status.is-warn:hover {
  background: #fff7e6;
}

.footer-status.is-ok {
  color: #0f9d68;
}
</style>

<style>
.cloud-flow-insert-popover {
  position: fixed;
  z-index: 3600;
  width: 316px;
  max-width: calc(100vw - 24px);
  background: #ffffff;
  border: 1px solid #e4eaf3;
  border-radius: 10px;
  box-shadow: 0 12px 30px -6px rgba(15, 23, 42, 0.18), 0 0 0 1px rgba(15, 23, 42, 0.03);
  padding: 10px;
}

.cloud-flow-insert-popover .insert-pop-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 12.5px;
  font-weight: 600;
  color: #4b5563;
  padding: 2px 6px 8px;
  border-bottom: 1px solid #edf1f7;
  margin-bottom: 6px;
}

.cloud-flow-insert-popover .insert-pop-head small {
  font-weight: 400;
  color: #8c97a8;
  font-size: 11.5px;
}

.cloud-flow-insert-popover .insert-option {
  width: 100%;
  border: 1px solid transparent;
  background: transparent;
  border-radius: 8px;
  padding: 8px 9px;
  display: flex;
  align-items: flex-start;
  gap: 10px;
  text-align: left;
  cursor: pointer;
  transition: background-color 0.14s, border-color 0.14s;
}

.cloud-flow-insert-popover .insert-option + .insert-option {
  margin-top: 3px;
}

.cloud-flow-insert-popover .insert-option:hover:not(:disabled) {
  background: #f8fafd;
  border-color: #dbe4f0;
}

.cloud-flow-insert-popover .insert-option.is-disabled {
  opacity: 0.62;
  cursor: not-allowed;
}

.cloud-flow-insert-popover .insert-opt-icon {
  width: 30px;
  height: 30px;
  border-radius: 7px;
  display: inline-grid;
  place-items: center;
  flex: none;
  font-size: 15px;
  margin-top: 1px;
}

.cloud-flow-insert-popover .insert-opt-icon.is-small      { background: #eef5ff; color: #4086f5; }
.cloud-flow-insert-popover .insert-opt-icon.is-multimodal { background: #f1f2fe; color: #5b68eb; }
.cloud-flow-insert-popover .insert-opt-icon.is-vision     { background: #ecfaf8; color: #0d9488; }
.cloud-flow-insert-popover .insert-opt-icon.is-jev        { background: #fff7e6; color: #d97706; }

.cloud-flow-insert-popover .insert-opt-text {
  min-width: 0;
  flex: 1;
}

.cloud-flow-insert-popover .insert-opt-text strong {
  display: flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  font-weight: 600;
  color: #1f2329;
  line-height: 1.3;
}

.cloud-flow-insert-popover .insert-opt-tag {
  font-style: normal;
  font-size: 11px;
  font-weight: 500;
  color: #b45309;
  background: #fff7e6;
  border: 1px solid #f8dca8;
  border-radius: 4px;
  padding: 0 5px;
  line-height: 1.5;
}

.cloud-flow-insert-popover .insert-opt-text span {
  display: block;
  font-size: 11.5px;
  color: #6b778c;
  margin-top: 2px;
  line-height: 1.45;
}

.cloud-flow-insert-popover .insert-opt-text span.is-reason {
  color: #b45309;
}

.cloud-flow-insert-popover .insert-pop-retry,
.cloud-flow-insert-popover .insert-pop-note {
  margin-top: 8px;
  padding: 6px 8px 2px;
  border-top: 1px solid #edf1f7;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
}

.cloud-flow-insert-popover .insert-pop-retry {
  color: #dc2626;
}

.cloud-flow-insert-popover .insert-pop-note {
  color: #6b778c;
}
</style>
