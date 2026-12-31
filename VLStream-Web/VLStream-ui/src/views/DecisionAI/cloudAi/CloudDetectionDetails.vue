<template>
  <el-drawer :model-value="true" append-to-body size="min(960px, 96vw)" @closed="emit('close')">
    <template #header>
      <div class="title">
        <strong>{{ $tp('运行详情') }}</strong>
        <span data-i18n-ignore>{{ flow.name }}</span>
      </div>
    </template>
    <section class="history">
      <div class="tools">
        <el-radio-group v-model="live" @change="restart">
          <el-radio-button :value="true">{{ $tp('实时') }}</el-radio-button>
          <el-radio-button :value="false">{{ $tp('回查') }}</el-radio-button>
        </el-radio-group>
        <el-date-picker v-if="!live" v-model="until" type="datetime" :clearable="false"
          :disabled-date="outsideRange" :placeholder="$tp('截至时间')" @change="restart" />
        <el-button class="refresh-btn" :loading="loading" :icon="Refresh" @click="refresh()">{{ $tp('刷新') }}</el-button>
      </div>
      <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
      <div v-else class="record-list" v-loading="loading && !records.length">
        <el-empty v-if="!loading && !records.length" :description="$tp('该时段暂无检测记录')" />
        <article v-for="item in records" :key="item.id" class="sample">
          <div v-if="!item.previewAt || isFeedbackFrame(item)" class="preview">
            <el-image v-if="source(item)" fit="contain" :src="source(item)"
              :preview-src-list="[source(item)]" preview-teleported :alt="$tp('检测画面')" />
            <span v-else>{{ $tp(item.previewAt && !images.has(item.previewAt) ? '加载中' : '暂无抽样画面') }}</span>
            <span v-if="source(item)" class="at">{{ $tp('抽样帧') }} {{ preciseTime(item.previewAt) }}</span>
          </div>
          <div v-else class="reference">
            <span>{{ $tp('该反馈未单独留图') }}</span>
            <el-button v-if="source(item)" link type="primary" size="small" @click="reference = { at: item.previewAt, src: source(item) }">
              {{ $tp('同段参考图') }} · {{ preciseTime(item.previewAt) }}
            </el-button>
          </div>
          <div class="result" :class="'is-' + tone(item)">
            <!-- Layer 1: result and conclusion -->
            <div class="headline">
              <el-tag size="small" effect="light" :type="tone(item)">{{ $tp(verdict(item)) }}</el-tag>
              <span class="when">{{ captureTime(item) }}</span>
            </div>
            <p class="conclusion" :class="{ empty: !item.feedback }">
              <span v-if="item.feedback" data-i18n-ignore>{{ item.feedback }}</span>
              <span v-else>{{ $tp('暂无反馈') }}</span>
            </p>
            <!-- Layer 2: key metrics -->
            <div class="metrics">
              <span class="model" data-i18n-ignore>{{ item.modelName }}</span>
              <span>{{ $tp('耗时') }} {{ seconds(item.elapsed) }} s</span>
              <span v-if="item.delayMs != null" :title="$tp('从最后一帧采集到本次反馈返回')">
                {{ $tp('画面延迟 {n} 秒', { n: seconds(item.delayMs) }) }}
              </span>
              <span v-if="item.confidence != null">{{ $tp('置信度') }} {{ Math.round(item.confidence * 100) }}%</span>
            </div>
            <!-- Layer 3: full diagnostics -->
            <details class="more">
              <summary>{{ $tp('更多细节') }}</summary>
              <dl>
                <dt>{{ $tp('处理情况') }}</dt>
                <dd>
                  <span>{{ $tp('{n} 帧', { n: item.frames }) }}</span>
                  <span>{{ $tp('调用 {n} 次', { n: item.calls }) }}</span>
                  <span>{{ $tp('命中 {n} 次', { n: item.hits }) }}</span>
                  <span v-if="item.failed">{{ $tp('失败 {n} 次', { n: item.failed }) }}</span>
                  <span v-if="item.retried">{{ $tp(item.failed ? '已重试一次' : '重试成功') }}</span>
                </dd>
                <dt>{{ $tp('时间信息') }}</dt>
                <dd>
                  <span>{{ $tp('完成') }} {{ timestamp(item.finishedAt) }}</span>
                  <span>{{ $tp('耗时') }} {{ item.elapsed }} ms</span>
                  <span v-if="item.spanMs">{{ $tp('片段时长') }} {{ seconds(item.spanMs) }} s</span>
                  <span v-if="item.calls > 1 && item.feedbackAt">{{ $tp('反馈对应帧') }} {{ preciseTime(item.feedbackAt) }}</span>
                </dd>
                <template v-if="item.pendingClips != null || item.skippedClips != null">
                  <dt>{{ $tp('队列情况') }}</dt>
                  <dd>
                    <span v-if="item.pendingClips != null">{{ $tp('反馈时待检 {n} 段', { n: item.pendingClips }) }}</span>
                    <span v-if="item.skippedClips != null">{{ $tp('本次取流累计跳过 {n} 段', { n: item.skippedClips }) }}</span>
                  </dd>
                </template>
                <template v-if="Object.keys(item.frameCounts || {}).length > 1">
                  <dt>{{ $tp('每秒处理帧数') }}</dt>
                  <dd>
                    <span v-for="(count, at) in item.frameCounts" :key="at">{{ timeOnly(at) }} · {{ count }}</span>
                  </dd>
                </template>
              </dl>
            </details>
          </div>
        </article>
      </div>
      <footer>
        <span class="muted">{{ $tp('小模型按秒汇总，大模型完成后显示结果。每路每 3 秒最多留一张图。') }}</span>
        <el-button v-if="pages.length" :disabled="loading" @click="newer">{{ $tp('较新记录') }}</el-button>
        <el-button v-if="more" :disabled="loading" @click="older">{{ $tp('更早记录') }}</el-button>
      </footer>
    </section>
    <el-dialog v-if="reference" :model-value="true" append-to-body width="370px"
      :title="$tp('同段参考图')" @closed="reference = null">
      <img :src="reference.src" :alt="$tp('同段参考图')" style="width:100%;object-fit:contain">
      <p>{{ $tp('抽样时间') }} {{ timestamp(reference.at) }}.{{ String(reference.at % 1000).padStart(3, '0') }}</p>
      <span class="muted">{{ $tp('这张图仅供参考，本次判断以记录中的采集时间和模型反馈为准。') }}</span>
    </el-dialog>
  </el-drawer>
