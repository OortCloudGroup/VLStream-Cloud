<template>
  <section class="synthetic-review">
    <header class="review-header">
      <div class="header-left">
        <h3 v-if="!standalone" class="section-title">{{ $tp('合成样本审核') }}</h3>
        <div class="state-tabs" role="tablist">
          <button
            v-for="tab in stateTabs"
            :key="tab.value"
            type="button"
            role="tab"
            class="state-tab"
            :class="{ 'is-active': activeState === tab.value }"
            :aria-selected="activeState === tab.value"
            :disabled="submitting"
            @click="handleStateChange(tab.value)"
          >
            {{ tab.label }}
            <span v-if="activeState === tab.value" class="tab-count">{{ total }}</span>
          </button>
        </div>
      </div>
      <div class="header-actions">
        <el-button size="small" :icon="Refresh" :disabled="loading || submitting" @click="loadList({ keepSelected: true, retryImage: true })">
          {{ $tp('刷新') }}
        </el-button>
        <el-button type="primary" size="small" :icon="Upload" @click="emit('upload')">
          {{ $tp('上传合成图') }}
        </el-button>
      </div>
    </header>

    <div v-if="!loading && records.length === 0" class="empty-shell">
      <el-empty :image-size="76" :description="emptyText">
        <el-button v-if="!standalone && activeState === 'pending'" type="primary" size="small" :icon="Upload" @click="emit('upload')">
          {{ $tp('上传合成图') }}
        </el-button>
      </el-empty>
    </div>

    <div v-else class="review-body">
      <aside class="list-pane" v-loading="loading">
        <div class="pane-head">
          <span class="pane-title">{{ $tp('样本缩略图') }}</span>
          <span class="pane-meta">{{ $tp('共 {value0} 张', { value0: total }) }}</span>
        </div>
        <div class="thumb-grid" :class="{ 'is-locked': submitting }">
          <button
            v-for="(item, idx) in records"
            :key="idOf(item)"
            type="button"
            class="thumb-card"
            :class="{ 'is-active': idOf(item) === selectedId }"
            :disabled="submitting"
            @click="selectRow(item)"
          >
            <div class="thumb-box">
              <img
                v-if="item.previewUrl && !thumbErrors[idOf(item)]"
                :src="item.previewUrl"
                :alt="item.imageName || ''"
                class="thumb-img"
                loading="lazy"
                @error="thumbErrors[idOf(item)] = true"
              />
              <div v-else class="thumb-fallback">
                <el-icon :size="20"><Picture /></el-icon>
              </div>
              <span class="thumb-index">{{ (page - 1) * PAGE_SIZE + idx + 1 }}</span>
            </div>
            <div class="thumb-caption">
              <span class="thumb-name" :title="item.imageName || ''">{{ item.imageName || '-' }}</span>
              <span v-if="item.width && item.height" class="thumb-dim">{{ item.width }}×{{ item.height }}</span>
            </div>
          </button>
        </div>
        <div v-if="total > PAGE_SIZE" class="list-pager">
          <el-pagination
            background
            layout="prev, pager, next"
            :pager-count="5"
            :page-size="PAGE_SIZE"
            :current-page="page"
            :total="total"
            :disabled="loading || submitting"
            @current-change="handlePageChange"
          />
        </div>
      </aside>

      <main v-if="currentRow" class="detail-pane">
        <div class="preview-bar">
          <div class="file-meta">
            <span class="file-name" :title="currentRow.imageName || ''">{{ currentRow.imageName || '-' }}</span>
            <span v-if="currentRow.width && currentRow.height" class="meta-chip">{{ currentRow.width }} × {{ currentRow.height }}</span>
            <span v-if="currentRow.createdAt" class="meta-chip">{{ currentRow.createdAt }}</span>
          </div>
          <div class="preview-tools">
            <span class="nav-count">{{ currentIndex + 1 }} / {{ records.length }}</span>
            <el-button-group size="small">
              <el-button :icon="ArrowLeft" :disabled="submitting || currentIndex <= 0" @click="stepSelection(-1)" />
              <el-button :icon="ArrowRight" :disabled="submitting || currentIndex >= records.length - 1" @click="stepSelection(1)" />
            </el-button-group>
            <el-button size="small" :icon="Refresh" :disabled="loading || submitting" @click="refreshPreview">
              {{ $tp('刷新预览') }}
            </el-button>
            <el-button size="small" :icon="ZoomIn" :disabled="imgStatus !== 'loaded'" @click="openPreview">
              {{ $tp('放大') }}
            </el-button>
          </div>
        </div>

        <div ref="stageRef" class="preview-stage" v-loading="imgStatus === 'loading'">
          <el-image
            v-if="currentRow.previewUrl && imgStatus !== 'error'"
            ref="previewImageRef"
            :key="`${selectedId}-${previewRetry}`"
            class="stage-image"
            :src="currentRow.previewUrl"
            fit="contain"
            :preview-src-list="imgStatus === 'loaded' ? [currentRow.previewUrl] : []"
            preview-teleported
            @load="onImageLoad(selectedId, previewRetry)"
            @error="onImageError(selectedId, previewRetry)"
          >
            <template #placeholder><span /></template>
          </el-image>
          <div v-if="imgStatus === 'error'" class="stage-error">
            <el-icon :size="28" class="error-icon"><WarningFilled /></el-icon>
            <p class="error-title">{{ $tp('图片预览加载失败，无法通过入库') }}</p>
            <p class="error-desc">{{ $tp('请刷新预览重新获取图片，确认画面正常后再通过') }}</p>
            <el-button size="small" type="primary" plain :icon="Refresh" :disabled="loading || submitting" @click="refreshPreview">
              {{ $tp('刷新图片') }}
            </el-button>
          </div>
          <span v-else-if="imgStatus === 'loaded'" class="stage-tip">{{ $tp('点击图片可放大查看') }}</span>
        </div>

        <section v-if="!isReviewed" class="review-form">
          <div v-if="imgStatus === 'error'" class="inline-alert">
            <el-icon><WarningFilled /></el-icon>
            <span>{{ $tp('当前图片预览失败，通过入库已禁用，请先点击上方「刷新预览」') }}</span>
          </div>
          <div class="judge-grid">
            <div class="judge-field">
              <span class="field-label"><em class="req">*</em>{{ $tp('真实性') }}</span>
              <div class="choice-group" role="radiogroup">
                <button
                  type="button"
                  class="choice-btn"
                  :class="{ 'is-yes': form.realistic === true }"
                  :aria-pressed="form.realistic === true"
                  :disabled="submitting"
                  @click="form.realistic = true"
                >
                  {{ $tp('是') }}
                </button>
                <button
                  type="button"
                  class="choice-btn"
                  :class="{ 'is-no': form.realistic === false }"
                  :aria-pressed="form.realistic === false"
                  :disabled="submitting"
                  @click="form.realistic = false"
                >
                  {{ $tp('否') }}
                </button>
              </div>
            </div>
            <div class="judge-field">
              <span class="field-label"><em class="req">*</em>{{ $tp('与数据集相关性') }}</span>
              <div class="choice-group" role="radiogroup">
                <button
                  type="button"
                  class="choice-btn"
                  :class="{ 'is-yes': form.relevant === true }"
                  :aria-pressed="form.relevant === true"
                  :disabled="submitting"
                  @click="form.relevant = true"
                >
                  {{ $tp('是') }}
                </button>
                <button
                  type="button"
                  class="choice-btn"
                  :class="{ 'is-no': form.relevant === false }"
                  :aria-pressed="form.relevant === false"
                  :disabled="submitting"
                  @click="form.relevant = false"
                >
                  {{ $tp('否') }}
                </button>
              </div>
            </div>
          </div>
          <div class="note-field">
            <div class="note-head">
              <span class="field-label">
                <em v-if="hasNegative" class="req">*</em>{{ hasNegative ? $tp('驳回理由') : $tp('审核备注') }}
              </span>
              <span class="note-sub">{{ hasNegative ? $tp('必填，至少一项为「否」时需说明原因') : $tp('选填，最多300字') }}</span>
            </div>
            <el-input
              v-model="form.note"
              type="textarea"
              :rows="2"
              :maxlength="300"
              show-word-limit
              resize="none"
              :disabled="submitting"
              :placeholder="hasNegative ? $tp('请填写驳回理由（必填，最多300字）') : $tp('可补充审核备注（选填，最多300字）')"
            />
          </div>
          <div class="form-footer">
            <span class="action-hint" :class="`is-${actionHint.type}`">{{ actionHint.text }}</span>
            <div class="action-btns">
              <el-button
                type="danger"
                plain
                :disabled="!canReject"
                :loading="submitting && submitType === 'reject'"
                @click="handleSubmit('reject')"
              >
                {{ $tp('驳回') }}
              </el-button>
              <el-button
                type="primary"
                :disabled="!canApprove"
                :loading="submitting && submitType === 'approve'"
                @click="handleSubmit('approve')"
              >
                {{ $tp('通过入库') }}
              </el-button>
            </div>
          </div>
        </section>

        <section v-else class="readonly-panel">
          <div class="readonly-head">
            <span class="field-label">{{ $tp('审核结论') }}</span>
            <el-tag :type="isApprovedRow ? 'success' : 'danger'" size="small" effect="light">
              {{ isApprovedRow ? $tp('已通过入库') : $tp('已驳回') }}
            </el-tag>
          </div>
          <div class="readonly-grid">
            <div class="kv-item">
              <span class="kv-label">{{ $tp('真实性') }}</span>
              <span class="kv-val" :class="boolClass(currentRow.realistic)">{{ formatBool(currentRow.realistic) }}</span>
            </div>
            <div class="kv-item">
              <span class="kv-label">{{ $tp('与数据集相关性') }}</span>
              <span class="kv-val" :class="boolClass(currentRow.relevant)">{{ formatBool(currentRow.relevant) }}</span>
            </div>
            <div class="kv-item">
              <span class="kv-label">{{ $tp('审核人') }}</span>
              <span class="kv-val">{{ currentRow.reviewedBy || '-' }}</span>
            </div>
            <div class="kv-item">
              <span class="kv-label">{{ $tp('审核时间') }}</span>
              <span class="kv-val">{{ currentRow.reviewedAt || '-' }}</span>
            </div>
          </div>
          <div class="readonly-note">
            <span class="kv-label">{{ isApprovedRow ? $tp('审核备注') : $tp('驳回理由') }}</span>
            <p class="note-text">{{ currentRow.note || $tp('无') }}</p>
          </div>
        </section>
      </main>
    </div>
  </section>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { ArrowLeft, ArrowRight, Picture, Refresh, Upload, WarningFilled, ZoomIn } from '@element-plus/icons-vue'
