<template>
    <Teleport :to="portal">
        <Transition name="vls-assistant-panel">
            <section v-show="visible" ref="panelEl" id="vls-business-assistant" class="business-assistant"
                :class="{ 'has-model-dialog': modelImportTurn, 'is-dragging-card': isDragging }"
                :style="panelStyle" role="dialog"
                :aria-label="tp('VLS 业务助手')" @keydown.esc.stop="escapePanel">
                <header class="assistant-heading" data-drag-handle @pointerdown="onHeaderPointerDown">
                    <div v-click-outside="closeHistory" class="assistant-history">
                        <button class="history-toggle" type="button" :aria-expanded="browsingHistory" :disabled="!accessReady"
                            :aria-label="tp('历史对话')" @click="browsingHistory = !browsingHistory; closeHistory()">
                            <el-icon><Clock /></el-icon><span>{{ tp('历史对话') }}</span>
                        </button>
                        <button v-if="!video && !browsingHistory && turns.length" ref="historyButton" class="history-toggle" type="button" :aria-expanded="historyOpen"
                            :aria-label="tp('本次对话的提问')" aria-controls="vls-assistant-turns" @click="historyOpen = !historyOpen">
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
            <AssistantHistory v-if="browsingHistory && accessReady" :active="video" :entries="videoEntries"
                :pending="pending" :current-id="currentId()" :can-view-events="predictionAllowed('/event-management')"
                :multi="tenantMode === 'multi'" :on-removed="deletedThread" @return="browsingHistory = false" @resume="resumeThread" />
            <template v-else>
            <nav v-if="videoEntries.length && accessReady" class="conversation-modes" :aria-label="tp('切换对话')">
                <button type="button" :aria-pressed="!video" @click="hosting.leave()">{{ tp('业务问答') }}</button>
                <button v-for="item in videoEntries" :key="item.key" type="button" :aria-pressed="video === item"
                    :title="item.name" @click="hosting.open(item.key)">{{ tp('窗口') }} {{ item.number }}
                    <span v-if="item.state.rule"> · {{ tp('值守中') }}</span>
                    <span v-if="item.state.unread"> · {{ item.state.unread }}</span>
                </button>
            </nav>
            <AssistantHostingThread v-if="video && accessReady" :key="video.key" :entry="video" :multi="tenantMode === 'multi'"
                :can-view-events="predictionAllowed('/event-management')" @leave="hosting.leave()" @fill="fillVideo" />
            <div v-else-if="!video" ref="thread" class="assistant-thread" role="log" aria-live="polite">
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
                <article v-for="(turn, index) in (accessReady ? turns : [])" :key="index" class="assistant-turn" :data-turn-index="index" tabindex="-1">
                    <div v-if="turn.historical && index === 0" class="composer-hint">{{ tp('历史回答，数据以重新查询为准') }}</div>
                    <div v-if="!turn.continuation" class="assistant-question" data-i18n-ignore translate="no">{{ turn.displayQuestion || turn.question }}</div>
                    <template v-if="turn.result">
                        <div class="assistant-answer" data-i18n-ignore translate="no">
                            <AssistantReplyText :lines="turn.result.choicePrompt && !wantsIdentifiers(turn.question) ? [tp(turn.result.choicePrompt)] : assistantAnswerParagraphs(turn.result, translateUiMessage)" :question="turn.question" :tp="tp"
                                :confirmation="/确认执行|确认创建/.test(turn.result.answer)" />
                            <div v-if="(turn.result.pendingField === 'dataset_type' || ['dataset','annotation','predictions','model-files'].includes(turn.result.nativeFlow)) && turn.result.replyChoices?.length && index===turns.length-1 && !pending" class="assistant-links">
                                <button v-for="(choice,n) in turn.result.replyChoices" :key="n" type="button"
                                    @click="submit(choice.value,false,choice.label)">{{ choice.label }}</button>
                            </div>
                        </div>
                        <VideoSquareSharedPlayer v-if="visible && !pending && index === turns.length - 1 && turn.result.nativeFlow === 'video' && turn.result.sharedPreviewRef && predictionAllowed('/video-square')"
                            :key="turn.result.sharedPreviewRef" :device-ref="turn.result.sharedPreviewRef" />
                        <AssistantDatasetUpload v-if="turn.result.attachment" :attachment="turn.result.attachment"
                            :available="visible && index === turns.length - 1 && !pending" />
                        <label v-if="turn.result.nativeFlow === 'algorithm' && turn.result.chooseAlgorithmCover && visible && !pending && index === turns.length - 1 && predictionAllowed('/algorithm-management')" class="assistant-links">
                            {{ tp('选择封面图片') }}
                            <input type="file" accept="image/jpeg,image/png,image/webp" @change="chooseCover(turn, $event)" />
                        </label>
                        <img v-if="coverPreview.turn === turn" class="cover-preview" :src="coverPreview.url" :alt="tp('封面预览')" />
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
                        <div v-if="turn.result.spotCheckTaskId && index === turns.length - 1" class="assistant-links">
                            <button type="button" :disabled="pending" @click="submit('查看大模型标注任务 #' + turn.result.spotCheckTaskId + ' 的待抽检图片', false, tp('查看待抽检图片'))">{{ tp('查看待抽检图片') }}</button>
                        </div>
                        <button v-if="turn.result.nativeFlow === 'video' && turn.result.ipcOpenTarget && index === turns.length - 1 && !turn.operation && predictionAllowed('/vlstream/device')" type="button" class="scene-link" :disabled="pending" @click="openIpc(turn)">{{ tp('确认打开原厂后台') }}</button>
                        <AssistantPredictionPreview v-if="turn.result.predictionPreview" :target="turn.result.predictionPreview"
                            :available="visible && index === turns.length - 1 && !pending" :load="predictionReview.preview"
                            :review="predictionReview.review" :allowed="predictionAllowed" @reviewed="finishPredictionReview(turn, $event)" />
                        <div v-if="turn.result.action === 'guide_workflow'" class="assistant-links">
                            <button v-for="item in guidedEntries(turn.result.workflowStarts)" :key="item" type="button" :disabled="pending" @click="submit(item)">{{ tp(item) }}</button>
                        </div>
                        <div v-if="turn.result.preview?.id" class="assistant-operation">
                            <AssistantReplyText data-i18n-ignore :lines="[turn.result.preview.summary]" :question="turn.question" :tp="tp" confirmation />
                            <small v-if="!turn.operation && turn.result.preview.expiresAt">{{ tp('有效期至') }} {{ formatDateTime(turn.result.preview.expiresAt) }}</small>
                            <AssistantReplyText v-if="turn.operation" role="status" :lines="[translateUiMessage(turn.operation)]" :question="turn.question" :tp="tp" />
                            <div v-else class="assistant-links">
                                <button type="button" class="confirm-operation" @click="act(turn, true)">{{ tp('确认执行') }}</button>
                                <button type="button" @click="act(turn, false)">{{ tp('取消') }}</button>
                            </div>
                        </div>
                        <div v-if="catalogHref(turn.result.catalogDestination)" class="assistant-links">
                            <a :href="catalogHref(turn.result.catalogDestination)" target="_blank" rel="noopener noreferrer">
                                {{ tp(turn.result.catalogDestination === 'thingModel' ? '打开物模型目录' : '打开协议解析器目录') }}<el-icon><Right /></el-icon>
                            </a>
                        </div>
                        <div v-if="turn.result.action === 'navigate'" class="assistant-links">
                            <RouterLink v-for="page in availableLinks(turn.result.paths)" :key="page.path" :to="page.path">
                                {{ page.localized.slice(-2).join(' › ') }}<el-icon><Right /></el-icon>
                            </RouterLink>
                        </div>
                        <div v-if="turn.result.action === 'continue_page' && !turn.navigationDone" class="assistant-links scene-actions">
                            <button v-for="page in availableLinks(turn.result.paths)" :key="page.path" type="button" class="scene-link"
                                :disabled="pending || !!continuingTurn" @click="continueOnPage(turn, page.path)">
                                {{ tp('前往「{page}」继续办理', { page: page.localized.slice(-2).join(' › ') }) }}<el-icon><Right /></el-icon>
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
                    <div v-else-if="turn.error" class="assistant-failure" role="alert">
                        {{ translateUiMessage(turn.error) }}
                        <div v-if="turn.modelUnavailable" class="assistant-links">
                            <RouterLink v-if="predictionAllowed('/llm-provider-management')" to="/llm-provider-management" @click="emit('close')">
                                {{ tp('打开大模型管理') }}<el-icon><Right /></el-icon>
                            </RouterLink>
                            <span v-else>{{ tp('请联系本租户管理员检查模型配置。') }}</span>
                        </div>
                    </div>
                    <p v-else class="assistant-wait" role="status">
                        <AssistantPearl class="assistant-wait-orb" state="thinking" />
                        <span>{{ tp('正在查询业务数据…') }}</span>
                    </p>
                </article>
            </div>
            <div v-if="!accessReady" class="assistant-access-banner" role="status">
                <span class="assistant-access-text">{{ tp(accessNotice) }}</span>
                <button v-if="!platformSignedIn" type="button" class="assistant-access-action" @click="loginForAssistant">
                    {{ tp('登录 OortCloud') }}<el-icon aria-hidden="true"><Right /></el-icon>
                </button>
                <button v-else type="button" class="assistant-access-action" @click="refreshAccess">
                    {{ tp('重新检查授权') }}
                </button>
            </div>
            <footer class="assistant-footer">
                <button v-if="sceneEditor && !video" class="scene-link scene-entry-pill" type="button" @click="editScene">
                    <span class="scene-entry-icon" aria-hidden="true"><el-icon><EditPen /></el-icon></span>
                    <span class="scene-entry-title">{{ tp(sceneLabels[sceneMode] || sceneLabels.current) }}</span>
                    <span class="scene-entry-tag">{{ tp('场景助手') }}</span>
                    <el-icon class="scene-entry-arrow" aria-hidden="true"><Right /></el-icon>
                </button>
                <form @submit.prevent="submit(draft)">
                    <AssistantPearl :state="sending ? 'thinking' : 'idle'" />
                    <textarea ref="field" v-model="draft" rows="1" :maxlength="video ? 500 : 1000" :aria-label="tp(video ? '询问当前画面' : '输入业务问题')"
                        :placeholder="placeholder" @keydown="composerKeys" />
                    <button class="send-button" type="submit" :disabled="sending || !draft.trim() || (video && !video.source)"
                        :aria-label="tp('发送问题')" :title="tp('发送问题')"><el-icon><Top /></el-icon></button>
                </form>
                <div class="assistant-model-bar" :class="{ 'has-picker': showModelPicker }">
                    <AssistantModelPicker
                        v-if="showModelPicker"
                        ref="modelPickerRef"
                        v-model="useVision"
                        :models="assistantModels"
                        :disabled="sending || !!video?.state.rule || pending"
                        :locked="Boolean(video?.state.rule)"
                    />
                    <span v-if="video" class="model-bar-note" :class="useVision ? 'is-free' : 'is-metered'">
                        <span class="model-bar-dot" aria-hidden="true"></span>
                        <span v-if="video.state.model" data-i18n-ignore>{{ video.state.model }} · </span>
                        <span>{{ tp(useVision ? '视觉分析免费' : '发送画面将消耗额度') }}</span>
                    </span>
                    <span v-else class="composer-hint">{{ tp('Enter 发送 · Shift + Enter 换行') }}</span>
                </div>
            </footer>
            </template>
        </section>
        </Transition>
    </Teleport>
