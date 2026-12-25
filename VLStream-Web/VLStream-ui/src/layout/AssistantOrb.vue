<template>
    <Teleport :to="portal">
        <Transition name="vls-compact-shell">
            <div v-show="visible" ref="surface" class="assistant-capsule"
                :class="[`is-${compactMode}`, { 'is-dragging-card': isDragging, 'is-ready': orbState === 'ready' }]"
                :style="capsuleStyle" role="group" :aria-label="tp('VLS 业务助手')"
                @pointerdown="onPointerDown" @pointerenter="emit('prefetch')" @focusin="emit('prefetch')">
                <button type="button" class="capsule-grip" data-drag-handle :aria-label="tp('移动助手')"
                    :title="tp('移动助手')" :tabindex="isOrb ? -1 : 0" :aria-hidden="isOrb ? 'true' : null"
                    @keydown="moveWithKeyboard">
                    <span aria-hidden="true" />
                </button>
                <button ref="pearlButton" type="button" class="capsule-pearl"
                    :aria-label="pearlAriaLabel" :title="pearlAriaLabel"
                    :aria-haspopup="isOrb && orbState !== 'ready' ? null : 'dialog'"
                    :aria-expanded="expanded" aria-controls="vls-business-assistant"
                    @click="onPearlClick" @keydown="onPearlKeydown">
                    <AssistantPearl :state="orbState" />
                    <span v-if="orbState === 'ready'" class="pearl-unread-dot" aria-hidden="true" />
                </button>
                <div class="capsule-body" :inert="isOrb ? '' : null">
                    <button v-if="videoLabel" type="button" class="capsule-video" @click="emit('open-panel', $event)">{{ videoLabel }}</button>
                    <input ref="inputRef" type="text" class="capsule-input" :value="modelValue" :placeholder="placeholder"
                        :aria-label="tp(videoLabel ? '询问当前画面' : '输入业务问题')" :tabindex="isOrb ? -1 : 0" :maxlength="videoLabel ? 500 : 1000" autocomplete="off"
                        enterkeyhint="send" @input="emit('update:modelValue', $event.target.value)"
                        @keydown.enter="enter" @keydown.esc.stop.prevent="emit('minimize-orb')" />
                    <button type="button" class="capsule-minimize" :tabindex="isOrb ? -1 : 0"
                        :aria-label="tp('最小化为悬浮球')" :title="tp('最小化为悬浮球')"
                        @click="emit('minimize-orb')">
                        <el-icon aria-hidden="true"><Minus /></el-icon>
                    </button>
                    <button ref="expandButton" type="button" class="capsule-expand" :tabindex="isOrb ? -1 : 0"
                        :aria-label="tp('展开对话')" :title="tp('展开对话')" aria-haspopup="dialog"
                        :aria-expanded="expanded" aria-controls="vls-business-assistant"
                        @click="emit('open-panel', $event)">
                        <el-icon class="expand-glyph" aria-hidden="true"><TopRight /></el-icon>
                        <el-icon class="expand-glyph" aria-hidden="true"><BottomLeft /></el-icon>
                    </button>
                    <button type="button" class="capsule-send" :tabindex="isOrb ? -1 : 0"
                        :disabled="pending || !modelValue.trim()" :aria-label="tp('发送问题')" :title="tp('发送问题')"
                        @click="send">
                        <el-icon aria-hidden="true"><Top /></el-icon>
                    </button>
                </div>
            </div>
        </Transition>
    </Teleport>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, shallowRef } from 'vue'
import { BottomLeft, Minus, Top, TopRight } from '@element-plus/icons-vue'
import AssistantPearl from './AssistantPearl.vue'
import { translatePhrase as tp } from '@/i18n'
import {
    anchorFromRect,
    computeAnchoredPosition,
    exceedsDragThreshold,
    snapOrbPosition,
} from '@/utils/assistantShellState.mjs'

