import { getDefaultFormats, isAudioAlgorithm } from '../src/utils/algorithmTaxonomy.mjs'
import assert from 'node:assert/strict'
import { test } from 'node:test'
import { readFileSync } from 'node:fs'
import * as Vue from 'vue'
import { parse, compileTemplate } from 'vue/compiler-sfc'
import { renderToString } from '@vue/server-renderer'
import { algorithmRepositoryOptions } from '../src/utils/algorithmRepositoryOptions.mjs'
import { campusGuide, campusPhoto } from '../src/utils/campusAlgorithm.mjs'

test('campus guidance covers every initialized detection and only links known evaluation packages', () => {
 const base = new URL('../../../', import.meta.url)
 const sql = readFileSync(new URL('VLStream-Cloud-Backend-Server/vls-stream/ruoyi-admin/src/main/resources/db/migration/V1_2_0_094__smart_campus_safety_algorithms.sql', base), 'utf8')
 const models = JSON.parse(readFileSync(new URL('tools/campus/models.json', base), 'utf8'))
 const names = [...sql.matchAll(/SELECT '([^']+)'(?: AS name)?, 'detect'/g)].map(match => match[1])
 assert.equal(names.length, 27)
 const missing = [...sql.matchAll(/SELECT '([^']+)', 'detect', '[^']+', NULL/g)].map(match => match[1])
 assert.equal(missing.length, 13)
 const images = new Set()
 const official = { category: 'detect', catalogSeed: true, catalogName: '智慧校园' }
 for (const name of [...names, '异常聚集', '烟火检测', '人员徘徊']) {
  const item = { ...official, name }
  const guide = campusGuide(item)
  assert.ok(guide, name)
  const photo = campusPhoto(item)
  if (missing.includes(name)) {
   assert.ok(photo?.subtitle, name)
   assert.equal(campusPhoto({ ...item, catalogName: undefined }, '智慧校园'), photo)
   images.add(readFileSync(new URL(photo.src)).toString('base64'))
  } else assert.equal(photo, undefined)
  for (const override of [{ imageUrl: '/custom.png' }, { imagePreviewUrl: '/preview.png' },
   { catalogSeed: false }, { catalogName: '智慧工地' }, { category: 'speechWakeup' }]) {
   assert.equal(campusPhoto({ ...item, ...override }), undefined)
  }
  if (name === '未穿厨师服') assert.equal(guide.model, '')
  else for (const label of guide.labels.split(' / ')) assert.ok(Object.values(models[guide.model].targets).includes(label), name)
  assert.equal(campusGuide({ ...item, catalogName: '智慧工地' }), undefined)
  assert.equal(campusGuide({ ...item, catalogSeed: false }), undefined)
 }
 assert.equal(images.size, 13)
})

test('repository selector preserves long IDs and nested category membership', () => {
 const id = '2122225251566968834'
 const result = algorithmRepositoryOptions([{id,name:'库',parentId:'0',status:1},{id:'2122225251566968835',parentId:id,name:'下级',status:1}])
 assert.equal(result[0].id,id)
 assert.equal(result[0].children[0].parentId,id)
 assert.equal(result[0].disabled,false)
})
test('disabled catalogs stay visible but cannot be assigned', () => {
 assert.equal(algorithmRepositoryOptions([{id:'1',name:'停用',status:0}])[0].disabled,true)
})
test('empty, orphaned and cyclic catalogs do not lose nodes or recurse forever', () => {
 assert.deepEqual(algorithmRepositoryOptions(null),[])
 assert.equal(algorithmRepositoryOptions([{id:'1',parentId:'missing'}]).length,1)
 assert.equal(algorithmRepositoryOptions([{id:'1',parentId:'2'},{id:'2',parentId:'1'}]).length,2)
})
test('catalog selection has accessible selected styles', () => {
 const source=readFileSync(new URL('../src/views/AlgorithmWarehouse/components/AlgorithmCatalogView.vue',import.meta.url),'utf8')
 assert.match(source, /active: activeCategoryId === group.id/)
 assert.match(source, /active: activeCategoryId === child.id/)
 assert.match(source, /aria-pressed/)
})
test('algorithm editor loads authorized catalogs and submits repositoryId', () => {
 const source=readFileSync(new URL('../src/views/AlgorithmWarehouse/AlgorithmManagement.vue',import.meta.url),'utf8')
 assert.match(source, /getAlgorithmCatalogCategories\(\)/)
 assert.match(source, /el-tree-select v-model="algorithmEditForm.repositoryId"/)
 assert.match(source, /repositoryId: algorithmEditForm.value.repositoryId/)
 assert.match(source, /repositoryId: normalizeRepositoryId\(algorithm.repositoryId\)/)
})

