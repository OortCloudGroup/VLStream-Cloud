<template>
  <section class="catalog-shell">
    <header class="catalog-header">
      <el-tabs v-model="section" class="catalog-tabs">
        <el-tab-pane :label="$tp('算法库')" name="library" />
        <el-tab-pane :label="$tp('算法分类')" name="categories" />
      </el-tabs>
      <a class="model-hub" href="https://vls.oortcloudsmart.com/zh/ModelHub/ModelHub" target="_blank" rel="noopener noreferrer" @click.prevent="visitModelHub">
        <el-icon><TopRight /></el-icon> Model Hub
      </a>
    </header>

    <div class="catalog-body" :class="{ 'flat-layout': collapsed && section === 'library' && viewMode === 'flat' }">
      <div v-if="section !== 'library' || !collapsed || viewMode === 'tree'" class="catalog-rail">
        <section v-if="section === 'library' && !collapsed" class="resource-panel">
          <header><strong>{{ $tp('筛选资源') }}</strong>
            <button v-if="algorithmModality || algorithmType" class="reset-filter" @click="filterBy()">{{ $tp('重置') }}</button>
            <el-button link :icon="Fold" :title="$tp('收起筛选')" :aria-label="$tp('收起筛选')" @click="collapsed = true" />
          </header>
          <div v-for="group in MODALITY_GROUPS" :key="group.key" class="resource-group">
            <button class="resource-heading" :aria-pressed="algorithmModality === group.key && !algorithmType" @click="filterBy(group.key)">
              {{ $tp(group.label) }}<small>{{ $tp('全部') }}</small>
            </button>
            <button v-for="item in group.items" :key="item.value" :aria-pressed="algorithmType === item.value" @click="filterBy(group.key, item.value)">{{ $tp(item.shortLabel) }}</button>
          </div>
        </section>
        <aside v-if="section !== 'library' || viewMode !== 'flat'" class="category-aside">
        <h3>{{ $tp('所有分类') }}</h3>
        <el-input v-model="treeKeyword" clearable :placeholder="$tp('搜索分类')" :prefix-icon="Search" />
        <el-tree ref="treeRef" :data="treeData" node-key="id" default-expand-all highlight-current
                 :current-node-key="activeCategoryId === '0' ? ROOT_ID : activeCategoryId" :expand-on-click-node="false" :filter-node-method="filterTree" @node-click="selectCategory">
          <template #default="{ data }">
            <span class="tree-node">
              <span class="node-label"><el-icon><Folder /></el-icon>{{ data.name }}</span>
              <span v-if="section === 'categories' && data.id !== ROOT_ID && !data.catalogReadOnly" class="node-actions" @click.stop>
                <el-button link :icon="Plus" @click="openCreate(data.id)" />
                <el-dropdown trigger="click" @command="command => handleNodeCommand(command, data)">
                  <el-button link :icon="MoreFilled" />
                  <template #dropdown><el-dropdown-menu>
                    <el-dropdown-item command="edit"><el-icon><Edit /></el-icon>{{ $tp('编辑') }}</el-dropdown-item>
                    <el-dropdown-item command="settings"><el-icon><Setting /></el-icon>{{ $tp('设置') }}</el-dropdown-item>
                    <el-dropdown-item command="delete" class="danger-item"><el-icon><Delete /></el-icon>{{ $tp('删除') }}</el-dropdown-item>
                  </el-dropdown-menu></template>
                </el-dropdown>
              </span>
            </span>
          </template>
        </el-tree>
      </aside>
      </div>

      <main class="category-main">
        <el-alert v-if="catalogLoadFailed" :title="$tp('加载分类列表失败')" type="warning" :closable="false" show-icon>
          <el-button link type="primary" @click="loadCatalogOptions">{{ $tp('重试') }}</el-button>
        </el-alert>
        <nav v-if="section === 'library' && viewMode === 'flat' && flatGroups.length" class="flat-navigation" :aria-label="$tp('所有分类')">
          <div class="flat-primary">
            <button type="button" class="flat-pill flat-all" :class="{ active: activeCategoryId === '0' }" :aria-pressed="activeCategoryId === '0'" @click="selectFlat('0')">
              <span class="flat-pill-label">{{ $tp('全部') }}</span>
            </button>
            <button
              v-for="group in compactFlatGroups"
              :key="group.id"
              type="button"
              class="flat-pill flat-parent"
              :class="{
                active: activeCategoryId === group.id,
                'has-active-child': activeFlatGroup?.id === group.id && activeCategoryId !== group.id,
                'has-children': flatChildren(group).length > 0
              }"
              :aria-pressed="activeCategoryId === group.id"
              :title="group.name"
              @click="toggleFlat(group.id)"
            >
              <span class="flat-pill-label">{{ group.name }}</span>
              <span v-if="flatChildren(group).length" class="flat-count">{{ flatChildren(group).length }}</span>
            </button>
          </div>
          <div v-if="activeCompactFlatChildren.length" class="flat-secondary">
            <span class="flat-sub-label">{{ activeFlatGroup.name }}</span>
            <button
              v-for="child in activeCompactFlatChildren"
              :key="child.id"
              type="button"
              class="flat-pill flat-child"
              :class="{ active: activeCategoryId === child.id }"
              :aria-pressed="activeCategoryId === child.id"
              :title="child.name"
              @click="toggleFlat(child.id)"
            >
              <span class="flat-pill-label">{{ child.name }}</span>
            </button>
          </div>
          <div v-if="expandedFlatGroups.length" class="flat-rows">
            <div v-for="group in expandedFlatGroups" :key="group.id" class="flat-row">
              <button
                type="button"
                class="flat-row-parent"
                :class="{
                  active: activeCategoryId === group.id,
                  'has-active-child': activeFlatGroup?.id === group.id && activeCategoryId !== group.id
                }"
                :aria-pressed="activeCategoryId === group.id"
                :title="group.name"
                @click="toggleFlat(group.id)"
              >
                <span class="flat-pill-label">{{ group.name }}</span>
              </button>
              <template v-for="child in flatChildren(group)" :key="child.id">
                <span class="flat-row-sep" aria-hidden="true">/</span>
                <button
                  type="button"
                  class="flat-row-child"
                  :class="{ active: activeCategoryId === child.id }"
                  :aria-pressed="activeCategoryId === child.id"
                  :title="child.name"
                  @click="toggleFlat(child.id)"
                >
                  <span class="flat-pill-label">{{ child.name }}</span>
                </button>
              </template>
            </div>
          </div>
        </nav>

        <div class="toolbar">
          <div class="toolbar-primary">
            <el-button v-if="section === 'library' && collapsed" round :icon="Filter" @click="collapsed = false">{{ $tp('筛选资源') }} · {{ algorithmType || algorithmModality ? 1 : 0 }}</el-button>
            <el-button v-if="section === 'library'" type="primary" round :icon="Plus" @click="emit('add', { categoryId: activeCategoryId, modality: algorithmModality, type: algorithmType })">{{ $tp('新增算法') }}</el-button>
            <template v-else>
              <el-button type="primary" round :icon="Plus" :disabled="selectedCatalogReadOnly" @click="openCreate(activeCategoryId)">{{ $tp('添加分类') }}</el-button>
              <el-button round :icon="Delete" :disabled="!selectedRows.length" @click="removeCategories(selectedRows.map(row => row.id))">{{ $tp('删除') }}</el-button>
            </template>
          </div>
          <el-tag v-if="section === 'library' && activeGroup" closable @close="filterBy()">{{ $tp(activeGroup.shortLabel) }} · {{ $tp(algorithmType ? getCategoryShortLabel(algorithmType) : '全部') }}</el-tag>
          <div class="toolbar-search">
            <el-input v-model="keyword" clearable :placeholder="$tp('搜索')" :prefix-icon="Search"
                      @input="scheduleAlgorithmSearch" @keyup.enter="submitAlgorithmSearch" />
            <el-button link :icon="Upload" :title="$tp('导入功能待定义文件格式')" @click="ElMessage.info('请先定义算法导入文件格式')" />
            <el-dropdown><el-button link :icon="ArrowDown" /><template #dropdown><el-dropdown-menu>
              <el-dropdown-item @click="refreshAll">{{ $tp('刷新') }}</el-dropdown-item>
            </el-dropdown-menu></template></el-dropdown>
          </div>
        </div>

        <template v-if="section === 'library'">
          <el-alert v-if="algorithmLoadFailed" :title="$tp(algorithmLoadFailed === 'modality' ? '服务返回的算法模态与筛选不符，请检查服务版本。' : '加载算法列表失败')" type="error" :closable="false" show-icon>
            <el-button link type="primary" @click="loadAlgorithms">{{ $tp('重试') }}</el-button>
          </el-alert>
          <div v-loading="algorithmsLoading" class="algorithm-grid">
            <article v-for="{ algorithm, photo } in cards" :key="algorithm.id" class="algorithm-card" @click="openCard(algorithm)">
              <div class="algorithm-image">
                <img :src="photo?.src || algorithmCoverUrl(algorithm)" :style="photo?.style" :alt="algorithm.name" loading="lazy" decoding="async" />
                <div v-if="photo" class="campus-cover" aria-hidden="true">
                  <strong>{{ algorithm.name }}</strong>
                  <span lang="en">{{ photo.subtitle }}</span>
                </div>
                <el-dropdown v-if="isAudioAlgorithm(algorithm) || algorithm.catalogSeed || !algorithm.catalogReadOnly" class="card-actions" trigger="click" @command="command => handleAlgorithmCommand(command, algorithm)">
                  <button type="button" @click.stop><el-icon><MoreFilled /></el-icon></button>
                  <template #dropdown><el-dropdown-menu>
                    <el-dropdown-item v-if="guideFor(algorithm)" command="guide">{{ $tp('场景与模型') }}</el-dropdown-item>
                    <el-dropdown-item v-if="guideFor(algorithm) && canImport" command="import">{{ $tp('导入模型') }}</el-dropdown-item>
                    <el-dropdown-item v-if="!algorithm.catalogReadOnly" command="edit">{{ $tp('编辑') }}</el-dropdown-item>
                    <el-dropdown-item v-if="isAudioAlgorithm(algorithm)" command="test">{{ $tp('在线试跑') }}</el-dropdown-item>
                    <el-dropdown-item v-else command="deploy">{{ $tp('下发到摄像机') }}</el-dropdown-item>
                    <el-dropdown-item v-if="!isAudioAlgorithm(algorithm)" command="publish">{{ $tp('发布到 Model Hub') }}</el-dropdown-item>
                    <el-dropdown-item v-if="!algorithm.catalogReadOnly" command="delete" divided>{{ $tp('删除') }}</el-dropdown-item>
                  </el-dropdown-menu></template>
                </el-dropdown>
              </div>
              <div class="algorithm-copy">
                <h4 :title="algorithm.name">{{ algorithm.name }}</h4>
                <div class="algorithm-meta">
                  <small :class="isAudioAlgorithm(algorithm) ? 'audio-tag' : 'video-tag'">{{ $tp(isAudioAlgorithm(algorithm) ? '音频' : '视频') }}</small>
                  <small>{{ $tp(getCategoryLabel(algorithm.category)) }}</small>
                  <small v-if="algorithm.catalogReadOnly" class="readonly">{{ $tp('只读') }}</small>
                </div>
                <p :title="algorithm.description">{{ algorithm.description || $tp('暂无算法描述') }}</p>
                <el-button v-if="isAudioAlgorithm(algorithm)" class="quick-test" type="primary" plain round size="small" @click.stop="emit('test', algorithm)">{{ $tp('在线试跑') }}</el-button>
              </div>
            </article>
            <el-empty v-if="!algorithmsLoading && !algorithmLoadFailed && !algorithms.length" :description="$tp('暂无算法')" />
          </div>
          <el-pagination v-if="algorithmTotal > algorithmPageSize" :current-page="algorithmCurrent"
                         :page-size="algorithmPageSize" :total="algorithmTotal" layout="prev, pager, next"
                         class="algorithm-pagination" @update:current-page="selectAlgorithmPage" />
        </template>

        <el-table v-else v-loading="catalogLoading" :data="visibleRows" row-key="id" highlight-current-row
                  @selection-change="selectedRows = $event" @row-click="row => activeCategoryId = row.id">
          <el-table-column type="selection" :selectable="row => !row.catalogReadOnly" width="52" />
          <el-table-column type="index" :label="$tp('序号')" width="72" />
          <el-table-column prop="name" :label="$tp('名称')" min-width="180" />
          <el-table-column :label="$tp('上级分类')" min-width="180"><template #default="{ row }">{{ categoryName(row.parentId) }}</template></el-table-column>
          <el-table-column :label="$tp('拥有下级')" width="150"><template #default="{ row }">{{ childCount(row.id) }}</template></el-table-column>
          <el-table-column prop="createTime" :label="$tp('创建时间')" min-width="170" />
          <el-table-column :label="$tp('操作')" width="110" align="right"><template #default="{ row }">
            <span v-if="row.catalogReadOnly">{{ $tp('只读') }}</span>
            <template v-else>
              <el-button link type="primary" :icon="Edit" @click.stop="openEdit(row)" />
              <el-button link type="danger" :icon="Delete" @click.stop="removeCategories([row.id])" />
            </template>
          </template></el-table-column>
        </el-table>
      </main>
    </div>

    <el-dialog v-model="guideOpen" :title="campusCard?.name" width="min(470px, 92vw)" append-to-body>
      <div v-if="currentGuide" class="campus-detail">
        <p>{{ campusCard.description }}</p>
        <div><b>{{ $tp('评估模型') }}</b>{{ currentGuide.model ? currentGuide.model + '.zip' : $tp('需提供专用权重') }}</div>
        <div><b>{{ $tp('目标类别') }}</b>{{ currentGuide.labels }}</div>
        <p>{{ $tp('在云端算法配置中绑定相应模型，再打开通行规则，画区域并选择智慧校园告警规则。') }}</p>
        <small>{{ $tp('预置目录不含权重。导入前请核对模型授权和现场效果。摄像机下发另需适配的 OM 文件。') }}</small>
      </div>
      <template #footer>
        <el-button @click="guideOpen = false">{{ $tp('关闭') }}</el-button>
        <el-button v-if="canImport" type="primary" @click="beginImport(campusCard)">{{ $tp('导入模型') }}</el-button>
      </template>
    </el-dialog>
    <ModelImportDialog v-if="canImport" v-model="campusImport" :initial-values="importTarget" />
    <el-dialog v-model="editorOpen" :title="editor.id ? $tp('编辑分类') : $tp('添加分类')" width="480px" append-to-body>
      <el-form ref="formRef" :model="editor" :rules="rules" label-width="90px">
        <el-form-item :label="$tp('分类名称')" prop="name"><el-input v-model="editor.name" maxlength="50" show-word-limit /></el-form-item>
        <el-form-item :label="$tp('上级分类')"><el-tree-select v-model="editor.parentId" :data="parentOptions" node-key="id"
          :props="{ label: 'name', children: 'children' }" check-strictly default-expand-all style="width:100%" /></el-form-item>
        <el-form-item :label="$tp('排序')"><el-input-number v-model="editor.sortOrder" :min="0" :max="9999" /></el-form-item>
        <el-form-item :label="$tp('备注')"><el-input v-model="editor.remark" type="textarea" maxlength="500" show-word-limit /></el-form-item>
      </el-form>
      <template #footer><el-button @click="editorOpen=false">{{ $tp('取消') }}</el-button><el-button type="primary" :loading="saving" @click="saveCategory">{{ $tp('确定') }}</el-button></template>
    </el-dialog>

    <el-dialog v-model="settingsOpen" :title="$tp('设置')" width="620px" append-to-body>
      <div class="view-toggle"><span :class="{active:viewDraft==='tree'}">{{ $tp('树状视图') }}</span><el-switch v-model="viewDraft" active-value="flat" inactive-value="tree" /><span :class="{active:viewDraft==='flat'}">{{ $tp('平铺分类视图') }}</span></div>
      <p class="settings-hint">{{ $tp('树状展示和平铺分类展示示意') }}</p>
      <div class="view-previews">
        <button type="button" :class="{active:viewDraft==='tree'}" @click="viewDraft='tree'"><TreePreview /></button>
        <button type="button" :class="{active:viewDraft==='flat'}" @click="viewDraft='flat'"><FlatPreview /></button>
      </div>
      <template v-if="viewDraft === 'flat' && settingsTarget">
        <el-form label-width="90px" class="flat-settings">
          <el-form-item :label="$tp('上级分类')"><el-input :model-value="settingsTarget.name" disabled /></el-form-item>
          <el-form-item :label="$tp('同级展示')"><el-select v-model="peerDraft" multiple filterable allow-create default-first-option
            :placeholder="$tp('选择分类，或输入名称后按回车创建')" style="width:100%">
            <el-option v-for="child in directChildren(settingsTarget.id)" :key="child.id" :label="child.name" :value="String(child.id)" />
          </el-select><p class="field-hint">{{ $tp('没有可选分类时，可直接输入名称并按 Enter 创建；新分类将作为当前上级分类的下级。') }}</p></el-form-item>
        </el-form>
      </template>
      <template #footer><el-button @click="settingsOpen=false">{{ $tp('取消') }}</el-button><el-button type="primary" :loading="saving" @click="saveSettings">{{ $tp('确定') }}</el-button></template>
    </el-dialog>
  </section>
