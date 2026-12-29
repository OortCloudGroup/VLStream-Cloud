<template>
    <section class="scene-workspace" :data-theme="theme" :aria-label="$tp(mode === 'bim' ? 'BIM视图' : '拓扑视图')">
        <div ref="studio" class="scene-studio">
            <section class="scene-stage">
                <div class="stage-canvas" :class="{ generating: phase === 'generating' }">
                    <VideoSquareGeneratedPage v-if="usePage" :scene="pageScene" :devices="devices" :draft="draft"
                        :active="active && visible" :theme="theme" :preview-id="point?.key || null" :toolbar-inset="toolbarInset"
                        @select="openPreview" @denied="onDenied" @close-preview="point = null" @runtime-error="onRuntimeError" />
                    <VideoSquareScenePage v-else class="legacy-page" :block="shown.page || defaultPage" @select="openPreview">
                        <template #canvas>
                            <VideoSquareTopology v-if="mode === 'topology' && shown.nodes?.length" :scene="shown" :device-map="deviceMap"
                                :selected="point?.key" @select="openPreview" />
                            <VideoSquareBim v-else-if="mode === 'bim' && shown.buildings?.length" :scene="shown" :device-map="deviceMap"
                                :selected="point?.key" @select="openPreview" @clear="point = null" />
                        </template>
                        <template #preview><span /></template>
                    </VideoSquareScenePage>
                    <Transition name="toast">
                        <div v-if="toast" class="stage-toast" role="status">{{ $tp(toast) }}</div>
                    </Transition>
                </div>
            </section>
            <Teleport :to="portal">
            <Transition name="scene-card">
                <aside v-if="panelOpen" ref="panelEl" :id="panelId" class="chat-panel" :class="{ 'is-dragging-card': isDragging }"
                    :data-theme="theme" :style="panelStyle" role="dialog" :aria-labelledby="panelId + '-title'" @keydown.esc.stop="closeOnEscape">
                    <header class="chat-head" data-drag-handle :title="$tp('拖动可全局移动 · 双击恢复默认位置')"
                        @pointerdown="onHeaderPointerDown" @dblclick="onHeaderDblClick">
                        <span class="drag-grip" aria-hidden="true" />
                        <span class="assistant-orb" :class="{ busy }" aria-hidden="true"><MagicStick /></span>
                        <div class="chat-title">
                            <div class="chat-title-row">
                                <h3 :id="panelId + '-title'">{{ $tp('场景助手') }}</h3>
                                <span class="brand-badge" data-i18n-ignore>OortCloud</span>
                                <span v-if="saved" class="rev-badge" :title="$tp('版本')">v{{ revision }}</span>
                            </div>
                            <div class="chat-meta">
                                <span class="scene-status" :class="statusTone" aria-live="polite"><i aria-hidden="true" />{{ $tp(status) }}</span>
                            </div>
                        </div>
                        <div class="stage-actions">
                            <button v-if="undoCount" type="button" class="undo-pill" :disabled="busy" :title="$tp('回退到上一版')"
                                :aria-label="$tp('回退到上一版')" @click="undoLast">
                                <RefreshLeft aria-hidden="true" />
                                <span class="undo-divider" aria-hidden="true" />
                                <span class="undo-count">{{ undoCount }}</span>
                            </button>
                            <button type="button" class="icon-button" :title="$tp(theme === 'dark' ? '切换到白天模式' : '切换到夜间模式')"
                                :aria-label="$tp(theme === 'dark' ? '切换到白天模式' : '切换到夜间模式')" @click="toggleTheme">
                                <component :is="theme === 'dark' ? Sunny : Moon" aria-hidden="true" />
                            </button>
                            <button type="button" class="icon-button" :title="$tp(fullscreen ? '退出全屏' : '全屏')" :aria-label="$tp(fullscreen ? '退出全屏' : '全屏')"
                                @click="toggleFullscreen"><FullScreen aria-hidden="true" /></button>
                            <button type="button" class="icon-button dismiss" :aria-label="$tp('收起对话')" :title="$tp('收起对话')" :aria-controls="panelId"
                                :aria-expanded="panelOpen" @click="closePanel()"><Close aria-hidden="true" /></button>
                        </div>
                    </header>
                    <div class="chat-subbar">
                        <div class="subbar-left">
                            <span class="mode-pill"><i aria-hidden="true" />{{ $tp(mode === 'bim' ? 'BIM视图' : '拓扑视图') }}</span>
                            <button v-if="hasCustomPosition" type="button" class="reset-pos-pill" :title="$tp('重置窗口位置')"
                                :aria-label="$tp('重置窗口位置')" @click="resetPanelPosition">
                                <Aim aria-hidden="true" /><span>{{ $tp('复位') }}</span>
                            </button>
                        </div>
                        <button ref="restorePillBtn" type="button" class="restore-pill" :disabled="!saved || busy || needsReload"
                            @click="requestRestoreDefault">
                            <Refresh aria-hidden="true" /><span>{{ $tp('恢复默认布局') }}</span>
                        </button>
                    </div>
                    <Transition name="sw-pos-toast">
                        <div v-if="positionToast" class="position-toast" role="status" aria-live="polite">
                            <Aim aria-hidden="true" /><span>{{ $tp(positionToast) }}</span>
                        </div>
                    </Transition>
                    <div ref="thread" class="chat-thread" @scroll="trackScroll">
                        <div v-if="!messages.length && phase !== 'loading'" class="starter">
                            <h4>{{ $tp(mode === 'bim' ? '描述你想要的三维场景' : '描述你想要的拓扑页面') }}</h4>
                            <p>{{ $tp('用自然语言决定页面长什么样、点击后发生什么。生成后可以继续对话，在当前页面上修改。') }}</p>
                            <button v-for="example in starters" :key="example" type="button" class="starter-card" @click="useSuggestion(example)">
                                <span>{{ $tp(example) }}</span><TopRight aria-hidden="true" />
                            </button>
                        </div>
                        <div class="chat-log" role="log" :aria-label="$tp('场景对话')" aria-live="polite" aria-relevant="additions text">
                            <article v-for="message in messages" :key="message.id" class="message" :class="[message.role, message.state]">
                                <div v-if="message.role === 'user'" class="bubble" data-i18n-ignore>{{ message.text }}</div>
                                <div v-else-if="message.role === 'system'" class="system-line">
                                    <RefreshLeft aria-hidden="true" />{{ $tp(message.text) }}
                                    <strong v-if="message.title" data-i18n-ignore>{{ message.title }}</strong>
                                </div>
                                <div v-else-if="message.state === 'pending'" class="card pending">
                                    <div class="card-head"><span class="spinner" aria-hidden="true" />{{ progressLabel(message.progress) }}
                                        <span class="elapsed">{{ Math.max(0, Math.round((now - message.progress.started) / 1000)) }}s</span></div>
                                    <p v-if="message.progress.notice" class="card-note" data-i18n-ignore>{{ message.progress.notice }}</p>
                                    <pre v-if="message.progress.tail" class="code-tail" aria-hidden="true">{{ message.progress.tail }}</pre>
                                    <div class="progress-track" aria-hidden="true"><i /></div>
                                </div>
                                <div v-else-if="message.state === 'issue'" class="card issue" role="alert">
                                    <div class="card-head"><Warning aria-hidden="true" />{{ $tp('页面运行时出现问题') }}<span class="count">{{ message.errors.length }}</span></div>
                                    <ul>
                                        <li v-for="(item, index) in message.errors.slice(0, 3)" :key="index">
                                            <span data-i18n-ignore>{{ item.message }}</span>
                                            <code v-if="item.code" data-i18n-ignore>{{ $tp('第 {line} 行', { line: item.line }) }}：{{ item.code.split('\n')[Math.min(1, item.code.split('\n').length - 1)] }}</code>
                                        </li>
                                    </ul>
                                    <div class="card-actions">
                                        <button type="button" class="primary" :disabled="busy" @click="repair(message)"><MagicStick aria-hidden="true" />{{ $tp('一键修复') }}</button>
                                        <button v-if="undoCount" type="button" :disabled="busy" @click="undoLast"><RefreshLeft aria-hidden="true" />{{ $tp('回退到上一版') }}</button>
                                    </div>
                                </div>
                                <div v-else class="card" :class="message.state">
                                    <div class="card-head">
                                        <component :is="message.state === 'saved' ? CircleCheck : Warning" aria-hidden="true" />{{ $tp(message.text) }}
                                    </div>
                                    <strong v-if="message.title" class="result-title" data-i18n-ignore>{{ message.title }}</strong>
                                    <div v-if="message.meta" class="meta">
                                        <span v-if="message.meta.edit">{{ message.meta.edit === 'patch' ? $tp('局部修改 {count} 处', { count: message.meta.edits || 1 }) : $tp('整页生成') }}</span>
                                        <span v-if="message.meta.model" data-i18n-ignore>{{ message.meta.model }}</span>
                                        <span v-if="message.meta.seconds">{{ message.meta.seconds }}s</span>
                                    </div>
                                    <div v-if="message.state === 'failed' && message.retry" class="card-actions">
                                        <button type="button" :disabled="busy" @click="retryMessage(message)">{{ $tp('重试') }}</button>
                                    </div>
                                </div>
                            </article>
                        </div>
                    </div>
                    <div class="chat-composer">
                        <div v-if="saved && phase === 'ready'" class="chips">
                            <button v-for="chip in followUps" :key="chip" type="button" @click="useSuggestion(chip)">{{ $tp(chip) }}</button>
                        </div>
                        <p v-if="error" class="notice error" role="alert">{{ $tp(error) }}</p>
                        <button v-if="needsReload" type="button" class="retry" @click="load">{{ $tp('重新载入') }}</button>
                        <p v-if="catalogError" class="notice" role="status">{{ $tp('设备目录暂不可用，已有视图仍可查看。') }}</p>
                        <p v-if="modelError" class="notice error" role="alert">{{ $tp(modelError) }}</p>
                        <div v-if="selectedCandidateIds !== null" class="device-confirmation">
                            <label>{{ $tp('确认本次加入场景的设备') }}
                                <el-select v-model="selectedCandidateIds" multiple filterable collapse-tags :teleported="false"
                                    :multiple-limit="80" :placeholder="$tp('请选择设备')" :aria-label="$tp('确认本次加入场景的设备')">
                                    <el-option v-for="device in devices" :key="device.id" :value="device.id"
                                        :label="device.deviceName + ' · ' + device.id" />
                                </el-select>
                            </label>
                            <button type="button" @click="cancelTransferredDraft">{{ $tp('取消草稿') }}</button>
                        </div>
                        <form class="composer" :class="{ 'is-fresh': fresh }" @submit.prevent="submit()">
                            <textarea ref="field" v-model="prompt" maxlength="2000" rows="3" :aria-label="$tp('视图描述')"
                                :placeholder="$tp(fresh ? '描述要从头设计的新页面…' : saved ? '描述想增加的功能，或修改当前画面…' : '输入场景描述…')" @keydown="composerKeys" />
                            <div v-click-outside="closeToolMenu" class="composer-tools">
                                <div class="composer-tools-left">
                                    <button v-if="saved" type="button" class="tool-pill fresh-toggle" :aria-pressed="fresh" :disabled="busy"
                                        :title="$tp('下一次生成不参考当前页面，当前页面仍可回退')" @click="toggleFresh">
                                        <i class="pill-dot" aria-hidden="true" />
                                        <DocumentAdd aria-hidden="true" />
                                        <span>{{ $tp('新页面') }}</span>
                                    </button>
                                    <button v-if="devices.length && selectedCandidateIds === null" type="button" class="tool-pill camera-trigger"
                                        :title="$tp('插入摄像头')" :aria-label="$tp('插入摄像头')" aria-haspopup="listbox"
                                        :aria-expanded="openToolMenu === 'camera'" :disabled="busy" @click="toggleToolMenu('camera')">
                                        <VideoCamera aria-hidden="true" />
                                        <span>{{ $tp('插入摄像头') }}</span>
                                        <ArrowDown class="picker-chevron" :class="{ 'is-open': openToolMenu === 'camera' }" aria-hidden="true" />
                                    </button>
                                    <button v-if="modelError && !choices" type="button" class="tool-pill retry-pill" @click="loadModels">
                                        <RefreshLeft aria-hidden="true" />
                                        <span>{{ $tp('重新读取模型') }}</span>
                                    </button>
                                    <button v-else type="button" class="tool-pill model-trigger"
                                        :class="{ 'is-open': openToolMenu === 'model', 'is-loading': loadingModels }"
                                        :title="modelLabel" :aria-label="$tp('本次生成模型')" aria-haspopup="listbox"
                                        :aria-expanded="openToolMenu === 'model'" :disabled="busy || !choices || loadingModels"
                                        @click="toggleToolMenu('model')">
                                        <Cpu aria-hidden="true" />
                                        <span class="model-name" data-i18n-ignore>{{ modelLabel || $tp('正在读取模型') }}</span>
                                        <ArrowDown class="picker-chevron" :class="{ 'is-open': openToolMenu === 'model' }" aria-hidden="true" />
                                    </button>
                                </div>
                                <Transition name="sw-popover">
                                    <div v-if="openToolMenu === 'model' && choices" class="tool-popover" role="listbox" :aria-label="$tp('本次生成模型')">
                                        <div class="popover-head">{{ $tp('本次生成模型') }}</div>
                                        <div class="popover-list">
                                            <button v-if="choices.visionModel" type="button" role="option" class="popover-option"
                                                :class="{ 'is-active': visionSelected }" :aria-selected="visionSelected" @click="chooseModel('', true)">
                                                <span class="option-main" data-i18n-ignore>{{ choices.visionModel }}</span>
                                                <span class="option-badge">{{ $tp('内置视觉 · 免费') }}</span>
                                                <Check v-if="visionSelected" class="option-check" aria-hidden="true" />
                                            </button>
                                            <button v-if="choices.defaultModel" type="button" role="option" class="popover-option" :class="{ 'is-active': !visionSelected && selectedModel === '' }"
                                                :aria-selected="!visionSelected && selectedModel === ''" @click="chooseModel('')">
                                                <span class="option-main" data-i18n-ignore>{{ choices.defaultModel }}</span>
                                                <span class="option-badge">{{ $tp('租户默认模型') }}</span>
                                                <Check v-if="!visionSelected && selectedModel === ''" class="option-check" aria-hidden="true" />
                                            </button>
                                            <button v-for="model in choices.models" :key="model" type="button" role="option" class="popover-option"
                                                :class="{ 'is-active': selectedModel === model }" :aria-selected="selectedModel === model"
                                                @click="chooseModel(model)">
                                                <span class="option-main" data-i18n-ignore>{{ model }}</span>
                                                <Check v-if="selectedModel === model" class="option-check" aria-hidden="true" />
                                            </button>
                                        </div>
                                    </div>
                                </Transition>
                                <Transition name="sw-popover">
                                    <div v-if="openToolMenu === 'camera'" class="tool-popover" role="listbox" :aria-label="$tp('插入摄像头')">
                                        <input v-if="devices.length > 6" v-model="cameraQuery" type="search" class="popover-search"
                                            :placeholder="$tp('搜索摄像机')" :aria-label="$tp('搜索摄像机')" @keydown.stop />
                                        <div class="popover-list">
                                            <button v-for="device in filteredDevices" :key="device.id" type="button" role="option"
                                                class="popover-option" :aria-selected="false" @click="pickCamera(device)">
                                                <i class="cam-dot" :class="deviceStatusTone(device)" aria-hidden="true" />
                                                <span class="option-main" data-i18n-ignore>{{ device.deviceName }}</span>
                                            </button>
                                            <div v-if="!filteredDevices.length" class="popover-empty">{{ $tp('暂无数据') }}</div>
                                        </div>
                                    </div>
                                </Transition>
                                <button v-if="phase === 'generating'" type="button" class="send stop" :title="$tp('停止生成')" :aria-label="$tp('停止生成')" @click="stop">
                                    <i aria-hidden="true" />
                                </button>
                                <button v-else type="submit" class="send" :disabled="phase !== 'ready' || !prompt.trim() || !candidatesReady" :title="$tp('发送描述')" :aria-label="$tp('发送描述')">
                                    <Top aria-hidden="true" />
                                </button>
                            </div>
                        </form>
                        <p class="key-hint">{{ $tp('Enter 发送 · Shift + Enter 换行') }}</p>
                    </div>
                    <Transition name="sw-confirm">
                        <div v-if="confirmRestoreOpen" class="confirm-backdrop" role="alertdialog" aria-modal="true"
                            :aria-labelledby="panelId + '-confirm-title'" :aria-describedby="panelId + '-confirm-desc'"
                            @click.self="cancelRestoreDefault">
                            <div class="confirm-card">
                                <div class="confirm-head">
                                    <span class="confirm-icon" aria-hidden="true"><Warning /></span>
                                    <h4 :id="panelId + '-confirm-title'">{{ $tp('确认恢复默认布局') }}</h4>
                                </div>
                                <p :id="panelId + '-confirm-desc'">{{ $tp('恢复此视图的默认布局？当前模式的个人布局和历史版本将被清除。') }}</p>
                                <div class="confirm-actions">
                                    <button ref="cancelRestoreBtn" type="button" class="confirm-cancel" @click="cancelRestoreDefault">
                                        {{ $tp('取消') }}
                                    </button>
                                    <button type="button" class="confirm-danger" :disabled="busy" @click="confirmRestoreDefault">
                                        {{ $tp('确认恢复') }}
                                    </button>
                                </div>
                            </div>
                        </div>
                    </Transition>
                </aside>
            </Transition>
            </Teleport>
        </div>
    </section>
