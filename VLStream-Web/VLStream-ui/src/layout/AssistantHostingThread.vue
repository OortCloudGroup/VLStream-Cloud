<template>
  <div class="watch-head">
    <div class="watch-line">
      <span class="watch-light" :class="{ live: state.rule }"></span>
      <strong data-i18n-ignore>{{ $tp('窗口') }} {{ entry.number }} · {{ entry.name }}</strong>
      <button type="button" class="link" @click="$emit('leave')">{{ $tp('返回业务对话') }}</button>
    </div>
    <div v-if="state.rule" class="watch-rule">
      <div class="watch-line">
        <b>{{ $tp('值守中') }} · {{ state.seconds }}s</b>
        <span>{{ $tp('已检查') }} {{ state.checks }} {{ $tp('次') }}</span>
        <button type="button" class="stop" @click="entry.session.stop()">{{ $tp('停止值守') }}</button>
      </div>
      <p data-i18n-ignore>{{ $tp(state.rule.change ? '前后变化' : '当前状态') }} · {{ state.rule.text }}</p>
      <p class="muted" data-i18n-ignore>{{ state.checking ? $tp('正在分析画面…') : state.status }}</p>
    </div>
  </div>
  <div ref="feed" class="watch-log" role="log" aria-live="polite">
    <p v-if="!entry.source" class="warn">{{ $tp('此来源未获 AI 托管授权。请使用本租户可播放的实时视频，不能使用只读共享画面。') }}</p>
    <div v-else-if="!state.messages.length" class="intro">
      <h3>{{ $tp('想了解这路画面吗？') }}</h3>
      <p>{{ $tp('每次提问获取最新画面。需要持续提醒时，确认规则后再开始值守。') }}</p>
      <button v-for="example in examples" :key="example" type="button" @click="$emit('fill', $tp(example))">{{ $tp(example) }} ↗</button>
    </div>
    <div v-for="(item,index) in state.messages" :key="index" :class="['entry', item.kind]" data-i18n-ignore>
      <strong v-if="item.kind === 'alert'">{{ $tp('AI托管告警') }} · {{ item.at }}</strong>
      <div>{{ item.text }}</div>
      <AssistantEventLink v-if="item.eventId" :key="item.eventId" :event-id="item.eventId"
        :conversation-id="state.conversationId" :multi="multi" :allowed="canViewEvents" />
    </div>
    <p v-if="state.asking" class="muted">{{ $tp('正在查看最新画面…') }}</p>
    <p v-if="state.warning" role="alert" class="warn" data-i18n-ignore>{{ state.warning }}</p>
    <p v-if="state.speechError && state.rule" class="warn" data-i18n-ignore>{{ $tp('仅文字提醒') }} · {{ state.speechError }}</p>
    <div v-if="state.proposal && !state.rule" class="proposal">
      <label>{{ $tp('告警条件') }}
        <input v-model="state.proposal.text" maxlength="400" :aria-label="$tp('告警条件')" @keydown.enter.prevent />
      </label>
      <div class="watch-line">
        <span>{{ $tp('判断方式') }}</span>
        <button type="button" :aria-pressed="!state.proposal.change" @click="state.proposal.change = false">{{ $tp('当前状态') }}</button>
        <button type="button" :aria-pressed="state.proposal.change" @click="state.proposal.change = true">{{ $tp('前后变化') }}</button>
      </div>
      <div class="watch-line">
        <span>{{ $tp('检查间隔') }}</span>
        <button v-for="n in [5, 10, 30]" :key="n" type="button" :aria-pressed="state.seconds === n" @click="state.seconds = n">{{ n }} {{ $tp('秒') }}</button>
      </div>
      <p>{{ $tp('命中会将抓拍和告警提交到平台。持续分析消耗 OortCloud 额度，抽帧可能漏检。停播或离页即停止。') }}</p>
      <div class="watch-line actions">
        <button type="button" @click="state.proposal = null">{{ $tp('取消') }}</button>
        <button type="button" class="start" :disabled="state.asking || !state.proposal.text.trim()" @click="entry.session.start()">{{ $tp('开始值守') }}</button>
      </div>
    </div>
    <p v-else-if="state.proposal" class="muted">{{ $tp('请先停止当前值守，再确认新条件。') }}</p>
  </div>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import AssistantEventLink from './AssistantEventLink.vue'
