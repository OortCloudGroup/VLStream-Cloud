<template>
    <section v-show="visible" ref="panel" class="square-floating-ptz"
        :class="{ 'is-dragging': dragging, 'is-resizing': resizing, 'is-scrollable': scrollable }"
        :style="panelStyle" :aria-label="$tp('PTZ控制器')">
        <div class="floating-ptz-canvas" :style="canvasStyle">
            <header ref="header" class="floating-ptz-header">
                <button type="button" class="floating-ptz-handle" :title="$tp('拖动PTZ控制器，方向键移动')"
                    :aria-label="$tp('拖动PTZ控制器')" @pointerdown.stop="startDrag" @mousedown.stop
                    @keydown="moveByKey" @lostpointercapture="stopDrag">
                    <svg class="floating-ptz-grip" width="14" height="14" viewBox="0 0 16 16" aria-hidden="true"><path d="M5 3h1v1H5zm5 0h1v1h-1zM5 7h1v1H5zm5 0h1v1h-1zM5 11h1v1H5zm5 0h1v1h-1z" fill="currentColor" /></svg>
                    <span>PTZ</span>
                </button>
                <div class="floating-ptz-scale-controls" role="group" :aria-label="$tp('缩放PTZ控制器')"
                    @pointerdown.stop @mousedown.stop>
                    <button type="button" class="floating-ptz-scale-btn" :disabled="!canZoomOut"
                        :title="$tp('缩小PTZ控制器')" :aria-label="$tp('缩小PTZ控制器')" @click.stop="stepScale(-1)">
                        <svg width="10" height="10" viewBox="0 0 10 10" aria-hidden="true"><path d="M2 5h6" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" /></svg>
                    </button>
                    <button type="button" class="floating-ptz-scale-reset"
                        :title="$tp('重置PTZ控制器比例')" :aria-label="$tp('重置PTZ控制器比例')" @click.stop="resetScale">
                        {{ scalePercent }}%
                    </button>
                    <button type="button" class="floating-ptz-scale-btn" :disabled="!canZoomIn"
                        :title="$tp('放大PTZ控制器')" :aria-label="$tp('放大PTZ控制器')" @click.stop="stepScale(1)">
                        <svg width="10" height="10" viewBox="0 0 10 10" aria-hidden="true"><path d="M5 2v6M2 5h6" stroke="currentColor" stroke-width="1.4" stroke-linecap="round" /></svg>
                    </button>
                </div>
                <button type="button" class="floating-ptz-close" :title="$tp('关闭PTZ控制器')"
                    :aria-label="$tp('关闭PTZ控制器')" @pointerdown.stop @mousedown.stop @click.stop="close">
                    <img :src="ptzCloseIcon" alt="" class="floating-ptz-close-icon" />
                </button>
            </header>
            <div class="floating-ptz-body">
                <div ref="content" class="floating-ptz-content">
                    <VideoSquarePtzControls :source="source" :visible="visible" :view-only="viewOnly" />
                </div>
            </div>
        </div>
        <div v-for="dir in edgeHandles" :key="dir"
            class="floating-ptz-resize-handle is-edge" :class="`is-${dir}`"
            :title="$tp('拖动等比例缩放PTZ控制器')" :aria-label="$tp('拖动等比例缩放PTZ控制器')"
            @pointerdown.stop="startResize(dir, $event)" @mousedown.stop
            @dblclick.stop="resetScale" @lostpointercapture="stopResize"></div>
        <div v-for="dir in cornerHandles" :key="dir"
            class="floating-ptz-resize-handle is-corner" :class="`is-${dir}`"
            :role="dir === 'se' ? 'slider' : undefined"
            :tabindex="dir === 'se' ? 0 : undefined"
            :aria-valuemin="dir === 'se' ? minScalePercent : undefined"
            :aria-valuemax="dir === 'se' ? maxScalePercent : undefined"
            :aria-valuenow="dir === 'se' ? scalePercent : undefined"
            :title="$tp('拖动等比例缩放PTZ控制器')" :aria-label="$tp('拖动等比例缩放PTZ控制器')"
            @pointerdown.stop="startResize(dir, $event)" @mousedown.stop
            @dblclick.stop="resetScale" @keydown="dir === 'se' ? resizeByKey($event) : undefined"
            @lostpointercapture="stopResize">
            <svg v-if="dir === 'se'" class="floating-ptz-resize-grip" width="10" height="10" viewBox="0 0 10 10" aria-hidden="true">
                <path d="M9 3.5L3.5 9M9 6.5L6.5 9" stroke="currentColor" stroke-width="1.25" stroke-linecap="round" />
            </svg>
        </div>
    </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import VideoSquarePtzControls from './VideoSquarePtzControls.vue'
