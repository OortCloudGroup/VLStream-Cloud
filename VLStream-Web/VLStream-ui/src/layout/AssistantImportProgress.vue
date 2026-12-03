<template>
    <p role="status">{{ $tp(message) }}
        <el-button v-if="failed" link type="primary" @click="refresh">{{ $tp('刷新') }}</el-button>
    </p>
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue'
import { authManager } from '@/utils/auth'
import { getDatasetUpload } from '@/api/datasetImport'
import { remoteImportProgress } from '@/utils/assistantDatasetFlows.mjs'

const props = defineProps({ target: { type: Object, required: true } })
const emit = defineEmits(['finished'])
const message = ref('正在核对导入结果…')
const failed = ref(false)
const identity = authManager.getIdentitySnapshot()
const controller = new AbortController()
const current = () => !controller.signal.aborted && authManager.isIdentityCurrent(identity)
let timer
async function refresh() {
    if (!current()) return
    failed.value = false
    try {
        const {job} = await getDatasetUpload(props.target.jobId, controller.signal)
        if (!current()) return
        const result = remoteImportProgress(props.target, job)
        message.value = result.text
        if (result.complete) emit('finished', result.text)
        else timer = setTimeout(refresh, 2500)
    } catch {
        if (!current()) return
        message.value = '暂未核实原导入任务的结果，可刷新后继续查询。'
        failed.value = true
    }
}
onMounted(refresh)
onBeforeUnmount(() => { controller.abort(); clearTimeout(timer) })
</script>
