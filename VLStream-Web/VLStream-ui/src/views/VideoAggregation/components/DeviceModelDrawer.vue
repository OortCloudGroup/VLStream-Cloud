<template>
  <el-drawer :model-value="modelValue" class="device-model-drawer locale-drawer model-selection-drawer" :class="{ 'device-model-drawer--hub': source === 'hub' }" :title="$tp(singleModel ? '批量下发小模型' : '下发小模型')" direction="rtl" size="min(1480px, calc(100vw - 32px))"
    append-to-body :before-close="closeDrawer" :show-close="!submitting"
    modal-class="device-model-mask" :close-on-click-modal="!submitting && !reviewEditorModel" :close-on-press-escape="!submitting && !reviewEditorModel" @update:model-value="emit('update:modelValue', $event)">
    <div class="picker-shell">
      <ModelHubCatalog v-if="source === 'hub' && modelValue" :devices="targetDevices" @submitted="emit('submitted')" @count="hubTotal = $event" @busy="submitting = $event; emit('busy', $event)">
        <template #tabs>
          <el-tabs v-model="source" class="source-tabs">
            <el-tab-pane :disabled="submitting" :label="$tp('自主训练的模型{value0}', { value0: sourceTotal === null ? '' : ` (${sourceTotal})` })" name="local" />
            <el-tab-pane :label="`Model Hub${hubTotal === null ? '' : ` (${hubTotal})`}`" name="hub" :disabled="submitting" />
          </el-tabs>
        </template>
      </ModelHubCatalog>
      <template v-if="source === 'local'">
      <div class="picker-header">
        <el-tabs v-model="source" class="source-tabs">
          <el-tab-pane :disabled="submitting" :label="$tp('自主训练的模型{value0}', { value0: sourceTotal === null ? '' : ` (${sourceTotal})` })" name="local" />
          <el-tab-pane :label="`Model Hub${hubTotal === null ? '' : ` (${hubTotal})`}`" name="hub" :disabled="submitting" />
        </el-tabs>
        <div class="picker-toolbar">
          <el-input v-model="keyword" :placeholder="$tp('搜索模型或算法名称')" :prefix-icon="Search" clearable
            :disabled="submitting" @input="scheduleSearch" @keyup.enter="searchNow" />
          <span class="target-device" :title="targetTooltip">
            <span class="target-label">{{ $tp('目标') }}</span>
            <strong data-i18n-ignore>{{ targetDevices.length > 1 ? $tp('{value0} 台设备', { value0: targetDevices.length }) : targetNames }}</strong>
            <span v-if="offlineDeviceCount" class="target-offline">{{ $tp('离线 {value0}', { value0: offlineDeviceCount }) }}</span>
          </span>
        </div>
      </div>

      <div class="category-tabs" role="tablist" :aria-label="$tp('模型分类')">
        <button v-for="item in categories" :key="item.value" role="tab" :aria-selected="category === item.value"
          :class="{ active: category === item.value }" :disabled="submitting" @click="selectCategory(item.value)">{{ $tp(item.label) }}</button>
      </div>

      <div ref="pickerColumns" class="picker-columns">
        <section class="model-catalog" :aria-label="$tp('自主训练模型列表')">
          <div v-if="loadError" class="catalog-error">
            <el-alert :title="loadError" type="error" :closable="false" show-icon />
            <el-button @click="loadModels">{{ $tp('重新加载') }}</el-button>
          </div>
          <div v-loading="loading" class="catalog-content">
            <el-empty v-if="!loading && !loadError && !models.length" :description="keyword || category ? $tp('没有匹配的模型') : $tp('暂无自主训练模型，请先完成训练并保存到算法模型')" />
            <div v-else class="model-grid">
              <div v-for="model in models" :key="model.id" class="model-card"
                :class="{ selected: isSelected(model.id), unavailable: !model.deployable, locked: submitting || modelHasResults(model.id) }">
                <!-- The pick button spans the whole card; only the details link sits above it. -->
                <button type="button" class="model-pick" :title="model.modelName"
                  :aria-label="$tp('{value0}，版本 {value1}{value2}', { value0: model.modelName, value1: model.version ?? '-', value2: model.deployable ? '' : $tp(isAudioModel(model) ? '，暂无可用 ONNX' : '，暂无可用 OM') })"
                  :aria-pressed="isSelected(model.id)" :disabled="submitting || !model.deployable || modelHasResults(model.id)"
                  @click="toggleModel(model)" />
                <div class="model-cover">
                  <el-image v-if="model.imageUrl" :src="model.imageUrl" fit="cover" loading="lazy">
                    <template #error><div class="cover-placeholder"><el-icon><Picture /></el-icon></div></template>
                  </el-image>
                  <div v-else class="cover-placeholder"><el-icon><Picture /></el-icon></div>
                  <span class="selection-dot"><el-icon v-if="isSelected(model.id)"><Check /></el-icon></span>
                  <span class="version-label">{{ model.version == null ? $tp('未标版本') : `V${model.version}` }}</span>
                </div>
                <div class="model-card-body">
                  <h3 data-i18n-ignore :title="model.modelName">{{ model.modelName || $tp('未命名模型') }}</h3>
                  <p class="model-category">{{ $tp(categoryLabel(model.category)) }}<span v-if="model.algorithmName" data-i18n-ignore> · {{ model.algorithmName }}</span></p>
                  <p class="model-description">{{ model.description || $tp('暂无模型描述') }}</p>
                  <div class="model-foot">
                    <span class="model-availability" :class="{ warning: !model.deployable }">
                      {{ model.deployable ? $tp(isAudioModel(model) ? 'ONNX 音频' : 'OM 小模型') : $tp(isAudioModel(model) ? '暂无可用 ONNX' : '暂无可用 OM') }}
                    </span>
                    <span v-if="canReview && reviewFlows[String(model.id)]" class="card-flow-dot">{{ $tp('已配复核') }}</span>
                    <el-button class="description-toggle" link type="primary" :disabled="submitting" @click="detailModel = model; detailVisible = true">{{ $tp('详情') }}</el-button>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </section>

        <aside class="workspace-aside" :aria-label="$tp('已选模型与下发结果')">
          <div class="aside-tabs" role="tablist">
            <button type="button" role="tab" class="aside-tab" :class="{ active: activeTab === 'selected' }"
              :aria-selected="activeTab === 'selected'" @click="activeTab = 'selected'">
              <span>{{ $tp('待下发配置') }}</span>
              <span class="tab-count">{{ selected.length }}</span>
            </button>
            <button type="button" role="tab" class="aside-tab" :class="{ active: activeTab === 'results', disabled: !hasResults }"
              :aria-selected="activeTab === 'results'" :disabled="!hasResults" @click="activeTab = 'results'">
              <span>{{ $tp('下发结果') }}</span>
              <span class="tab-count" :class="{ warn: stats.attention > 0, ok: hasResults && stats.attention === 0 && stats.pending === 0 && stats.reviewWaiting === 0 }">
                {{ resultList.length }}
              </span>
            </button>
          </div>

          <div v-if="activeTab === 'selected'" class="aside-panel">
            <div v-if="!singleModel" class="aside-subbar">
              <span class="subbar-text">
                {{ selected.length ? $tp('已选 {value0} 个模型', { value0: selected.length }) : $tp('点击左侧卡片选择小模型') }}
              </span>
              <el-button v-if="selected.length && !hasResults" link type="info" size="small" :disabled="submitting" @click="clearSelection">
                {{ $tp('清空') }}
              </el-button>
            </div>

            <div class="aside-scroll">
              <div v-if="!selected.length" class="aside-empty">
                <span class="aside-empty-icon"><el-icon><Cpu /></el-icon></span>
                <strong>{{ $tp(singleModel ? '选择一个端侧小模型' : '请选择端侧小模型') }}</strong>
              </div>

              <div v-for="model in selected" :key="model.id" class="staged-card"
                :class="{ submitted: modelHasResults(model.id), 'with-flow': canAttachReview(model) && !!reviewFlows[String(model.id)] }">
                <div class="staged-head">
                  <div class="staged-title">
                    <strong data-i18n-ignore :title="model.modelName">{{ model.modelName }}</strong>
                    <span class="staged-ver">{{ model.version == null ? $tp('未标版本') : `V${model.version}` }} · {{ isAudioModel(model) ? 'ONNX' : 'OM' }}</span>
                  </div>
                  <el-button v-if="modelHasResults(model.id)" link type="primary" size="small" @click="activeTab = 'results'">
                    {{ $tp('看结果') }}
                  </el-button>
                  <el-button v-else link :icon="Close" class="remove-btn" :disabled="submitting"
                    :aria-label="$tp('移除 {value0}', { value0: model.modelName })" @click="toggleModel(model)" />
                </div>

                <div class="layer-row edge-row">
                  <span class="layer-tag edge">{{ $tp('端侧') }}</span>
                  <span class="layer-text">
                    {{ targetDevices.length > 1 ? $tp('下发至 {value0} 台设备', { value0: targetDevices.length }) : $tp('下发至当前设备') }}
                  </span>
                </div>

                <div v-if="canAttachReview(model)" class="layer-row cloud-row" :class="{ configured: !!reviewFlows[String(model.id)] }">
                  <template v-if="reviewFlows[String(model.id)]">
                    <div class="cloud-configured">
                      <div class="cloud-top">
                        <span class="layer-tag cloud">{{ $tp('云端复核') }} · {{ reviewFlows[String(model.id)].steps.length }}</span>
                        <span class="cloud-hint">{{ $tp('端侧确认后激活') }}</span>
                        <div v-if="!modelHasResults(model.id)" class="cloud-actions">
                          <el-button link type="primary" size="small" :disabled="submitting" @click="openReviewEditor(model)">{{ $tp('编辑') }}</el-button>
                          <el-button link type="info" size="small" :disabled="submitting" @click="clearReviewFlow(model.id)">{{ $tp('移除') }}</el-button>
                        </div>
                      </div>
                      <div class="cloud-chain" data-i18n-ignore :title="flowSummaryText(reviewFlows[String(model.id)])">
                        {{ flowSummaryText(reviewFlows[String(model.id)]) }}
                      </div>
                    </div>
                  </template>
                  <template v-else>
                    <span class="layer-text muted">{{ $tp('云端复核（可选）') }}</span>
                    <el-button v-if="!modelHasResults(model.id)" class="attach-btn" size="small" plain type="primary"
                      :disabled="submitting" @click="openReviewEditor(model)">
                      {{ $tp(singleModel ? '批量设置复核' : '配置流程') }}
                    </el-button>
                  </template>
                </div>

                <div v-else-if="isAudioModel(model) && canReview" class="layer-row audio-row">
                  <span class="layer-tag muted">{{ $tp('音频') }}</span>
                  <span class="layer-text muted">{{ $tp('仅端侧下发，不参与云端复核') }}</span>
                </div>
              </div>
            </div>
          </div>

          <div v-else class="aside-panel">
            <div class="results-summary">
              <div class="summary-metrics">
                <span class="metric success">{{ $tp('端侧成功 {value0}', { value0: stats.success }) }}</span>
                <span v-if="stats.pending" class="metric pending">{{ $tp('进行中 {value0}', { value0: stats.pending }) }}</span>
                <span v-if="stats.failed" class="metric failed">{{ $tp('失败 {value0}', { value0: stats.failed }) }}</span>
                <span v-if="stats.uncertain" class="metric warn">{{ $tp('未确认 {value0}', { value0: stats.uncertain }) }}</span>
                <span v-if="stats.reviewApplied" class="metric cloud-ok">{{ $tp('复核已激活 {value0}', { value0: stats.reviewApplied }) }}</span>
                <span v-if="stats.reviewWaiting" class="metric cloud-wait">{{ $tp('复核待激活 {value0}', { value0: stats.reviewWaiting }) }}</span>
                <span v-if="stats.reviewIssue" class="metric warn">{{ $tp('复核未应用 {value0}', { value0: stats.reviewIssue }) }}</span>
              </div>
              <div v-if="resultList.length > 2" class="result-filters">
                <button type="button" :class="{ active: resultFilter === 'all' }" @click="resultFilter = 'all'">{{ $tp('全部') }}</button>
                <button type="button" :class="{ active: resultFilter === 'active' }" @click="resultFilter = 'active'">{{ $tp('进行中') }}</button>
                <button type="button" :class="{ active: resultFilter === 'attention' }" @click="resultFilter = 'attention'">{{ $tp('需关注') }}</button>
              </div>
            </div>

            <div class="aside-scroll">
              <p v-if="!filteredResultGroups.length" class="empty-filter">{{ $tp('当前筛选下无任务') }}</p>
              <div v-for="group in filteredResultGroups" :key="group.modelId" class="result-group">
                <div class="result-group-head">
                  <strong data-i18n-ignore :title="group.modelName">{{ group.modelName }}</strong>
                  <span class="group-count">{{ group.items.length }}</span>
                </div>
                <div v-for="item in group.items" :key="item.deviceId" class="result-pair">
                  <div v-if="targetDevices.length > 1" class="pair-device">
                    <span class="pair-device-name" data-i18n-ignore :title="item.deviceName">{{ item.deviceName }}</span>
                    <span v-if="item.deviceName !== item.deviceId" class="pair-device-id" data-i18n-ignore :title="item.deviceId">{{ item.deviceId }}</span>
                  </div>
                  <div class="pair-status-line" :class="item.state">
                    <span class="status-dot" />
                    <span class="status-scope">{{ $tp('端侧') }}</span>
                    <span class="status-msg">{{ $tp(item.message) }}</span>
                  </div>
                  <div v-if="hasPairReview(item)" class="pair-review-line" :class="pairReviewTone(item)">
                    <span class="status-dot" />
                    <span class="status-scope">{{ $tp('云端复核') }}</span>
                    <span class="status-msg">{{ pairReviewText(item) }}</span>
                  </div>
                  <div v-if="item.reviewFlow" class="pair-flow-chain" data-i18n-ignore :title="flowSummaryText(item.reviewFlow)">
                    {{ flowSummaryText(item.reviewFlow) }}
                  </div>
                </div>
              </div>
            </div>

            <div v-if="retryablePairs.length || uncertainPairs.length" class="results-actions">
              <el-button v-if="retryablePairs.length" size="small" type="primary" plain :disabled="submitting" @click="retryFailed">
                {{ $tp('重试失败项') }} ({{ retryablePairs.length }})
              </el-button>
              <el-button v-if="uncertainPairs.length" size="small" type="warning" plain :disabled="submitting" @click="recoverUncertain">
                {{ $tp('核实提交结果') }} ({{ uncertainPairs.length }})
              </el-button>
            </div>
          </div>
        </aside>
      </div>
      </template>
      <!-- Keep the model until the close animation ends so the dialog does not flash an empty state. -->
      <el-dialog v-model="detailVisible" class="model-description-dialog" :title="detailModel?.modelName || $tp('未命名模型')" width="min(560px, 92vw)" append-to-body @closed="detailModel = null">
        <div v-if="detailModel" class="model-detail">
          <div class="model-detail-head">
            <el-image v-if="detailModel.imageUrl" class="model-detail-cover" :src="detailModel.imageUrl" fit="cover">
              <template #error><div class="cover-placeholder"><el-icon><Picture /></el-icon></div></template>
            </el-image>
            <div v-else class="cover-placeholder model-detail-cover"><el-icon><Picture /></el-icon></div>
            <div class="model-detail-summary">
              <dl class="model-detail-meta">
                <div><dt>{{ $tp('模型版本') }}</dt><dd>{{ detailModel.version == null ? $tp('未标版本') : `V${detailModel.version}` }}</dd></div>
                <div><dt>{{ $tp('模型分类') }}</dt><dd>{{ $tp(categoryLabel(detailModel.category)) }}</dd></div>
                <div><dt>{{ $tp('所属算法') }}</dt><dd>{{ detailModel.algorithmName || '-' }}</dd></div>
              </dl>
              <el-tag :type="detailModel.deployable ? 'success' : 'warning'" size="small" effect="light">{{ detailModel.deployable ? $tp(isAudioModel(detailModel) ? 'ONNX 模型' : 'OM 小模型') : $tp(isAudioModel(detailModel) ? '暂无可用 ONNX 产物' : '暂无可用 OM 产物') }}</el-tag>
            </div>
          </div>
          <h4 class="model-detail-caption">{{ $tp('模型描述') }}</h4>
          <p class="model-detail-description">{{ detailModel.description || $tp('暂无模型描述') }}</p>
        </div>
        <template #footer><el-button @click="detailVisible = false">{{ $tp('关闭') }}</el-button></template>
      </el-dialog>
    </div>
    <template v-if="source === 'local'" #footer>
      <div class="picker-footer">
        <div v-if="total > pageSize" class="catalog-pagination">
          <el-pagination v-model:current-page="page" :page-size="pageSize" :total="total" :pager-count="5"
            :disabled="submitting || loading" layout="total, prev, pager, next" background @current-change="loadModels" />
        </div>
        <div class="drawer-footer">
          <span class="footer-status">
            <template v-if="submitting">
              {{ $tp('正在提交 {value0} / {value1}', { value0: submittedIndex, value1: batchSize }) }}
            </template>
            <template v-else-if="singleModel">
              <template v-if="pendingModels.length">{{ pendingModels[0].modelName }} · {{ $tp('{value0} 台设备', { value0: targetDevices.length }) }}</template>
            </template>
            <template v-else>
              {{ $tp('待下发 {value0} 个模型', { value0: pendingModels.length }) }}
              <template v-if="targetDevices.length > 1"> · {{ $tp('{value0} 台设备', { value0: targetDevices.length }) }} · {{ $tp('{value0} 项任务', { value0: pendingModels.length * targetDevices.length }) }}</template>
              <template v-if="canReview && pendingFlowCount"> · {{ $tp('含 {value0} 个复核流程', { value0: pendingFlowCount }) }}</template>
            </template>
          </span>
          <div class="drawer-footer-actions">
            <el-button :disabled="submitting" @click="closeDrawer()">{{ hasResults ? $tp('关闭') : $tp('取消') }}</el-button>
            <el-button type="primary" :loading="submitting" :disabled="!pendingModels.length || !targetDevices.length || targetDevices.length > 20 || (targetDevices.length === 1 && !targetDevices[0].online)" @click="submitSelection">
              <template v-if="singleModel">{{ $tp(pendingFlowCount ? '下发并配置复核' : '下发小模型') }}</template>
              <template v-else>{{ $tp('开始下发') }}{{ pendingModels.length ? ' (' + pendingModels.length + ')' : '' }}</template>
            </el-button>
          </div>
        </div>
      </div>
    </template>
  </el-drawer>

  <CloudFlowEditor
    v-if="canReview && reviewEditorModel"
    :device-model="{ modelId: String(reviewEditorModel.id), modelName: reviewEditorModel.modelName || String(reviewEditorModel.id) }"
    :review-flow="reviewFlows[String(reviewEditorModel.id)] || null"
    :can-review="true"
    :dispatch="true"
    @confirm="receiveReview"
    @close="reviewEditorModel = null"
  />