import { translatePhrase as uiText } from '@/i18n'
import * as api from '@/api/sampleIteration'

const props = defineProps({
  standalone: Boolean,
  datasetId: { type: String, required: true }
})
const emit = defineEmits(['changed', 'upload'])

const PAGE_SIZE = 12
const activeState = ref('pending')
const page = ref(1)
const total = ref(0)
const records = ref([])
const selectedId = ref('')
const loading = ref(false)
const submitting = ref(false)
const submitType = ref('')
const imgStatus = ref('idle')
const previewRetry = ref(0)
const thumbErrors = ref({})
const previewImageRef = ref(null)
const stageRef = ref(null)
const form = reactive({ realistic: null, relevant: null, note: '' })
let listSeq = 0

const idOf = (row) => (row?.id == null ? '' : String(row.id))
const stateTabs = computed(() => [
  { value: 'pending', label: uiText('待审核') },
  { value: 'approved', label: uiText('已通过') },
  { value: 'rejected', label: uiText('已驳回') }
])
const currentIndex = computed(() => records.value.findIndex((item) => idOf(item) === selectedId.value))
const currentRow = computed(() => (currentIndex.value >= 0 ? records.value[currentIndex.value] : null))
const isReviewed = computed(() => activeState.value !== 'pending' || Boolean(currentRow.value?.reviewedAt))
const isApprovedRow = computed(
  () => activeState.value === 'approved' || (currentRow.value?.realistic === true && currentRow.value?.relevant === true)
)
const bothJudged = computed(() => form.realistic !== null && form.relevant !== null)
const allPositive = computed(() => form.realistic === true && form.relevant === true)
const hasNegative = computed(() => form.realistic === false || form.relevant === false)
const trimmedNote = computed(() => form.note.trim())
const canApprove = computed(
  () => !submitting.value && !loading.value && Boolean(currentRow.value) && !isReviewed.value && allPositive.value && imgStatus.value === 'loaded'
)
const canReject = computed(
  () => !submitting.value && !loading.value && Boolean(currentRow.value) && !isReviewed.value && bothJudged.value && hasNegative.value && trimmedNote.value.length > 0 && trimmedNote.value.length <= 300
)
const emptyText = computed(() => {
  if (activeState.value === 'approved') return uiText('暂无已通过的合成样本')
  if (activeState.value === 'rejected') return uiText('暂无已驳回的合成样本')
  return uiText('暂无待审核的合成样本')
})
const actionHint = computed(() => {
  if (imgStatus.value === 'error' && allPositive.value) return { type: 'warning', text: uiText('预览失败，请先刷新图片后再通过入库') }
  if (!bothJudged.value) return { type: 'info', text: uiText('请分别判断真实性与相关性后再提交') }
  if (allPositive.value) return { type: imgStatus.value === 'loaded' ? 'success' : 'info', text: imgStatus.value === 'loaded' ? uiText('两项均为「是」，可通过并入库') : uiText('等待预览加载完成后可通过入库') }
  if (!trimmedNote.value) return { type: 'warning', text: uiText('存在「否」项，请填写驳回理由后驳回') }
  return { type: 'info', text: uiText('确认驳回理由无误后可提交驳回') }
})