const props = defineProps({
    visible: { type: Boolean, default: true },
    expanded: Boolean,
    compactMode: { type: String, default: 'capsule' },
    orbState: { type: String, default: 'idle' },
    anchor: { type: Object, default: null },
    modelValue: { type: String, default: '' },
    videoLabel: { type: String, default: '' },
    placeholder: { type: String, default: '' },
    pending: Boolean,
})
const emit = defineEmits([
    'update:modelValue',
    'update:anchor',
    'activate-orb',
    'open-panel',
    'minimize-orb',
    'submit',
    'prefetch',
])

const portal = shallowRef(document.fullscreenElement || document.body)
const surface = ref(null)
const pearlButton = ref(null)
const inputRef = ref(null)
const expandButton = ref(null)
const vw = ref(typeof window === 'undefined' ? 1440 : window.innerWidth)
const vh = ref(typeof window === 'undefined' ? 900 : window.innerHeight)
const isDragging = ref(false)
const dragPosition = ref(null)
let cleanupPointer = null
let suppressClick = false

const isOrb = computed(() => props.compactMode === 'orb')
const pearlAriaLabel = computed(() => {
    if (props.orbState === 'ready') return tp('有新回复，点击查看')
    if (isOrb.value) return tp('展开快捷输入')
    return tp('VLS 业务助手')
})

const targetDimensions = computed(() => {
    const gutter = 16
    if (isOrb.value) return { width: 54, height: 54, gutter }
    return { width: Math.min(564, Math.max(260, vw.value - gutter * 2)), height: 54, gutter }
})

const anchoredPos = computed(() =>
    computeAnchoredPosition(props.anchor, {
        width: targetDimensions.value.width,
        height: targetDimensions.value.height,
        vw: vw.value,
        vh: vh.value,
        gutter: targetDimensions.value.gutter,
        bottomMargin: 24,
    })
)

const capsuleStyle = computed(() => {
    const pos = dragPosition.value || anchoredPos.value
    return {
        width: `${targetDimensions.value.width}px`,
        left: `${pos.left}px`,
        top: `${pos.top}px`,
    }
})

function consumeSuppressedClick() {
    if (!suppressClick) return false
    suppressClick = false
    return true
}

function onPearlClick(event) {
    if (consumeSuppressedClick()) {
        event.preventDefault()
        event.stopPropagation()
        return
    }
    if (isOrb.value) emit('activate-orb', event)
    else emit('open-panel', event)
}

function onPearlKeydown(event) {
    if (!isOrb.value) return
    if (event.key === 'Home' || event.key.startsWith('Arrow')) moveWithKeyboard(event)
}

function onPointerDown(event) {
    if (event.button !== 0 || !surface.value) return
    if (!isOrb.value) {
        if (!event.target.closest('[data-drag-handle]')) return
        event.preventDefault()
    }
    cleanupPointer?.()
    const startX = event.clientX
    const startY = event.clientY
    const startRect = surface.value.getBoundingClientRect()
    const gutter = 16
    let moved = false

    const onMove = moveEvent => {
        if (!moved && !exceedsDragThreshold(startX, startY, moveEvent.clientX, moveEvent.clientY, 5)) return
        if (!moved) {
            moved = true
            isDragging.value = true
        }
        const maxLeft = Math.max(gutter, vw.value - startRect.width - gutter)
        const maxTop = Math.max(gutter, vh.value - startRect.height - gutter)
        const left = Math.min(Math.max(Math.round(startRect.left + moveEvent.clientX - startX), gutter), maxLeft)
        const top = Math.min(Math.max(Math.round(startRect.top + moveEvent.clientY - startY), gutter), maxTop)
        dragPosition.value = { left, top }
    }

    const onEnd = () => {
        cleanupPointer?.()
        cleanupPointer = null
        if (!moved || !dragPosition.value) {
            isDragging.value = false
            dragPosition.value = null
            return
        }
        suppressClick = true
        setTimeout(() => { suppressClick = false }, 0)
        const raw = dragPosition.value
        const finalPos = isOrb.value
            ? snapOrbPosition({
                left: raw.left,
                top: raw.top,
                width: startRect.width,
                height: startRect.height,
                vw: vw.value,
                vh: vh.value,
                gutter,
                snapThreshold: 48,
            })
            : raw
        isDragging.value = false
        dragPosition.value = null
        emit(
            'update:anchor',
            anchorFromRect(
                { left: finalPos.left, top: finalPos.top, width: startRect.width, height: startRect.height },
                { vw: vw.value, vh: vh.value, gutter, snapThreshold: 48 }
            )
        )
    }

    cleanupPointer = () => {
        window.removeEventListener('pointermove', onMove)
        window.removeEventListener('pointerup', onEnd)
        window.removeEventListener('pointercancel', onEnd)
        window.removeEventListener('blur', onEnd)
    }
    window.addEventListener('pointermove', onMove)
    window.addEventListener('pointerup', onEnd)
    window.addEventListener('pointercancel', onEnd)
    window.addEventListener('blur', onEnd)
}

