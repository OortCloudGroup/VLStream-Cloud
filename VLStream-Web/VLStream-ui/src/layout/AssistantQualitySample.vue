<template>
    <div v-if="media" class="quality-media">
        <video v-if="media.type === 'video'" :src="media.url" :aria-label="media.name"
            controls preload="metadata" referrerpolicy="no-referrer" @error="unavailable" />
        <img v-else :src="media.url" :alt="media.name" referrerpolicy="no-referrer" @error="unavailable" />
    </div>
    <small v-else-if="message" role="status">{{ $tp(message) }}</small>
</template>

<script setup>
import { shallowRef, watch } from 'vue'
import { getDataSample } from '@/api/dataManagement'
import { authManager } from '@/utils/auth'

const props = defineProps({target:{type:Object,required:true}, available:Boolean})
const media = shallowRef(null)
const message = shallowRef('')
function unavailable() {
    media.value = null
    message.value = '暂时无法预览原始素材。'
}
watch(() => [props.available, props.target], async ([available, target], _, onCleanup) => {
    let current = true
    onCleanup(() => { current = false })
    media.value = null
    message.value = ''
    if (!available) return
    const identity = authManager.getIdentitySnapshot()
    const live = () => current && authManager.isIdentityCurrent(identity)
    try {
        const sample = await getDataSample(target.project, target.sample)
        if (!live()) return
        if (String(sample.id) !== target.sample || !sample.previewUrl || !['image','video'].includes(sample.mediaType)) return unavailable()
        const url = new URL(sample.previewUrl, location.href)
        if (!['http:', 'https:'].includes(url.protocol)) return unavailable()
        media.value = {url:url.href, type:sample.mediaType, name:sample.imageName}
    } catch { if (live()) unavailable() }
}, {immediate:true})
</script>

<style scoped>
.quality-media img, .quality-media video { display: block; max-width: 100%; max-height: 240px; object-fit: contain; border-radius: 8px; }
</style>
