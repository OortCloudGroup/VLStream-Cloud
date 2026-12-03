<template>
    <Teleport :to="portal">
        <Transition name="vls-assistant-panel">
            <section v-show="visible" ref="panelEl" id="vls-business-assistant" class="business-assistant"
                :class="{ 'has-model-dialog': modelImportTurn, 'is-dragging-card': isDragging }"
                :style="panelStyle" role="dialog"
                :aria-label="tp('VLS 业务助手')" @keydown.esc.stop="escapePanel">
                <header class="assistant-heading" data-drag-handle @pointerdown="onHeaderPointerDown">
                    <div v-click-outside="closeHistory" class="assistant-history">
                        <button ref="historyButton" class="history-toggle" type="button" :aria-expanded="historyOpen"
                            :aria-label="tp('本次对话的提问')" aria-controls="vls-assistant-turns" @click="historyOpen = !historyOpen">
                            <el-icon><Clock /></el-icon><span>{{ tp(turns.length ? '本次对话' : '新对话') }}</span>
                            <el-icon class="history-chevron" :class="{ 'is-open': historyOpen }"><ArrowDown /></el-icon>
                        </button>
                        <Transition name="vls-popover-fade">
                            <nav v-if="historyOpen" id="vls-assistant-turns" class="history-popover" :aria-label="tp('跳转到提问')">
                                <p v-if="!turns.length">{{ tp('暂无提问') }}</p>
                                <button v-for="entry in historyEntries" :key="entry.index" type="button"
                                    @click="jumpToTurn(entry.index)">{{ entry.question }}</button>
                            </nav>
                        </Transition>
                    </div>
                    <h2><span class="assistant-grip" aria-hidden="true"></span>{{ tp('VLS 业务助手') }}</h2>
                    <div class="assistant-heading-actions">
                        <button class="assistant-toolbar-button" type="button" :title="tp('新对话')" :aria-label="tp('新对话')"
                            @click="newConversation"><el-icon><Plus /></el-icon></button>
                        <button class="assistant-toolbar-button" type="button" :title="tp('收起为胶囊')" :aria-label="tp('收起为胶囊')"
                            @click="emit('close')">
                            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.7" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M20 4l-6 6m0-5v5h5M4 20l6-6m-5 0h5v5" /></svg>
                        </button>
                        <button class="assistant-toolbar-button" type="button" :title="tp('最小化为悬浮球')" :aria-label="tp('最小化为悬浮球')"
                            @click="emit('minimize-orb')"><el-icon><Minus /></el-icon></button>
                    </div>
                </header>
            <div ref="thread" class="assistant-thread" role="log" aria-live="polite">
                <div v-if="!turns.length" class="assistant-starters">
                    <h3>{{ tp('有什么可以帮您？') }}</h3>
                    <p>{{ tp('在 VLS 中查询业务数据，或选择下方操作。') }}</p>
                    <div class="assistant-chips">
                        <button v-for="item in suggestions" :key="item.label" type="button" @click="submit(tp(item.question))">
                            <el-icon :style="{ color: item.color }"><component :is="item.icon" /></el-icon>
                            <span>{{ tp(item.label) }}</span>
                        </button>
                    </div>
                </div>
                <article v-for="(turn, index) in turns" :key="index" class="assistant-turn" :data-turn-index="index" tabindex="-1">
                    <div v-if="!turn.continuation" class="assistant-question" data-i18n-ignore translate="no">{{ turn.question }}</div>
                    <template v-if="turn.result">
                        <div class="assistant-answer" data-i18n-ignore translate="no">
                            <p v-for="(paragraph, part) in assistantAnswerParagraphs(turn.result, translateUiMessage)" :key="part">{{ paragraph }}</p>
                        </div>
                        <AssistantDatasetUpload v-if="turn.result.attachment" :attachment="turn.result.attachment"
                            :available="visible && index === turns.length - 1 && !pending" />
                        <AssistantImportProgress v-if="turn.result.remoteImport && visible && index === turns.length - 1 && datasetSourceAllowed"
                            :target="turn.result.remoteImport" @finished="finishImport(turn, $event)" />
                        <AssistantAnnotationProgress v-if="turn.result.bulkAnnotation && visible && index === turns.length - 1 && annotationProgressAllowed(turn)"
                            :target="turn.result.bulkAnnotation" @finished="finishAnnotationProgress(turn, $event)" />
                        <DatasetSourceEditor v-if="turn.result.s3Registration && visible && index === turns.length - 1 && !pending && datasetSourceAllowed"
                            s3-only :available="() => sourceFormCurrent(turn)" @saved="useSavedSource(turn, $event)" @close="closeSourceForm(turn)" />
                        <div v-if="turn.result.nativeFlow === 'model-import' && turn.result.modelImport && index === turns.length - 1 && modelImportAllowed"
                            class="assistant-links">
                            <button type="button" :disabled="pending" @click="openModelImport(turn)">{{ tp('选择模型文件') }}</button>
                            <ModelImportDialog :model-value="visible && modelImportTurn === turn" :initial-values="turn.result.modelImport" :portal="portal"
                                @update:model-value="open => { if (!open && modelImportTurn === turn) modelImportTurn = null }"
                                @imported="finishModelImport(turn, $event)" @unverified="finishModelImport(turn, $event, true)" />
                        </div>
                        <AssistantAnnotationEditor v-if="turn.result.annotationEditor" :target="turn.result.annotationEditor"
                            :available="visible && index === turns.length - 1 && !pending" />
                        <AssistantQualitySample v-if="turn.result.qualitySample" :target="turn.result.qualitySample"
                            :available="visible && index === turns.length - 1 && !pending" />
                        <AssistantPredictionPreview v-if="turn.result.predictionPreview" :target="turn.result.predictionPreview"
                            :available="visible && index === turns.length - 1 && !pending" :load="predictionReview.preview"
                            :review="predictionReview.review" :allowed="predictionAllowed" @reviewed="finishPredictionReview(turn, $event)" />
                        <div v-if="turn.result.action === 'guide_workflow'" class="assistant-links">
                            <button v-for="item in guidedEntries(turn.result.workflowStarts)" :key="item" type="button" :disabled="pending" @click="submit(item)">{{ tp(item) }}</button>
                        </div>
                        <div v-if="turn.result.preview?.id" class="assistant-operation">
                            <p data-i18n-ignore>{{ turn.result.preview.summary }}</p>
                            <small v-if="!turn.operation && turn.result.preview.expiresAt">{{ tp('有效期至') }} {{ formatDateTime(turn.result.preview.expiresAt) }}</small>
                            <p v-if="turn.operation" role="status">{{ translateUiMessage(turn.operation) }}</p>
                            <div v-else class="assistant-links">
                                <button type="button" class="confirm-operation" @click="act(turn, true)">{{ tp('确认执行') }}</button>
                                <button type="button" @click="act(turn, false)">{{ tp('取消') }}</button>
                            </div>
                        </div>
                        <div v-if="turn.result.action === 'navigate'" class="assistant-links">
                            <RouterLink v-for="page in availableLinks(turn.result.paths)" :key="page.path" :to="page.path">
                                {{ page.localized.slice(-2).join(' › ') }}<el-icon><Right /></el-icon>
                            </RouterLink>
                        </div>
                        <div v-if="turn.result.action === 'continue_page' && !turn.navigationDone" class="assistant-links scene-actions">
                            <button v-for="page in availableLinks(turn.result.paths)" :key="page.path" type="button" class="scene-link"
                                :disabled="pending || !!continuingTurn" @click="continueOnPage(turn, page.path)">
                                {{ translateUiMessage('前往「' + page.localized.slice(-2).join(' › ') + '」继续办理') }}<el-icon><Right /></el-icon>
                            </button>
                        </div>
                        <div v-if="turn.result.action === 'edit_scene' && canOpenScene" class="assistant-links scene-actions">
                            <button v-for="mode in sceneTargets(turn.result.sceneMode)" :key="mode" type="button" class="scene-link"
                                @click="draftScene(turn, mode)"><el-icon><EditPen /></el-icon>{{ tp(sceneLabels[mode]) }}</button>
                        </div>
                        <div v-if="turn.result.sources?.length" class="assistant-evidence">
                            <span data-i18n-ignore>{{ tp('数据来源') }} · {{ turn.result.sources.map(source => tp(source)).join(' / ') }}</span>
                            <time v-if="turn.result.queriedAt" :datetime="turn.result.queriedAt">{{ formatDateTime(turn.result.queriedAt) }}</time>
                            <div v-if="sourcePages(turn.result.tools).length" class="assistant-links">
                                <RouterLink v-for="page in sourcePages(turn.result.tools)" :key="page.path" :to="page.path">
                                    {{ tp(page.label) }}<el-icon><Right /></el-icon>
                                </RouterLink>
                            </div>
                        </div>
                    </template>
                    <p v-else-if="turn.error" class="assistant-failure" role="alert">{{ translateUiMessage(turn.error) }}</p>
                    <p v-else class="assistant-wait" role="status">
                        <span class="vls-assistant-pearl assistant-wait-orb" data-state="thinking" aria-hidden="true"></span>
                        <span>{{ tp('正在查询业务数据…') }}</span>
                    </p>
                </article>
            </div>
            <footer class="assistant-footer">
                <button v-if="sceneEditor" class="scene-link" type="button" @click="editScene">
                    <el-icon><EditPen /></el-icon>{{ tp('编辑当前场景') }}
                </button>
                <form @submit.prevent="submit(draft)">
                    <span class="vls-assistant-pearl" :data-state="pending ? 'thinking' : 'idle'" aria-hidden="true"></span>
                    <textarea ref="field" v-model="draft" rows="1" maxlength="1000" :aria-label="tp('输入业务问题')"
                        :placeholder="placeholder" @keydown="composerKeys" />
                    <button class="send-button" type="submit" :disabled="pending || !draft.trim()"
                        :aria-label="tp('发送问题')" :title="tp('发送问题')"><el-icon><Top /></el-icon></button>
                </form>
                <p class="composer-hint">{{ tp('Enter 发送 · Shift + Enter 换行') }}</p>
            </footer>
        </section>
        </Transition>
    </Teleport>
