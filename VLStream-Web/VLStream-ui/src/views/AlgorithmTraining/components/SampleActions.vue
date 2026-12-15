<template>
  <div v-show="focus !== 'synthetic'" class="sample-actions">
    <el-tooltip v-if="!focus || focus === 'augment'" :disabled="!augmentBtnReason" :content="augmentBtnReason" placement="top">
      <span class="action-trigger">
        <el-button type="primary" size="small" :icon="MagicStick" :disabled="Boolean(augmentBtnReason)" @click="openDialog('augment')">
          {{ $tp('常规增强') }}
        </el-button>
      </span>
    </el-tooltip>

    <el-tooltip v-if="!focus || focus === 'return'" :disabled="!baseDisabledReason" :content="baseDisabledReason" placement="top">
      <span class="action-trigger">
        <el-button :type="focus ? 'primary' : 'default'" size="small" :icon="RefreshLeft" :disabled="Boolean(baseDisabledReason)" @click="openDialog('return')">
          {{ $tp('样本回流') }}
        </el-button>
      </span>
    </el-tooltip>

    <el-tooltip v-if="!focus" :disabled="!baseDisabledReason" :content="baseDisabledReason" placement="top">
      <span class="action-trigger">
        <el-button size="small" :icon="Upload" :disabled="Boolean(baseDisabledReason)" @click="openDialog('synthetic')">
          {{ $tp('上传合成图') }}
        </el-button>
      </span>
    </el-tooltip>

    <el-dialog
      v-model="dialogVisible"
      :width="activeMode === 'augment' ? 'min(700px, 94vw)' : 'min(560px, 94vw)'"
      :close-on-click-modal="!submitting"
      :close-on-press-escape="!submitting"
      :show-close="!submitting"
      :before-close="handleBeforeClose"
      class="sample-action-dialog"
      append-to-body
    >
      <template #header>
        <div class="dlg-head">
          <span class="dlg-title">{{ dialogTitle }}</span>
          <span v-if="activeMode === 'augment'" class="dlg-sub">
            {{ $tp('每张图片按所选方式各生成 1 张，单次上限 {value0} 张', { value0: MAX_AUGMENT }) }}
          </span>
        </div>
      </template>

      <div v-if="activeMode === 'augment'" class="form-body">
        <div class="origin-bar">
          <div class="origin-main">
            <div class="origin-thumb">
              <img v-if="previewSample?.previewUrl" :src="previewSample.previewUrl" :alt="previewSample.imageName" class="thumb-img" />
              <el-icon v-else class="thumb-fallback"><Picture /></el-icon>
              <span class="origin-badge">{{ $tp('原图') }}</span>
            </div>
            <div class="origin-meta">
              <div class="origin-name" :title="previewSample?.imageName || ''">
                {{ previewSample?.imageName || $tp('首张可用图片') }}
              </div>
              <div class="meta-line">
                <span>{{ $tp('已选可用图片 {value0} 张', { value0: augmentEligible.length }) }}</span>
                <span v-if="skippedAugmentCount > 0" class="warn-text">
                  {{ $tp('已自动忽略 {value0} 项不符合条件的样本', { value0: skippedAugmentCount }) }}
                </span>
              </div>
            </div>
          </div>
          <div class="total-box" :class="{ 'is-over': augmentTotal > MAX_AUGMENT }">
            <div class="total-label">{{ $tp('预计生成') }}</div>
            <div class="total-val">{{ augmentTotal }}<span class="total-cap"> / {{ MAX_AUGMENT }}</span></div>
            <div class="total-formula">{{ augmentEligible.length }} × {{ selectedOps.length }}</div>
          </div>
        </div>

        <div class="inline-notice">
          <el-icon><InfoFilled /></el-icon>
          <span>{{ $tp('增强图和对应原图只用于训练，请为验证集保留独立原图。裁剪后没有目标的图片会跳过。') }}</span>
        </div>
        <div class="section-bar">
          <span class="section-label">{{ $tp('增强方式（点击多选，实时预览首图效果）') }}</span>
          <el-button link type="primary" size="small" :disabled="submitting" @click="toggleAllOps">
            {{ selectedOps.length === AUGMENT_ORDER.length ? $tp('清空') : $tp('全选') }}
          </el-button>
        </div>

        <div class="op-grid">
          <button
            v-for="op in augmentOps"
            :key="op.value"
            type="button"
            class="op-tile"
            :class="{ 'is-active': selectedOps.includes(op.value) }"
            :disabled="submitting"
            :aria-pressed="selectedOps.includes(op.value)"
            @click="toggleOp(op.value)"
          >
            <div class="op-stage">
              <img v-if="previewSample?.previewUrl" :src="previewSample.previewUrl" alt="" class="thumb-img"
                :class="{ sideways: op.value === 'rotate90' || op.value === 'rotate270', cropped: op.value === 'crop' }" :style="op.style" />
              <el-icon v-else class="thumb-fallback"><Picture /></el-icon>
              <span v-if="selectedOps.includes(op.value)" class="op-check">
                <el-icon><Check /></el-icon>
              </span>
            </div>
            <span class="op-name">{{ op.label }}</span>
          </button>
        </div>

        <div v-if="augmentTotal > MAX_AUGMENT" class="inline-warn">
          <el-icon><WarningFilled /></el-icon>
          <span>{{ $tp('预计生成总数超过 {value0} 张上限，请减少勾选图片或增强方式', { value0: MAX_AUGMENT }) }}</span>
        </div>
      </div>

      <div v-else class="form-body">
        <div v-if="activeMode === 'synthetic'" class="inline-notice">
          <el-icon><InfoFilled /></el-icon>
          <span>{{ $tp('上传的合成图将进入待审核队列，审核通过后才会入库，不会直接写入当前工作集。') }}</span>
        </div>

        <template v-if="activeMode === 'return'">
          <div class="field-row">
            <span class="field-label">{{ $tp('回流来源') }}</span>
            <el-radio-group v-model="returnSource" size="small" :disabled="submitting">
              <el-radio-button value="selected" :disabled="!selectedImages.length">
                {{ $tp('已有勾选图片 ({value0})', { value0: selectedImages.length }) }}
              </el-radio-button>
              <el-radio-button value="upload">{{ $tp('本地批量上传') }}</el-radio-button>
            </el-radio-group>
          </div>

          <div class="field-row">
            <span class="field-label">{{ $tp('回流类型') }}</span>
            <el-radio-group v-model="returnKind" size="small" :disabled="submitting">
              <el-radio-button v-for="item in returnKinds" :key="item.value" :value="item.value">
                {{ item.label }}
              </el-radio-button>
            </el-radio-group>
          </div>

          <div v-if="returnSource === 'selected'" class="selected-summary">
            <span>{{ $tp('将把已选的 {value0} 张图片标记为「{value1}」，替换原回流类型，不重复入库。', { value0: selectedImages.length, value1: currentReturnKindLabel }) }}</span>
            <span v-if="skippedReturnCount > 0" class="warn-text">
              {{ $tp('已自动排除 {value0} 项非图片样本。', { value0: skippedReturnCount }) }}
            </span>
          </div>
        </template>

        <div v-if="isUploadView" class="upload-block">
          <p v-if="activeMode === 'return'" class="inline-notice">{{ $tp('重复图片会跳过。已入库的图片可在样本列表勾选后回流。') }}</p>
          <el-upload
            ref="uploadRef"
            drag
            multiple
            :auto-upload="false"
            :show-file-list="false"
            :disabled="submitting"
            accept=".jpg,.jpeg,.png,image/jpeg,image/png"
            :on-change="handleFileChange"
          >
            <div class="drop-inner">
              <el-icon class="drop-icon"><UploadFilled /></el-icon>
              <div class="drop-text">{{ $tp('拖入 JPG / PNG 图片，或点击选择文件') }}</div>
              <div class="drop-hint">{{ $tp('支持批量拖入，单张最大 25 MiB，将逐张串行上传') }}</div>
            </div>
          </el-upload>

          <div v-if="submitting && uploadProgress.total > 0" class="progress-bar">
            <div class="progress-meta">
              <span>{{ $tp('正在串行上传 ({value0}/{value1})', { value0: uploadProgress.current, value1: uploadProgress.total }) }}</span>
              <span>{{ uploadPercent }}%</span>
            </div>
            <el-progress :percentage="uploadPercent" :stroke-width="6" :show-text="false" />
          </div>

          <div v-if="uploadQueue.length || sessionStats.created || sessionStats.skipped" class="queue-head">
            <div class="queue-stats">
              <span>{{ $tp('队列 {value0} 张', { value0: uploadQueue.length }) }}</span>
              <span v-if="failedUploadCount > 0" class="err-text">
                {{ $tp('失败 {value0} 张可重试', { value0: failedUploadCount }) }}
              </span>
              <span v-if="sessionStats.created || sessionStats.skipped" class="ok-text">
                {{ $tp('已成功 {value0} 张 / 跳过 {value1} 张', { value0: sessionStats.created, value1: sessionStats.skipped }) }}
              </span>
            </div>
            <el-button v-if="uploadQueue.length" link type="danger" size="small" :disabled="submitting" @click="clearUploadQueue">
              {{ $tp('清空列表') }}
            </el-button>
          </div>

          <div v-if="uploadQueue.length" class="queue-list">
            <div v-for="item in uploadQueue" :key="item.uid" class="queue-item" :class="'is-' + item.status">
              <div class="queue-info">
                <span class="queue-name" :title="item.name">{{ item.name }}</span>
                <span class="queue-size">{{ formatSize(item.size) }}</span>
              </div>
              <div class="queue-right">
                <span v-if="item.status === 'error'" class="queue-err" :title="item.error">{{ item.error }}</span>
                <el-tag size="small" :type="item.status === 'error' ? 'danger' : item.status === 'uploading' ? 'primary' : 'info'" effect="plain">
                  {{ item.status === 'error' ? $tp('失败') : item.status === 'uploading' ? $tp('上传中') : $tp('待上传') }}
                </el-tag>
                <el-button link size="small" :icon="Close" :disabled="submitting" @click="removeQueueItem(item.uid)" />
              </div>
            </div>
          </div>
        </div>
      </div>

      <template #footer>
        <div class="dlg-foot">
          <div class="foot-tip">
            <el-icon><InfoFilled /></el-icon>
            <span>{{ $tp('工作集变更后需重新生成训练包') }}</span>
          </div>
          <div class="foot-actions">
            <el-button size="small" :disabled="submitting" @click="cancelDialog">{{ $tp('取消') }}</el-button>
            <el-tooltip :disabled="!submitDisabledReason" :content="submitDisabledReason" placement="top">
              <span class="action-trigger">
                <el-button type="primary" size="small" :loading="submitting" :disabled="Boolean(submitDisabledReason)" @click="handleSubmit">
                  {{ submitButtonLabel }}
                </el-button>
              </span>
            </el-tooltip>
          </div>
        </div>
      </template>
    </el-dialog>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Check, Close, InfoFilled, MagicStick, Picture, RefreshLeft, Upload, UploadFilled, WarningFilled } from '@element-plus/icons-vue'
