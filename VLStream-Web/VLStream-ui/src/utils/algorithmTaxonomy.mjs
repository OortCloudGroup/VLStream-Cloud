const category = (value, shortLabel) => ({ value, shortLabel, label: `${shortLabel}算法` })
export const FILTERABLE_VISION_CATEGORIES = [
  category('detect', '目标检测'),
  category('semanticSeg', '语义分割'),
  category('segment', '实例分割'),
  category('classify', '图像分类'),
  category('pose', '关键点检测'),
  category('obb', '旋转目标检测')
]
export const VISION_CATEGORIES = [
  ...FILTERABLE_VISION_CATEGORIES,
  category('personDetect', '行人检测'),
  category('faceDetect', '人脸识别')
]
export const AUDIO_CATEGORIES = [
  category('speechRecognition', '语音识别'),
  category('speechSynthesis', '语音合成'),
  category('soundClassification', '声音分类'),
  category('voiceprintRecognition', '声纹识别'),
  category('speechWakeup', '语音唤醒'),
  category('speechTranslation', '语音翻译')
]
export const MODALITY_GROUPS = [
  { key: 'vision', label: '计算机视觉（视频）', shortLabel: '视频', items: FILTERABLE_VISION_CATEGORIES },
  { key: 'audio', label: '智能语音（音频）', shortLabel: '音频', items: AUDIO_CATEGORIES }
]
export const VISION_TASK_TYPES = [
  { value: 'image_classification', label: '图像分类', categories: ['classify'] },
  { value: 'object_detection', label: '物体检测', categories: ['detect', 'personDetect'] },
  { value: 'instance_segmentation', label: '实例分割', categories: ['segment'] },
  { value: 'semantic_segmentation', label: '语义分割', categories: ['semanticSeg'] }
].map((task) => ({ ...task, modality: 'vision' }))
export const AUDIO_TASK_TYPES = AUDIO_CATEGORIES.map(({ value, shortLabel }) => ({
  value: value.replace(/[A-Z]/g, (letter) => `_${letter.toLowerCase()}`),
  label: shortLabel,
  categories: [value],
  modality: 'audio',
  translationRequired: value === 'speechTranslation',
  textRequired: ['speechRecognition', 'speechSynthesis', 'speechTranslation'].includes(value)
}))
export const TASK_GROUPS = MODALITY_GROUPS.map((group) => ({
  ...group,
  items: group.key === 'audio' ? AUDIO_TASK_TYPES : VISION_TASK_TYPES
}))
export const AUDIO_EXTENSIONS = ['wav', 'mp3', 'm4a', 'ogg', 'flac', 'webm']
export const AUDIO_ACCEPT = AUDIO_EXTENSIONS.map((ext) => `.${ext}`).join(',')
const categories = [...VISION_CATEGORIES, ...AUDIO_CATEGORIES]
const tasks = [...VISION_TASK_TYPES, ...AUDIO_TASK_TYPES]
export const isAudioCategory = (code) => AUDIO_CATEGORIES.some((item) => item.value === code)
export const isVisionCategory = (code) => VISION_CATEGORIES.some((item) => item.value === code)
export const isAudioAlgorithm = (row) => row?.modality === 'audio' || isAudioCategory(row?.category)
export const getCategoryModality = (code) => (isAudioCategory(code) ? 'audio' : 'vision')
export const getCategoryLabel = (code) => categories.find((item) => item.value === code)?.label || '算法'
export const getCategoryShortLabel = (code) =>
  categories.find((item) => item.value === code)?.shortLabel || '算法'
export const isAudioAnnotationType = (type) => AUDIO_TASK_TYPES.some((item) => item.value === type)
export const isAudioTextTask = (type) => !!tasks.find((item) => item.value === type)?.textRequired
export const getTaskTypeLabel = (type) => tasks.find((item) => item.value === type)?.label || type || '—'
export function getDefaultFormats(code) {
  if (!isAudioCategory(code)) return { inputFormat: 'image', outputFormat: 'json' }
  if (code === 'speechSynthesis') return { inputFormat: 'text', outputFormat: 'audio' }
  return {
    inputFormat: 'audio',
    outputFormat:
      code === 'speechWakeup'
        ? 'event'
        : ['speechRecognition', 'speechTranslation'].includes(code)
          ? 'text'
          : 'label'
  }
}
export function formatDurationMs(ms) {
  if (ms == null || ms === '' || !Number.isFinite(+ms) || ms < 0) return '—'
  const seconds = Math.floor(ms / 1000)
  const parts = [Math.floor(seconds / 60) % 60, seconds % 60]
  if (seconds >= 3600) parts.unshift(Math.floor(seconds / 3600))
  return parts.map((part) => String(part).padStart(2, '0')).join(':')
}
export function audioMetadata(sample) {
  return [
    formatDurationMs(sample.mediaDurationMs),
    sample.audioSampleRate && `${sample.audioSampleRate / 1000} kHz`,
    sample.audioChannels && `${sample.audioChannels}ch`
  ]
    .filter(Boolean)
    .join(' · ')
}
