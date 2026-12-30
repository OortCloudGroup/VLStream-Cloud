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
      <p data-i18n-ignore>{{ state.rule.text }}</p>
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
    <CloudVisionRules v-if="canHost && entry.source" ref="cloudRules" :source="entry.source" />
    <div v-if="state.proposal && !state.rule" class="proposal">
      <el-radio-group v-if="canHost" v-model="hostingMode" size="small" :disabled="submitting">
        <el-radio-button value="cloud">{{ $tp('后台值守') }}</el-radio-button>
        <el-radio-button value="window">{{ $tp('仅当前窗口') }}</el-radio-button>
      </el-radio-group>
      <template v-if="canHost && hostingMode === 'cloud'">
        <p>{{ $tp('关闭页面后继续检测，可在云端智能中打开对应摄像机的配置来启停。') }}</p>
        <el-alert v-if="streamError" type="error" :closable="false" :title="streamError" />
        <el-select v-if="streams.length > 1" v-model="target.stream" :disabled="submitting" :placeholder="$tp('选择视频源')">
          <el-option v-for="stream in streams" :key="stream.streamId || 'main'" :value="stream.streamId || 'main'" :label="stream.name || $tp('主码流')" />
        </el-select>
        <CloudVisionEditor v-if="target" square :targets="[target]"
          :initial="{ prompt: state.proposal.text, visionProvider: state.visionProvider }"
          @busy="submitting = $event" @saved="saved" />
        <el-button link :disabled="submitting" @click="state.proposal = null">{{ $tp('取消') }}</el-button>
      </template>
      <template v-else>
      <label>{{ $tp('告警条件') }}
        <input v-model="state.proposal.text" maxlength="400" :aria-label="$tp('告警条件')" @keydown.enter.prevent />
      </label>
      <p>{{ $tp(state.visionProvider ? '视觉分析免费。命中将上报告警和抓拍，抽帧可能漏检。停播或离页即停止。' : '命中会将抓拍和告警提交到平台。持续分析消耗 OortCloud 额度，抽帧可能漏检。停播或离页即停止。') }}</p>
      <el-checkbox v-if="state.visionProvider" v-model="state.allowSpeech">{{ $tp('使用 OortCloud 语音播报（可能计费）') }}</el-checkbox>
      <div class="watch-line actions">
        <button type="button" @click="state.proposal = null">{{ $tp('取消') }}</button>
        <button type="button" class="start" :disabled="state.asking || !state.proposal.text.trim()" @click="state.seconds = 2; entry.session.start()">{{ $tp('开始值守') }}</button>
      </div>
      </template>
    </div>
    <p v-else-if="state.proposal" class="muted">{{ $tp('请先停止当前值守，再确认新条件。') }}</p>
  </div>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { cloudAi, cloudError } from '@/api/cloudAi'
import { canAccessPage } from '@/utils/menuAccess.mjs'
import { menuPermissions } from '@/utils/menuAccessState'
import { translatePhrase } from '@/i18n'
import CloudVisionEditor from '@/views/DecisionAI/cloudAi/CloudVisionEditor.vue'
import CloudVisionRules from '@/views/DecisionAI/cloudAi/CloudVisionRules.vue'
import AssistantEventLink from './AssistantEventLink.vue'
const props = defineProps({ entry: { type: Object, required: true }, canViewEvents: Boolean, multi: Boolean })
defineEmits(['fill', 'leave'])
const state = computed(() => props.entry.state)
const canHost = computed(() => !!props.entry.source && Array.isArray(menuPermissions.value) &&
  ['/cloud-algorithm-config', '/llm-review-tasks'].every(path => canAccessPage(path, menuPermissions.value)))
const hostingMode = ref('cloud'), cloudRules = ref(null), submitting = ref(false)
const streams = ref([]), streamError = ref(''), target = ref(null)
let generation = 0
watch([() => state.value.proposal, hostingMode, canHost], async ([proposal, mode, allowed]) => {
  const seq = ++generation
  streamError.value = ''
  streams.value = []
  target.value = null
  if (!allowed || !proposal || mode !== 'cloud') return
  const { protocol, rowId } = props.entry.source
  try {
    const items = await cloudAi.streams(protocol, rowId)
    if (seq !== generation) return
    streams.value = items.filter(item => item.supported)
    if (!streams.value.length) throw Error(translatePhrase('无可用视频源'))
    target.value = { protocol, id: rowId, stream: streams.value.length === 1 ? streams.value[0].streamId || 'main' : null }
  } catch (e) {
    if (seq === generation) streamError.value = cloudError(e)
  }
}, { immediate: true })
function saved() {
  state.value.proposal = null
  cloudRules.value?.load()
}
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
.proposal input:not([type=checkbox]) { display:block; margin-top:5px; width:100%; box-sizing:border-box; padding:8px; border-radius:7px; border:1px solid #d5deef; color:inherit; background:white; font:inherit; }
.proposal .watch-line { margin-top:10px; }
.proposal button[aria-pressed=true] { background:#eaf1ff; color:#254db6; border-color:#8eacf1; }
.proposal p { margin:10px 0; color:#626978; }
.actions { justify-content:flex-end; }
.proposal .start { color:white; background:#364ad0; }
@media (max-width:560px) { .watch-log {padding:12px;} .watch-head {margin:0 12px;} }
</style>
