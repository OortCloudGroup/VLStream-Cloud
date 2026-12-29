<template>
<el-dialog :model-value="modelValue" append-to-body :append-to="portal || 'body'" @update:model-value="closeDialog" :title="$tp('导入算法模型')" width="min(520px, 94vw)"
           :close-on-click-modal="!importing" :close-on-press-escape="!importing" :show-close="!importing">
  <el-form :disabled="importing || !!receipt" label-width="110px" label-position="left" v-loading="importing">
    <el-form-item :label="$tp('模型类型')" required>
      <el-select v-model="importForm.annotationType" :teleported="teleportOptions" :disabled="lockedAlgorithm" :placeholder="$tp('请选择模型类型')" style="width: 100%" @change="handleImportTypeChange">
        <el-option-group v-for="group in TASK_GROUPS" :key="group.key" :label="$tp(group.label)">
          <el-option v-for="item in group.items" :key="item.value" :label="$tp(item.label)" :value="item.value" />
        </el-option-group>
      </el-select>
    </el-form-item>
    <el-form-item :label="$tp('所属算法')" required>
      <el-select v-model="importForm.algorithmId" filterable remote :teleported="teleportOptions" :remote-method="searchImportAlgorithms"
                 :loading="importAlgorithmsLoading" :disabled="lockedAlgorithm || !importForm.annotationType"
                 :placeholder="$tp('先选择模型类型，再搜索算法')" style="width: 100%">
        <el-option v-for="item in importAlgorithmOptions" :key="item.id" :label="algorithmLabel(item)" :value="String(item.id)" />
      </el-select>
    </el-form-item>
    <el-form-item :label="$tp('模型名称')" required>
      <el-input v-model="importForm.modelName" maxlength="100" :placeholder="$tp('请输入模型名称')" />
    </el-form-item>
    <el-form-item :label="$tp('模型版本')" required>
      <el-input v-model="importForm.version" :placeholder="$tp('正整数，例如 1')" />
    </el-form-item>
    <el-form-item :label="$tp('导入方式')" required>
      <el-radio-group v-model="importForm.mode" @change="handleImportModeChange">
        <el-radio value="zip">{{ $tp('ZIP 压缩包') }}</el-radio>
        <el-radio value="files">{{ $tp('分别选择文件') }}</el-radio>
      </el-radio-group>
    </el-form-item>
    <el-form-item v-if="importForm.mode === 'zip'" :label="$tp('ZIP 文件')" required>
      <input :key="importFileInputKey" type="file" accept=".zip" :aria-label="$tp('ZIP 文件')" :disabled="importing || !!receipt" @change="selectImportArchive" />
    </el-form-item>
    <el-form-item v-else :label="$tp(audio ? '模型文件' : 'PT 文件')" required>
      <input :key="importFileInputKey" type="file" :accept="audio ? '.' + AUDIO_MODEL_EXTENSIONS.join(',.') : '.pt'" :aria-label="$tp(audio ? '模型文件' : 'PT 文件')" :disabled="importing || !!receipt" @change="selectImportFile" />
    </el-form-item>
    <el-form-item v-if="importForm.mode === 'files'" :label="$tp(audio ? '配置文件（可选）' : '类别配置')" :required="!audio">
      <input :key="importFileInputKey" type="file" :accept="audio ? '.yaml,.yml,.json' : '.yaml,.yml'" :aria-label="$tp('类别配置')" :disabled="importing || !!receipt" @change="selectImportYaml" />
    </el-form-item>
    <el-form-item :label="$tp('描述')">
      <el-input v-model="importForm.description" type="textarea" :rows="2" maxlength="200" />
    </el-form-item>
    <el-alert type="info" :closable="false"
              :title="$tp(audio ? '支持 PT、PTH、ONNX、BIN、SafeTensors 或 ZIP 原包（≤500 MiB）。分别选择文件时可附 YAML 或 JSON（≤1 MiB）。' : 'ZIP 中放一份 .pt 和一份类别 YAML；也可分别选择两个文件。类别编号和顺序须与模型一致。导入后可下载 PT，转换需另行发起。')" />
    <el-alert v-if="notice" type="warning" :closable="false" :title="notice" />
    <el-progress v-if="importing" :percentage="importProgress" style="margin-top: 16px" />
  </el-form>
  <template #footer>
    <el-button :disabled="importing" @click="closeDialog(false)">{{ $tp(receipt ? '关闭' : '取消') }}</el-button>
    <el-button v-if="receipt?.id" type="primary" :loading="importing" @click="recheckReceipt">{{ $tp('重新核对模型详情') }}</el-button>
    <el-button v-else-if="!receipt" type="primary" :loading="importing" :disabled="lockedAlgorithm && !importForm.algorithmId" @click="handleImportSubmit">{{ $tp('导入') }}</el-button>
  </template>
