<template>
  <div ref="anchor" class="hosting-anchor" @pointerdown.stop @mousedown.stop @click.stop @dblclick.stop @dragstart.prevent.stop>
    <div v-if="state.rule || (!open && (state.warning || state.unread))" class="hosting-badge" :class="{ alarm: state.unread || state.warning }">
      <button class="badge-open" :title="state.warning || state.alert || state.rule?.text" @click="hosting.open(windowId)">
        <i></i>
        <span v-if="state.warning">{{ $tp('托管提示') }} · {{ state.warning }}</span>
        <span v-else-if="state.unread" data-i18n-ignore>{{ $tp('提醒') }} · {{ state.alert }}</span>
        <span v-else>{{ $tp(state.speechError ? '仅文字提醒' : '值守中') }} · {{ state.seconds }}s</span>
      </button>
      <button v-if="state.rule" class="quick-stop" :aria-label="$tp('停止值守')" @click="session.stop()">{{ $tp('停止') }}</button>
    </div>
  </div>
</template>

<script setup>
import { inject, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { ElNotification } from 'element-plus'
import { analyzeVideoWindow, reportVideoAlert, synthesizeVideoAlert } from '@/api/videoSquareHosting'
import { saveAssistantTurn } from '@/api/businessAssistant'
import { assistantKey } from '@/utils/assistantConversation.mjs'
import { createWindowHosting, initialHosting } from '@/utils/videoSquareHosting.mjs'
import { currentRequestIdentity } from '@/utils/sessionExpiry'

const props = defineProps({
  source: Object, number: Number, name: String, open: Boolean, windowId: String,
})
const { hosting } = inject(assistantKey)
const anchor = ref(null)
const state = reactive(initialHosting())
const identity = currentRequestIdentity()
const notifications = new Set()
const session = createWindowHosting({
  state, source: props.source, number: () => props.number, analyze: analyzeVideoWindow, speech: synthesizeVideoAlert,
  saveTurn: saveAssistantTurn, report: reportVideoAlert,
  onAlert(message) {
    const notice = ElNotification({
      title: 'AI托管 · 窗口 ' + props.number + ' · ' + props.name,
      message: message.text + (message.eventId ? ' · 平台事件 #' + message.eventId : ''),
      type: message.eventId ? 'warning' : 'error', duration: 9000,
      appendTo: document.fullscreenElement || document.body,
      onClick: () => hosting.open(props.windowId),
      onClose: () => notifications.delete(notice),
    })
    notifications.add(notice)
  },
  resolveVideo() {
    const current = currentRequestIdentity()
    if (Object.keys(identity).some(key => identity[key] !== current[key])) return null
    const cell = anchor.value?.closest('.video-window')
    const player = cell?.querySelector('.square-device-player[data-preview-device]')
    if (!props.source || !player || cell.dataset.cameraId !== props.source.catalogId ||
        player.dataset.previewDevice !== props.source.catalogId ||
        player.dataset.previewSource !== props.source.protocol + ':' + props.source.rowId) return null
    return player.querySelector('video')
  },
})
const unregister = hosting.register({
  key: props.windowId, source: props.source, session, state,
  get name() { return props.name },
  get number() { return props.number },
})
watch(() => [props.open, state.messages.at(-1)], () => {
  if (props.open) state.unread = 0
})
onBeforeUnmount(() => {
  session.stop()
  unregister()
  notifications.forEach(notice => notice.close())
})
</script>

<style scoped>
.hosting-anchor { position:absolute; bottom:10px; left:10px; max-width:calc(100% - 20px); z-index:28; pointer-events:auto; }
.hosting-badge, .badge-open { display:flex; align-items:center; gap:8px; }
.hosting-badge { color:#f3f7ff; padding:4px 9px; font-size:12px; line-height:20px; border-radius:8px; background:#0d1c27ec; border:1px solid #ffffff24; }
.hosting-badge button { color:inherit; background:none; border:0; cursor:pointer; font:inherit; padding:0; flex:none; }
.hosting-badge .badge-open { min-width:0; flex:1; }
.badge-open span { overflow:hidden; text-overflow:ellipsis; white-space:nowrap; min-width:0; }
.badge-open i { width:7px; height:7px; border-radius:50%; background:#4ad8a5; flex:none; }
.alarm i { background:#ffb44d; }
.alarm span { color:#ffce8a; }
.hosting-badge .quick-stop { border-left:1px solid #ffffff40; padding-left:8px; }
@container video-slot (max-width:180px) {
  .hosting-anchor { bottom:3px; left:3px; max-width:calc(100% - 6px); }
  .hosting-badge { gap:4px; padding:2px 4px; }
}
</style>