import * as api from '@/api/sampleIteration'
import { translatePhrase as uiText } from '@/i18n'

const props = defineProps({
  focus: { type: String, default: '' },
  datasetId: { type: [String, Number], default: '' },
  selected: { type: Array, default: () => [] },
  busy: { type: Boolean, default: false }
})

const emit = defineEmits(['changed', 'review'])

const MAX_AUGMENT = 50
const MAX_FILE_BYTES = 25 * 1024 * 1024
const VAL_SPLITS = new Set(['val', 'validation'])
const LOW_QUALITY = new Set(['low', 'excluded'])
const AUGMENT_ORDER = ['rotate90', 'rotate180', 'rotate270', 'crop', 'flipX', 'flipY', 'brighten', 'darken', 'saturate', 'desaturate']

const augmentOps = computed(() => [
  { value: 'rotate90', label: uiText('顺时针 90°'), style: { transform: 'rotate(90deg)' } },
  { value: 'rotate180', label: uiText('顺时针 180°'), style: { transform: 'rotate(180deg)' } },
  { value: 'rotate270', label: uiText('顺时针 270°'), style: { transform: 'rotate(270deg)' } },
  { value: 'crop', label: uiText('居中裁剪 80%'), style: { transform: 'scale(1.25)' } },
  { value: 'flipX', label: uiText('水平翻转'), style: { transform: 'scaleX(-1)' } },
  { value: 'flipY', label: uiText('垂直翻转'), style: { transform: 'scaleY(-1)' } },
  { value: 'brighten', label: uiText('亮度 +20%'), style: { filter: 'brightness(1.2)' } },
  { value: 'darken', label: uiText('亮度 -20%'), style: { filter: 'brightness(0.8)' } },
  { value: 'saturate', label: uiText('饱和度 +30%'), style: { filter: 'saturate(1.3)' } },
  { value: 'desaturate', label: uiText('饱和度 -30%'), style: { filter: 'saturate(0.7)' } }
])