</el-dialog>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { translatePhrase as uiText } from '@/i18n'
import { getAlgorithmById, getAlgorithmPage } from '@/api/algorithmManagement'
import { getModelById, importModelArchive, importModelFiles } from '@/api/algorithmModel'
import { captureComputeIdentity } from '@/utils/computeIdentityRequest'
import { TASK_GROUPS, isAudioModelType, AUDIO_MODEL_EXTENSIONS, algorithmModelType, buildModelImport, matchesImportAlgorithm, modelImportId,
    modelImportTypes as importTaskTypes, verifiedModelImport } from '@/utils/modelImport.mjs'

const audio = computed(() => isAudioModelType(importForm.value.annotationType))
const props = defineProps({
    modelValue: Boolean,
    initialValues: { type: Object, default: () => ({}) },
    portal: { type: [String, Object], default: 'body' }
})
const emit = defineEmits(['update:modelValue', 'imported', 'unverified'])
const importing = ref(false)
const importProgress = ref(0)
const importAlgorithmsLoading = ref(false)
const importAlgorithmOptions = ref([])
function algorithmLabel(item) {
    const rawName = item.name || '未命名算法'
    const name = item.name || uiText('未命名算法')
    const peers = importAlgorithmOptions.value.filter(option => (option.name || '未命名算法') === rawName && String(option.id) !== String(item.id))
    if (!peers.length) return name
    const id = String(item.id)
    let length = 4
    while (length < id.length && peers.some(other => String(other.id).endsWith(id.slice(-length)))) length++
    return uiText('{name}（尾号 {tail}）', { name, tail: id.slice(-length) })
}
const importFileInputKey = ref(0)
const receipt = ref(null)
const notice = ref('')
const importForm = ref({})
const lockedAlgorithm = computed(() => props.initialValues?.algorithmId != null && props.initialValues.algorithmId !== '')
const teleportOptions = computed(() => !props.portal || props.portal === 'body' || props.portal === document.body)
let session
let searchRevision = 0

function canUse(opened) {
    if (!opened || !props.modelValue || opened !== session) return false
    try {
        opened.assertCurrent()
        return true
    } catch {
        session = null
        emit('update:modelValue', false)
        return false
    }
}

function closeDialog(value) {
    if (value || importing.value || !canUse(session)) return
    endSession()
    emit('update:modelValue', false)
}

function endSession() {
    const opened = session
    session = null
    if (!opened || !receipt.value) return
    try { opened.assertCurrent() } catch { return }
    emit('unverified', { id: receipt.value.id || null })
}

function selectAlgorithm(row) {
    importForm.value.annotationType = algorithmModelType(row)
    importForm.value.algorithmId = modelImportId(row.id)
    if (!importAlgorithmOptions.value.some(option => modelImportId(option.id) === importForm.value.algorithmId)) {
        importAlgorithmOptions.value = [row, ...importAlgorithmOptions.value]
    }
}

async function searchImportAlgorithms(query = '', preselect = false) {
    const opened = session
    if (!canUse(opened)) return
    const revision = ++searchRevision
    const annotationType = importForm.value.annotationType
    const type = importTaskTypes.find(item => item.value === annotationType)
    const name = String(query || '').trim()
    importAlgorithmsLoading.value = true
    try {
        const categories = type ? type.categories : [undefined]
        const pages = await Promise.all(categories.map(category => getAlgorithmPage({ current: 1, size: 100, name, category, forModelBinding: true })))
        if (!canUse(opened) || revision !== searchRevision) return
        const rows = pages.flatMap(page => page?.data?.records || []).filter(row => matchesImportAlgorithm(row, { annotationType }))
        importAlgorithmOptions.value = rows
        if (!preselect || !name) return
        const exact = rows.filter(row => row.name === name)
        const complete = pages.every(page => page.data?.total != null && Number(page.data.total) <= page.data.records.length)
        if (complete && exact.length === 1) selectAlgorithm(exact[0])
        else notice.value = uiText('请选择模型类型和对应的算法编号')
    } catch (error) {
        if (canUse(opened) && revision === searchRevision) notice.value = uiText('加载算法失败：') + error.message
    } finally {
        if (opened === session && revision === searchRevision) importAlgorithmsLoading.value = false
    }
}