</template>

<script setup>
import { onBeforeUnmount, onMounted, ref } from 'vue'
import { Refresh } from '@element-plus/icons-vue'
import { cloudDevice } from '@/api/cloudDevice'
import { cloudError } from '@/api/cloudAi'
import { authManager } from '@/utils/auth'
import { isFeedbackFrame } from './cloudFlowState.mjs'

const props = defineProps({ flow: { type: Object, required: true } })
const emit = defineEmits(['close'])
const live = ref(true)
const until = ref(new Date())
const records = ref([])
const pages = ref([])
const loading = ref(false)
const more = ref(false)
const error = ref('')
const identity = authManager.getIdentitySnapshot()
let seq = 0, timer
const reference = ref(null)
const images = ref(new Map())
const captureTime = item => {
  const start = item.capturedAt - (item.spanMs || 0)
  const end = item.lastCapturedAt || item.capturedAt
  if (item.calls > 1 && end > start) return preciseTime(start) + ' – ' + preciseTime(end)
  return timestamp(start) + (end > start ? ' – ' + timeOnly(end) : '')
}
const source = item => images.value.get(item.previewAt)
const tone = item => item.failed ? 'danger' : item.hits ? 'warning' : item.uncertain ? 'info' : 'success'
const verdict = item => item.failed ? '处理异常' : item.hits ? '命中' : item.uncertain ? '证据不足' : '未命中'
const seconds = ms => (Number(ms || 0) / 1000).toFixed(1)
const timeOnly = value => new Date(Number(value)).toLocaleTimeString(undefined, { hour12: false })
const preciseTime = value => timeOnly(value) + '.' + String(Number(value) % 1000).padStart(3, '0')
async function previews(current) {
  const wanted = new Map(records.value.filter(row => row.previewAt).map(row => [row.previewAt, row.id]))
  for (const key of images.value.keys()) if (!wanted.has(key)) images.value.delete(key)
  const pending = [...wanted].filter(([key]) => !images.value.has(key))
  const load = async () => {
    while (current === seq && pending.length && authManager.isIdentityCurrent(identity)) {
      const [at, id] = pending.shift()
      let bytes = ''
      try { bytes = await cloudDevice.samplePreview(props.flow.id, id) } catch { /* Feedback remains usable. */ }
      if (seq === current) images.value.set(at, bytes ? 'data:image/jpeg;base64,' + bytes : '')
    }
  }
  await Promise.all([load(), load(), load()])
}
const timestamp = millis => millis ? new Date(Number(millis)).toLocaleString(undefined, {
  month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', second: '2-digit', hour12: false
}) : '—'
const outsideRange = date => date > new Date() || new Date(date).setHours(23, 59, 59, 999) < Date.now() - 86400000