</template>

<script setup>
import { translatePhrase as uiText } from '@/i18n'

import { computed, h, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { MODALITY_GROUPS, getCategoryLabel, getCategoryShortLabel, isAudioAlgorithm } from '@/utils/algorithmTaxonomy.mjs'
import { Fold, Filter, ArrowDown, Delete, Edit, Folder, MoreFilled, Plus, Search, Setting, TopRight, Upload } from '@element-plus/icons-vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { getPlatformAccessToken } from '@/utils/request'
import { openOortCloudModelHub } from '@/utils/modelHubAuth'
import { algorithmCoverUrl } from '@/utils/algorithmCover'
import { campusGuide, campusPhoto } from '@/utils/campusAlgorithm.mjs'
import { canAccessPage } from '@/utils/menuAccess.mjs'
import { menuPermissions } from '@/utils/menuAccessState'
import ModelImportDialog from '@/components/BusinessAssistant/ModelImportDialog.vue'
import {
  deleteAlgorithm, deleteAlgorithmCatalogCategories, getAlgorithmCatalogCategories, getAlgorithmCatalogPage,
  getAlgorithmCatalogSettings, saveAlgorithmCatalogCategory, saveAlgorithmCatalogSettings
} from '@/api/algorithmManagement'

const emit = defineEmits(['test', 'add', 'edit', 'deploy', 'publish'])
const ROOT_ID = 'root'
const visitModelHub = () => openOortCloudModelHub(
  getPlatformAccessToken(),
  'https://vls.oortcloudsmart.com/zh/ModelHub/ModelHub'
)
const section = ref('library')
const rows = ref([])
const algorithms = ref([])
const algorithmCurrent = ref(1)
const algorithmPageSize = 24
const algorithmTotal = ref(0)
const catalogLoading = ref(false)
const algorithmsLoading = ref(true)
const catalogLoadFailed = ref(false)
const algorithmLoadFailed = ref(false)
const saving = ref(false)
// Repository IDs are Java Long values and must never pass through JS Number.
const activeCategoryId = ref('0')
const keyword = ref('')
const treeKeyword = ref('')
const algorithmType = ref('')
const viewMode = ref('flat')
const treeRef = ref()
const selectedRows = ref([])
const editorOpen = ref(false)
const settingsOpen = ref(false)
const settingsTarget = ref(null)
const viewDraft = ref('flat')
const peerDraft = ref([])
const formRef = ref()
const editor = reactive({ id: null, name: '', parentId: '0', sortOrder: 0, remark: '' })
const rules = { name: [{ required: true, message: '请输入分类名称', trigger: 'blur' }] }
const algorithmModality = ref('')
const collapsed = ref(window.innerWidth < 1200)
const activeGroup = computed(() => MODALITY_GROUPS.find(group => group.key === algorithmModality.value))
const normalizedRows = computed(() => rows.value.map(row => ({ ...row, id: String(row.id), parentId: String(row.parentId || '0') })))
const selectedCatalogReadOnly = computed(() => normalizedRows.value.some(row => row.id === activeCategoryId.value && row.catalogReadOnly))
const directChildren = id => normalizedRows.value.filter(row => row.parentId === String(id))
const nest = parentId => directChildren(parentId).map(row => ({ ...row, children: nest(row.id) }))
const treeData = computed(() => [{ id: ROOT_ID, name: '所有算法', children: nest(0) }])
const parentOptions = computed(() => [{ id: '0', name: '所有算法', children: nest('0') }])
const flatGroups = computed(() => directChildren('0'))
const visibleRows = computed(() => {
  const scopedRows = activeCategoryId.value !== '0' ? descendants(activeCategoryId.value) : normalizedRows.value
  const query = keyword.value.trim().toLowerCase()
  return query ? scopedRows.filter(row => row.name.toLowerCase().includes(query)) : scopedRows
})

watch(treeKeyword, value => treeRef.value?.filter(value))
watch(section, value => {
  cancelAlgorithmLoad()
  selectedRows.value = []
  keyword.value = ''
  if (value === 'library') submitAlgorithmSearch()
})

const filterTree = (value, data) => !value || data.name.toLowerCase().includes(value.toLowerCase())
const categoryName = id => String(id || '0') === '0' ? uiText('所有算法') : normalizedRows.value.find(row => row.id === String(id))?.name || '-'
const childCount = id => directChildren(id).length
const descendants = id => {
  const ids = new Set([String(id)])
  let changed
  do { changed = false; normalizedRows.value.forEach(row => { if (ids.has(row.parentId) && !ids.has(row.id)) { ids.add(row.id); changed = true } }) } while (changed)
  return normalizedRows.value.filter(row => ids.has(row.id))
}
const flatChildren = group => {
  const selected = parseIds(group.flatCategoryIds)
  const children = directChildren(group.id)
  return selected.length ? children.filter(child => selected.includes(String(child.id))) : children
}
const parseIds = value => { try { return Array.isArray(value) ? value.map(String) : JSON.parse(value || '[]').map(String) } catch { return [] } }
const FLAT_ROW_THRESHOLD = 3
const compactFlatGroups = computed(() => flatGroups.value.filter(group => flatChildren(group).length < FLAT_ROW_THRESHOLD))
const expandedFlatGroups = computed(() => flatGroups.value.filter(group => flatChildren(group).length >= FLAT_ROW_THRESHOLD))
const activeFlatGroup = computed(() => {
  if (activeCategoryId.value === '0') return null
  const byId = new Map(normalizedRows.value.map(row => [row.id, row]))
  const seen = new Set()
  let current = byId.get(activeCategoryId.value)
  while (current && current.parentId !== '0' && !seen.has(current.id)) {
    seen.add(current.id)
    current = byId.get(current.parentId)
  }
  return current ? flatGroups.value.find(group => group.id === current.id) || null : null
})
const activeCompactFlatChildren = computed(() => {
  const group = activeFlatGroup.value
  if (!group) return []
  const children = flatChildren(group)
  return children.length > 0 && children.length < FLAT_ROW_THRESHOLD ? children : []
})

let catalogRequest
let algorithmRequest
let searchTimer
const searchDelayMs = 250

async function loadCatalogOptions() {
  catalogRequest?.abort()
  const request = new AbortController()
  catalogRequest = request
  catalogLoading.value = true
  catalogLoadFailed.value = false
  const options = { signal: request.signal, silentError: true, timeout: 15_000 }
  const [categories, settings] = await Promise.allSettled([
    getAlgorithmCatalogCategories(options), getAlgorithmCatalogSettings(options)
  ])
  if (request.signal.aborted) return
  if (categories.status === 'fulfilled' && Array.isArray(categories.value?.data)) rows.value = categories.value.data
  else catalogLoadFailed.value = true
  if (settings.status === 'fulfilled' && ['tree', 'flat'].includes(settings.value?.data)) viewMode.value = settings.value.data
  else catalogLoadFailed.value = true
  catalogLoading.value = false
}

function refreshAll() {
  return Promise.all([loadCatalogOptions(), section.value === 'library' ? loadAlgorithms() : undefined])
}

function cancelAlgorithmLoad() {
  clearTimeout(searchTimer)
  algorithmRequest?.abort()
}

async function loadAlgorithms() {
  cancelAlgorithmLoad()
  const request = new AbortController()
  algorithmRequest = request
  algorithmsLoading.value = true
  algorithmLoadFailed.value = false
  try {
    const response = await getAlgorithmCatalogPage({
      categoryId: activeCategoryId.value === '0' ? undefined : activeCategoryId.value,
      keyword: keyword.value.trim() || undefined,
      modality: algorithmModality.value || undefined,
      type: algorithmType.value || undefined,
      current: algorithmCurrent.value,
      size: algorithmPageSize
    }, { signal: request.signal, silentError: true, timeout: 15_000 })
    if (request.signal.aborted) return
    const total = Number(response?.data?.total)
    const records = response?.data?.records
    if (!Array.isArray(records) || !Number.isSafeInteger(total) || total < 0) throw new Error('Invalid algorithm page')
    if (algorithmModality.value && records.some(row => row?.category &&
      (isAudioAlgorithm(row) ? 'audio' : 'vision') !== algorithmModality.value)) {
      algorithms.value = []
      algorithmTotal.value = 0
      algorithmLoadFailed.value = 'modality'
      return
    }
    const lastPage = Math.max(1, Math.ceil(total / algorithmPageSize))
    if (algorithmCurrent.value > lastPage) {
      algorithmCurrent.value = lastPage
      return await loadAlgorithms()
    }
    algorithms.value = records
    algorithmTotal.value = total
  } catch {
    if (!request.signal.aborted) algorithmLoadFailed.value = true
  } finally {
    if (!request.signal.aborted) algorithmsLoading.value = false
  }
}

function filterBy(modality = '', type = '') {
  const reset = algorithmModality.value === modality && algorithmType.value === type
  algorithmModality.value = reset ? '' : modality
  algorithmType.value = reset ? '' : type
  return submitAlgorithmSearch()
}

function resetAlgorithmSearch() {
  cancelAlgorithmLoad()
  algorithmCurrent.value = 1
  algorithmTotal.value = 0
  algorithms.value = []
  algorithmLoadFailed.value = false
  algorithmsLoading.value = true
}

function scheduleAlgorithmSearch() {
  if (section.value !== 'library') return
  resetAlgorithmSearch()
  searchTimer = setTimeout(loadAlgorithms, searchDelayMs)
}

function submitAlgorithmSearch() {
  if (section.value !== 'library') return
  resetAlgorithmSearch()
  return loadAlgorithms()
}

function selectAlgorithmPage(page) {
  if (algorithmCurrent.value === page) return
  algorithmCurrent.value = page
  algorithms.value = []
  return loadAlgorithms()
}
function selectCategory(data) {
  activeCategoryId.value = data.id === ROOT_ID ? '0' : String(data.id)
  return submitAlgorithmSearch()
}
function selectFlat(id) { activeCategoryId.value = String(id); return submitAlgorithmSearch() }
function resetEditor(parentId) { Object.assign(editor, { id: null, name: '', parentId: String(parentId || '0'), sortOrder: 0, remark: '' }) }
function openCreate(parentId) { resetEditor(parentId === ROOT_ID ? '0' : parentId); editorOpen.value = true }
function openEdit(row) { Object.assign(editor, { id: String(row.id), name: row.name, parentId: String(row.parentId || '0'), sortOrder: row.sortOrder || 0, remark: row.remark || '' }); editorOpen.value = true }
function toggleFlat(id) {
  const target = String(id)
  return selectFlat(activeCategoryId.value === target ? '0' : target)
}
async function saveCategory() {
  if (saving.value || !formRef.value) return
  saving.value = true
  try {
    if (!(await formRef.value.validate().catch(() => false))) return
    await saveAlgorithmCatalogCategory({ ...editor })
    editorOpen.value = false
    ElMessage.success(uiText('分类已保存'))
    await refreshAll()
  } catch { /* The request client already reports save failures. */ }
  finally { saving.value = false }
}
async function removeCategories(ids) {
  try { await ElMessageBox.confirm(uiText('删除后不可恢复，确定删除所选分类吗？'), uiText('删除分类'), { type: 'warning' }) }
  catch { return }
  await deleteAlgorithmCatalogCategories(ids); activeCategoryId.value = '0'; ElMessage.success(uiText('分类已删除')); await refreshAll()
}
function openSettings(row) { settingsTarget.value = row; viewDraft.value = viewMode.value; peerDraft.value = parseIds(row.flatCategoryIds); settingsOpen.value = true }
async function saveSettings() {
  if (saving.value) return
  saving.value = true
  try {
    const targetId = String(settingsTarget.value?.id || '')
    let children = directChildren(targetId)
    const candidates = [...new Set(peerDraft.value.map(value => String(value).trim()))].filter(Boolean)
    let categoryCreated = false
    for (const candidate of candidates) {
      if (!candidate) continue
      const existing = children.find(child => child.id === candidate || child.name.toLowerCase() === candidate.toLowerCase())
      if (!existing) {
        await saveAlgorithmCatalogCategory({ name: candidate, parentId: targetId, sortOrder: children.length })
        categoryCreated = true
      }
    }
    if (categoryCreated) {
      const categoryResponse = await getAlgorithmCatalogCategories()
      rows.value = categoryResponse.data || []
      children = directChildren(targetId)
    }
    const resolvedPeerIds = candidates.map(candidate => children.find(child => child.id === candidate || child.name.toLowerCase() === candidate.toLowerCase())?.id).filter(Boolean)
    if (resolvedPeerIds.length !== candidates.length) throw new Error('部分分类创建后未能读取，请刷新后重试')
    await saveAlgorithmCatalogSettings({ viewMode: viewDraft.value, repositoryId: targetId, peerIds: resolvedPeerIds })
    viewMode.value = viewDraft.value
    settingsOpen.value = false
    ElMessage.success(uiText('设置已保存'))
    await refreshAll()
  }
  finally { saving.value = false }
}
function handleNodeCommand(command, row) { if (command === 'edit') openEdit(row); if (command === 'settings') openSettings(row); if (command === 'delete') removeCategories([row.id]) }
const canImport = computed(() => canAccessPage('/algorithm-model', menuPermissions.value))
const guideOpen = ref(false)
const campusCard = ref(null)
const campusImport = ref(false)
const importTarget = ref({})
const guideFor = algorithm => campusGuide(algorithm, algorithm?.catalogName || categoryName(algorithm?.repositoryId))
const cards = computed(() => algorithms.value.map(algorithm => ({
  algorithm,
  photo: campusPhoto(algorithm, algorithm.catalogName || categoryName(algorithm.repositoryId))
})))
const currentGuide = computed(() => guideFor(campusCard.value))
function openCard(algorithm) {
  if (algorithm.catalogReadOnly && isAudioAlgorithm(algorithm)) return emit('test', algorithm)
  return handleAlgorithmCommand(guideFor(algorithm) ? 'guide' : 'edit', algorithm)
}
function beginImport(algorithm) {
  if (!canImport.value || !guideFor(algorithm)) return
  guideOpen.value = false
  importTarget.value = { algorithmId: String(algorithm.id), algorithmName: algorithm.name, annotationType: 'object_detection', name: algorithm.name }
  campusImport.value = true
}
async function handleAlgorithmCommand(command, algorithm) {
  if (command === 'guide' && guideFor(algorithm)) {
    campusCard.value = algorithm
    guideOpen.value = true
    return
  }
  if (command === 'import') return beginImport(algorithm)
  if (isAudioAlgorithm(algorithm) && command === 'test') return emit('test', algorithm)
  if (command === 'deploy' || command === 'publish') {
    if (!isAudioAlgorithm(algorithm) && (algorithm.catalogSeed || !algorithm.catalogReadOnly)) emit(command, algorithm)
    return
  }
  if (algorithm.catalogReadOnly) return
  if (command === 'edit') emit('edit', algorithm)
  if (command === 'delete') {
    try { await ElMessageBox.confirm(uiText('确定删除算法“{value0}”吗？', { value0: algorithm.name }), uiText('删除算法'), { type: 'warning' }) }
    catch { return }
    await deleteAlgorithm(algorithm.id); ElMessage.success(uiText('算法已删除')); await loadAlgorithms()
  }
}
const TreePreview = { render: () => h('div', { class: 'mini tree-mini' }, ['▾  所有算法', h('br'), '　▾  基础算法', h('br'), '　　　回归分析', h('br'), '　　　居正运算']) }
const FlatPreview = { render: () => h('div', { class: 'mini flat-mini' }, ['基础算法　/ 回归分析　/ 居正运算', h('br'), '智慧水利　/ 水位测量预测　/ 水量统计']) }
onMounted(refreshAll)
onBeforeUnmount(() => {
  catalogRequest?.abort()
  cancelAlgorithmLoad()
})
defineExpose({ refreshAll })
</script>

<style scoped>
.catalog-shell{height:100%;min-height:0;display:flex;flex-direction:column;overflow:hidden;background:#fff;border-radius:16px;color:#1f2533}.catalog-header{height:56px;flex-shrink:0;border-bottom:1px solid #eef1f6;display:flex;align-items:flex-end;justify-content:space-between;padding:0 20px}.catalog-tabs{width:220px}.catalog-tabs :deep(.el-tabs__header){margin:0}.model-hub{height:55px;display:flex;gap:6px;align-items:center;color:var(--el-color-primary);font-weight:500;text-decoration:none}.model-hub:hover{color:var(--el-color-primary-dark-2)}.catalog-body{display:grid;grid-template-columns:280px minmax(0,1fr);flex:1;min-height:0;overflow:hidden}.catalog-body.flat-layout{grid-template-columns:minmax(0,1fr)}.category-aside{min-height:0;padding:20px;border-right:1px solid #eef0f4;overflow-y:auto}.category-aside h3{font-size:16px;margin:0 0 16px;padding-left:9px;border-left:3px solid var(--el-color-primary);font-weight:600}.category-aside .el-input{margin-bottom:14px}.tree-node{width:100%;display:flex;align-items:center;justify-content:space-between;min-width:0}.node-label{display:flex;align-items:center;gap:8px;overflow:hidden;text-overflow:ellipsis}.node-label .el-icon{color:var(--el-color-primary-light-3)}.node-actions{display:flex;opacity:0}.tree-node:hover .node-actions{opacity:1}.node-actions .el-button{margin:0;padding:2px}.category-main{min-width:0;min-height:0;padding:20px;overflow-y:auto}.toolbar{display:flex;justify-content:space-between;gap:20px;margin-bottom:18px}.toolbar-primary{flex-shrink:0}.toolbar-search{display:flex;align-items:center;gap:8px}.toolbar-search .el-input{width:340px}.type-pills{display:flex;gap:22px;border-bottom:1px solid #edf0f5;margin-bottom:20px}.type-pills .el-button{padding:10px 0 12px;color:#7a808b;border-radius:0}.type-pills .active{color:var(--el-color-primary);border-bottom:2px solid var(--el-color-primary)}.algorithm-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(235px,1fr));gap:20px;align-items:start}.algorithm-card{border:1px solid #e8ebf2;border-radius:14px;overflow:hidden;box-shadow:0 1px 2px rgb(23 34 64 / 4%);background:#fff;transition:transform .25s cubic-bezier(.2,0,0,1),box-shadow .25s cubic-bezier(.2,0,0,1),border-color .25s ease}.algorithm-card:hover{transform:translateY(-3px);border-color:#d6def5;box-shadow:0 2px 4px rgb(23 34 64 / 4%),0 16px 32px -16px rgb(26 83 255 / 28%)}.algorithm-image{height:148px;position:relative;overflow:hidden;background:#e8eeff}.algorithm-image img{display:block;width:100%;height:100%;object-fit:cover;transition:transform .5s cubic-bezier(.2,0,0,1)}.algorithm-card:hover .algorithm-image img{transform:scale(1.04)}.card-actions{position:absolute;right:10px;top:10px}.card-actions button{border:0;width:30px;height:30px;border-radius:9px;background:rgb(255 255 255 / 86%);backdrop-filter:blur(6px);color:#475066;cursor:pointer;display:flex;align-items:center;justify-content:center;box-shadow:0 2px 6px rgb(23 34 64 / 12%);transition:background .18s ease,transform .18s ease}.card-actions button:hover{background:#fff;transform:scale(1.06)}.algorithm-copy{padding:14px 16px 16px;cursor:pointer}.algorithm-copy h4{margin:0 0 8px;font-size:15px;font-weight:600;line-height:1.45;color:#1f2533}.algorithm-copy small{display:inline-block;margin-inline-start:4px;padding:0 7px;border-radius:6px;background:#eef2ff;font-size:12px;line-height:20px;color:#3f5bd9;font-weight:500;vertical-align:1px}.algorithm-copy p{height:36px;margin:0;color:#7a8399;font-size:13px;line-height:18px;overflow:hidden}.view-toggle{display:flex;align-items:center;gap:12px}.view-toggle span{color:#8a919d}.view-toggle span.active{color:var(--el-color-primary)}.settings-hint{color:#a1a7b1;font-size:13px}.view-previews{display:grid;grid-template-columns:1fr 1fr;gap:18px}.view-previews button{height:145px;background:white;border:2px solid transparent;border-radius:7px;padding:12px;text-align:left}.view-previews button.active{border-color:var(--el-color-primary)}.mini{height:100%;border-radius:5px;background:#f5f7fb;color:#aab4c6;line-height:25px;padding:12px}.flat-settings{margin-top:20px}.field-hint{width:100%;margin:6px 0 0;color:#9299a3;font-size:12px;line-height:18px}.danger-item{color:#f56c6c}@media(max-width:1000px){.catalog-body:not(.flat-layout){grid-template-columns:220px 1fr}.toolbar{flex-direction:column}.toolbar-search .el-input{width:min(340px,80%)}}
.flat-navigation { display: flex; flex-direction: column; gap: 10px; margin: 0 0 16px; padding: 12px 14px; border: 1px solid #e6ebf5; border-radius: 12px; background: #f8faff; }
.flat-primary { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.flat-pill { display: inline-flex; align-items: center; gap: 6px; height: 30px; max-width: 100%; padding: 0 12px; border: 1px solid #e3e8f2; border-radius: 999px; background: #fff; color: #475467; font: inherit; font-size: 13px; font-weight: 500; line-height: 1; cursor: pointer; transition: border-color 0.18s ease, background-color 0.18s ease, color 0.18s ease; }
.flat-pill:hover { border-color: #b5c8ff; color: var(--el-color-primary); }
.flat-pill:focus-visible { outline: 2px solid var(--el-color-primary); outline-offset: 2px; }
.flat-pill.active { border-color: var(--el-color-primary); background: var(--el-color-primary); color: #fff; }
.flat-pill-label { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; max-width: 240px; }
.flat-parent.has-children { padding-right: 6px; }
.flat-parent.has-active-child { border-color: #b5c8ff; background: #eef3ff; color: var(--el-color-primary); font-weight: 600; }
.flat-count { min-width: 18px; height: 18px; padding: 0 5px; box-sizing: border-box; display: inline-flex; align-items: center; justify-content: center; border-radius: 999px; background: #f0f3f9; color: #64748b; font-size: 11px; font-weight: 600; font-variant-numeric: tabular-nums; }
.flat-parent.active .flat-count { background: rgba(255, 255, 255, 0.22); color: #fff; }
.flat-parent.has-active-child .flat-count { background: #dce7ff; color: var(--el-color-primary); }
.flat-secondary { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; padding-top: 10px; border-top: 1px dashed #e2e8f4; }
.flat-sub-label { display: inline-flex; align-items: center; gap: 6px; margin-right: 2px; color: #64748b; font-size: 12px; font-weight: 500; white-space: nowrap; }
.flat-sub-label::before { content: ''; width: 3px; height: 12px; border-radius: 2px; background: var(--el-color-primary); }
.flat-child { height: 28px; padding: 0 11px; font-size: 12px; }
.flat-rows { display: flex; flex-direction: column; gap: 8px; padding-top: 10px; border-top: 1px dashed #e2e8f4; }
.flat-row { display: flex; align-items: center; flex-wrap: wrap; gap: 6px 4px; min-height: 28px; }
.flat-row-parent { display: inline-flex; align-items: center; gap: 7px; height: 28px; max-width: 100%; padding: 0 10px 0 8px; border: 0; border-radius: 7px; background: transparent; color: #1f2533; font: inherit; font-size: 13px; font-weight: 600; line-height: 1; cursor: pointer; transition: background-color 0.18s ease, color 0.18s ease; }
.flat-row-parent::before { content: ''; flex: none; width: 3px; height: 13px; border-radius: 2px; background: var(--el-color-primary); }
.flat-row-parent:hover { background: #eef3ff; color: var(--el-color-primary); }
.flat-row-parent:focus-visible, .flat-row-child:focus-visible { outline: 2px solid var(--el-color-primary); outline-offset: 2px; }
.flat-row-parent.has-active-child { background: #eef3ff; color: var(--el-color-primary); }
.flat-row-parent.active { background: var(--el-color-primary); color: #fff; }
.flat-row-parent.active::before { background: rgba(255, 255, 255, 0.78); }
.flat-row-sep { color: #cbd5e1; font-size: 12px; user-select: none; padding: 0 2px; }
.flat-row-child { display: inline-flex; align-items: center; height: 26px; max-width: 100%; padding: 0 9px; border: 0; border-radius: 6px; background: transparent; color: #526482; font: inherit; font-size: 13px; font-weight: 500; line-height: 1; cursor: pointer; transition: background-color 0.18s ease, color 0.18s ease; }
.flat-row-child:hover { background: #eef3ff; color: var(--el-color-primary); }
.flat-row-child.active { background: var(--el-color-primary); color: #fff; }
@media (prefers-reduced-motion: reduce) { .flat-pill, .flat-row-parent, .flat-row-child { transition: none; } }
.algorithm-grid{grid-template-columns:repeat(auto-fill,minmax(215px,1fr));min-height:120px;align-items:stretch}
.algorithm-card{display:flex;flex-direction:column}
.algorithm-copy{flex:1;display:flex;flex-direction:column}
.algorithm-copy h4{display:block;overflow:hidden;white-space:nowrap;text-overflow:ellipsis;min-height:0;margin-bottom:6px}
.algorithm-meta{display:flex;flex-wrap:wrap;gap:6px;margin-bottom:8px}
.algorithm-meta small{margin:0}
.algorithm-meta small.readonly{background:#f2f4f7;color:#667085}
.algorithm-copy p{height:auto;display:-webkit-box;-webkit-box-orient:vertical;-webkit-line-clamp:1;overflow:hidden}
.algorithm-grid :deep(.el-empty){grid-column:1 / -1}
.algorithm-pagination{display:flex;justify-content:flex-end;margin-top:20px}
.catalog-body { grid-template-columns: clamp(232px, 16.75vw, 268px) minmax(0, 1fr); transition:grid-template-columns .2s }
.catalog-rail { overflow:auto; min-height:0; padding:16px 0 16px 12px }
.resource-panel, .catalog-rail .category-aside { background:#fff; border:1px solid #e6ebf5; border-radius:16px; padding:20px 16px }
.resource-panel + .category-aside { margin-top:14px }
.resource-panel header, .resource-heading { display:flex; align-items:center; justify-content:space-between }
.reset-filter { color:var(--el-color-primary); border:0; background:none; cursor:pointer; margin-right:8px }
.resource-panel strong { margin-right:auto; color:#1f2533; font-size:17px }
.resource-group { margin-top:22px; display:grid; grid-template-columns:repeat(2,minmax(0,1fr)); gap:8px }
.resource-group button { cursor:pointer; font:inherit; font-size:13px; min-height:39px; color:#475875; border-radius:10px; border:1px solid #e5eaf3; background:#f7f9fc; padding:5px 2px; overflow-wrap:anywhere }
.resource-group .resource-heading { grid-column:1/-1; font-size:14px; font-weight:600; color:#354362; background:white; border-color:transparent; min-height:30px }
.resource-heading small { font-size:12px; color:#73819a; font-weight:400 }
.resource-group button:hover, .resource-group button[aria-pressed=true] { color:var(--el-color-primary); background:#eef3ff; border-color:#acc5ff }
.resource-heading[aria-pressed=true] small { background:var(--el-color-primary); color:white; border-radius:10px; padding:2px 4px }
.toolbar, .toolbar-primary { display:flex; flex-wrap:wrap; align-items:center; gap:8px }
.toolbar-primary .el-button { margin:0 }
.toolbar-search { margin-left:auto; max-width:100% }
.algorithm-card { min-width:0; cursor:pointer }
.campus-cover { position:absolute; inset:0; display:flex; flex-direction:column; justify-content:flex-end; padding:0 5% 6px; color:#fff; pointer-events:none; text-shadow:0 1px 3px #0c173e; background:linear-gradient(180deg,rgba(14,29,73,.08) 35%,rgba(10,23,69,.18) 50%,rgba(10,23,69,.87) 100%) }
.campus-cover strong { font-size:14px; font-weight:700; letter-spacing:.04em; line-height:1.45 }
.campus-cover span { font:600 7px/1.4 Arial, sans-serif }
.campus-cover::after { content:''; height:2px; width:34px; margin-top:4px; background:linear-gradient(90deg,#fff 0 66%,transparent 66% 74%,#33ded1 74%) }
.campus-detail { display:grid; gap:14px; line-height:1.65; overflow-wrap:anywhere }
.campus-detail p { margin:0 }
.campus-detail b { display:inline-block; margin-inline-end:15px; color:var(--el-text-color-primary) }
.campus-detail small { color:var(--el-text-color-secondary); font-size:13px }
.algorithm-meta small.audio-tag { color:#00786c; background:#dbf7f1 }
.algorithm-meta small.video-tag { color:#466293; background:#edf3fc }
.quick-test { align-self:flex-start; margin-top:10px }
@media(max-width:1400px){ .resource-panel{padding:16px 11px} .catalog-rail{padding-left:8px} .resource-group{margin-top:16px} }
@media(max-width:760px){ .catalog-body:not(.flat-layout){grid-template-columns:minmax(0,1fr);overflow:auto;display:block} .catalog-rail{padding:8px} }
</style>