async function openDialog(initial) {
    const opened = captureComputeIdentity()
    session = opened
    searchRevision++
    importAlgorithmsLoading.value = false
    importing.value = false
    importProgress.value = 0
    receipt.value = null
    notice.value = ''
    importAlgorithmOptions.value = []
    importFileInputKey.value++
    importForm.value = {
        annotationType: initial.annotationType || '', algorithmId: '', modelName: initial.name || '',
        version: String(initial.version ?? '1'), description: '', mode: initial.mode === 'files' ? 'files' : 'zip',
        file: null, dataYaml: null, archive: null
    }
    if (!lockedAlgorithm.value) {
        if (initial.algorithmName || initial.annotationType) await searchImportAlgorithms(initial.algorithmName, true)
        return
    }
    try {
        const id = modelImportId(initial.algorithmId)
        if (!id) throw new Error('算法编号无效')
        const row = (await getAlgorithmById(id))?.data
        if (!canUse(opened)) return
        if (!matchesImportAlgorithm(row, initial)) throw new Error('算法编号、名称或模型类型不匹配')
        selectAlgorithm(row)
    } catch (error) {
        if (canUse(opened)) notice.value = uiText(error.message)
    }
}

// Vue patches modelValue and initialValues in the same render. Read them once both are current.
watch(() => props.modelValue, open => {
    if (open) openDialog(props.initialValues || {})
    else endSession()
}, { immediate: true, flush: 'pre' })
onBeforeUnmount(() => { session = null })

function handleImportTypeChange() {
    handleImportModeChange()
    importForm.value.algorithmId = ''
    importAlgorithmOptions.value = []
    notice.value = ''
    searchImportAlgorithms(props.initialValues?.algorithmName, true)
}

function handleImportModeChange() {
    Object.assign(importForm.value, { file: null, dataYaml: null, archive: null })
    importFileInputKey.value++
}
const selectImportFile = event => { importForm.value.file = event.target.files?.[0] || null }
const selectImportYaml = event => { importForm.value.dataYaml = event.target.files?.[0] || null }
const selectImportArchive = event => { importForm.value.archive = event.target.files?.[0] || null }

async function verifyReceipt(opened) {
    const { id, expected } = receipt.value
    if (!id) {
        notice.value = uiText('未收到模型编号，请在算法模型页核对本次导入。')
        return
    }
    try {
        const detail = (await getModelById(id))?.data
        if (!canUse(opened)) return
        const model = verifiedModelImport(id, expected, detail)
        receipt.value = null
        emit('imported', model)
        emit('update:modelValue', false)
        ElMessage.success(uiText('模型与类别配置已导入'))
    } catch {
        if (canUse(opened)) notice.value = uiText('已收到保存回执，模型详情尚待核对。') + ' #' + id
    }
}

async function recheckReceipt() {
    const opened = session
    if (!canUse(opened) || importing.value || !receipt.value?.id) return
    importing.value = true
    try {
        await verifyReceipt(opened)
    } finally {
        if (session === opened) importing.value = false
    }
}

async function handleImportSubmit() {
    const opened = session
    if (!canUse(opened) || importing.value || receipt.value) return
    let request
    try {
        request = buildModelImport(importForm.value)
    } catch (error) {
        ElMessage.warning(uiText(error.message))
        return
    }
    const send = importForm.value.mode === 'zip' ? importModelArchive : importModelFiles
    importing.value = true
    notice.value = ''
    try {
        const target = (await getAlgorithmById(request.expected.algorithmId))?.data
        if (!canUse(opened)) return
        if (!matchesImportAlgorithm(target, { ...request.expected,
            algorithmName: lockedAlgorithm.value ? props.initialValues.algorithmName : undefined })) {
            throw new Error('所属算法或模型类型已变化，请重新选择')
        }
        receipt.value = { expected: request.expected, id: '' }
        const response = await send(request.payload, progress => {
            if (opened === session && progress.total) importProgress.value = Math.min(99, Math.round(progress.loaded * 100 / progress.total))
        })
        if (!canUse(opened)) return
        importProgress.value = 100
        receipt.value = { expected: request.expected, id: modelImportId(response?.data?.id) }
        await verifyReceipt(opened)
    } catch (error) {
        if (!canUse(opened)) return
        const rejection = error?.data?.msg || error?.data?.message
        const rejectedByImport = /^(?:导入算法模型失败|从 ZIP 导入算法模型失败)[：:]/.test(rejection || '')
        if (receipt.value && !rejectedByImport) {
            notice.value = uiText('未收到保存回执，请在算法模型页核对本次导入。')
        } else {
            receipt.value = null
            notice.value = uiText('导入失败：') + uiText(rejection || error.message)
        }
    } finally {
        if (session === opened) importing.value = false
    }
}
</script>
