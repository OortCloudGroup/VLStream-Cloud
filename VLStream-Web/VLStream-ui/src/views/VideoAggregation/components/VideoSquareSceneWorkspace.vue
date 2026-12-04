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
            <Teleport to="#square-scene-overlay">
            <div class="scene-overlay">
            <Transition name="scene-card">
                <aside v-if="panelOpen" :id="panelId" v-floating-drag.contained class="chat-panel" role="dialog"
                    :aria-labelledby="panelId + '-title'" @keydown.esc="closeOnEscape">
                    <header class="chat-head" data-drag-handle>
                        <span class="assistant-orb" :class="{ busy }" aria-hidden="true"><MagicStick /></span>
                        <div class="chat-title">
                            <h3 :id="panelId + '-title'">{{ $tp('场景助手') }}</h3>
                            <div class="chat-meta">
                                <span data-i18n-ignore>OortCloud</span>
                                <span class="scene-status" :class="statusTone" aria-live="polite"><i aria-hidden="true" />{{ $tp(status) }}</span>
                                <span v-if="saved" :title="$tp('版本')">v{{ revision }}</span>
                            </div>
                        </div>
                        <div class="stage-actions">
                            <button v-if="undoCount" type="button" class="icon-button" :disabled="busy" :title="$tp('回退到上一版')"
                                :aria-label="$tp('回退到上一版')" @click="undoLast"><RefreshLeft aria-hidden="true" /></button>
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
                        <button type="button" class="tool-select" :disabled="!saved || busy || needsReload"
                            @click="restoreDefault">{{ $tp('恢复默认布局') }}</button>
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
                        <form class="composer" @submit.prevent="submit()">
                            <textarea ref="field" v-model="prompt" maxlength="2000" rows="3" :aria-label="$tp('视图描述')"
                                :placeholder="$tp(fresh ? '描述要从头设计的新页面…' : saved ? '描述想增加的功能，或修改当前画面…' : '输入场景描述…')" @keydown="composerKeys" />
                            <div class="composer-tools">
                                <button v-if="saved" type="button" class="tool-select fresh-toggle" :aria-pressed="fresh" :disabled="busy"
                                    :title="$tp('下一次生成不参考当前页面，当前页面仍可回退')" @click="fresh = !fresh">
                                    <DocumentAdd aria-hidden="true" />{{ $tp('新页面') }}
                                </button>
                                <label v-if="devices.length && selectedCandidateIds === null" class="tool-select" :title="$tp('插入摄像头')"><VideoCamera aria-hidden="true" />
                                    <select value="" :aria-label="$tp('插入摄像头')" @change="insertCamera">
                                        <option value="">{{ $tp('插入摄像头') }}</option>
                                        <option v-for="device in devices" :key="device.id" :value="device.id">{{ device.deviceName }}</option>
                                    </select>
                                </label>
                                <button v-if="modelError && !choices" type="button" class="tool-select" @click="loadModels">
                                    <RefreshLeft aria-hidden="true" />{{ $tp('重新读取模型') }}
                                </button>
                                <label v-else class="tool-select model-select" :title="modelLabel">
                                    <SetUp aria-hidden="true" />
                                    <span class="model-name" data-i18n-ignore>{{ modelLabel || $tp('正在读取模型') }}</span>
                                    <ArrowDown aria-hidden="true" />
                                    <select v-model="selectedModel" :aria-label="$tp('本次生成模型')" :disabled="busy || !choices || loadingModels">
                                        <option value="">{{ choices?.defaultModel }} · {{ $tp('租户默认模型') }}</option>
                                        <option v-for="model in choices?.models" :key="model" :value="model">{{ model }}</option>
                                    </select>
                                </label>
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
                </aside>
            </Transition>
            </div>
            </Teleport>
        </div>
    </section>
</template>

<script setup>
import { computed, defineAsyncComponent, nextTick, onBeforeUnmount, onMounted, ref, shallowRef, watch } from 'vue'
import { ArrowDown, CircleCheck, Close, DocumentAdd, FullScreen, MagicStick, Moon, RefreshLeft, SetUp, Sunny, Top,
    TopRight, VideoCamera, Warning } from '@element-plus/icons-vue'