</template>

<script setup>
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { ClickOutside as vClickOutside } from 'element-plus'
import { Aim, ArrowDown, Check, CircleCheck, Close, Cpu, DocumentAdd, FullScreen, MagicStick, Moon, Refresh, RefreshLeft, Sunny, Top,
    TopRight, VideoCamera, Warning } from '@element-plus/icons-vue'
import { authManager } from '@/utils/auth'
import { anchorFromRect, computeAnchoredPosition, exceedsDragThreshold } from '@/utils/assistantShellState.mjs'
import { translatePhrase } from '@/i18n'
import { generateVideoSquareScene, getVideoSquareScene, getVideoSquareSceneModels, resetVideoSquareScene, undoVideoSquareScene } from '@/api/videoSquareScenes'
import { codeTail, repairPrompt, sceneDeviceIds, sceneFollowUps, sceneStarters, restoredMessages } from '@/utils/videoSquareScenes.mjs'
import { sampleBindings } from '@/generated-page/host.mjs'
import topologySample from '@/generated-page/samples/topology.html?raw'
import bimSample from '@/generated-page/samples/bim.html?raw'
import VideoSquareTopology from './VideoSquareTopology.vue'
import VideoSquareBim from './VideoSquareBim.vue'
import VideoSquareScenePage from './VideoSquareScenePage.vue'

const VideoSquareGeneratedPage = defineAsyncComponent(() => import('./VideoSquareGeneratedPage.vue'))

const props = defineProps({
    mode: { type: String, required: true }, active: Boolean, panelOpen: Boolean, devices: { type: Array, required: true }, catalogError: String, toolbarInset: Number,
})
const emit = defineEmits(['close-panel', 'play'])
const THEME_KEY = 'vls.videoSquare.sceneTheme'
const ANCHOR_KEY = 'vls.videoSquare.scenePanelAnchor'
const SNAP_THRESHOLD = 36
const samples = {
    topology: { title: '园区视频链路 · 实时拓扑', html: topologySample },
    bim: { title: '智慧园区 · 三维 BIM', html: bimSample },
}
const defaultPage = { type: 'row', children: [{ type: 'canvas', grow: 4 }] }
const phase = ref('loading'), error = ref(''), needsReload = ref(false), field = ref(null)
const prompt = ref(''), revision = ref(0), saved = shallowRef(null), draft = shallowRef(null)
const studio = ref(null), thread = ref(null), panelEl = ref(null), restorePillBtn = ref(null), cancelRestoreBtn = ref(null)
const panelId = computed(() => 'video-square-chat-' + props.mode)
const messages = ref([]), fullscreen = ref(false), confirmRestoreOpen = ref(false)
const portal = shallowRef(typeof document === 'undefined' ? 'body' : (document.fullscreenElement || document.body))
const vw = ref(typeof window === 'undefined' ? 1440 : window.innerWidth)
const vh = ref(typeof window === 'undefined' ? 900 : window.innerHeight)
const studioRect = ref(null)
const savedAnchor = ref(readAnchor())
const isDragging = ref(false), dragPosition = ref(null), positionToast = ref('')
const hasCustomPosition = computed(() => Boolean(savedAnchor.value))
const point = ref(null), visible = ref(true), toast = ref(''), now = ref(Date.now())
const choices = shallowRef(null), selectedModel = ref(''), loadingModels = ref(false), modelError = ref('')
const openToolMenu = ref(null), cameraQuery = ref('')
const runtimeErrors = shallowRef([]), fresh = ref(false)
const theme = ref(readTheme())
const deviceMap = computed(() => new Map(props.devices.map(device => [device.id, device])))
const filteredDevices = computed(() => {
    const query = cameraQuery.value.trim().toLowerCase()
    if (!query) return props.devices
    return props.devices.filter(device =>
        (device.deviceName || '').toLowerCase().includes(query) || String(device.id || '').toLowerCase().includes(query))
})
const selectedCandidateIds = ref(null)
const candidatesReady = computed(() => selectedCandidateIds.value === null ||
    (selectedCandidateIds.value.length > 0 && selectedCandidateIds.value.every(id => deviceMap.value.has(id))))