</template>

<script setup>
import { computed, defineAsyncComponent, nextTick, onMounted, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ClickOutside as vClickOutside, ElMessage } from 'element-plus'
import { ArrowDown, Bell, Clock, Cpu, DataAnalysis, EditPen, Files, Minus, Plus, Pointer, Right, Top, VideoCamera } from '@element-plus/icons-vue'
import { anchorFromRect, computeAnchoredPosition, exceedsDragThreshold } from '@/utils/assistantShellState.mjs'
import { formatDateTime, translatePhrase as tp, translateUiMessage } from '@/i18n'
import { queryBusinessAssistant, confirmAssistantAction, cancelAssistantAction, loadAssistantMemory, eraseAssistantMemory, rememberAssistantQuestion } from '@/api/businessAssistant'
import { actionMenuPages, assistantMenuPages, matchAssistantNavigation } from '@/utils/assistantNavigation.mjs'
import { planPageStep, preparePageStep, performPageStep } from '@/utils/assistantPageOperations.mjs'
import { createPageTask } from '@/utils/assistantPageTask.mjs'
import { assistantAnswerParagraphs, createAssistantConversation } from '@/utils/assistantConversation.mjs'
import { authManager } from '@/utils/auth'
import { createAssistantDatasetFlows, startsDatasetFlow, continuesTrainingReadiness } from '@/utils/assistantDatasetFlows.mjs'
import { createFrameExtraction, startsFrameExtraction } from '@/utils/assistantFrameExtraction.mjs'
import { createAssistantVideoFlows, startsVideoFlow, inspectRecordingClip, readPreviewFrame } from '@/utils/assistantVideoFlows.mjs'
import { createNativeRouter, startsNewAssistantRequest } from '@/utils/assistantNativeRouter.mjs'
import { isGuidedCatalogEntry, startSuggestedWorkflow } from '@/utils/assistantGuidedWorkflow.mjs'
import { createPredictionReview, startsPredictionList, continuesPredictionList, predictionMenu, isPredictionDecision, chooseViewedCandidate } from '@/utils/assistantPredictionReview.mjs'
import { createAssistantComputeBilling, startsBillingFlow } from '@/utils/assistantComputeBilling.mjs'
import { createAssistantTrainingFlow, startsTrainingFlow } from '@/utils/assistantTrainingFlow.mjs'
import { createAssistantAnnotationFlow, startsAnnotationFlow } from '@/utils/assistantAnnotationFlow.mjs'
import { createAssistantAlgorithmFlow, startsAlgorithmFlow } from '@/utils/assistantAlgorithmFlow.mjs'
import { createModelImportFlow, startsModelImport, modelImportReceiptText } from '@/utils/assistantModelImport.mjs'
import { createModelFilesFlow, startsModelFiles } from '@/utils/assistantModelFiles.mjs'
import { canAccessPage } from '@/utils/menuAccess.mjs'
import { menuPermissions, navigationUser } from '@/utils/menuAccessState'

const props = defineProps({ visible: Boolean, sceneEditor: Function, tenantMode: String, menuGroups: { type: Array, default: () => [] },
    modelValue: {type:String, default:''}, placeholder:String, takeInitialQuestion:Function,
    anchor: { type: Object, default: null }, panelOrigin: { type: String, default: '50% 100%' } })