</template>

<script setup>
import { isAudioAlgorithm, isAudioAnnotationType } from '@/utils/algorithmTaxonomy.mjs'
import { translatePhrase as uiText } from '@/i18n'
import { canAccessPage } from '@/utils/menuAccess.mjs'
import { menuPermissions } from '@/utils/menuAccessState'
import { cloneReviewFlow, reviewFlowSummary } from '@/utils/deviceReview.mjs'

import { computed, defineAsyncComponent, nextTick, onMounted, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Check, Close, Cpu, Picture, Search } from '@element-plus/icons-vue'
import { getDeviceModelCandidates, submitSavedModelAttempt, getSavedModelAttempt } from '@/api/deviceModelCatalog'
import { pairKey, attemptResult, shouldPollAttempt } from '@/utils/savedModelDispatch.mjs'
import { captureComputeIdentity } from '@/utils/computeIdentityRequest'
import { fitGridPageSize } from '@/utils/gridPageSize.mjs'
import ModelHubCatalog from './ModelHubCatalog.vue'

const CloudFlowEditor = defineAsyncComponent(() => import('@/views/DecisionAI/cloudAi/CloudFlowEditor.vue'))

const props = defineProps({ modelValue: Boolean, singleModel: Boolean, device: { type: Object, default: null }, devices: { type: Array, default: null } })
const emit = defineEmits(['update:modelValue', 'busy', 'submitted'])
const source = ref('local')
const hubTotal = ref(null)
const canReview = computed(() => Array.isArray(menuPermissions.value) && canAccessPage('/llm-review-tasks', menuPermissions.value))
const isAudioModel = model => model?.deployFormat === 'onnx' || isAudioAlgorithm(model) || isAudioAnnotationType(model?.annotationType)
const canAttachReview = model => canReview.value && !isAudioModel(model)
const categories = [
  { value: '', label: '全部' }, { value: 'personDetect', label: '行人检测' },
  { value: 'detect', label: '目标检测' }, { value: 'segment', label: '实例分割' },
  { value: 'semanticSeg', label: '语义分割' }, { value: 'classify', label: '图像分类' },
  { value: 'pose', label: '关键点检测' }, { value: 'obb', label: '旋转目标检测' }, { value: 'faceDetect', label: '人脸识别' },
  { value: 'soundClassification', label: '声音分类' }, { value: 'speechWakeup', label: '语音唤醒' },
  { value: 'voiceprintRecognition', label: '声纹识别' }, { value: 'speechRecognition', label: '语音识别' },
  { value: 'speechSynthesis', label: '语音合成' }, { value: 'speechTranslation', label: '语音翻译' }
]
const categoryLabel = value => categories.find(item => item.value === value && value)?.label || '其他模型'
const keyword = ref('')
const category = ref('')
const page = ref(1)
const pageSize = ref(12)
const pickerColumns = ref(null)
const detailModel = ref(null)
const detailVisible = ref(false)
const models = ref([])
const total = ref(0)
const sourceTotal = ref(null)
const loading = ref(false)
const loadError = ref('')
const selected = ref([])
const reviewFlows = ref({})
const reviewEditorModel = ref(null)
const activeTab = ref('selected')
const resultFilter = ref('all')
const results = ref({})
const submitting = ref(false)
const submittedIndex = ref(0)
const batchSize = ref(0)
const targetDevices = ref([])

