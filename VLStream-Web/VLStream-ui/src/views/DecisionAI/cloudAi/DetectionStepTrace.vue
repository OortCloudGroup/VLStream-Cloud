<!-- SPDX-License-Identifier: MIT -->
<template>
  <section class="step-trace">
    <header class="step-trace__head">
      <div class="step-trace__title-group">
        <h4 class="step-trace__title">{{ $tp(title) }}</h4>
        <span v-if="steps.length" class="step-trace__count">
          {{
            hasUnrunSteps
              ? $tp('已执行 {executed} / {total} 步', { executed: executedCount, total: steps.length })
              : $tp('共 {total} 步', { total: steps.length })
          }}
        </span>
      </div>
      <div v-if="hasHeaderMeta" class="step-trace__meta">
        <span v-if="hasText(flowName)" class="step-trace__chip" data-i18n-ignore>{{ flowName }}</span>
        <span v-if="hasRevision" class="step-trace__chip">
          {{ $tp('版本') }} <span class="step-trace__mono" data-i18n-ignore>{{ flowRevision }}</span>
        </span>
        <span v-if="hasTriggerStep" class="step-trace__chip step-trace__chip--alert">
          {{ $tp('触发告警 · 第 {step} 步', { step: triggerStepNumber }) }}
        </span>
        <span v-if="!steps.length && hasText(fallbackKind)" class="step-trace__chip step-trace__chip--kind">
          {{ $tp(kindLabel(fallbackKind)) }}
        </span>
      </div>
    </header>

    <div v-if="hasText(condition)" class="step-trace__condition">
      <span class="step-trace__condition-label">{{ $tp('判断条件') }}</span>
      <span class="step-trace__condition-text" data-i18n-ignore>{{ condition }}</span>
    </div>

    <ol v-if="steps.length" class="step-trace__list" :style="{ '--trace-max-height': maxHeight }">
      <li
        v-for="(step, idx) in steps"
        :key="`${step.stepNumber ?? idx + 1}-${idx}`"
        class="step-trace__item"
        :class="itemClasses(step)"
      >
        <div class="step-trace__rail" aria-hidden="true">
          <span class="step-trace__index">{{ step.stepNumber ?? idx + 1 }}</span>
          <span v-if="idx < steps.length - 1" class="step-trace__line" />
        </div>

        <div class="step-trace__card">
          <div class="step-trace__top">
            <div class="step-trace__identity">
              <span
                v-if="originLabel(step.origin)"
                class="step-trace__origin"
                :class="`is-${String(step.origin).toLowerCase()}`"
              >
                {{ $tp(originLabel(step.origin)) }}
              </span>
              <span
                v-if="hasText(step.kind)"
                class="step-trace__kind"
                :class="`is-${kindTone(step.kind)}`"
              >
                {{ $tp(kindLabel(step.kind)) }}
              </span>
              <span v-if="primaryModel(step)" class="step-trace__model" data-i18n-ignore>
                {{ primaryModel(step) }}
              </span>
              <span v-if="secondaryModelId(step)" class="step-trace__model-id" data-i18n-ignore>
                ID: {{ secondaryModelId(step) }}
              </span>
            </div>

            <div v-if="statusMeta(step.status) || alertMeta(step.alertState)" class="step-trace__badges">
              <span
                v-if="statusMeta(step.status)"
                class="step-trace__pill"
                :class="`is-${statusMeta(step.status).tone}`"
              >
                {{ $tp(statusMeta(step.status).label) }}
              </span>
              <span
                v-if="alertMeta(step.alertState)"
                class="step-trace__pill step-trace__pill--alert"
                :class="`is-${alertMeta(step.alertState).tone}`"
              >
                <span v-if="step.alertState === 'TRIGGERED'" class="step-trace__dot" aria-hidden="true" />
                {{ $tp(alertMeta(step.alertState).label) }}
              </span>
            </div>
          </div>

          <div v-if="hasMetrics(step)" class="step-trace__metrics">
            <span v-if="formatScore(step.score)" class="step-trace__metric">
              <span class="step-trace__metric-label">
                {{ $tp(isJevKind(step.kind) ? '条件成立概率' : '置信度') }}
              </span>
              <strong class="step-trace__metric-value">{{ formatScore(step.score) }}</strong>
            </span>
            <span v-if="formatThreshold(step.threshold)" class="step-trace__metric">
              <span class="step-trace__metric-label">{{ $tp('阈值') }}</span>
              <strong class="step-trace__metric-value">{{ formatThreshold(step.threshold) }}</strong>
            </span>
            <span v-if="whenLabel(step.when)" class="step-trace__metric">
              <span class="step-trace__metric-label">{{ $tp('执行条件') }}</span>
              <span class="step-trace__metric-text">{{ $tp(whenLabel(step.when)) }}</span>
            </span>
          </div>

          <p v-if="hasText(step.reason)" class="step-trace__reason" data-i18n-ignore>{{ step.reason }}</p>

          <details v-if="hasText(step.prompt)" class="step-trace__prompt">
            <summary>{{ $tp('查看节点提示词') }}</summary>
            <pre data-i18n-ignore>{{ step.prompt }}</pre>
          </details>
        </div>
      </li>
    </ol>

    <div v-else-if="hasText(fallbackReason) || formatScore(fallbackConfidence)" class="step-trace__fallback">
      <p v-if="hasText(fallbackReason)" class="step-trace__fallback-reason" data-i18n-ignore>{{ fallbackReason }}</p>
      <span v-if="formatScore(fallbackConfidence)" class="step-trace__fallback-score">
        {{ $tp(isJevKind(fallbackKind) ? '条件成立概率' : '置信度') }} {{ formatScore(fallbackConfidence) }}
      </span>
    </div>
  </section>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  title: { type: String, default: '节点判断过程' },
  flowName: { type: String, default: '' },
  flowRevision: { type: [String, Number], default: null },
  triggerStepNumber: { type: [String, Number], default: null },
  condition: { type: String, default: '' },
  fallbackKind: { type: String, default: '' },
  fallbackReason: { type: String, default: '' },
  fallbackConfidence: { type: [String, Number], default: null },
  steps: { type: Array, default: () => [] },
  maxHeight: { type: String, default: '340px' }
})