function resetForm() {
  form.realistic = null
  form.relevant = null
  form.note = ''
}
function formatBool(val) {
  return val === true ? uiText('是') : val === false ? uiText('否') : '-'
}
function boolClass(val) {
  return val === true ? 'is-yes' : val === false ? 'is-no' : ''
}

async function loadList(options = {}) {
  const { keepSelected = false, preferredId = '', fallbackIndex = -1, retryImage = false, resetAfter = false, force = false } = options
  if (!props.datasetId || (submitting.value && !force)) return
  const seq = ++listSeq
  const dsId = props.datasetId
  loading.value = true
  try {
    const res = await api.syntheticList(dsId, { state: activeState.value, page: page.value, size: PAGE_SIZE })
    if (seq !== listSeq || dsId !== props.datasetId) return
    const list = Array.isArray(res?.records) ? res.records : []
    total.value = Number(res?.total) || 0
    if (list.length === 0 && page.value > 1) {
      page.value -= 1
      return loadList({ fallbackIndex: 0, resetAfter: true, force })
    }
    records.value = list
    thumbErrors.value = {}
    const prevId = selectedId.value
    let nextId = ''
    if (keepSelected && prevId && list.some((item) => idOf(item) === prevId)) nextId = prevId
    else if (preferredId && list.some((item) => idOf(item) === preferredId)) nextId = preferredId
    else if (fallbackIndex >= 0 && list.length > 0) nextId = idOf(list[Math.min(fallbackIndex, list.length - 1)])
    else if (list.length > 0) nextId = idOf(list[0])
    selectedId.value = nextId
    if (resetAfter || nextId !== prevId) resetForm()
    if (retryImage) previewRetry.value += 1
  } catch (err) {
    if (seq === listSeq) ElMessage.error(err?.message || uiText('加载合成样本失败，请稍后重试'))
  } finally {
    if (seq === listSeq) loading.value = false
  }
}