const targetNames = computed(() => targetDevices.value.map(device => device.deviceName || device.deviceId).join('、'))
const targetTooltip = computed(() => targetDevices.value.map(device => `${device.deviceName || device.deviceId} (${device.deviceId})`).join('\n'))
const offlineDeviceCount = computed(() => targetDevices.value.filter(device => !device.online).length)
const resultList = computed(() => Object.values(results.value))
const hasResults = computed(() => resultList.value.length > 0)
const modelHasResults = id => resultList.value.some(item => item.modelId === String(id))
const pendingModels = computed(() => selected.value.filter(model => !modelHasResults(model.id)))
const pendingFlowCount = computed(() => pendingModels.value.filter(model => canAttachReview(model) && !!reviewFlows.value[String(model.id)]).length)
const retryablePairs = computed(() => resultList.value.filter(item => item.retryable))
const uncertainPairs = computed(() => resultList.value.filter(item => item.state === 'uncertain'))
const isSelected = id => selected.value.some(model => model.id === id)
const flowSummaryText = flow => reviewFlowSummary(flow, uiText)

const stats = computed(() => {
  const s = { success: 0, pending: 0, failed: 0, uncertain: 0, reviewApplied: 0, reviewWaiting: 0, reviewIssue: 0, attention: 0 }
  for (const item of resultList.value) {
    if (item.state === 'success') s.success++
    else if (item.state === 'failed') s.failed++
    else if (item.state === 'uncertain') s.uncertain++
    else s.pending++
    if (item.reviewState === 'APPLIED') s.reviewApplied++
    else if (item.reviewState === 'WAITING' && item.state !== 'failed') s.reviewWaiting++
    else if (item.reviewState === 'CONFLICT' || item.reviewState === 'FAILED') s.reviewIssue++
    if (isAttentionItem(item)) s.attention++
  }
  return s
})