const emit = defineEmits(['close', 'minimize-orb', 'open-scene', 'update:modelValue', 'update:anchor', 'ready', 'pending-change'])
const route = useRoute()
const router = useRouter()
const menuPages = computed(() => assistantMenuPages(props.menuGroups, tp))
const AssistantDatasetUpload = defineAsyncComponent(() => import('./AssistantDatasetUpload.vue'))
const AssistantImportProgress = defineAsyncComponent(() => import('./AssistantImportProgress.vue'))
const AssistantAnnotationProgress = defineAsyncComponent(() => import('./AssistantAnnotationProgress.vue'))
function annotationProgressAllowed(turn) {
    const path = turn.result.bulkAnnotation.mode === 'llm' ? '/llm-smart-annotation' : '/smart-annotation'
    return menuPages.value.some(page => page.path === path)
}
function finishAnnotationProgress(turn, answer) {
    if (!syncSession() && turn === turns.value.at(-1) && turn.result?.bulkAnnotation && annotationProgressAllowed(turn))
        turn.result = {...turn.result, bulkAnnotation:undefined, answer}
}
function finishImport(turn, text) {
    if (turn.result?.remoteImport && turn === turns.value.at(-1) && datasetSourceAllowed.value)
        turn.result = {...turn.result, remoteImport:undefined, answer:turn.result.answer + '\n' + text}
}
const DatasetSourceEditor = defineAsyncComponent(() => import('@/views/AlgorithmTraining/components/DatasetSourceEditor.vue'))
const ModelImportDialog = defineAsyncComponent(() => import('@/components/BusinessAssistant/ModelImportDialog.vue'))
const modelImportTurn = shallowRef(null)
const verifiedImports = new WeakMap()
const modelImportAllowed = computed(() => menuPages.value.some(page => page.path === '/algorithm-model'))
function openModelImport(turn) {
    if (props.visible && !syncSession() && modelImportAllowed.value && turn === turns.value.at(-1)) modelImportTurn.value = turn
}
function finishModelImport(turn, receipt, unverified = false) {
    if (syncSession() || !modelImportAllowed.value || turn !== turns.value.at(-1) || !turn.result?.modelImport) return
    const answer = !unverified && modelImportReceiptText(receipt)
    const id = typeof receipt?.id === 'string' && /^[1-9]\d{0,18}$/.test(receipt.id) ? ' #' + receipt.id : ''
    if (answer) verifiedImports.set(turn, receipt.id)
    turn.result = {tools:[], sources:['算法模型'], answer:answer || '模型' + id + '导入结果待核实。请在算法模型中核对这次提交。'}
    modelImportTurn.value = null
}
const datasetSourceAllowed = computed(() => menuPages.value.some(page => page.path === '/data-management'))
function sourceFormCurrent(turn) {
    return props.visible && datasetSourceAllowed.value && turn === turns.value.at(-1) && turn.result?.s3Registration?.expiresAt > Date.now()
}
function closeSourceForm(turn) {
    if (turn.result?.s3Registration) {
        turn.result = {...turn.result, s3Registration:false, answer:'可回复“刷新来源”选择已登记的 S3 来源。'}
    }
}
function useSavedSource(turn, receipt) {
    if (!sourceFormCurrent(turn)) return
    const id = String(receipt?.id || '')
    if (receipt?.sourceType !== 's3' || !/^[1-9]\d{0,18}$/.test(id) || typeof receipt.id === 'number' && !Number.isSafeInteger(receipt.id)) return
    turn.result = {...turn.result, s3Registration:false, answer:'已登记 S3 来源 #' + id + '。'}
    submit('#' + id, true)
}
const AssistantAnnotationEditor = defineAsyncComponent(() => import('./AssistantAnnotationEditor.vue'))
const AssistantQualitySample = defineAsyncComponent(() => import('./AssistantQualitySample.vue'))
const AssistantPredictionPreview = defineAsyncComponent(() => import('./AssistantPredictionPreview.vue'))
const predictionAllowed = path => menuPages.value.some(page => page.path === path)
const predictionReview = createPredictionReview(() => import('@/api/smartAnnotation'), expirePredictions)
function finishPredictionReview(turn, answer) {
    if (props.visible && turn === turns.value.at(-1) && turn.result?.predictionPreview)
        turn.result = {...turn.result, predictionPreview:undefined, answer}
}
function expirePredictions() {
    predictionReview.clear()
    for (const turn of turns.value) {
        if (turn.result?.predictionList) turn.result = {answer:'候选列表已关闭，请重新查询。',tools:[]}
    }
}
function download(blob, filename) {
    const url = URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = url
    link.download = filename
    link.click()
    setTimeout(() => URL.revokeObjectURL(url), 1000)
}
async function hashArtifact(blob, signal) {
    const { hashFile } = await import('@/utils/datasetFileUpload')
    return hashFile(blob, signal, undefined, '已取消文件校验。')
}
const datasetFlows = createAssistantDatasetFlows(async () => {
    const [projects, generation, imports, labels, annotations] = await Promise.all([import('@/api/dataManagement'), import('@/utils/datasetGeneration'), import('@/api/datasetImport'), import('@/api/annotationLabel'), import('@/api/datasetAnnotation')])
    return { ...projects, ...generation, ...imports, ...labels, ...annotations, download }
})
const videoFlows = createAssistantVideoFlows(async () => {
    const [catalog, recordings, devices, shares, videoTools, tunnels] = await Promise.all([
        import('@/api/videoDeviceCatalog'), import('@/api/platformRecording'),
        import('@/api/vlstreamMqttDevice'), import('@/api/videoDeviceSharing'), import('@/utils/videoSquareCatalog'), import('@/api/ipcTunnel'),
    ])
    return { catalog: catalog.getVideoDeviceCatalog, recording: recordings.platformRecording, inspect: inspectRecordingClip, previewFrame: readPreviewFrame,
        detail: devices.getMqttDeviceDetail, upgrade: devices.deployMqttDeviceFirmware, sharing: shares.deviceSharingApi,
        matches:videoTools.matchesVideoDevice, canPreview:videoTools.canPreviewVideoSource, ipcStatus:tunnels.getIpcTunnelStatus }
})
let pageTask, nextStepId = 0
const billingFlows = createAssistantComputeBilling(async () => {
    const modules = await Promise.all([import('@/api/computeBilling'),import('@/api/compute'),
        import('@/utils/computePlatformAuth'),import('@/utils/computeIdentityRequest')])
    return Object.assign({}, ...modules)
})
const trainingFlows = createAssistantTrainingFlow(async () => {
    const modules = await Promise.all([import('@/api/algorithmTraining'),import('@/api/algorithmAnnotation'),
        import('@/api/algorithmManagement'),import('@/api/algorithmModel'),import('@/api/compute'),
        import('@/api/videoDeviceCatalog'),import('@/api/deviceModelCatalog'),
        import('@/api/modelDispatchBatch'),import('@/api/vlstreamMqttDevice'),
        import('@/utils/computePlatformAuth'),import('@/utils/computeIdentityRequest')])
    return Object.assign({ download, hashArtifact }, ...modules)
})
const modelFiles = createModelFilesFlow(async () => {
    const [models, identity] = await Promise.all([import('@/api/algorithmModel'), import('@/utils/computeIdentityRequest')])
    return {getModelById:models.getModelById, readModelArtifact:models.readModelArtifact,
        captureComputeIdentity:identity.captureComputeIdentity, hashArtifact, download}
})
const nativeDomains = [
    { id:'frames', starts:startsFrameExtraction, run:createFrameExtraction(async () => {
        const [projects, imports] = await Promise.all([import('@/api/dataManagement'),import('@/api/datasetImport')])
        return {...projects,...imports}
    }) },
    { id:'algorithm', starts:startsAlgorithmFlow, run:createAssistantAlgorithmFlow(() => import('@/api/algorithmManagement')) },
    { id:'model-import', starts:startsModelImport, run:createModelImportFlow() },
    { id:'model-files', starts:startsModelFiles, run:modelFiles },
    { id:'predictions', starts:startsPredictionList, continues:continuesPredictionList, run:predictionReview.run },
    { id:'annotation', starts:startsAnnotationFlow, run:createAssistantAnnotationFlow(async () => {
        const modules = await Promise.all([import('@/api/smartAnnotation'), import('@/api/dataManagement'), import('@/api/compute')])
        return Object.assign({}, ...modules)
    }) },
    { id:'dataset', starts:startsDatasetFlow,
        continues:(question, previous) => continuesTrainingReadiness(question, previous) || previous?.sampleQuality &&
            /^查看\s*(?:#\d+|第[零一二两三四五六七八九十\d]+(?:张|个|份|号)?(?:样本|图片)?)$/.test(question),
        run:(body,ctx)=>datasetFlows(body,ctx.allowed('/data-management'),() => ctx.current() && ctx.allowed('/data-management')) },
    { id:'video', starts:startsVideoFlow, run:videoFlows },
    { id:'billing', starts:startsBillingFlow, run:(body,ctx)=>billingFlows(body,ctx.allowed('/compute-market'),ctx.current) },
    { id:'training', starts:text => !startsModelFiles(text) && startsTrainingFlow(text),
        run:(body,ctx)=>trainingFlows({...body,signal:ctx.signal},ctx.allowed,ctx.current) },
]
const dispatchNative = createNativeRouter(nativeDomains)
function guidedEntries(entries) {
    const allowed = new Set(menuPages.value.map(page => page.path))
    const routes = [
        [startsDatasetFlow, '/data-management'], [startsTrainingFlow, '/algorithm-training'],
        [startsFrameExtraction, '/data-management'],
        [startsAlgorithmFlow, '/algorithm-management'],
        [startsModelImport, '/algorithm-model'],
        [startsBillingFlow, '/compute-market'],
        [startsAnnotationFlow, text => text.includes('大模型') ? '/llm-smart-annotation' : '/smart-annotation'],
        [startsPredictionList, predictionMenu],
        [startsVideoFlow, text => text.includes('固件') ? '/vlstream/device' : text.includes('共享') ? '/video-square' : '/video-playback'],
    ]
    return [...new Set(Array.isArray(entries) ? entries : [])].filter(item => isGuidedCatalogEntry(item) && routes.some(([matches,path]) =>
        matches(item) && allowed.has(typeof path === 'string' ? path : path(item))))
}
const continuingTurn = shallowRef(null)
function availableLinks(paths) {
    return menuPages.value.filter(page => paths?.includes(page.path))
}
async function queryOrNavigate(body, signal) {
    const identity = authManager.getIdentitySnapshot()
    const context = {
        rememberQuestion: rememberAssistantQuestion,
        allowed: path => menuPages.value.some(page => page.path === path),
        identityCurrent: () => authManager.isIdentityCurrent(identity),
        importedModelId: () => verifiedImports.get(turns.value.at(-2)),
        current: () => !signal.aborted && authManager.isIdentityCurrent(identity),
        navigate: async target => {
            await router.push(target)
            if (route.path !== target.path) throw Error('无法进入所选设备的业务页面。')
        },
        signal,
    }
    const nativeAnswer = await dispatchNative(body, turns.value.at(-2)?.result, context)
    if (nativeAnswer) return nativeAnswer
    if (isPredictionDecision(body.question)) return {data:{answer:chooseViewedCandidate,tools:[]}}
    if (body.clarificationId) return queryBusinessAssistant(body,signal)
    if (approvalReply.test(body.question) || cancelReply.test(body.question)) {
        return { data:{answer:'当前没有等待此回复的操作，请重新描述要办理的业务。',tools:[]} }
    }
    const matches = matchAssistantNavigation(body.question, menuPages.value)
    if (matches.length) return { data: { action: 'navigate', paths: matches.map(page => page.path), tools: [],
        answer: matches.length === 1 ? '页面入口' : '请选择要打开的页面。' } }
    const from = route.fullPath
    const stillHere = () => !signal.aborted && from === route.fullPath && authManager.isIdentityCurrent(identity)
    const mentioned = actionMenuPages(body.question, menuPages.value)
    const resumed = continuingTurn.value?.page === route.path && continuingTurn.value.turn.question === body.question
    const manual = preparePageStep(body.question)
    if (!manual && !resumed) {
        const response = await queryBusinessAssistant(body, signal)
        if (response.data?.action === 'guide_workflow') {
            return startSuggestedWorkflow(response, body, {
                available:entry => guidedEntries([entry]).length === 1,
                current:() => props.visible && stillHere(),
                start:(initial, current) => dispatchNative(initial, null, {...context,current,rememberQuestion:undefined}),
                remember:rememberAssistantQuestion, signal,
            })
        }
        if (response.data?.action !== 'plan_page' || !stillHere()) return response
    }
    if (!manual && !resumed && mentioned.length && !(mentioned.length === 1 && mentioned[0].path === route.path)) {
        return { data: { action: 'continue_page', paths: mentioned.map(p => p.path), tools: [],
            answer: '请选择办理页面，助手会带上这条请求。' } }
    }
    let capabilities
    const task = createPageTask({
        question: body.question, singleStep: manual, perform: performPageStep, previewId: () => 'page-' + ++nextStepId,
        current: () => pageTask === task && props.visible && route.fullPath === from && authManager.isIdentityCurrent(identity),
        async plan(context, activeSignal) {
            const deepReasoning = context.history.length >= 2 || /再|然后|随后|分别|排查|分析|诊断|全流程|并且|并提交|investigate|and then/i.test(context.question)
            if (deepReasoning && !capabilities) {
                const { getAssistantHighReasoningModels } = await import('@/api/oortCloudAccount.js')
                capabilities = await getAssistantHighReasoningModels(props.tenantMode, activeSignal)
            }
            return planPageStep({ ...context, deepReasoning, highReasoningModels: capabilities }, activeSignal)
        },
    })
    pageTask = task
    return { data: await task.advance(signal) }
}

const approvalReply = /^(确认(?:执行|办理)?|同意(?:执行)?|confirm|yes)[。.!！]?$/i
const cancelReply = /^(取消(?:本次(?:办理|操作)?)?|停止办理|算了|cancel|no)[。.!！]?$/i
async function queryWithPageTask(body, signal) {
    const task = pageTask
    if (!task || task.phase === 'done') return queryOrNavigate(body, signal)
    if (cancelReply.test(body.question)) {
        expirePageStep('已取消后续办理。')
        return { data: { answer: '已取消后续办理。', tools: [] } }
    }
    if (task.phase === 'asking' && !nativeDomains.some(domain => domain.starts(body.question)) && !startsNewAssistantRequest(body.question)) {
        return { data: await task.advance(signal, body.question) }
    }
    if (task.phase === 'confirming' && approvalReply.test(body.question)) {
        const id = task.approval
        const previewTurn = turns.value.at(-2)
        if (previewTurn?.result?.preview?.id === id && !previewTurn.operation) {
            previewTurn.operation = '已确认本步。'
            return { data: await task.advance(signal, null, id) }
        }
    }
    expirePageStep()
    return queryOrNavigate(body, signal)
}
const { pending, turns, syncIdentity, syncScope, clear, send, restore, newConversation: startConversation } = createAssistantConversation({
    auth: authManager, query: queryWithPageTask, loadMemory: loadAssistantMemory, eraseMemory: eraseAssistantMemory,
})
watch([() => props.visible, () => turns.value.at(-1), modelImportAllowed], ([visible, latest, allowed]) => {
    if (!visible || !allowed || latest !== modelImportTurn.value) modelImportTurn.value = null
}, { flush:'sync' })
const starters = [
    { label:'设备在线情况', question:'现在有多少台设备在线？', path:'/video-square', icon:VideoCamera, color:'#377ee9' },
    { label:'查看今日告警', question:'今天有多少告警？', path:'/event-management', icon:Bell, color:'#9056d9' },
    { label:'查看训练任务', question:'列出训练任务', path:'/algorithm-training', icon:DataAnalysis, color:'#258baf' },
    { label:'浏览数据集', question:'列出数据集', path:'/data-management', icon:Files, color:'#1b977d' },
    { label:'查看算法模型', question:'列出模型', path:'/algorithm-model', icon:Cpu, color:'#d55c84' },
]
const suggestions = computed(() => {
    const available = new Set(menuPages.value.map(page => page.path))
    const allowed = starters.filter(item => available.has(item.path))
    return allowed.length ? allowed : [{label:'当前页可以做什么？',question:'当前页可以做什么？',icon:Pointer,color:'#377ee9'}]
})
const historyOpen = ref(false)
const historyButton = ref(null)
const historyEntries = computed(() => turns.value.map((turn, index) => ({question:turn.question,index,continuation:turn.continuation}))
    .filter(entry => !entry.continuation).reverse())
function closeHistory() { historyOpen.value = false }
function escapePanel() {
    if (!historyOpen.value) return emit('close')
    closeHistory()
    historyButton.value?.focus()
}
function jumpToTurn(index) {
    closeHistory()
    const article = thread.value?.querySelector('[data-turn-index="' + index + '"]')
    if (!article) return
    thread.value.scrollTop += article.getBoundingClientRect().top - thread.value.getBoundingClientRect().top - 16
    article.focus({preventScroll:true})
}
watch(() => props.visible, closeHistory)
const pages = [
    { tools: ['device_stats', 'device_list'], path: '/video-square', label: '视频广场' },
    { tools: ['event_stats', 'event_list'], path: '/event-management', label: '事件管理' },
    { tools: ['algorithm_stats', 'algorithm_list'], path: '/algorithm-management', label: '算法管理' },
    { tools: ['dataset_stats', 'dataset_list'], path: '/data-management', label: '数据集管理' },
    { tools: ['training_stats', 'training_list'], path: '/algorithm-training', label: '算法训练' },
    { tools: ['model_stats', 'model_list'], path: '/algorithm-model', label: '算法模型' },
    { tools: ['user_count'], path: '/system/users', label: '用户管理' },
    { tools: ['role_count'], path: '/system/roles', label: '角色管理' },
    { tools: ['department_count'], path: '/system/depts', label: '部门管理' },
]
function sourcePages(tools) {
    return pages.filter(page => page.tools.some(tool => tools?.includes(tool)) &&
        menuPages.value.some(item => item.path === page.path))
}
const draft = computed({ get: () => props.modelValue, set: value => emit('update:modelValue', value) })
const field = ref(null), thread = ref(null), panelEl = ref(null)
const vw = ref(typeof window === 'undefined' ? 1440 : window.innerWidth)
const vh = ref(typeof window === 'undefined' ? 900 : window.innerHeight)
const isDragging = ref(false)
const dragPosition = ref(null)
let cleanupPointer = null

const panelDimensions = computed(() => {
    const gutter = vw.value <= 560 ? 8 : 16
    const bottomMargin = vw.value <= 560 ? 10 : 24
    const width = Math.min(704, Math.max(280, vw.value - gutter * 2))
    const height = Math.min(690, Math.max(300, vh.value - bottomMargin - gutter))
    return { width, height, gutter, bottomMargin }
})
const anchoredPos = computed(() => computeAnchoredPosition(props.anchor, {
    width: panelDimensions.value.width,
    height: panelDimensions.value.height,
    vw: vw.value,
    vh: vh.value,
    gutter: panelDimensions.value.gutter,
    bottomMargin: panelDimensions.value.bottomMargin,
}))
const panelStyle = computed(() => {
    const pos = dragPosition.value || anchoredPos.value
    return {
        left: `${pos.left}px`,
        top: `${pos.top}px`,
        transformOrigin: props.panelOrigin,
    }
})
function getTargetRect() {
    const pos = anchoredPos.value
    return { left: pos.left, top: pos.top, width: panelDimensions.value.width, height: panelDimensions.value.height }
}
function syncViewport() {
    vw.value = window.innerWidth
    vh.value = window.innerHeight
}
function onHeaderPointerDown(event) {
    if (event.button !== 0 || !panelEl.value || !event.target.closest('[data-drag-handle]')) return
    const control = event.target.closest('button, input, select, textarea, a, [role="tab"], [contenteditable="true"]')
    if (control && !control.hasAttribute('data-drag-handle')) return
    event.preventDefault()
    cleanupPointer?.()
    const startX = event.clientX
    const startY = event.clientY
    const startRect = panelEl.value.getBoundingClientRect()
    const gutter = panelDimensions.value.gutter
    let moved = false
    const onMove = moveEvent => {
        if (!moved && !exceedsDragThreshold(startX, startY, moveEvent.clientX, moveEvent.clientY, 4)) return
        if (!moved) { moved = true; isDragging.value = true }
        const maxLeft = Math.max(gutter, vw.value - startRect.width - gutter)
        const maxTop = Math.max(gutter, vh.value - startRect.height - gutter)
        dragPosition.value = {
            left: Math.min(Math.max(Math.round(startRect.left + moveEvent.clientX - startX), gutter), maxLeft),
            top: Math.min(Math.max(Math.round(startRect.top + moveEvent.clientY - startY), gutter), maxTop),
        }
    }
    const onEnd = () => {
        cleanupPointer?.()
        cleanupPointer = null
        if (!moved || !dragPosition.value) { isDragging.value = false; dragPosition.value = null; return }
        const finalPos = dragPosition.value
        isDragging.value = false
        dragPosition.value = null
        emit('update:anchor', anchorFromRect(
            { left: finalPos.left, top: finalPos.top, width: startRect.width, height: startRect.height },
            { vw: vw.value, vh: vh.value, gutter, snapThreshold: 48 }
        ))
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
defineExpose({ pending, getTargetRect })
const portal = shallowRef(document.fullscreenElement || document.body)
const identityEvents = ['storage', 'focus', 'vls-identity-changed', 'tokenUpdated', 'userTokenUpdated', 'crossSystemTokenUpdated', 'autoCrossSystemTokenUpdated']
const canOpenScene = computed(() => canAccessPage('/video-square', menuPermissions.value, props.tenantMode))
const sceneLabels = { current: '编辑当前场景', bim: '打开 BIM 编辑器', topology: '打开拓扑编辑器' }
function sceneTargets(mode) {
    if (mode === 'bim' || mode === 'topology') return [mode]
    return props.sceneEditor ? ['current'] : ['bim', 'topology']
}
function refersToDevices(text) {
    return /设备|摄像|相机|镜头|点位|这些|它们|那几台|camera|device|those|these|them/i.test(text)
}
function draftScene(turn, mode) {
    if (syncSession() || !canOpenScene.value) return
    emit('open-scene', { mode, text: turn.question,
        selectDevices: turn.result.requiresDeviceSelection === true || refersToDevices(turn.question) })
}

function syncSession() {
    if (!syncIdentity()) return false
    expirePredictions()
    pageTask = null
    draft.value = ''
    return true
}
function syncPortal() { portal.value = document.fullscreenElement || document.body }
async function submit(question, resumed = false) {
    if (syncSession() || pending.value || (!resumed && continuingTurn.value) || !question.trim()) return
    if (question.trim().length > 1000) return
    const preview = turns.value.at(-1)
    if (preview?.result?.preview?.id && !preview.operation && preview.result.action !== 'confirm_page' &&
        (approvalReply.test(question.trim()) || cancelReply.test(question.trim()))) {
        draft.value = ''
        await act(preview, approvalReply.test(question.trim()))
        return
    }
    draft.value = ''
    const from = route.fullPath
    const sending = send(question)
    const current = turns.value.at(-1)
    if (resumed && current?.question === question.trim()) current.continuation = true
    await sending
    const last = turns.value.at(-1)
    if (props.visible && from === route.fullPath && last?.question === question.trim() &&
        last.result?.action === 'navigate' && last.result.paths.length === 1) {
        const [page] = availableLinks(last.result.paths)
        if (page && route.path !== page.path) await router.push(page.path)
    } else if (!resumed && props.visible && from === route.fullPath && last?.question === question.trim() &&
        last.result?.action === 'continue_page' && last.result.paths.length === 1) {
        await continueOnPage(last, last.result.paths[0])
    }
}
async function continueOnPage(turn, path) {
    if (pending.value || continuingTurn.value || turn.navigationDone || syncSession() || !turns.value.includes(turn) ||
        !availableLinks(turn.result.paths).some(page => page.path === path)) return
    continuingTurn.value = { page: path, turn }
    const identity = authManager.getIdentitySnapshot()
    try {
        if (route.path !== path && await router.push(path)) return
        await nextTick()
        const [page] = availableLinks([path])
        if (!page || !props.visible || !turns.value.includes(turn) || route.path !== path || !authManager.isIdentityCurrent(identity)) return
        turn.navigationDone = true
        turn.result.answer = '已进入「' + page.localized.at(-1) + '」。'
        await submit(turn.question, true)
    } finally { continuingTurn.value = null }
}
function expirePageStep(message) {
    if (!pageTask) return
    const turn = turns.value.find(item => item.result?.action === 'confirm_page' && item.result.preview?.id === pageTask.approval)
    if (turn && !turn.operation) turn.operation = typeof message === 'string' ? message : '页面操作已失效，请重新描述。'
    pageTask = null
}
async function act(turn, confirm) {
    const id = turn.result.preview?.id
    if (!id || turn.operation || syncSession() || !turns.value.includes(turn)) return
    if (turn !== turns.value.at(-1)) {
        turn.operation = '此预览已被后续对话替代，请重新描述要办理的操作。'
        return
    }
    if (confirm && Date.parse(turn.result.preview.expiresAt) <= Date.now()) {
        turn.operation = '操作预览已过期，请重新描述。'
        return
    }
    if (turn.result.action === 'confirm_page') {
        if (pending.value) return
        if (pageTask?.approval !== id) { turn.operation = '页面操作已失效，请重新描述。'; return }
        await submit(confirm ? '确认执行' : '取消本次办理')
        return
    }
    turn.operation = confirm ? '正在提交操作…' : '正在取消操作…'
    try {
        const response = await (confirm ? confirmAssistantAction(id) : cancelAssistantAction(id))
        if (syncSession() || !turns.value.includes(turn)) return
        turn.operation = confirm ? response.data?.message || '请到业务页面核对执行结果。' : '已取消操作'
    } catch (error) {
        if (syncSession() || !turns.value.includes(turn)) return
        turn.operation = error.response?.data?.msg || (error.response || turn.result.action === 'confirm_page'
            ? error.message : '无法核实操作结果，请到业务页面核对。')
    }
}
function composerKeys(event) {
    if (event.key !== 'Enter' || event.shiftKey || event.isComposing || event.keyCode === 229) return
    event.preventDefault()
    submit(draft.value)
}
async function newConversation() {
    expirePageStep()
    expirePredictions()
    draft.value = ''
    field.value?.focus()
    try { await startConversation() } catch { ElMessage.warning(tp('新对话已开始，旧记录清理失败。')) }
}
function editScene() {
    if (syncSession()) return
    const prompt = draft.value.trim()
    emit('close')
    props.sceneEditor?.(prompt, refersToDevices(prompt))
    draft.value = ''
}
function scrollToLatest() { if (thread.value) thread.value.scrollTop = thread.value.scrollHeight }
watch([navigationUser, () => route.fullPath], syncSession, { flush: 'sync' })
watch(() => route.fullPath, () => expirePageStep(), { flush: 'sync' })
// Navigation republishes permissions even when unchanged. Drop displayed data only
// when the actual grant set changes, including revocation under the same token.
watch(() => JSON.stringify([navigationUser.value?.userId, navigationUser.value?.tenantId,
    [...(menuPermissions.value || [])].sort()]), () => { expirePageStep(); expirePredictions(); syncScope(); draft.value = '' }, { flush: 'sync' })
watch(() => props.visible, async (visible, _, onCleanup) => {
    if (!visible) { expirePageStep(); expirePredictions(); return }
    let current = true
    onCleanup(() => { current = false })
    syncSession()
    await restore()
    if (!current || !props.visible) return
    await nextTick()
    if (!current || !props.visible) return
    field.value?.focus({ preventScroll: true })
    scrollToLatest()
    const question = props.takeInitialQuestion?.()
    if (question) await submit(question)
}, { immediate: true })
watch(pending, value => emit('pending-change', value), { immediate: true })
watch([pending, () => turns.value.length], scrollToLatest, { flush: 'post' })
onMounted(() => {
    syncViewport()
    window.addEventListener('resize', syncViewport, { passive: true })
    identityEvents.forEach(name => window.addEventListener(name, syncSession))
    document.addEventListener('fullscreenchange', syncPortal)
    document.addEventListener('visibilitychange', syncSession)
    emit('ready')
})
onBeforeUnmount(() => {
    cleanupPointer?.()
    predictionReview.clear()
    expirePageStep()
    clear()
    window.removeEventListener('resize', syncViewport)
    identityEvents.forEach(name => window.removeEventListener(name, syncSession))
    document.removeEventListener('fullscreenchange', syncPortal)
    document.removeEventListener('visibilitychange', syncSession)
})
</script>

<style scoped>
.business-assistant {
    --card-gutter: 16px;
    --card-bottom: max(24px, env(safe-area-inset-bottom));
    --card-width: min(704px, calc(100vw - var(--card-gutter) * 2 - env(safe-area-inset-left) - env(safe-area-inset-right)));
    --card-height: min(690px, calc(100dvh - var(--card-bottom) - var(--card-gutter) - env(safe-area-inset-top)));
    --surface: rgb(255 255 255 / 97%);
    --hairline: #e7e8ed;
    --text: #20232b;
    --muted: #626978;
    --quiet: #747c89;
    --hover: #f4f5f8;
    position: fixed; z-index: 2100;
    display: flex; flex-direction: column; overflow: hidden; width: var(--card-width); height: var(--card-height);
    box-sizing: border-box; color: var(--text); border-radius: 29px;
    background: var(--surface); border: 1px solid var(--hairline);
    -webkit-backdrop-filter: blur(24px); backdrop-filter: blur(24px);
    box-shadow: 0 22px 68px -14px #29344d47, 0 4px 14px #29344d0f;
    transition:
        left 0.34s cubic-bezier(0.22, 1, 0.36, 1),
        top 0.32s cubic-bezier(0.22, 1, 0.36, 1),
        box-shadow 0.25s ease;
}
.business-assistant.is-dragging-card {
    transition: box-shadow 0.2s ease;
    box-shadow: 0 28px 76px -12px #1e283d59, 0 6px 18px #1e283d1a;
}
.business-assistant.has-model-dialog { z-index: 1990; }
.business-assistant button, .business-assistant textarea { font: inherit; }
.business-assistant button { cursor: pointer; transition: background-color 0.18s ease, color 0.18s ease, border-color 0.18s ease, transform 0.18s ease; }
.business-assistant button:focus-visible, .business-assistant a:focus-visible, .assistant-turn:focus-visible { outline: 2px solid #3874ec; outline-offset: 2px; }
.assistant-heading { flex: none; position: relative; z-index: 1; display: grid; grid-template-columns: minmax(0,1fr) auto minmax(0,1fr); align-items: center; height: 62px; padding: 0 20px; border-bottom: 1px solid var(--hairline); cursor: grab; user-select: none; touch-action: none; }
.is-dragging-card .assistant-heading { cursor: grabbing; }
.assistant-heading h2 { display: flex; gap: 9px; align-items: center; margin: 0; color: var(--quiet); font-size: 15px; font-weight: 500; line-height: 1.25; }
.assistant-grip { width: 11px; height: 10px; opacity: .55; background: radial-gradient(circle, currentColor 1.1px, transparent 1.4px) 0 0 / 4px 5px; }
.assistant-history { position: relative; justify-self: start; min-width: 0; }
.assistant-heading-actions { display: flex; justify-self: end; gap: 2px; }
.history-toggle, .assistant-toolbar-button, .send-button { display: inline-flex; align-items: center; justify-content: center; border: 0; border-radius: 9px; }
.history-toggle, .assistant-toolbar-button { height: 36px; color: var(--muted); background: transparent; }
.history-toggle { gap: 7px; max-width: 100%; padding: 0 8px; font-size: 14px; white-space: nowrap; }
.history-toggle .el-icon { font-size: 17px; }
.history-toggle .history-chevron { font-size: 11px; transition: transform 0.2s ease; }
.history-toggle .history-chevron.is-open { transform: rotate(180deg); }
.assistant-toolbar-button { width: 36px; min-width: 0; padding: 0; font-size: 18px; }
.assistant-toolbar-button svg { width: 18px; height: 18px; }
.assistant-toolbar-button:hover, .history-toggle:hover, .history-toggle[aria-expanded=true] { background: var(--hover); color: var(--text); }
.history-popover { position: absolute; inset-block-start: calc(100% + 7px); inset-inline-start: 0; box-sizing: border-box; width: min(268px, 72vw); padding: 5px; max-height: min(270px, 47dvh); overflow: auto; background: var(--surface); border: 1px solid var(--hairline); border-radius: 13px; box-shadow: 0 10px 28px #242c4124; transform-origin: top left; }
.history-popover button { display: block; width: 100%; overflow: hidden; padding: 9px 12px; border: 0; border-radius: 8px; background: transparent; color: var(--text); text-align: start; white-space: nowrap; text-overflow: ellipsis; font-size: 13px; }
.history-popover button:hover { background: var(--hover); }
.history-popover p { margin: 8px 12px; color: var(--muted); font-size: 13px; }
.assistant-thread { min-height: 0; flex: 1; overflow: auto; overscroll-behavior: contain; padding: 22px 28px; scrollbar-width: thin; scroll-behavior: smooth; }
.assistant-starters { min-height: 100%; display: flex; flex-direction: column; align-items: center; justify-content: center; text-align: center; }
.assistant-starters h3 { margin: 0; font-size: clamp(24px,3vw,32px); letter-spacing: -.025em; line-height: 1.35; font-weight: 650; color: var(--text); }
.assistant-starters p { margin: 12px 0 28px; line-height: 1.6; color: var(--muted); font-size: 15px; }
.assistant-chips { width: min(100%, 465px); display: flex; justify-content: center; flex-wrap: wrap; gap: 10px; }
.assistant-chips button { display: flex; align-items: center; justify-content: center; gap: 8px; min-height: 42px; padding: 8px 16px; border-radius: 999px; color: var(--text); border: 1px solid var(--hairline); background: var(--el-bg-color, white); box-shadow: 0 1px 2px #242e4409; font-size: 14px; }
.assistant-chips button:hover { border-color: #c2cde0; background: var(--hover); transform: translateY(-1px); }
.assistant-chips .el-icon { font-size: 17px; }
.assistant-turn { animation: vls-turn-in 0.24s cubic-bezier(0.22, 1, 0.36, 1) both; }
.assistant-turn + .assistant-turn { margin-top: 20px; }
.assistant-question, .assistant-answer, .assistant-failure { overflow-wrap: anywhere; white-space: pre-wrap; line-height: 1.65; font-size: 14px; }
.assistant-question { width: fit-content; max-width: 87%; margin-inline-start: auto; padding: 8px 13px; border-radius: 12px 12px 3px 12px; color: #193a78; background: #eaf1ff; }
.assistant-answer, .assistant-failure, .assistant-wait { margin: 12px 2px 0; }
.assistant-answer p { margin: 0; white-space: pre-wrap; }
.assistant-answer p + p { margin-top: 8px; }
.assistant-wait { display: inline-flex; align-items: center; gap: 9px; color: var(--el-text-color-secondary); font-size: 13px; }
.assistant-wait-orb { width: 18px; height: 18px; flex: 0 0 18px; }
.assistant-failure { color: var(--el-color-danger); }
.assistant-evidence { display: grid; gap: 3px; margin: 9px 2px 0; color: var(--el-text-color-secondary); font-size: 12px; overflow-wrap: anywhere; }
.assistant-links { display: flex; flex-wrap: wrap; gap: 8px; }
.assistant-links a, .scene-link { display: inline-flex; align-items: center; gap: 4px; color: var(--el-color-primary); text-decoration: none; }
.assistant-links a:hover { text-decoration: underline; }
.scene-actions { margin-top: 6px; }
.assistant-operation { margin-top: 10px; padding: 10px 12px; border-radius: 14px; background: #ffffffa8; }
.assistant-operation p { margin: 0 0 6px; white-space: pre-line; overflow-wrap: anywhere; font-size: 13px; }
.assistant-operation small { display: block; margin-bottom: 8px; color: var(--el-text-color-secondary); }
.assistant-operation button { border: 0; border-radius: 9px; padding: 6px 11px; background: var(--el-fill-color-light); color: inherit; }
.assistant-operation .confirm-operation { background: var(--el-color-primary); color: white; }
.assistant-footer { flex: none; padding: 14px 20px 13px; border-top: 1px solid var(--hairline); }
.scene-link { border: 0; border-radius: 5px; padding: 4px 5px; margin-bottom: 6px; background: transparent; font-size: 13px; }
.assistant-footer form { display: flex; align-items: center; gap: 13px; }
.assistant-footer .vls-assistant-pearl { width: 38px; height: 38px; flex: 0 0 38px; }
.assistant-footer textarea { field-sizing: content; min-height: 24px; max-height: 92px; min-width: 0; flex: 1; resize: none; padding: 4px 0; border: 0; outline: 0; background: transparent; color: var(--text); line-height: 1.55; font-size: 15px; }
.assistant-footer textarea::placeholder { color: var(--quiet); opacity: .85; }
.send-button { flex: 0 0 38px; width: 38px; height: 38px; color: white; background: #364ad0; border-radius: 50%; }
.send-button:hover:not(:disabled) { transform: scale(1.04); background: #2c3fc0; }
.send-button .el-icon { font-size: 20px; }
.send-button:disabled { cursor: default; background: var(--el-fill-color-light, #f1f4f7); color: #9099a8; }
.composer-hint { margin: 7px 0 0; text-align: center; color: var(--quiet); font-size: 11px; line-height: 1.5; }
.vls-assistant-panel-enter-active {
    transition:
        opacity 0.24s cubic-bezier(0.22, 1, 0.36, 1),
        transform 0.32s cubic-bezier(0.22, 1, 0.36, 1);
}
.vls-assistant-panel-leave-active {
    transition:
        opacity 0.18s cubic-bezier(0.4, 0, 0.2, 1),
        transform 0.22s cubic-bezier(0.4, 0, 0.2, 1);
}
.vls-assistant-panel-enter-from,
.vls-assistant-panel-leave-to {
    opacity: 0;
    transform: scale(0.86) translateY(14px);
}
.vls-popover-fade-enter-active,
.vls-popover-fade-leave-active {
    transition: opacity 0.16s ease, transform 0.18s cubic-bezier(0.22, 1, 0.36, 1);
}
.vls-popover-fade-enter-from,
.vls-popover-fade-leave-to {
    opacity: 0;
    transform: scale(0.95) translateY(-4px);
}
@keyframes vls-turn-in {
    from { opacity: 0; transform: translateY(6px); }
    to { opacity: 1; transform: translateY(0); }
}
html.dark .business-assistant { --surface: rgb(29 32 41 / 97%); --text: #f1f3fa; --muted: #bdc3d1; --quiet: #a3adbe; --hairline: #393d48; --hover: #333845; }
html.dark .assistant-question { background: #2c3957; color: #e5ecff; }
html.dark .assistant-operation { background: var(--hover); }
@media (max-width: 560px) {
    .business-assistant { --card-gutter: 8px; --card-bottom: max(10px, env(safe-area-inset-bottom)); border-radius: 22px; }
    .assistant-heading { height: 52px; padding: 0 9px; }
    .assistant-heading h2 { font-size: 13px; gap: 5px; }
    .history-toggle { font-size: 12px; gap: 4px; padding: 0 4px; }
    .assistant-heading-actions { gap: 0; }
    .assistant-toolbar-button { width: 31px; }
    .assistant-thread { padding: 18px 14px; }
    .assistant-starters p { margin: 8px 0 20px; font-size: 13px; }
    .assistant-chips { gap: 8px; }
    .assistant-chips button { min-height: 38px; padding: 7px 12px; font-size: 13px; }
    .assistant-footer { padding: 10px 14px; }
    .assistant-footer form { gap: 10px; }
    .assistant-footer textarea { font-size: 16px; }
}
@media (max-height: 460px), (pointer: coarse) { .composer-hint { display: none; } }
@media (prefers-reduced-transparency: reduce) { .business-assistant { background: var(--el-bg-color); } }
@media (prefers-reduced-motion: reduce) {
    .business-assistant,
    .business-assistant button,
    .history-toggle .history-chevron,
    .vls-assistant-panel-enter-active,
    .vls-assistant-panel-leave-active,
    .vls-popover-fade-enter-active,
    .vls-popover-fade-leave-active {
        transition: none !important;
    }
    .assistant-turn { animation: none !important; }
    .assistant-thread { scroll-behavior: auto; }
}
</style>
