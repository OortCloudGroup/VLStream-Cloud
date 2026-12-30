import test from 'node:test'
import assert from 'node:assert/strict'
import {
  LEGACY_VISION_EVENT_TYPE,
  VISION_EVENT_TYPE,
  cloudEventConditionSummary,
  cloudEventSearchClass,
  cloudEventTitle,
  cloudVisionConfidenceText,
  eventStatusMeta,
  hasCloudDeviceEvidence,
  isCloudVisionEvent,
  normalizeCloudEventType,
  reviewStatusTone
} from '../src/views/DecisionAI/cloudAi/cloudEventDisplay.mjs'

test('event management opens cloud camera evidence for GPU and direct vision flow events', () => {
  assert.equal(hasCloudDeviceEvidence({ source: 'CLOUD_DEVICE' }), true)
  assert.equal(hasCloudDeviceEvidence(JSON.stringify({ source: 'CLOUD_VISION', origin: 'FLOW', kind: 'JEV' })), true)
  for (const data of [null, '{bad', { source: 'CLOUD_AI' }, { source: 'DEVICE' }]) {
    assert.equal(hasCloudDeviceEvidence(data), false)
  }
})

test('normalizeCloudEventType maps legacy 大模型直检 records to 大模型检测 without mutating YOLO labels', () => {
  assert.equal(normalizeCloudEventType(LEGACY_VISION_EVENT_TYPE), VISION_EVENT_TYPE)
  assert.equal(normalizeCloudEventType(' 大模型直检 '), VISION_EVENT_TYPE)
  assert.equal(normalizeCloudEventType('', { source: 'CLOUD_VISION' }), VISION_EVENT_TYPE)
  assert.equal(normalizeCloudEventType('未戴安全帽', { source: 'CLOUD_DEVICE' }), '未戴安全帽')
})

test('cloudEventTitle translates normalized LLM detection label and delegates YOLO classes', () => {
  const translate = key => (key === VISION_EVENT_TYPE ? 'LLM detection' : key)
  const detectLabel = (label, locale) => `${label}@${locale}`

  assert.equal(
    cloudEventTitle({ event_type: LEGACY_VISION_EVENT_TYPE, detail: { source: 'CLOUD_VISION' } }, 'en-US', detectLabel, translate),
    'LLM detection'
  )
  assert.equal(
    cloudEventTitle({ eventType: VISION_EVENT_TYPE }, 'zh-CN', detectLabel, key => key),
    VISION_EVENT_TYPE
  )
  assert.equal(
    cloudEventTitle({ event_type: 'person', detail: { source: 'CLOUD_DEVICE' } }, 'zh-CN', detectLabel, translate),
    'person@zh-CN'
  )
})

test('cloudEventSearchClass preserves search compatibility with legacy 大模型直检 rows', () => {
  const fallback = query => (query === '人员' ? 'person' : undefined)
  assert.equal(cloudEventSearchClass('大模型检测', 'zh-CN', fallback), LEGACY_VISION_EVENT_TYPE)
  assert.equal(cloudEventSearchClass('LLM detection', 'en-US', fallback), LEGACY_VISION_EVENT_TYPE)
  assert.equal(cloudEventSearchClass('人员', 'zh-CN', fallback), 'person')
  assert.equal(cloudEventSearchClass('', 'zh-CN', fallback), undefined)
})

test('cloudEventConditionSummary and cloudVisionConfidenceText format LLM event metadata cleanly', () => {
  const visionRow = {
    event_type: LEGACY_VISION_EVENT_TYPE,
    detail: {
      source: 'CLOUD_VISION',
      condition: '有人从门外进入时发警告',
      reason: '有人从门外进入，符合条件',
      confidence: 0.95
    }
  }
  assert.equal(isCloudVisionEvent(visionRow), true)
  assert.equal(cloudEventConditionSummary(visionRow), '有人从门外进入时发警告')
  assert.equal(cloudVisionConfidenceText(visionRow.detail), '95%')
  assert.equal(cloudVisionConfidenceText({ confidence: 0.934 }), '93.4%')
  assert.equal(cloudVisionConfidenceText({ confidence: 0 }), '')

  const yoloRow = {
    event_type: '未戴安全帽',
    detail: { source: 'CLOUD_DEVICE', condition: 'ignored' }
  }
  assert.equal(isCloudVisionEvent(yoloRow), false)
  assert.equal(cloudEventConditionSummary(yoloRow), '')
})

test('status and review tones resolve consistently', () => {
  assert.deepEqual(eventStatusMeta('processing'), { label: '正在处理', tone: 'primary' })
  assert.deepEqual(eventStatusMeta('completed'), { label: '已完成', tone: 'success' })
  assert.deepEqual(eventStatusMeta('pending'), { label: '待处理', tone: 'warning' })
  assert.deepEqual(eventStatusMeta('closed'), { label: '已关闭', tone: 'muted' })
  assert.equal(reviewStatusTone('CONFIRMED'), 'success')
  assert.equal(reviewStatusTone('MANUAL_REVIEW'), 'warning')
  assert.equal(reviewStatusTone('REJECTED'), 'muted')
  assert.equal(reviewStatusTone('ERROR'), 'danger')
})
