<template>
    <div class="assistant-links">
        <button type="button" :disabled="!available || busy" @click="open">{{ $tp('编辑图片标注') }}</button>
        <span v-if="message" role="status">{{ message }}</span>
        <SmartAnnotationReview v-if="item" :item="item" :labels="item.labels" :annotation-type="item.annotationType"
            :saving="busy" :allow-skip="false" :title="$tp('编辑标注')" @close="item = null" @save="save" />
    </div>
</template>
<script setup>
import { onBeforeUnmount, ref, shallowRef, watch } from 'vue'
import { ElMessageBox } from 'element-plus'
import { translatePhrase, translateUiMessage } from '@/i18n'
import { authManager } from '@/utils/auth'
import { getDatasetAnnotation, saveDatasetAnnotation } from '@/api/datasetAnnotation'
import { assistantErrorMessage } from '@/utils/assistantConversation.mjs'
import SmartAnnotationReview from '@/views/AlgorithmTraining/components/SmartAnnotationReview.vue'

const props = defineProps({ target:{type:Object,required:true}, available:Boolean })
const item = shallowRef(null)
const identity = authManager.getIdentitySnapshot()
const busy = ref(false), message = ref('')
let mounted = true
const current = () => mounted && props.available && authManager.isIdentityCurrent(identity)
async function open() {
    if (!current() || busy.value) return
    busy.value = true
    try {
        const { dataset,sample,name } = props.target
        const actual = await getDatasetAnnotation(dataset,sample)
        if (!current()) return
        if (String(actual.imageId) !== sample || actual.imageName !== name || !actual.revision) throw Error('图片已变化，请重新选择。')
        if (actual.legacyError) {
            await ElMessageBox.confirm(translatePhrase('{error}。保存时会先备份历史版本，是否重新标注？', { error: translateUiMessage(actual.legacyError) }), translatePhrase('确认历史标注格式'))
            if (!current()) return
        }
        item.value = {...actual,candidate:{boxesJson:JSON.stringify(actual.regions)}}
    } catch (error) {
        if (current() && !['cancel','close'].includes(error)) message.value = assistantErrorMessage(error)
    } finally { busy.value = false }
}
async function save(request) {
    if (!current() || !item.value || busy.value) return
    busy.value = true
    const { dataset,sample } = props.target
    try {
        await saveDatasetAnnotation(dataset,sample,{...request,revision:item.value.revision,replaceLegacy:Boolean(item.value.legacyError)})
        if (!current()) return
        item.value = null
        const saved = await getDatasetAnnotation(dataset,sample)
        if (!current()) return
        if (String(saved.imageId) !== sample || !Array.isArray(saved.regions)) throw Error('已提交保存，请重新读取图片核对标注。')
        message.value = translatePhrase('「{name}」已保存，回读到 {count} 条标注。', { name: saved.imageName, count: saved.regions.length })
    } catch (error) { if (current()) message.value = assistantErrorMessage(error) }
    finally { busy.value = false }
}
watch(() => props.available,value => { if (!value) item.value = null })
onBeforeUnmount(() => { mounted = false })
</script>
