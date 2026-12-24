<template>
  <div class="annotation-page" v-loading="loading">
    <header><div><el-button link @click="back">{{ $tp('← 返回数据集') }}</el-button><h2>{{ project?.annotationName || $tp('图片标注') }}</h2><p v-if="isAudioProject">{{ $tp(getTaskTypeLabel(project.annotationType)) }} · {{ $tp('选择标签，可按播放时间分段标注') }}</p><p v-else>{{ $tp(names[project?.annotationType]) }} · {{ $tp(descriptions[project?.annotationType]) }}</p></div><div class="actions"><el-button @click="addLabel">{{ $tp('添加标签') }}</el-button><el-button v-if="!isAudioProject" type="primary" @click="router.push({ path: '/smart-annotation', query: { dataset: datasetId } })">{{ $tp('智能标注') }}</el-button></div></header>
    <el-button v-if="!isAudioProject" :loading="reviewingGenerationReport" @click="reviewGenerationReport">{{ $tp('返回检查清单') }}</el-button>
    <DatasetGenerationDialog :visible="showGenerationReport" :report="generationReport" @close="showGenerationReport = false" @repair="repairGenerationImage" />
    <div class="labels"><el-tag v-for="label in labels" :key="label.id">{{ label.name }}</el-tag><span v-if="!labels.length">{{ $tp('请先添加需要识别的标签。') }}</span></div>
    <div class="filters"><el-select v-model="query.annotationStatus" clearable :placeholder="$tp('全部标注状态')" @change="search"><el-option :label="$tp('未标注')" value="unannotated" /><el-option :label="$tp('已标注')" value="annotated" /></el-select><el-input v-model="query.keyword" clearable :placeholder="$tp(isAudioProject ? '音频名称' : '图片名称')" @keyup.enter="search" @clear="search" /><el-button @click="search">{{ $tp('查询') }}</el-button></div>
    <div class="sample-grid"><article v-for="sample in samples" :key="sample.id">
      <div v-if="isAudioProject" class="audio-sample">
        <strong>♫　{{ audioMetadata(sample) }}</strong>
        <audio v-if="sample.previewUrl" controls preload="metadata" :src="sample.previewUrl" />
        <span v-else>{{ $tp('暂时无法预览') }}</span>
      </div>
      <div v-else class="sample-image" @click="edit(sample)"><img :src="sample.previewUrl" :alt="sample.imageName" loading="lazy" /></div><div class="sample-caption"><strong>{{ sample.imageName }}</strong><span>{{ sample.annotationCount ? $tp('已标注') + ' · ' + sample.annotationCount : $tp('未标注') }}</span><div><el-button link type="primary" :disabled="busy" @click="edit(sample)">{{ $tp('编辑标注') }}</el-button><el-button v-if="sample.annotationCount" link type="danger" :disabled="busy" @click="clear(sample)">{{ $tp('清除本条标注') }}</el-button></div></div></article></div>
    <el-empty v-if="!samples.length" :description="$tp(isAudioProject ? '暂无匹配音频，请返回数据集导入音频' : '暂无匹配图片，可返回数据集导入图片或先对视频切图')" />
    <el-pagination v-model:current-page="query.page" :page-size="20" :total="total" layout="total, prev, pager, next" @current-change="refresh" />
    <AudioAnnotationEditor v-if="isAudioProject && item" :item="item" :labels="labels" :saving="busy" @close="item = null" @save="save" @add-label="addLabel" />
    <SmartAnnotationReview v-if="!isAudioProject" :item="item" :annotation-type="project?.annotationType || 'object_detection'" :labels="labels" :saving="busy" :title="$tp('编辑标注')" :allow-skip="false" @close="item = null" @save="save" />
  </div>
</template>

<script setup>
import { translatePhrase as uiText } from '@/i18n'

import AudioAnnotationEditor from './components/AudioAnnotationEditor.vue'
import { isAudioAnnotationType, getTaskTypeLabel, audioMetadata } from '@/utils/algorithmTaxonomy.mjs'
import { computed, onMounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getDataProject, listDataSamples } from '@/api/dataManagement'
import { createAnnotationLabel, getAnnotationLabels } from '@/api/annotationLabel'
import { getDatasetAnnotation, saveDatasetAnnotation } from '@/api/datasetAnnotation'
import SmartAnnotationReview from './components/SmartAnnotationReview.vue'
import DatasetGenerationDialog from './components/DatasetGenerationDialog.vue'
import { viewTrainingDatasetReport } from '@/utils/datasetGeneration'