async function refresh(auto = false) {
  clearTimeout(timer)
  const current = ++seq
  if (!authManager.isIdentityCurrent(identity)) return emit('close')
  if (!auto) { loading.value = true; images.value.clear() }
  const cursor = pages.value[pages.value.length - 1]
  try {
    const data = await cloudDevice.samples(props.flow.id, cursor || (live.value ? {} : { until: until.value.getTime() }))
    if (current !== seq) return
    if (!authManager.isIdentityCurrent(identity)) return emit('close')
    records.value = data.records || []
    void previews(current)
    more.value = Boolean(data.more)
    if (live.value) until.value = new Date(Number(data.serverTime))
    error.value = ''
  } catch (e) {
    if (current !== seq) return
    records.value = []
    more.value = false
    error.value = cloudError(e)
  } finally {
    if (current === seq) {
      loading.value = false
      if (live.value) timer = setTimeout(() => refresh(true), 1000)
    }
  }
}
function restart() {
  pages.value = []
  records.value = []
  refresh()
}
function older() {
  const last = records.value[records.value.length - 1]
  if (!last) return
  live.value = false
  pages.value.push({ until: last.finishedAt, before: last.id })
  refresh()
}
function newer() {
  pages.value.pop()
  refresh()
}
onMounted(() => refresh())
onBeforeUnmount(() => { seq++; clearTimeout(timer) })
</script>

<style scoped>
.history { display: flex; flex-direction: column; gap: 14px; height: 100%; min-height: 0; color: var(--el-text-color-primary); }
.title, .tools, footer { display: flex; align-items: center; flex-wrap: wrap; gap: 8px 14px; }
.title strong { color: var(--el-text-color-primary); font-size: 17px; }
.title span { overflow-wrap: anywhere; }
.muted { font-size: 12px; color: var(--el-text-color-secondary); margin-right: auto; }
.tools .refresh-btn { margin-left: auto; }
.record-list { flex: 1; min-height: 0; overflow: auto; }
.sample { display: grid; grid-template-columns: minmax(152px, 24%) 1fr; gap: 16px; padding: 14px 0; border-top: 1px solid var(--el-border-color-lighter); }
.at { position: absolute; bottom: 4px; right: 6px; color: white; background: #172338a6; padding: 1px 4px; border-radius: 4px; }
.reference { min-height: 116px; display: flex; flex-direction: column; align-items: center; justify-content: center; background: var(--el-fill-color-lighter); color: var(--el-text-color-secondary); font-size: 12px; gap: 5px; border-radius: 8px; }
.preview { position: relative; display: grid; place-items: center; background: var(--el-fill-color-light); border-radius: 8px; overflow: hidden; color: var(--el-text-color-secondary); font-size: 12px; height: 108px; }
.preview .el-image { width: 100%; height: 100%; min-height: 0; }
.result { min-width: 0; display: flex; flex-direction: column; gap: 6px; font-size: 14px; line-height: 1.5; }
.headline { display: flex; align-items: center; gap: 10px; min-width: 0; }
.when { font-size: 12px; color: var(--el-text-color-secondary); font-variant-numeric: tabular-nums; }
.conclusion { margin: 0; font-size: 14px; font-weight: 500; color: var(--el-text-color-primary); overflow-wrap: anywhere; }
.result.is-danger .conclusion { color: var(--el-color-danger); }
.conclusion.empty { font-weight: 400; color: var(--el-text-color-placeholder); }
.metrics { display: flex; flex-wrap: wrap; align-items: center; font-size: 12px; color: var(--el-text-color-secondary); font-variant-numeric: tabular-nums; }
.metrics > span + span::before { content: '·'; margin: 0 8px; color: var(--el-border-color); }
.metrics .model { color: var(--el-text-color-regular); overflow-wrap: anywhere; }
.more { font-size: 12px; color: var(--el-text-color-regular); }
.more summary { width: fit-content; color: var(--el-text-color-secondary); cursor: pointer; user-select: none; }
.more summary:hover { color: var(--el-color-primary); }
.more dl { display: grid; grid-template-columns: max-content 1fr; gap: 6px 14px; margin: 8px 0 0; padding: 10px 12px; background: var(--el-fill-color-lighter); border-radius: 6px; }
.more dt { color: var(--el-text-color-secondary); }
.more dd { margin: 0; display: flex; flex-wrap: wrap; gap: 4px 14px; font-variant-numeric: tabular-nums; }
@media(max-width: 640px) { .sample { grid-template-columns: 1fr; } }
</style>