import ptzCloseIcon from '@/assets/mastergo/video-square/ptz-close.svg'
import {
    FLOATING_PTZ_BASE_WIDTH,
    clampFloatingPanelPosition,
    clampFloatingPanelScale,
    computeAutoFitPanelScale,
    computeFloatingPanelDimensions,
    createFloatingPanelDrag,
    createFloatingPanelResize,
    getFloatingPanelScaleLimits,
    loadSavedFloatingPanelScale,
    saveFloatingPanelScale,
    stepFloatingPanelScale,
} from '@/utils/videoSquareFloatingPanel.mjs'

const props = defineProps({ source: { type: Object, default: null }, visible: Boolean, viewOnly: Boolean })
const emit = defineEmits(['close'])
const panel = ref(null)
const header = ref(null)
const content = ref(null)
const position = ref({ x: 0, y: 0 })
const dragging = ref(false)
const resizing = ref(false)
const naturalHeight = ref(0)
const stageSize = ref({ width: 0, height: 0 })
const edgeHandles = ['n', 's', 'e', 'w']
const cornerHandles = ['nw', 'ne', 'sw', 'se']
const storage = typeof window !== 'undefined' && window ? window.localStorage : null
const initialSavedScale = loadSavedFloatingPanelScale(storage)
const preferredScale = ref(initialSavedScale)
const scale = ref(initialSavedScale ?? 1)
const scrollable = ref(false)
let drag
let resize
let observer
let placed = false
let fitRaf = 0

const readStageBounds = () => {
    const parent = panel.value?.parentElement
    if (!parent) return { width: 0, height: 0 }
    return { width: parent.clientWidth || 0, height: parent.clientHeight || 0 }
}
const readBaseSize = () => ({ width: FLOATING_PTZ_BASE_WIDTH, height: naturalHeight.value })
const measureNaturalHeight = () => {
    if (!props.visible) return
    const contentHeight = content.value?.offsetHeight || 0
    if (contentHeight <= 0) return
    const headerHeight = header.value?.offsetHeight || 24
    // Padding (12px * 2) + flex gap (24px) = 48px inside .floating-ptz-canvas
    const measured = headerHeight + 48 + contentHeight
    if (measured > 0 && Math.abs(measured - naturalHeight.value) > 0.5) naturalHeight.value = measured
}
const readDimensions = (targetScale = scale.value, stage = readStageBounds()) => {
    if (naturalHeight.value > 0) {
        return computeFloatingPanelDimensions(readBaseSize(), targetScale, stage)
    }
    return {
        scale: targetScale,
        panelWidth: panel.value?.offsetWidth || 0,
        panelHeight: panel.value?.offsetHeight || 0,
        canvasHeight: 0,
        scrollable: false,
    }
}
const readBounds = () => {
    const stage = readStageBounds()
    const dims = readDimensions(scale.value, stage)
    return {
        width: stage.width,
        height: stage.height,
        panelWidth: dims.panelWidth,
        panelHeight: dims.panelHeight,
    }
}
const syncStageSize = stage => {
    if (stage.width !== stageSize.value.width || stage.height !== stageSize.value.height) {
        stageSize.value = { width: stage.width, height: stage.height }
    }
}
const scaleLimits = computed(() => getFloatingPanelScaleLimits(stageSize.value, FLOATING_PTZ_BASE_WIDTH))
const scalePercent = computed(() => Math.round(scale.value * 100))
const minScalePercent = computed(() => Math.round(scaleLimits.value.min * 100))
const maxScalePercent = computed(() => Math.round(scaleLimits.value.max * 100))
const canZoomOut = computed(() => scale.value > scaleLimits.value.min + 0.005)
const canZoomIn = computed(() => scale.value < scaleLimits.value.max - 0.005)