import { authManager } from '@/utils/auth'
import vFloatingDrag from '@/utils/floatingDrag'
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
const samples = {
    topology: { title: '园区视频链路 · 实时拓扑', html: topologySample },
    bim: { title: '智慧园区 · 三维 BIM', html: bimSample },
}
const defaultPage = { type: 'row', children: [{ type: 'canvas', grow: 4 }] }
const phase = ref('loading'), error = ref(''), needsReload = ref(false), field = ref(null)
const prompt = ref(''), revision = ref(0), saved = shallowRef(null), draft = shallowRef(null)
const studio = ref(null), thread = ref(null)
const panelId = computed(() => 'video-square-chat-' + props.mode)
const messages = ref([]), fullscreen = ref(false)
const point = ref(null), visible = ref(true), toast = ref(''), now = ref(Date.now())
const choices = shallowRef(null), selectedModel = ref(''), loadingModels = ref(false), modelError = ref('')
const runtimeErrors = shallowRef([]), fresh = ref(false)
const theme = ref(readTheme())
const deviceMap = computed(() => new Map(props.devices.map(device => [device.id, device])))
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
const modelLabel = computed(() => selectedModel.value || choices.value?.defaultModel || '')
const lastReplyFailed = computed(() => ['failed', 'stopped'].includes(messages.value.filter(m => m.role === 'assistant').at(-1)?.state))
const status = computed(() => phase.value === 'generating' ? '正在生成' : phase.value === 'loading' ? '正在载入'
    : phase.value === 'error' ? '需要重新载入' : runtimeErrors.value.length ? '页面运行有问题'
    : lastReplyFailed.value ? '上次生成失败' : saved.value ? '已保存至我的视图' : '内置示例')
const statusTone = computed(() => ({ generating: phase.value === 'generating', danger: phase.value === 'error' || lastReplyFailed.value,
    warn: !!runtimeErrors.value.length && phase.value !== 'generating', ok: !!saved.value && phase.value === 'ready' && !runtimeErrors.value.length }))