const KIND_LABELS = {
  SMALL: '小模型',
  YOLO: '小模型',
  MULTIMODAL: '多模态',
  VISION: '视觉模型',
  JEV: 'JEV'
}

const KIND_TONES = {
  SMALL: 'small',
  YOLO: 'small',
  MULTIMODAL: 'multimodal',
  VISION: 'vision',
  JEV: 'jev'
}

const STATUS_META = {
  HIT: { label: '命中', tone: 'hit' },
  MISS: { label: '未命中', tone: 'miss' },
  UNCERTAIN: { label: '证据不足', tone: 'uncertain' },
  PENDING: { label: '等待中', tone: 'pending' },
  SKIPPED: { label: '未执行', tone: 'skipped' }
}

const ALERT_META = {
  TRIGGERED: { label: '触发告警', tone: 'triggered' },
  CONFIGURED: { label: '命中后告警', tone: 'configured' },
  NOT_TRIGGERED: { label: '未触发告警', tone: 'not-triggered' },
  NO_ALERT: { label: '不告警', tone: 'no-alert' }
}

const hasText = value => typeof value === 'string' ? value.trim().length > 0 : value != null && String(value).trim().length > 0
const hasRevision = computed(() => props.flowRevision != null && String(props.flowRevision).trim() !== '')
const hasTriggerStep = computed(() => props.triggerStepNumber != null && String(props.triggerStepNumber).trim() !== '')
const hasHeaderMeta = computed(() => (
  hasText(props.flowName) ||
  hasRevision.value ||
  hasTriggerStep.value ||
  (!props.steps.length && hasText(props.fallbackKind))
))

const executedCount = computed(() => props.steps.filter(step => step && step.status !== 'PENDING' && step.status !== 'SKIPPED').length)
const hasUnrunSteps = computed(() => props.steps.some(step => step && (step.status === 'PENDING' || step.status === 'SKIPPED')))

function normalizeKind(kind) {
  return String(kind || '').trim().toUpperCase()
}

function isJevKind(kind) {
  return normalizeKind(kind) === 'JEV'
}

function kindLabel(kind) {
  const key = normalizeKind(kind)
  if (!key) return ''
  if (KIND_LABELS[key]) return KIND_LABELS[key]
  if (/YOLO/i.test(key)) return '小模型'
  return String(kind).trim()
}

