/* SPDX-License-Identifier: MIT */
import test from 'node:test'
import assert from 'node:assert/strict'
import { computed, reactive, ref } from 'vue'
import { readFileSync } from 'node:fs'

const source = readFileSync(new URL('../src/views/DecisionAI/cloudAi/CloudVisionEditor.vue', import.meta.url), 'utf8')
const script = source.split('<script setup>')[1].split('</script>')[0].replace(/^import .*$/gm, '')
const choices = [
  { id: '-1', mediaCapability: 'VIDEO', systemProvider: true, visionProvider: true, available: true },
  { id: '2', mediaCapability: 'FRAMES', available: true },
  { id: '3', mediaCapability: 'NONE', available: true },
  { id: '4', mediaCapability: 'UNKNOWN', available: true },
  { id: '5', mediaCapability: 'VIDEO', available: false }
]
async function open(row) {
  let init
  const writes = []
  const deps = {
    ref, computed, reactive, defineProps: () => ({ row, targets: [{ id: 1, stream: 'main', protocol: 'VLSTREAM' }] }),
    defineEmits: () => () => {}, onMounted: f => { init = f }, t: key => key,
    getReviewOptions: async () => ({ code: 200, data: choices }),
    authManager: { getIdentitySnapshot: () => 1, isIdentityCurrent: id => id === 1 },
    cloudDevice: { bind: async () => ({ grantId: 'g' }), saveVision: data => writes.push(data), changeVision: (_, data) => writes.push(data) },
    ElMessage: { success() {} }, cloudError: e => e.message
  }
  const vm = new Function(...Object.keys(deps), script + '\nreturn {form,options,valid,video,frames,manualInterval,intervalSeconds,confidencePercent,save}')(...Object.values(deps))
  await init()
  return { ...vm, writes }
}

test('continuous rules omit legacy polling and state/change selection and accept only verified modalities', async () => {
  assert.doesNotMatch(source, /判断方式|检查间隔|changeOnly|form\.seconds/)
  const vm = await open()
  assert.deepEqual(vm.options.value.map(item => item.id), ['-1', '2'])
  vm.form.prompt = '门口有人进入'
  vm.form.providerId = '3'
  await vm.save(true)
  assert.equal(vm.writes.length, 0)
  vm.form.providerId = '-1'
  assert.equal(vm.video.value, true)
  await vm.save(true)
  assert.deepEqual(vm.writes[0], { enabled: true, confidencePercent: 80, targetIntervalMs: 0, providerId: '-1', prompt: '门口有人进入', cameras: ['g'], origin: 'CLOUD' })
})

test('editing legacy rules never posts stale interval or mode; unavailable providers need an explicit replacement', async () => {
  const vm = await open({ providerId: '3', seconds: 30, changeOnly: true, prompt: '门打开' })
  assert.equal(vm.form.providerId, '')
  vm.form.providerId = '2'
  assert.equal(vm.video.value, false)
  await vm.save(false)
  assert.deepEqual(vm.writes[0], { enabled: false, confidencePercent: 80, targetIntervalMs: 0, providerId: '2', prompt: '门打开' })
})

test('only frame groups can send a manual target and both model types persist the threshold', async () => {
  const vm = await open({ providerId: '2', prompt: '有人进入', targetIntervalMs: 1500, confidencePercent: 89 })
  assert.equal(vm.manualInterval.value, true)
  assert.equal(vm.intervalSeconds.value, 1.5)
  assert.equal(vm.confidencePercent.value, 89)
  assert.equal(vm.frames.value, true)
  vm.intervalSeconds.value = 1
  vm.confidencePercent.value = 92
  await vm.save(true)
  assert.equal(vm.writes[0].targetIntervalMs, 1000)
  assert.equal(vm.writes[0].confidencePercent, 92)
  vm.form.providerId = '-1'
  assert.equal(vm.frames.value, false)
  await vm.save(true)
  assert.equal(vm.writes[1].targetIntervalMs, 0)
  assert.equal(vm.writes[1].confidencePercent, 92)
  vm.form.providerId = '2'
  vm.manualInterval.value = false
  await vm.save(true)
  assert.equal(vm.writes[2].targetIntervalMs, 0)
})

test('manual settings reject out of range values before creating rules', async () => {
  const vm = await open()
  vm.form.providerId = '2'
  vm.form.prompt = '有人经过'
  assert.equal(vm.manualInterval.value, false)
  vm.manualInterval.value = true
  for (const seconds of [0, 0.5, 7.5, NaN, null]) {
    vm.intervalSeconds.value = seconds
    await vm.save(false)
  }
  vm.intervalSeconds.value = 7
  for (const percent of [0, 89.3, 101, NaN, null]) {
    vm.confidencePercent.value = percent
    await vm.save(false)
  }
  assert.equal(vm.writes.length, 0)
  vm.confidencePercent.value = 100
  await vm.save(false)
  assert.equal(vm.writes[0].targetIntervalMs, 7000)
  assert.equal(vm.writes[0].confidencePercent, 100)
})

test('list shows the target only on frame models, including defaults for legacy settings', () => {
  const rules = readFileSync(new URL('../src/views/DecisionAI/cloudAi/CloudVisionRules.vue', import.meta.url), 'utf8')
  const t = (label, values) => label.replace(/\{(\w+)\}/g, (_, key) => values[key])
  const policy = new Function('t', rules.slice(rules.indexOf('function policy('), rules.indexOf('function delay(')) +
    '\nreturn policy')(t)
  assert.equal(policy({ inputMode: 'VIDEO', targetIntervalMs: 1300 }), '告警阈值 80%')
  assert.equal(policy({ inputMode: 'FRAMES', targetIntervalMs: 0 }), '告警阈值 80% · 自动送检')
  assert.equal(policy({ inputMode: 'FRAMES', confidencePercent: 91, targetIntervalMs: 1500 }), '告警阈值 91% · 目标间隔 1.5 秒')
})

test('continuous analysis distinguishes normal processing, delay and overload without warnings on stopped rules', () => {
  const rules = readFileSync(new URL('../src/views/DecisionAI/cloudAi/CloudVisionRules.vue', import.meta.url), 'utf8')
  const t = (label, values) => label.replace(/\{(\w+)\}/g, (_, key) => values[key])
  const delay = new Function('t', rules.slice(rules.indexOf('function delay('), rules.indexOf('async function load(')) +
    '\nreturn delay')(t)
  assert.equal(delay({ enabled: true, delaySeconds: 1 }), '')
  assert.equal(delay({ enabled: true, delaySeconds: 8 }), '分析延迟约 8 秒')
  assert.equal(delay({ enabled: true, delaySeconds: 72, missedWindows: 4 }), '分析延迟约 72 秒 · 积压超限，4 段未分析')
  assert.equal(delay({ enabled: false, delaySeconds: 72, missedWindows: 4 }), '')
})
