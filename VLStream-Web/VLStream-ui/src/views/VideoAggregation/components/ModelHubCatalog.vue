<template>
  <section class="hub-catalog">
    <div class="hub-header">
      <slot name="tabs" />
      <div class="hub-toolbar">
        <el-checkbox v-model="featuredOnly" @change="search">{{ $tp('仅精选') }}</el-checkbox>
        <el-input v-model="keyword" :placeholder="$tp('搜索 Model Hub 模型')" clearable :prefix-icon="Search" @input="scheduleSearch" @keyup.enter="search" />
        <el-select v-if="categories.length" v-model="category" clearable :placeholder="$tp('全部分类')" class="hub-categories" @change="search">
          <el-option v-for="item in categories" :key="item.category" :value="item.category" :label="`${categoryText(item.category)} (${item.count})`" />
        </el-select>
      </div>
    </div>
    <p class="hub-note">{{ $tp('浏览模型和文件目录无需登录，下载、下发时需登录 OortCloud。') }}</p>
    <el-alert v-if="categoryError" :title="categoryError" type="warning" :closable="false" show-icon />
    <div v-if="error" class="hub-error"><el-alert :title="error" type="error" :closable="false" show-icon /><el-button @click="load">{{ $tp('重试') }}</el-button></div>
    <div ref="list" v-loading="loading" class="hub-list">
      <el-empty v-if="!loading && !error && !models.length" :description="keyword ? $tp('没有匹配的 Model Hub 模型') : $tp('暂无公开模型')" />
      <div class="hub-grid">
        <article v-for="model in models" :key="model.uid" class="hub-card">
          <ModelHubCover class="hub-cover" :resource="model" :alt="modelName(model)" />
          <div class="hub-card-body">
            <div class="hub-title">
              <el-tag v-if="model.featured === true" size="small" type="warning">{{ $tp('发布者精选') }}</el-tag>
              <h3 :title="modelName(model)">{{ modelName(model) }}</h3>
            </div>
            <p class="hub-meta" :title="[categoryText(model.category), model.author_name].filter(Boolean).join(' · ')">{{ categoryText(model.category) }}<span v-if="model.author_name"> · {{ model.author_name }}</span></p>
            <p class="hub-description" :title="modelText(model.description)">{{ modelText(model.description) || $tp('暂无模型描述') }}</p>
            <p class="hub-file-type">{{ fileType(model.file_path) }}<span v-if="model.file_size"> · {{ formatSize(model.file_size) }}</span><span v-if="!model.repo_owner || !model.repo_name" class="hub-repository-note"> · {{ $tp('尚未建立模型文件空间') }}</span></p>
          </div>
          <div class="hub-actions">
              <el-button v-if="modelText(model.description)" class="description-toggle" link type="primary" @click="descriptionModel = model; descriptionVisible = true">{{ $tp('查看详情') }}</el-button>
            <el-button type="primary" plain size="small" @click="openFiles(model)">{{ $tp('查看文件') }}</el-button>
            <el-tooltip :content="$tp(hasDeviceManifest(model) ? '将校验设备兼容性后下发' : '尚缺少设备兼容格式、类别文件及校验信息')"><el-button size="small" :disabled="!hasDeviceManifest(model) || !devices.length" @click="deployModel = model; deployVisible = true">{{ $tp('下发') }}</el-button></el-tooltip>
          </div>
        </article>
      </div>
    </div>
    <div v-if="total > pageSize" class="hub-footer">
      <el-pagination v-model:current-page="page" :page-size="pageSize" :total="total" :pager-count="5" :disabled="loading" layout="total, prev, pager, next" background @current-change="load" />
    </div>
    <HubDeployDialog v-model="deployVisible" :model="deployModel" :devices="devices" @busy="emit('busy', $event)" @submitted="emit('submitted')" />
    <!-- Keep the model until the close animation ends so the dialog does not flash an empty state. -->
    <el-dialog v-model="descriptionVisible" class="model-description-dialog" :title="modelName(descriptionModel)" width="min(560px, 92vw)" append-to-body @closed="descriptionModel = null">
      <p class="full-model-description">{{ modelText(descriptionModel?.description) }}</p>
      <template #footer><el-button @click="descriptionVisible = false">{{ $tp('关闭') }}</el-button></template>
    </el-dialog>
    <el-dialog v-model="filesVisible" class="locale-dialog locale-dialog--wide" :title="$tp('{value0} · 文件', { value0: modelName(activeModel) })" append-to-body :close-on-click-modal="!downloading" :before-close="closeFiles">
      <div class="file-toolbar"><el-button :disabled="!filePath || fileLoading || downloading" @click="parentDirectory">{{ $tp('上一级') }}</el-button><span>{{ filePath || '/' }}</span></div>
      <div v-if="fileError" class="hub-error"><el-alert :title="fileError" type="error" :closable="false" /><el-button v-if="/登录|身份|401|4004/.test(fileError)" @click="login">{{ $tp('重新登录') }}</el-button></div>
      <el-table v-loading="fileLoading" :data="files" scrollbar-always-on :empty-text="$tp('当前目录没有文件')">
        <el-table-column prop="name" :label="$tp('名称')" min-width="240" show-overflow-tooltip />
        <el-table-column :label="$tp('大小')" width="110"><template #default="{ row }">{{ row.type === 'dir' ? $tp('目录') : formatSize(row.size) }}</template></el-table-column>
        <el-table-column :label="$tp('操作')" width="100"><template #default="{ row }"><el-button link type="primary" :disabled="downloading || fileLoading" @click="row.type === 'dir' ? loadFiles(row.path) : download(row)">{{ row.type === 'dir' ? $tp('打开') : $tp('下载') }}</el-button></template></el-table-column>
      </el-table>
      <template #footer><el-button :disabled="downloading" @click="filesVisible = false">{{ $tp('关闭') }}</el-button></template>
    </el-dialog>
  </section>
