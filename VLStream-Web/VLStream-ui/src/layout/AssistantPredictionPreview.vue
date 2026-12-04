<template>
    <div v-if="available">
        <small v-if="message" role="status">{{ $tp(message) }}</small>
        <button v-if="!selection && !loading" type="button" class="preview-button" @click="open">{{ $tp('查看原图与标注') }}</button>
        <small v-if="hint && !selection && !message">{{ $tp(hint) }}</small>
        <SmartAnnotationReview v-if="selection" :item="selection.item" :labels="selection.labels"
            :annotation-type="selection.item.annotationType" :llm="selection.llm" :read-only="Boolean(selection.readOnlyReason) || !displayed" :saving="saving" :read-only-reason="selection.readOnlyReason"
            :title="$tp('待审候选') + ' · ' + $tp(selection.review)" @preview-ready="markDisplayed" @close="close" @save="save" />
    </div>
</template>

<script setup>
import { shallowRef, watch, onBeforeUnmount } from 'vue'
import { ElMessage } from 'element-plus'
import { authManager } from '@/utils/auth'
import SmartAnnotationReview from '@/views/AlgorithmTraining/components/SmartAnnotationReview.vue'

const props = defineProps({ target:{type:Object,required:true}, available:Boolean, load:{type:Function,required:true}, review:{type:Function,required:true}, allowed:{type:Function,required:true} })
const emit = defineEmits(['reviewed'])
const selection = shallowRef(null)
const message = shallowRef('')
const hint = shallowRef('')
const loading = shallowRef(false)
const saving = shallowRef(false)
const displayed = shallowRef(false)
let request, url
function close() {
    request?.abort()
    request = undefined
    if (url) URL.revokeObjectURL(url)
    url = undefined
    selection.value = null
    message.value = ''
    loading.value = false
    saving.value = false
    displayed.value = false
}
async function open() {
    close()
    if (!props.available) return
    hint.value = ''
    const controller = new AbortController()
    request = controller
    const identity = authManager.getIdentitySnapshot()
    const current = () => request === controller && props.available && authManager.isIdentityCurrent(identity)
    message.value = '正在读取候选原图和标注…'
    loading.value = true
    try {
        const result = await props.load(props.target,{current,allowed:props.allowed,signal:controller.signal})
        if (!current()) return
        url = URL.createObjectURL(result.blob)
        const image = new Image()
        image.src = url
        try { await image.decode() } catch { throw Error('原图解码失败，请重新打开候选。') }
        if (!current()) return
        if (image.naturalWidth !== result.item.width || image.naturalHeight !== result.item.height)
            throw Error('原图尺寸与候选标注不一致，请重新打开候选。')
        selection.value = {...result,item:{...result.item, previewUrl:url}}
        message.value = ''
    } catch (error) {
        if (current()) {
            close()
            message.value = error?.message || '候选原图或标注读取失败。'
        }
    } finally {
        if (current()) loading.value = false
    }
}
function markDisplayed({url:source, acceptHint}) {
    if (!props.available || displayed.value || !selection.value || selection.value.item.previewUrl !== source) return
    try {
        selection.value.markViewed(acceptHint)
        displayed.value = true
        hint.value = selection.value.readOnlyReason || acceptHint || (selection.value.item.annotationType==='object_detection'
            ? '可回复“把第一个目标改成……”修改类别，也可以确认或跳过这张图。' : '可回复“确认这张的标注”或“跳过这张”。')
    } catch (error) {
        close()
        message.value = error.message
    }
}
async function save(decision) {
    if (!props.available || !selection.value || selection.value.readOnlyReason || !displayed.value || saving.value) return
    const controller = request
    const identity = authManager.getIdentitySnapshot()
    const current = () => request === controller && props.available && authManager.isIdentityCurrent(identity)
    saving.value = true
    try {
        const receipt = await props.review(props.target, decision, {current, allowed:props.allowed, signal:controller.signal})
        if (!current()) return
        close()
        emit('reviewed', receipt)
    } catch (error) {
        if (current()) ElMessage.warning(error.message || '无法核实本次复核结果。')
    } finally {
        if (current()) saving.value = false
    }
}
watch(() => [props.available,props.target], open, {immediate:true,flush:'sync'})
onBeforeUnmount(close)
</script>

<style scoped>
.preview-button { border: 0; border-radius: 999px; padding: 6px 12px; color: var(--el-color-primary); background: var(--el-color-primary-light-9); cursor: pointer; }
</style>