function send() {
    if (!props.pending && props.modelValue.trim()) emit('submit')
}
function enter(event) {
    if (event.isComposing || event.keyCode === 229) return
    event.preventDefault()
    event.stopPropagation()
    send()
}
function moveWithKeyboard(event) {
    const element = surface.value
    if (!element) return
    if (event.key === 'Home') {
        emit('update:anchor', null)
    } else {
        const offset = { ArrowLeft: [-20, 0], ArrowRight: [20, 0], ArrowUp: [0, -20], ArrowDown: [0, 20] }[event.key]
        if (!offset) return
        const rect = element.getBoundingClientRect()
        const gutter = 16
        const left = Math.min(Math.max(rect.left + offset[0], gutter), Math.max(gutter, vw.value - rect.width - gutter))
        const top = Math.min(Math.max(rect.top + offset[1], gutter), Math.max(gutter, vh.value - rect.height - gutter))
        emit(
            'update:anchor',
            anchorFromRect(
                { left, top, width: rect.width, height: rect.height },
                { vw: vw.value, vh: vh.value, gutter, snapThreshold: 48 }
            )
        )
    }
    event.preventDefault()
    event.stopPropagation()
}
function focus() {
    if (isOrb.value) pearlButton.value?.focus({ preventScroll: true })
    else expandButton.value?.focus({ preventScroll: true })
}
function focusInput() {
    inputRef.value?.focus({ preventScroll: true })
}
function getRect() {
    return surface.value?.getBoundingClientRect?.() || null
}
function syncPortal() {
    portal.value = document.fullscreenElement || document.body
}
function syncViewport() {
    vw.value = window.innerWidth
    vh.value = window.innerHeight
}
defineExpose({ focus, focusInput, getRect })
onMounted(() => {
    syncViewport()
    window.addEventListener('resize', syncViewport, { passive: true })
    document.addEventListener('fullscreenchange', syncPortal)
})
onBeforeUnmount(() => {
    cleanupPointer?.()
    window.removeEventListener('resize', syncViewport)
    document.removeEventListener('fullscreenchange', syncPortal)
})
</script>

