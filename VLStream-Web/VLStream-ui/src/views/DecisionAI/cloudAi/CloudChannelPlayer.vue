<template>
  <div class="channel-player">
    <span v-if="error" role="status">{{ $tp('预览会话已结束，请重新播放') }}</span>
    <EhomePlayer v-else-if="channel?.flv" :url="channel.flv" />
    <RtcPlayer v-else-if="channel?.rtc" :video-url="channel.rtc" @status-change="onStatus" />
    <span v-else>{{ $tp('正在连接视频源') }}</span>
  </div>
</template>
<script setup>
import { ref, onMounted, onBeforeUnmount } from 'vue'
import { cloudDevice } from '@/api/cloudDevice'
import { authManager } from '@/utils/auth'
import EhomePlayer from '@/views/ehome/device/EhomePlayer.vue'
import RtcPlayer from '@/components/rtcPlayer/index.vue'
import { openChannel } from './cloudPlayback.mjs'

const props = defineProps({ source: { type: Object, required: true } })
const channel = ref(null), error = ref(false)
const identity = authManager.getIdentitySnapshot()
let stop
function failed() {
  stop?.()
  error.value = true
}
function onStatus(event) { if (event.state === 'failed') failed() }
onMounted(() => {
  stop = openChannel(props.source, cloudDevice, () => authManager.isIdentityCurrent(identity),
    location.protocol === 'https:', value => { channel.value = value }, failed)
})
onBeforeUnmount(() => stop?.())
</script>
<style scoped>
.channel-player { width: 100%; height: 100%; display: grid; place-items: center; color: #c3cfe1; }
.channel-player :deep(.ehome-player) { min-height: 0; }
</style>