const panelStyle = computed(() => {
    const style = {
        left: `${position.value.x}px`,
        top: `${position.value.y}px`,
        '--ptz-scale': String(scale.value),
    }
    if (naturalHeight.value > 0) {
        const dims = computeFloatingPanelDimensions(readBaseSize(), scale.value, stageSize.value)
        style.width = `${dims.panelWidth}px`
        style.height = `${dims.panelHeight}px`
        style.borderRadius = `${Math.max(8, Math.round(12 * dims.scale))}px`
    }
    return style
})
const canvasStyle = computed(() => {
    const dims = naturalHeight.value > 0
        ? computeFloatingPanelDimensions(readBaseSize(), scale.value, stageSize.value)
        : { scale: scale.value, canvasHeight: 0 }
    return {
        width: `${FLOATING_PTZ_BASE_WIDTH}px`,
        height: dims.canvasHeight > 0 ? `${dims.canvasHeight}px` : 'auto',
        transform: `scale(${dims.scale})`,
    }
})

const applyScale = (nextScale, { persist = false, anchorRightIfNearEdge = true } = {}) => {
    const stage = readStageBounds()
    syncStageSize(stage)
    const oldDims = readDimensions(scale.value, stage)
    const newDims = readDimensions(nextScale, stage)
    const clampedScale = clampFloatingPanelScale(newDims.scale, stage, FLOATING_PTZ_BASE_WIDTH)
    const finalDims = readDimensions(clampedScale, stage)
    const nearRight = anchorRightIfNearEdge && stage.width > 0 && stage.width - (position.value.x + oldDims.panelWidth) <= 16
    const nextX = nearRight ? position.value.x + oldDims.panelWidth - finalDims.panelWidth : position.value.x
    scale.value = clampedScale
    scrollable.value = finalDims.scrollable
    if (placed) {
        position.value = clampFloatingPanelPosition(
            { x: nextX, y: position.value.y },
            { width: stage.width, height: stage.height, panelWidth: finalDims.panelWidth, panelHeight: finalDims.panelHeight },
        )
    }
    if (persist) {
        preferredScale.value = clampedScale
        saveFloatingPanelScale(clampedScale, storage)
    }
}
const fit = () => {
    if (!props.visible || !drag || resizing.value) return
    measureNaturalHeight()
    const stage = readStageBounds()
    syncStageSize(stage)
    if (stage.width > 0 && stage.height > 0) {
        if (preferredScale.value != null) {
            scale.value = clampFloatingPanelScale(preferredScale.value, stage, FLOATING_PTZ_BASE_WIDTH)
        } else if (naturalHeight.value > 0) {
            scale.value = computeAutoFitPanelScale(stage, readBaseSize())
        }
    }
    const dims = readDimensions(scale.value, stage)
    scrollable.value = dims.scrollable
    const bounds = { width: stage.width, height: stage.height, panelWidth: dims.panelWidth, panelHeight: dims.panelHeight }
    if (!placed) {
        if (!bounds.width || !bounds.height || !bounds.panelWidth || !bounds.panelHeight) return
        position.value = clampFloatingPanelPosition({ x: bounds.width - bounds.panelWidth - 8, y: 8 }, bounds)
        placed = true
    } else drag.fit()
}
const scheduleFit = () => {
    if (!props.visible || resizing.value) return
    if (typeof requestAnimationFrame === 'function') {
        if (fitRaf) return
        fitRaf = requestAnimationFrame(() => {
            fitRaf = 0
            fit()
        })
    } else {
        fit()
    }
}
const startDrag = event => {
    if (!props.visible) return
    stopResize()
    fit()
    drag?.start(event)
}
const stopDrag = event => drag?.stop(event)
const moveByKey = event => { if (props.visible) drag?.moveByKey(event) }
const startResize = (direction, event) => {
    if (!props.visible) return
    stopDrag()
    measureNaturalHeight()
    syncStageSize(readStageBounds())
    resize?.start(direction, event)
}
const stopResize = event => resize?.stop(event)
const resizeByKey = event => {
    if (!props.visible) return
    stopDrag()
    measureNaturalHeight()
    syncStageSize(readStageBounds())
    resize?.resizeByKey(event)
}
const stepScale = direction => {
    if (!props.visible) return
    stopDrag()
    stopResize()
    measureNaturalHeight()
    const next = stepFloatingPanelScale(scale.value, direction, readStageBounds(), FLOATING_PTZ_BASE_WIDTH)
    applyScale(next, { persist: true })
}
const resetScale = () => {
    if (!props.visible) return
    stopDrag()
    stopResize()
    measureNaturalHeight()
    const stage = readStageBounds()
    const oneScale = clampFloatingPanelScale(1, stage, FLOATING_PTZ_BASE_WIDTH)
    const autoScale = computeAutoFitPanelScale(stage, readBaseSize())
    const target = Math.abs(scale.value - oneScale) > 0.005
        ? oneScale
        : autoScale < oneScale - 0.005
            ? autoScale
            : oneScale
    applyScale(target, { persist: true })
}
const close = () => { stopDrag(); stopResize(); emit('close') }