<style scoped>
.capsule-video { flex: none; margin-right: 5px; padding: 3px 7px; border: 0; border-radius: 7px; color: #3154ba; background: #edf3ff; font-size: 12px; cursor: pointer; }
.assistant-capsule {
    position: fixed;
    z-index: 2099;
    box-sizing: border-box;
    display: flex;
    align-items: center;
    gap: 4px;
    height: 54px;
    padding: 5px 7px 5px 8px;
    border: 1px solid rgb(42 51 77 / 12%);
    border-radius: 999px;
    background: rgb(255 255 255 / 95%);
    box-shadow:
        inset 0 1px 0 rgb(255 255 255 / 92%),
        0 8px 28px rgb(22 33 55 / 12%),
        0 2px 6px rgb(22 33 55 / 5%);
    -webkit-backdrop-filter: blur(18px);
    backdrop-filter: blur(18px);
    color: #29313d;
    overflow: hidden;
    transition:
        width 0.36s cubic-bezier(0.22, 1, 0.36, 1),
        left 0.36s cubic-bezier(0.22, 1, 0.36, 1),
        top 0.32s cubic-bezier(0.22, 1, 0.36, 1),
        padding 0.3s cubic-bezier(0.22, 1, 0.36, 1),
        border-color 0.24s ease,
        box-shadow 0.28s ease,
        transform 0.26s cubic-bezier(0.22, 1, 0.36, 1);
}

.assistant-capsule.is-dragging-card {
    transition: box-shadow 0.2s ease, transform 0.2s ease;
    box-shadow:
        inset 0 1px 0 rgb(255 255 255 / 95%),
        0 14px 36px rgb(22 33 55 / 18%),
        0 4px 10px rgb(22 33 55 / 8%);
}

.assistant-capsule.is-orb {
    gap: 0;
    padding: 5px;
    background: rgb(255 255 255 / 92%);
    border-color: rgb(15 23 42 / 10%);
    box-shadow:
        inset 0 1px 0 rgb(255 255 255 / 95%),
        0 6px 20px rgb(15 23 42 / 10%),
        0 2px 6px rgb(15 23 42 / 5%);
}

.assistant-capsule.is-orb:hover:not(.is-dragging-card) {
    transform: translateY(-2px);
    border-color: rgb(15 23 42 / 16%);
    box-shadow:
        inset 0 1px 0 white,
        0 10px 26px rgb(15 23 42 / 14%),
        0 2px 8px rgb(15 23 42 / 6%);
}

.assistant-capsule.is-ready {
    border-color: rgb(16 185 129 / 38%);
}

.assistant-capsule:focus-within {
    border-color: #9cb4e8;
    box-shadow:
        inset 0 1px 0 white,
        0 10px 30px rgb(52 105 232 / 15%),
        0 2px 6px rgb(22 33 55 / 6%);
}

.assistant-capsule button {
    position: relative;
    display: grid;
    place-items: center;
    flex: none;
    padding: 0;
    height: 38px;
    border: 0;
    border-radius: 50%;
    background: transparent;
    color: inherit;
    cursor: pointer;
    transition: background-color 0.2s ease, color 0.2s ease, transform 0.2s ease;
}

.assistant-capsule button:focus-visible {
    outline: 2px solid var(--el-color-primary, #4679e8);
    outline-offset: 1px;
}

.assistant-capsule .capsule-grip {
    width: 20px;
    max-width: 20px;
    cursor: grab;
    touch-action: none;
    opacity: 1;
    transition:
        max-width 0.28s cubic-bezier(0.22, 1, 0.36, 1),
        width 0.28s cubic-bezier(0.22, 1, 0.36, 1),
        opacity 0.2s ease;
}

.assistant-capsule.is-orb .capsule-grip {
    width: 0;
    max-width: 0;
    opacity: 0;
    pointer-events: none;
    overflow: hidden;
}

.assistant-capsule.is-dragging-card .capsule-grip,
.assistant-capsule.is-orb.is-dragging-card .capsule-pearl {
    cursor: grabbing;
}

.capsule-grip span {
    width: 10px;
    height: 16px;
    background: radial-gradient(circle, #c5cdd7 1.25px, transparent 1.65px) left top / 5px 5px;
}

.capsule-pearl {
    width: 38px;
    height: 38px;
    touch-action: none;
    transition: width 0.3s cubic-bezier(0.22, 1, 0.36, 1), height 0.3s cubic-bezier(0.22, 1, 0.36, 1);
}

.assistant-capsule.is-orb .capsule-pearl {
    width: 42px;
    height: 42px;
}

.capsule-pearl .vls-assistant-pearl {
    --pearl-size: 32px;
    display: block;
    transition:
        width 0.3s cubic-bezier(0.22, 1, 0.36, 1),
        height 0.3s cubic-bezier(0.22, 1, 0.36, 1);
}

.assistant-capsule.is-orb .capsule-pearl .vls-assistant-pearl {
    --pearl-size: 36px;
}

.pearl-unread-dot {
    position: absolute;
    top: 2px;
    right: 2px;
    width: 10px;
    height: 10px;
    border-radius: 50%;
    background: linear-gradient(135deg, #34d399, #06b6d4);
    box-shadow: 0 0 0 2px white, 0 2px 6px rgb(16 185 129 / 45%);
    pointer-events: none;
}

.capsule-body {
    display: flex;
    align-items: center;
    gap: 3px;
    flex: 1;
    min-width: 0;
    height: 100%;
    opacity: 1;
    transform: translateX(0);
    transition:
        opacity 0.22s ease,
        transform 0.28s cubic-bezier(0.22, 1, 0.36, 1),
        max-width 0.32s cubic-bezier(0.22, 1, 0.36, 1);
}

.assistant-capsule.is-orb .capsule-body {
    flex: 0 0 0;
    max-width: 0;
    opacity: 0;
    transform: translateX(8px);
    pointer-events: none;
    overflow: hidden;
}

.capsule-input {
    flex: 1;
    min-width: 0;
    height: 100%;
    margin: 0 3px;
    padding: 0 2px;
    color: inherit;
    font: inherit;
    font-size: 14px;
    line-height: normal;
    text-overflow: ellipsis;
    border: 0;
    outline: 0;
    background: transparent;
}

.capsule-input::placeholder {
    color: #788293;
    opacity: 1;
}

.assistant-capsule .capsule-minimize,
.assistant-capsule .capsule-expand {
    width: 32px;
    height: 32px;
    color: #727b89;
}

.capsule-minimize:hover,
.capsule-expand:hover {
    background: #f2f5fa;
    color: #29313d;
}

.capsule-minimize .el-icon {
    font-size: 14px;
}

.capsule-expand .expand-glyph {
    position: absolute;
    font-size: 11px;
}

.expand-glyph:first-child {
    top: 8px;
    right: 7px;
}

.expand-glyph:last-child {
    bottom: 8px;
    left: 7px;
}

.assistant-capsule .capsule-send {
    width: 38px;
    height: 38px;
    background: var(--el-color-primary, #3469e8);
    color: white;
    font-size: 19px;
}

.assistant-capsule .capsule-send:hover:not(:disabled) {
    transform: scale(1.04);
    background: #295ad6;
}

.assistant-capsule .capsule-send:disabled {
    background: #f0f3f7;
    color: #9aa3b0;
    cursor: default;
}

html.dark .assistant-capsule {
    background: rgb(29 32 41 / 94%);
    border-color: rgb(255 255 255 / 12%);
    box-shadow:
        inset 0 1px 0 rgb(255 255 255 / 8%),
        0 10px 30px rgb(0 0 0 / 38%);
    color: #eef2fa;
}

html.dark .capsule-input::placeholder {
    color: #9ba5b7;
}

html.dark .capsule-minimize:hover,
html.dark .capsule-expand:hover {
    background: #333845;
    color: #f1f3fa;
}

html.dark .assistant-capsule .capsule-send:disabled {
    background: #2b303c;
    color: #6f788a;
}

html.dark .pearl-unread-dot {
    box-shadow: 0 0 0 2px #1d2029, 0 2px 6px rgb(16 185 129 / 55%);
}

.vls-compact-shell-enter-active {
    transition:
        opacity 0.24s cubic-bezier(0.22, 1, 0.36, 1),
        transform 0.28s cubic-bezier(0.22, 1, 0.36, 1);
}

.vls-compact-shell-leave-active {
    transition:
        opacity 0.18s cubic-bezier(0.4, 0, 0.2, 1),
        transform 0.2s cubic-bezier(0.4, 0, 0.2, 1);
}

.vls-compact-shell-enter-from,
.vls-compact-shell-leave-to {
    opacity: 0;
    transform: scale(0.88) translateY(10px);
}

@media (max-width: 480px) {
    .assistant-capsule:not(.is-orb) {
        gap: 2px;
        padding-inline-start: 6px;
    }
    .assistant-capsule:not(.is-orb) .capsule-grip {
        width: 17px;
        max-width: 17px;
    }
    .capsule-input {
        font-size: 16px;
    }
}

@media (prefers-reduced-motion: reduce) {
    .assistant-capsule,
    .assistant-capsule button,
    .assistant-capsule .capsule-grip,
    .capsule-pearl,
    .capsule-body,
    .vls-compact-shell-enter-active,
    .vls-compact-shell-leave-active {
        transition: none !important;
    }
}
</style>