function isAttentionItem(item) {
  return item.state === 'failed' || item.state === 'uncertain' ||
    item.reviewState === 'CONFLICT' || item.reviewState === 'FAILED' ||
    item.reviewStatus === 'warning'
}

function isActiveItem(item) {
  return item.state === 'pending' || (item.state === 'success' && item.reviewState === 'WAITING')
}

const filteredResultGroups = computed(() => {
  const groups = new Map()
  for (const item of resultList.value) {
    if (resultFilter.value === 'active' && !isActiveItem(item)) continue
    if (resultFilter.value === 'attention' && !isAttentionItem(item)) continue
    if (!groups.has(item.modelId)) {
      const matched = selected.value.find(model => String(model.id) === item.modelId)
      groups.set(item.modelId, { modelId: item.modelId, modelName: item.modelName || matched?.modelName || item.modelId, items: [] })
    }
    groups.get(item.modelId).items.push(item)
  }
  return Array.from(groups.values())
})

function hasPairReview(item) {
  return Boolean(item?.reviewFlow || item?.reviewState || item?.reviewMessage)
}

function pairReviewTone(item) {
  if (item.reviewStatus) return item.reviewStatus
  if (item.state === 'failed') return 'muted'
  return 'pending'
}

function pairReviewText(item) {
  if (item.reviewMessage) return uiText(item.reviewMessage)
  if (item.state === 'failed') return uiText('端侧未部署成功，复核未激活')
  return uiText('等待端侧确认后激活复核')
}

let searchTimer
let requestSequence = 0
let session = 0
let identityTimer, drawerIdentity, resultTimer, polling = false, activeTargets = ''
let cardRow = 0, fitTimer
// Refit after the resize settles and keep the current cards on screen while the fitted page loads.
const pageSizeObserver = new ResizeObserver(() => {
  clearTimeout(fitTimer)
  fitTimer = setTimeout(() => { if (fitPageSize()) loadModels({ keep: true }) }, 250)
})

function toggleModel(model) {
  if (submitting.value || !model.deployable || modelHasResults(model.id)) return
  if (isSelected(model.id)) {
    selected.value = selected.value.filter(item => item.id !== model.id)
    clearReviewFlow(model.id)
  } else {
    if (props.singleModel) {
      // Previous receipts remain in results. A new choice never inherits a different model's review.
      selected.value = [model]
      reviewFlows.value = {}
      reviewEditorModel.value = null
    } else {
      selected.value = [...selected.value, model]
    }
    activeTab.value = 'selected'
  }
}

function clearSelection() {
  if (submitting.value || hasResults.value) return
  selected.value = []
  reviewFlows.value = {}
  reviewEditorModel.value = null
}

function openReviewEditor(model) {
  if (!canAttachReview(model) || submitting.value || modelHasResults(model.id)) return
  reviewEditorModel.value = { id: String(model.id), modelName: model.modelName || String(model.id) }
}

function receiveReview(flow) {
  const target = reviewEditorModel.value
  reviewEditorModel.value = null
  if (!target || !canReview.value || submitting.value || modelHasResults(target.id)) return
  const model = selected.value.find(item => String(item.id) === String(target.id))
  if (!model || !canAttachReview(model)) return
  const id = String(model.id)
  const cloned = cloneReviewFlow(flow)
  const next = { ...reviewFlows.value }
  if (cloned) next[id] = cloned
  else delete next[id]
  reviewFlows.value = next
}

function clearReviewFlow(modelId) {
  if (submitting.value || modelHasResults(modelId)) return
  const id = String(modelId)
  if (!Object.prototype.hasOwnProperty.call(reviewFlows.value, id)) return
  const next = { ...reviewFlows.value }
  delete next[id]
  reviewFlows.value = next
}

// Size each page to the visible catalog so a short page leaves no large blank region under the cards.
function fitPageSize() {
  const host = pickerColumns.value
  if (!host || submitting.value) return false
  const stacked = window.innerWidth <= 1040
  const tray = stacked ? host.querySelector('.workspace-aside') : null
  const catalog = host.querySelector('.model-catalog') || host
  const next = fitGridPageSize(host.querySelector('.model-grid'), {
    area: stacked ? host : catalog,
    card: host.querySelector('.model-card'),
    row: cardRow || 121,
    reserved: tray ? Math.min(tray.offsetHeight + 12, Math.floor(host.clientHeight * 0.45)) : 0
  })
  if (!next || next === pageSize.value) return false
  pageSize.value = next
  page.value = Math.min(page.value, Math.max(1, Math.ceil(total.value / next)))
  return true
}

async function loadModels({ keep = false } = {}) {
  const sequence = ++requestSequence
  loading.value = true
  loadError.value = ''
  fitPageSize()
  if (!keep) models.value = []
  try {
    const response = await getDeviceModelCandidates({ current: page.value, size: pageSize.value, keyword: keyword.value.trim(), category: category.value })
    if (sequence !== requestSequence || !props.modelValue) return
    if (!Array.isArray(response?.data?.records)) throw new Error('模型列表响应格式不正确')
    models.value = response.data.records.map(model => ({ ...model, id: String(model.id) }))
    total.value = Number(response.data.total || 0)
    if (!keyword.value.trim() && !category.value) sourceTotal.value = total.value
    // The first page estimates the card height; re-fit once a rendered card can be measured.
    await nextTick()
    if (sequence !== requestSequence) return
    const card = pickerColumns.value?.querySelector('.model-card')
    if (!card) return
    cardRow = card.getBoundingClientRect().height + 10
    if (fitPageSize()) loadModels({ keep: true })
  } catch (error) {
    if (sequence === requestSequence && props.modelValue) {
      total.value = 0
      loadError.value = error?.response?.status === 404 ? '当前后端尚未提供自主训练模型选择接口，请更新 VLS 后端后重试' : error?.response?.data?.msg || error?.message || '加载模型失败'
    }
  } finally { if (sequence === requestSequence) loading.value = false }
}

