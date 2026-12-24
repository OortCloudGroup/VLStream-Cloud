<template>
  <el-dialog
    :model-value="true"
    width="min(760px, 95vw)"
    align-center
    append-to-body
    :close-on-click-modal="false"
    :show-close="!saving"
    :close-on-press-escape="!saving"
    @close="emit('close')"
  >
    <template #header
      ><strong>{{ $tp('编辑标注') }} · {{ $tp(getTaskTypeLabel(item.annotationType)) }}</strong></template
    >
    <div class="audio-editor">
      <div class="bar">
        <strong>{{ item.imageName }}</strong
        ><span>{{ audioMetadata(item) }}</span>
        <el-select
          v-model="speed"
          style="width: 96px"
          :aria-label="$tp('播放速度')"
          @change="audioEl.playbackRate = speed"
          ><el-option v-for="rate in [0.75, 1, 1.25, 1.5, 2]" :key="rate" :value="rate" :label="rate + 'x'"
        /></el-select>
      </div>
      <audio ref="audioEl" controls :src="item.previewUrl" preload="metadata" />
      <div class="bar">
        <el-tag v-for="label in labels" :key="label.id">{{ label.name }}</el-tag
        ><el-button class="audio-inline-action" link type="primary" :disabled="saving" @click="emit('add-label')"
          >+ {{ $tp('新增标签') }}</el-button
        >
      </div>
      <el-form label-position="top" :disabled="saving" @submit.prevent>
        <article v-for="(row, index) in rows" :key="row.key">
          <div class="bar">
            <strong>#{{ index + 1 }}</strong>
            <el-button link type="primary" @click="row.startSec = stamp()">{{ $tp('设为开始') }}</el-button>
            <el-button link type="primary" @click="row.endSec = stamp()">{{ $tp('设为结束') }}</el-button>
            <el-button link type="danger" @click="rows.splice(index, 1)">{{ $tp('删除') }}</el-button>
          </div>
          <div class="fields">
            <el-form-item :label="$tp('标签')" required
              ><el-select v-model="row.labelId" filterable
                ><el-option
                  v-for="label in labels"
                  :key="label.id"
                  :label="label.name"
                  :value="String(label.id)" /></el-select
            ></el-form-item>
            <el-form-item :label="$tp('开始(秒)')"
              ><el-input-number v-model="row.startSec" :min="0" :precision="3" :controls="false"
            /></el-form-item>
            <el-form-item :label="$tp('结束(秒)')"
              ><el-input-number v-model="row.endSec" :min="0" :precision="3" :controls="false"
            /></el-form-item>
          </div>
          <el-form-item
            v-if="text"
            :label="$tp(item.annotationType === 'speech_synthesis' ? '合成文本' : '原文转写')"
            required
            ><el-input v-model="row.transcript" type="textarea" maxlength="10000"
          /></el-form-item>
          <el-form-item v-if="translation" :label="$tp('译文')" required
            ><el-input v-model="row.translatedText" type="textarea" maxlength="10000"
          /></el-form-item>
          <div class="fields">
            <el-form-item v-if="translation" :label="$tp('目标语言')"
              ><el-input v-model="row.targetLanguage" maxlength="50"
            /></el-form-item>
            <el-form-item v-if="text || item.annotationType === 'voiceprint_recognition'" :label="$tp('说话人')"
              ><el-input v-model="row.speaker" maxlength="100"
            /></el-form-item>
            <el-form-item :label="$tp('备注')"><el-input v-model="row.note" maxlength="1000" /></el-form-item>
          </div>
        </article>
        <el-button :disabled="rows.length >= 1000" @click="add()">+ {{ $tp('新增标注') }}</el-button>
      </el-form>
    </div>
    <template #footer
      ><el-button :disabled="saving" @click="emit('close')">{{ $tp('取消') }}</el-button
      ><el-button type="primary" :loading="saving" @click="submit">{{ $tp('保存标注') }}</el-button></template
    >
  </el-dialog>