const selectedDevice = computed(() => deviceMap.value.get(point.value?.deviceId))
const builtin = computed(() => ({ format: 'web-page-v1', builtin: true, title: samples[props.mode].title, html: samples[props.mode].html,
    cameras: sampleBindings(props.devices) }))
const shown = computed(() => saved.value || builtin.value)
const isPage = computed(() => shown.value?.format === 'web-page-v1')
const usePage = computed(() => isPage.value || !!draft.value)
const pageScene = computed(() => isPage.value ? shown.value : { html: '', cameras: {} })
const undoCount = computed(() => saved.value?.undoCount || 0)
const busy = computed(() => phase.value === 'generating' || phase.value === 'loading')
const starters = computed(() => sceneStarters[props.mode])
const followUps = computed(() => sceneFollowUps[props.mode])
const visionSelected = ref(false)
const modelLabel = computed(() => visionSelected.value ? choices.value?.visionModel : selectedModel.value || choices.value?.defaultModel || '')
const lastReplyFailed = computed(() => ['failed', 'stopped'].includes(messages.value.filter(m => m.role === 'assistant').at(-1)?.state))
const status = computed(() => phase.value === 'generating' ? '正在生成' : phase.value === 'loading' ? '正在载入'
    : phase.value === 'error' ? '需要重新载入' : runtimeErrors.value.length ? '页面运行有问题'
    : lastReplyFailed.value ? '上次生成失败' : saved.value ? '已保存至我的视图' : '内置示例')
const statusTone = computed(() => ({ generating: phase.value === 'generating', danger: phase.value === 'error' || lastReplyFailed.value,
    warn: !!runtimeErrors.value.length && phase.value !== 'generating', ok: !!saved.value && phase.value === 'ready' && !runtimeErrors.value.length }))
let request, identity, modelRequest, clock = 0, toastTimer = 0, positionToastTimer = 0, userStopped = false
let followLatest = true, nextMessageId = 0, cleanupPointer = null, studioObserver = null