function searchNow() { clearTimeout(searchTimer); page.value = 1; loadModels() }
function scheduleSearch() {
  clearTimeout(searchTimer)
  // Invalidate an older request immediately, before the debounce delay.
  requestSequence++
  searchTimer = setTimeout(searchNow, 300)
}
function selectCategory(value) { category.value = value; searchNow() }
function closeDrawer(done) {
  if (submitting.value) return
  reviewEditorModel.value = null
  if (typeof done === 'function') done()
  emit('update:modelValue', false)
}

async function submitSelection() {
  try { drawerIdentity?.assertCurrent() } catch { onDeviceModelIdentityChanged(); return }
  if (submitting.value || !pendingModels.value.length || !targetDevices.value.length || targetDevices.value.length > 20) return
  if (props.singleModel && pendingModels.value.length !== 1) return
  reviewEditorModel.value = null
  const operationId = crypto.randomUUID()
  const batch = pendingModels.value.flatMap(model => {
    const attachedFlow = canAttachReview(model) ? cloneReviewFlow(reviewFlows.value[String(model.id)]) : null
    return targetDevices.value.map(device => ({
      modelId: String(model.id),
      modelName: model.modelName || String(model.id),
      isAudio: isAudioModel(model),
      deviceId: device.deviceId,
      deviceName: device.deviceName || device.deviceId,
      operationId,
      reviewFlow: attachedFlow
    }))
  })
  activeTab.value = 'results'
  resultFilter.value = 'all'
  await submitPairs(batch)
}

async function retryFailed() {
  if (submitting.value) return
  const operationId = crypto.randomUUID()
  const batch = retryablePairs.value.map(item => ({
    modelId: item.modelId,
    modelName: item.modelName,
    isAudio: item.isAudio,
    deviceId: item.deviceId,
    deviceName: item.deviceName,
    operationId,
    reviewFlow: canReview.value && !item.isAudio ? cloneReviewFlow(item.reviewFlow) : null
  }))
  await submitPairs(batch)
}

async function recoverUncertain() {
  if (submitting.value) return
  const batch = uncertainPairs.value.map(item => ({
    modelId: item.modelId,
    modelName: item.modelName,
    isAudio: item.isAudio,
    deviceId: item.deviceId,
    deviceName: item.deviceName,
    operationId: item.operationId,
    reviewFlow: canReview.value && !item.isAudio ? cloneReviewFlow(item.reviewFlow) : null
  }))
  await submitPairs(batch)
}

async function submitPairs(batch) {
  if (submitting.value || !batch.length) return
  const currentSession = session
  const identity = captureComputeIdentity()
  batchSize.value = batch.length
  submittedIndex.value = 0
  submitting.value = true
  emit('busy', true)
  let submitted = 0
  try {
    for (const item of batch) {
      if (currentSession !== session) break
      submittedIndex.value++
      const key = pairKey(item.modelId, item.deviceId)
      const flowToSend = canReview.value && !item.isAudio ? cloneReviewFlow(item.reviewFlow) : null
      results.value[key] = { ...item, reviewFlow: flowToSend, state: 'pending', retryable: false, message: '正在提交…' }
      try {
        identity.assertCurrent()
        const response = flowToSend
          ? await submitSavedModelAttempt(item.modelId, item.deviceId, item.operationId, flowToSend)
          : await submitSavedModelAttempt(item.modelId, item.deviceId, item.operationId)
        if (currentSession !== session) break
        identity.assertCurrent()
        if (response?.code !== 200) throw new Error(response?.msg || '提交结果未确认')
        results.value[key] = { ...item, reviewFlow: flowToSend, ...attemptResult(response.data) }
        if (results.value[key].state !== 'failed' && results.value[key].state !== 'uncertain') submitted++
      } catch (error) {
        if (currentSession !== session) break
        try { identity.assertCurrent() } catch { onDeviceModelIdentityChanged(); break }
        if (error?.code === 'COMPUTE_IDENTITY_CHANGED') { onDeviceModelIdentityChanged(); break }
        results.value[key] = { ...item, reviewFlow: flowToSend, state: 'uncertain', retryable: false, message: error?.data?.msg || error?.response?.data?.msg || error?.message || '提交结果未确认，请核实任务' }
      }
    }
    if (submitted && currentSession === session) { ElMessage.success(uiText('已提交 {value0} 个模型下发任务', { value0: submitted })); emit('submitted') }
  } finally {
    if (currentSession === session) { submitting.value = false; emit('busy', false) }
  }
}

async function refreshResults() {
  if (submitting.value || polling || !props.modelValue) return
  polling = true
  const currentSession = session
  try {
    for (const item of Object.values(results.value).filter(shouldPollAttempt)) {
      try {
        drawerIdentity.assertCurrent()
        const response = await getSavedModelAttempt(item.modelId, item.deviceId, item.operationId)
        if (currentSession !== session) return
        drawerIdentity.assertCurrent()
        if (response?.code === 200) {
          const base = {
            modelId: item.modelId,
            modelName: item.modelName,
            isAudio: item.isAudio,
            deviceId: item.deviceId,
            deviceName: item.deviceName,
            operationId: item.operationId,
            reviewFlow: item.reviewFlow
          }
          results.value[pairKey(item.modelId, item.deviceId)] = { ...base, ...attemptResult(response.data) }
        }
      } catch (error) {
        if (currentSession !== session) return
        try { drawerIdentity.assertCurrent() } catch { onDeviceModelIdentityChanged(); return }
        const errText = error?.data?.msg || error?.message || '请核实原任务'
        if (item.state === 'success' && item.reviewState === 'WAITING') {
          results.value[pairKey(item.modelId, item.deviceId)] = {
            ...item,
            reviewStatus: 'warning',
            reviewMessage: `无法刷新复核状态：${errText}`
          }
        } else {
          results.value[pairKey(item.modelId, item.deviceId)] = {
            ...item,
            state: 'uncertain',
            retryable: false,
            message: `无法刷新任务状态：${errText}`
          }
        }
      }
    }
  } finally { if (currentSession === session) polling = false }
}

function onDeviceModelIdentityChanged() {
  session++
  requestSequence++
  clearTimeout(searchTimer)
  clearInterval(identityTimer); clearInterval(resultTimer)
  models.value = []; selected.value = []; reviewFlows.value = {}; reviewEditorModel.value = null; results.value = {}
  activeTab.value = 'selected'; resultFilter.value = 'all'
  targetDevices.value = []; activeTargets = ''; polling = false; drawerIdentity = null
  total.value = 0; sourceTotal.value = null; hubTotal.value = null
  submittedIndex.value = 0; batchSize.value = 0; submitting.value = false; loading.value = false
  keyword.value = ''; category.value = ''; page.value = 1; source.value = 'local'
  loadError.value = props.modelValue ? '登录身份已变化，请刷新模型列表并重新选择；已发送的任务请在原账号下核实' : ''
  emit('busy', false)
  emit('update:modelValue', false)
}

watch(canReview, allowed => {
  if (!allowed) {
    reviewEditorModel.value = null
    reviewFlows.value = {}
  }
})