onMounted(() => {
    drag = createFloatingPanelDrag({
        readBounds,
        readPosition: () => position.value,
        writePosition: value => { position.value = value },
        eventTarget: window,
        onDragChange: value => { dragging.value = value },
    })
    resize = createFloatingPanelResize({
        readStageBounds,
        readBaseSize,
        readPosition: () => position.value,
        readScale: () => scale.value,
        writeState: ({ scale: nextScale, position: nextPosition }) => {
            const stage = readStageBounds()
            syncStageSize(stage)
            const dims = readDimensions(nextScale, stage)
            scale.value = dims.scale
            scrollable.value = dims.scrollable
            position.value = nextPosition
        },
        eventTarget: window,
        onResizeChange: value => { resizing.value = value },
        onResizeCommit: committedScale => {
            preferredScale.value = committedScale
            saveFloatingPanelScale(committedScale, storage)
        },
    })
    if (typeof ResizeObserver !== 'undefined') {
        observer = new ResizeObserver(scheduleFit)
        observer.observe(panel.value)
        if (panel.value?.parentElement) observer.observe(panel.value.parentElement)
        if (content.value) observer.observe(content.value)
    }
    window.addEventListener('resize', scheduleFit)
    fit()
})
watch(() => props.visible, visible => {
    if (!visible) {
        if (fitRaf && typeof cancelAnimationFrame === 'function') { cancelAnimationFrame(fitRaf); fitRaf = 0 }
        stopDrag()
        stopResize()
    }
    else nextTick(fit)
})
onBeforeUnmount(() => {
    if (fitRaf && typeof cancelAnimationFrame === 'function') { cancelAnimationFrame(fitRaf); fitRaf = 0 }
    drag?.destroy()
    resize?.destroy()
    observer?.disconnect()
    window.removeEventListener('resize', scheduleFit)
})
</script>

