<template>
  <div class="ia-root">
    <section v-if="!effectsOnly" class="ia-section">
      <header class="ia-head">
        <h3 class="ia-title">{{ $tp('回流样本质量分析') }}</h3>
        <el-button size="small" :icon="Refresh" :loading="statsLoading || runsLoading" @click="refreshAll">
          {{ $tp('刷新') }}
        </el-button>
      </header>

      <div v-if="statsError" class="ia-error">
        <el-icon><WarningFilled /></el-icon>
        <span class="ia-error-msg">{{ statsError }}</span>
        <el-button size="small" type="primary" plain @click="loadStats">{{ $tp('重试') }}</el-button>
      </div>
      <el-skeleton v-else-if="statsLoading && !statsLoaded" :rows="3" animated />
      <template v-else>
        <div class="ia-kpis">
          <div class="ia-kpi">
            <span class="ia-kpi-label">{{ $tp('回流总量') }}</span>
            <strong class="ia-kpi-val ia-num">{{ statsSummary.total.toLocaleString() }}</strong>
          </div>
          <div class="ia-kpi">
            <span class="ia-kpi-label">{{ $tp('已标注比例') }}</span>
            <div class="ia-kpi-inline">
              <strong class="ia-kpi-val ia-num">{{ fmtPct(statsSummary.annotated, statsSummary.total) }}</strong>
              <span class="ia-muted ia-num">
                {{ $tp('已标注 {value0} 条', { value0: statsSummary.annotated.toLocaleString() }) }}
              </span>
            </div>
          </div>
          <div class="ia-kpi">
            <span class="ia-kpi-label">
              {{ $tp('可训练数量') }}
              <el-tooltip :content="$tp('已标注且未被剔除或低质量')" placement="top">
                <el-icon class="ia-tip-icon"><InfoFilled /></el-icon>
              </el-tooltip>
            </span>
            <div class="ia-kpi-inline">
              <strong class="ia-kpi-val ia-num ia-primary">{{ statsSummary.usable.toLocaleString() }}</strong>
              <span class="ia-muted ia-num">{{ fmtPct(statsSummary.usable, statsSummary.total) }}</span>
            </div>
          </div>
        </div>

        <div v-if="!hasStatsData" class="ia-empty">
          {{ $tp('当前数据集暂无回流样本数据') }}
        </div>
        <template v-else>
          <div class="ia-subbar">
            <span class="ia-sub-label">{{ $tp('分类质量分布') }}</span>
            <div class="ia-legend">
              <span v-for="m in QUALITY_META" :key="m.key" class="ia-legend-item ia-num">
                <i class="ia-dot" :style="{ background: m.color }" />
                {{ m.label }} {{ statsSummary[m.key].toLocaleString() }}
              </span>
            </div>
          </div>

          <div class="ia-table-wrap">
            <table class="ia-table">
              <thead>
                <tr>
                  <th>{{ $tp('分类') }}</th>
                  <th class="is-num">{{ $tp('总量') }}</th>
                  <th class="is-num">{{ $tp('已标注') }}</th>
                  <th class="is-num">{{ $tp('可训练') }}</th>
                  <th class="ia-bar-col">{{ $tp('质量分布与明细') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="row in statsRows" :key="row.kind">
                  <td class="ia-strong">{{ kindLabel(row.kind) }}</td>
                  <td class="is-num ia-num">{{ row.total.toLocaleString() }}</td>
                  <td class="is-num ia-num">
                    {{ row.annotated.toLocaleString() }}
                    <span class="ia-muted">({{ fmtPct(row.annotated, row.total) }})</span>
                  </td>
                  <td class="is-num ia-num ia-primary">{{ row.usable.toLocaleString() }}</td>
                  <td>
                    <div class="ia-bar">
                      <el-tooltip
                        v-for="seg in rowSegments(row)"
                        :key="seg.key"
                        :content="`${seg.label} ${seg.count.toLocaleString()} (${seg.pct})`"
                        placement="top"
                      >
                        <span class="ia-seg" :style="{ width: seg.width, background: seg.color }" />
                      </el-tooltip>
                    </div>
                    <div class="ia-seg-nums ia-num">
                      <span v-for="m in QUALITY_META" :key="m.key">
                        <i class="ia-dot-sm" :style="{ background: m.color }" />
                        {{ m.label }} {{ row[m.key].toLocaleString() }}
                      </span>
                    </div>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>
        </template>
      </template>
    </section>

    <section class="ia-section" :class="{ 'ia-section-divider': !effectsOnly }">
      <header class="ia-head">
        <h3 v-if="!effectsOnly" class="ia-title">{{ $tp('模型迭代与增强效果分析') }}</h3>
        <span v-if="canTrain" class="ia-muted">{{ $tp('仅读取历史训练评估记录，无额外算力消耗') }}</span>
        <el-button v-if="effectsOnly" size="small" :icon="Refresh" :loading="runsLoading" @click="refreshAll">{{ $tp('刷新') }}</el-button>
      </header>

      <div v-if="!canTrain" class="ia-guide">
        <el-icon><InfoFilled /></el-icon>
        <span>{{ $tp('当前账号无训练权限，暂不支持查看训练记录与模型迭代对比。') }}</span>
      </div>
      <div v-else-if="runsError" class="ia-error">
        <el-icon><WarningFilled /></el-icon>
        <span class="ia-error-msg">{{ runsError }}</span>
        <el-button size="small" type="primary" plain @click="loadRuns(false)">{{ $tp('重试') }}</el-button>
      </div>
      <el-skeleton v-else-if="runsLoading && !runsLoaded" :rows="3" animated />
      <div v-else-if="!runs.length" class="ia-guide">
        <el-icon><InfoFilled /></el-icon>
        <span>{{ $tp('当前数据集暂无已完成训练记录。完成至少两次同算法训练后，可在此对比迭代效果，无额外算力消耗。') }}</span>
      </div>
      <template v-else>
        <div class="ia-toolbar">
          <div class="ia-field">
            <span class="ia-field-label">{{ $tp('迭代前') }}</span>
            <el-select
              :model-value="beforeId"
              filterable
              clearable
              class="ia-select"
              :placeholder="$tp('搜索迭代前训练')"
              @update:model-value="onBeforeChange"
            >
              <el-option
                v-for="r in runs"
                :key="r.id"
                :value="r.id"
                :label="r.taskName || r.id"
                :disabled="isBeforeDisabled(r)"
              >
                <div class="ia-opt">
                  <span class="ia-opt-name">{{ r.taskName || r.id }}</span>
                  <span class="ia-opt-meta ia-num">
                    {{ $tp('算法') }} {{ r.algorithmId || '—' }}
                    <template v-if="r.finishedAt"> · {{ r.finishedAt }}</template>
                  </span>
                </div>
              </el-option>
            </el-select>
          </div>
          <el-button
            size="small"
            circle
            :icon="Switch"
            :disabled="!beforeId && !afterId"
            :title="$tp('互换迭代前后训练')"
            @click="swapRuns"
          />
          <div class="ia-field">
            <span class="ia-field-label">{{ $tp('迭代后') }}</span>
            <el-select
              :model-value="afterId"
              filterable
              clearable
              class="ia-select"
              :placeholder="$tp('搜索迭代后训练')"
              @update:model-value="(v) => (afterId = sid(v))"
            >
              <el-option
                v-for="r in runs"
                :key="r.id"
                :value="r.id"
                :label="r.taskName || r.id"
                :disabled="isAfterDisabled(r)"
              >
                <div class="ia-opt">
                  <span class="ia-opt-name">{{ r.taskName || r.id }}</span>
                  <span class="ia-opt-meta ia-num">
                    {{ $tp('算法') }} {{ r.algorithmId || '—' }}
                    <template v-if="r.finishedAt"> · {{ r.finishedAt }}</template>
                  </span>
                </div>
              </el-option>
            </el-select>
          </div>
          <el-button type="primary" :disabled="!canCompare" :loading="compareLoading" @click="runCompare">
            {{ $tp('开始对比') }}
          </el-button>
        </div>

        <p v-if="!hasComparablePair" class="ia-hint">
          {{ $tp('同算法已完成训练不足两次，暂无法进行迭代对比。') }}
        </p>
        <p v-else-if="beforeId && afterId && !canCompare" class="ia-hint is-warn">
          {{ $tp('请选择两次不同且同算法的已完成训练后再进行对比。') }}
        </p>

        <div v-if="compareError" class="ia-error">
          <el-icon><WarningFilled /></el-icon>
          <span class="ia-error-msg">{{ compareError }}</span>
          <el-button size="small" type="primary" plain :disabled="!canCompare" @click="runCompare">
            {{ $tp('重试') }}
          </el-button>
        </div>
        <el-skeleton v-else-if="compareLoading" :rows="4" animated />
        <div v-else-if="!compareResult && hasComparablePair" class="ia-guide">
          <el-icon><InfoFilled /></el-icon>
          <span>{{ $tp('选择迭代前后两次同算法训练并点击「开始对比」，即可查看指标与样本构成变化，无额外算力消耗。') }}</span>
        </div>

        <template v-else-if="compareResult">
          <div class="ia-run-strip">
            <div class="ia-run-meta">
              <span class="ia-badge">{{ $tp('迭代前') }}</span>
              <span class="ia-strong">{{ compareResult.before.taskName || beforeRun?.taskName || '—' }}</span>
              <el-tag v-if="compareResult.before.version" size="small" type="info" effect="plain">
                V{{ compareResult.before.version }}
              </el-tag>
              <span class="ia-muted ia-num">
                {{ $tp('训练集') }} {{ fmtCount(compareResult.before.trainCount) }} ·
                {{ $tp('验证集') }} {{ fmtCount(compareResult.before.valCount) }}
              </span>
            </div>
            <div class="ia-run-meta">
              <span class="ia-badge is-after">{{ $tp('迭代后') }}</span>
              <span class="ia-strong">{{ compareResult.after.taskName || afterRun?.taskName || '—' }}</span>
              <el-tag v-if="compareResult.after.version" size="small" type="info" effect="plain">
                V{{ compareResult.after.version }}
              </el-tag>
              <span class="ia-muted ia-num">
                {{ $tp('训练集') }} {{ fmtCount(compareResult.after.trainCount) }} ·
                {{ $tp('验证集') }} {{ fmtCount(compareResult.after.valCount) }}
              </span>
            </div>
            <el-tag
              size="small"
              effect="light"
              :type="compareResult.validation === 'same' ? 'success' : 'warning'"
            >
              {{ validationLabel }}
            </el-tag>
          </div>

          <el-alert
            v-if="compareResult.validation !== 'same'"
            class="ia-alert"
            type="warning"
            show-icon
            :closable="false"
            :title="validationWarning"
          />

          <div class="ia-subbar">
            <span class="ia-sub-label">{{ $tp('模型评估指标对比') }}</span>
            <span class="ia-muted">{{ $tp('显示训练记录原值，— 表示未记录') }}</span>
          </div>
          <div v-if="!hasAnyMetric" class="ia-empty">
            {{ $tp('两次训练都未记录评估指标，仍可查看训练样本用量。') }}
          </div>
          <div v-else class="ia-table-wrap">
            <table class="ia-table">
              <thead>
                <tr>
                  <th>{{ $tp('指标') }}</th>
                  <th class="is-num">{{ $tp('迭代前') }}</th>
                  <th class="is-num">{{ $tp('迭代后') }}</th>
                  <th class="is-num">{{ $tp('变化量') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="m in metricRows" :key="m.key">
                  <td>
                    <span class="ia-strong">{{ m.label }}</span>
                    <span v-if="m.hint" class="ia-muted ia-ml">{{ m.hint }}</span>
                  </td>
                  <td class="is-num ia-num">{{ m.before }}</td>
                  <td class="is-num ia-num">{{ m.after }}</td>
                  <td class="is-num ia-num" :class="`is-${m.tone}`">{{ m.delta }}</td>
                </tr>
              </tbody>
            </table>
          </div>

          <div class="ia-subbar">
            <span class="ia-sub-label">{{ $tp('训练集样本使用对比') }}</span>
            <span class="ia-muted">{{ $tp('缺失记录显示为未知，不按 0 展示') }}</span>
          </div>
          <div class="ia-table-wrap">
            <table class="ia-table">
              <thead>
                <tr>
                  <th>{{ $tp('样本来源') }}</th>
                  <th class="is-num">{{ $tp('迭代前') }}</th>
                  <th class="is-num">{{ $tp('迭代后') }}</th>
                  <th class="is-num">{{ $tp('变化量') }}</th>
                  <th>{{ $tp('使用变化') }}</th>
                </tr>
              </thead>
              <tbody>
                <tr v-for="s in sampleRows" :key="s.key">
                  <td class="ia-strong">{{ s.label }}</td>
                  <td class="is-num ia-num" :class="{ 'ia-muted': !s.beforeKnown }">{{ s.before }}</td>
                  <td class="is-num ia-num" :class="{ 'ia-muted': !s.afterKnown }">{{ s.after }}</td>
                  <td class="is-num ia-num">{{ s.delta }}</td>
                  <td>
                    <el-tag
                      v-if="s.state"
                      size="small"
                      effect="plain"
                      :type="s.state === 'adopted' ? 'primary' : s.state === 'unknown' ? 'warning' : 'info'"
                    >
                      {{ s.stateText }}
                    </el-tag>
                    <span v-else class="ia-muted">—</span>
                  </td>
                </tr>
              </tbody>
            </table>
          </div>

          <div class="ia-callout" :class="`is-${adoptionNotice.tone}`">
            <p class="ia-callout-main">{{ adoptionNotice.text }}</p>
            <p class="ia-callout-sub">
              {{ $tp('训练数据、参数和验证集都可能影响指标，无法仅凭这次对比确定提升原因。') }}
            </p>
          </div>
        </template>
      </template>
    </section>
  </div>
</template>

<script setup>
import { computed, onMounted, ref, watch } from 'vue'
import { InfoFilled, Refresh, Switch, WarningFilled } from '@element-plus/icons-vue'
import * as api from '@/api/sampleIteration'
import { translatePhrase as uiText } from '@/i18n'

const props = defineProps({
  effectsOnly: { type: Boolean, default: false },
  datasetId: { type: [String, Number], required: true },
  canTrain: { type: Boolean, default: false }
})

const sid = (v) => (v === null || v === undefined ? '' : String(v))
const isNum = (v) => v !== null && v !== undefined && v !== '' && Number.isFinite(Number(v))
const toInt = (v) => (isNum(v) ? Math.max(0, Number(v)) : 0)
const errMsg = (e) => e?.message || (typeof e === 'string' && e) || uiText('加载失败，请稍后重试')
const datasetIdStr = computed(() => sid(props.datasetId))

const statsRaw = ref([])
const statsLoading = ref(false)
const statsLoaded = ref(false)
const statsError = ref('')
let statsSeq = 0

const KIND_ORDER = ['false_positive', 'false_negative', 'hard']
const kindLabel = (k) => ({ false_positive: uiText('误检'), false_negative: uiText('漏检'), hard: uiText('难例') }[k] || k)
const QUALITY_META = computed(() => [
  { key: 'accepted', label: uiText('合格'), color: '#16a34a' },
  { key: 'pending', label: uiText('待审核'), color: '#409eff' },
  { key: 'low', label: uiText('低质量'), color: '#e6a23c' },
  { key: 'excluded', label: uiText('已剔除'), color: '#f56c6c' }
])

const statsRows = computed(() => {
  const map = new Map()
  for (const it of statsRaw.value) {
    if (!it?.kind) continue
    map.set(String(it.kind), {
      kind: String(it.kind),
      total: toInt(it.total),
      annotated: toInt(it.annotated),
      usable: toInt(it.usable),
      accepted: toInt(it.accepted),
      pending: toInt(it.pending),
      low: toInt(it.low),
      excluded: toInt(it.excluded)
    })
  }
  const keys = [...KIND_ORDER, ...Array.from(map.keys()).filter((k) => !KIND_ORDER.includes(k))]
  return keys.map((k) => map.get(k) || { kind: k, total: 0, annotated: 0, usable: 0, accepted: 0, pending: 0, low: 0, excluded: 0 })
})

const statsSummary = computed(() => {
  const s = { total: 0, annotated: 0, usable: 0, accepted: 0, pending: 0, low: 0, excluded: 0 }
  for (const r of statsRows.value) {
    for (const k of Object.keys(s)) s[k] += r[k]
  }
  return s
})

const hasStatsData = computed(() => {
  const s = statsSummary.value
  return s.total > 0 || s.accepted + s.pending + s.low + s.excluded > 0
})

const fmtPct = (part, total) => (total > 0 ? `${((part / total) * 100).toFixed(1)}%` : '—')

const rowSegments = (row) => {
  const denom = Math.max(row.total, row.accepted + row.pending + row.low + row.excluded, 1)
  return QUALITY_META.value
    .map((m) => ({ ...m, count: row[m.key], width: `${(row[m.key] / denom) * 100}%`, pct: fmtPct(row[m.key], denom) }))
    .filter((seg) => seg.count > 0)
}

async function loadStats() {
  if (props.effectsOnly) return
  const id = datasetIdStr.value
  const seq = ++statsSeq
  if (!id) {
    statsRaw.value = []
    statsError.value = ''
    statsLoading.value = false
    statsLoaded.value = true
    return
  }
  statsLoading.value = true
  statsError.value = ''
  try {
    const res = await api.returnStats(id)
    if (seq !== statsSeq) return
    statsRaw.value = Array.isArray(res) ? res : []
    statsLoaded.value = true
  } catch (e) {
    if (seq !== statsSeq) return
    statsError.value = errMsg(e)
  } finally {
    if (seq === statsSeq) statsLoading.value = false
  }
}

const runs = ref([])
const runsLoading = ref(false)
const runsLoaded = ref(false)
const runsError = ref('')
const beforeId = ref('')
const afterId = ref('')
const compareResult = ref(null)
const compareLoading = ref(false)
const compareError = ref('')
let runsSeq = 0
let compareSeq = 0

const runMap = computed(() => new Map(runs.value.map((r) => [r.id, r])))
const beforeRun = computed(() => runMap.value.get(beforeId.value) || null)
const afterRun = computed(() => runMap.value.get(afterId.value) || null)

const hasComparablePair = computed(() => {
  const counts = new Map()
  for (const r of runs.value) {
    if (!r.algorithmId) continue
    const next = (counts.get(r.algorithmId) || 0) + 1
    if (next >= 2) return true
    counts.set(r.algorithmId, next)
  }
  return false
})

const canCompare = computed(() => (
  Boolean(beforeRun.value && afterRun.value) &&
  beforeRun.value.id !== afterRun.value.id &&
  Boolean(beforeRun.value.algorithmId) &&
  beforeRun.value.algorithmId === afterRun.value.algorithmId
))

const isBeforeDisabled = (r) => Boolean(
  (afterRun.value && r.id === afterRun.value.id) ||
  (!beforeRun.value && afterRun.value && r.algorithmId !== afterRun.value.algorithmId)
)
const isAfterDisabled = (r) => Boolean(
  beforeRun.value && (r.id === beforeRun.value.id || r.algorithmId !== beforeRun.value.algorithmId)
)

function onBeforeChange(val) {
  const id = sid(val)
  beforeId.value = id
  const next = runMap.value.get(id)
  if (next && afterRun.value && (afterRun.value.id === next.id || afterRun.value.algorithmId !== next.algorithmId)) {
    afterId.value = ''
  }
}

function swapRuns() {
  const prev = beforeId.value
  beforeId.value = afterId.value
  afterId.value = prev
}

function resetCompare() {
  compareSeq += 1
  compareLoading.value = false
  compareResult.value = null
  compareError.value = ''
}

watch([beforeId, afterId], resetCompare)

async function loadRuns(keepSelection = false) {
  const seq = ++runsSeq
  if (!props.canTrain || !datasetIdStr.value) {
    runs.value = []
    runsError.value = ''
    runsLoading.value = false
    runsLoaded.value = false
    beforeId.value = ''
    afterId.value = ''
    resetCompare()
    return
  }
  runsLoading.value = true
  runsError.value = ''
  try {
    const res = await api.trainingRuns(datasetIdStr.value)
    if (seq !== runsSeq) return
    runs.value = (Array.isArray(res) ? res : [])
      .map((r) => ({ id: sid(r?.id), taskName: r?.taskName ?? '', algorithmId: sid(r?.algorithmId), finishedAt: r?.finishedAt ?? '' }))
      .filter((r) => r.id)
    runsLoaded.value = true
    if (!keepSelection) {
      beforeId.value = ''
      afterId.value = ''
      resetCompare()
    } else {
      const ids = new Set(runs.value.map((r) => r.id))
      if (beforeId.value && !ids.has(beforeId.value)) beforeId.value = ''
      if (afterId.value && !ids.has(afterId.value)) afterId.value = ''
      if (beforeRun.value && afterRun.value && beforeRun.value.algorithmId !== afterRun.value.algorithmId) afterId.value = ''
    }
  } catch (e) {
    if (seq !== runsSeq) return
    runsError.value = errMsg(e)
  } finally {
    if (seq === runsSeq) runsLoading.value = false
  }
}

async function runCompare() {
  if (!canCompare.value || !datasetIdStr.value) return
  const seq = ++compareSeq
  const dsId = datasetIdStr.value
  const bId = beforeId.value
  const aId = afterId.value
  compareLoading.value = true
  compareError.value = ''
  try {
    const res = await api.compareRuns(dsId, bId, aId)
    if (seq !== compareSeq || dsId !== datasetIdStr.value || bId !== beforeId.value || aId !== afterId.value) return
    const v = res?.validation
    compareResult.value = {
      validation: v === 'same' || v === 'different' || v === 'unknown' ? v : 'unknown',
      before: res?.before || {},
      after: res?.after || {}
    }
  } catch (e) {
    if (seq !== compareSeq) return
    compareError.value = errMsg(e)
  } finally {
    if (seq === compareSeq) compareLoading.value = false
  }
}

async function refreshAll() {
  const hadCompare = Boolean(compareResult.value)
  const prevB = beforeId.value
  const prevA = afterId.value
  await Promise.all([loadStats(), props.canTrain ? loadRuns(true) : Promise.resolve()])
  if (props.canTrain && hadCompare && canCompare.value && beforeId.value === prevB && afterId.value === prevA) {
    runCompare()
  }
}

const fmtRaw = (v) => {
  if (!isNum(v)) return '—'
  const n = Number(v)
  return n !== 0 && Math.abs(n) < 0.0001 ? n.toExponential(2) : String(Number(n.toFixed(4)))
}
const fmtDelta = (b, a) => {
  if (!isNum(b) || !isNum(a)) return '—'
  const d = Number(a) - Number(b)
  if (Math.abs(d) < 1e-12) return '0'
  const abs = Math.abs(d)
  return `${d > 0 ? '+' : '-'}${abs < 0.0001 ? abs.toExponential(2) : Number(abs.toFixed(4))}`
}
const deltaTone = (b, a, lowerBetter) => {
  if (!isNum(b) || !isNum(a)) return 'muted'
  const d = Number(a) - Number(b)
  if (Math.abs(d) < 1e-12) return 'muted'
  return (lowerBetter ? d < 0 : d > 0) ? 'good' : 'bad'
}
const fmtCount = (v) => (isNum(v) ? Number(v).toLocaleString() : uiText('未知'))
const fmtCountDelta = (b, a) => {
  if (!isNum(b) || !isNum(a)) return '—'
  const d = Number(a) - Number(b)
  return d === 0 ? '0' : `${d > 0 ? '+' : '-'}${Math.abs(d).toLocaleString()}`
}

const usageState = (b, a) => {
  if (!isNum(b) || !isNum(a)) return 'unknown'
  const bn = Number(b)
  const an = Number(a)
  if (bn === 0 && an > 0) return 'adopted'
  if (bn > 0 && an === 0) return 'removed'
  return bn > 0 && an > 0 ? 'continued' : 'unused'
}
const usageLabel = (st) => ({
  adopted: uiText('从未使用 → 已使用'),
  removed: uiText('已使用 → 停用'),
  continued: uiText('持续使用'),
  unused: uiText('均未使用'),
  unknown: uiText('使用状态未知')
}[st])

const validationLabel = computed(() => ({
  same: uiText('验证集一致'),
  different: uiText('验证集存在差异'),
  unknown: uiText('验证集一致性未知')
}[compareResult.value?.validation || 'unknown']))

const validationWarning = computed(() => (
  compareResult.value?.validation === 'different'
    ? uiText('两次训练的验证图片、类别或标注不同，指标变化仅供参考。')
    : uiText('缺少完整的验证记录，无法确认两次评估条件是否一致。')
))

const metricRows = computed(() => {
  const bm = compareResult.value?.before?.metrics || {}
  const am = compareResult.value?.after?.metrics || {}
  return [
    { key: 'map50', label: 'mAP50' },
    { key: 'map', label: 'mAP50-95' },
    { key: 'miou', label: 'mIoU' },
    { key: 'legacyMap', label: uiText('历史 mAP') },
    { key: 'precision', label: uiText('精确率 (Precision)') },
    { key: 'recall', label: uiText('召回率 (Recall)') },
    { key: 'accuracy', label: uiText('准确率 (Accuracy)') },
    { key: 'loss', label: uiText('损失 (Loss)'), hint: uiText('越低越好'), lowerBetter: true }
  ].filter(d => isNum(bm[d.key]) || isNum(am[d.key])).map((d) => ({
    ...d,
    before: fmtRaw(bm[d.key]),
    after: fmtRaw(am[d.key]),
    delta: fmtDelta(bm[d.key], am[d.key]),
    tone: deltaTone(bm[d.key], am[d.key], Boolean(d.lowerBetter)),
    hasValue: isNum(bm[d.key]) || isNum(am[d.key])
  }))
})

const hasAnyMetric = computed(() => metricRows.value.some((r) => r.hasValue))

const sampleRows = computed(() => {
  const b = compareResult.value?.before || {}
  const a = compareResult.value?.after || {}
  return [
    { key: 'returned', label: uiText('回流样本'), track: true },
    { key: 'augmented', label: uiText('常规增强'), track: true },
    { key: 'synthetic', label: uiText('合格合成样本'), track: true }
  ].map((item) => {
    const bv = b[item.key]
    const av = a[item.key]
    const st = item.track ? usageState(bv, av) : ''
    return {
      ...item,
      beforeKnown: isNum(bv),
      afterKnown: isNum(av),
      before: fmtCount(bv),
      after: fmtCount(av),
      delta: fmtCountDelta(bv, av),
      state: st,
      stateText: st ? usageLabel(st) : ''
    }
  })
})

const adoptionNotice = computed(() => {
  const b = compareResult.value?.before || {}
  const a = compareResult.value?.after || {}
  const aug = usageState(b.augmented, a.augmented)
  const syn = usageState(b.synthetic, a.synthetic)
  if (aug === 'adopted' && syn === 'adopted') {
    return { tone: 'highlight', text: uiText('与迭代前相比，迭代后增加了常规增强图和合格合成图。') }
  }
  if (aug === 'adopted') {
    return { tone: 'highlight', text: uiText('仅迭代后的训练使用了常规增强图。') }
  }
  if (syn === 'adopted') {
    return { tone: 'highlight', text: uiText('仅迭代后的训练使用了合格合成图。') }
  }
  if (aug === 'unknown' || syn === 'unknown') {
    return { tone: 'warn', text: uiText('训练快照未完整记录增强图或合成图的使用情况。') }
  }
  return { tone: 'neutral', text: uiText('这两轮训练不满足增强前后对比条件，建议选取一轮未使用、一轮已使用生成样本的训练。') }
})

watch(() => [datasetIdStr.value, props.canTrain], ([id, train], [prevId, prevTrain]) => {
  if (id !== prevId) {
    statsLoaded.value = false
    runsLoaded.value = false
    loadStats()
    loadRuns(false)
  } else if (train !== prevTrain) {
    runsLoaded.value = false
    loadRuns(false)
  }
})

onMounted(() => {
  loadStats()
  if (props.canTrain) loadRuns(false)
})
</script>

<style scoped>
.ia-root { width: 100%; background: #fff; color: #303133; font-size: 13px; line-height: 1.5; }
.ia-section { display: flex; flex-direction: column; gap: 12px; }
.ia-section-divider { margin-top: 20px; padding-top: 20px; border-top: 1px solid #ebeef5; }
.ia-head { display: flex; align-items: center; justify-content: space-between; gap: 12px; flex-wrap: wrap; }
.ia-title { margin: 0; font-size: 16px; font-weight: 600; color: #1f2937; }
.ia-kpis { display: grid; grid-template-columns: repeat(auto-fit, minmax(180px, 1fr)); gap: 10px; }
.ia-kpi { padding: 10px 14px; border: 1px solid #ebeef5; border-radius: 6px; background: #fafbfd; display: flex; flex-direction: column; gap: 4px; }
.ia-kpi-label { color: #606266; display: inline-flex; align-items: center; gap: 4px; }
.ia-kpi-inline { display: flex; align-items: baseline; gap: 8px; flex-wrap: wrap; }
.ia-kpi-val { font-size: 20px; font-weight: 600; line-height: 1.2; color: #1f2937; }
.ia-tip-icon { color: #909399; cursor: help; }
.ia-subbar { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; margin-top: 2px; }
.ia-sub-label { font-weight: 600; color: #303133; }
.ia-legend { display: flex; align-items: center; gap: 12px; flex-wrap: wrap; color: #606266; }
.ia-legend-item { display: inline-flex; align-items: center; gap: 5px; }
.ia-dot { width: 8px; height: 8px; border-radius: 50%; flex-shrink: 0; }
.ia-dot-sm { display: inline-block; width: 6px; height: 6px; border-radius: 50%; margin-right: 4px; vertical-align: middle; }
.ia-table-wrap { width: 100%; overflow-x: auto; border: 1px solid #ebeef5; border-radius: 6px; }
.ia-table { width: 100%; border-collapse: collapse; background: #fff; font-size: 13px; }
.ia-table th, .ia-table td { padding: 9px 12px; border-bottom: 1px solid #ebeef5; text-align: left; vertical-align: middle; white-space: nowrap; }
.ia-table th { background: #f5f7fa; color: #606266; font-weight: 600; }
.ia-table tbody tr:last-child td { border-bottom: none; }
.ia-table .is-num { text-align: right; }
.ia-bar-col { min-width: 260px; width: 46%; }
.ia-bar { height: 8px; border-radius: 4px; background: #edf0f5; overflow: hidden; display: flex; margin-bottom: 5px; }
.ia-seg { height: 100%; min-width: 2px; transition: width 0.2s ease; }
.ia-seg-nums { display: flex; gap: 10px; flex-wrap: wrap; font-size: 12px; color: #606266; }
.ia-toolbar { display: flex; align-items: center; gap: 10px; flex-wrap: wrap; padding: 12px; background: #fafbfd; border: 1px solid #ebeef5; border-radius: 6px; }
.ia-field { display: flex; align-items: center; gap: 8px; flex: 1 1 220px; min-width: 0; }
.ia-field-label { color: #606266; flex-shrink: 0; }
.ia-select { width: 100%; }
.ia-opt { display: flex; flex-direction: column; line-height: 16px; padding: 1px 0; }
.ia-opt-name { color: #303133; overflow: hidden; text-overflow: ellipsis; }
.ia-opt-meta { font-size: 12px; color: #909399; }
.ia-run-strip { display: flex; align-items: center; justify-content: space-between; gap: 10px; flex-wrap: wrap; padding: 10px 12px; border: 1px solid #ebeef5; border-radius: 6px; background: #fafbfd; }
.ia-run-meta { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.ia-badge { padding: 1px 6px; border-radius: 4px; font-size: 12px; background: #edf0f5; color: #606266; }
.ia-badge.is-after { background: #ecf5ff; color: #409eff; }
.ia-alert { margin: 0; }
.ia-callout { padding: 10px 12px; border-radius: 6px; border: 1px solid #ebeef5; background: #fafbfd; }
.ia-callout.is-highlight { border-color: #c6e2ff; background: #f4f9ff; }
.ia-callout.is-warn { border-color: #f3d19e; background: #fdf6ec; }
.ia-callout-main { margin: 0 0 4px; font-weight: 500; color: #303133; }
.ia-callout-sub { margin: 0; font-size: 12px; color: #606266; }
.ia-guide, .ia-empty { display: flex; align-items: center; gap: 8px; padding: 12px 14px; border: 1px dashed #dcdfe6; border-radius: 6px; color: #606266; background: #fafbfd; }
.ia-error { display: flex; align-items: center; gap: 8px; padding: 10px 12px; border: 1px solid #fbc4c4; border-radius: 6px; background: #fef0f0; color: #c45656; flex-wrap: wrap; }
.ia-error-msg { flex: 1; min-width: 160px; }
.ia-hint { margin: 0; font-size: 12px; color: #909399; }
.ia-hint.is-warn { color: #e6a23c; }
.ia-num { font-variant-numeric: tabular-nums; }
.ia-strong { font-weight: 500; color: #1f2937; }
.ia-primary { color: #409eff; }
.ia-muted { color: #909399; }
.ia-ml { margin-left: 6px; font-size: 12px; }
.is-good { color: #16a34a; font-weight: 500; }
.is-bad { color: #dc2626; font-weight: 500; }
.is-muted { color: #909399; }
@media (max-width: 768px) {
  .ia-toolbar { flex-direction: column; align-items: stretch; }
  .ia-field { flex: 1 1 auto; }
}
</style>