</template>
<script setup>
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { translatePhrase as uiText } from '@/i18n'
import { isAudioTextTask, getTaskTypeLabel, audioMetadata } from '@/utils/algorithmTaxonomy.mjs'
const props = defineProps({ item: { type: Object, required: true }, labels: Array, saving: Boolean })
const emit = defineEmits(['close', 'save', 'add-label'])
const text = isAudioTextTask(props.item.annotationType)
const translation = props.item.annotationType === 'speech_translation'
const rows = ref([]),
  audioEl = ref(null),
  speed = ref(1)
let sequence = 0
const stamp = () => Math.round(audioEl.value.currentTime * 1000) / 1000
function add(region = {}) {
  rows.value.push({ ...region, key: ++sequence, labelId: String(region.labelId ?? props.labels[0]?.id ?? '') })
}
if (props.item.regions?.length) props.item.regions.forEach(add)
else add()
watch(
  () => props.labels,
  (labels) => {
    if (labels.length) for (const row of rows.value) if (!row.labelId) row.labelId = String(labels[0].id)
  }
)
function validate(row) {
  if (!/^[1-9]\d*$/.test(row.labelId) || !props.labels.some((label) => String(label.id) === row.labelId))
    return '请选择音频标签'
  const { startSec, endSec, confidence } = row
  const limit = props.item.mediaDurationMs > 0 ? props.item.mediaDurationMs / 1000 + 0.5 : Infinity
  if ([startSec, endSec].some((time) => time != null && (!Number.isFinite(time) || time < 0 || time > limit)))
    return '时间点超出音频范围'
  if (startSec != null && endSec != null && endSec <= startSec) return '结束时间须晚于开始时间'
  if (confidence != null && (!Number.isFinite(confidence) || confidence < 0 || confidence > 1))
    return '置信度必须介于0和1之间'
  if (text && !row.transcript?.trim()) return '原文不能为空'
  if (translation && !row.translatedText?.trim()) return '译文不能为空'
  if (
    row.transcript?.length > 10000 ||
    row.translatedText?.length > 10000 ||
    row.targetLanguage?.length > 50 ||
    row.speaker?.length > 100 ||
    row.note?.length > 1000
  )
    return '标注文本超过长度限制'
}
function submit() {
  if (!rows.value.length || rows.value.length > 1000)
    return ElMessage.warning(uiText('请提供 1 至 1000 条音频标注'))
  for (const [index, row] of rows.value.entries()) {
    const error = validate(row)
    if (error) return ElMessage.warning(`#${index + 1} · ${uiText(error)}`)
  }
  emit('save', { boxes: rows.value.map(({ key, ...box }) => box) })
}
</script>
<style scoped>
.audio-editor {
  max-height: calc(90vh - 144px);
  overflow: auto;
  padding: 0 8px;
  overflow-wrap: anywhere;
}
audio {
  width: 100%;
  margin: 10px 0;
  position: sticky;
  top: 0;
  z-index: 3;
}
.bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  margin-bottom: 10px;
}
.bar strong {
  margin-right: auto;
}
article {
  padding: 16px;
  background: #f6f9fd;
  border: 1px solid #e6ebf5;
  border-radius: 12px;
  margin-bottom: 12px;
}
.fields {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
}
.fields .el-form-item {
  flex: 1 1 145px;
  min-width: 0;
  margin-bottom: 12px;
}
.el-input-number {
  width: 100%;
}
</style>
<style>
.el-dialog > .el-dialog__body > div.audio-editor > div.bar > .el-button.el-button--primary.audio-inline-action {
  width: auto;
  height: auto;
  min-height: 0;
  padding: 4px 8px;
  border: 0;
  border-radius: 4px;
  background: transparent;
  color: var(--el-color-primary);
}
.el-dialog > .el-dialog__body > div.audio-editor > div.bar > .el-button.el-button--primary.audio-inline-action:hover {
  background: var(--el-color-primary-light-9);
  color: var(--el-color-primary);
}
</style>