<style scoped>
.square-floating-ptz {
    position: absolute;
    pointer-events: auto;
    z-index: 20;
    width: 320px;
    max-width: max(0px, calc(100% - 16px));
    max-height: max(0px, calc(100% - 16px));
    box-sizing: border-box;
    overflow: hidden;
    border: 0;
    padding: 0;
    border-radius: 12px;
    background: #f0f4f9;
    box-shadow: 0 0 10px rgba(0, 0, 0, 0.08), 0 0 50px rgba(0, 0, 0, 0.2);
}
.square-floating-ptz.is-resizing {
    box-shadow: 0 0 0 1.5px rgba(34, 120, 255, 0.45), 0 0 10px rgba(0, 0, 0, 0.08), 0 0 50px rgba(0, 0, 0, 0.2);
}
.square-floating-ptz.is-resizing .floating-ptz-canvas {
    pointer-events: none;
    user-select: none;
}
.floating-ptz-canvas {
    width: 320px;
    box-sizing: border-box;
    display: flex;
    flex-direction: column;
    gap: 24px;
    padding: 12px;
    transform-origin: top left;
}
.floating-ptz-header { display: flex; flex: 0 0 24px; min-height: 0; align-items: center; gap: 6px; border-bottom: 0; background: transparent; }
.floating-ptz-handle { display: flex; flex: 1; align-items: center; gap: 0; min-width: 0; border: 0; padding: 0; background: transparent; color: #000; font: inherit; font-size: 18px; line-height: 24px; cursor: grab; user-select: none; touch-action: none; }
.floating-ptz-grip { display: none; }
.is-dragging .floating-ptz-handle { cursor: grabbing; }
.floating-ptz-scale-controls {
    flex: 0 0 auto;
    display: inline-flex;
    align-items: center;
    height: 24px;
    padding: 1px;
    gap: 1px;
    box-sizing: border-box;
    border-radius: 999px;
    background: rgba(34, 120, 255, 0.08);
    border: 1px solid rgba(34, 120, 255, 0.14);
}
.floating-ptz-scale-btn {
    width: 22px;
    height: 20px;
    padding: 0;
    border: 0;
    border-radius: 999px;
    background: transparent;
    color: #2278ff;
    display: inline-flex;
    align-items: center;
    justify-content: center;
    cursor: pointer;
    transition: background-color 0.15s ease;
}
.floating-ptz-scale-btn:hover:not(:disabled) { background: rgba(34, 120, 255, 0.14); }
.floating-ptz-scale-btn:disabled { opacity: 0.35; cursor: not-allowed; }
.floating-ptz-scale-reset {
    min-width: 40px;
    height: 20px;
    padding: 0 4px;
    border: 0;
    border-radius: 999px;
    background: transparent;
    color: #1d4ed8;
    font: inherit;
    font-size: 11px;
    font-weight: 600;
    line-height: 20px;
    font-variant-numeric: tabular-nums;
    cursor: pointer;
    transition: background-color 0.15s ease;
}
.floating-ptz-scale-reset:hover { background: rgba(34, 120, 255, 0.14); }
.floating-ptz-close { flex: 0 0 20px; width: 20px; height: 20px; padding: 0; display: flex; align-items: center; justify-content: center; border: 0; border-radius: 4px; background: transparent; cursor: pointer; }
.floating-ptz-close-icon { display: block; width: 12px; height: 12px; }
.floating-ptz-close:hover { background: #e8edf2; }
.floating-ptz-handle:focus-visible,
.floating-ptz-scale-btn:focus-visible,
.floating-ptz-scale-reset:focus-visible,
.floating-ptz-close:focus-visible,
.floating-ptz-resize-handle:focus-visible { outline: 2px solid #409eff; outline-offset: -2px; }
/* MasterGo 309:26907 — 面板 320 = 12 + 296 + 12，滚动条不得占用设计稿的 296 内容宽 */
.floating-ptz-body { flex: 1 1 auto; min-height: 0; overflow-x: hidden; overflow-y: auto; overscroll-behavior: contain; scrollbar-width: none; }
.floating-ptz-body::-webkit-scrollbar { width: 0; height: 0; }
.square-floating-ptz.is-scrollable .floating-ptz-body { scrollbar-width: thin; scrollbar-color: rgba(34, 120, 255, 0.28) transparent; }
.square-floating-ptz.is-scrollable .floating-ptz-body::-webkit-scrollbar { width: 4px; }
.square-floating-ptz.is-scrollable .floating-ptz-body::-webkit-scrollbar-thumb { background: rgba(34, 120, 255, 0.28); border-radius: 999px; }
.floating-ptz-content { width: 100%; display: block; }
.floating-ptz-body :deep(.ptz-control-panel) { width: 100%; height: auto; min-height: 0; box-sizing: border-box; overflow: visible; }
.floating-ptz-body :deep(.ptz-control-panel) { background: transparent; border: 0; box-shadow: none; }
.floating-ptz-body :deep(.ptz-control-panel--square) { padding: 0; gap: 20px; border-radius: 0; }
.floating-ptz-body :deep(.ptz-title) { display: none; }
.floating-ptz-body :deep(.function-section),.floating-ptz-body :deep(.zoom-wrapper),.floating-ptz-body :deep(.zoom-control-area) { width: 100%; min-width: 0; }
.floating-ptz-body :deep(.zoom-background-container),.floating-ptz-body :deep(.control-layout),.floating-ptz-body :deep(.function-grid),.floating-ptz-body :deep(.function-buttons-container) { width: 100%; max-width: 100%; min-width: 0; box-sizing: border-box; }
.floating-ptz-body :deep(.ptz-section),.floating-ptz-body :deep(.ptz-wrapper),.floating-ptz-body :deep(.ptz-control-area),.floating-ptz-body :deep(.ptz-circle-container) { width: 100%; min-width: 0; }
.floating-ptz-body :deep(.ptz-outer-ring) { width: min(240px, 100%); height: auto; aspect-ratio: 1; }

.floating-ptz-resize-handle {
    position: absolute;
    z-index: 30;
    touch-action: none;
    user-select: none;
    background: transparent;
    transition: background-color 0.15s ease, color 0.15s ease;
}
.floating-ptz-resize-handle.is-edge.is-n { top: 0; left: 12px; right: 12px; height: 7px; cursor: ns-resize; }
.floating-ptz-resize-handle.is-edge.is-s { bottom: 0; left: 12px; right: 12px; height: 7px; cursor: ns-resize; }
.floating-ptz-resize-handle.is-edge.is-e { right: 0; top: 12px; bottom: 12px; width: 7px; cursor: ew-resize; }
.floating-ptz-resize-handle.is-edge.is-w { left: 0; top: 12px; bottom: 12px; width: 7px; cursor: ew-resize; }
.floating-ptz-resize-handle.is-corner { width: 14px; height: 14px; z-index: 31; }
.floating-ptz-resize-handle.is-corner.is-nw { top: 0; left: 0; cursor: nwse-resize; }
.floating-ptz-resize-handle.is-corner.is-ne { top: 0; right: 0; cursor: nesw-resize; }
.floating-ptz-resize-handle.is-corner.is-sw { bottom: 0; left: 0; cursor: nesw-resize; }
.floating-ptz-resize-handle.is-corner.is-se {
    bottom: 0;
    right: 0;
    cursor: nwse-resize;
    display: flex;
    align-items: flex-end;
    justify-content: flex-end;
    padding: 2px;
    box-sizing: border-box;
    color: rgba(34, 120, 255, 0.45);
}
.floating-ptz-resize-grip { display: block; width: 10px; height: 10px; pointer-events: none; }
.floating-ptz-resize-handle:hover { background: rgba(34, 120, 255, 0.22); }
.floating-ptz-resize-handle.is-corner.is-se:hover,
.floating-ptz-resize-handle.is-corner.is-se:focus-visible,
.square-floating-ptz.is-resizing .floating-ptz-resize-handle.is-corner.is-se {
    color: #2278ff;
    background: rgba(34, 120, 255, 0.14);
}
@media (prefers-reduced-motion: reduce) {
    .floating-ptz-scale-btn,
    .floating-ptz-scale-reset,
    .floating-ptz-resize-handle {
        transition: none;
    }
}
</style>