const returnKinds = computed(() => [
  { value: 'false_positive', label: uiText('误检') },
  { value: 'false_negative', label: uiText('漏检') },
  { value: 'hard', label: uiText('难例') }
])

const dialogVisible = ref(false)
const activeMode = ref('')
const submitting = ref(false)
const selectedOps = ref([])
const returnSource = ref('selected')
const returnKind = ref('false_positive')
const uploadRef = ref(null)
const uploadQueue = ref([])
const uploadProgress = ref({ current: 0, total: 0 })
const sessionStats = ref({ created: 0, skipped: 0 })
const pendingReviewEmit = ref(false)
let uidSeed = 0

const datasetIdStr = computed(() => (props.datasetId === null || props.datasetId === undefined ? '' : String(props.datasetId).trim()))
const isImage = (item) => String(item?.mediaType || '').trim().toLowerCase() === 'image'
const selectedImages = computed(() => (props.selected || []).filter(isImage))
const augmentEligible = computed(() =>
  selectedImages.value.filter((item) => {
    const split = String(item?.datasetSplit || '').trim().toLowerCase()
    const quality = String(item?.qualityStatus || '').trim().toLowerCase()
    return !item.augmentation && Number(item?.annotationCount) > 0 && !VAL_SPLITS.has(split) && !LOW_QUALITY.has(quality)
  })
)
const skippedAugmentCount = computed(() => Math.max(0, (props.selected || []).length - augmentEligible.value.length))
const skippedReturnCount = computed(() => Math.max(0, (props.selected || []).length - selectedImages.value.length))
const previewSample = computed(() => augmentEligible.value[0] || null)
const augmentTotal = computed(() => augmentEligible.value.length * selectedOps.value.length)
const isUploadView = computed(() => activeMode.value === 'synthetic' || (activeMode.value === 'return' && returnSource.value === 'upload'))
const failedUploadCount = computed(() => uploadQueue.value.filter((i) => i.status === 'error').length)
const runnableUploads = computed(() => uploadQueue.value.filter((i) => i.status === 'pending' || i.status === 'error'))
const uploadPercent = computed(() => (uploadProgress.value.total ? Math.round((uploadProgress.value.current / uploadProgress.value.total) * 100) : 0))
const currentReturnKindLabel = computed(() => returnKinds.value.find((k) => k.value === returnKind.value)?.label || '')

