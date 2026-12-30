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
        <el-table-column :label="$tp('名称')" min-width="156">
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
        <el-table-column prop="baseUrl" :label="$tp('接口地址')" min-width="145" show-overflow-tooltip />
        <el-table-column :label="$tp('模型')" min-width="165">
          <template #default="{ row }">
            <el-select v-if="row.systemProvider && !row.visionProvider" :model-value="row.modelName" filterable :disabled="!row.authorized || modelSaving" :loading="modelsLoading" :aria-label="$tp('选择模型')" @visible-change="visible => visible && loadModels(row)" @change="value => changeSystemModel(row, value)">
              <el-option v-if="row.modelName && !modelCatalogues[row.id]?.includes(row.modelName)"
                :value="row.modelName" :label="row.modelName" disabled>
                {{ row.modelName }} · {{ $tp(Array.isArray(modelCatalogues[row.id]) ? '已配置，当前目录未列出' : '已配置，目录尚未确认') }}
              </el-option>
              <el-option v-for="name in modelCatalogues[row.id] || []" :key="name" :label="name" :value="name" />
            </el-select>
            <span v-else data-i18n-ignore>{{ row.modelName }}</span>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('能力')" width="132">
          <template #default="{ row }">
            <el-tag :type="providerCapabilityMeta(row).type" :class="providerCapabilityMeta(row).tagClass">
              {{ $tp(providerCapabilityMeta(row).labelKey) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column label="API Key" width="78"><template #default="scope"><el-tag :type="scope.row.apiKeyConfigured ? 'success' : 'danger'">{{ scope.row.apiKeyConfigured ? $tp('已配置') : $tp('未配置') }}</el-tag></template></el-table-column>
        <el-table-column prop="timeoutSeconds" :label="$tp('超时（秒）')" width="82" />
        <el-table-column :label="$tp('状态')" width="86">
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

    <el-dialog v-model="editorVisible" class="provider-dialog" top="8vh" :title="form.id ? $tp('编辑外部大模型') : $tp('新增外部大模型')" width="580px">
      <div v-if="!form.id" class="jev-preset-card">
        <div class="jev-preset-copy">
          <div class="jev-preset-title">{{ $tp('TypeSafe Jev 决策模型') }}</div>
          <p class="jev-preset-desc">
            {{ $tp('可一键填入默认接口') }} <code data-i18n-ignore>{{ TYPESAFE_JEV_BASE_URL }}</code> {{ $tp('与模型') }} <code data-i18n-ignore>{{ TYPESAFE_JEV_DEFAULT_MODEL }}</code>{{ $tp('，也可手动填写版本或兼容 /v1/systemone 的自定义网关。') }}
          </p>
          <p v-if="!canApplyJevPreset" class="jev-preset-note">
            {{ $tp(isJevPresetFilled ? '已填入 TypeSafe Jev 默认配置，请继续填写名称与 API Key。' : '仅新增空表单可快速填写，不会覆盖已填写的接口地址、模型或 API Key。') }}
          </p>
        </div>
        <el-button type="primary" plain size="small" class="jev-preset-btn" :disabled="!canApplyJevPreset" @click="applyJevPreset">
          {{ $tp('TypeSafe Jev 快速填写') }}
        </el-button>
      </div>
      <el-form ref="formRef" :model="form" :rules="rules" label-width="110px" class="provider-form">
        <el-form-item :label="$tp('名称')" prop="name"><el-input v-model="form.name" /></el-form-item>
        <el-form-item :label="$tp('接口地址')" prop="baseUrl">
          <el-input v-model="form.baseUrl" placeholder="https://api.example.com/v1" />
          <el-alert v-if="isCustomJevGateway" class="gateway-alert" type="warning" :closable="false" show-icon
            :title="$tp('自定义网关需兼容 /v1/systemone 接口；若远程目录未返回模型，可在下方手动输入模型标识。')" />
        </el-form-item>
        <el-form-item :label="$tp('模型名称')" prop="modelName">
          <el-select v-model="form.modelName" class="full-width" filterable allow-create default-first-option :loading="modelsLoading"
            :placeholder="$tp('选择或直接输入模型标识，如 jev-latest')"
            :no-data-text="$tp('可直接输入模型标识并回车确认，如 jev-latest、typesafe/jev-1.14')"
            @visible-change="visible => visible && form.id && loadModels(form)">
            <el-option v-for="name in editorModelOptions" :key="name" :label="name" :value="name" />
          </el-select>
          <div class="field-tip">
            {{ $tp('目录允许手动输入。TypeSafe Jev 需填准确模型标识（如 jev-latest、jev-preview、jev-1.16.0、typesafe/jev-1.14、typesafe-ai/jev），不按显示名识别。') }}
          </div>
        </el-form-item>
        <el-form-item label="API Key" :prop="form.id ? '' : 'apiKey'"><el-input v-model="form.apiKey" type="password" show-password :placeholder="form.id ? $tp('留空表示保持原 Key') : $tp('请输入 API Key')" /></el-form-item>
        <el-form-item :label="$tp('超时（秒）')"><el-input-number v-model="form.timeoutSeconds" :min="5" :max="600" /></el-form-item>
        <el-form-item :label="$tp('是否启用')"><el-switch v-model="form.enabled" /></el-form-item>
      </el-form>
      <template #footer><el-button @click="editorVisible = false">{{ $tp('取消') }}</el-button><el-button type="primary" :loading="saving" @click="save">{{ $tp('保存') }}</el-button></template>
    </el-dialog>

    <el-dialog v-model="testVisible" class="provider-dialog" top="8vh" destroy-on-close :close-on-click-modal="!testing" :close-on-press-escape="!testing" :show-close="!testing" :title="$tp(testingIsJev ? '测试 Jev 决策模型' : '测试视觉模型')" width="600px">
      <el-alert v-if="testingIsJev" class="jev-test-alert" type="warning" :closable="false" show-icon
        :title="$tp('使用示例数据测试决策接口，可能产生调用费用')"
        :description="$tp('发送系统生成的白底红色方块图片和模拟小模型结果。不会读取摄像机画面。')" />
      <el-form label-width="90px">
        <el-form-item :label="$tp('测试模型')">
          <span v-if="testingProvider?.visionProvider">{{ $tp('内置视觉 · 免费') }} / <span data-i18n-ignore>{{ testingProvider?.modelName }}</span></span>
          <span v-else class="test-model-label">
            <span data-i18n-ignore>{{ testingProvider?.name }} / {{ testingProvider?.modelName }}</span>
            <el-tag v-if="testingIsJev" size="small" class="capability-tag capability-tag--jev">{{ $tp('Jev 决策') }}</el-tag>
          </span>
        </el-form-item>
        <el-form-item v-if="testingIsJev" :label="$tp('判断条件')" required>
          <el-input v-model="testForm.prompt" type="textarea" :rows="4" :disabled="testing" @input="testResult = null"
            :placeholder="$tp('输入判断条件')" />
          <div class="prompt-actions">
            <span class="field-tip">{{ $tp('可以更改条件，检查模型对同一示例画面的判断。') }}</span>
            <el-button v-if="testForm.prompt !== defaultJevTestPrompt()" link type="primary" size="small" :disabled="testing" @click="resetJevTestPrompt">
              {{ $tp('恢复默认示例') }}
            </el-button>
          </div>
        </el-form-item>
        <template v-else>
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
        </template>
        <el-form-item v-if="testResult" :label="$tp('测试结果')"><el-descriptions :column="1" border class="test-result"><el-descriptions-item :label="$tp(testingIsJev ? '决策结论' : '结论')">{{ testResult.decision === 'CONNECTED' ? $tp('连通成功') : testResult.decision }}</el-descriptions-item><el-descriptions-item v-if="testResult.confidence !== null && testResult.confidence !== undefined" :label="$tp('置信度')">{{ testResult.confidence }}</el-descriptions-item><el-descriptions-item :label="$tp(testingIsJev ? '决策原因' : '模型回复')"><span class="test-result-reason">{{ testResult.reason }}</span></el-descriptions-item></el-descriptions></el-form-item>
      </el-form>
      <template #footer><el-button :disabled="testing" @click="testVisible = false">{{ $tp('关闭') }}</el-button><el-button type="primary" :loading="testing" @click="runTest">{{ $tp('开始测试') }}</el-button></template>
    </el-dialog>
  </div>
</template>

<script setup>
import { ChatDotRound, View } from '@element-plus/icons-vue'
import { translatePhrase as uiText } from '@/i18n'

import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { createLlmProvider, deleteLlmProvider, getLlmProviders, getOortCloudLlmAuthorization, testLlmProvider, updateLlmProvider, getLlmProviderModels, revokeOortCloudLlm, selectOortCloudLlmModel } from '@/api/llmReview'

import { syncLlmAuthorization } from '@/utils/llmAuthorization'
import { watchModelAuthorization } from '@/utils/assistantPlatformScope.mjs'
import { authManager } from '@/utils/auth'

const TYPESAFE_JEV_BASE_URL = 'https://api.typesafe.ai/v1'
const TYPESAFE_JEV_DEFAULT_MODEL = 'jev-latest'
const JEV_MODEL_SUGGESTIONS = ['jev-1.14.0', 'jev-1.16.0', 'jev-latest', 'jev-preview']
const JEV_MODEL_IDENTIFIER_PATTERN = /^(?:~?typesafe(?:-ai)?\/)?jev(?:-(?:latest|preview|\d+(?:\.\d+){1,2}))?$/i

const normalizeMediaCapability = value => typeof value === 'string' ? value.trim().toUpperCase() : ''
const isJevModelIdentifier = modelName => typeof modelName === 'string' && JEV_MODEL_IDENTIFIER_PATTERN.test(modelName.trim())
const isOfficialTypesafeBaseUrl = baseUrl => String(baseUrl || '').trim().replace(/\/+$/, '').toLowerCase() === TYPESAFE_JEV_BASE_URL

function isJevProvider(row) {
  if (!row || row.systemProvider) return false
  const capability = normalizeMediaCapability(row.mediaCapability)
  if (capability) return capability === 'JEV'
  return isJevModelIdentifier(row.modelName)
}

function providerCapabilityMeta(row) {
  if (row?.systemProvider && row?.visionProvider) {
    return { labelKey: '内置视觉大模型', type: 'success', tagClass: 'capability-tag capability-tag--vision' }
  }
  if (isJevProvider(row)) {
    return { labelKey: 'Jev 决策', type: 'primary', tagClass: 'capability-tag capability-tag--jev' }
  }
  const capability = normalizeMediaCapability(row?.mediaCapability)
  if (capability === 'IMAGE_VIDEO' || capability === 'VIDEO_IMAGE' || capability === 'IMAGE_AND_VIDEO' || capability === 'VIDEO_AND_IMAGE') {
    return { labelKey: '视频/图片多模态', type: 'primary', tagClass: 'capability-tag capability-tag--multimodal' }
  }
  if (capability === 'VIDEO') {
    return { labelKey: '多模态 · 视频', type: 'primary', tagClass: 'capability-tag capability-tag--multimodal' }
  }
  if (capability === 'FRAMES' || capability === 'IMAGE' || capability === 'IMAGE_ONLY' || capability === 'VISION') {
    return { labelKey: '多模态 · 图片', type: 'primary', tagClass: 'capability-tag capability-tag--multimodal' }
  }
  if (capability === 'MULTIMODAL') {
    return { labelKey: '多模态模型', type: 'primary', tagClass: 'capability-tag capability-tag--multimodal' }
  }
  if (capability === 'TEXT' || capability === 'TEXT_ONLY') {
    return { labelKey: '纯文本', type: 'info', tagClass: 'capability-tag capability-tag--text' }
  }
  return { labelKey: '未验证/纯文本', type: 'info', tagClass: 'capability-tag capability-tag--text' }
}

const providers = ref([])
const authorizationSaving = ref(false)
const modelSaving = ref(false)
const modelsLoading = ref(false)
const modelCatalogues = ref({})
const catalogueIdentities = new Map()
let active = true
let loadVersion = 0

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
const editingSource = ref(null)
const rules = computed(() => ({
  name: [{ required: true, message: uiText('请输入名称'), trigger: 'blur' }],
  baseUrl: [{ required: true, message: uiText('请输入接口地址'), trigger: 'blur' }],
  modelName: [{ required: true, message: uiText('请输入模型名称'), trigger: ['blur', 'change'] }],
  apiKey: [{ required: true, message: uiText('请输入 API Key'), trigger: 'blur' }]
}))
const isFormJev = computed(() => {
  if (isJevModelIdentifier(form.modelName)) return true
  return Boolean(form.id && editingSource.value?.isJev && String(form.modelName || '').trim() === editingSource.value.modelName)
})
const isCustomJevGateway = computed(() => {
  if (!isFormJev.value) return false
  const baseUrl = String(form.baseUrl || '').trim()
  return Boolean(baseUrl) && !/^https:\/\/(?:api\.typesafe\.ai|jevmodel\.org)(?:\/v1(?:\/systemone)?)?\/?$/i.test(baseUrl)
})
const canApplyJevPreset = computed(() => (
  !form.id &&
  !String(form.baseUrl || '').trim() &&
  !String(form.modelName || '').trim() &&
  !String(form.apiKey || '').trim()
))
const isJevPresetFilled = computed(() => (
  !form.id &&
  isOfficialTypesafeBaseUrl(form.baseUrl) &&
  isJevModelIdentifier(form.modelName)
))
const editorModelOptions = computed(() => {
  const options = [form.modelName, ...(form.id ? modelCatalogues.value[form.id] || [] : [])]
  if (isFormJev.value || isOfficialTypesafeBaseUrl(form.baseUrl)) {
    options.push(...JEV_MODEL_SUGGESTIONS)
  }
  return [...new Set(options.filter(Boolean))]
})
const testVisible = ref(false)
const testing = ref(false)
const testingProvider = ref(null)
const testingIsJev = computed(() => isJevProvider(testingProvider.value))
const testResult = ref(null)
const testForm = reactive({ prompt: '', imageBase64: '', videoBase64: '' })
const defaultJevTestPrompt = () => uiText('画面中央有一个红色正方形，且前一步检测到了正方形。')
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
  editingSource.value = row
    ? { isJev: isJevProvider(row), modelName: String(row.modelName || '').trim() }
    : null
  const base = emptyForm()
  Object.keys(form).forEach(key => {
    if (!(key in base)) delete form[key]
  })
  Object.assign(form, base, row || {}, { apiKey: '' })
  editorVisible.value = true
  nextTick(() => formRef.value?.clearValidate?.())
}

function applyJevPreset() {
  if (!canApplyJevPreset.value) return
  form.baseUrl = TYPESAFE_JEV_BASE_URL
  form.modelName = TYPESAFE_JEV_DEFAULT_MODEL
  nextTick(() => formRef.value?.clearValidate?.(['baseUrl', 'modelName']))
}

async function save() {
  await formRef.value.validate()
  saving.value = true
  try {
    const data = { ...form }
    delete data.mediaCapability
    if (typeof data.baseUrl === 'string') data.baseUrl = data.baseUrl.trim()
    if (typeof data.modelName === 'string') data.modelName = data.modelName.trim()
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
  Object.assign(testForm, {
    prompt: isJevProvider(row) ? defaultJevTestPrompt() : '',
    imageBase64: '',
    videoBase64: ''
  })
  testResult.value = null
  testVisible.value = true
}

function resetJevTestPrompt() {
  if (testing.value || !testingIsJev.value) return
  testForm.prompt = defaultJevTestPrompt()
  testResult.value = null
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
  const isJev = testingIsJev.value
  if (isJev) {
    if (!testForm.prompt.trim()) return ElMessage.warning(uiText('请输入判断条件'))
  } else if (!testForm.imageBase64 && !testForm.videoBase64) {
    return ElMessage.warning(uiText('请先选择测试文件'))
  }
  const identity = authManager.getIdentitySnapshot()
  const payload = isJev ? { prompt: testForm.prompt.trim() } : { ...testForm }
  testResult.value = null
  testing.value = true
  try {
    const response = await testLlmProvider(testingProvider.value.id, payload)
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
.capability-tag { white-space: nowrap; }
.capability-tag.capability-tag--vision { --el-tag-text-color: #087b68; --el-tag-bg-color: #e1f6f1; --el-tag-border-color: #b7ebdc; color: #087b68; background-color: #e1f6f1; border-color: #b7ebdc; }
.capability-tag.capability-tag--jev { --el-tag-text-color: #3f48cc; --el-tag-bg-color: #eef0ff; --el-tag-border-color: #cfd5ff; color: #3f48cc; background-color: #eef0ff; border-color: #cfd5ff; }
.full-width { width: 100%; }
.jev-preset-card { display: flex; align-items: flex-start; justify-content: space-between; gap: 12px; padding: 10px 12px; margin-bottom: 14px; border-radius: 8px; background: #f6f8ff; border: 1px solid #dbe2ff; }
.jev-preset-copy { min-width: 0; }
.jev-preset-title { font-size: 13px; font-weight: 600; line-height: 20px; color: #1F2329; }
.jev-preset-desc, .jev-preset-note { margin: 2px 0 0; font-size: 12px; line-height: 18px; color: #5b6472; }
.jev-preset-desc code { padding: 0 4px; border-radius: 4px; background: #e8edff; color: #323ba8; font-size: 11.5px; }
.jev-preset-note { color: #7a8394; }
.jev-preset-btn { flex: none; margin-top: 2px; }
.provider-form :deep(.el-form-item) { margin-bottom: 14px; }
.gateway-alert { width: 100%; margin-top: 8px; padding: 6px 10px; }
.gateway-alert :deep(.el-alert__title) { font-size: 12px; line-height: 18px; }
.field-tip { width: 100%; margin-top: 4px; font-size: 12px; line-height: 18px; color: var(--el-text-color-secondary); }
.jev-test-alert { margin-bottom: 14px; }
.test-model-label { display: inline-flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.prompt-actions { display: flex; align-items: flex-start; justify-content: space-between; gap: 8px; width: 100%; margin-top: 4px; }
.prompt-actions .field-tip { width: auto; flex: 1; margin-top: 0; }
.prompt-actions :deep(.el-button) { flex: none; }
.test-result-reason { white-space: pre-wrap; word-break: break-word; }
.llm-provider-page :deep(.provider-dialog .el-dialog__body) { max-height: calc(100vh - 210px); overflow-y: auto; padding-top: 12px; padding-bottom: 12px; }
@media (max-width: 1450px) {
  .page-card { padding-inline: 14px; }
  .llm-provider-page :deep(.el-table .cell) { padding-inline: 6px; }
}
.test-result { width: 100%; }
</style>