function selectRow(row) {
  const nextId = idOf(row)
  if (submitting.value || !nextId || nextId === selectedId.value) return
  selectedId.value = nextId
  resetForm()
}
function stepSelection(delta) {
  const target = records.value[currentIndex.value + delta]
  if (target) selectRow(target)
}
function handleStateChange(nextState) {
  if (submitting.value || nextState === activeState.value) return
  activeState.value = nextState
  page.value = 1
  total.value = 0
  records.value = []
  selectedId.value = ''
  resetForm()
  loadList()
}
function handlePageChange(nextPage) {
  if (submitting.value || nextPage === page.value) return
  page.value = nextPage
  resetForm()
  loadList()
}
function refreshPreview() {
  if (loading.value || submitting.value) return
  loadList({ keepSelected: true, retryImage: true })
}
function onImageLoad(id, retry) {
  if (id === selectedId.value && retry === previewRetry.value) imgStatus.value = 'loaded'
}
function onImageError(id, retry) {
  if (id === selectedId.value && retry === previewRetry.value) imgStatus.value = 'error'
}
function openPreview() {
  if (imgStatus.value !== 'loaded') return
  if (typeof previewImageRef.value?.showPreview === 'function') previewImageRef.value.showPreview()
  else stageRef.value?.querySelector('.el-image__inner')?.click()
}