watch(source, value => {
  if (value !== 'local') reviewEditorModel.value = null
})

watch([() => props.modelValue, () => (props.devices || [props.device]).map(item => item?.deviceId).join('|')], async ([visible, targetKey]) => {
  session++
  const currentSession = session
  requestSequence++
  clearTimeout(searchTimer)
  clearInterval(identityTimer)
  clearInterval(resultTimer)
  submitting.value = false; polling = false; emit('busy', false)
  detailVisible.value = false; detailModel.value = null; reviewEditorModel.value = null
  if (visible) {
    try { drawerIdentity?.assertCurrent() } catch { onDeviceModelIdentityChanged(); return }
    if (activeTargets !== targetKey || !hasResults.value) {
      keyword.value = ''; category.value = ''; page.value = 1; selected.value = []; reviewFlows.value = {}
      results.value = {}; sourceTotal.value = null; activeTab.value = 'selected'; resultFilter.value = 'all'
    }
    targetDevices.value = [...new Map((props.devices || [props.device]).filter(item => item?.deviceId).map(item => [item.deviceId, { ...item }])).values()]
    activeTargets = targetKey
    drawerIdentity = captureComputeIdentity()
    identityTimer = setInterval(() => { try { drawerIdentity.assertCurrent() } catch { clearInterval(identityTimer); onDeviceModelIdentityChanged() } }, 500)
    resultTimer = setInterval(refreshResults, 5000)
    // The drawer body has to be laid out before the catalog height can size the page.
    await nextTick()
    if (currentSession !== session) return
    loadModels()
    await refreshResults()
  }
})
watch(pickerColumns, el => { pageSizeObserver.disconnect(); if (el) pageSizeObserver.observe(el) })
onMounted(() => { window.addEventListener('modelHubAuthChanged', onDeviceModelIdentityChanged) })
onBeforeUnmount(() => {
  session++; requestSequence++; reviewEditorModel.value = null
  clearTimeout(searchTimer); clearTimeout(fitTimer); clearInterval(identityTimer); clearInterval(resultTimer)
  pageSizeObserver.disconnect()
  window.removeEventListener('modelHubAuthChanged', onDeviceModelIdentityChanged)
})
</script>