const route = useRoute(); const router = useRouter(); const datasetId = String(route.query.dataset || '')
const project = ref(null); const labels = ref([]); const samples = ref([]); const item = ref(null); const total = ref(0); const loading = ref(false); const busy = ref(false)
const showGenerationReport = ref(false), generationReport = ref({}), reviewingGenerationReport = ref(false)
const reviewGenerationReport = async () => {
  if (reviewingGenerationReport.value) return
  reviewingGenerationReport.value = true
  try { const result = await viewTrainingDatasetReport(datasetId); generationReport.value = result.data; showGenerationReport.value = true }
  catch (error) { fail(error) }
  finally { reviewingGenerationReport.value = false }
}
const repairGenerationImage = async imageId => {
  if (item.value) { ElMessage.warning(uiText('请先保存或关闭当前图片编辑，再打开另一张图片')); return }
  showGenerationReport.value = false
  await edit({ id: String(imageId) })
}
const isAudioProject = computed(() => isAudioAnnotationType(project.value?.annotationType))
const query = reactive({ page: 1, size: 20, mediaType: 'image', keyword: '', annotationStatus: '' })
const names = { image_classification: '图像分类', object_detection: '物体检测', instance_segmentation: '实例分割', semantic_segmentation: '语义分割' }
const descriptions = { image_classification: '每张图片选择一个类别', object_detection: '标记目标的位置和类别', instance_segmentation: '为每个目标标注独立的像素区域', semantic_segmentation: '为图片中的每个像素指定类别' }
const fail = error => { if (error !== 'cancel' && error !== 'close') ElMessage.error(error?.message || uiText('操作失败')) }
const run = async action => { if (busy.value) return; busy.value = true; try { await action() } catch (error) { fail(error) } finally { busy.value = false } }
const refresh = async () => { loading.value = true; try { const result = await listDataSamples(datasetId, query); samples.value = result.records; total.value = result.total } catch (error) { fail(error) } finally { loading.value = false } }
const loadLabels = async () => { const response = await getAnnotationLabels(datasetId); if (response.code !== 200 || response.success === false) throw new Error(response.msg || '标签加载失败'); labels.value = response.data || [] }
const search = () => { query.page = 1; refresh() }
const back = () => router.push({ path: '/data-management', query: { dataset: datasetId } })
const addLabel = () => run(async () => {
  const answer = await ElMessageBox.prompt(uiText('请输入标签名称'), uiText('添加标签'), { inputValidator: value => Boolean(value?.trim()) && value.trim().length <= 40 || uiText('请输入1至40字的标签名称') })
  const response = await createAnnotationLabel(datasetId, { name: answer.value.trim(), color: '#409eff' })
  if (response.code !== 200 || response.success === false) throw new Error(response.msg || '创建标签失败')
  await loadLabels()
})
const edit = sample => run(async () => {
  const result = await getDatasetAnnotation(datasetId, sample.id)
  if (result.legacyError) await ElMessageBox.confirm(uiText('{value0}。保存前会备份历史标注版本，是否重新标注此样本？', { value0: result.legacyError }), uiText('确认历史标注格式'), { type: 'warning' })
  labels.value = result.labels
  busy.value = false
  item.value = { ...result, candidate: { boxesJson: JSON.stringify(result.regions) } }
})
const save = request => run(async () => {
  await saveDatasetAnnotation(datasetId, item.value.imageId, { ...request, revision: item.value.revision, replaceLegacy: Boolean(item.value.legacyError) })
  item.value = null; await refresh(); ElMessage.success(uiText('标注已保存'))
})
const clear = sample => run(async () => {
  await ElMessageBox.confirm(uiText('清除“{value0}”的全部标注，原样本保留。', { value0: sample.imageName }), uiText('清除本条标注'), { type: 'warning' })
  const current = await getDatasetAnnotation(datasetId, sample.id)
  await saveDatasetAnnotation(datasetId, sample.id, { boxes: [], revision: current.revision, replaceLegacy: Boolean(current.legacyError) })
  await refresh()
})
onMounted(async () => {
  try {
    if (!/^\d+$/.test(datasetId)) throw new Error('请从数据集进入标注')
    project.value = await getDataProject(datasetId)
    query.mediaType = isAudioProject.value ? 'audio' : 'image'
    await loadLabels(); await refresh()
    const imageId = String(route.query.image || '')
    if (/^\d+$/.test(imageId)) await edit({ id: imageId })
  } catch (error) { fail(error) }
})
</script>

<style scoped>
.annotation-page{padding:24px;max-width:1600px;margin:auto}.annotation-page header{display:flex;justify-content:space-between;align-items:center;gap:16px}.annotation-page header p{color:var(--el-text-color-secondary)}.actions,.labels,.filters{display:flex;gap:12px;align-items:center;flex-wrap:wrap}.labels{margin:16px 0}.filters{margin-bottom:20px}.filters .el-select,.filters .el-input{width:220px}.sample-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(220px,1fr));gap:18px}.sample-grid article{border:1px solid var(--el-border-color);border-radius:9px;overflow:hidden}.sample-image{height:180px;background:#162536;cursor:pointer}.sample-image img{width:100%;height:100%;object-fit:contain}.sample-caption{padding:12px;display:flex;gap:8px;flex-direction:column}.sample-caption strong{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}.sample-caption span{font-size:12px;color:var(--el-text-color-secondary)}.el-pagination{justify-content:flex-end;margin-top:20px}
.audio-sample{display:grid;gap:15px;background:linear-gradient(120deg,#103559,#087680);padding:17px 12px;color:white;font-size:13px;grid-template-columns:minmax(0,1fr)}
.audio-sample audio{width:100%;height:38px}
.sample-grid:has(.audio-sample){grid-template-columns:repeat(auto-fill,minmax(min(290px,100%),1fr))}
</style>
