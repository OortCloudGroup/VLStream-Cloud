<template>
  <section class="history-view" :aria-label="$tp('历史对话')">
    <div class="bar">
      <button type="button" @click="back">‹ {{ $tp(detail ? '历史对话' : '返回当前对话') }}</button>
      <strong>{{ $tp(detail ? (detail.source ? '视频问答' : '业务问答') : '历史对话') }}</strong>
      <button v-if="detail && canResume" type="button" :disabled="busy || pending" @click="resume">{{ $tp('继续对话') }} ›</button>
    </div>
    <div ref="body" class="records">
      <p v-if="error" class="error" role="alert">{{ error }}</p>
      <template v-if="!detail">
        <p v-if="!rows.length && !busy && !error">{{ $tp('暂无历史对话') }}</p>
        <article v-for="record in rows" :key="record.id">
          <div class="row">
            <button class="pick" type="button" :disabled="busy" @click="read(record)">
              <span data-i18n-ignore>{{ record.title }}</span>
              <small>{{ $tp(record.kind === 'video' ? 'AI托管' : '业务问答') }} · {{ date(record.updatedAt) }}</small>
            </button>
            <button type="button" class="danger" :disabled="busy" :aria-label="$tp('删除对话') + ' ' + record.title"
              @click="confirmId = record.id">{{ $tp('删除') }}</button>
          </div>
          <div v-if="confirmId === record.id" class="confirmation">
            <span>{{ $tp('永久删除这段对话？平台事件和抓拍将保留。') }}</span>
            <button type="button" @click="confirmId = ''">{{ $tp('取消') }}</button>
            <button type="button" class="danger" :disabled="busy" @click="remove(record)">{{ $tp('确认删除') }}</button>
          </div>
        </article>
        <button v-if="more" type="button" :disabled="busy" @click="load">{{ $tp('更多对话') }}</button>
      </template>
      <template v-else>
        <button v-if="detail.more" type="button" :disabled="busy" @click="read(detail, true)">{{ $tp('查看更早的消息') }}</button>
        <p v-if="detail.source && !canResume">{{ $tp('这是历史记录。要继续提问，请先在对应实时窗口点 AI托管，再从历史对话打开此记录。') }}</p>
        <p v-else>{{ $tp('历史内容仅供回看，继续对话不会恢复值守或执行旧操作。') }}</p>
        <article v-for="item in detail.messages" :key="item.cursorId" class="message" data-i18n-ignore>
          <small>{{ date(item.createdAt) }}</small>
          <div v-if="item.question" class="question">{{ item.question }}</div>
          <div :class="{ alarm: item.eventId }">{{ item.answer }}</div>
          <AssistantEventLink v-if="item.eventId" :event-id="String(item.eventId)" :conversation-id="detail.id"
            :multi="multi" :allowed="canViewEvents" />
        </article>
      </template>
      <p v-if="busy" role="status">{{ $tp('正在加载…') }}</p>
    </div>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref } from 'vue'
import { deleteAssistantHistory, listAssistantHistory, loadAssistantHistory } from '@/api/businessAssistant'
import { sameVideoSource } from '@/utils/assistantHosting.mjs'
import { assistantErrorMessage } from '@/utils/assistantConversation.mjs'
import AssistantEventLink from './AssistantEventLink.vue'

const props = defineProps({ active: Object, entries: Array, pending: Boolean, canViewEvents: Boolean, currentId: String,
  multi: Boolean, onRemoved: { type: Function, required: true } })
const emit = defineEmits(['return', 'resume'])
const busy = ref(false), error = ref(''), confirmId = ref(''), body = ref(null)
const rows = ref([]), detail = ref(null), more = ref(false)
const controller = new AbortController()
const canResume = computed(() => !detail.value?.source || sameVideoSource(props.active?.source, detail.value.source))
const date = value => new Date(Number(value)).toLocaleString()
let page = 1

async function run(fn) {
  if (busy.value) return
  busy.value = true
  error.value = ''
  try { await fn() }
  catch (e) { if (!controller.signal.aborted) error.value = assistantErrorMessage(e, '历史对话加载失败') }
  finally { busy.value = false }
}
function load() {
  return run(async () => {
    const list = await listAssistantHistory(page, controller.signal)
    more.value = list.length > 20
    const ids = new Set(rows.value.map(row => row.id))
    rows.value.push(...list.slice(0, 20).filter(row => !ids.has(row.id)))
    page++
  })
}
function read(record, earlier = false) {
  return run(async () => {
    const before = earlier ? record.messages[0].cursorId : 0
    const result = await loadAssistantHistory(record.id, before, controller.signal)
    detail.value = { ...result, id: record.id, messages: [...result.messages, ...(earlier ? record.messages : [])] }
    confirmId.value = ''
    if (body.value) body.value.scrollTop = 0
  })
}
function back() {
  if (detail.value) {
    detail.value = null
    error.value = ''
    if (body.value) body.value.scrollTop = 0
  } else emit('return')
}
function bound(id) { return props.entries.find(item => item.state.conversationId === id) }
function resume() {
  const live = bound(detail.value.id)
  if (live && live !== props.active) { emit('resume', { entry: live }); return }
  if (detail.value.source && (props.active?.state.rule || props.active?.state.asking) && !live) {
    error.value = '请先停止该窗口值守或等待回答结束，再切换对话。'
    return
  }
  emit('resume', detail.value)
}
function remove(record) {
  return run(async () => {
    const live = bound(record.id)
    if (live?.state.rule || live?.state.asking || (props.currentId === record.id && props.pending)) {
      error.value = '请先停止该对话的值守或等待回答结束，再删除。'
      return
    }
    await deleteAssistantHistory(record.id)
    // The panel may have closed while the server was confirming deletion.
    props.onRemoved(record.id)
    if (controller.signal.aborted) return
    confirmId.value = ''
    rows.value = []
    page = 1
    const list = await listAssistantHistory(page++, controller.signal)
    rows.value = list.slice(0, 20)
    more.value = list.length > 20
  })
}
onMounted(load)
onBeforeUnmount(() => controller.abort())
</script>

<style scoped>
.history-view { min-height:0; flex:1; display:flex; flex-direction:column; font-size:14px; color:var(--text); }
.bar, .row, .confirmation { display:flex; align-items:center; gap:10px; }
.bar { padding:8px 20px; background:#f4f7fc; justify-content:space-between; }
.bar strong { margin-right:auto; }
button { cursor:pointer; color:#304fb8; font:inherit; border:none; background:none; border-radius:8px; padding:7px 9px; }
button:hover { background:var(--hover); }
button:disabled { opacity:.6; }
.records { flex:1; min-height:0; overflow:auto; padding:8px 22px 24px; overscroll-behavior:contain; }
article { padding:8px 0; border-bottom:1px solid var(--hairline); }
.pick { flex:1; text-align:left; min-width:0; color:inherit; }
.pick span { display:block; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
small, p { display:block; font-size:12px; color:var(--muted); margin-top:6px; }
.danger, .error { color:#b73428; }
.confirmation { flex-wrap:wrap; background:#fff4ed; padding:6px 10px; border-radius:8px; font-size:13px; }
.confirmation span { margin-right:auto; }
.message { border:0; line-height:1.6; white-space:pre-wrap; overflow-wrap:anywhere; }
.question { width:fit-content; max-width:87%; margin:6px 0 12px auto; padding:8px 13px; border-radius:12px 12px 3px; color:#193a78; background:#eaf1ff; }
.alarm { color:#884407; }
</style>
