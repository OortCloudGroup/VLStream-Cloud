<template>
    <div>
        <label v-if="available && !busy && !finished">
            {{ $tp('选择要导入的文件') }}
            <input type="file" multiple :accept="attachment.format === 'none' ? '.jpg,.jpeg,.png,.bmp,.mp4,.mov,.zip' : '.zip'" @change="start" />
        </label>
        <p v-if="message" role="status">{{ message }}</p>
    </div>
</template>

<script setup>
import { ref, onBeforeUnmount } from 'vue'
import { authManager } from '@/utils/auth'
import { getDataProject } from '@/api/dataManagement'
import { getDatasetUpload, importCapabilities } from '@/api/datasetImport'
import { uploadDatasetFile } from '@/utils/datasetFileUpload'
import { assistantErrorMessage } from '@/utils/assistantConversation.mjs'

const props = defineProps({ attachment: { type: Object, required: true }, available: Boolean })
const busy = ref(false), finished = ref(false), message = ref('')
const identity = authManager.getIdentitySnapshot()
const controller = new AbortController()
const current = () => !controller.signal.aborted && authManager.isIdentityCurrent(identity)
const terminal = new Set(['COMPLETED', 'PARTIAL', 'FAILED', 'CANCELLED', 'EXPIRED'])
const wait = () => new Promise(resolve => setTimeout(resolve, 1500))

async function start(event) {
    const files = Array.from(event.target.files || [])
    event.target.value = ''
    if (!files.length || !props.available || busy.value || !current()) return
    if (files.length > 500) { message.value = '每次可选择最多 500 个文件。'; return }
    const { id, name, format } = props.attachment
    busy.value = true
    const receipts = []
    try {
        const project = await getDataProject(id)
        if (!current() || String(project.id) !== id || project.annotationName !== name) throw Error('数据集已变化，请重新选择。')
        const limits = await importCapabilities()
        for (const file of files) {
            const job = await uploadDatasetFile({ file, datasetId: id, annotationFormat: format, limits,
                signal: controller.signal, current, progress: (phase, percent) => {
                    if (current()) message.value = receipts.concat(file.name + ' · ' + phase + ' ' + Math.round(percent) + '%').join('\n')
                } })
            const key = String(job.id)
            while (current()) {
                const state = (await getDatasetUpload(key)).job
                if (!current()) return
                if (String(state?.id) !== key || String(state.datasetId) !== id) throw Error('导入回执与所选数据集或任务不一致。')
                const line = file.name + ' · ' + state.jobState + ' · 任务 ' + key
                if (terminal.has(state.jobState)) {
                    receipts.push(line + ' · 成功 ' + state.importedFiles + '，跳过 ' + state.skippedFiles + '，失败 ' + state.failedFiles)
                    break
                }
                message.value = receipts.concat(line).join('\n')
                await wait()
            }
            if (!current()) return
        }
        message.value = receipts.join('\n')
        finished.value = true
    } catch (e) {
        if (current()) message.value = receipts.concat(assistantErrorMessage(e, '导入未完成，可重新选择原文件续传。')).join('\n')
    } finally { busy.value = false }
}
onBeforeUnmount(() => controller.abort())
</script>