const dialogTitle = computed(() =>
  activeMode.value === 'augment' ? uiText('常规增强') : activeMode.value === 'return' ? uiText('样本回流') : uiText('上传合成图')
)

const baseDisabledReason = computed(() => {
  if (!datasetIdStr.value) return uiText('请先选择数据集')
  if (props.busy || submitting.value) return uiText('当前有操作执行中，请稍候')
  return ''
})

const augmentBtnReason = computed(() => {
  if (baseDisabledReason.value) return baseDisabledReason.value
  if (!(props.selected || []).length) return uiText('请先勾选需要增强的图片')
  if (!augmentEligible.value.length) return uiText('请勾选已标注的原图，验证集、增强图、低质量和剔除样本不可选')
  return ''
})

const submitDisabledReason = computed(() => {
  if (submitting.value) return uiText('正在提交处理，请勿重复操作')
  if (props.busy) return uiText('当前有操作执行中，请稍候')
  if (!datasetIdStr.value) return uiText('请先选择数据集')
  if (activeMode.value === 'augment') {
    if (!augmentEligible.value.length) return uiText('无符合条件的图片，需为有标注的非验证集、非低质量图片')
    if (!selectedOps.value.length) return uiText('请至少选择 1 种增强方式')
    if (augmentTotal.value > MAX_AUGMENT) return uiText('单次最多生成 {value0} 张，当前预计 {value1} 张', { value0: MAX_AUGMENT, value1: augmentTotal.value })
    return ''
  }
  if (activeMode.value === 'return' && returnSource.value === 'selected') {
    return selectedImages.value.length ? '' : uiText('未勾选可用图片，请先勾选或切换本地上传')
  }
  return runnableUploads.value.length ? '' : uiText('请先添加 JPG 或 PNG 图片')
})