async function handleSubmit(action) {
  if (submitting.value || loading.value || !currentRow.value || isReviewed.value) return
  const targetRow = currentRow.value
  const targetId = idOf(targetRow)
  const dsId = props.datasetId
  if (!bothJudged.value) return ElMessage.warning(uiText('请先完成真实性与相关性判断'))
  if (action === 'approve' && (!allPositive.value || imgStatus.value !== 'loaded')) {
    return ElMessage.warning(uiText('图片预览未加载成功，请刷新后再通过入库'))
  }
  if (action === 'reject' && (!hasNegative.value || !trimmedNote.value)) {
    return ElMessage.warning(uiText('请填写驳回理由'))
  }
  if (trimmedNote.value.length > 300) return ElMessage.warning(uiText('备注不能超过300字'))
  const payload = { realistic: form.realistic, relevant: form.relevant, note: trimmedNote.value }
  const prevIndex = currentIndex.value
  const nextPreferredId = idOf(records.value[prevIndex + 1])
  submitting.value = true
  submitType.value = action
  try {
    await api.reviewSynthetic(dsId, targetId, payload)
    ElMessage.success(action === 'approve' ? uiText('已入库，完成标注后可用于训练') : uiText('已驳回该合成样本'))
    if (action === 'approve') emit('changed')
    if (props.datasetId === dsId) {
      await loadList({ preferredId: nextPreferredId, fallbackIndex: prevIndex, resetAfter: true, force: true })
    }
  } catch (err) {
    ElMessage.error(err?.message || uiText('提交审核失败，请稍后重试'))
  } finally {
    submitting.value = false
    submitType.value = ''
  }
}

watch(() => [selectedId.value, currentRow.value?.previewUrl || '', previewRetry.value], ([id, url]) => {
  imgStatus.value = !id ? 'idle' : url ? 'loading' : 'error'
}, { immediate: true })

watch(() => props.datasetId, (id) => {
  page.value = 1
  total.value = 0
  records.value = []
  selectedId.value = ''
  resetForm()
  if (id) loadList()
}, { immediate: true })

defineExpose({ refresh: () => loadList({ keepSelected: true }) })
</script>