test('disabled ancestor prevents assignment to an enabled child', () => {
 const result=algorithmRepositoryOptions([{id:'1',status:0},{id:'2',parentId:'1',status:1}])
 assert.equal(result[0].children[0].disabled,true)
})

test('tree and flat navigation share selected category and catalog filtering API', () => {
 const source=readFileSync(new URL('../src/views/AlgorithmWarehouse/components/AlgorithmCatalogView.vue',import.meta.url),'utf8')
 assert.match(source, /@node-click="selectCategory"/)
 assert.match(source, /activeCategoryId.value = data.id === ROOT_ID \? '0' : String\(data.id\)\s*return submitAlgorithmSearch\(\)/)
 assert.match(source, /activeCategoryId.value = String\(id\); return submitAlgorithmSearch\(\)/)
 assert.match(source, /getAlgorithmCatalogPage\(\{\s*categoryId: activeCategoryId.value === '0' \? undefined : activeCategoryId.value/)
})
import { runInNewContext } from 'node:vm'

test('preset cards can dispatch and publish without allowing edits or deletion', async () => {
 const source = readFileSync(new URL('../src/views/AlgorithmWarehouse/components/AlgorithmCatalogView.vue', import.meta.url), 'utf8')
 const handler = source.slice(source.indexOf('async function handleAlgorithmCommand('), source.indexOf('const TreePreview'))
 const actions = []
 const runCommand = runInNewContext(handler + '\nhandleAlgorithmCommand', {
  isAudioAlgorithm,
  emit: command => actions.push(command),
  ElMessageBox: { confirm: () => assert.fail('read-only algorithms must not prompt for deletion') }
 })
 const preset = { id: '1', catalogSeed: true, catalogReadOnly: true }
 const foreign = { id: '2', catalogSeed: false, catalogReadOnly: true }
 for (const command of ['edit', 'deploy', 'publish', 'delete']) {
  await runCommand(command, preset)
  await runCommand(command, foreign)
 }
 await runCommand('edit', { id: '3', catalogReadOnly: false })
 for (const command of ['test', 'deploy', 'publish', 'edit', 'delete']) await runCommand(command, { ...preset, category: 'speechTranslation' })
 assert.deepEqual(actions, ['deploy', 'publish', 'edit', 'test'])
})

function reviewGuard(source) {
 const usable = source.slice(source.indexOf('const isUsable ='), source.indexOf('const availableLlmProviders ='))
 return usable + source.slice(source.indexOf('function reviewValid()'), source.indexOf('const handleAlgorithmAddConfirm ='))
}

test('algorithm review accepts an authorized free vision provider and blocks a revoked grant', () => {
 const source = readFileSync(new URL('../src/views/AlgorithmWarehouse/AlgorithmManagement.vue', import.meta.url), 'utf8')
 const provider = {id:'-1', enabled:true, systemProvider:true, visionProvider:true, apiKeyConfigured:true, authorized:true}
 const warnings = []
 const valid = runInNewContext(reviewGuard(source)+'\nreviewValid', {
  audioForm:{value:false},llmReviewConfigLoaded:{value:true},llmReviewForm:{value:{enabled:true,providerId:'-1'}},
  selectedLlmProvider:{value:provider},ElMessage:{warning:msg=>warnings.push(msg)},uiText:x=>x
 })
 assert.equal(valid(),true)
 provider.authorized = false
 assert.equal(valid(),false)
 assert.equal(warnings.length,1)
})

for (const loaded of [false, true]) {
 test(`algorithm save ${loaded ? 'saves loaded review' : 'preserves unloaded review without a write'}`, async () => {
  const source=readFileSync(new URL('../src/views/AlgorithmWarehouse/AlgorithmManagement.vue',import.meta.url),'utf8')
  const start=source.indexOf('const handleAlgorithmEditConfirm = async () => {')
  const end=source.indexOf('const handleAlgorithmEditCancel =',start)
  const calls=[]
  const context={
   getDefaultFormats, audioForm: { value: false }, suggesting: {value:false},
   imageUploading:{value:false},algorithmEditFormRef:{value:{validate:async()=>{}}},submitting:{value:false},
   algorithmEditForm:{value:{repositoryId:'2',name:'fire',imageUrl:''}},editingAlgorithm:{value:{id:'9007199254740993'}},
   updateAlgorithm:async(id,data)=>{calls.push(['algorithm',id,data.repositoryId]);return {code:200}},
   catalogRef:{value:{refreshAll:async()=>calls.push(['refresh'])}},llmReviewConfigLoaded:{value:loaded},
   llmReviewForm:{value:{enabled:false}},saveAlgorithmLlmReviewConfig:async(id)=>{calls.push(['review',id]);return {code:200}},
   ElMessage:{success:()=>{},error:message=>{throw new Error(message)}},uiText:x=>x,
   showAlgorithmEditDialog:{value:true},loadAlgorithmsByRepository:async()=>{},console
  }
  await runInNewContext(reviewGuard(source)+source.slice(start,end)+'\nhandleAlgorithmEditConfirm()',context)
  assert.equal(calls.filter(call=>call[0]==='algorithm').length,1)
  assert.equal(calls.filter(call=>call[0]==='review').length,loaded?1:0)
  assert.equal(calls[0][1],'9007199254740993')
  assert.equal(calls[0][2],'2')
  assert.equal(context.showAlgorithmEditDialog.value,false)
 })
}

for (const isSystem of ['YES', 'NO']) {
 test(`create ${isSystem} forwards cover and review and omits hidden draft paths`, async () => {
  const source = readFileSync(new URL('../src/views/AlgorithmWarehouse/AlgorithmManagement.vue', import.meta.url), 'utf8')
  const handler = reviewGuard(source) + source.slice(source.indexOf('const handleAlgorithmAddConfirm ='), source.indexOf('const handleAlgorithmEditConfirm ='))
  const pendingCover = { name: 'cover.png' }
  const review = { enabled: true, providerId: '-1', promptTemplate: '排除灯光和反射' }
  const calls = []
  const context = {
   getDefaultFormats, audioForm: { value: false }, suggesting: {value:false},
   imageUploading: {value:false}, submitting: {value:false}, draftGeneration: {value:null}, algorithmEditFormRef: {value:{validate:async () => {}}},
   algorithmEditForm: {value:{name:'fire', repositoryId:'100', isSystem, ptModelFilePath:'/models/base.pt', onnxModelFilePath:'/models/base.onnx'}},
   pendingCover: {value:pendingCover}, llmReviewForm: {value:review}, showAlgorithmEditDialog: {value:true},
   llmReviewConfigLoaded: {value:true},
   selectedLlmProvider: {value:{id:'-1',enabled:true,systemProvider:true,visionProvider:true,apiKeyConfigured:true,authorized:true}},
   createAlgorithm: async (...args) => { calls.push(args); return {code:200} },
   loadAlgorithmsByRepository: async () => {}, catalogRef:{value:null}, uiText:key => key,
   ElMessage: {success:() => {}, error:message => assert.fail(message)}
  }
  await runInNewContext(handler + '\nhandleAlgorithmAddConfirm()', context)
  assert.equal(calls.length, 1)
  const [data, file, config] = calls[0]
  assert.equal(data.isSystem, isSystem)
  assert.equal(data.ptModelFilePath, isSystem === 'NO' ? '/models/base.pt' : '')
  assert.equal(data.onnxModelFilePath, isSystem === 'NO' ? '/models/base.onnx' : '')
  assert.equal(file, pendingCover)
  assert.equal(config, review)
  assert.equal(context.showAlgorithmEditDialog.value, false)
 })
}

test('hybrid flat navigation splits <3 vs >=3 sub-libraries, avoids duplicate secondary bars, and toggles back to All', () => {
 const source = readFileSync(new URL('../src/views/AlgorithmWarehouse/components/AlgorithmCatalogView.vue', import.meta.url), 'utf8')
 assert.match(source, /@click="selectFlat\('0'\)"/)
 assert.match(source, /@click="toggleFlat\(group\.id\)"/)
 assert.match(source, /@click="toggleFlat\(child\.id\)"/)
 const helperStart = source.indexOf('const FLAT_ROW_THRESHOLD = 3')
 const helperEnd = source.indexOf('let catalogRequest', helperStart)
 const toggleStart = source.indexOf('function toggleFlat(id) {')
 const toggleEnd = source.indexOf('}', toggleStart) + 1
 const ref = value => ({ value })
 const activeCategoryId = ref('0')
 const normalizedRows = ref([
  { id: '1', name: '零子库', parentId: '0' },
  { id: '2', name: '单子库', parentId: '0' },
  { id: '21', name: '子项A', parentId: '2' },
  { id: '3', name: '双子库', parentId: '0' },
  { id: '31', name: '子项B1', parentId: '3' },
  { id: '32', name: '子项B2', parentId: '3' },
  { id: '4', name: '多子库', parentId: '0' },
  { id: '41', name: '子项C1', parentId: '4' },
  { id: '42', name: '子项C2', parentId: '4' },
  { id: '43', name: '子项C3', parentId: '4' }
 ])
 const flatGroups = ref(normalizedRows.value.filter(row => row.parentId === '0'))
 const flatChildren = group => normalizedRows.value.filter(row => row.parentId === group.id)
 const selected = []
 const ctx = {
  computed: fn => ({ get value() { return fn() } }),
  activeCategoryId,
  normalizedRows,
  flatGroups,
  flatChildren,
  selectFlat: id => { activeCategoryId.value = String(id); selected.push(String(id)) }
 }
 const helpers = runInNewContext(
  `${source.slice(helperStart, helperEnd)}\n${source.slice(toggleStart, toggleEnd)}\n({ FLAT_ROW_THRESHOLD, compactFlatGroups, expandedFlatGroups, activeFlatGroup, activeCompactFlatChildren, toggleFlat })`,
  ctx
 )
 assert.equal(helpers.FLAT_ROW_THRESHOLD, 3)
 assert.deepEqual(helpers.compactFlatGroups.value.map(g => g.id), ['1', '2', '3'])
 assert.deepEqual(helpers.expandedFlatGroups.value.map(g => g.id), ['4'])
 assert.equal(helpers.activeFlatGroup.value, null)
 assert.equal(helpers.activeCompactFlatChildren.value.length, 0)

 // Selecting compact group (1-2 children) or its child exposes activeCompactFlatChildren
 helpers.toggleFlat('3')
 assert.equal(activeCategoryId.value, '3')
 assert.deepEqual(helpers.activeCompactFlatChildren.value.map(c => c.id), ['31', '32'])
 helpers.toggleFlat('31')
 assert.equal(activeCategoryId.value, '31')
 assert.equal(helpers.activeFlatGroup.value?.id, '3')
 assert.deepEqual(helpers.activeCompactFlatChildren.value.map(c => c.id), ['31', '32'])
 helpers.toggleFlat('31')
 assert.equal(activeCategoryId.value, '0')

 // Selecting expanded group (>=3 children) or its child never duplicates into activeCompactFlatChildren
 helpers.toggleFlat('4')
 assert.equal(activeCategoryId.value, '4')
 assert.equal(helpers.activeFlatGroup.value?.id, '4')
 assert.equal(helpers.activeCompactFlatChildren.value.length, 0)
 helpers.toggleFlat('42')
 assert.equal(activeCategoryId.value, '42')
 assert.equal(helpers.activeFlatGroup.value?.id, '4')
 assert.equal(helpers.activeCompactFlatChildren.value.length, 0)
 helpers.toggleFlat('42')
 assert.equal(activeCategoryId.value, '0')
 assert.deepEqual([...selected], ['3', '31', '0', '4', '42', '0'])
})

test('hybrid flat navigation SSR renders compact-only, mixed, and all-expanded layouts cleanly', async () => {
 const source = readFileSync(new URL('../src/views/AlgorithmWarehouse/components/AlgorithmCatalogView.vue', import.meta.url), 'utf8')
 const compiled = compileTemplate({ source: parse(source).descriptor.template.content, id: 'hybrid-flat-nav' })
 assert.deepEqual(compiled.errors, [])
 const render = new Function('Vue', compiled.code
  .replace(/^import \{(.*?)\} from "vue"$/gm, (_, names) => `const {${names.replace(/ as /g, ': ')}} = Vue`)
  .replace('export function render', 'function render') + '\nreturn render')(Vue)

 const renderNav = (rowsData, activeId = '0') => {
  const normalized = rowsData.map(row => ({ ...row, id: String(row.id), parentId: String(row.parentId || '0') }))
  const direct = id => normalized.filter(row => row.parentId === String(id))
  const flatGroups = direct('0')
  const flatChildren = group => direct(group.id)
  const compactFlatGroups = flatGroups.filter(group => flatChildren(group).length < 3)
  const expandedFlatGroups = flatGroups.filter(group => flatChildren(group).length >= 3)
  const byId = new Map(normalized.map(row => [row.id, row]))
  let current = activeId === '0' ? null : byId.get(activeId)
  while (current && current.parentId !== '0') current = byId.get(current.parentId)
  const activeFlatGroup = current ? flatGroups.find(g => g.id === current.id) || null : null
  const activeCompactFlatChildren = activeFlatGroup && flatChildren(activeFlatGroup).length > 0 && flatChildren(activeFlatGroup).length < 3
   ? flatChildren(activeFlatGroup) : []
  const app = Vue.createSSRApp({
   setup: () => ({
    section: 'library', viewMode: 'flat', ROOT_ID: 'root', activeCategoryId: activeId,
    flatGroups, flatChildren, compactFlatGroups, expandedFlatGroups, activeFlatGroup, activeCompactFlatChildren,
    catalogLoadFailed: false, algorithmLoadFailed: false, algorithmsLoading: false, algorithms: [], cards: [],
    algorithmTotal: 0, algorithmPageSize: 24, algorithmCurrent: 1, keyword: '', treeKeyword: '',
    treeData: [], visibleRows: [], catalogLoading: false, selectedRows: [], selectedCatalogReadOnly: false,
    editorOpen: false, editor: {}, rules: {}, parentOptions: [], saving: false,
    settingsOpen: false, viewDraft: 'flat', settingsTarget: null, peerDraft: [],
    emit() {}, visitModelHub() {}, loadCatalogOptions() {}, selectFlat() {},
    toggleFlat() {}, scheduleAlgorithmSearch() {}, submitAlgorithmSearch() {}, openCreate() {},
    removeCategories() {}, refreshAll() {}, loadAlgorithms() {}, algorithmCoverUrl: () => '',
    handleAlgorithmCommand() {}, typeName: () => '算法', selectAlgorithmPage() {}, selectCategory() {},
    filterTree: () => true, handleNodeCommand() {}, categoryName: () => '-', childCount: () => 0,
    openEdit() {}, saveCategory() {}, directChildren: () => [], saveSettings() {},
    ElMessage: { info() {} }, TreePreview: {}, FlatPreview: {},
    Plus: {}, Search: {}, Upload: {}, ArrowDown: {}
   }),
   render
  })
  app.config.globalProperties.$tp = text => text
  for (const name of ['el-tabs', 'el-tab-pane', 'el-icon', 'el-input', 'el-tree', 'el-button',
   'el-dropdown', 'el-dropdown-menu', 'el-dropdown-item', 'el-alert', 'el-empty', 'el-pagination',
   'el-table', 'el-table-column', 'el-dialog', 'el-form', 'el-form-item', 'el-tree-select',
   'el-input-number', 'el-switch', 'el-select', 'el-option',
   'TopRight', 'Search', 'Folder', 'Plus', 'MoreFilled', 'Edit', 'Setting', 'Delete', 'Upload', 'ArrowDown',
   'TreePreview', 'FlatPreview']) {
   app.component(name, { render() { return Vue.h('div', this.$slots.default?.()) } })
  }
  app.directive('loading', { getSSRProps: () => ({}) })
  return renderToString(app)
 }

 // 1. Compact-only dataset
 const compactRows = [
  { id: '1', name: '智慧工地', parentId: '0' },
  { id: '2', name: '智慧水利', parentId: '0' },
  { id: '21', name: '验证', parentId: '2' }
 ]
 const compactIdleHtml = await renderNav(compactRows, '0')
 assert.match(compactIdleHtml, /class="flat-primary"/)
 assert.doesNotMatch(compactIdleHtml, /class="flat-rows"/)
 assert.doesNotMatch(compactIdleHtml, /class="flat-secondary"/)
 const compactActiveHtml = await renderNav(compactRows, '2')
 assert.match(compactActiveHtml, /class="flat-secondary"/)
 assert.match(compactActiveHtml, /验证/)

 // 2. Mixed dataset: compact pills + expanded row for >=3 children
 const mixedRows = [
  ...compactRows,
  { id: '3', name: '智慧城管', parentId: '0' },
  { id: '31', name: '占道经营', parentId: '3' },
  { id: '32', name: '垃圾暴露', parentId: '3' },
  { id: '33', name: '违章停车', parentId: '3' }
 ]
 const mixedParentHtml = await renderNav(mixedRows, '3')
 assert.match(mixedParentHtml, /class="flat-primary"/)
 assert.match(mixedParentHtml, /class="flat-rows"/)
 assert.match(mixedParentHtml, /class="flat-row-sep"[^>]*>\//)
 assert.match(mixedParentHtml, /class="flat-row-parent active"[^>]*>.*?智慧城管/)
 assert.doesNotMatch(mixedParentHtml, /class="flat-secondary"/)
 const mixedChildHtml = await renderNav(mixedRows, '32')
 assert.match(mixedChildHtml, /class="flat-row-parent has-active-child"[^>]*>.*?智慧城管/)
 assert.match(mixedChildHtml, /class="flat-row-child active"[^>]*>.*?垃圾暴露/)

 // 3. All-expanded dataset: 全部 pill stays above .flat-rows
 const allExpandedHtml = await renderNav([
  { id: '3', name: '智慧城管', parentId: '0' },
  { id: '31', name: 'A', parentId: '3' },
  { id: '32', name: 'B', parentId: '3' },
  { id: '33', name: 'C', parentId: '3' }
 ], '0')
 assert.match(allExpandedHtml, /class="flat-pill flat-all active"[^>]*>.*?全部/)
 assert.match(allExpandedHtml, /class="flat-rows"/)
})