const submitButtonLabel = computed(() => {
  if (activeMode.value === 'augment') return augmentTotal.value ? uiText('开始增强 ({value0})', { value0: augmentTotal.value }) : uiText('开始增强')
  if (activeMode.value === 'return' && returnSource.value === 'selected') return uiText('确认回流 ({value0})', { value0: selectedImages.value.length })
  if (failedUploadCount.value > 0 && failedUploadCount.value === uploadQueue.value.length) return uiText('重试失败项 ({value0})', { value0: failedUploadCount.value })
  return uploadQueue.value.length ? uiText('开始上传 ({value0})', { value0: uploadQueue.value.length }) : uiText('开始上传')
})

const resetState = () => {
  selectedOps.value = []
  returnKind.value = 'false_positive'
  returnSource.value = selectedImages.value.length ? 'selected' : 'upload'
  uploadQueue.value = []
  uploadProgress.value = { current: 0, total: 0 }
  sessionStats.value = { created: 0, skipped: 0 }
  pendingReviewEmit.value = false
  uploadRef.value?.clearFiles?.()
}

const openDialog = (mode) => {
  if ((mode === 'augment' && augmentBtnReason.value) || (mode !== 'augment' && baseDisabledReason.value)) return
  activeMode.value = mode
  resetState()
  dialogVisible.value = true
}

defineExpose({ openSynthetic: () => openDialog('synthetic') })

const finishClose = () => {
  const shouldEmitReview = pendingReviewEmit.value
  submitting.value = false
  dialogVisible.value = false
  resetState()
  if (shouldEmitReview) emit('review')
}

const cancelDialog = () => {
  if (!submitting.value) finishClose()
}

const handleBeforeClose = (done) => {
  if (submitting.value) return
  const shouldEmitReview = pendingReviewEmit.value
  done()
  resetState()
  if (shouldEmitReview) emit('review')
}

watch(datasetIdStr, () => {
  if (!submitting.value && dialogVisible.value) finishClose()
})

const toggleOp = (val) => {
  if (submitting.value) return
  const idx = selectedOps.value.indexOf(val)
  if (idx >= 0) selectedOps.value.splice(idx, 1)
  else selectedOps.value.push(val)
}

const toggleAllOps = () => {
  if (submitting.value) return
  selectedOps.value = selectedOps.value.length === AUGMENT_ORDER.length ? [] : [...AUGMENT_ORDER]
}

const formatSize = (bytes) => (bytes >= 1024 * 1024 ? `${(bytes / (1024 * 1024)).toFixed(2)} MiB` : `${Math.max(1, Math.round(bytes / 1024))} KiB`)
const getErrorMsg = (err) => err?.response?.data?.msg || err?.response?.data?.message || err?.msg || err?.message || uiText('操作失败，请重试')