<style scoped>
.picker-shell { display: flex; flex-direction: column; height: 100%; min-height: 0; }
.source-tabs { flex: none; }
.source-tabs :deep(.el-tabs__item) { height: 34px; font-size: 14px; padding: 0 20px; }
.source-tabs :deep(.el-tabs__nav-wrap::after) { display: none; }
.source-tabs :deep(.el-tabs__active-bar) { height: 3px; border-radius: 3px; }
.picker-header { display: flex; align-items: center; justify-content: space-between; gap: 24px; flex: none; padding-bottom: 6px; }
.picker-header :deep(.el-tabs__header) { margin-bottom: 0; }
.picker-toolbar { display: flex; justify-content: flex-end; align-items: center; gap: 10px; flex: 1; min-width: 0; }
.picker-toolbar .el-input { width: 320px; min-width: 0; flex: 1; max-width: 320px; }
.picker-toolbar :deep(.el-input__wrapper) { min-height: 34px; border-radius: 8px; background: #fff; box-shadow: 0 0 0 1px #dfe5ee inset; }
.picker-toolbar :deep(.el-input__wrapper.is-focus) { box-shadow: 0 0 0 1px #2f74ff inset; }
.target-device { display: inline-flex; align-items: center; gap: 6px; max-width: 320px; height: 34px; padding: 0 12px; font-size: 12px; color: #556479; background: #fff; border-radius: 8px; box-shadow: 0 0 0 1px #dfe5ee inset; overflow: hidden; white-space: nowrap; }
.target-label { color: #8b99ae; flex: none; }
.target-device strong { font-weight: 600; color: #1e2d42; overflow: hidden; text-overflow: ellipsis; }
.target-offline { flex: none; font-size: 11px; line-height: 18px; padding: 0 6px; border-radius: 999px; background: #fff6e8; color: #b86e14; }


.category-tabs { flex: none; display: flex; gap: 6px; flex-wrap: wrap; margin: 0 0 8px; }
.category-tabs button { border: 1px solid transparent; border-radius: 7px; background: transparent; padding: 4px 10px; cursor: pointer; color: #6f7e94; font-size: 13px; }
.category-tabs button.active { color: #2f74ff; font-weight: 500; background: #e9f1ff; }
.category-tabs button:focus-visible { outline: 2px solid #2f74ff; outline-offset: 2px; }

/* Dedicated side-by-side workspace so catalog, staging, and results never squeeze each other. */
.picker-columns { display: grid; grid-template-columns: minmax(0, 1fr) 416px; gap: 14px; flex: 1; min-height: 0; }
.model-catalog { min-width: 0; display: flex; flex-direction: column; min-height: 0; }
.catalog-content { flex: 1; min-height: 0; overflow-y: auto; overscroll-behavior: contain; scrollbar-gutter: stable; padding: 2px 6px 14px 2px; }
.model-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 256px), 1fr)); gap: 10px; }
.model-card { position: relative; display: grid; grid-template-columns: 56px minmax(0, 1fr); gap: 10px; align-items: center; padding: 11px; min-width: 0; border-radius: 12px; background: #fff; border: 1px solid #e9eff8; overflow: hidden; color: #303846; transition: background-color .15s, border-color .15s, box-shadow .15s; }
.model-pick { position: absolute; inset: 0; z-index: 1; width: 100%; height: 100%; margin: 0; padding: 0; border: 0; border-radius: inherit; background: transparent; cursor: pointer; }
.model-pick:disabled { cursor: not-allowed; }
.model-pick:focus-visible { outline: 2px solid #2f74ff; outline-offset: -2px; }
.model-card:not(.unavailable):not(.locked):hover { border-color: #bfd6ff; box-shadow: 0 2px 10px #2f74ff14; }
.model-card.selected { background: #eef4ff; border-color: #8cb7ff; box-shadow: 0 2px 10px #2f74ff14; }
.model-card.unavailable { background: #f8fafc; border-color: #eef2f7; }
.model-cover { height: 64px; overflow: hidden; border-radius: 7px; position: relative; background: #edf3fc; }
.model-cover .el-image { width: 100%; height: 100%; }
.cover-placeholder { height: 100%; display: flex; flex-direction: column; justify-content: center; align-items: center; gap: 10px; color: #7b9cc4; background: linear-gradient(135deg, #e5effb, #f3f6fc); font-size: 13px; }
.cover-placeholder .el-icon { font-size: 28px; }
.selection-dot { position: absolute; top: 3px; left: 3px; width: 18px; height: 18px; border: 1px solid #aebed2; border-radius: 50%; background: #ffffffd9; display: flex; align-items: center; justify-content: center; }
.selected .selection-dot { background: #2f74ff; color: #fff; border-color: #2f74ff; }
.version-label { position: absolute; bottom: 2px; right: 2px; background: #ffffffed; color: #65738b; font-size: 11px; padding: 2px 6px; border-radius: 4px; }
.model-card-body { min-width: 0; }
.model-card h3 { font-size: 14px; line-height: 20px; font-weight: 600; margin: 0 0 3px; white-space: nowrap; text-overflow: ellipsis; overflow: hidden; color: #1e2d42; }
.model-category { font-size: 11px; line-height: 16px; color: #8b98ac; margin: 0 0 2px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.model-description { font-size: 12px; color: #748297; line-height: 18px; margin: 0 0 4px; display: -webkit-box; -webkit-line-clamp: 1; -webkit-box-orient: vertical; overflow: hidden; }
.model-foot { position: relative; z-index: 2; display: flex; align-items: center; justify-content: space-between; gap: 6px; line-height: 20px; }
.model-availability { color: #5477a8; font-size: 11px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.model-availability.warning { color: #b86e14; }
.card-flow-dot { flex: none; font-size: 10px; line-height: 16px; padding: 0 5px; border-radius: 4px; background: #dceaff; color: #2463eb; font-weight: 500; }
.model-foot .description-toggle { flex: none; height: 20px; min-height: 0; padding: 0; font-size: 12px; margin-left: auto; }

.workspace-aside { display: flex; flex-direction: column; min-width: 0; min-height: 0; background: #fff; border: 1px solid #dfe8f6; border-radius: 14px; overflow: hidden; }
.aside-tabs { flex: none; display: grid; grid-template-columns: 1fr 1fr; padding: 5px; gap: 5px; background: #f2f6fc; border-bottom: 1px solid #e3ebf7; }
.aside-tab { border: 0; border-radius: 9px; background: transparent; padding: 7px 10px; font-size: 13px; font-weight: 500; color: #5d6f89; cursor: pointer; display: inline-flex; align-items: center; justify-content: center; gap: 6px; transition: background-color .15s, color .15s; }
.aside-tab.active { background: #fff; color: #1d4ed8; box-shadow: 0 1px 4px #1d4ed814; }
.aside-tab:disabled { opacity: 0.45; cursor: not-allowed; }
.tab-count { font-size: 11px; line-height: 18px; min-width: 18px; padding: 0 6px; border-radius: 999px; background: #e8effa; color: #475569; }
.aside-tab.active .tab-count { background: #eaf2ff; color: #2463eb; }
.tab-count.warn { background: #fff3dd; color: #b86e14; }
.tab-count.ok { background: #e8f8ef; color: #1f8f5f; }

.aside-panel { flex: 1; min-height: 0; display: flex; flex-direction: column; }
.aside-subbar { flex: none; display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 8px 12px; border-bottom: 1px solid #eef2f8; }
.subbar-text { font-size: 12px; color: #6e7f96; }
.aside-scroll { flex: 1; min-height: 0; overflow-y: auto; overscroll-behavior: contain; padding: 10px 12px; display: flex; flex-direction: column; gap: 9px; }
.aside-empty { margin: auto 8px; text-align: center; padding: 28px 14px; border-radius: 10px; border: 1px dashed #d7e3f4; background: #f9fbff; display: flex; flex-direction: column; align-items: center; gap: 6px; }
.aside-empty-icon { width: 38px; height: 38px; border-radius: 10px; background: #eaf2ff; color: #2f74ff; display: inline-flex; align-items: center; justify-content: center; font-size: 20px; }
.aside-empty strong { font-size: 13px; color: #24364e; }
.aside-empty span { font-size: 12px; color: #7c8aa0; line-height: 1.5; }

.staged-card { border: 1px solid #e3ebf6; border-radius: 10px; padding: 9px 11px; background: #fff; display: flex; flex-direction: column; gap: 7px; }
.staged-card.with-flow { border-color: #bfd6ff; background: #fbfdff; }
.staged-card.submitted { background: #f8fafd; }
.staged-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; min-width: 0; }
.staged-title { display: flex; align-items: center; gap: 6px; min-width: 0; flex: 1; }
.staged-title strong { font-size: 13px; font-weight: 600; color: #1e2d42; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.staged-ver { flex: none; font-size: 11px; color: #7d8ca3; background: #f1f5fa; padding: 1px 6px; border-radius: 4px; }
.remove-btn { flex: none; width: 22px; height: 22px; padding: 0; margin: 0; }

.layer-row { display: flex; align-items: center; gap: 7px; font-size: 12px; min-width: 0; }
.layer-tag { flex: none; font-size: 11px; line-height: 18px; padding: 0 6px; border-radius: 5px; font-weight: 500; }
.layer-tag.edge { background: #eef2f8; color: #475569; }
.layer-tag.cloud { background: #e6f0ff; color: #2463eb; }
.layer-tag.muted { background: #f2f4f8; color: #8492a6; }
.layer-text { color: #3c4f69; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.layer-text.muted { color: #8492a6; }
.cloud-row { padding-top: 6px; border-top: 1px dashed #e6edf7; }
.cloud-row.configured { display: block; padding: 7px 9px; border: 1px solid #d5e5ff; border-radius: 8px; background: #f3f8ff; }
.cloud-configured { display: flex; flex-direction: column; gap: 5px; min-width: 0; }
.cloud-top { display: flex; align-items: center; gap: 6px; flex-wrap: wrap; }
.cloud-hint { font-size: 11px; color: #677d9c; }
.cloud-actions { margin-left: auto; display: flex; align-items: center; gap: 4px; }
.cloud-actions .el-button { margin-left: 0; padding: 0 2px; height: 20px; }
.cloud-chain { font-size: 12px; font-weight: 500; color: #1d3a63; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.attach-btn { margin-left: auto; flex: none; border-radius: 7px; padding: 4px 9px; }
.attach-btn .el-icon { margin-right: 4px; }
.audio-row { padding-top: 5px; border-top: 1px dashed #edf2f8; }

.results-summary { flex: none; padding: 9px 12px; border-bottom: 1px solid #e7eef8; background: #f8fbff; display: flex; flex-direction: column; gap: 8px; }
.summary-metrics { display: flex; flex-wrap: wrap; gap: 6px; }
.metric { font-size: 11px; line-height: 20px; padding: 0 8px; border-radius: 999px; font-weight: 500; }
.metric.success { background: #eaf8f0; color: #1f8f5f; }
.metric.pending { background: #eaf2ff; color: #2463eb; }
.metric.failed { background: #fff0f0; color: #d13b3b; }
.metric.warn { background: #fff6e8; color: #b86e14; }
.metric.cloud-ok { background: #e8f5ff; color: #1565c0; }
.metric.cloud-wait { background: #eef2ff; color: #3b5ccc; }
.result-filters { display: flex; gap: 6px; }
.result-filters button { border: 1px solid #dce6f5; border-radius: 6px; background: #fff; color: #5b6e8a; font-size: 11px; padding: 3px 9px; cursor: pointer; }
.result-filters button.active { background: #2f74ff; border-color: #2f74ff; color: #fff; }
.empty-filter { text-align: center; font-size: 12px; color: #8a98ad; margin: 24px 0; }

.result-group { border: 1px solid #e3ebf6; border-radius: 10px; overflow: hidden; background: #fff; }
.result-group-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; padding: 7px 10px; background: #f5f8fd; border-bottom: 1px solid #e8eff8; }
.result-group-head strong { font-size: 12px; font-weight: 600; color: #1e2d42; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.group-count { flex: none; font-size: 11px; color: #6c7c93; }
.result-pair { padding: 8px 10px; display: flex; flex-direction: column; gap: 4px; }
.result-pair + .result-pair { border-top: 1px solid #edf2f8; }
.pair-device { display: flex; align-items: baseline; justify-content: space-between; gap: 8px; min-width: 0; }
.pair-device-name { font-size: 12px; font-weight: 500; color: #26364c; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.pair-device-id { font-size: 11px; font-family: ui-monospace, SFMono-Regular, Menlo, monospace; color: #8695ab; overflow-wrap: anywhere; text-align: right; }
.pair-status-line,.pair-review-line { display: flex; align-items: flex-start; gap: 6px; font-size: 12px; line-height: 1.45; }
.status-dot { width: 6px; height: 6px; border-radius: 50%; margin-top: 6px; flex: none; background: currentColor; }
.status-scope { flex: none; font-size: 11px; font-weight: 600; opacity: 0.88; }
.status-msg { min-width: 0; overflow-wrap: anywhere; }
.pair-status-line.success,.pair-review-line.success { color: #1f8f5f; }
.pair-status-line.pending,.pair-review-line.pending { color: #2463eb; }
.pair-status-line.failed { color: #d13b3b; }
.pair-status-line.uncertain,.pair-review-line.warning { color: #b86e14; }
.pair-review-line.muted { color: #8695ab; }
.pair-flow-chain { margin-left: 12px; font-size: 11px; color: #546b8c; background: #f3f7fe; padding: 2px 7px; border-radius: 5px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.results-actions { flex: none; display: flex; flex-wrap: wrap; gap: 8px; padding: 9px 12px; border-top: 1px solid #e6edf7; background: #f9fbff; }
.results-actions .el-button { margin-left: 0; }

.picker-footer { display: flex; flex-direction: column; align-items: center; gap: 8px; padding-top: 10px; }
.drawer-footer { display: flex; flex-direction: column; align-items: center; gap: 6px; width: 100%; text-align: center; }
.drawer-footer-actions { display: flex; justify-content: center; gap: 10px; }
.drawer-footer .el-button + .el-button { margin-left: 0; }
.footer-status { min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: #6e7f96; font-size: 12px; line-height: 20px; }
.drawer-footer .el-button { min-width: 104px; height: 34px; border-radius: 7px; }
.drawer-footer .el-button:not(.el-button--primary) { background: #eaf0f8; border-color: #d9e3f1; color: #55749c; }
.drawer-footer .el-button:not(.el-button--primary):hover:not(:disabled) { background: #dfeafa; border-color: #bfd1ea; color: #3266a8; }
.catalog-error { margin-bottom: 16px; display: flex; flex-direction: column; gap: 12px; align-items: flex-start; }
.catalog-pagination { flex: none; max-width: 100%; }
.model-detail-head { display: grid; grid-template-columns: 132px minmax(0, 1fr); gap: 16px; align-items: center; }
.model-detail-cover { width: 132px; height: 88px; border-radius: 8px; overflow: hidden; }
.model-detail-summary { display: grid; gap: 8px; justify-items: start; min-width: 0; }
.model-detail-meta { display: grid; gap: 6px; margin: 0; font-size: 13px; line-height: 20px; }
.model-detail-meta > div { display: grid; grid-template-columns: 72px minmax(0, 1fr); gap: 8px; }
.model-detail-meta dt { color: #9098a5; }
.model-detail-meta dd { margin: 0; color: #303846; overflow-wrap: anywhere; }
.model-detail-caption { margin: 18px 0 6px; font-size: 13px; font-weight: 500; color: #9098a5; }
.model-detail-description { white-space: pre-wrap; overflow-wrap: anywhere; color: #556479; font-size: 14px; line-height: 1.9; max-height: 50vh; overflow-y: auto; margin: 0; }
.el-pagination { justify-content: center; }

@media (min-width: 1480px) {
  .picker-columns { grid-template-columns: minmax(0, 1fr) 444px; }
}
@media (min-width: 761px) {
  .picker-footer { flex-direction: row; justify-content: space-between; }
  .drawer-footer { width: auto; flex-direction: row; margin-inline-start: auto; gap: 14px; }
}
@media (max-width: 1200px) {
  .picker-columns { grid-template-columns: minmax(0, 1fr) 368px; }
}
@media (max-width: 1040px) {
  .picker-header { flex-wrap: wrap; gap: 8px; }
  .picker-toolbar { flex-basis: 100%; justify-content: flex-start; }
  .picker-toolbar .el-input { max-width: none; }
  .picker-columns { display: flex; flex-direction: column; overflow-y: auto; }
  .model-catalog { flex: none; }
  .catalog-content { overflow: visible; padding-bottom: 6px; }
  .workspace-aside { flex: none; max-height: 360px; }
}
@media (max-width: 760px) {
  .target-device { display: none; }
  .picker-toolbar .el-input { max-width: 100%; width: 100%; }
  .category-tabs { gap: 4px; }
  .workspace-aside { max-height: 320px; }
}
@media (max-width: 540px) {
  .model-grid { grid-template-columns: minmax(0, 1fr); }
  .category-tabs { flex-wrap: nowrap; overflow-x: auto; overflow-y: hidden; flex-shrink: 0; padding-bottom: 6px; }
  .category-tabs button { flex: none; }
  .catalog-pagination :deep(.el-pagination) { flex-wrap: wrap; gap: 6px; }
  .catalog-pagination :deep(.el-pagination__total) { flex-basis: 100%; margin: 0; text-align: center; }
  .drawer-footer .el-button { min-width: 92px; }
}
</style>

<style>
.device-model-drawer.el-drawer { top: 16px; right: 16px; left: auto; bottom: 16px; max-width: calc(100vw - 32px) !important; box-sizing: border-box; height: calc(100% - 32px); padding: 0; background: #f6f8fc; border: 1px solid #ffffff; border-radius: 18px; box-shadow: 0 24px 80px #182d4f26; overflow: hidden; }
.device-model-drawer .el-drawer__header { flex: none; min-height: auto; margin-bottom: 0; padding: 12px 28px 6px; color: #26364c; }
.device-model-drawer .el-drawer__title { font-size: 18px; line-height: 26px; font-weight: 600; letter-spacing: .2px; }
.device-model-drawer .el-drawer__close-btn { width: 28px; height: 28px; border-radius: 8px; color: #8390a3; }
.device-model-drawer .el-drawer__close-btn:hover { background: #eaf0f8; color: #2f74ff; }
.device-model-drawer .el-drawer__body { padding: 0 28px 14px; min-height: 0; overflow: hidden; }
.device-model-drawer--hub .el-drawer__body { padding-bottom: 16px; }
.device-model-drawer .el-drawer__footer { flex: none; padding: 0 28px 14px; border: 0; background: #f6f8fc; }
.device-model-drawer .el-pagination.is-background .btn-prev, .device-model-drawer .el-pagination.is-background .btn-next, .device-model-drawer .el-pagination.is-background .el-pager li { background: #eaf0f8; color: #607b9f; border: 1px solid #d9e3f1; border-radius: 6px; }
.device-model-drawer .el-pagination.is-background .el-pager li.is-active { background: #2f74ff; border-color: #2f74ff; color: #fff; }
.device-model-drawer .el-pagination.is-background button:disabled { color: #b4c1d3; border-color: #e5ebf4; background: #f0f4fa; }
.device-model-drawer .el-pagination__total { color: #7b8ba2; }
.model-description-dialog { border-radius: 14px; padding: 24px; }
.model-description-dialog .el-dialog__title { color: #26364c; font-weight: 600; }
@media (max-width: 760px) { .device-model-drawer.el-drawer { top: 8px; right: 8px; bottom: 8px; height: calc(100% - 16px); width: calc(100vw - 16px) !important; border-radius: 14px; } .device-model-drawer .el-drawer__header { padding: 12px 18px 6px; } .device-model-drawer .el-drawer__body { padding: 0 18px 12px; } .device-model-drawer .el-drawer__footer { padding: 0 18px 12px; } }
</style>