const props = defineProps({ entry: { type: Object, required: true }, canViewEvents: Boolean, multi: Boolean })
defineEmits(['fill', 'leave'])
const state = computed(() => props.entry.state)
const examples = ['画面里现在有几个人？', '有人离开画面就提醒我']
const feed = ref(null)
watch(() => [state.value.messages.at(-1), state.value.messages.at(-1)?.eventId, state.value.asking, state.value.proposal, state.value.warning, state.value.speechError],
  async () => {
    await nextTick()
    if (feed.value) feed.value.scrollTop = feed.value.scrollHeight
  }, { immediate: true })
</script>

<style scoped>
.watch-head { margin:0 22px; background:#f3f6fc; border-radius:14px; padding:11px 14px; font-size:14px; color:#273552; }
.watch-line { display:flex; align-items:center; flex-wrap:wrap; gap:8px; }
.watch-line strong { min-width:0; flex:1; overflow:hidden; text-overflow:ellipsis; white-space:nowrap; }
.watch-light { width:8px; height:8px; border-radius:50%; background:#4978e8; }
.watch-light.live { background:#14a475; }
button { font:inherit; color:inherit; background:white; border:1px solid #dce2ef; border-radius:9px; padding:6px 12px; cursor:pointer; }
button:hover { border-color:#7295f0; }
button:disabled { opacity:.55; cursor:default; }
.link, .stop { margin-left:auto; font-size:13px; }
.link { border:0; background:none; color:#3154ba; padding:3px; }
.stop { color:#bd342a; }
.watch-rule { border-top:1px solid #dee6f4; margin-top:9px; padding-top:8px; font-size:13px; }
.watch-rule b { color:#08785a; }
.watch-rule p { margin:4px 0 0; white-space:nowrap; overflow:hidden; text-overflow:ellipsis; }
.watch-log { flex:1; min-height:0; overflow:auto; overscroll-behavior:contain; padding:16px 26px; line-height:1.6; font-size:14px; }
.intro { padding:32px 0; text-align:center; color:#626978; }
.intro h3 { font-size:22px; margin:0; color:#20232b; }
.intro button { margin:5px; color:#304f90; border-radius:24px; padding:8px 14px; }
.entry { margin:0 0 14px; white-space:pre-wrap; overflow-wrap:anywhere; }
.entry.user { width:fit-content; max-width:87%; margin-left:auto; padding:8px 13px; border-radius:12px 12px 3px; color:#193a78; background:#eaf1ff; }
.muted, .notice { font-size:13px; color:#626978; }
.warn, .alert { border-radius:10px; background:#fff5e5; padding:10px 14px; color:#884407; font-size:13px; }
.proposal { border:1px solid #dbe4f5; border-radius:14px; padding:13px 16px; background:#f8faff; font-size:13px; }
.proposal input { display:block; margin-top:5px; width:100%; box-sizing:border-box; padding:8px; border-radius:7px; border:1px solid #d5deef; color:inherit; background:white; font:inherit; }
.proposal .watch-line { margin-top:10px; }
.proposal button[aria-pressed=true] { background:#eaf1ff; color:#254db6; border-color:#8eacf1; }
.proposal p { margin:10px 0; color:#626978; }
.actions { justify-content:flex-end; }
.proposal .start { color:white; background:#364ad0; }
@media (max-width:560px) { .watch-log {padding:12px;} .watch-head {margin:0 12px;} }
</style>