const handleFileChange = (uploadFile) => {
  if (submitting.value) return
  const file = uploadFile?.raw
  if (!file) return
  const validExt = /\.(jpe?g|png)$/i.test(file.name)
  const validMime = !file.type || ['image/jpeg', 'image/jpg', 'image/png'].includes(file.type.toLowerCase())
  if (!validExt || !validMime) {
    ElMessage.warning(uiText('{value0} 格式不支持，仅支持 JPG/PNG', { value0: file.name }))
    return
  }
  if (file.size > MAX_FILE_BYTES) {
    ElMessage.warning(uiText('{value0} 超过 25 MiB 限制，已跳过', { value0: file.name }))
    return
  }
  const key = `${file.name}_${file.size}_${file.lastModified}`
  if (uploadQueue.value.some((i) => i.key === key)) return
  uploadQueue.value.push({ uid: `u_${++uidSeed}`, key, file, name: file.name, size: file.size, status: 'pending', error: '' })
}

const removeQueueItem = (uid) => {
  if (!submitting.value) uploadQueue.value = uploadQueue.value.filter((i) => i.uid !== uid)
}

const clearUploadQueue = () => {
  if (submitting.value) return
  uploadQueue.value = []
  uploadRef.value?.clearFiles?.()
}

const notifyResult = (created, skipped, isSynthetic) => {
  if (created > 0) {
    const tail = isSynthetic ? uiText('已进入待审核队列，审核入库后需重新生成训练包') : uiText('工作集变更后需重新生成训练包')
    ElMessage.success(
      skipped > 0
        ? uiText('新增 {value0} 张，跳过 {value1} 张；{value2}', { value0: created, value1: skipped, value2: tail })
        : uiText('新增 {value0} 张；{value1}', { value0: created, value1: tail })
    )
  } else {
    ElMessage.info(uiText('未新增样本，跳过 {value0} 张', { value0: skipped }))
  }
}

const handleSubmit = async () => {
  if (submitDisabledReason.value) return
  submitting.value = true
  try {
    const dsId = datasetIdStr.value
    if (activeMode.value === 'augment') {
      const ids = augmentEligible.value.map((i) => String(i.id))
      const operations = AUGMENT_ORDER.filter((op) => selectedOps.value.includes(op))
      const res = await api.augment(dsId, { ids, operations })
      const created = Number(res?.created || 0)
      const skipped = Number(res?.skipped || 0)
      if (created > 0) emit('changed')
      notifyResult(created, skipped, false)
      finishClose()
      return
    }
    if (activeMode.value === 'return' && returnSource.value === 'selected') {
      const ids = selectedImages.value.map((i) => String(i.id))
      const res = await api.markReturns(dsId, { ids, kind: returnKind.value })
      const created = Number(res?.created || 0)
      const skipped = Number(res?.skipped || 0)
      if (created > 0) emit('changed')
      ElMessage.success(uiText('已标记 {value0} 张回流样本，跳过 {value1} 张', { value0: created, value1: skipped }))
      finishClose()
      return
    }

    const kind = activeMode.value === 'synthetic' ? 'synthetic' : returnKind.value
    const targets = runnableUploads.value.slice()
    uploadProgress.value = { current: 0, total: targets.length }
    let batchCreated = 0
    let batchSkipped = 0
    const succeededUids = new Set()

    for (const item of targets) {
      item.status = 'uploading'
      item.error = ''
      try {
        const res = await api.uploadCandidate(dsId, item.file, kind)
        batchCreated += Number(res?.created || 0)
        batchSkipped += Number(res?.skipped || 0)
        succeededUids.add(item.uid)
      } catch (err) {
        item.status = 'error'
        item.error = getErrorMsg(err)
        ElMessage.error(uiText('{value0} 上传失败：{value1}', { value0: item.name, value1: item.error }))
      } finally {
        uploadProgress.value.current += 1
      }
    }

    uploadQueue.value = uploadQueue.value.filter((i) => !succeededUids.has(i.uid))
    sessionStats.value.created += batchCreated
    sessionStats.value.skipped += batchSkipped
    if (batchCreated > 0) {
      emit('changed')
      if (activeMode.value === 'synthetic') pendingReviewEmit.value = true
    }

    if (!uploadQueue.value.length) {
      notifyResult(sessionStats.value.created, sessionStats.value.skipped, activeMode.value === 'synthetic')
      finishClose()
    } else if (batchCreated > 0 || batchSkipped > 0) {
      ElMessage.warning(uiText('本轮新增 {value0} 张、跳过 {value1} 张，剩余 {value2} 张失败可重试', { value0: batchCreated, value1: batchSkipped, value2: uploadQueue.value.length }))
    }
  } catch (err) {
    ElMessage.error(getErrorMsg(err))
  } finally {
    submitting.value = false
  }
}
</script>

