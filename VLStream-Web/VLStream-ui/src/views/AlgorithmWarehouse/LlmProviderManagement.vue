<!-- SPDX-License-Identifier: MIT -->
<template>
  <div class="llm-provider-page tenant_Page">
    <div class="page-card">
      <div class="page-header">
        <div><h2>{{ $tp('大模型管理') }}</h2><p>{{ $tp('内置语言与视觉模型共用 OortCloud 授权，也可接入外部模型。') }}</p></div>
        <el-button type="primary" @click="openEditor()">{{ $tp('新增外部大模型') }}</el-button>
      </div>
      <el-alert class="authorization-alert" :title="authorizationTitle" :type="authorized ? 'success' : 'warning'" :closable="false" show-icon>
        <template #default>
          <span v-if="authorized">{{ $tp('视觉模型免费，语言模型按账号额度计费。取消授权将同时停用两个内置模型。') }}</span>
          <span v-else-if="authorization.revoked">{{ $tp('已取消授权，刷新页面不会恢复；主动登录 OortCloud 或点击下方授权可恢复。') }}</span>
          <span v-else>{{ $tp('登录 OortCloud 后默认授权，也可在下方点击授权。') }}</span>
        </template>
      </el-alert>
      <el-table v-loading="loading" :data="providers" border>
        <el-table-column :label="$tp('名称')" min-width="175">
          <template #default="{ row }">
            <div v-if="row.systemProvider" class="builtin">
              <el-icon :class="['provider-icon', { vision: row.visionProvider }]" aria-hidden="true">
                <View v-if="row.visionProvider" /><ChatDotRound v-else />
              </el-icon>
              <div>
                <strong>{{ row.visionProvider ? $tp('OortCloud 视觉') : 'OortCloud LLM' }}</strong>
                <span>{{ $tp(row.visionProvider ? '内置视觉 · 免费' : '内置语言模型') }}</span>
              </div>
            </div>
            <span v-else data-i18n-ignore>{{ row.name }}</span>
          </template>
        </el-table-column>
        <el-table-column prop="baseUrl" :label="$tp('接口地址')" min-width="160" show-overflow-tooltip />
        <el-table-column :label="$tp('模型')" min-width="177">
          <template #default="{ row }">
            <el-select v-if="row.systemProvider && !row.visionProvider" :model-value="row.modelName" filterable :disabled="!row.authorized || modelSaving" :loading="modelsLoading" :aria-label="$tp('选择模型')" @visible-change="visible => visible && loadModels(row)" @change="value => changeSystemModel(row, value)">
              <el-option v-if="row.modelName && !modelCatalogues[row.id]?.includes(row.modelName)"
                :value="row.modelName" :label="row.modelName" disabled>
                {{ row.modelName }} · {{ $tp(Array.isArray(modelCatalogues[row.id]) ? '已配置，当前目录未列出' : '已配置，目录尚未确认') }}
              </el-option>
              <el-option v-for="name in modelCatalogues[row.id] || []" :key="name" :label="name" :value="name" />
            </el-select>
            <span v-else>{{ row.modelName }}</span>
          </template>
        </el-table-column>
        <el-table-column label="API Key" width="78"><template #default="scope"><el-tag :type="scope.row.apiKeyConfigured ? 'success' : 'danger'">{{ scope.row.apiKeyConfigured ? $tp('已配置') : $tp('未配置') }}</el-tag></template></el-table-column>
        <el-table-column prop="timeoutSeconds" :label="$tp('超时（秒）')" width="82" />
        <el-table-column :label="$tp('状态')" width="89">
          <template #default="{ row }">
            <el-tag v-if="row.systemProvider && !row.authorized" type="warning">{{ $tp(row.visionProvider && !row.apiKeyConfigured ? '待配置' : '未授权') }}</el-tag>
            <el-tag v-else :type="row.enabled ? 'success' : 'info'">{{ $tp(row.enabled ? '启用' : '停用') }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('操作')" width="153" fixed="right">
          <template #default="scope">
            <div class="provider-actions">
              <template v-if="scope.row.systemProvider">
                <el-button link type="success" :disabled="!scope.row.authorized" @click="openTest(scope.row)">{{ $tp('测试') }}</el-button>
                <el-button v-if="!scope.row.visionProvider" link :type="authorized ? 'warning' : 'primary'"
                  :loading="authorizationSaving" @click="changeAuthorization">{{ $tp(authorized ? '取消授权' : '授权') }}</el-button>
                <span v-else class="shared-grant">{{ $tp('共用授权') }}</span>
              </template>
              <template v-else>
                <el-button link type="primary" @click="openEditor(scope.row)">{{ $tp('编辑') }}</el-button>
                <el-button link type="success" :disabled="!scope.row.enabled || !scope.row.apiKeyConfigured" @click="openTest(scope.row)">{{ $tp('测试') }}</el-button>
                <el-button link type="danger" @click="remove(scope.row)">{{ $tp('删除') }}</el-button>
              </template>
            </div>
          </template>
        </el-table-column>
      </el-table>
    </div>

    <el-dialog v-model="editorVisible" :title="form.id ? $tp('编辑外部大模型') : $tp('新增外部大模型')" width="560px">
      <el-form ref="formRef" :model="form" :rules="rules" label-width="110px">
        <el-form-item :label="$tp('名称')" prop="name"><el-input v-model="form.name" /></el-form-item>
        <el-form-item :label="$tp('接口地址')" prop="baseUrl"><el-input v-model="form.baseUrl" placeholder="https://api.example.com/v1" /></el-form-item>
        <el-form-item :label="$tp('模型名称')" prop="modelName"><el-select v-model="form.modelName" filterable allow-create default-first-option :loading="modelsLoading" @visible-change="visible => visible && form.id && loadModels(form)"><el-option v-for="name in modelOptions(form)" :key="name" :label="name" :value="name" /></el-select></el-form-item>
        <el-form-item label="API Key" :prop="form.id ? '' : 'apiKey'"><el-input v-model="form.apiKey" type="password" show-password :placeholder="form.id ? $tp('留空表示保持原 Key') : $tp('请输入 API Key')" /></el-form-item>
        <el-form-item :label="$tp('超时（秒）')"><el-input-number v-model="form.timeoutSeconds" :min="5" :max="600" /></el-form-item>
        <el-form-item :label="$tp('是否启用')"><el-switch v-model="form.enabled" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="editorVisible = false">{{ $tp('取消') }}</el-button><el-button type="primary" :loading="saving" @click="save">{{ $tp('保存') }}</el-button></template>
    </el-dialog>

    <el-dialog v-model="testVisible" destroy-on-close :close-on-click-modal="!testing" :close-on-press-escape="!testing" :show-close="!testing" :title="$tp('测试视觉模型')" width="600px">
      <el-form label-width="90px">
        <el-form-item :label="$tp('测试模型')"><span>{{ testingProvider?.visionProvider ? $tp('内置视觉 · 免费') : testingProvider?.name }} / {{ testingProvider?.modelName }}</span></el-form-item>
        <el-form-item :label="$tp('提示词')"><el-input v-model="testForm.prompt" type="textarea" :rows="3" :disabled="testing" @input="testResult = null" :placeholder="$tp(testingProvider?.visionProvider ? '可询问图片或视频内容，例如画面中有什么变化？' : '可直接询问图片内容；留空则执行结构化连通性测试')" /></el-form-item>
        <el-form-item :label="$tp(testingProvider?.visionProvider ? '测试文件' : '测试图片')" required>
          <el-upload :auto-upload="false" :limit="1" :accept="testingProvider?.visionProvider ? 'image/*,video/mp4' : 'image/*'"
            :on-change="onTestImageChange" :on-remove="onTestImageRemove" :disabled="testing">
            <el-button>{{ $tp(testingProvider?.visionProvider ? '选择图片或 MP4' : '选择图片') }}</el-button>
            <template v-if="testingProvider?.visionProvider" #tip>
              <div class="el-upload__tip">{{ $tp('建议使用 4–6 秒的 H.264 短片，视频最大 8 MiB。') }}</div>
            </template>
          </el-upload>
        </el-form-item>
        <el-form-item v-if="testResult" :label="$tp('测试结果')"><el-descriptions :column="1" border class="test-result"><el-descriptions-item :label="$tp('结论')">{{ testResult.decision === 'CONNECTED' ? $tp('连通成功') : testResult.decision }}</el-descriptions-item><el-descriptions-item v-if="testResult.confidence !== null && testResult.confidence !== undefined" :label="$tp('置信度')">{{ testResult.confidence }}</el-descriptions-item><el-descriptions-item :label="$tp('模型回复')">{{ testResult.reason }}</el-descriptions-item></el-descriptions></el-form-item>
      </el-form>
      <template #footer><el-button :disabled="testing" @click="testVisible = false">{{ $tp('关闭') }}</el-button><el-button type="primary" :loading="testing" @click="runTest">{{ $tp('开始测试') }}</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ChatDotRound, View } from '@element-plus/icons-vue'
import { translatePhrase as uiText } from '@/i18n'

import { computed, onMounted, onBeforeUnmount, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { createLlmProvider, deleteLlmProvider, getLlmProviders, getOortCloudLlmAuthorization, testLlmProvider, updateLlmProvider, getLlmProviderModels, revokeOortCloudLlm, selectOortCloudLlmModel } from '@/api/llmReview'

import { syncLlmAuthorization } from '@/utils/llmAuthorization'
import { watchModelAuthorization } from '@/utils/assistantPlatformScope.mjs'
import { authManager } from '@/utils/auth'

const providers = ref([])
const authorizationSaving = ref(false)
const modelSaving = ref(false)
const modelsLoading = ref(false)
const modelCatalogues = ref({})
const catalogueIdentities = new Map()
let active = true
let loadVersion = 0
const modelOptions = row => [...new Set([row.modelName, ...(modelCatalogues.value[row.id] || [])].filter(Boolean))]

async function loadModels(row) {
  if (modelsLoading.value) return
  const identity = authManager.getIdentitySnapshot()
  modelsLoading.value = true
  delete modelCatalogues.value[row.id]
  catalogueIdentities.delete(row.id)
  try {
    const response = await getLlmProviderModels(row.id)
    if (!active || !authManager.isIdentityCurrent(identity)) return
    if (Number(response.code) !== 200 || !Array.isArray(response.data) || response.data.some(name => typeof name !== 'string' || !name.trim())) throw new Error('Model catalogue unavailable')
    modelCatalogues.value[row.id] = [...new Set(response.data)]
    catalogueIdentities.set(row.id, identity)
  } catch {
    if (active && authManager.isIdentityCurrent(identity)) ElMessage.warning(uiText('模型列表加载失败，已保留当前模型，请稍后重试'))
  } finally { modelsLoading.value = false }
}

async function changeSystemModel(row, modelName) {
  if (!row.systemProvider || row.visionProvider || !row.authorized || modelSaving.value || modelsLoading.value || modelName === row.modelName ||
      !modelCatalogues.value[row.id]?.includes(modelName) || !authManager.isIdentityCurrent(catalogueIdentities.get(row.id))) return
  const identity = authManager.getIdentitySnapshot()
  modelSaving.value = true
  try {
    const response = await selectOortCloudLlmModel(modelName)
    if (!active || !authManager.isIdentityCurrent(identity)) return
    if (Number(response.code) !== 200) throw new Error('Model save failed')
    await load()
    ElMessage.success(uiText('保存成功'))
  } catch { if (active && authManager.isIdentityCurrent(identity)) ElMessage.error(uiText('保存失败')) } finally { modelSaving.value = false }
}

async function changeAuthorization() {
  if (authorizationSaving.value) return
  const identity = authManager.getIdentitySnapshot()
  const current = () => active && authManager.isIdentityCurrent(identity)
  authorizationSaving.value = true
  try {
    if (authorized.value) {
      const response = await revokeOortCloudLlm()
      if (!current()) return
      if (Number(response.code) !== 200) throw new Error('Revoke failed')
      modelCatalogues.value = {}
      catalogueIdentities.clear()
    } else {
      const mode = await authManager.getTenantMode()
      if (!current()) return
      const state = await syncLlmAuthorization(mode, { automatic: false, isCurrent: current })
      if (!current()) return
      if (!state?.authorized && !state?.visionAuthorized) throw new Error('Authorization unavailable')
    }
    await load()
  } catch { if (current()) ElMessage.error(uiText('授权状态更新失败，请确认已登录 OortCloud 后重试')) }
  finally { authorizationSaving.value = false }
}

const authorization = ref({ authorized: false, platformUserName: '', authorizedAt: null })
const loading = ref(false)
const saving = ref(false)
const editorVisible = ref(false)
const formRef = ref(null)
const emptyForm = () => ({ id: null, name: '', baseUrl: '', modelName: '', apiKey: '', timeoutSeconds: 120, enabled: true })
const form = reactive(emptyForm())
const rules = {
  name: [{ required: true, message: '请输入名称', trigger: 'blur' }],
  baseUrl: [{ required: true, message: '请输入接口地址', trigger: 'blur' }],
  modelName: [{ required: true, message: '请输入模型名称', trigger: 'blur' }],
  apiKey: [{ required: true, message: '请输入 API Key', trigger: 'blur' }]
}
const testVisible = ref(false)
const testing = ref(false)
const testingProvider = ref(null)
const testResult = ref(null)
const testForm = reactive({ prompt: '', imageBase64: '', videoBase64: '' })
const authorized = computed(() => Boolean(authorization.value.authorized || authorization.value.visionAuthorized))
const authorizationTitle = computed(() => authorized.value ? uiText('OortCloud 已授权{value0}', { value0: authorization.value.platformUserName ? `：${authorization.value.platformUserName}` : '' }) : uiText('OortCloud 尚未授权'))

const responseMessage = (response, fallback) => response?.msg || response?.message || fallback
const errorMessage = (error, fallback) => error?.response?.data?.msg || error?.data?.msg || error?.message || fallback

async function load() {
  const version = ++loadVersion
  const identity = authManager.getIdentitySnapshot()
  loading.value = true
  try {
    const [providersResponse, authorizationResponse] = await Promise.all([getLlmProviders(), getOortCloudLlmAuthorization()])
    if (!active || version !== loadVersion || !authManager.isIdentityCurrent(identity)) return
    if (providersResponse.code !== 200) throw new Error(responseMessage(providersResponse, '加载大模型配置失败'))
    if (authorizationResponse.code !== 200) throw new Error(responseMessage(authorizationResponse, '加载 OortCloud 授权失败'))
    providers.value = providersResponse.data || []
    authorization.value = authorizationResponse.data || { authorized: false }
  } catch (error) {
    if (!active || version !== loadVersion || !authManager.isIdentityCurrent(identity)) return
    providers.value = []
    ElMessage.error(errorMessage(error, uiText('加载大模型配置失败')))
  } finally { if (version === loadVersion) loading.value = false }
}

function openEditor(row) {
  if (row?.systemProvider) return
  Object.assign(form, emptyForm(), row || {}, { apiKey: '' })
  editorVisible.value = true
}

async function save() {
  await formRef.value.validate()
  saving.value = true
  try {
    const data = { ...form }
    if (!data.apiKey) delete data.apiKey
    const response = data.id ? await updateLlmProvider(data.id, data) : await createLlmProvider(data)
    if (response.code !== 200) throw new Error(responseMessage(response, '保存失败'))
    ElMessage.success(uiText('保存成功'))
    editorVisible.value = false
    await load()
  } catch (error) { ElMessage.error(errorMessage(error, uiText('保存失败'))) } finally { saving.value = false }
}

async function remove(row) {
  if (row.systemProvider) return
  try {
    await ElMessageBox.confirm(uiText('确认删除大模型“{value0}”吗？', { value0: row.name }), uiText('提示'), { type: 'warning' })
    const response = await deleteLlmProvider(row.id)
    if (response.code !== 200) throw new Error(responseMessage(response, '删除失败'))
    ElMessage.success(uiText('删除成功'))
    await load()
  } catch (error) { if (error !== 'cancel' && error !== 'close') ElMessage.error(errorMessage(error, uiText('删除失败'))) }
}

function openTest(row) {
  if (row.systemProvider && !row.authorized) return ElMessage.warning(uiText('请在大模型管理中授权 OortCloud 后再使用'))
  onTestImageRemove()
  testingProvider.value = row
  Object.assign(testForm, { prompt: '', imageBase64: '', videoBase64: '' })
  testResult.value = null
  testVisible.value = true
}

let reader
function onTestImageRemove() {
  reader?.abort()
  testForm.imageBase64 = testForm.videoBase64 = ''
  testResult.value = null
}
function onTestImageChange(file) {
  onTestImageRemove()
  const video = file.raw.type === 'video/mp4'
  if (video && (!testingProvider.value?.visionProvider || file.raw.size > 8 * 1024 * 1024)) {
    ElMessage.warning(uiText('请上传不超过 8 MiB 的 MP4 视频'))
    return
  }
  reader = new FileReader()
  reader.onload = () => { testForm[video ? 'videoBase64' : 'imageBase64'] = reader.result }
  reader.readAsDataURL(file.raw)
}

async function runTest() {
  if (!testForm.imageBase64 && !testForm.videoBase64) return ElMessage.warning(uiText('请先选择测试文件'))
  const identity = authManager.getIdentitySnapshot()
  testResult.value = null
  testing.value = true
  try {
    const response = await testLlmProvider(testingProvider.value.id, { ...testForm })
    if (!active || !authManager.isIdentityCurrent(identity)) return
    if (response.code !== 200) throw new Error(responseMessage(response, '测试失败'))
    testResult.value = response.data
    ElMessage.success(uiText('模型调用成功'))
  } catch (error) {
    if (active && authManager.isIdentityCurrent(identity)) ElMessage.error(errorMessage(error, uiText('测试失败')))
  } finally { testing.value = false }
}

let stopWatchingAuthorization
onMounted(() => {
  stopWatchingAuthorization = watchModelAuthorization(load)
  load()
})
onBeforeUnmount(() => {
  active = false
  reader?.abort()
  stopWatchingAuthorization?.()
})
</script>

<style scoped>
.llm-provider-page { padding: 0; background: transparent; }
.page-card { background: #fff; border-radius: 10px; padding: 16px 20px; min-height: calc(100vh - 105px); }
.page-header { display: flex; align-items: center; justify-content: space-between; gap: 12px 16px; margin-bottom: 12px; padding-bottom: 0; border-bottom: 0; }
.page-header > div { display: flex; align-items: baseline; flex-wrap: wrap; gap: 4px 12px; min-width: 0; }
.page-header h2 { margin: 0; font-size: 17px; font-weight: 600; line-height: 24px; color: #1F2329; white-space: nowrap; }
.page-header p { margin: 0; font-size: 12.5px; line-height: 20px; color: #8A8F99; }
.authorization-alert { margin-bottom: 12px; }
.llm-provider-page :deep(.el-table .cell) { padding: 0 8px; }
.provider-actions { display: flex; align-items: center; gap: 2px; flex-wrap: nowrap; }
.provider-actions :deep(.el-button.is-link) { margin: 0 !important; padding: 0 4px !important; height: 26px; font-size: 13px; }
.builtin { display: flex; gap: 8px; align-items: center; padding: 2px 0; line-height: 19px; }
.builtin strong, .builtin span { display: block; }
.builtin strong { font-size: 13px; font-weight: 600; color: var(--el-text-color-primary); }
.builtin span, .shared-grant { font-size: 12px; color: var(--el-text-color-secondary); }
.shared-grant { margin-left: 4px; }
.provider-icon { flex: none; width: 27px; height: 27px; font-size: 17px; border-radius: 7px; color: #2369db; background: #eaf2ff; }
.provider-icon.vision { color: #087b68; background: #e1f6f1; }
@media (max-width: 1450px) {
  .page-card { padding-inline: 14px; }
  .llm-provider-page :deep(.el-table .cell) { padding-inline: 6px; }
}
.test-result { width: 100%; }
</style>
