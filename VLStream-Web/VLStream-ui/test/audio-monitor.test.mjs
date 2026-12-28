import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'
import {
  audioStateLabel, audioTaskType, buildAudioRulePayload, formatConfidence, formatSeconds, hasEventAudio,
  isAudioEvent, isMonitorSource, localAudioFields, validAudioFile
} from '../src/utils/audioMonitor.mjs'

test('runtime states distinguish camera outages, simulation and a disabled rule', () => {
  for (const [runtimeState, label] of Object.entries({
    RUNNING: '运行中', NO_AUDIO: '无音频轨', NO_AUDIO_TRACK: '无音频轨', RECONNECTING: '重连中',
    PREPARING: '准备中', WAITING_SIMULATION: '待模拟测试', READY_SIMULATION: '待模拟测试',
    DISABLED: '已停用', ERROR: '异常', FAILED: '异常'
  })) assert.equal(audioStateLabel({ runtimeState }), label)
  assert.equal(audioStateLabel({ sourceMode: 'SIMULATION' }), '待模拟测试')
  assert.equal(audioStateLabel({ enabled: false, runtimeState: 'RUNNING' }), '已停用')
})

test('only media references imply playback, but any audio marker suppresses visual review', () => {
  for (const row of [{ audioUrl: '/clip' }, { audio: ['/clip'] }, { audioMediaId: '42' }]) {
    assert.ok(hasEventAudio(row))
    assert.ok(isAudioEvent(row))
  }
  for (const row of [{ audioMonitorEventId: 'id' }, { eventData: { source: 'AUDIO_MONITOR' } },
    { eventData: '{"source":"AUDIO_MONITOR"}' }]) {
    assert.ok(isAudioEvent(row))
    assert.equal(hasEventAudio(row), false)
  }
  for (const row of [null, { audio: [] }, { eventData: '{bad' }, { eventData: { source: 'CLOUD_AI' } }]) {
    assert.equal(isAudioEvent(row), false)
  }
  assert.equal(isMonitorSource('{"other":"AUDIO_MONITOR"}'), false)
})

const form = {
  name: '  Alarm  ', algorithmId: '2105220271139991553', modelId: '2105220271139991554',
  sourceMode: 'SIMULATION', grantId: 'stale', taskType: 'speech_wakeup', keywordsText: ' help, stop ',
  targetLabels: ' glass ', confidence: 0.75, cooldownSeconds: 3600, preSeconds: 0, postSeconds: 30,
  enabled: false, revision: 0, runtimeMessage: 'not editable'
}

test('new simulation rule preserves long IDs and zero pre-roll, omitting stale fields', () => {
  assert.equal(audioTaskType('speechWakeup'), form.taskType)
  assert.deepEqual(buildAudioRulePayload(form), {
    name: 'Alarm', sourceMode: 'SIMULATION', grantId: null, algorithmId: form.algorithmId,
    modelId: form.modelId, keywordsText: 'help, stop', targetLabels: '', confidence: 0.75,
    cooldownSeconds: 3600, preSeconds: 0, postSeconds: 30, enabled: false
  })
})

test('camera update retains revision and grant, clears hidden wake words', () => {
  assert.equal(audioTaskType('soundClassification'), 'sound_classification')
  const payload = buildAudioRulePayload({ ...form, id: '1', sourceMode: 'CAMERA', grantId: 'safe',
    taskType: 'sound_classification' })
  assert.equal(payload.revision, 0)
  assert.equal(payload.grantId, 'safe')
  assert.equal(payload.keywordsText, '')
  assert.equal(payload.targetLabels, 'glass')
  assert.equal(payload.confidence, 0.75)
})

test('local playground never forwards relay credentials, prompts or hidden task options', () => {
  const inputs = { wakeWord: ' help ', modelName: 'relay', providerId: '123', prompt: 'extra', candidateLabels: ' bell ', text: ' hello ', targetLanguage: 'en' }
  assert.deepEqual(localAudioFields('speechWakeup', form.modelId, inputs, 0.5),
    { engine: 'local', modelId: form.modelId, wakeWord: 'help' })
  assert.deepEqual(localAudioFields('soundClassification', form.modelId, inputs, 0.01),
    { engine: 'local', modelId: form.modelId, candidateLabels: 'bell', confidence: '0.01' })
  assert.deepEqual(localAudioFields('voiceprintRecognition', form.modelId, inputs, 0.6),
    { engine: 'local', modelId: form.modelId, candidateLabels: 'bell', confidence: '0.6' })
  assert.deepEqual(localAudioFields('speechSynthesis', form.modelId, inputs, 0.5),
    { engine: 'local', modelId: form.modelId, text: 'hello' })
  assert.deepEqual(localAudioFields('speechRecognition', form.modelId, inputs, 0.5),
    { engine: 'local', modelId: form.modelId, targetLanguage: 'en' })
  assert.deepEqual(localAudioFields('speechTranslation', form.modelId, inputs, 0.5),
    { engine: 'local', modelId: form.modelId, targetLanguage: 'en' })
})

test('percentages preserve zero and distinguish missing or invalid scores', () => {
  assert.equal(formatConfidence(0), '0.0%')
  assert.equal(formatConfidence('0.8716'), '87.2%')
  assert.equal(formatConfidence(1), '100.0%')
  for (const value of [null, undefined, '', ' ', 'n/a', Infinity]) assert.equal(formatConfidence(value), '—')
})

test('durations round fractional seconds cleanly without trailing zeros', () => {
  assert.equal(formatSeconds(0), '0')
  assert.equal(formatSeconds(0.5), '0.5')
  assert.equal(formatSeconds(5), '5')
  assert.equal(formatSeconds(2.7500625), '2.75')
  assert.equal(formatSeconds(2.999), '3')
  for (const value of [null, undefined, '', ' ', NaN, Infinity]) assert.equal(formatSeconds(value), '—')
})

test('shared audio validation accepts only nonempty supported files up to 500 MiB (or custom relay limit)', () => {
  const localLimit = 500 * 1024 * 1024
  const relayLimit = 25 * 1024 * 1024
  for (const ext of ['WAV', 'mp3', 'M4A', 'ogg', 'flac', 'webm']) {
    assert.ok(validAudioFile({ name: 'test.' + ext, size: localLimit }))
    assert.ok(validAudioFile({ name: 'test.' + ext, size: relayLimit }, relayLimit))
  }
  for (const file of [null, { name: 'x.wav', size: 0 }, { name: 'x.flac', size: localLimit + 1 }, { name: 'x.mp4', size: 1 }]) {
    assert.equal(validAudioFile(file), false)
  }
  assert.equal(validAudioFile({ name: 'x.wav', size: relayLimit + 1 }, relayLimit), false)
})

test('vite dev proxy forwards audio monitor endpoints to backendProxy', () => {
  const config = readFileSync(new URL('../vite.config.js', import.meta.url), 'utf8')
  assert.match(config, /'\/audio-monitor'\s*:\s*backendProxy/)
})