<style scoped>
.sample-actions { display: inline-flex; flex-wrap: wrap; align-items: center; gap: 8px; }
.action-trigger { display: inline-flex; }
.dlg-head { display: flex; flex-wrap: wrap; align-items: baseline; gap: 10px; }
.dlg-title { font-size: 16px; font-weight: 600; color: #1f2329; line-height: 1.4; }
.dlg-sub { font-size: 12px; color: #909399; }
.form-body { display: flex; flex-direction: column; gap: 14px; font-size: 13px; color: #303133; }
.origin-bar { display: flex; align-items: center; justify-content: space-between; gap: 14px; padding: 10px 12px; background: #f8fafc; border: 1px solid #e4e7ed; border-radius: 6px; }
.origin-main { display: flex; align-items: center; gap: 12px; min-width: 0; flex: 1; }
.origin-thumb { position: relative; width: 60px; height: 48px; flex: none; border-radius: 4px; overflow: hidden; background: #eef1f6; border: 1px solid #dcdfe6; display: flex; align-items: center; justify-content: center; }
.origin-badge { position: absolute; left: 3px; bottom: 3px; padding: 0 4px; font-size: 11px; line-height: 16px; color: #fff; background: rgba(31, 35, 41, 0.72); border-radius: 3px; }
.origin-meta { min-width: 0; display: flex; flex-direction: column; gap: 4px; }
.origin-name { font-weight: 500; color: #303133; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.meta-line { display: flex; flex-wrap: wrap; gap: 10px; font-size: 12px; color: #606266; }
.total-box { text-align: right; flex: none; padding-left: 12px; border-left: 1px solid #e4e7ed; }
.total-label { font-size: 12px; color: #909399; }
.total-val { font-size: 18px; font-weight: 600; color: #409eff; line-height: 1.2; }
.total-cap { font-size: 12px; font-weight: 400; color: #909399; }
.total-formula { font-size: 11px; color: #909399; }
.total-box.is-over .total-val { color: #f56c6c; }
.section-bar { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.section-label { font-size: 13px; color: #606266; font-weight: 500; }
.op-grid { display: grid; grid-template-columns: repeat(5, minmax(0, 1fr)); gap: 10px; }
.op-tile { display: flex; flex-direction: column; padding: 0; border: 1px solid #e4e7ed; border-radius: 6px; background: #fff; overflow: hidden; cursor: pointer; transition: border-color 0.15s, box-shadow 0.15s; text-align: left; }
.op-tile:hover:not(:disabled) { border-color: #a0cfff; }
.op-tile.is-active { border-color: #409eff; box-shadow: 0 0 0 1px rgba(64, 158, 255, 0.25); }
.op-tile:disabled { opacity: 0.6; cursor: not-allowed; }
.op-stage { position: relative; width: 100%; aspect-ratio: 4 / 3; overflow: hidden; background: #f5f7fa; display: flex; align-items: center; justify-content: center; }
.thumb-img { width: 100%; height: 100%; object-fit: contain; display: block; transform-origin: center; }
.thumb-img.sideways { position: absolute; width: 75%; height: 133.3333%; }
.thumb-img.cropped { clip-path: inset(10%); }
.thumb-fallback { font-size: 20px; color: #c0c4cc; }
.op-check { position: absolute; top: 5px; right: 5px; width: 18px; height: 18px; border-radius: 50%; background: #409eff; color: #fff; font-size: 12px; display: flex; align-items: center; justify-content: center; }
.op-name { padding: 6px 6px; font-size: 12px; color: #303133; text-align: center; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; background: #fff; }
.op-tile.is-active .op-name { color: #409eff; background: #ecf5ff; font-weight: 500; }
.inline-notice, .inline-warn { display: flex; align-items: flex-start; gap: 6px; padding: 8px 12px; border-radius: 6px; font-size: 13px; line-height: 1.5; }
.inline-notice { background: #f0f7ff; border: 1px solid #d9ecff; color: #337ecc; }
.inline-warn { background: #fef0f0; border: 1px solid #fde2e2; color: #f56c6c; }
.inline-notice .el-icon, .inline-warn .el-icon { margin-top: 2px; flex: none; }
.field-row { display: flex; flex-wrap: wrap; align-items: center; gap: 10px 14px; }
.field-label { width: 64px; flex: none; color: #606266; font-weight: 500; }
.selected-summary { padding: 10px 12px; background: #f8fafc; border: 1px solid #ebeef5; border-radius: 6px; color: #606266; line-height: 1.6; display: flex; flex-direction: column; gap: 4px; }
.upload-block { display: flex; flex-direction: column; gap: 10px; }
.upload-block :deep(.el-upload-dragger) { padding: 18px 14px; border-radius: 6px; border-color: #dcdfe6; background: #fafcff; }
.upload-block :deep(.el-upload-dragger:hover) { border-color: #409eff; }
.drop-inner { display: flex; flex-direction: column; align-items: center; gap: 4px; }
.drop-icon { font-size: 28px; color: #409eff; }
.drop-text { font-size: 13px; color: #303133; font-weight: 500; }
.drop-hint { font-size: 12px; color: #909399; }
.progress-bar { display: flex; flex-direction: column; gap: 6px; }
.progress-meta { display: flex; justify-content: space-between; font-size: 12px; color: #606266; }
.queue-head { display: flex; align-items: center; justify-content: space-between; gap: 8px; font-size: 12px; color: #606266; }
.queue-stats { display: flex; flex-wrap: wrap; gap: 10px; }
.queue-list { max-height: 190px; overflow-y: auto; border: 1px solid #ebeef5; border-radius: 6px; }
.queue-item { display: flex; align-items: center; justify-content: space-between; gap: 10px; padding: 7px 10px; border-bottom: 1px solid #f2f4f7; font-size: 12px; }
.queue-item:last-child { border-bottom: none; }
.queue-item.is-error { background: #fff9f9; }
.queue-info { display: flex; align-items: center; gap: 8px; min-width: 0; flex: 1; }
.queue-name { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; color: #303133; }
.queue-size { flex: none; color: #909399; }
.queue-right { display: flex; align-items: center; gap: 8px; flex: none; max-width: 55%; }
.queue-err { color: #f56c6c; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.warn-text { color: #e6a23c; }
.err-text { color: #f56c6c; }
.ok-text { color: #67c23a; }
.dlg-foot { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.foot-tip { display: inline-flex; align-items: center; gap: 5px; font-size: 12px; color: #909399; }
.foot-actions { display: inline-flex; align-items: center; gap: 8px; margin-left: auto; }
@media (max-width: 640px) {
  .op-grid { grid-template-columns: repeat(3, minmax(0, 1fr)); }
  .origin-bar { flex-direction: column; align-items: stretch; }
  .total-box { border-left: none; border-top: 1px solid #e4e7ed; padding: 8px 0 0; display: flex; align-items: baseline; justify-content: space-between; }
  .field-label { width: auto; }
}
@media (max-width: 420px) {
  .op-grid { grid-template-columns: repeat(2, minmax(0, 1fr)); }
}
</style>