function clamp(value, min, max) {
    const upper = Math.max(min, max)
    return Math.min(Math.max(value, min), upper)
}
function readAnchor() {
    try {
        const raw = localStorage.getItem(ANCHOR_KEY)
        if (!raw) return null
        const parsed = JSON.parse(raw)
        if (!parsed || typeof parsed !== 'object' || Array.isArray(parsed)) return null
        if (!['left', 'right', 'free'].includes(parsed.dock)) return null
        if (!Number.isFinite(parsed.edgeOffset) || parsed.edgeOffset < 0) return null
        if (!Number.isFinite(parsed.xRatio) || parsed.xRatio < 0 || parsed.xRatio > 1) return null
        if (!Number.isFinite(parsed.bottomOffset) || parsed.bottomOffset < 0) return null
        return {
            dock: parsed.dock,
            edgeOffset: parsed.edgeOffset,
            xRatio: parsed.xRatio,
            bottomOffset: parsed.bottomOffset,
        }
    } catch {
        return null
    }
}
function writeAnchor(anchor) {
    try {
        if (anchor) localStorage.setItem(ANCHOR_KEY, JSON.stringify(anchor))
        else localStorage.removeItem(ANCHOR_KEY)
    } catch { /* storage may be unavailable */ }
}
const panelSize = computed(() => {
    const gutter = vw.value <= 560 ? 8 : 14
    const width = Math.min(404, Math.max(296, vw.value - gutter * 2))
    const height = Math.min(690, Math.max(340, vh.value - 104))
    return { width, height, gutter }
})
const defaultPosition = computed(() => {
    const { width, height, gutter } = panelSize.value
    const rect = studioRect.value
    const insetTop = Math.max(Number(props.toolbarInset) || 82, gutter)
    const rawLeft = rect ? rect.left + 16 : gutter
    const rawTop = rect ? rect.top + insetTop : insetTop
    return {
        left: clamp(Math.round(rawLeft), gutter, vw.value - width - gutter),
        top: clamp(Math.round(rawTop), gutter, vh.value - height - gutter),
    }
})
const anchoredPosition = computed(() => {
    if (!savedAnchor.value) return defaultPosition.value
    const { width, height, gutter } = panelSize.value
    return computeAnchoredPosition(savedAnchor.value, {
        width,
        height,
        vw: vw.value,
        vh: vh.value,
        gutter,
        bottomMargin: gutter,
    })
})
const panelStyle = computed(() => {
    const pos = dragPosition.value || anchoredPosition.value
    return {
        width: `${panelSize.value.width}px`,
        height: `${panelSize.value.height}px`,
        left: `${pos.left}px`,
        top: `${pos.top}px`,
    }
})
function syncViewport() {
    if (typeof window === 'undefined') return
    vw.value = window.innerWidth
    vh.value = window.innerHeight
}
function syncStudioBounds() {
    const rect = studio.value?.getBoundingClientRect?.()
    if (rect && rect.width > 0 && rect.height > 0) {
        studioRect.value = { left: rect.left, top: rect.top, width: rect.width, height: rect.height }
    }
}
function onWindowResize() {
    syncViewport()
    syncStudioBounds()
}
function showPositionToast(text) {
    positionToast.value = text
    clearTimeout(positionToastTimer)
    positionToastTimer = setTimeout(() => { positionToast.value = '' }, 2000)
}
function cleanupDrag() {
    cleanupPointer?.()
    cleanupPointer = null
    isDragging.value = false
    dragPosition.value = null
}
function onHeaderPointerDown(event) {
    if (event.button !== 0 || !panelEl.value || !event.target.closest('[data-drag-handle]')) return
    const control = event.target.closest('button, input, select, textarea, a, [role="tab"], [contenteditable="true"]')
    if (control && !control.hasAttribute('data-drag-handle')) return
    cleanupDrag()
    const startX = event.clientX
    const startY = event.clientY
    const startRect = panelEl.value.getBoundingClientRect()
    const { width, height, gutter } = panelSize.value
    let moved = false
    const onMove = moveEvent => {
        if (!moved && !exceedsDragThreshold(startX, startY, moveEvent.clientX, moveEvent.clientY, 4)) return
        moveEvent.preventDefault()
        if (!moved) { moved = true; isDragging.value = true }
        const maxLeft = Math.max(gutter, vw.value - width - gutter)
        const maxTop = Math.max(gutter, vh.value - height - gutter)
        dragPosition.value = {
            left: clamp(Math.round(startRect.left + moveEvent.clientX - startX), gutter, maxLeft),
            top: clamp(Math.round(startRect.top + moveEvent.clientY - startY), gutter, maxTop),
        }
    }
    const onEnd = () => {
        const finalPos = dragPosition.value
        cleanupDrag()
        if (!moved || !finalPos) return
        const maxLeft = Math.max(gutter, vw.value - width - gutter)
        const maxTop = Math.max(gutter, vh.value - height - gutter)
        let snappedLeft = clamp(Math.round(finalPos.left), gutter, maxLeft)
        let snappedTop = clamp(Math.round(finalPos.top), gutter, maxTop)
        if (snappedLeft - gutter <= SNAP_THRESHOLD) snappedLeft = gutter
        else if (maxLeft - snappedLeft <= SNAP_THRESHOLD) snappedLeft = maxLeft
        if (snappedTop - gutter <= SNAP_THRESHOLD) snappedTop = gutter
        else if (maxTop - snappedTop <= SNAP_THRESHOLD) snappedTop = maxTop
        const nextAnchor = anchorFromRect(
            { left: snappedLeft, top: snappedTop, width, height },
            { vw: vw.value, vh: vh.value, gutter, snapThreshold: SNAP_THRESHOLD }
        )
        savedAnchor.value = nextAnchor
        writeAnchor(nextAnchor)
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
function resetPanelPosition() {
    cleanupDrag()
    savedAnchor.value = null
    writeAnchor(null)
    syncViewport()
    syncStudioBounds()
    showPositionToast('已重置窗口位置')
}
function onHeaderDblClick(event) {
    const control = event.target.closest('button, input, select, textarea, a, [role="tab"], [contenteditable="true"]')
    if (control && !control.hasAttribute('data-drag-handle')) return
    if (savedAnchor.value) resetPanelPosition()
}

function readTheme() {
    try {
        const value = localStorage.getItem(THEME_KEY)
        if (value === 'dark' || value === 'light') return value
    } catch { /* storage may be unavailable */ }
    return window.matchMedia?.('(prefers-color-scheme: dark)').matches ? 'dark' : 'light'
}
function toggleTheme() {
    theme.value = theme.value === 'dark' ? 'light' : 'dark'
    try { localStorage.setItem(THEME_KEY, theme.value) } catch { /* per-viewer convenience only */ }
}
function toggleFullscreen() {
    if (document.fullscreenElement) document.exitFullscreen?.()
    else studio.value?.closest('.main-content')?.requestFullscreen?.().catch(() => {})
}
function syncFullscreen() {
    fullscreen.value = document.fullscreenElement === studio.value?.closest('.main-content')
    portal.value = document.fullscreenElement || document.body
    syncViewport()
    nextTick(syncStudioBounds)
}
function notify(text) {
    toast.value = text
    clearTimeout(toastTimer)
    toastTimer = setTimeout(() => { toast.value = '' }, 2600)
}
function openPreview(selection) {
    const device = deviceMap.value.get(selection?.deviceId)
    if (!props.active || !device) return
    point.value = selection
    emit('play', device)
}
function onDenied() { notify('该点位为示意点位，未绑定已授权摄像头') }
function onRuntimeError(errors) {
    runtimeErrors.value = errors
    if (shown.value.builtin || phase.value === 'generating') return
    const card = messages.value.find(message => message.state === 'issue' && message.revision === revision.value)
    if (card) card.errors = errors
    else addMessage({ role: 'assistant', state: 'issue', errors, revision: revision.value })
}
function repair(message) {
    submit(repairPrompt(message.errors, translatePhrase))
}
function progressLabel(progress) {
    if (!progress.edit) {
        const waited = (now.value - progress.started) / 1000
        return translatePhrase(waited > 25 ? '模型正在构思，复杂页面可能需要一两分钟…' : '正在理解需求…')
    }
    if (progress.edit === 'patch') return translatePhrase('正在修改当前页面 · 已应用 {count} 处', { count: progress.edits || 0 })
    return translatePhrase('正在编写页面 · {size} KB', { size: Math.max(1, Math.round(progress.chars / 1024)) })
}

function trackScroll() {
    if (thread.value && props.panelOpen && props.active) {
        const { scrollHeight, scrollTop, clientHeight } = thread.value
        followLatest = scrollHeight - scrollTop - clientHeight < 60
    }
}
function scrollToLatest() {
    nextTick(() => {
        if (followLatest && props.panelOpen && props.active && thread.value) thread.value.scrollTop = thread.value.scrollHeight
    })
}
function addMessage(message) {
    messages.value.push({ id: ++nextMessageId, ...message })
    scrollToLatest()
    return messages.value[messages.value.length - 1]
}
function closePanel() { emit('close-panel') }
watch(() => props.panelOpen, open => {
    if (open) {
        savedAnchor.value = readAnchor()
        theme.value = readTheme()
        syncViewport()
        nextTick(() => {
            syncStudioBounds()
            field.value?.focus({ preventScroll: true })
        })
        scrollToLatest()
        loadModels()
    } else {
        cleanupDrag()
        closeToolMenu()
        confirmRestoreOpen.value = false
        positionToast.value = ''
    }
}, { immediate: true })
function closeOnEscape(event) {
    if (event.isComposing) return
    event.preventDefault()
    if (confirmRestoreOpen.value) {
        cancelRestoreDefault()
        return
    }
    if (openToolMenu.value) {
        closeToolMenu()
        return
    }
    closePanel()
}
function composerKeys(event) {
    if (event.key !== 'Enter' || event.shiftKey || event.isComposing || event.keyCode === 229) return
    event.preventDefault()
    submit()
}
async function loadModels() {
    if (checkIdentity()) load()
    const snapshot = authManager.getIdentitySnapshot()
    modelRequest?.abort()
    const local = new AbortController()
    modelRequest = local
    loadingModels.value = true
    modelError.value = ''
    try {
        const response = await getVideoSquareSceneModels({ signal: local.signal, localAuthToken: snapshot.token, platformAuthToken: snapshot.platformToken })
        if (local.signal.aborted || !authManager.isIdentityCurrent(snapshot)) return
        if ((!response.data?.defaultModel && !response.data?.visionModel) || !Array.isArray(response.data.models)) throw new Error('模型列表响应无效')
        choices.value = response.data
        if (!response.data.defaultModel) visionSelected.value = true
        if (selectedModel.value && !response.data.models.includes(selectedModel.value)) selectedModel.value = ''
    } catch (failure) {
        if (!local.signal.aborted && authManager.isIdentityCurrent(snapshot)) modelError.value = failure.message || '模型列表响应无效'
    } finally {
        if (modelRequest === local) loadingModels.value = false
    }
}
function apply(value) {
    saved.value = value.scene
    revision.value = value.revision
    runtimeErrors.value = []
}
function begin() {
    request?.abort()
    request = new AbortController()
    identity = authManager.getIdentitySnapshot()
    error.value = ''
    needsReload.value = false
    userStopped = false
    return { signal: request.signal, localAuthToken: identity.token, platformAuthToken: identity.platformToken }
}
function current(options) { return !options.signal.aborted && authManager.isIdentityCurrent(identity) }
async function load() {
    if (phase.value === 'generating') return
    checkIdentity()
    phase.value = 'loading'
    const options = begin()
    try {
        const response = await getVideoSquareScene(props.mode, options)
        if (!current(options)) return
        if (!Number.isInteger(response?.data?.revision)) throw new Error('已保存的视图无法读取')
        if (response.data.revision !== revision.value || !messages.value.length) {
            messages.value = restoredMessages(response.data).map(message => ({ id: ++nextMessageId, ...message }))
            followLatest = true
            scrollToLatest()
        }
        apply(response.data)
        phase.value = 'ready'
    } catch (failure) {
        if (current(options)) {
            phase.value = 'error'
            error.value = failure.response?.data?.msg || failure.message || '已保存的视图无法读取'
            needsReload.value = true
        }
    }
}
function useSuggestion(text) {
    prompt.value = translatePhrase(text)
    field.value?.focus()
}
defineExpose({
    prefillPrompt(text, selectDevices) {
        prompt.value = text
        selectedCandidateIds.value = selectDevices ? [] : null
        nextTick(() => field.value?.focus())
    },
})
function cancelTransferredDraft() {
    selectedCandidateIds.value = null
    prompt.value = ''
    field.value?.focus()
}
function retryMessage(message) {
    fresh.value = !!message.retryFresh
    selectedCandidateIds.value = message.retryIds ? [...message.retryIds] : null
    prompt.value = message.retry
    submit(message.retry)
}
async function submit(text) {
    const instruction = String(text ?? prompt.value).trim().slice(0, 2000)
    if (phase.value !== 'ready' || !instruction || !candidatesReady.value) return
    if (visionSelected.value && !choices.value?.visionModel) {
        modelError.value = '当前模型不可用，请切换模型或在大模型管理中检查授权。'
        return
    }
    if (checkIdentity()) { await load(); return }
    const options = begin()
    phase.value = 'generating'
    point.value = null
    followLatest = true
    addMessage({ role: 'user', text: instruction, state: 'sent' })
    const reply = addMessage({ role: 'assistant', state: 'pending', text: '', progress: { started: Date.now(), chars: 0, edit: '', edits: 0, notice: '', tail: '' } })
    if (prompt.value.trim() === instruction) prompt.value = ''
    if (props.panelOpen && studio.value?.clientWidth <= 860) closePanel()
    const startFresh = fresh.value
    const requestedIds = selectedCandidateIds.value
    selectedCandidateIds.value = null
    fresh.value = false
    try {
        const result = await generateVideoSquareScene(props.mode, {
            prompt: instruction, visionProvider: visionSelected.value, model: visionSelected.value ? choices.value?.visionModel : selectedModel.value || undefined, revision: revision.value, fresh: startFresh || undefined,
            deviceIds: sceneDeviceIds(props.devices, instruction, startFresh ? null : saved.value, requestedIds),
        }, options, scene => {
            if (!current(options)) return
            draft.value = scene
            Object.assign(reply.progress, { chars: scene.chars || reply.progress.chars, edit: scene.edit || reply.progress.edit,
                edits: scene.edits || 0, notice: scene.notice || reply.progress.notice, tail: codeTail(scene.html) })
        })
        if (!current(options)) return
        apply(result)
        Object.assign(reply, { state: 'saved', text: '已生成并保存视图。', title: result.scene.title, meta: {
            edit: result.scene.edit, edits: result.scene.edits, model: result.scene.generatedWith,
            seconds: Math.round((Date.now() - reply.progress.started) / 1000) } })
    } catch (failure) {
        if (userStopped) {
            Object.assign(reply, { state: 'stopped', text: '已停止生成，页面保持不变。' })
        } else if (current(options)) {
            Object.assign(reply, { state: 'failed', text: failure.message || '视图生成失败', retry: instruction, retryFresh: startFresh, retryIds: requestedIds })
            needsReload.value = failure.reload === true || failure.code === 409 || failure.code === 'SCENE_STREAM_INTERRUPTED' || failure instanceof TypeError
        }
    } finally {
        if (current(options) || userStopped) {
            draft.value = null
            phase.value = needsReload.value ? 'error' : 'ready'
            userStopped = false
            scrollToLatest()
        }
    }
}
function stop() {
    if (phase.value !== 'generating') return
    userStopped = true
    request?.abort()
}
function requestRestoreDefault() {
    if (phase.value !== 'ready' || !saved.value) return
    if (checkIdentity()) { void load(); return }
    confirmRestoreOpen.value = true
    nextTick(() => cancelRestoreBtn.value?.focus({ preventScroll: true }))
}
function cancelRestoreDefault() {
    confirmRestoreOpen.value = false
    nextTick(() => restorePillBtn.value?.focus({ preventScroll: true }))
}
async function confirmRestoreDefault() {
    if (phase.value !== 'ready' || !saved.value) {
        confirmRestoreOpen.value = false
        return
    }
    if (checkIdentity()) {
        confirmRestoreOpen.value = false
        await load()
        return
    }
    confirmRestoreOpen.value = false
    const options = begin()
    phase.value = 'loading'
    try {
        const response = await resetVideoSquareScene(props.mode, { revision: revision.value }, options)
        if (!current(options)) return
        if (!Number.isInteger(response.data?.revision) || response.data.scene != null) throw new Error('恢复默认布局失败')
        apply(response.data)
        point.value = draft.value = null
        messages.value = []
        fresh.value = false
        phase.value = 'ready'
        notify('已恢复默认布局')
    } catch (failure) {
        if (!current(options)) return
        error.value = failure.response?.data?.msg || failure.message || '恢复默认布局失败'
        needsReload.value = true
        phase.value = 'error'
    }
}
async function undoLast() {
    if (phase.value !== 'ready' || !undoCount.value) return
    if (checkIdentity()) { await load(); return }
    const options = begin()
    phase.value = 'loading'
    try {
        const response = await undoVideoSquareScene(props.mode, { revision: revision.value }, options)
        if (!current(options)) return
        apply(response.data)
        point.value = null
        addMessage({ role: 'system', text: '已回退到上一版', title: response.data.scene?.title || '' })
        phase.value = 'ready'
    } catch (failure) {
        if (!current(options)) return
        error.value = failure.response?.data?.msg || failure.message || '回退失败'
        needsReload.value = failure.code === 409 || failure.response?.status === 409
        phase.value = needsReload.value ? 'error' : 'ready'
    }
}
function checkIdentity() {
    if (!identity || authManager.isIdentityCurrent(identity)) return false
    request?.abort()
    modelRequest?.abort()
    identity = undefined
    choices.value = null
    selectedModel.value = modelError.value = ''
    visionSelected.value = false
    saved.value = draft.value = point.value = null
    prompt.value = error.value = ''
    selectedCandidateIds.value = null
    confirmRestoreOpen.value = false
    closeToolMenu()
    messages.value = []
    runtimeErrors.value = []
    followLatest = true
    needsReload.value = false
    revision.value = 0
    phase.value = 'loading'
    return true
}
function reloadRestoredScene(event) {
    if (props.active && props.mode === event.detail) load()
}
function refreshIdentity() {
    visible.value = document.visibilityState !== 'hidden'
    if (checkIdentity() && props.active) {
        load()
        if (props.panelOpen) loadModels()
    }
}
function closeToolMenu() {
    openToolMenu.value = null
    cameraQuery.value = ''
}
function toggleToolMenu(name) {
    if (name === 'model' && (busy.value || !choices.value || loadingModels.value)) return
    if (name === 'camera' && busy.value) return
    if (openToolMenu.value === name) {
        closeToolMenu()
        return
    }
    cameraQuery.value = ''
    openToolMenu.value = name
}
function chooseModel(model, vision = false) {
    visionSelected.value = vision
    selectedModel.value = model
    closeToolMenu()
    nextTick(() => field.value?.focus({ preventScroll: true }))
}
function pickCamera(device) {
    if (device?.deviceName) {
        prompt.value = (prompt.value + (prompt.value ? ' ' : '') + device.deviceName).slice(0, 2000)
    }
    closeToolMenu()
    nextTick(() => field.value?.focus({ preventScroll: true }))
}
function toggleFresh() {
    if (busy.value) return
    fresh.value = !fresh.value
    nextTick(() => field.value?.focus({ preventScroll: true }))
}
function deviceStatusTone(device) {
    const state = String(device?.status ?? '').toUpperCase()
    if (state === 'ONLINE' || state === '1' || device?.online === true) return 'online'
    if (state === 'OFFLINE' || state === '0' || device?.online === false) return 'offline'
    return 'unknown'
}
watch(() => props.active, active => {
    if (!active) {
        point.value = null
        confirmRestoreOpen.value = false
        closeToolMenu()
        cleanupDrag()
        return
    }
    if (checkIdentity() || !needsReload.value) load()
    scrollToLatest()
    nextTick(syncStudioBounds)
}, { immediate: true })
watch(() => props.toolbarInset, () => { nextTick(syncStudioBounds) })
watch(selectedDevice, device => { if (!device) point.value = null })
watch(phase, value => {
    clearInterval(clock)
    if (value === 'generating') {
        closeToolMenu()
        clock = setInterval(() => { now.value = Date.now() }, 1000)
    }
})
onMounted(() => {
    refreshIdentity()
    syncViewport()
    nextTick(syncStudioBounds)
    if (typeof ResizeObserver !== 'undefined' && studio.value) {
        studioObserver = new ResizeObserver(syncStudioBounds)
        studioObserver.observe(studio.value)
    }
    document.addEventListener('visibilitychange', refreshIdentity)
    document.addEventListener('fullscreenchange', syncFullscreen)
    window.addEventListener('resize', onWindowResize, { passive: true })
    window.addEventListener('vls-personal-scene-restored', reloadRestoredScene)
    window.addEventListener('storage', refreshIdentity)
    window.addEventListener('focus', refreshIdentity)
})
onBeforeUnmount(() => {
    request?.abort()
    modelRequest?.abort()
    cleanupDrag()
    studioObserver?.disconnect()
    studioObserver = null
    clearInterval(clock)
    clearTimeout(toastTimer)
    clearTimeout(positionToastTimer)
    document.removeEventListener('visibilitychange', refreshIdentity)
    document.removeEventListener('fullscreenchange', syncFullscreen)
    window.removeEventListener('resize', onWindowResize)
    window.removeEventListener('vls-personal-scene-restored', reloadRestoredScene)
    window.removeEventListener('storage', refreshIdentity)
    window.removeEventListener('focus', refreshIdentity)
})
</script>

<style scoped>
.scene-workspace, .chat-panel {
    --sw-bg: #e9eff7; --sw-stage: #f2f6fc; --sw-surface: rgba(255, 255, 255, .94); --sw-surface-2: rgba(243, 247, 255, .86); --sw-raised: #ffffff;
    --sw-panel-bg: linear-gradient(155deg, rgba(255, 255, 255, .96) 0%, rgba(242, 247, 255, .92) 55%, rgba(235, 244, 255, .9) 100%);
    --sw-panel-border: rgba(255, 255, 255, .78); --sw-panel-ring: rgba(34, 68, 128, .12); --sw-panel-highlight: rgba(255, 255, 255, .96);
    --sw-panel-shadow: inset 0 1px 0 var(--sw-panel-highlight), 0 0 0 1px var(--sw-panel-ring), 0 20px 54px -12px rgba(18, 36, 72, .24), 0 4px 14px rgba(18, 36, 72, .08);
    --sw-panel-shadow-drag: inset 0 1px 0 var(--sw-panel-highlight), 0 0 0 1px rgba(47, 107, 255, .26), 0 28px 72px -12px rgba(18, 36, 72, .34), 0 8px 22px rgba(18, 36, 72, .12);
    --sw-border: #d9e2ee; --sw-text: #13223a; --sw-muted: #55667e; --sw-faint: #8494aa;
    --sw-accent: #2f6bff; --sw-accent-2: #00b8d9; --sw-accent-soft: rgba(47, 107, 255, .1);
    --sw-ok: #0f9f6e; --sw-warn: #c27a0e; --sw-danger: #c2412d; --sw-danger-soft: rgba(194, 65, 45, .1);
    --sw-shadow: 0 10px 30px rgba(20, 50, 100, .1);
    --sw-code: #1d2b45; --sw-code-text: #a7c4ff;
    --sw-backdrop: rgba(16, 28, 52, .28);
    --sw-confirm-bg: rgba(255, 255, 255, .98);
    --sw-confirm-border: rgba(215, 226, 244, .95);
    --sw-confirm-cancel-bg: #ffffff;
    color: var(--sw-text);
    transition: background .35s ease, color .25s ease;
}
.scene-workspace {
    container: scene-workspace / inline-size;
    display: flex; flex: 1; min-width: 0; min-height: 0;
    padding: 0; box-sizing: border-box;
    background: var(--sw-bg); overflow: hidden;
    position: absolute; inset: 0;
}
.scene-workspace[data-theme="dark"], .chat-panel[data-theme="dark"] {
    --sw-bg: #060b16; --sw-stage: #0b1220; --sw-surface: rgba(14, 23, 41, .94); --sw-surface-2: rgba(22, 35, 60, .78); --sw-raised: rgba(18, 29, 50, .94);
    --sw-panel-bg: linear-gradient(155deg, rgba(16, 25, 44, .95) 0%, rgba(12, 20, 36, .93) 60%, rgba(10, 17, 32, .92) 100%);
    --sw-panel-border: rgba(125, 168, 242, .22); --sw-panel-ring: rgba(104, 152, 238, .16); --sw-panel-highlight: rgba(190, 218, 255, .12);
    --sw-panel-shadow: inset 0 1px 0 var(--sw-panel-highlight), 0 0 0 1px var(--sw-panel-ring), 0 24px 62px -10px rgba(0, 0, 0, .62), 0 6px 18px rgba(0, 0, 0, .34);
    --sw-panel-shadow-drag: inset 0 1px 0 var(--sw-panel-highlight), 0 0 0 1px rgba(77, 141, 255, .38), 0 32px 80px -10px rgba(0, 0, 0, .74), 0 10px 26px rgba(0, 0, 0, .42);
    --sw-border: rgba(120, 160, 230, .18); --sw-text: #e6eefc; --sw-muted: #9badc8; --sw-faint: #6f819d;
    --sw-accent: #4d8dff; --sw-accent-2: #22d3ee; --sw-accent-soft: rgba(77, 141, 255, .16);
    --sw-ok: #2dd4a7; --sw-warn: #f5b041; --sw-danger: #ff7a66; --sw-danger-soft: rgba(255, 122, 102, .14);
    --sw-shadow: 0 12px 40px rgba(0, 0, 0, .45);
    --sw-code: #070e1c; --sw-code-text: #8fb6ff;
    --sw-backdrop: rgba(3, 7, 16, .74);
    --sw-confirm-bg: linear-gradient(160deg, rgba(25, 39, 68, .98), rgba(18, 29, 52, .98));
    --sw-confirm-border: rgba(148, 186, 255, .3);
    --sw-confirm-cancel-bg: rgba(38, 55, 88, .9);
}
.scene-studio {
    position: relative; display: flex; flex: 1; min-width: 0; min-height: 0; overflow: hidden;
    background: var(--sw-stage);
}
.scene-studio:fullscreen { border-radius: 0; border: 0; }
.scene-stage { position: relative; display: flex; flex-direction: column; flex: 1; min-width: 0; min-height: 0; }
.chat-head, .chat-title-row, .stage-name, .stage-actions, .card-head, .composer-tools, .composer-tools-left, .chips, .system-line, .meta, .card-actions { display: flex; align-items: center; }
.mode-badge, .assistant-orb { display: inline-grid; flex: none; place-items: center; width: 32px; height: 32px; border-radius: 10px; color: #fff;
    background: linear-gradient(135deg, var(--sw-accent), var(--sw-accent-2)); box-shadow: 0 6px 16px color-mix(in srgb, var(--sw-accent) 35%, transparent); }
.mode-badge svg, .assistant-orb svg { width: 17px; height: 17px; }
.stage-name { gap: 12px; min-width: 0; }
.stage-name h2, .chat-head h3, .starter h4 { margin: 0; color: var(--sw-text); font-size: 14.5px; font-weight: 650; line-height: 1.3; white-space: nowrap; }
.scene-title { padding-left: 12px; border-left: 1px solid var(--sw-border); color: var(--sw-muted); font-size: 12.5px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.chat-title-row { gap: 6px; min-width: 0; }
.brand-badge, .rev-badge { flex: none; padding: 1px 6px; border-radius: 999px; font-size: 10.5px; font-weight: 600; line-height: 1.4; white-space: nowrap; }
.brand-badge { color: var(--sw-accent); background: var(--sw-accent-soft); border: 1px solid color-mix(in srgb, var(--sw-accent) 22%, transparent); }
.rev-badge { color: var(--sw-muted); background: var(--sw-surface-2); border: 1px solid var(--sw-border); font-variant-numeric: tabular-nums; }
.chat-meta { display: flex; align-items: center; gap: 6px; margin-top: 3px; font-size: 11px; line-height: 1.35; color: var(--sw-muted); }
.scene-status { display: inline-flex; align-items: center; gap: 6px; }
.scene-status i { width: 6px; height: 6px; border-radius: 50%; background: currentColor; box-shadow: 0 0 0 3px color-mix(in srgb, currentColor 20%, transparent); }
.scene-status.ok { color: var(--sw-ok); }
.scene-status.warn { color: var(--sw-warn); }
.scene-status.danger { color: var(--sw-danger); }
.scene-status.generating { color: var(--sw-accent); }
.scene-status.generating i { animation: sw-pulse 1.2s ease-in-out infinite; }
.stage-actions { flex: none; gap: 2px; }
.stage-actions .icon-button { width: 28px; min-width: 0; height: 28px; }
.stage-actions .dismiss { margin-left: 2px; }
.undo-pill {
    display: inline-flex; align-items: center; gap: 5px; height: 28px; padding: 0 8px; margin-right: 2px;
    border: 1px solid var(--sw-border); border-radius: 999px; background: var(--sw-surface-2); color: var(--sw-muted);
    font-size: 11.5px; font-weight: 600; font-variant-numeric: tabular-nums;
    transition: background .18s, border-color .18s, color .18s;
}
.undo-pill svg { width: 13px; height: 13px; }
.undo-divider { width: 1px; height: 10px; background: var(--sw-border); }
.undo-pill:hover:not(:disabled) {
    background: var(--sw-accent-soft); color: var(--sw-accent);
    border-color: color-mix(in srgb, var(--sw-accent) 36%, transparent);
}
button, select, textarea { font: inherit; color: inherit; }
button { cursor: pointer; }
button:disabled { cursor: default; opacity: .5; }
button:focus-visible, select:focus-visible, textarea:focus-visible { outline: 2px solid var(--sw-accent); outline-offset: 2px; }
.icon-button { display: inline-grid; place-items: center; width: 34px; height: 34px; padding: 0; border: 1px solid transparent; border-radius: 10px;
    background: transparent; color: var(--sw-muted); transition: background .2s, color .2s, border-color .2s; }
.icon-button svg { width: 16px; height: 16px; }
.icon-button:hover:not(:disabled) { background: var(--sw-accent-soft); color: var(--sw-accent); }
.icon-button.small { width: 26px; height: 26px; border-radius: 8px; }
.icon-button.small svg { width: 14px; height: 14px; }
.assistant-launch { display: inline-flex; align-items: center; gap: 7px; height: 34px; padding: 0 14px; margin-left: 4px; border: 0; border-radius: 10px; color: #fff; font-size: 13px; font-weight: 600;
    background: linear-gradient(120deg, var(--sw-accent), var(--sw-accent-2)); box-shadow: 0 6px 18px color-mix(in srgb, var(--sw-accent) 40%, transparent); }
.assistant-launch svg { width: 16px; height: 16px; }
.assistant-launch:hover { filter: brightness(1.08); }
.stage-canvas { position: relative; display: flex; flex: 1; min-height: 0; min-width: 0; overflow: hidden; background: var(--sw-stage); }
.stage-canvas > :first-child { flex: 1; }
.stage-canvas.generating::after {
    content: ""; position: absolute; inset: 0; z-index: 3; pointer-events: none; padding: 2px;
    background: conic-gradient(from var(--sw-angle), transparent 0 55%, var(--sw-accent) 70%, var(--sw-accent-2) 80%, transparent 92%);
    -webkit-mask: linear-gradient(#000 0 0) content-box, linear-gradient(#000 0 0); -webkit-mask-composite: xor; mask-composite: exclude;
    animation: sw-spin 2.6s linear infinite;
}
@property --sw-angle { syntax: '<angle>'; inherits: false; initial-value: 0deg; }
@keyframes sw-spin { to { --sw-angle: 360deg; } }
@keyframes sw-pulse { 50% { opacity: .35; transform: scale(.8); } }
.legacy-page { flex: 1; min-height: 0; overflow: auto; padding: 16px; background: var(--sw-stage); color: var(--sw-text); }
.stage-toast { position: absolute; left: 50%; bottom: 20px; z-index: 5; transform: translateX(-50%); padding: 8px 16px; border-radius: 999px; font-size: 12.5px;
    background: var(--sw-surface); border: 1px solid var(--sw-border); box-shadow: var(--sw-shadow); -webkit-backdrop-filter: blur(12px); backdrop-filter: blur(12px); white-space: nowrap; }
.toast-enter-active, .toast-leave-active { transition: opacity .25s, transform .25s; }
.toast-enter-from, .toast-leave-to { opacity: 0; transform: translate(-50%, 10px); }

.chat-panel {
    position: fixed; z-index: 2050;
    display: flex; flex-direction: column; box-sizing: border-box; overflow: hidden; pointer-events: auto; text-align: left;
    border: 1px solid var(--sw-panel-border); border-radius: 22px;
    background: var(--sw-panel-bg);
    -webkit-backdrop-filter: blur(28px) saturate(150%); backdrop-filter: blur(28px) saturate(150%);
    box-shadow: var(--sw-panel-shadow);
    transition:
        left .34s cubic-bezier(.22, 1, .36, 1),
        top .32s cubic-bezier(.22, 1, .36, 1),
        transform .22s cubic-bezier(.22, 1, .36, 1),
        box-shadow .22s ease,
        background .3s ease,
        border-color .3s ease;
}
.chat-panel.is-dragging-card {
    z-index: 2060;
    transform: scale(1.006);
    box-shadow: var(--sw-panel-shadow-drag);
    transition: transform .18s ease, box-shadow .18s ease;
}
.scene-card-enter-active, .scene-card-leave-active { transition: transform .22s cubic-bezier(.22, 1, .36, 1), opacity .18s ease; transform-origin: top left; }
.scene-card-enter-from, .scene-card-leave-to { transform: translateY(-6px) scale(.97); opacity: 0; }
.scene-card-leave-active { pointer-events: none; }
.chat-head[data-drag-handle] { cursor: grab; touch-action: none; user-select: none; }
.is-dragging-card .chat-head { cursor: grabbing; }
.chat-head { gap: 9px; flex: none; min-height: 54px; padding: 12px 12px 6px 14px; box-sizing: border-box; }
.drag-grip {
    flex: none; width: 10px; height: 14px; opacity: .44; color: var(--sw-muted);
    background: radial-gradient(circle, currentColor 1.25px, transparent 1.6px) 0 0 / 5px 4.666px;
    transition: opacity .18s ease;
}
.chat-head:hover .drag-grip { opacity: .82; }
.assistant-orb { width: 32px; height: 32px; border-radius: 50%; position: relative; }
.assistant-orb::after { content: ""; position: absolute; inset: -3px; border-radius: 50%; border: 2px solid transparent; border-top-color: var(--sw-accent-2); opacity: 0; }
.assistant-orb.busy::after { opacity: 1; animation: sw-turn 1s linear infinite; }
@keyframes sw-turn { to { transform: rotate(360deg); } }
.chat-title { min-width: 0; flex: 1; }
.chat-subbar {
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    flex: none; min-height: 34px; padding: 2px 12px 8px 14px; box-sizing: border-box;
    border-bottom: 0; background: transparent;
}
.subbar-left { display: flex; align-items: center; gap: 6px; min-width: 0; }
.mode-pill {
    display: inline-flex; align-items: center; gap: 6px; height: 24px; padding: 0 9px;
    border-radius: 999px; font-size: 11.5px; font-weight: 600; white-space: nowrap;
    color: var(--sw-text); background: var(--sw-raised); border: 1px solid var(--sw-border);
}
.mode-pill i { width: 6px; height: 6px; border-radius: 50%; background: linear-gradient(135deg, var(--sw-accent), var(--sw-accent-2)); }
.reset-pos-pill, .restore-pill {
    display: inline-flex; align-items: center; gap: 4px; height: 24px; padding: 0 9px;
    border-radius: 999px; font-size: 11.5px; font-weight: 500; white-space: nowrap;
    transition: background .18s ease, border-color .18s ease, color .18s ease, transform .18s ease, opacity .18s ease;
}
.reset-pos-pill svg, .restore-pill svg { width: 12px; height: 12px; flex: none; }
.reset-pos-pill {
    color: var(--sw-accent); background: var(--sw-accent-soft);
    border: 1px solid color-mix(in srgb, var(--sw-accent) 26%, transparent);
}
.reset-pos-pill:hover { background: color-mix(in srgb, var(--sw-accent) 18%, transparent); border-color: color-mix(in srgb, var(--sw-accent) 46%, transparent); }
.restore-pill {
    color: var(--sw-muted); background: var(--sw-raised); border: 1px solid var(--sw-border);
}
.restore-pill:hover:not(:disabled) {
    color: var(--sw-danger); background: var(--sw-danger-soft);
    border-color: color-mix(in srgb, var(--sw-danger) 38%, transparent);
}
.restore-pill:disabled {
    opacity: .42; cursor: not-allowed; background: var(--sw-surface-2); color: var(--sw-faint);
}
.position-toast {
    position: absolute; top: 104px; left: 50%; transform: translateX(-50%); z-index: 6; pointer-events: none;
    display: inline-flex; align-items: center; gap: 6px; padding: 6px 12px; border-radius: 999px;
    font-size: 12px; font-weight: 500; white-space: nowrap; color: var(--sw-text);
    background: var(--sw-surface); border: 1px solid color-mix(in srgb, var(--sw-accent) 34%, var(--sw-border));
    box-shadow: 0 8px 24px rgba(15, 30, 60, .18); -webkit-backdrop-filter: blur(14px); backdrop-filter: blur(14px);
}
.position-toast svg { width: 13px; height: 13px; color: var(--sw-accent); }
.sw-pos-toast-enter-active, .sw-pos-toast-leave-active { transition: opacity .2s ease, transform .2s cubic-bezier(.22, 1, .36, 1); }
.sw-pos-toast-enter-from, .sw-pos-toast-leave-to { opacity: 0; transform: translate(-50%, -6px); }
.chat-thread { flex: 1; min-height: 0; overflow: auto; overscroll-behavior: contain; scrollbar-width: thin; padding: 15px 14px; }
.starter h4 { font-size: 16px; white-space: normal; }
.starter p { margin: 6px 0 14px; color: var(--sw-muted); font-size: 13px; line-height: 1.65; }
.starter-card { display: flex; align-items: flex-start; justify-content: space-between; gap: 10px; width: 100%; margin-bottom: 8px; padding: 11px 12px; text-align: left;
    border: 1px solid var(--sw-border); border-radius: 13px; background: var(--sw-surface-2); font-size: 12.5px; line-height: 1.6; color: var(--sw-text);
    box-shadow: inset 0 1px 0 var(--sw-panel-highlight);
    transition: border-color .2s, transform .2s, box-shadow .2s, background .2s; }
.starter-card svg { flex: none; width: 14px; height: 14px; margin-top: 3px; color: var(--sw-accent); }
.starter-card:hover { border-color: color-mix(in srgb, var(--sw-accent) 55%, transparent); background: var(--sw-raised); transform: translateY(-1px); box-shadow: 0 8px 20px color-mix(in srgb, var(--sw-accent) 14%, transparent); }
.chat-log { display: flex; flex-direction: column; gap: 12px; }
.message { display: flex; flex-direction: column; align-items: flex-start; animation: sw-in .3s ease both; }
.message.user { align-items: flex-end; }
@keyframes sw-in { from { opacity: 0; transform: translateY(6px); } }
.bubble { max-width: 92%; padding: 9px 13px; border-radius: 15px 15px 4px 15px; font-size: 13px; line-height: 1.6; white-space: pre-wrap; overflow-wrap: anywhere;
    color: #fff; background: linear-gradient(135deg, var(--sw-accent), color-mix(in srgb, var(--sw-accent) 68%, var(--sw-accent-2)));
    box-shadow: 0 6px 16px color-mix(in srgb, var(--sw-accent) 24%, transparent), inset 0 1px 0 rgba(255, 255, 255, .24); }
.system-line { gap: 6px; align-self: center; padding: 4px 10px; border-radius: 999px; font-size: 12px; color: var(--sw-muted); background: var(--sw-surface-2); border: 1px solid var(--sw-border); }
.system-line svg { width: 13px; height: 13px; }
.card { width: 100%; box-sizing: border-box; padding: 11px 12px; border-radius: 4px 15px 15px 15px; font-size: 13px; line-height: 1.55;
    background: var(--sw-surface-2); border: 1px solid var(--sw-border);
    box-shadow: inset 0 1px 0 var(--sw-panel-highlight), 0 4px 14px rgba(15, 30, 60, .05); }
.card-head { gap: 7px; font-weight: 600; }
.card-head svg { width: 15px; height: 15px; flex: none; }
.card.saved .card-head svg { color: var(--sw-ok); }
.card.failed, .card.stopped { border-color: color-mix(in srgb, var(--sw-danger) 35%, transparent); }
.card.failed .card-head, .card.stopped .card-head { font-weight: 500; color: var(--sw-danger); overflow-wrap: anywhere; }
.card.stopped .card-head { color: var(--sw-muted); }
.result-title { display: block; margin-top: 5px; font-size: 13.5px; font-weight: 600; overflow-wrap: anywhere; }
.meta { flex-wrap: wrap; gap: 6px; margin-top: 8px; }
.meta span { padding: 2px 8px; border-radius: 999px; font-size: 11px; color: var(--sw-muted); background: var(--sw-raised); border: 1px solid var(--sw-border); }
.card.pending { position: relative; overflow: hidden; border-color: color-mix(in srgb, var(--sw-accent) 35%, transparent); }
.card.pending .card-head { font-weight: 500; color: var(--sw-text); }
.elapsed { margin-left: auto; font-size: 11.5px; color: var(--sw-muted); font-variant-numeric: tabular-nums; font-weight: 400; }
.spinner { width: 13px; height: 13px; border-radius: 50%; border: 2px solid color-mix(in srgb, var(--sw-accent) 25%, transparent); border-top-color: var(--sw-accent); animation: sw-turn .8s linear infinite; }
.card-note { margin: 7px 0 0; font-size: 12px; color: var(--sw-warn); }
.code-tail { margin: 8px 0 0; padding: 8px 10px; max-height: 92px; overflow: hidden; border-radius: 8px; font: 11px/1.55 ui-monospace, SFMono-Regular, Consolas, monospace;
    color: var(--sw-code-text); background: var(--sw-code); white-space: pre; mask-image: linear-gradient(transparent, #000 40%); }
.progress-track { position: relative; height: 2px; margin-top: 9px; border-radius: 2px; overflow: hidden; background: color-mix(in srgb, var(--sw-accent) 15%, transparent); }
.progress-track i { position: absolute; inset: 0 auto 0 0; width: 40%; border-radius: inherit; background: linear-gradient(90deg, transparent, var(--sw-accent), var(--sw-accent-2)); animation: sw-slide 1.4s ease-in-out infinite; }
@keyframes sw-slide { from { transform: translateX(-100%); } to { transform: translateX(260%); } }
.card.issue { border-color: color-mix(in srgb, var(--sw-warn) 45%, transparent); background: color-mix(in srgb, var(--sw-warn) 8%, var(--sw-surface-2)); }
.card.issue .card-head svg { color: var(--sw-warn); }
.count { margin-left: auto; min-width: 20px; padding: 0 6px; border-radius: 999px; text-align: center; font-size: 11px; color: #fff; background: var(--sw-warn); }
.card.issue ul { margin: 7px 0 0; padding-left: 16px; font-size: 12px; color: var(--sw-text); }
.card.issue li { margin-bottom: 4px; overflow-wrap: anywhere; }
.card.issue code { display: block; margin-top: 3px; padding: 3px 7px; border-radius: 6px; font-size: 11px; white-space: pre-wrap; color: var(--sw-code-text); background: var(--sw-code); }
.card-actions { gap: 6px; margin-top: 9px; flex-wrap: wrap; }
.card-actions button { display: inline-flex; align-items: center; gap: 5px; height: 28px; padding: 0 11px; border-radius: 8px; font-size: 12px; border: 1px solid var(--sw-border); background: var(--sw-raised); }
.card-actions button svg { width: 13px; height: 13px; }
.card-actions button.primary { border: 0; color: #fff; background: linear-gradient(120deg, var(--sw-accent), var(--sw-accent-2)); }
.chat-composer { flex: none; padding: 6px 12px 12px; border-top: 0; }
.chips { gap: 6px; flex-wrap: nowrap; overflow-x: auto; margin-bottom: 8px; scrollbar-width: none; mask-image: linear-gradient(90deg, #000 85%, transparent); }
.chips button {
    flex: none; height: 27px; padding: 0 11px; border-radius: 999px; font-size: 12px;
    color: var(--sw-text); border: 1px solid var(--sw-border); background: var(--sw-surface-2);
    box-shadow: inset 0 1px 0 var(--sw-panel-highlight); white-space: nowrap;
    transition: border-color .18s, color .18s, background .18s, transform .18s;
}
.chips button:hover { border-color: var(--sw-accent); color: var(--sw-accent); background: var(--sw-raised); transform: translateY(-1px); }
.composer {
    border: 1px solid var(--sw-border); border-radius: 16px; background: var(--sw-raised);
    box-shadow: 0 2px 10px rgba(15, 30, 60, .04), inset 0 1px 0 var(--sw-panel-highlight);
    transition: border-color .2s ease, box-shadow .2s ease, background .2s ease;
}
.composer:focus-within {
    border-color: color-mix(in srgb, var(--sw-accent) 68%, transparent);
    box-shadow: 0 0 0 3px color-mix(in srgb, var(--sw-accent) 16%, transparent), 0 6px 18px rgba(15, 30, 60, .06);
}
.composer.is-fresh {
    border-color: color-mix(in srgb, var(--sw-accent-2) 60%, var(--sw-accent));
    box-shadow: 0 0 0 3px color-mix(in srgb, var(--sw-accent-2) 15%, transparent), 0 8px 22px color-mix(in srgb, var(--sw-accent) 12%, transparent);
}
textarea { display: block; box-sizing: border-box; width: 100%; min-height: 66px; max-height: 140px; padding: 11px 12px 4px; border: 0; border-radius: 14px; resize: none;
    color: var(--sw-text); background: transparent; font-size: 13px; line-height: 1.6; }
textarea:focus-visible { outline: none; }
textarea::placeholder { color: var(--sw-faint); }
.composer-tools { position: relative; justify-content: space-between; gap: 6px; min-height: 40px; padding: 3px 8px 8px 8px; }
.composer-tools-left { flex-wrap: wrap; gap: 5px; min-width: 0; flex: 1; }
.device-confirmation { display: flex; align-items: end; gap: 6px; padding: 5px 0 9px; font-size: 12px; color: var(--sw-muted); }
.device-confirmation label { flex: 1; min-width: 0; }
.device-confirmation .el-select { display: block; margin-top: 4px; }
.device-confirmation button { padding: 4px; border: 0; background: transparent; color: var(--sw-accent); }
.tool-pill {
    display: inline-flex; flex: none; align-items: center; gap: 4px; min-width: 0; max-width: 100%; height: 29px; padding: 0 9px;
    border: 1px solid var(--sw-border); border-radius: 999px; font-size: 11.5px; font-weight: 500; white-space: nowrap;
    color: var(--sw-muted); background: var(--sw-surface-2); box-shadow: inset 0 1px 0 var(--sw-panel-highlight);
    transition: background .18s ease, border-color .18s ease, color .18s ease, box-shadow .18s ease, transform .18s cubic-bezier(.22, 1, .36, 1);
}
.tool-pill svg { flex: none; width: 13px; height: 13px; }
.tool-pill:hover:not(:disabled) {
    color: var(--sw-accent); border-color: color-mix(in srgb, var(--sw-accent) 36%, var(--sw-border));
    background: var(--sw-raised); transform: translateY(-1px);
    box-shadow: inset 0 1px 0 var(--sw-panel-highlight), 0 4px 12px color-mix(in srgb, var(--sw-accent) 12%, transparent);
}
.tool-pill:active:not(:disabled) { transform: scale(.97); }
.pill-dot { flex: none; width: 6px; height: 6px; border-radius: 50%; background: var(--sw-faint); transition: background .18s ease, box-shadow .18s ease; }
.fresh-toggle[aria-pressed="true"] {
    color: var(--sw-accent); font-weight: 600;
    background: linear-gradient(135deg, color-mix(in srgb, var(--sw-accent) 14%, var(--sw-raised)), color-mix(in srgb, var(--sw-accent-2) 14%, var(--sw-raised)));
    border-color: color-mix(in srgb, var(--sw-accent) 48%, transparent);
    box-shadow: inset 0 1px 0 var(--sw-panel-highlight), 0 4px 14px color-mix(in srgb, var(--sw-accent) 18%, transparent);
}
.fresh-toggle[aria-pressed="true"] .pill-dot {
    background: linear-gradient(135deg, var(--sw-accent), var(--sw-accent-2));
    box-shadow: 0 0 0 3px color-mix(in srgb, var(--sw-accent) 22%, transparent);
}
.model-trigger { flex: 0 1 auto; min-width: 72px; max-width: min(192px, 100%); color: var(--sw-text); }
.model-trigger .model-name { min-width: 0; overflow: hidden; text-overflow: ellipsis; font-weight: 550; }
.picker-chevron { width: 11px; height: 11px; color: var(--sw-faint); transition: transform .2s cubic-bezier(.22, 1, .36, 1), color .18s ease; }
.picker-chevron.is-open { transform: rotate(180deg); color: var(--sw-accent); }
.model-trigger.is-open, .camera-trigger[aria-expanded="true"] {
    color: var(--sw-accent); border-color: color-mix(in srgb, var(--sw-accent) 46%, transparent);
    background: var(--sw-raised); box-shadow: 0 0 0 2px color-mix(in srgb, var(--sw-accent) 14%, transparent);
}
.tool-popover {
    position: absolute; left: 0; bottom: calc(100% + 10px); width: min(280px, 100%); max-height: min(230px, 36dvh);
    z-index: 9; display: flex; flex-direction: column; padding: 6px; box-sizing: border-box; border-radius: 16px;
    border: 1px solid var(--sw-panel-border); background: var(--sw-surface);
    -webkit-backdrop-filter: blur(22px) saturate(150%); backdrop-filter: blur(22px) saturate(150%);
    box-shadow: var(--sw-panel-shadow);
}
.popover-head { padding: 5px 8px 6px; font-size: 11px; font-weight: 600; color: var(--sw-faint); letter-spacing: .02em; }
.popover-search {
    width: 100%; height: 30px; box-sizing: border-box; margin-bottom: 5px; padding: 0 10px;
    border: 1px solid var(--sw-border); border-radius: 10px; background: var(--sw-raised);
    color: var(--sw-text); font-size: 12px; outline: none; transition: border-color .18s ease, box-shadow .18s ease;
}
.popover-search::placeholder { color: var(--sw-faint); }
.popover-search:focus { border-color: var(--sw-accent); box-shadow: 0 0 0 2px color-mix(in srgb, var(--sw-accent) 16%, transparent); }
.popover-list { display: flex; flex-direction: column; gap: 2px; overflow-y: auto; overscroll-behavior: contain; scrollbar-width: thin; }
.popover-option {
    display: flex; align-items: center; gap: 8px; width: 100%; min-height: 32px; padding: 6px 9px;
    border: 0; border-radius: 10px; background: transparent; color: var(--sw-text);
    text-align: left; font-size: 12.5px; transition: background .15s ease, color .15s ease;
}
.popover-option:hover { background: var(--sw-accent-soft); }
.popover-option.is-active { background: var(--sw-accent-soft); color: var(--sw-accent); font-weight: 600; }
.option-main { flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.option-badge {
    flex: none; padding: 1px 6px; border-radius: 999px; font-size: 10.5px; font-weight: 500;
    color: var(--sw-muted); background: var(--sw-surface-2); border: 1px solid var(--sw-border);
}
.option-check { flex: none; width: 14px; height: 14px; color: var(--sw-accent); }
.cam-dot { flex: none; width: 6px; height: 6px; border-radius: 50%; background: var(--sw-warn); }
.cam-dot.online { background: var(--sw-ok); box-shadow: 0 0 0 2px color-mix(in srgb, var(--sw-ok) 22%, transparent); }
.cam-dot.offline { background: var(--sw-faint); }
.popover-empty { padding: 12px 8px; text-align: center; font-size: 12px; color: var(--sw-faint); }
.sw-popover-enter-active, .sw-popover-leave-active { transition: opacity .16s ease, transform .18s cubic-bezier(.22, 1, .36, 1); transform-origin: bottom left; }
.sw-popover-enter-from, .sw-popover-leave-to { opacity: 0; transform: translateY(6px) scale(.97); }
.send {
    flex: none; display: inline-grid; place-items: center; width: 34px; height: 34px; margin-left: auto;
    border: 0; border-radius: 50%; color: #fff;
    background: linear-gradient(135deg, var(--sw-accent), var(--sw-accent-2));
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, .32), 0 6px 16px color-mix(in srgb, var(--sw-accent) 36%, transparent);
    transition: transform .18s cubic-bezier(.22, 1, .36, 1), filter .18s ease, box-shadow .18s ease;
}
.send svg { width: 16px; height: 16px; transition: transform .18s cubic-bezier(.22, 1, .36, 1); }
.send:hover:not(:disabled) {
    transform: translateY(-1px) scale(1.04); filter: brightness(1.06);
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, .36), 0 8px 20px color-mix(in srgb, var(--sw-accent) 44%, transparent);
}
.send:hover:not(:disabled) svg { transform: translateY(-1px); }
.send:active:not(:disabled) { transform: scale(.93); }
.send:disabled { background: var(--sw-surface-2); color: var(--sw-faint); box-shadow: inset 0 0 0 1px var(--sw-border); opacity: 1; }
.send.stop {
    background: linear-gradient(135deg, #e85d44, var(--sw-danger));
    box-shadow: 0 0 0 3px color-mix(in srgb, var(--sw-danger) 20%, transparent), 0 6px 16px color-mix(in srgb, var(--sw-danger) 34%, transparent);
}
.send.stop i { width: 10px; height: 10px; border-radius: 2.5px; background: #fff; }
.key-hint { margin: 6px 2px 0; color: var(--sw-faint); font-size: 11px; text-align: right; }
.notice { margin: 0 0 8px; color: var(--sw-muted); font-size: 12px; line-height: 1.5; overflow-wrap: anywhere; }
.notice.error { color: var(--sw-danger); }
.retry { margin: 0 0 8px; padding: 4px 10px; border: 1px solid var(--sw-border); border-radius: 8px; background: var(--sw-raised); color: var(--sw-accent); font-size: 12px; }
.confirm-backdrop {
    position: absolute; inset: 0; z-index: 12; display: grid; place-items: center; padding: 20px;
    background-color: var(--sw-backdrop); -webkit-backdrop-filter: blur(10px); backdrop-filter: blur(10px);
}
.confirm-card {
    width: min(324px, 100%); box-sizing: border-box; padding: 18px; border-radius: 18px;
    border: 1px solid var(--sw-confirm-border); background: var(--sw-confirm-bg);
    box-shadow: var(--sw-panel-shadow); text-align: left; color: var(--sw-text);
}
.confirm-head { display: flex; align-items: center; gap: 10px; }
.confirm-icon {
    display: inline-grid; place-items: center; flex: none; width: 34px; height: 34px; border-radius: 11px;
    color: var(--sw-danger); background: var(--sw-danger-soft);
    border: 1px solid color-mix(in srgb, var(--sw-danger) 28%, transparent);
}
.confirm-icon svg { width: 18px; height: 18px; }
.confirm-card h4 { margin: 0; font-size: 14.5px; font-weight: 650; color: var(--sw-text); }
.confirm-card p { margin: 10px 0 0; font-size: 12.5px; line-height: 1.6; color: var(--sw-muted); }
.confirm-actions { display: flex; justify-content: flex-end; gap: 8px; margin-top: 16px; }
.confirm-cancel, .confirm-danger {
    height: 33px; padding: 0 14px; border-radius: 10px; font-size: 12.5px; font-weight: 600;
    transition: background .18s, border-color .18s, filter .18s, transform .18s;
}
.confirm-cancel { border: 1px solid var(--sw-border); background: var(--sw-confirm-cancel-bg); color: var(--sw-text); }
.confirm-cancel:hover { background: var(--sw-surface-2); border-color: color-mix(in srgb, var(--sw-accent) 42%, transparent); }
.confirm-danger { border: 0; color: #fff; background: linear-gradient(135deg, #e04f38, #c2412d); box-shadow: 0 6px 16px color-mix(in srgb, var(--sw-danger) 32%, transparent); }
.confirm-danger:hover:not(:disabled) { filter: brightness(1.06); transform: translateY(-1px); }
.sw-confirm-enter-active { transition: background-color .15s ease; }
.sw-confirm-leave-active { transition: background-color .16s ease; }
.sw-confirm-enter-active .confirm-card { transition: transform .16s cubic-bezier(.22, 1, .36, 1), opacity .14s ease; }
.sw-confirm-leave-active .confirm-card { transition: transform .14s ease, opacity .14s ease; }
.sw-confirm-enter-from, .sw-confirm-leave-to { background-color: transparent; }
.sw-confirm-enter-from .confirm-card, .sw-confirm-leave-to .confirm-card { transform: scale(.95) translateY(6px); opacity: 0; }
@container scene-workspace (max-width: 620px) {
    .stage-name { flex-direction: column; align-items: flex-start; gap: 1px; }
    .scene-title { border: 0; padding: 0; font-size: 11px; max-width: 100%; }
}
@media (prefers-reduced-motion: reduce) {
    .chat-panel, .chat-panel.is-dragging-card, .scene-card-enter-active, .scene-card-leave-active,
    .sw-pos-toast-enter-active, .sw-pos-toast-leave-active,
    .sw-popover-enter-active, .sw-popover-leave-active,
    .sw-confirm-enter-active, .sw-confirm-leave-active,
    .sw-confirm-enter-active .confirm-card, .sw-confirm-leave-active .confirm-card,
    .chips button, .starter-card, .composer, .tool-pill, .pill-dot, .picker-chevron, .popover-option,
    .send, .send svg, .reset-pos-pill, .restore-pill { transition: none !important; }
    .tool-pill:hover:not(:disabled), .tool-pill:active:not(:disabled),
    .send:hover:not(:disabled), .send:hover:not(:disabled) svg, .send:active:not(:disabled) { transform: none !important; }
    .stage-canvas.generating::after, .progress-track i, .scene-status.generating i, .assistant-orb.busy::after, .message { animation: none; }
}
</style>