function kindTone(kind) {
  const key = normalizeKind(kind)
  if (KIND_TONES[key]) return KIND_TONES[key]
  if (/YOLO/i.test(key)) return 'small'
  return 'default'
}

function originLabel(origin) {
  if (origin === 'DEVICE') return '设备端'
  if (origin === 'CLOUD') return '云端'
  return ''
}

function statusMeta(status) {
  return STATUS_META[status] || null
}

function alertMeta(alertState) {
  return ALERT_META[alertState] || null
}

function whenLabel(when) {
  if (when === 'ALWAYS') return '总是执行'
  if (when === 'HIT') return '上一步命中时'
  return ''
}

function primaryModel(step) {
  const name = step?.modelName != null ? String(step.modelName).trim() : ''
  if (name) return name
  const id = step?.modelId != null ? String(step.modelId).trim() : ''
  return id
}

function secondaryModelId(step) {
  const name = step?.modelName != null ? String(step.modelName).trim() : ''
  const id = step?.modelId != null ? String(step.modelId).trim() : ''
  return name && id && name !== id ? id : ''
}

function toPercent(value) {
  if (value == null || value === '') return NaN
  const raw = Number(value)
  if (!Number.isFinite(raw) || raw < 0) return NaN
  if (raw <= 1) return raw * 100
  if (raw <= 100) return raw
  return NaN
}

function formatScore(value) {
  const pct = toPercent(value)
  return Number.isFinite(pct) ? `${pct.toFixed(1)}%` : ''
}

function formatThreshold(value) {
  const pct = toPercent(value)
  return Number.isFinite(pct) ? `${Number(pct.toFixed(2))}%` : ''
}

function hasMetrics(step) {
  return Boolean(formatScore(step?.score) || formatThreshold(step?.threshold) || whenLabel(step?.when))
}

function itemClasses(step) {
  const triggered = Boolean(step?.isTriggerStep || step?.alertState === 'TRIGGERED')
  return {
    'is-triggered': triggered,
    'is-hit': !triggered && step?.status === 'HIT',
    'is-uncertain': !triggered && step?.status === 'UNCERTAIN',
    'is-pending': step?.status === 'PENDING',
    'is-skipped': step?.status === 'SKIPPED'
  }
}
</script>

<style scoped>
.step-trace {
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #ffffff;
  overflow: hidden;
}

.step-trace__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 10px;
  padding: 9px 12px;
  background: #f8fafc;
  border-bottom: 1px solid #e6ebf2;
}

.step-trace__head:last-child {
  border-bottom: 0;
}

.step-trace__title-group {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px 8px;
  min-width: 0;
}

.step-trace__title {
  margin: 0;
  font-size: 13px;
  font-weight: 600;
  line-height: 1.4;
  color: #0f172a;
}

.step-trace__count {
  display: inline-flex;
  align-items: center;
  padding: 1px 7px;
  border-radius: 999px;
  background: #eef2f6;
  color: #475569;
  font-size: 11.5px;
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}

.step-trace__meta {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
  min-width: 0;
  max-width: 100%;
}

.step-trace__chip {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  max-width: 100%;
  padding: 2px 7px;
  border-radius: 4px;
  border: 1px solid #e2e8f0;
  background: #ffffff;
  color: #334155;
  font-size: 11.5px;
  line-height: 1.4;
  overflow-wrap: anywhere;
  word-break: break-word;
}

.step-trace__chip--alert {
  border-color: #fecaca;
  background: #fef2f2;
  color: #b91c1c;
  font-weight: 500;
}

.step-trace__chip--kind {
  border-color: #d1fae5;
  background: #ecfdf5;
  color: #047857;
}

.step-trace__mono {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-variant-numeric: tabular-nums;
}

.step-trace__condition {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 4px 8px;
  padding: 8px 12px;
  background: #fbfcfe;
  border-bottom: 1px solid #eef2f6;
  font-size: 12.5px;
  line-height: 1.5;
  color: #334155;
}

.step-trace__condition:last-child {
  border-bottom: 0;
}

.step-trace__condition-label {
  flex-shrink: 0;
  padding: 1px 6px;
  border-radius: 4px;
  background: #eef2f6;
  color: #475569;
  font-size: 11.5px;
  font-weight: 500;
}