</template>

<script setup>
import { currentLocale, translatePhrase as uiText } from '@/i18n'

import { nextTick, onMounted, onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { Search } from '@element-plus/icons-vue'
import ModelHubCover from './ModelHubCover.vue'
import HubDeployDialog from './HubDeployDialog.vue'
import { hasDeviceManifest } from '@/utils/modelHubDeployment.mjs'
import { getPublicHubModels, getHubCategories, getHubFiles, downloadHubFile } from '@/api/modelHubCatalog'
import { getOortCloudSession } from '@/utils/oortCloudSession'
import { isMultiTenantMode, redirectToPlatformLogin } from '@/utils/platformSession'
import { startModelHubLogin } from '@/utils/modelHubAuth'
import { fitGridPageSize } from '@/utils/gridPageSize.mjs'
import englishModels from '@/i18n/modelHub/en.json'
import { translateModelHubText } from '@/utils/modelHubTranslation.mjs'

const translationLoaders = import.meta.glob('../../../i18n/modelHub/*.json', { import: 'default' })
const translations = shallowRef(englishModels)
let translationSequence = 0
watch(currentLocale, async locale => {
  const id = ++translationSequence
  translations.value = englishModels
  const language = locale.split('-')[0]
  const loader = translationLoaders[`../../../i18n/modelHub/${language}.json`]
  if (language === 'zh' || language === 'en' || !loader) return
  try {
    const dictionary = await loader()
    if (id === translationSequence) translations.value = dictionary
  } catch { /* Keep the bundled English fallback when a locale chunk is unavailable. */ }
}, { immediate: true, flush: 'sync' })
const modelText = (value, fallback = '') => translateModelHubText(value, currentLocale.value, translations.value, englishModels, fallback)
const modelName = model => modelText(model?.name, modelText(model?.alias, uiText('未命名模型')))
const categoryText = value => modelText(value, uiText('未分类'))

defineProps({ devices: { type: Array, default: () => [] } })
const emit = defineEmits(['count', 'busy', 'submitted'])
const deployModel = ref(null), deployVisible = ref(false)
const keyword = ref(''), page = ref(1), total = ref(0), models = ref([]), loading = ref(false), error = ref('')
const pageSize = ref(12)
const list = ref(null)
const category = ref(''), categories = ref([]), featuredOnly = ref(false)
const categoryError = ref('')
const descriptionModel = ref(null)
const descriptionVisible = ref(false)
const currentSession = () => getOortCloudSession(isMultiTenantMode() ? 'multi' : 'single')
const activeModel = ref(null), filesVisible = ref(false), files = ref([]), filePath = ref(''), fileError = ref(''), fileLoading = ref(false), downloading = ref(false)
let sequence = 0, fileSequence = 0, timer, fitTimer, cardRow = 0, pageSizeObserver
const formatSize = size => !size ? '-' : size < 1048576 ? `${(size / 1024).toFixed(1)} KB` : `${(size / 1048576).toFixed(1)} MB`
function fileType(path) {
  const ext = String(path || '').split('?')[0].split('.').pop()?.toLowerCase()
  if (['png', 'jpg', 'jpeg', 'gif', 'webp', 'svg'].includes(ext)) return uiText('图片文件，不能部署到设备')
  return ext && ext.length < 12 ? uiText('{value0} 文件', { value0: ext.toUpperCase() }) : uiText('文件类型待确认')
}
function login() {
  if (isMultiTenantMode()) redirectToPlatformLogin()
  else startModelHubLogin()
}
// Size each page to the visible list so a short page leaves no large blank region under the cards.
function fitPageSize() {
  const host = list.value
  if (!host) return false
  const next = fitGridPageSize(host.querySelector('.hub-grid'), { area: host, card: host.querySelector('.hub-card'), row: cardRow || 159, insetY: 18 })
  if (!next || next === pageSize.value) return false
  pageSize.value = next
  page.value = Math.min(page.value, Math.max(1, Math.ceil(total.value / next)))
  return true
}
async function load({ keep = false } = {}) {
  const id = ++sequence
  loading.value = true; error.value = ''
  if (!keep) models.value = []
  fitPageSize()
  try {
    const data = await getPublicHubModels({ page: page.value, size: pageSize.value, keyword: keyword.value.trim(), category: category.value, featured: featuredOnly.value ? true : undefined })
    if (id !== sequence) return
    if (!Array.isArray(data?.list)) throw new Error('Model Hub 列表响应格式不正确')
    models.value = data.list; total.value = Number(data.counts ?? data.count ?? 0)
    if (!keyword.value.trim() && !category.value && !featuredOnly.value) emit('count', total.value)
    // The first page estimates the card height; re-fit once a rendered card can be measured.
    await nextTick()
    if (id !== sequence) return
    const card = list.value?.querySelector('.hub-card')
    if (!card) return
    cardRow = card.getBoundingClientRect().height + 10
    if (fitPageSize()) load({ keep: true })
  } catch (e) { if (id === sequence) error.value = e.message || '加载 Model Hub 失败' }
  finally { if (id === sequence) loading.value = false }
}
function search() { clearTimeout(timer); page.value = 1; load() }
function scheduleSearch() { sequence++; clearTimeout(timer); timer = setTimeout(search, 300) }
function closeFiles(done) { if (!downloading.value) { fileSequence++; done() } }
function sameSession(session) { const now = currentSession(); return now.accessToken === session.accessToken && now.tenantId === session.tenantId }
async function openFiles(model) {
  activeModel.value = model; filePath.value = ''; files.value = []; fileError.value = ''; filesVisible.value = true
  if (!model.repo_owner || !model.repo_name) {
    fileError.value = '该历史模型尚未建立 Gitea 文件空间，暂不支持授权文件下载'
    return
  }
  await loadFiles('')
}
async function loadFiles(path) {
  const id = ++fileSequence
  fileLoading.value = true; fileError.value = ''; files.value = []
  try {
    const data = await getHubFiles({uid:activeModel.value.uid,path,branch:activeModel.value.default_branch || ''})
    if (id !== fileSequence) return
    if (!Array.isArray(data)) throw new Error('模型文件列表响应格式不正确')
    files.value = data.filter(file => ['dir','file'].includes(file.type)); filePath.value = path
  } catch (e) { if (id === fileSequence) fileError.value = e.message || '读取模型文件失败' }
  finally { if (id === fileSequence) fileLoading.value = false }
}
function parentDirectory() { loadFiles(filePath.value.split('/').slice(0,-1).join('/')) }
async function download(file) {
  const session = currentSession()
  if (!session.accessToken) return login()
  downloading.value = true; emit('busy', true)
  try {
    const blob = await downloadHubFile({uid:activeModel.value.uid,path:file.path,branch:activeModel.value.default_branch || ''},session)
    if (!sameSession(session)) throw new Error('登录身份已变更，请重新下载')
    const url = URL.createObjectURL(blob), a = document.createElement('a')
    a.href = url; a.download = String(file.name || 'model-file.bin').replace(/[\\/:*?"<>|]/g, '_'); a.click()
    setTimeout(() => URL.revokeObjectURL(url), 60000)
    ElMessage.success(uiText('文件已下载'))
  } catch (e) { fileError.value = e.message || '下载失败，请重试' }
  finally { downloading.value = false; emit('busy', false) }
}
async function loadCategories() {
  categories.value = []
  categoryError.value = ''
  try {
    const data = await getHubCategories()
    if (Array.isArray(data)) categories.value = data.filter(item => item.category)
  } catch (e) { categoryError.value = e.message || '分类暂不可用，仍可浏览公开模型' }
}
onMounted(() => {
  // Refit after the resize settles and keep the current cards on screen while the fitted page loads.
  pageSizeObserver = new ResizeObserver(() => {
    clearTimeout(fitTimer)
    fitTimer = setTimeout(() => { if (fitPageSize()) load({ keep: true }) }, 250)
  })
  if (list.value) pageSizeObserver.observe(list.value)
  load(); loadCategories()
})
onBeforeUnmount(() => { sequence++; fileSequence++; translationSequence++; clearTimeout(timer); clearTimeout(fitTimer); pageSizeObserver?.disconnect() })
</script>

<style scoped>
.hub-catalog { display: flex; flex-direction: column; flex: 1; min-height: 0; min-width: 0; overflow: hidden; }
.hub-header { display: flex; align-items: center; justify-content: space-between; gap: 32px; flex: none; padding-bottom: 6px; }
.hub-header :deep(.source-tabs) { flex: none; min-width: 0; }
.hub-header :deep(.el-tabs__header) { margin-bottom: 0; }
.hub-toolbar { display: flex; justify-content: flex-end; align-items: center; gap: 12px; flex: 1; min-width: 0; }
.hub-toolbar .el-input { width: 340px; min-width: 0; flex: 1; max-width: 340px; }
.hub-categories { width: 200px; flex: 0 0 200px; }
.hub-toolbar :deep(.el-input__wrapper), .hub-toolbar :deep(.el-select__wrapper) { min-height: 34px; border-radius: 8px; background: #fff; box-shadow: 0 0 0 1px #dfe5ee inset; }
.hub-toolbar :deep(.el-input__wrapper.is-focus), .hub-toolbar :deep(.el-select__wrapper.is-focused) { box-shadow: 0 0 0 1px #307bff inset; }
.hub-note { flex: none; font-size: 12px; color: #7b8799; line-height: 1.8; margin: 4px 0 8px; }
.hub-catalog > .el-alert, .hub-error { flex: none; }
.hub-list { flex: 1; min-height: 0; overflow-y: auto; overflow-x: hidden; overscroll-behavior: contain; scrollbar-gutter: stable; padding: 2px 10px 16px 2px; }
.hub-list::-webkit-scrollbar { width: 8px; }
.hub-list::-webkit-scrollbar-thumb { background: #c4ccd8; border-radius: 4px; }
.hub-list::-webkit-scrollbar-track { background: #edf0f5; }
.hub-grid { display: grid; grid-template-columns: repeat(auto-fill, minmax(min(100%, 280px), 1fr)); gap: 10px; }
.hub-card { min-width: 0; display: grid; grid-template-columns: 58px minmax(0, 1fr); grid-template-areas: "cover body" "actions actions"; align-items: center; gap: 10px 12px; padding: 12px; background: #fff; border-radius: 12px; transition: box-shadow .15s; }
.hub-card:hover { box-shadow: 0 2px 10px #307bff15; }
.hub-cover { grid-area: cover; width: 58px; height: 66px; border-radius: 6px; }
.hub-card-body { grid-area: body; display: flex; flex-direction: column; min-width: 0; }
.hub-title { display: flex; align-items: center; gap: 6px; min-width: 0; margin-bottom: 4px; }
.hub-title .el-tag { flex: none; height: 18px; padding: 0 5px; font-size: 11px; }
.hub-card h3 { font-size: 14px; line-height: 20px; font-weight: 600; color: #26364c; margin: 0; min-width: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.hub-meta { font-size: 11px; line-height: 18px; color: #9098a5; margin: 0 0 3px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.hub-description { font-size: 12px; color: #7c8594; line-height: 20px; margin: 0 0 4px; display: -webkit-box; -webkit-line-clamp: 1; -webkit-box-orient: vertical; overflow: hidden; overflow-wrap: anywhere; }
.hub-file-type { font-size: 11px; line-height: 18px; color: #5f82b0; margin: 0; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.hub-repository-note { color: #b58342; }
.hub-actions { grid-area: actions; display: flex; align-items: center; justify-content: flex-end; gap: 8px; }
.hub-actions .el-button { margin-left: 0; min-height: 28px; padding: 0 12px; border-radius: 7px; }
.hub-actions .description-toggle { margin-right: auto; min-height: 28px; padding: 0; font-size: 12px; }
.hub-actions .el-button.is-disabled { color: #9ba5b3; background: #f8f9fc; border-color: #e9edf3; }
.hub-error { display:flex; align-items:center; gap:12px; margin-bottom:12px; }
.hub-footer { flex: none; display: flex; justify-content: center; padding-top: 12px; background: #f6f8fc; }
.el-pagination { justify-content: center; }
.full-model-description { white-space: pre-wrap; overflow-wrap: anywhere; color: #556479; font-size: 14px; line-height: 1.9; max-height: 50vh; overflow-y: auto; margin: 0; }
.file-toolbar { display:flex; gap:16px; align-items:center; margin-bottom:16px; overflow-wrap:anywhere; }
@media(max-width:1000px){.hub-header{flex-wrap:wrap;gap:8px}.hub-toolbar{flex-basis:100%;justify-content:flex-start;padding-top:0}.hub-toolbar .el-input{max-width:none}}
@media(max-width:540px){.hub-toolbar{flex-wrap:wrap}.hub-toolbar .el-input,.hub-categories{width:100%;flex-basis:100%}.hub-grid{grid-template-columns:minmax(0,1fr)}.el-pagination{flex-wrap:wrap;gap:6px 0}.el-pagination :deep(.el-pagination__total){flex-basis:100%;margin:0;text-align:center}.el-pagination :deep(button),.el-pagination :deep(.el-pager li){min-width:28px;margin:0 2px}}
</style>