</template>

<script setup>
import { startsSceneUndo, createSceneUndo } from '@/utils/assistantSceneUndo.mjs'
import { isCurrentSceneEdit, sceneNeedsDeviceSelection as refersToDevices } from '@/utils/videoSquareScenes.mjs'
import { computed, defineAsyncComponent, inject, nextTick, onMounted, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { assistantKey } from '@/utils/assistantConversation.mjs'
import { loadAssistantHistory, saveAssistantTurn } from '@/api/businessAssistant'
import AssistantHistory from './AssistantHistory.vue'
import AssistantHostingThread from './AssistantHostingThread.vue'
import AssistantModelPicker from './AssistantModelPicker.vue'
import { useRoute, useRouter } from 'vue-router'
import { ClickOutside as vClickOutside, ElMessage } from 'element-plus'
import { ArrowDown, Bell, Clock, Cpu, DataAnalysis, EditPen, Files, Minus, Plus, Pointer, Right, Top, VideoCamera } from '@element-plus/icons-vue'
import { anchorFromRect, computeAnchoredPosition, exceedsDragThreshold } from '@/utils/assistantShellState.mjs'
import AssistantPearl from './AssistantPearl.vue'
import { formatDateTime, translatePhrase as tp, translateUiMessage } from '@/i18n'
import { sharedApplicationAccess } from '@/utils/assistantShareDecisions.mjs'
import { platformCatalogDestination, platformCatalogLink } from '@/utils/assistantNavigation.mjs'
import { getPlatformOrigin, startModelHubLogin } from '@/utils/modelHubAuth'
import request from '@/utils/request'
import { categoryNameStep, datasetCreationStep, previousDatasetCandidate, namingContext, answerWhileNaming } from '@/utils/assistantCategoryName.mjs'
import { redirectToPlatformLogin } from '@/utils/platformSession'
import { assistantLoginRequired, platformScopeTracker, resolveAssistantAccessAction } from '@/utils/assistantPlatformScope.mjs'
import { getOortCloudSession } from '@/utils/oortCloudSession'
import { selectAssistantWorkflow, planAssistantTurn, queryBusinessAssistant, confirmAssistantAction, cancelAssistantAction, loadAssistantMemory, eraseAssistantMemory, rememberAssistantQuestion } from '@/api/businessAssistant'
import { confirmedReviewId, reviewFollowupQuestion, listedReviewCheck } from '@/utils/assistantIncidentFollowup.mjs'
import { followOrderProgress, readTransferHistory } from '@/utils/assistantOrderProgress.mjs'
import { listAssistantOrders, readAssistantOrder, readAssistantOrderHistory, readAssistantIncident, readAssistantIncidentFeedback } from '@/api/businessAssistant'
import { actionMenuPages, assistantCapabilityExamples, assistantMenuPages, matchAssistantNavigation, personalWorkOrderQuestions, visibleAssistantStarters } from '@/utils/assistantNavigation.mjs'
import { planPageStep, preparePageStep, performPageStep } from '@/utils/assistantPageOperations.mjs'
import { createPageTask } from '@/utils/assistantPageTask.mjs'
import { previousTurnSummary, wantsIdentifiers } from '@/utils/assistantReplyPresentation.mjs'
import AssistantReplyText from './AssistantReplyText.vue'
import { assistantAnswerParagraphs, createAssistantConversation } from '@/utils/assistantConversation.mjs'
import { authManager } from '@/utils/auth'
import { createAssistantDatasetFlows, checkVersionPackage, selectListedImport, isBoundImportResponse, requestsImportHistory, requestsVersionList, startsDatasetFlow, continuesTrainingReadiness } from '@/utils/assistantDatasetFlows.mjs'
import { createFrameExtraction, startsFrameExtraction, continuesFrameExtraction } from '@/utils/assistantFrameExtraction.mjs'
import { startsReschedule, createReschedule } from '@/utils/assistantScenePlans.mjs'
import { createPatrolScene, startsPatrolScene } from '@/utils/assistantPatrolScene.mjs'
import { createSceneReview, startsSceneReview, continuesSceneRun } from '@/utils/assistantSceneReview.mjs'
import { openVerifiedIpc, createAssistantVideoFlows, requestsVideoLookup, startsVideoFlow, continuesVideoSelection, videoFlowPath, inspectRecordingClip, readPreviewFrame } from '@/utils/assistantVideoFlows.mjs'
import { createNativeRouter, startsNewAssistantRequest } from '@/utils/assistantNativeRouter.mjs'
import { modelWorkflowEntries, isGuidedCatalogEntry, startSuggestedWorkflow } from '@/utils/assistantGuidedWorkflow.mjs'
import { createPredictionReview, startsPredictionList, continuesPredictionList, predictionMenu, isPredictionDecision, chooseViewedCandidate } from '@/utils/assistantPredictionReview.mjs'
import { createAssistantComputeBilling, startsBillingFlow } from '@/utils/assistantComputeBilling.mjs'
import { createAssistantTrainingFlow, startsTrainingFlow, isConversionLookup, isTrainingFileCheck } from '@/utils/assistantTrainingFlow.mjs'
import { createAssistantAnnotationFlow, startsAnnotationFlow } from '@/utils/assistantAnnotationFlow.mjs'
import { createAssistantAlgorithmFlow, startsAlgorithmFlow } from '@/utils/assistantAlgorithmFlow.mjs'
import { createModelImportFlow, startsModelImport, modelImportReceiptText } from '@/utils/assistantModelImport.mjs'
import { createModelFilesFlow, startsModelFiles } from '@/utils/assistantModelFiles.mjs'
import { canAccessPage } from '@/utils/menuAccess.mjs'
import { menuPermissions, navigationUser } from '@/utils/menuAccessState'

const props = defineProps({ visible: Boolean, sceneMode: String, sceneEditor: Function, closePreview: Function, tenantMode: String, menuGroups: { type: Array, default: () => [] },
    modelValue: {type:String, default:''}, placeholder:String, takeInitialQuestion:Function, hasCurrentSubmission:Function,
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
    turn.result = {nativeFlow:answer ? 'model-import' : undefined, tools:[], sources:['算法模型'], answer:answer || '模型' + id + '导入结果待核实。请在算法模型中核对这次提交。'}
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
const VideoSquareSharedPlayer = defineAsyncComponent(() => import('@/views/VideoAggregation/components/VideoSquareSharedPlayer.vue'))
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
    const [catalog, recordings, devices, shares, videoTools, tunnels, review] = await Promise.all([
        import('@/api/videoDeviceCatalog'), import('@/api/platformRecording'),
        import('@/api/vlstreamMqttDevice'), import('@/api/videoDeviceSharing'), import('@/utils/videoSquareCatalog'), import('@/api/ipcTunnel'), import('@/api/llmReview'),
    ])
    return { sharePermissions:async (token,signal) => (await (await import('@/api/auth')).getUserInfo(token,{signal,silentError:true}))?.data?.permissions,
        catalog: catalog.getVideoDeviceCatalog, recording: recordings.platformRecording, inspect: inspectRecordingClip, previewFrame: readPreviewFrame,
        detail: devices.getMqttDeviceDetail, upgrade: devices.deployMqttDeviceFirmware, sharing: shares.deviceSharingApi,
        getReviewOptions:review.getReviewOptions, reviewScopeSettings:review.reviewScopeSettings,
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
    return {getModelPage:models.getModelPage,getModelById:models.getModelById, readModelArtifact:models.readModelArtifact,
        captureComputeIdentity:identity.captureComputeIdentity, hashArtifact, download}
})
const nativeDomains = [
    { id:'patrol-scene', starts:startsPatrolScene, run:createPatrolScene(async () => (await import('@/api/cloudAi')).cloudAi) },
    { id:'reschedule', starts:startsReschedule, run:createReschedule(async () => (await import('@/api/cloudAi')).cloudAi) },
    { id:'scene-review', starts:startsSceneReview, continues:continuesSceneRun, run:createSceneReview(async () => {
        const [{cloudAi}, review]=await Promise.all([import('@/api/cloudAi'),import('@/api/llmReview')])
        return {cloudAi,getClassificationTree:async(...args)=>(await import('@/api/device/classification')).getClassificationTree(...args),getReviewOptions:review.getReviewOptions, getReviewScope:review.getReviewScope,setReviewScope:review.setReviewScope}
    }) },
    { id:'scene-undo', starts:startsSceneUndo, run:createSceneUndo(() => import('@/api/videoSquareScenes'), () => props.sceneMode,
        mode => window.dispatchEvent(new CustomEvent('vls-personal-scene-restored',{detail:mode}))) },
    { id:'frames', starts:startsFrameExtraction, continues:continuesFrameExtraction, run:createFrameExtraction(async () => {
        const [projects, imports] = await Promise.all([import('@/api/dataManagement'),import('@/api/datasetImport')])
        return {...projects,...imports}
    }) },
    { id:'algorithm', starts:startsAlgorithmFlow, run:createAssistantAlgorithmFlow(async () => {
        const [algorithms, review] = await Promise.all([import('@/api/algorithmManagement'), import('@/api/llmReview')])
        return {...algorithms, getAlgorithmLlmReviewConfig:review.getAlgorithmLlmReviewConfig, getLlmProviders:review.getLlmProviders,
            toggleAlgorithmLlmReviewConfig:review.toggleAlgorithmLlmReviewConfig}
    }) },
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
    { id:'video', starts:startsVideoFlow, continues:continuesVideoSelection, run:videoFlows },
    { id:'billing', starts:startsBillingFlow, run:(body,ctx)=>billingFlows(body,ctx.allowed('/compute-market'),ctx.current) },
    { id:'training', starts:text => !startsModelFiles(text) && startsTrainingFlow(text),
        run:(body,ctx)=>trainingFlows({...body,signal:ctx.signal},ctx.allowed,ctx.current) },
]
const dispatchNative = createNativeRouter(nativeDomains)
const selectedCovers = new WeakMap()
let currentDraftCover
const coverPreview = shallowRef({})
async function chooseCover(turn, event) {
    const file = event.target.files?.[0]
    event.target.value = ''
    if (!file || syncSession() || !props.visible || pending.value || turn !== turns.value.at(-1) || !predictionAllowed('/algorithm-management')) return
    selectedCovers.set(turn, file)
    try { await submit('使用所选封面') } finally { selectedCovers.delete(turn) }
}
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
        [startsVideoFlow, videoFlowPath],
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
    const questionTurn = turns.value.at(-1)
    currentDraftCover = null
    const context = {
        identity,
        rememberQuestion: rememberAssistantQuestion,
        allowed: path => menuPages.value.some(page => page.path === path),
        identityCurrent: () => authManager.isIdentityCurrent(identity),
        closePreview: target => props.closePreview?.(target),
        importedModelId: () => verifiedImports.get(turns.value.at(-2)),
        lastAlgorithmId: () => turns.value.at(-2)?.result?.nativeFlow === 'algorithm' && turns.value.at(-2).result.algorithmRef,
        coverFile: () => selectedCovers.get(turns.value.at(-2)),
        previewCover: file => { if (questionTurn === turns.value.at(-1)) currentDraftCover = {turn:questionTurn,file} },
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
                start:(initial, current, pickerMode) => dispatchNative(initial, null, {...context,current,pickerMode,rememberQuestion:undefined}),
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
            if (deepReasoning && !body.visionProvider && !capabilities) {
                const { getAssistantHighReasoningModels } = await import('@/api/oortCloudAccount.js')
                capabilities = await getAssistantHighReasoningModels(props.tenantMode, activeSignal)
            }
            return planPageStep({ ...context, visionProvider: body.visionProvider, deepReasoning, highReasoningModels: capabilities || [] }, activeSignal)
        },
    })
    pageTask = task
    return { data: await task.advance(signal) }
}

