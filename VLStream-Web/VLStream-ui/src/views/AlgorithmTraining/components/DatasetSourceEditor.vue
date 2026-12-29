<template>
    <el-dialog :model-value="true" @update:model-value="value => { if (!value && !saving) emit('close') }" :title="form.id ? $tp('编辑数据来源') : $tp('添加数据来源')" width="min(680px, 94vw)" :close-on-click-modal="!saving" :close-on-press-escape="!saving" :show-close="!saving" :append-to="portal" :append-to-body="s3Only" :z-index="s3Only ? 2400 : undefined">
      <el-form label-width="110px" autocomplete="off">
        <el-form-item :label="$tp('来源名称')" required><el-input v-model="form.name" maxlength="100" /></el-form-item>
        <el-form-item v-if="!s3Only" :label="$tp('来源类型')"><el-radio-group v-model="form.sourceType" :disabled="Boolean(form.id)"><el-radio label="s3">{{ $tp('S3 对象存储') }}</el-radio><el-radio label="public">{{ $tp('公开文件链接') }}</el-radio></el-radio-group></el-form-item>
        <el-form-item :label="form.sourceType === 's3' ? 'Endpoint' : $tp('文件地址')" required><el-input v-model="form.endpoint" :placeholder="form.sourceType === 's3' ? 'https://s3.example.com' : $tp('可直接下载的图片、视频或 ZIP 地址')" maxlength="1000" /></el-form-item>
        <template v-if="form.sourceType === 's3'">
          <el-form-item label="Region"><el-input v-model="form.region" placeholder="us-east-1" maxlength="100" /></el-form-item><el-form-item label="Bucket" required><el-input v-model="form.bucketName" maxlength="255" /></el-form-item><el-form-item label="Prefix"><el-input v-model="form.keyPrefix" :placeholder="$tp('可选，例如 datasets/cars/')" maxlength="1000" /></el-form-item>
          <el-form-item :label="$tp('访问方式')"><el-checkbox v-model="form.anonymous">{{ $tp('匿名访问公开 Bucket') }}</el-checkbox></el-form-item>
          <template v-if="!form.anonymous"><el-form-item label="Access Key"><el-input v-model="form.accessKey" type="password" show-password autocomplete="new-password" :placeholder="form.id ? $tp('留空保留原凭据') : $tp('来源的只读 Access Key')" /></el-form-item><el-form-item label="Secret Key"><el-input v-model="form.secretKey" type="password" show-password autocomplete="new-password" /></el-form-item><el-form-item label="Session Token"><el-input v-model="form.sessionToken" type="password" show-password autocomplete="new-password" :placeholder="$tp('可选，临时凭据时填写')" /></el-form-item></template>
        </template>
        <el-form-item :label="$tp('说明')"><el-input v-model="form.description" type="textarea" maxlength="1000" :placeholder="$tp('可记录数据集来源、版本、使用许可及标注格式')" /></el-form-item>
      </el-form>
      <p class="source-tip">{{ form.sourceType === 's3' ? $tp('仅使用列举和读取权限，不写入或修改外部 Bucket。凭据保存在服务端，编辑时不回显。') : $tp('支持 GitHub、Gitee、GitCode、Hugging Face 等公开文件。需提供实际图片、视频或 ZIP 文件链接；暂不支持登录资源和 Parquet/TAR。') }}</p>
      <template #footer><el-button :disabled="saving" @click="emit('close')">{{ $tp('取消') }}</el-button><el-button type="primary" :loading="saving" @click="save">{{ $tp('保存来源') }}</el-button></template>
    </el-dialog>
</template>

<script setup>
import { onBeforeUnmount, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { translatePhrase as uiText } from '@/i18n'
import { saveDatasetSource } from '@/api/datasetImport'
import { authManager } from '@/utils/auth'

const props = defineProps({ row: { type: Object, default: () => ({}) }, s3Only: Boolean, available: { type: Function, default: () => true } })
const emit = defineEmits(['close', 'saved'])
const portal = document.fullscreenElement || document.body
const identity = authManager.getIdentitySnapshot()
const saving = ref(false)
const form = reactive({
    id: props.row.id, name: props.row.name || '', sourceType: props.s3Only ? 's3' : props.row.sourceType || 's3',
    endpoint: props.row.endpoint || '', region: props.row.region || 'us-east-1', bucketName: props.row.bucketName || '',
    keyPrefix: props.row.keyPrefix || '', description: props.row.description || '',
    anonymous: props.row.id ? !props.row.credentialsConfigured : false, accessKey: '', secretKey: '', sessionToken: '',
})
let mounted = true
const current = () => mounted && authManager.isIdentityCurrent(identity)
function clearCredentials() {
    form.accessKey = ''
    form.secretKey = ''
    form.sessionToken = ''
}
async function save() {
    if (saving.value || !current()) return
    if (!props.available()) { emit('close'); return }
    if (!form.name.trim() || !form.endpoint.trim()) return ElMessage.warning(uiText('填写来源名称和地址'))
    saving.value = true
    try {
        const payload = {...form}
        if (form.sourceType !== 's3' || form.anonymous) { delete payload.accessKey; delete payload.secretKey; delete payload.sessionToken }
        const saved = await saveDatasetSource(form.id, payload)
        if (!current()) return
        clearCredentials()
        if (!saved?.id || saved.sourceType !== form.sourceType || (form.id && String(saved.id) !== String(form.id))) {
            emit('close')
            ElMessage.warning(uiText('保存回执暂未取得，请先刷新来源列表。'))
            return
        }
        emit('saved', {id:saved?.id, sourceType:saved?.sourceType})
        emit('close')
        ElMessage.success(uiText('来源已保存'))
    } catch (error) {
        if (!current()) return
        if (!error.response && /network|timeout|fetch|connection|网络|超时/i.test(error.message || '')) {
            emit('close')
            ElMessage.warning(uiText('保存回执暂未取得，请先刷新来源列表。'))
        } else ElMessage.error(error.message)
    } finally { if (mounted) saving.value = false }
}
onBeforeUnmount(() => { mounted = false; clearCredentials() })
</script>

<style scoped>
.source-tip { color: #909399; font-size: 13px; line-height: 1.8; }
</style>