let request, identity, modelRequest, clock = 0, toastTimer = 0, userStopped = false
let followLatest = true, nextMessageId = 0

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
function syncFullscreen() { fullscreen.value = document.fullscreenElement === studio.value?.closest('.main-content') }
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
        nextTick(() => field.value?.focus({ preventScroll: true }))
        scrollToLatest()
        loadModels()
    }
}, { immediate: true })
function closeOnEscape(event) {
    if (event.isComposing) return
    event.preventDefault()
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
        if (!response.data?.defaultModel || !Array.isArray(response.data.models)) throw new Error('模型列表响应无效')
        choices.value = response.data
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
            prompt: instruction, model: selectedModel.value || undefined, revision: revision.value, fresh: startFresh || undefined,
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
async function restoreDefault() {
    if (phase.value !== 'ready' || !saved.value) return
    if (checkIdentity()) { await load(); return }
    if (!window.confirm(translatePhrase('恢复此视图的默认布局？当前模式的个人布局和历史版本将被清除。'))) return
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
    saved.value = draft.value = point.value = null
    prompt.value = error.value = ''
    selectedCandidateIds.value = null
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
function insertCamera(event) {
    const device = deviceMap.value.get(event.target.value)
    if (device) prompt.value = (prompt.value + (prompt.value ? ' ' : '') + device.deviceName).slice(0, 2000)
    event.target.value = ''
    field.value?.focus()
}
watch(() => props.active, active => {
    if (!active) { point.value = null; return }
    if (checkIdentity() || !needsReload.value) load()
    scrollToLatest()
}, { immediate: true })
watch(selectedDevice, device => { if (!device) point.value = null })
watch(phase, value => {
    clearInterval(clock)
    if (value === 'generating') clock = setInterval(() => { now.value = Date.now() }, 1000)
})
onMounted(() => {
    refreshIdentity()
    document.addEventListener('visibilitychange', refreshIdentity)
    document.addEventListener('fullscreenchange', syncFullscreen)
    window.addEventListener('vls-personal-scene-restored', reloadRestoredScene)
    window.addEventListener('storage', refreshIdentity)
    window.addEventListener('focus', refreshIdentity)
})
onBeforeUnmount(() => {
    request?.abort()
    modelRequest?.abort()
    clearInterval(clock)
    clearTimeout(toastTimer)
    document.removeEventListener('visibilitychange', refreshIdentity)
    document.removeEventListener('fullscreenchange', syncFullscreen)
    window.removeEventListener('vls-personal-scene-restored', reloadRestoredScene)
    window.removeEventListener('storage', refreshIdentity)
    window.removeEventListener('focus', refreshIdentity)
})
</script>

<style scoped>
.scene-workspace, .scene-overlay {
    --sw-bg: #e9eff7; --sw-stage: #f2f6fc; --sw-surface: rgba(255, 255, 255, .92); --sw-surface-2: #f4f7fc; --sw-raised: #ffffff;
    --sw-border: #d9e2ee; --sw-text: #13223a; --sw-muted: #5a6a80; --sw-faint: #8796ab;
    --sw-accent: #2f6bff; --sw-accent-2: #00b8d9; --sw-accent-soft: rgba(47, 107, 255, .1);
    --sw-ok: #0f9f6e; --sw-warn: #c27a0e; --sw-danger: #c2412d; --sw-shadow: 0 10px 30px rgba(20, 50, 100, .1);
    --sw-code: #1d2b45; --sw-code-text: #a7c4ff;
    container: scene-workspace / inline-size;
    display: flex; flex: 1; min-width: 0; min-height: 0;
    padding: 0; box-sizing: border-box;
    color: var(--sw-text); background: var(--sw-bg); overflow: hidden;
    transition: background .4s ease, color .3s ease;
}
.scene-workspace[data-theme="dark"] {
    --sw-bg: #060b16; --sw-stage: #0b1220; --sw-surface: rgba(14, 23, 41, .9); --sw-surface-2: rgba(22, 35, 60, .72); --sw-raised: #111c31;
    --sw-border: rgba(120, 160, 230, .18); --sw-text: #e6eefc; --sw-muted: #9badc8; --sw-faint: #6f819d;
    --sw-accent: #4d8dff; --sw-accent-2: #22d3ee; --sw-accent-soft: rgba(77, 141, 255, .14);
    --sw-ok: #2dd4a7; --sw-warn: #f5b041; --sw-danger: #ff7a66; --sw-shadow: 0 12px 40px rgba(0, 0, 0, .45);
    --sw-code: #070e1c; --sw-code-text: #8fb6ff;
}
.scene-workspace { position: absolute; inset: 0; }
.scene-overlay { position: absolute; inset: 0; z-index: 65; pointer-events: none; background: transparent; }
.scene-studio {
    position: relative; display: flex; flex: 1; min-width: 0; min-height: 0; overflow: hidden;
    background: var(--sw-stage);
}
.scene-studio:fullscreen { border-radius: 0; border: 0; }
.scene-stage { position: relative; display: flex; flex-direction: column; flex: 1; min-width: 0; min-height: 0; }
.chat-head, .stage-name, .stage-actions, .card-head, .composer-tools, .chips, .system-line, .meta, .card-actions { display: flex; align-items: center; }
.mode-badge, .assistant-orb { display: inline-grid; flex: none; place-items: center; width: 32px; height: 32px; border-radius: 10px; color: #fff;
    background: linear-gradient(135deg, var(--sw-accent), var(--sw-accent-2)); box-shadow: 0 6px 16px color-mix(in srgb, var(--sw-accent) 35%, transparent); }
.mode-badge svg, .assistant-orb svg { width: 17px; height: 17px; }
.stage-name { gap: 12px; min-width: 0; }
.stage-name h2, .chat-head h3, .starter h4 { margin: 0; color: var(--sw-text); font-size: 15px; font-weight: 650; line-height: 1.3; white-space: nowrap; }
.scene-title { padding-left: 12px; border-left: 1px solid var(--sw-border); color: var(--sw-muted); font-size: 12.5px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.chat-meta { display: flex; align-items: center; flex-wrap: wrap; gap: 2px 6px; margin-top: 3px; font-size: 11px; line-height: 1.4; color: var(--sw-muted); }
.scene-status { display: inline-flex; align-items: center; gap: 5px; }
.scene-status i { width: 4px; height: 4px; border-radius: 50%; background: currentColor; }
.scene-status.ok { color: var(--sw-ok); }
.scene-status.warn { color: var(--sw-warn); }
.scene-status.danger { color: var(--sw-danger); }
.scene-status.generating { color: var(--sw-accent); }
.scene-status.generating i { animation: sw-pulse 1.2s ease-in-out infinite; }
.stage-actions { flex: none; gap: 1px; }
.stage-actions .icon-button { width: 30px; min-width: 0; height: 30px; }
.stage-actions .dismiss { margin-left: 3px; }
button, select, textarea { font: inherit; color: inherit; }
button { cursor: pointer; }
button:disabled { cursor: default; opacity: .5; }
button:focus-visible, select:focus-visible, textarea:focus-visible { outline: 2px solid var(--sw-accent); outline-offset: 2px; }
.icon-button { display: inline-grid; place-items: center; width: 34px; height: 34px; padding: 0; border: 1px solid transparent; border-radius: 10px;
    background: transparent; color: var(--sw-muted); transition: background .2s, color .2s, border-color .2s; }
.icon-button svg { width: 17px; height: 17px; }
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
    background: var(--sw-surface); border: 1px solid var(--sw-border); box-shadow: var(--sw-shadow); backdrop-filter: blur(12px); white-space: nowrap; }
.toast-enter-active, .toast-leave-active { transition: opacity .25s, transform .25s; }
.toast-enter-from, .toast-leave-to { opacity: 0; transform: translate(-50%, 10px); }

.chat-panel {
    --card-width: min(390px, calc(100% - 16px));
    --card-height: min(690px, calc(100% - var(--toolbar-inset, 82px) - 12px), calc(100dvh - 100px));
    position: absolute; width: var(--card-width); height: var(--card-height);
    left: clamp(8px, var(--floating-left, calc(var(--assistant-x, 200px) - var(--card-width) / 2)), calc(100% - var(--card-width) - 8px));
    top: clamp(8px, var(--floating-top, max(var(--toolbar-inset, 82px), var(--assistant-y, 82px))), calc(100% - var(--card-height) - 8px));
    display: flex; flex-direction: column; box-sizing: border-box; overflow: hidden; pointer-events: auto; text-align: left;
    border: 1px solid rgb(255 255 255 / 72%); border-radius: 22px;
    background: linear-gradient(145deg, rgb(255 255 255 / 94%), rgb(239 245 255 / 88%));
    backdrop-filter: blur(28px) saturate(150%); box-shadow: inset 0 1px 0 #fff, 0 16px 48px #0003, 0 2px 8px #0001;
}
.scene-card-enter-active, .scene-card-leave-active { transition: transform .18s ease-out, opacity .16s ease; transform-origin: top center; }
.scene-card-enter-from, .scene-card-leave-to { transform: translateY(-6px) scale(.98); opacity: 0; }
.scene-card-leave-active { pointer-events: none; }
.chat-head[data-drag-handle] { cursor: grab; touch-action: none; user-select: none; }
.is-dragging-card .chat-head { cursor: grabbing; }
.chat-head { gap: 10px; flex: none; min-height: 60px; padding: 10px 12px 10px 14px; box-sizing: border-box; border-bottom: 1px solid var(--sw-border); }
.assistant-orb { width: 34px; height: 34px; border-radius: 50%; position: relative; }
.assistant-orb::after { content: ""; position: absolute; inset: -3px; border-radius: 50%; border: 2px solid transparent; border-top-color: var(--sw-accent-2); opacity: 0; }
.assistant-orb.busy::after { opacity: 1; animation: sw-turn 1s linear infinite; }
@keyframes sw-turn { to { transform: rotate(360deg); } }
.chat-title { min-width: 0; flex: 1; }
.chat-thread { flex: 1; min-height: 0; overflow: auto; overscroll-behavior: contain; scrollbar-width: thin; padding: 16px 14px; }
.starter h4 { font-size: 16px; white-space: normal; }
.starter p { margin: 6px 0 14px; color: var(--sw-muted); font-size: 13px; line-height: 1.65; }
.starter-card { display: flex; align-items: flex-start; justify-content: space-between; gap: 10px; width: 100%; margin-bottom: 8px; padding: 11px 12px; text-align: left;
    border: 1px solid var(--sw-border); border-radius: 12px; background: var(--sw-surface-2); font-size: 12.5px; line-height: 1.6; color: var(--sw-text);
    transition: border-color .2s, transform .2s, box-shadow .2s; }
.starter-card svg { flex: none; width: 14px; height: 14px; margin-top: 3px; color: var(--sw-accent); }
.starter-card:hover { border-color: color-mix(in srgb, var(--sw-accent) 55%, transparent); transform: translateY(-1px); box-shadow: 0 8px 20px color-mix(in srgb, var(--sw-accent) 15%, transparent); }
.chat-log { display: flex; flex-direction: column; gap: 12px; }
.message { display: flex; flex-direction: column; align-items: flex-start; animation: sw-in .3s ease both; }
.message.user { align-items: flex-end; }
@keyframes sw-in { from { opacity: 0; transform: translateY(6px); } }
.bubble { max-width: 92%; padding: 9px 12px; border-radius: 14px 14px 4px 14px; font-size: 13px; line-height: 1.6; white-space: pre-wrap; overflow-wrap: anywhere;
    color: #fff; background: linear-gradient(135deg, var(--sw-accent), color-mix(in srgb, var(--sw-accent) 70%, var(--sw-accent-2))); }
.system-line { gap: 6px; align-self: center; padding: 4px 10px; border-radius: 999px; font-size: 12px; color: var(--sw-muted); background: var(--sw-surface-2); }
.system-line svg { width: 13px; height: 13px; }
.card { width: 100%; box-sizing: border-box; padding: 10px 12px; border-radius: 4px 14px 14px 14px; font-size: 13px; line-height: 1.55;
    background: var(--sw-surface-2); border: 1px solid var(--sw-border); }
.card-head { gap: 7px; font-weight: 600; }
.card-head svg { width: 15px; height: 15px; flex: none; }
.card.saved .card-head svg { color: var(--sw-ok); }
.card.failed, .card.stopped { border-color: color-mix(in srgb, var(--sw-danger) 35%, transparent); }
.card.failed .card-head, .card.stopped .card-head { font-weight: 500; color: var(--sw-danger); overflow-wrap: anywhere; }
.card.stopped .card-head { color: var(--sw-muted); }
.result-title { display: block; margin-top: 4px; font-size: 13.5px; overflow-wrap: anywhere; }
.meta { flex-wrap: wrap; gap: 6px; margin-top: 7px; }
.meta span { padding: 1px 7px; border-radius: 6px; font-size: 11px; color: var(--sw-muted); background: var(--sw-raised); border: 1px solid var(--sw-border); }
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
.chat-composer { flex: none; padding: 10px 12px 12px; border-top: 1px solid var(--sw-border); }
.chips { gap: 6px; flex-wrap: nowrap; overflow-x: auto; margin-bottom: 8px; scrollbar-width: none; mask-image: linear-gradient(90deg, #000 85%, transparent); }
.chips button { flex: none; height: 26px; padding: 0 10px; border-radius: 999px; font-size: 12px; color: var(--sw-text); border: 1px solid var(--sw-border); background: var(--sw-surface-2); white-space: nowrap; transition: border-color .2s, color .2s; }
.chips button:hover { border-color: var(--sw-accent); color: var(--sw-accent); }
.composer { border: 1px solid var(--sw-border); border-radius: 14px; background: var(--sw-raised); transition: border-color .2s, box-shadow .2s; }
.composer:focus-within { border-color: color-mix(in srgb, var(--sw-accent) 70%, transparent); box-shadow: 0 0 0 3px color-mix(in srgb, var(--sw-accent) 18%, transparent); }
textarea { display: block; box-sizing: border-box; width: 100%; min-height: 66px; max-height: 140px; padding: 11px 12px 4px; border: 0; border-radius: 14px; resize: none;
    color: var(--sw-text); background: transparent; font-size: 13px; line-height: 1.6; }
textarea:focus-visible { outline: none; }
textarea::placeholder { color: var(--sw-faint); }
.composer-tools { flex-wrap: wrap; gap: 3px; min-height: 38px; padding: 0 6px 6px 8px; }
.tool-select select { max-width: 92px; }
.device-confirmation { display: flex; align-items: end; gap: 6px; padding: 5px 0 9px; font-size: 12px; color: var(--sw-muted); }
.device-confirmation label { flex: 1; min-width: 0; }
.device-confirmation .el-select { display: block; margin-top: 4px; }
.device-confirmation button { padding: 4px; border: 0; background: transparent; color: var(--sw-accent); }
.tool-select { display: inline-flex; flex: none; align-items: center; gap: 4px; min-width: 0; height: 28px; padding: 0 6px; border: 0; border-radius: 8px; font-size: 12px; white-space: nowrap; color: var(--sw-muted); background: transparent; }
.tool-select:hover:not(:disabled) { background: var(--sw-accent-soft); color: var(--sw-accent); }
.fresh-toggle[aria-pressed="true"] { color: var(--sw-accent); background: var(--sw-accent-soft); box-shadow: inset 0 0 0 1px color-mix(in srgb, var(--sw-accent) 45%, transparent); }
.tool-select svg { flex: none; width: 14px; height: 14px; }
.tool-select select { max-width: 112px; min-width: 0; border: 0; font-size: 12px; color: inherit; background: transparent; }
.tool-select select option { color: #13223a; }
.model-select { position: relative; max-width: min(190px, 100%); background: var(--sw-surface-2); color: var(--sw-text); }
.model-select .model-name { min-width: 0; overflow: hidden; text-overflow: ellipsis; }
.model-select svg:last-of-type { width: 11px; height: 11px; }
.model-select select { position: absolute; inset: 0; width: 100%; max-width: none; height: 100%; opacity: 0; cursor: pointer; }
.model-select:focus-within { outline: 2px solid var(--sw-accent); outline-offset: 1px; }
.send { flex: none; display: inline-grid; place-items: center; width: 32px; height: 32px; margin-left: auto; border: 0; border-radius: 10px; color: #fff;
    background: linear-gradient(135deg, var(--sw-accent), var(--sw-accent-2)); box-shadow: 0 4px 12px color-mix(in srgb, var(--sw-accent) 35%, transparent); }
.send svg { width: 16px; height: 16px; }
.send:disabled { background: var(--sw-surface-2); color: var(--sw-faint); box-shadow: none; opacity: 1; }
.send.stop { background: var(--sw-danger); box-shadow: none; }
.send.stop i { width: 10px; height: 10px; border-radius: 2px; background: #fff; }
.key-hint { margin: 6px 2px 0; color: var(--sw-faint); font-size: 11px; text-align: right; }
.notice { margin: 0 0 8px; color: var(--sw-muted); font-size: 12px; line-height: 1.5; overflow-wrap: anywhere; }
.notice.error { color: var(--sw-danger); }
.retry { margin: 0 0 8px; padding: 4px 10px; border: 1px solid var(--sw-border); border-radius: 8px; background: var(--sw-raised); color: var(--sw-accent); font-size: 12px; }
@container scene-workspace (max-width: 620px) {
    .stage-name { flex-direction: column; align-items: flex-start; gap: 1px; }
    .scene-title { border: 0; padding: 0; font-size: 11px; max-width: 100%; }
}
@media (prefers-reduced-motion: reduce) {
    .scene-card-enter-active, .scene-card-leave-active { transition: none; }
    .stage-canvas.generating::after, .progress-track i, .scene-status.generating i, .assistant-orb.busy::after, .message { animation: none; }
}
</style>