.step-trace__condition-text {
  min-width: 0;
  overflow-wrap: anywhere;
  word-break: break-word;
}

.step-trace__list {
  margin: 0;
  padding: 10px 12px;
  list-style: none;
  max-height: var(--trace-max-height, 340px);
  overflow-y: auto;
  overflow-x: hidden;
  scrollbar-width: thin;
  scrollbar-color: #cbd5e1 transparent;
}

.step-trace__list::-webkit-scrollbar {
  width: 6px;
}

.step-trace__list::-webkit-scrollbar-thumb {
  background: #cbd5e1;
  border-radius: 999px;
}

.step-trace__list::-webkit-scrollbar-track {
  background: transparent;
}

.step-trace__item {
  display: flex;
  align-items: stretch;
  gap: 10px;
}

.step-trace__rail {
  display: flex;
  flex-direction: column;
  align-items: center;
  flex-shrink: 0;
  width: 22px;
  padding-top: 8px;
}

.step-trace__index {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: 6px;
  border: 1px solid #dbe2ea;
  background: #f1f5f9;
  color: #475569;
  font-size: 11.5px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  line-height: 1;
}

.step-trace__item.is-triggered .step-trace__index {
  border-color: #fca5a5;
  background: #fef2f2;
  color: #b91c1c;
}

.step-trace__item.is-hit .step-trace__index {
  border-color: #a7f3d0;
  background: #ecfdf5;
  color: #047857;
}

.step-trace__item.is-uncertain .step-trace__index {
  border-color: #fcd34d;
  background: #fffbeb;
  color: #b45309;
}

.step-trace__item.is-pending .step-trace__index {
  border-color: #bfdbfe;
  background: #eff6ff;
  color: #1d4ed8;
}

.step-trace__item.is-skipped .step-trace__index {
  border-style: dashed;
  border-color: #cbd5e1;
  background: #f8fafc;
  color: #94a3b8;
}

.step-trace__line {
  width: 1px;
  flex: 1;
  min-height: 10px;
  margin-top: 4px;
  background: #e2e8f0;
}

.step-trace__card {
  flex: 1;
  min-width: 0;
  margin-bottom: 8px;
  padding: 8px 10px;
  border: 1px solid #e6ebf2;
  border-radius: 6px;
  background: #ffffff;
}

.step-trace__item:last-child .step-trace__card {
  margin-bottom: 0;
}

.step-trace__item.is-triggered .step-trace__card {
  border-color: #fecaca;
  border-left: 3px solid #dc2626;
  background: #fffdfd;
}

.step-trace__item.is-skipped .step-trace__card {
  border-style: dashed;
  border-color: #d8e0ea;
  background: #f8fafc;
}

.step-trace__top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 10px;
}

.step-trace__identity {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 6px;
  min-width: 0;
  flex: 1 1 180px;
}

.step-trace__origin {
  display: inline-flex;
  align-items: center;
  padding: 1px 5px;
  border-radius: 4px;
  font-size: 11px;
  font-weight: 500;
  line-height: 1.4;
}

.step-trace__origin.is-device {
  background: #f1f5f9;
  color: #334155;
  border: 1px solid #dbe2ea;
}

.step-trace__origin.is-cloud {
  background: #f0f9ff;
  color: #0369a1;
  border: 1px solid #bae6fd;
}

.step-trace__kind {
  display: inline-flex;
  align-items: center;
  padding: 1px 6px;
  border-radius: 4px;
  font-size: 11.5px;
  font-weight: 500;
  line-height: 1.4;
  white-space: nowrap;
}

.step-trace__kind.is-small {
  background: #eef4ff;
  color: #2563eb;
}

.step-trace__kind.is-multimodal {
  background: #ecfdf5;
  color: #047857;
}

.step-trace__kind.is-vision {
  background: #fef3c7;
  color: #b45309;
}

.step-trace__kind.is-jev {
  background: #f3e8ff;
  color: #6d28d9;
}

.step-trace__kind.is-default {
  background: #f1f5f9;
  color: #475569;
}

.step-trace__model {
  font-size: 13px;
  font-weight: 600;
  line-height: 1.4;
  color: #1e293b;
  overflow-wrap: anywhere;
  word-break: break-word;
}

.step-trace__model-id {
  font-size: 11.5px;
  line-height: 1.4;
  color: #64748b;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  overflow-wrap: anywhere;
  word-break: break-word;
}