const approvalReply = /^(确认(?:执行|办理)?|同意(?:执行)?|confirm|yes)[。.!！]?$/i
const cancelReply = /^(取消(?:本次(?:办理|操作)?)?|停止办理|算了|cancel|no)[。.!！]?$/i
const catalogHref = key => platformCatalogLink(key,import.meta.env.VITE_PLATFORM_LOGIN_URL || getPlatformOrigin()+'/bus/apaas-web/loginPage/index.html')
async function queryWithPageTask(body, signal) {
    body = { ...body, visionProvider: businessVision.value }
    const identityBeforePlan = authManager.getIdentitySnapshot()
    const pageBeforePlan = route.fullPath
    const previous = turns.value.at(-2)
    const naming = namingContext(previous?.result,body.question)
    const orderCandidate = /工单(?:号(?:码)?|编号)?[\s#：:「“"]*([a-zA-Z0-9_-]{1,128})(?![a-zA-Z0-9_-])/u.exec(body.question)?.[1] || previous?.result?.transferOrderNumber
    const priorName = previousDatasetCandidate(previous?.displayQuestion || previous?.question)
    const activeSceneMode = !continuingTurn.value && route.path === '/video-square' && canOpenScene.value && props.sceneEditor
        && ['bim','topology'].includes(props.sceneMode) ? props.sceneMode : undefined
    const toolCatalog = () => {
        const tools = new Map(guidedEntries(modelWorkflowEntries()).map(label=>[label,label]))
        const has = path => menuPages.value.some(page=>page.path===path)
        if (has('/video-square')) {
            tools.set('观看实时画面（用户让助手任选在线摄像机）','打开一个视频，哪台都行')
            tools.set('预览指定摄像机的实时画面','预览')
            tools.set('制作 BIM 三维可视化场景','scene:bim')
            tools.set('制作拓扑或时序视图','scene:topology')
        }
        if (has('/scene-governance')) tools.set('创建摄像机算法巡检场景','创建巡检场景')
        return tools
    }
    const workflowTools = !naming?.pendingField && !body.clarificationId && (!previous?.result?.nativeFlow || startsNewAssistantRequest(body.question)) &&
        (!pageTask || pageTask.phase==='done') ? [...toolCatalog().keys()] : []
    const decision = await planAssistantTurn({ visionProvider: body.visionProvider, workflowTools, question:body.question, previousDatasetName:priorName, activeSceneMode, orderHistoryCandidate:orderCandidate,
        previousDatasetVersions:Boolean(previous?.result?.versionRefs?.length),
        previousPrediction:previous?.result?.nativeFlow==='predictions',
        previousSharedApplicationCount:previous?.result?.sharedApplicationRefs?.length || 0,
        previousDeviceList:Boolean(body.referenceSnapshots?.device_list && previous?.result?.tools?.some(tool => tool === 'device_list' || tool === 'device_status')),
        previousReviewList:Boolean(body.referenceSnapshots?.review_task_list && previous?.result?.tools?.includes('review_task_list')),
        previousEventList:Boolean(body.referenceSnapshots?.event_list && previous?.result?.tools?.includes('event_list')),
        previous:previousTurnSummary(previous, body.question),
        pendingField:naming?.pendingField === 'dataset_type' ? undefined : naming?.pendingField, examples:assistantCapabilityExamples(menuPages.value,route.path,starters) },signal).catch(error=>{
            // A syntactically invalid model proposal ran no tool. Try the constrained
            // chooser once. Auth, transport and execution errors must propagate.
            const reason=error?.response?.data?.msg || error?.data?.msg || error?.message
            if (workflowTools.length && reason==='OortCloud 未返回有效的办理方案，本轮未执行操作。请重新描述。')
                return {data:{kind:'workflow',invalidProposal:true}}
            throw error
        })
    if (signal.aborted || syncSession() || !props.visible || route.fullPath !== pageBeforePlan || !authManager.isIdentityCurrent(identityBeforePlan)) throw Error('会话已变化。')
    let chosen = decision.data?.workflowTool
    let targetName = decision.data?.targetName
    if (decision.data?.kind === 'preview_any_camera') chosen='观看实时画面（用户让助手任选在线摄像机）'
    if (decision.data?.kind === 'clarify_scene_request')
        return {data:{answer:'你想配置摄像机和算法做巡检，还是制作 BIM／时序视图，或申请已有场景的使用权限？',tools:[]}}
    // A server advertising workflow routing has already considered the catalog.
    // On older deployments use its authenticated model planner for unmatched turns.
    if (!chosen && workflowTools.length && !decision.data?.workflowCatalogConsidered &&
        ['workflow','query'].includes(decision.data?.kind) && !nativeDomains.some(d=>d.starts(body.question))) {
        const proposal=(await selectAssistantWorkflow(body.question,workflowTools,previousTurnSummary(previous,body.question).slice(0,300),signal,body.visionProvider))?.data
        if (signal.aborted || syncSession() || route.fullPath!==pageBeforePlan || !authManager.isIdentityCurrent(identityBeforePlan)) throw Error('会话已变化。')
        if (proposal?.kind==='ask' && proposal.label) return {data:{answer:proposal.label,tools:[]}}
        if (proposal?.kind==='click') {
            chosen=proposal.label==='常规问答'?null:proposal.label
            targetName=proposal.row
        }
        if (!chosen && decision.data.invalidProposal && proposal?.label!=='常规问答')
            return {data:{answer:'我还不能确定要使用哪个功能。你希望得到什么结果？',tools:[]}}
    }
    if (chosen) {
        const command=toolCatalog().get(chosen)
        if (!command || (!workflowTools.includes(chosen) && decision.data?.kind!=='preview_any_camera')) return {data:{answer:'当前可用工具已变化，请重新发起办理。',tools:[]}}
        if (command.startsWith('scene:')) return {data:{action:'edit_scene', sceneMode:command.slice(6), answer:'可以打开对应的视图编辑器继续制作。',tools:[]}}
        const originalKnown=nativeDomains.some(d=>d.starts(body.question))
        let initial=command==='检查通过后生成训练包'?'检查数据集能否训练':command
        if (command==='预览' && typeof targetName==='string' && targetName.length<=80 && body.question.includes(targetName) && !/[「」“”"\r\n]/u.test(targetName))
            initial='预览「'+targetName+'」'
        return queryOrNavigate({...body,originalQuestion:body.question,question:originalKnown?body.question:initial},signal)
    }
    if (previous?.result?.versionRefs?.length && typeof decision.data?.checkVersionPackage==='string') {
        const {listDataVersions}=await import('@/api/dataManagement')
        return checkVersionPackage(previous.result.versionRefs,decision.data.checkVersionPackage?Number(decision.data.checkVersionPackage):null,
            listDataVersions,()=>!signal.aborted && props.visible && route.fullPath===pageBeforePlan && authManager.isIdentityCurrent(identityBeforePlan))
    }
    const fileSelection=selectListedImport(previous?.result,body.question)
    if (fileSelection?.prompt) return {data:{...previous.result,answer:fileSelection.prompt,choicePrompt:fileSelection.prompt}}
    if (fileSelection?.value) return queryOrNavigate({...body,question:fileSelection.value,originalQuestion:body.question},signal)
    if (isBoundImportResponse(previous?.result,body.question)) return queryOrNavigate(body,signal)
    if (previous?.result?.nativeFlow==='predictions' && isPredictionDecision(body.question)) return queryOrNavigate(body,signal)
    if (previous?.result?.nativeFlow==='predictions' && decision.data?.moveBox) {
        return queryOrNavigate({...body,originalQuestion:body.question,question:'预览检测框平移',
            boxMove:{index:Number(decision.data.moveBox),dx:Number(decision.data.dx),dy:Number(decision.data.dy)}},signal)
    }
    if (previous?.result?.nativeFlow === 'predictions' && previous.result.replyChoices?.length &&
        (continuesPredictionList(body.question) || previous.result.replyChoices.some(c=>c.value===body.question.trim())))
        return queryOrNavigate(body,signal)
    const taskName=decision.data?.annotationCandidateTaskName
    if (typeof taskName === 'string' && taskName && startsPredictionList(body.question)) return queryOrNavigate(body,signal)
    if (typeof taskName === 'string' && taskName && body.question.includes(taskName)) {
        const llm=predictionAllowed('/llm-smart-annotation')
        if (!llm && !predictionAllowed('/smart-annotation')) return {data:{answer:'当前账号没有标注任务的查看权限。'}}
        return queryOrNavigate({...body, originalQuestion:body.question, namedPredictionTask:taskName,
            question:llm?'查看大模型标注的待审候选':'查看智能标注待审候选'},signal)
    }
    if(decision.data?.kind==='order_transfer_history' && orderCandidate) {
        const scopes=['my','pending','completed'].filter(scope=>menuPages.value.some(p=>p.path==='/active-safety/work-orders/'+scope))
        return readTransferHistory(orderCandidate,{single:()=>props.tenantMode==='single',scopes,
            list:(scope,number)=>listAssistantOrders(scope,number,signal,identityBeforePlan.token),
            order:id=>readAssistantOrder(id,signal,identityBeforePlan.token),history:id=>readAssistantOrderHistory(id,signal,identityBeforePlan.token),
            current:()=>!signal.aborted && props.visible && route.fullPath===pageBeforePlan && authManager.isIdentityCurrent(identityBeforePlan)})
    }
    if (decision.data?.sharedApplicationOrdinal) {
        const {deviceSharingApi} = await import('@/api/videoDeviceSharing')
        return sharedApplicationAccess(previous?.result?.sharedApplicationRefs || [],Number(decision.data.sharedApplicationOrdinal),deviceSharingApi.access,
            () => !signal.aborted && props.visible && route.fullPath===pageBeforePlan && authManager.isIdentityCurrent(identityBeforePlan) && predictionAllowed('/video-square'))
    }
    const destination = decision.data?.catalogDestination || (decision.data?.kind === 'workflow' && platformCatalogDestination(body.question))
    if (destination && catalogHref(destination)) return {data:{catalogDestination:destination,tools:[],
        answer:'这个目录位于 OortCloud 能力中心。点击下方入口即可前往；平台要求账号已关联开发者，未关联时请联系平台管理员。'}}
    if (decision.data?.kind === 'device_next_page' && body.referenceSnapshots?.device_list) {
        return queryBusinessAssistant({...body,deviceNextPage:true},signal)
    }
    if (decision.data?.deviceStatusOrdinal && body.referenceSnapshots?.device_list) {
        return queryBusinessAssistant({...body,deviceStatusOrdinal:Number(decision.data.deviceStatusOrdinal)},signal)
    }
    if (decision.data?.eventReviewCheckOrdinal) {
        if (!body.referenceSnapshots?.event_list) return {data:{answer:'请先列出告警，再按序号选择要检查的那一条。'}}
        return queryBusinessAssistant({...body, eventReviewCheckOrdinal:Number(decision.data.eventReviewCheckOrdinal)},signal)
    }
    if (decision.data?.eventDeliveryOrdinal && body.referenceSnapshots?.event_list) {
        return queryBusinessAssistant({...body, eventDeliveryOrdinal:Number(decision.data.eventDeliveryOrdinal)},signal)
    }
    if (decision.data?.reviewResultOrdinal && body.referenceSnapshots?.review_task_list) return queryBusinessAssistant({...body,reviewResultOrdinal:Number(decision.data.reviewResultOrdinal)},signal)
    if (decision.data?.eventDetailOrdinal && body.referenceSnapshots?.event_list) {
        return queryBusinessAssistant({...body, eventDetailOrdinal:Number(decision.data.eventDetailOrdinal)}, signal)
    }
    if (['query','workflow'].includes(decision.data?.kind) && (requestsVersionList(body.question) || requestsImportHistory(body.question) || startsModelFiles(body.question) || startsPredictionList(body.question))) return queryOrNavigate(body,signal)
    if (['query','workflow'].includes(decision.data?.kind) && requestsVideoLookup(body.question)) return queryOrNavigate(body,signal)
    if (['query','workflow'].includes(decision.data?.kind) && (isConversionLookup(body.question) || isTrainingFileCheck(body.question))) return queryOrNavigate(body,signal)
    if (['query','workflow'].includes(decision.data?.kind) && /^(?:查看|列出|查询)我的共享申请[。？?]?$/.test(body.question.trim()))
        return queryOrNavigate({...body,originalQuestion:body.question,question:'查看我的共享申请'},signal)
    if (decision.data?.kind === 'my_share_requests') return queryOrNavigate({...body, originalQuestion:body.question, question:'查看我的共享申请'}, signal)
    if (decision.data?.kind === 'share_queue') return queryOrNavigate({...body, originalQuestion:body.question, question:'查看待审批共享申请'}, signal)
    if (decision.data?.kind === 'use_previous_dataset_name' && priorName === decision.data.name && priorName) {
        const type = decision.data.annotationType
        if (['目标检测','图像分类','实例分割','语义分割'].includes(type)) {
            const followUpQuestion = '创建' + type + '数据集「' + priorName + '」'
            return queryBusinessAssistant({...body,originalQuestion:body.question,question:followUpQuestion},signal)
        }
    }
    const dataset = datasetCreationStep(body.question,naming,decision.data || {})
    if (dataset?.question) return queryBusinessAssistant({...body,question:dataset.question},signal)
    if (dataset?.answer) return {data:{...dataset,tools:[]}}
    const category = categoryNameStep(body.question,naming?.pendingField==='category_name',decision.data || {})
    if (category?.question) return queryBusinessAssistant({...body,question:category.question},signal)
    if (category?.answer) return {data:{answer:category.answer,tools:[],pendingField:category.ask ? 'category_name' : undefined}}
    if (decision.data?.kind === 'ask_category_name') return {data:{answer:'你想创建顶层算法分类还是子分类？请说明分类名称，如果是子分类也请提供父分类名称。',tools:[]}}
    if (decision.data?.answer) return {data:answerWhileNaming(naming,decision.data.answer)}
    if (decision.data?.kind === 'edit_visible_scene' || (decision.data?.kind === 'workflow' && activeSceneMode && isCurrentSceneEdit(body.question,activeSceneMode))) {
        if (!activeSceneMode || props.sceneMode !== activeSceneMode || !canOpenScene.value || !props.sceneEditor)
            return {data:{answer:'当前视图已变化。请在要修改的视图中重新提问，尚未打开编辑草稿。',tools:[]}}
        props.sceneEditor(body.question, refersToDevices(body.question))
        emit('close')
        return {data:{answer:'已打开当前视图的编辑草稿，请确认后生成。',tools:[]}}
    }
    if (!['query','workflow'].includes(decision.data?.kind)) throw Error('未取得 OortCloud 办理方案，本轮未执行操作。')
    if (decision.data.kind === 'query' && !previous?.result?.nativeFlow && !previous?.result?.action && !pageTask) {
        return queryBusinessAssistant({...body, modelPlannedQuery:true}, signal)
    }
    const task = pageTask
    if (!task || task.phase === 'done') {
        const identity = authManager.getIdentitySnapshot()
        const progress = await followOrderProgress(body.question, turns.value.at(-2)?.result, {
            incident:id => readAssistantIncident(id, signal, identity.token),
            feedback:(id,page) => readAssistantIncidentFeedback(id,page,signal,identity.token),
            canReadEvent:() => menuPages.value.some(page=>page.path==='/event-management'),
            single:() => props.tenantMode==='single',
            canReadIncident:() => menuPages.value.some(page=>page.path==='/event-management') &&
                menuPages.value.some(page=>page.path.startsWith('/active-safety/work-orders/')),
            order:id => readAssistantOrder(id, signal, identity.token),
            history:id => readAssistantOrderHistory(id, signal, identity.token),
            current:() => !signal.aborted && authManager.isIdentityCurrent(identity),
        })
        if (progress) return progress
        if (signal.aborted || !authManager.isIdentityCurrent(identity)) throw Error('会话已变化。')
        const eventSnapshot = body.referenceSnapshots?.event_list
        const check = listedReviewCheck(body.question, eventSnapshot, turns.value.at(-2))
        if (check && !body.clarificationId && menuPages.value.some(page => page.path === '/event-management')) {
            turns.value.at(-1).reviewListSnapshot = eventSnapshot
            return queryBusinessAssistant({...body, question:check}, signal)
        }
        const question = reviewFollowupQuestion(body.question, turns.value.at(-2))
        return question ? queryBusinessAssistant({ ...body, question }, signal) : queryOrNavigate(body, signal)
    }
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
const { hosting } = inject(assistantKey)
const video = hosting.active
const assistantModels = ref({})
const businessVision = ref(false)
const modelPickerRef = ref(null)
const showModelPicker = computed(() => Boolean(accessReady.value && (assistantModels.value.vision || useVision.value)))
const useVision = computed({
    get: () => video.value ? video.value.state.visionProvider : businessVision.value,
    set: value => {
        if (video.value) {
            if (video.value.state.rule || video.value.state.asking) return
            video.value.state.visionProvider = value
            video.value.state.model = ''
        } else businessVision.value = value
    }
})
watch([video, assistantModels], () => {
    if (assistantModels.value.vision && !assistantModels.value.llm) useVision.value = true
})
const videoEntries = computed(() => [...hosting.windows.values()].sort((a,b) => a.number - b.number))
const browsingHistory = ref(false)
const { pending, turns, syncIdentity, syncScope, clear, send, restore, resume, currentId, newConversation: startConversation } = createAssistantConversation({
    auth: authManager, query: queryWithPageTask, loadMemory: loadAssistantMemory, eraseMemory: eraseAssistantMemory,
    loadTranscript: loadAssistantHistory, saveTurn: saveAssistantTurn,
    onSaveError: () => ElMessage.warning(tp('本轮对话未能保存，请检查权限和网络。')),
})
const sending = computed(() => video.value ? video.value.state.asking : pending.value)
function fillVideo(text) {
    draft.value = text
    nextTick(() => field.value?.focus())
}
function resumeThread(record) {
    if (syncSession() || !accessReady.value) return
    if (record.entry) hosting.open(record.entry.key)
    else if (record.source) {
        if (!video.value) return
        if (video.value.state.conversationId !== record.id && !video.value.session.resume(record.id, record.messages)) return
    } else {
        hosting.leave()
        if (currentId() !== record.id || !turns.value.length) {
            expirePageStep()
            expirePredictions()
            if (!resume(record.id, record.messages)) return
            pageTask = null
            draft.value = ''
        }
    }
    browsingHistory.value = false
    nextTick(scrollToLatest)
}
function deletedThread(id) {
    const entry = videoEntries.value.find(item => item.state.conversationId === id)
    if (entry) entry.session.resume()
    if (currentId() === id) {
        expirePageStep()
        expirePredictions()
        syncScope()
        pageTask = null
        if (!video.value) draft.value = ''
    }
}
watch(() => {
    const turn = turns.value.at(-1)
    return props.visible && !pending.value && predictionAllowed('/algorithm-management') && turn?.result?.nativeFlow === 'algorithm' ? turn : null
}, (turn, _, cleanup) => {
    const file = turn && currentDraftCover?.turn === turn && currentDraftCover.file
    if (!file) { coverPreview.value = {}; return }
    const url = URL.createObjectURL(file)
    coverPreview.value = {turn, url}
    cleanup(() => URL.revokeObjectURL(url))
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
    ...personalWorkOrderQuestions.map(item => ({...item,icon:Files,color:'#377ee9'})),
]
const suggestions = computed(() => {
    const allowed = visibleAssistantStarters(starters,menuPages.value,route.path)
    return allowed.length ? allowed : [{label:'当前页可以做什么？',question:'当前页可以做什么？',icon:Pointer,color:'#377ee9'}]
})
const historyOpen = ref(false)
const historyButton = ref(null)
const historyEntries = computed(() => turns.value.map((turn, index) => ({question:turn.displayQuestion || turn.question,index,continuation:turn.continuation}))
    .filter(entry => !entry.continuation).reverse())
function closeHistory() { historyOpen.value = false }
function escapePanel() {
    if (modelPickerRef.value?.isOpen) { modelPickerRef.value.close(true); return }
    if (browsingHistory.value) { browsingHistory.value = false; return }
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
watch(() => props.visible, () => {
    closeHistory()
    modelPickerRef.value?.close(false)
})
watch([video, hosting.openRevision, () => props.visible], () => {
    browsingHistory.value = false
    closeHistory()
    if (props.visible) nextTick(() => { field.value?.focus({ preventScroll:true }); scrollToLatest() })
})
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
function draftScene(turn, mode) {
    if (syncSession() || !canOpenScene.value) return
    emit('open-scene', { mode, text: turn.question,
        selectDevices: turn.result.requiresDeviceSelection === true || refersToDevices(turn.question) })
}

const platformScopeChanged = platformScopeTracker()
function syncSession(recheck = true) {
    const platformChange = platformScopeChanged(getOortCloudSession(props.tenantMode))
    const localChange = syncIdentity()
    if (!platformChange && !localChange) return false
    if (!localChange) syncScope()
    ++accessCheck
    accessReady.value = false
    assistantModels.value = {}
    businessVision.value = false
    modelImportTurn.value = null
    if (props.visible && recheck !== false) void refreshAccess()
    currentDraftCover = null
    expirePredictions()
    pageTask = null
    if (localChange || !props.hasCurrentSubmission?.()) draft.value = ''
    return true
}
async function openIpc(turn) {
    if (syncSession() || !props.visible || pending.value || turn.operation || turns.value.at(-1)!==turn || !predictionAllowed('/vlstream/device')) return
    const identity=authManager.getIdentitySnapshot()
    const popup=window.open('about:blank','_blank')
    if (!popup) { ElMessage.warning(tp('请允许本站打开新窗口后重试。')); return }
    popup.opener=null
    turn.operation='正在建立临时访问会话…'
    const current=()=>props.visible && !pending.value && turns.value.at(-1)===turn && authManager.isIdentityCurrent(identity) && predictionAllowed('/vlstream/device')
    try {
        const [devices,tunnels]=await Promise.all([import('@/api/vlstreamMqttDevice'),import('@/api/ipcTunnel')])
        await openVerifiedIpc(turn.result.ipcOpenTarget,{detail:devices.getMqttDeviceDetail,status:tunnels.getIpcTunnelStatus,open:tunnels.createIpcTunnelAccessSession},current,popup)
        turn.operation='已在新窗口打开访问地址，请在该窗口核对原厂页面。'
    } catch {
        popup.close()
        turn.operation='未能打开原厂后台，请重新检查设备状态及远程管理访问权限。'
    }
}
function syncPortal() { portal.value = document.fullscreenElement || document.body }
async function submit(question, resumed = false, displayQuestion = '') {
    const selected = video.value
    if (sending.value || (!selected && !resumed && continuingTurn.value) || !question.trim()) return
    if (question.trim().length > 1000) return
    if (syncSession()) {
        if (!getOortCloudSession(props.tenantMode).accessToken) {
            platformSignedIn.value = false
            accessNotice.value = '使用 VLS 业务助手前，请先登录 OortCloud 并授权大模型。'
            handleAccessBlocked()
        }
        return
    }
    if (!accessReady.value || !getOortCloudSession(props.tenantMode).accessToken) {
        if (!await refreshAccess()) {
            handleAccessBlocked()
            return
        }
    }
    if (selected !== video.value || browsingHistory.value) return
    if (useVision.value && !assistantModels.value.vision) {
        ElMessage.warning(tp('当前模型不可用，请切换模型或在大模型管理中检查授权。'))
        return
    }
    if (selected) {
        if (selected.source && !resumed) {
            selected.state.draft = question
            await selected.session.ask()
        }
        return
    }
    const preview = turns.value.at(-1)
    if (preview?.result?.preview?.id && !preview.operation && preview.result.action !== 'confirm_page' &&
        (approvalReply.test(question.trim()) || cancelReply.test(question.trim()))) {
        draft.value = ''
        await act(preview, approvalReply.test(question.trim()))
        return
    }
    draft.value = ''
    const from = route.fullPath
    const responsePending = send(question)
    const current = turns.value.at(-1)
    if (displayQuestion && current?.question === question.trim()) current.displayQuestion = displayQuestion
    if (resumed && current?.question === question.trim()) current.continuation = true
    await responsePending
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
        if (confirm) turn.reviewTaskId = confirmedReviewId(id, response.data)
        if (confirm && id.startsWith('workorder-') && response.data?.workOrderRecordId)
            turn.result.workOrderRecordId = response.data.workOrderRecordId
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
    browsingHistory.value = false
    if (video.value) {
        if (!video.value.session.resume()) ElMessage.warning(tp('请先停止值守或等待回答结束。'))
        return
    }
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
const accessReady = ref(false)
const platformSignedIn = ref(false)
const accessNotice = ref('正在检查平台授权…')
let accessCheck = 0
function loginForAssistant() {
    if (props.tenantMode === 'single') startModelHubLogin()
    else redirectToPlatformLogin()
}
function handleAccessBlocked() {
    const action = resolveAssistantAccessAction({
        platformSignedIn: platformSignedIn.value,
        accessNotice: accessNotice.value,
    })
    if (action === 'login') {
        loginForAssistant()
        return
    }
    ElMessage.warning(translateUiMessage(accessNotice.value || '未能确认平台授权。'))
}
function assistantPlatformDenied() {
    ++accessCheck
    accessReady.value = false
    platformSignedIn.value = false
    accessNotice.value = '使用 VLS 业务助手前，请先登录 OortCloud 并授权大模型。'
    syncScope()
    pageTask = null
    currentDraftCover = null
    modelImportTurn.value = null
    expirePredictions()
    draft.value = ''
}
async function refreshAccess() {
    const revision = ++accessCheck
    accessReady.value = false
    const session = getOortCloudSession(props.tenantMode)
    platformSignedIn.value = Boolean(session.accessToken)
    if (!session.accessToken) {
        accessNotice.value = '使用 VLS 业务助手前，请先登录 OortCloud 并授权大模型。'
        clear()
        return false
    }
    accessNotice.value = '正在检查平台授权…'
    try {
        const result = await request({url:'/vls/assistant/models', method:'get', silentError:true})
        if (revision!==accessCheck || session.accessToken!==getOortCloudSession(props.tenantMode).accessToken) return false
        if (!result?.data?.llm && !result?.data?.vision) throw Error('未能确认平台授权。')
        assistantModels.value = result.data
        accessReady.value = true
        return true
    } catch (e) {
        if (revision===accessCheck) { clear(); accessNotice.value = e.response?.data?.msg || e.message || '未能确认平台授权。'; if (assistantLoginRequired(accessNotice.value)) platformSignedIn.value = false }
        return false
    }
}
function platformChanged() { syncSession() }
watch(() => props.visible, async (visible, _, onCleanup) => {
    if (!visible) { expirePageStep(); expirePredictions(); return }
    let current = true
    onCleanup(() => { current = false })
    syncSession(false)
    if (!await refreshAccess() || !current) {
        if (current) {
            const pendingQuestion = props.takeInitialQuestion?.()
            if (pendingQuestion) handleAccessBlocked()
            else {
                await nextTick()
                if (current && props.visible) field.value?.focus({ preventScroll: true })
            }
        }
        return
    }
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
    window.addEventListener('vlsAssistantPlatformDenied', assistantPlatformDenied)
    window.addEventListener('modelHubAuthChanged', platformChanged)
    window.addEventListener('llmAuthorizationChanged', platformChanged)
    window.addEventListener('resize', syncViewport, { passive: true })
    identityEvents.forEach(name => window.addEventListener(name, syncSession))
    document.addEventListener('fullscreenchange', syncPortal)
    document.addEventListener('visibilitychange', syncSession)
    emit('ready')
})
onBeforeUnmount(() => {
    window.removeEventListener('vlsAssistantPlatformDenied', assistantPlatformDenied)
    window.removeEventListener('modelHubAuthChanged', platformChanged)
    window.removeEventListener('llmAuthorizationChanged', platformChanged)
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
.cover-preview { display: block; max-width: min(100%, 220px); max-height: 132px; margin-block: 8px; border-radius: 10px; object-fit: contain; }
.business-assistant button, .business-assistant textarea { font: inherit; }
.business-assistant button { cursor: pointer; transition: background-color 0.18s ease, color 0.18s ease, border-color 0.18s ease, transform 0.18s ease; }
.business-assistant button:focus-visible, .business-assistant a:focus-visible, .assistant-turn:focus-visible { outline: 2px solid #3874ec; outline-offset: 2px; }
.assistant-heading { flex: none; position: relative; z-index: 1; display: grid; grid-template-columns: minmax(0,1fr) auto minmax(0,1fr); align-items: center; height: 62px; padding: 0 20px; cursor: grab; user-select: none; touch-action: none; }
.is-dragging-card .assistant-heading { cursor: grabbing; }
.assistant-heading h2 { display: flex; gap: 9px; align-items: center; margin: 0; color: var(--quiet); font-size: 15px; font-weight: 500; line-height: 1.25; }
.assistant-grip { width: 11px; height: 10px; opacity: .55; background: radial-gradient(circle, currentColor 1.1px, transparent 1.4px) 0 0 / 4px 5px; }
.assistant-history { position: relative; justify-self: start; min-width: 0; }
.assistant-history { display:flex; align-items:center; }
.conversation-modes { display:flex; flex:none; gap:8px; overflow:auto; padding:0 22px 10px; scrollbar-width:thin; }
.conversation-modes button { flex:none; padding:5px 11px; border-radius:20px; color:#515d74; background:#fff; border:1px solid #dce2ef; font-size:13px; }
.conversation-modes button[aria-pressed=true] { background:#eaf1ff; color:#274eae; border-color:#93adeb; }
.conversation-modes span { color:#12725a; }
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
.assistant-answer:empty { display: none; }
.assistant-answer p + p { margin-top: 8px; }
.assistant-wait { display: inline-flex; align-items: center; gap: 9px; color: var(--el-text-color-secondary); font-size: 13px; }
.assistant-wait-orb { --pearl-size: 18px; flex: 0 0 18px; }
.assistant-failure { color: var(--el-color-danger); }
.assistant-evidence { display: grid; gap: 3px; margin: 9px 2px 0; color: var(--el-text-color-secondary); font-size: 12px; overflow-wrap: anywhere; }
.assistant-links { display: flex; flex-wrap: wrap; gap: 8px; }
.assistant-links a { display: inline-flex; align-items: center; gap: 4px; color: var(--el-color-primary); text-decoration: none; }
.assistant-links a:hover { text-decoration: underline; }
.scene-link {
    display: inline-flex; align-items: center; gap: 6px; min-height: 30px; padding: 5px 12px;
    border-radius: 999px; font-size: 12.5px; font-weight: 500; line-height: 1.35;
    color: #2457d6; text-decoration: none;
    border: 1px solid rgba(56, 116, 236, 0.22);
    background: linear-gradient(135deg, rgba(242, 247, 255, 0.94), rgba(232, 242, 255, 0.8));
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.88), 0 2px 8px rgba(36, 87, 214, 0.08);
    -webkit-backdrop-filter: blur(10px); backdrop-filter: blur(10px);
    transition: background-color 0.2s ease, border-color 0.2s ease, color 0.2s ease, box-shadow 0.2s ease, transform 0.2s cubic-bezier(0.22, 1, 0.36, 1);
}
.assistant-turn > .scene-link { margin-top: 8px; }
.scene-link:hover:not(:disabled) {
    border-color: rgba(47, 107, 255, 0.42);
    background: linear-gradient(135deg, rgba(247, 250, 255, 0.98), rgba(224, 237, 255, 0.92));
    color: #1948c4;
    transform: translateY(-1px);
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.94), 0 6px 14px rgba(36, 87, 214, 0.14);
}
.scene-link:active:not(:disabled) { transform: scale(0.985); }
.scene-link:disabled { opacity: 0.5; cursor: default; transform: none; box-shadow: none; }
.scene-actions { margin-top: 8px; }
.assistant-operation { margin-top: 10px; padding: 10px 12px; border-radius: 14px; background: #ffffffa8; }
.assistant-operation p { margin: 0 0 6px; white-space: pre-line; overflow-wrap: anywhere; font-size: 13px; }
.assistant-operation small { display: block; margin-bottom: 8px; color: var(--el-text-color-secondary); }
.assistant-operation button { border: 0; border-radius: 9px; padding: 6px 11px; background: var(--el-fill-color-light); color: inherit; }
.assistant-operation .confirm-operation { background: var(--el-color-primary); color: white; }
.assistant-access-banner { flex: none; display: flex; align-items: center; justify-content: space-between; gap: 12px; margin: 0 20px 4px; padding: 9px 14px; border-radius: 14px; background: linear-gradient(90deg, #f4f7ff 0%, #f7f4ff 100%); color: #475569; font-size: 12.5px; line-height: 1.45; }
.assistant-access-text { min-width: 0; }
.assistant-access-action { flex: none; display: inline-flex; align-items: center; gap: 4px; padding: 5px 12px; border: 1px solid #c9d9ff; border-radius: 999px; background: white; color: #3469e8; font-size: 12px; font-weight: 500; white-space: nowrap; }
.assistant-access-action:hover { border-color: #9bb8ff; background: #eef4ff; color: #2454cc; }
.assistant-footer { flex: none; padding: 12px 20px 13px; }
.scene-link.scene-entry-pill {
    display: flex; align-items: center; gap: 10px; width: 100%; box-sizing: border-box;
    min-height: 44px; padding: 6px 13px 6px 7px; margin: 0 0 10px;
    border-radius: 999px; text-align: left; color: var(--text);
    border: 1px solid rgba(56, 116, 236, 0.22);
    background: linear-gradient(135deg, rgba(246, 250, 255, 0.96) 0%, rgba(235, 244, 255, 0.9) 55%, rgba(232, 248, 255, 0.88) 100%);
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.96), 0 4px 14px rgba(38, 86, 200, 0.09), 0 1px 2px rgba(24, 42, 86, 0.05);
    -webkit-backdrop-filter: blur(16px) saturate(140%); backdrop-filter: blur(16px) saturate(140%);
}
.scene-link.scene-entry-pill:hover:not(:disabled) {
    border-color: rgba(47, 107, 255, 0.42);
    background: linear-gradient(135deg, rgba(250, 252, 255, 0.99) 0%, rgba(236, 245, 255, 0.96) 55%, rgba(228, 247, 255, 0.95) 100%);
    color: var(--text);
    transform: translateY(-1px);
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 1), 0 8px 20px rgba(38, 86, 200, 0.14), 0 2px 6px rgba(24, 42, 86, 0.06);
}
.scene-link.scene-entry-pill:active:not(:disabled) { transform: scale(0.99); }
.scene-entry-icon {
    display: inline-grid; place-items: center; flex: none; width: 30px; height: 30px; border-radius: 10px;
    background: linear-gradient(135deg, #2f6bff 0%, #00b8d9 100%); color: #fff; font-size: 15px;
    box-shadow: 0 4px 10px rgba(47, 107, 255, 0.32), inset 0 1px 0 rgba(255, 255, 255, 0.35);
}
.scene-entry-title {
    flex: 1; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap;
    font-size: 13.5px; font-weight: 600; color: var(--text);
}
.scene-entry-tag {
    flex: none; padding: 2px 8px; border-radius: 999px; font-size: 11px; font-weight: 500;
    color: #2b62e8; background: rgba(47, 107, 255, 0.1); border: 1px solid rgba(47, 107, 255, 0.16);
    white-space: nowrap;
}
.scene-entry-arrow {
    flex: none; font-size: 15px; color: #2f6bff;
    transition: transform 0.2s cubic-bezier(0.22, 1, 0.36, 1), color 0.2s ease;
}
.scene-link.scene-entry-pill:hover:not(:disabled) .scene-entry-arrow { transform: translateX(3px); color: #1948c4; }
.assistant-footer form { display: flex; align-items: center; gap: 13px; }
.assistant-footer .vls-assistant-pearl { --pearl-size: 32px; flex: 0 0 32px; }
.assistant-footer textarea { field-sizing: content; min-height: 24px; max-height: 92px; min-width: 0; flex: 1; resize: none; padding: 4px 0; border: 0; outline: 0; background: transparent; color: var(--text); line-height: 1.55; font-size: 15px; }
.assistant-footer textarea::placeholder { color: var(--quiet); opacity: .85; }
.send-button { flex: 0 0 38px; width: 38px; height: 38px; color: white; background: #364ad0; border-radius: 50%; }
.send-button:hover:not(:disabled) { transform: scale(1.04); background: #2c3fc0; }
.send-button .el-icon { font-size: 20px; }
.send-button:disabled { cursor: default; background: var(--el-fill-color-light, #f1f4f7); color: #9099a8; }
.assistant-model-bar { display: flex; align-items: center; justify-content: center; flex-wrap: wrap; gap: 8px 12px; margin-top: 9px; padding-top: 8px; border-top: 1px solid rgba(231, 232, 237, 0.78); color: var(--quiet); font-size: 12px; }
.assistant-model-bar.has-picker { justify-content: space-between; }
.model-bar-note { display: inline-flex; align-items: center; gap: 5px; font-size: 11.5px; color: var(--quiet); line-height: 1.4; }
.model-bar-note.is-free { color: #059669; }
.model-bar-dot { width: 6px; height: 6px; border-radius: 50%; flex: none; background: currentColor; opacity: 0.85; }
.composer-hint { margin: 0; text-align: end; color: var(--quiet); font-size: 11.5px; line-height: 1.5; }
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
html.dark .assistant-model-bar { border-top-color: rgba(71, 79, 98, 0.72); }
html.dark .model-bar-note.is-free { color: #34d399; }
html.dark .assistant-operation { background: var(--hover); }
html.dark .assistant-access-banner { background: linear-gradient(90deg, #252c3f 0%, #2a273c 100%); color: #cbd5e1; }
html.dark .assistant-access-action { border-color: #3e4e73; background: #1e2433; color: #93b4ff; }
html.dark .assistant-access-action:hover { background: #29334b; color: #bdd2ff; }
html.dark .scene-link {
    color: #93b7ff;
    border-color: rgba(111, 157, 255, 0.28);
    background: linear-gradient(135deg, rgba(40, 52, 79, 0.92), rgba(32, 42, 65, 0.86));
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.08), 0 4px 12px rgba(0, 0, 0, 0.26);
}
html.dark .scene-link:hover:not(:disabled) {
    color: #bfd5ff;
    border-color: rgba(130, 174, 255, 0.48);
    background: linear-gradient(135deg, rgba(49, 64, 98, 0.96), rgba(38, 51, 80, 0.92));
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.12), 0 6px 16px rgba(0, 0, 0, 0.35);
}
html.dark .scene-link.scene-entry-pill {
    color: var(--text);
    border-color: rgba(111, 157, 255, 0.28);
    background: linear-gradient(135deg, rgba(35, 45, 68, 0.94) 0%, rgba(28, 37, 57, 0.9) 60%, rgba(24, 41, 61, 0.88) 100%);
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.09), 0 6px 18px rgba(0, 0, 0, 0.3);
}
html.dark .scene-link.scene-entry-pill:hover:not(:disabled) {
    color: var(--text);
    border-color: rgba(130, 174, 255, 0.48);
    background: linear-gradient(135deg, rgba(44, 57, 86, 0.97) 0%, rgba(35, 47, 72, 0.94) 60%, rgba(28, 50, 74, 0.92) 100%);
    box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.14), 0 10px 24px rgba(0, 0, 0, 0.38);
}
html.dark .scene-entry-tag {
    color: #93b7ff;
    background: rgba(77, 141, 255, 0.16);
    border-color: rgba(111, 157, 255, 0.28);
}
html.dark .scene-entry-arrow { color: #8cb4ff; }
html.dark .scene-link.scene-entry-pill:hover:not(:disabled) .scene-entry-arrow { color: #bed5ff; }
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
    .assistant-access-banner { margin: 0 14px 4px; padding: 8px 12px; }
    .assistant-footer { padding: 10px 14px; }
    .assistant-footer form { gap: 10px; }
    .assistant-footer textarea { font-size: 16px; }
}
@media (max-width: 420px) { .scene-entry-tag { display: none; } }
@media (max-height: 460px), (pointer: coarse) { .composer-hint { display: none; } }
@media (prefers-reduced-transparency: reduce) { .business-assistant { background: var(--el-bg-color); } }
@media (prefers-reduced-motion: reduce) {
    .business-assistant,
    .business-assistant button,
    .scene-link,
    .scene-link.scene-entry-pill,
    .scene-entry-arrow,
    .history-toggle .history-chevron,
    .vls-assistant-panel-enter-active,
    .vls-assistant-panel-leave-active,
    .vls-popover-fade-enter-active,
    .vls-popover-fade-leave-active {
        transition: none !important;
    }
    .scene-link:hover:not(:disabled),
    .scene-link:active:not(:disabled),
    .scene-link.scene-entry-pill:hover:not(:disabled),
    .scene-link.scene-entry-pill:active:not(:disabled),
    .scene-link.scene-entry-pill:hover:not(:disabled) .scene-entry-arrow {
        transform: none !important;
    }
    .assistant-turn { animation: none !important; }
    .assistant-thread { scroll-behavior: auto; }
}
</style>
