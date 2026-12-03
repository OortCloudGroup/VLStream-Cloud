<template>
    <p role="status">{{ $tp(message) }}
        <el-button v-if="retryable" link type="primary" @click="refresh">{{ $tp('刷新') }}</el-button>
    </p>
</template>

<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue'
import { authManager } from '@/utils/auth'
import { getSmartTask } from '@/api/smartAnnotation'
import { bulkAnnotationReceipt } from '@/utils/assistantAnnotationReceipt.mjs'

const props = defineProps({target:{type:Object, required:true}})
const emit = defineEmits(['finished'])
const message = ref('')
const retryable = ref(false)
const controller = new AbortController()
const identity = authManager.getIdentitySnapshot()
const current = () => !controller.signal.aborted && authManager.isIdentityCurrent(identity)
let timer
let loading = false
async function refresh() {
    if (loading || !current()) return
    loading = true
    retryable.value = false
    try {
        const detail = await getSmartTask(props.target.taskId, controller.signal)
        if (!current()) return
        const receipt = bulkAnnotationReceipt(props.target, detail)
        if (receipt.complete) emit('finished', receipt.text)
        else {
            message.value = receipt.text
            timer = setTimeout(refresh, 3000)
        }
    } catch {
        if (current()) {
            message.value = '暂未核实本轮批量结果，刷新可继续查询。'
            retryable.value = true
        }
    } finally { loading = false }
}
onMounted(refresh)
onBeforeUnmount(() => { controller.abort(); clearTimeout(timer) })
</script>