<style scoped>
.synthetic-review { width: 100%; min-width: 0; font-size: 13px; color: #303133; display: flex; flex-direction: column; gap: 12px; }
.review-header { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; padding-bottom: 12px; border-bottom: 1px solid #ebeef5; }
.header-left, .header-actions, .preview-tools, .action-btns { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; }
.section-title { margin: 0; font-size: 16px; font-weight: 600; color: #1f2329; line-height: 22px; }
.state-tabs { display: inline-flex; background: #f5f7fa; border: 1px solid #e4e7ed; border-radius: 6px; padding: 2px; gap: 2px; }
.state-tab { border: 0; background: transparent; color: #606266; font-size: 13px; line-height: 24px; padding: 2px 10px; border-radius: 4px; cursor: pointer; display: inline-flex; align-items: center; gap: 6px; transition: all 0.15s; }
.state-tab:hover:not(:disabled) { color: #409eff; }
.state-tab.is-active { background: #fff; color: #409eff; font-weight: 500; box-shadow: 0 1px 2px rgba(0, 0, 0, 0.06); }
.state-tab:disabled { opacity: 0.6; cursor: not-allowed; }
.tab-count { font-size: 12px; line-height: 16px; padding: 0 5px; border-radius: 8px; background: #ecf5ff; color: #409eff; }
.empty-shell { background: #fff; border: 1px solid #ebeef5; border-radius: 6px; padding: 36px 16px; }
.review-body { display: grid; grid-template-columns: 310px minmax(0, 1fr); gap: 16px; align-items: start; }
.list-pane, .detail-pane { background: #fff; border: 1px solid #e4e7ed; border-radius: 6px; min-width: 0; }
.pane-head, .preview-bar { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 10px 14px; border-bottom: 1px solid #ebeef5; }
.pane-title { font-weight: 600; color: #1f2329; }
.pane-meta, .nav-count, .note-sub { font-size: 12px; color: #909399; }
.thumb-grid { padding: 12px; display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px; }
.thumb-grid.is-locked { opacity: 0.72; }
.thumb-card { border: 1px solid #e4e7ed; background: #fff; border-radius: 6px; padding: 6px; text-align: left; cursor: pointer; display: flex; flex-direction: column; gap: 6px; min-width: 0; transition: border-color 0.15s, box-shadow 0.15s; }
.thumb-card:hover:not(:disabled) { border-color: #a0cfff; }
.thumb-card.is-active { border-color: #409eff; background: #f4f9ff; box-shadow: 0 0 0 2px rgba(64, 158, 255, 0.14); }
.thumb-card:disabled { cursor: not-allowed; }
.thumb-box { position: relative; width: 100%; aspect-ratio: 4 / 3; background: #f5f7fa; border-radius: 4px; overflow: hidden; display: flex; align-items: center; justify-content: center; }
.thumb-img { width: 100%; height: 100%; object-fit: contain; display: block; }
.thumb-fallback { color: #c0c4cc; display: flex; align-items: center; justify-content: center; }
.thumb-index { position: absolute; top: 4px; left: 4px; font-size: 11px; line-height: 16px; padding: 0 5px; border-radius: 3px; background: rgba(31, 35, 41, 0.56); color: #fff; }
.thumb-caption { display: flex; flex-direction: column; gap: 2px; min-width: 0; }
.thumb-name { font-size: 12px; color: #303133; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.thumb-dim { font-size: 11px; color: #909399; }
.list-pager { padding: 8px 12px 12px; border-top: 1px solid #f0f2f5; display: flex; justify-content: center; }
.file-meta { display: flex; align-items: center; gap: 8px; min-width: 0; flex-wrap: wrap; }
.preview-tools { flex-shrink: 0; max-width: 100%; }
.file-name { font-weight: 600; color: #1f2329; max-width: 260px; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }
.meta-chip { font-size: 12px; color: #606266; background: #f5f7fa; border-radius: 4px; padding: 2px 7px; }
.preview-stage { position: relative; height: clamp(236px, 40vh, 440px); box-sizing: border-box; background: #f6f8fa; border-bottom: 1px solid #ebeef5; display: flex; align-items: center; justify-content: center; padding: 12px; overflow: hidden; }
.stage-image { width: 100%; height: 100%; cursor: zoom-in; }
.stage-image :deep(.el-image__inner) { width: 100%; height: 100%; object-fit: contain; }
.stage-tip { position: absolute; right: 12px; bottom: 10px; font-size: 12px; color: #606266; background: rgba(255, 255, 255, 0.88); border: 1px solid #e4e7ed; border-radius: 4px; padding: 2px 8px; pointer-events: none; }
.stage-error { text-align: center; max-width: 340px; display: flex; flex-direction: column; align-items: center; gap: 8px; }
.error-icon { color: #e6a23c; }
.error-title { margin: 0; font-weight: 600; color: #303133; }
.error-desc { margin: 0 0 4px; font-size: 12px; color: #909399; }
.review-form, .readonly-panel { padding: 14px 16px 16px; display: flex; flex-direction: column; gap: 14px; }
.inline-alert { display: flex; align-items: center; gap: 8px; padding: 8px 12px; border-radius: 4px; background: #fdf6ec; border: 1px solid #faecd8; color: #b88230; font-size: 12px; }
.judge-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 12px 16px; }
.judge-field { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 10px 12px; border: 1px solid #ebeef5; border-radius: 6px; background: #fafbfc; }
.field-label { font-weight: 500; color: #303133; white-space: nowrap; }
.req { color: #f56c6c; font-style: normal; margin-right: 3px; }
.choice-group { display: inline-flex; gap: 6px; }
.choice-btn { min-width: 54px; height: 28px; padding: 0 12px; border-radius: 4px; border: 1px solid #dcdfe6; background: #fff; color: #606266; font-size: 13px; cursor: pointer; transition: all 0.15s; }
.choice-btn:hover:not(:disabled) { border-color: #409eff; color: #409eff; }
.choice-btn.is-yes { border-color: #67c23a; background: #f0f9eb; color: #529b2e; font-weight: 600; }
.choice-btn.is-no { border-color: #f56c6c; background: #fef0f0; color: #c45656; font-weight: 600; }
.choice-btn:disabled { opacity: 0.6; cursor: not-allowed; }
.note-field { display: flex; flex-direction: column; gap: 6px; }
.note-head, .readonly-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
.form-footer { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; padding-top: 2px; }
.action-hint { font-size: 12px; color: #909399; }
.action-hint.is-warning { color: #e6a23c; }
.action-hint.is-success { color: #67c23a; }
.readonly-grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 10px 16px; padding: 12px; border-radius: 6px; background: #fafbfc; border: 1px solid #ebeef5; }
.kv-item { display: flex; align-items: center; justify-content: space-between; gap: 10px; }
.kv-label { font-size: 12px; color: #909399; flex-shrink: 0; }
.kv-val { color: #303133; font-weight: 500; text-align: right; word-break: break-all; }
.kv-val.is-yes { color: #529b2e; }
.kv-val.is-no { color: #c45656; }
.readonly-note { display: flex; flex-direction: column; gap: 6px; }
.note-text { margin: 0; padding: 10px 12px; border-radius: 6px; background: #fafbfc; border: 1px solid #ebeef5; color: #303133; line-height: 1.6; white-space: pre-wrap; word-break: break-word; }
@media (max-width: 960px) {
  .review-body { grid-template-columns: 1fr; }
  .thumb-grid { grid-template-columns: repeat(auto-fill, minmax(116px, 1fr)); max-height: 230px; overflow-y: auto; }
}
@media (max-width: 640px) {
  .judge-grid, .readonly-grid { grid-template-columns: 1fr; }
  .preview-bar { flex-direction: column; align-items: flex-start; }
  .file-name { max-width: 100%; }
  .form-footer { flex-direction: column; align-items: stretch; }
  .action-btns { justify-content: flex-end; }
}
</style>