.step-trace__badges {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
  flex-shrink: 0;
}

.step-trace__pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 1px 7px;
  border-radius: 4px;
  border: 1px solid transparent;
  font-size: 11.5px;
  font-weight: 500;
  line-height: 1.45;
  white-space: nowrap;
}

.step-trace__pill.is-hit {
  background: #ecfdf5;
  border-color: #a7f3d0;
  color: #047857;
}

.step-trace__pill.is-miss {
  background: #f1f5f9;
  border-color: #e2e8f0;
  color: #475569;
}

.step-trace__pill.is-uncertain {
  background: #fffbeb;
  border-color: #fde68a;
  color: #b45309;
}

.step-trace__pill.is-pending {
  background: #eff6ff;
  border-color: #bfdbfe;
  color: #1d4ed8;
}

.step-trace__pill.is-skipped {
  background: #f8fafc;
  border-color: #cbd5e1;
  border-style: dashed;
  color: #64748b;
}

.step-trace__pill.is-triggered {
  background: #fef2f2;
  border-color: #fecaca;
  color: #b91c1c;
  font-weight: 600;
}

.step-trace__pill.is-configured {
  background: #fff7ed;
  border-color: #fed7aa;
  color: #c2410c;
}

.step-trace__pill.is-not-triggered,
.step-trace__pill.is-no-alert {
  background: #f8fafc;
  border-color: #e2e8f0;
  color: #64748b;
}

.step-trace__dot {
  width: 6px;
  height: 6px;
  border-radius: 999px;
  background: #dc2626;
}

.step-trace__metrics {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px 12px;
  margin-top: 6px;
  font-size: 12px;
  line-height: 1.45;
  color: #475569;
}

.step-trace__metric {
  display: inline-flex;
  align-items: baseline;
  gap: 4px;
  min-width: 0;
}

.step-trace__metric-label {
  color: #64748b;
}

.step-trace__metric-value {
  font-weight: 600;
  color: #1e293b;
  font-variant-numeric: tabular-nums;
}

.step-trace__metric-text {
  color: #334155;
}

.step-trace__reason {
  margin: 6px 0 0;
  padding: 6px 8px;
  border-radius: 5px;
  border-left: 2px solid #cbd5e1;
  background: #f8fafc;
  color: #334155;
  font-size: 12.5px;
  line-height: 1.5;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  word-break: break-word;
}

.step-trace__item.is-triggered .step-trace__reason {
  border-left-color: #ef4444;
  background: #fff8f8;
}

.step-trace__item.is-uncertain .step-trace__reason {
  border-left-color: #f59e0b;
  background: #fffdf5;
}

.step-trace__prompt {
  margin-top: 6px;
  font-size: 12px;
  color: #475569;
}

.step-trace__prompt summary {
  cursor: pointer;
  color: #2563eb;
  user-select: none;
  line-height: 1.5;
}

.step-trace__prompt pre {
  margin: 6px 0 0;
  padding: 7px 9px;
  max-height: 160px;
  overflow: auto;
  border-radius: 5px;
  border: 1px solid #e2e8f0;
  background: #f8fafc;
  color: #334155;
  font-size: 12px;
  line-height: 1.5;
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  word-break: break-word;
}

.step-trace__fallback {
  display: flex;
  align-items: baseline;
  flex-wrap: wrap;
  gap: 4px 10px;
  padding: 10px 12px;
  font-size: 12.5px;
  line-height: 1.55;
  color: #334155;
}

.step-trace__fallback-reason {
  margin: 0;
  overflow-wrap: anywhere;
  word-break: break-word;
}

.step-trace__fallback-score {
  color: #475569;
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}

@media (max-height: 820px) {
  .step-trace__list {
    max-height: min(var(--trace-max-height, 340px), 280px);
  }
}

@media (max-width: 640px) {
  .step-trace__head {
    padding: 8px 10px;
  }

  .step-trace__condition {
    padding: 7px 10px;
  }

  .step-trace__list {
    padding: 8px 10px;
    max-height: min(var(--trace-max-height, 340px), 260px);
  }

  .step-trace__item {
    gap: 8px;
  }

  .step-trace__card {
    padding: 7px 9px;
  }

  .step-trace__identity {
    flex-basis: 100%;
  }
}
</style>
