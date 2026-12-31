import test from 'node:test'
import assert from 'node:assert/strict'
import {
  ALLOWED_STEP_KINDS, FLOW_DEFAULTS, areaRatioToPercent, buildDeviceReviewPayload, buildFlowPayload,
  createDraftStep, distinctSmallModelIds, hydrateDeviceReview, hydrateInitialForm, hydrateInitialSteps, insertStepAt,
  isBackgroundClassLabel, isFeedbackFrame, moveStep, percentToAreaRatio, providersByKind, removeStepAt, serializeFlowSteps, sourceSettingErrors,
  stepSettingErrors, suggestedFlowName, validateFlow, validateDeviceReview, validateStep,
  passagePatch, hasPassage, passageRules, reconcileSteps, MAX_PROMPT_LENGTH
} from '../src/views/DecisionAI/cloudAi/cloudFlowState.mjs'
import { cloneReviewFlow } from '../src/utils/deviceReview.mjs'

const primary = { modelId: '-9107199254740997', name: '人员检测', annotationType: 'object_detection' }
const semantic = { modelId: '-9107199254740998', name: '区域', annotationType: 'semantic_segmentation' }
const models = [primary, semantic]
const providers = [
  { id: '9207199254740993', kind: 'JEV', name: '决策' },
  { id: '4', kind: 'MULTIMODAL', modelName: '多模态' },
  { id: '5', kind: 'VISION', modelName: '视觉' }
]

test('ordered repeated model steps keep exact identifiers, alert preferences and the condition on each incoming link', () => {
  assert.deepEqual(ALLOWED_STEP_KINDS, ['SMALL', 'MULTIMODAL', 'VISION', 'JEV'])
  const opts = { isCreateMode: true, model: primary }
  let steps = []
  for (const kind of ['SMALL', 'MULTIMODAL', 'VISION', 'SMALL', 'JEV']) {
    steps = insertStepAt(steps, steps.length, kind, { ...opts, provider: providersByKind(providers, kind)[0] }).steps
  }
  assert.deepEqual(steps.map(s => s.alert), [false, false, false, false, true])
  assert.deepEqual(steps.map(s => s.when), Array(5).fill('ALWAYS'))
  assert.deepEqual([...distinctSmallModelIds(steps)], [primary.modelId])
  steps[1] = { ...steps[1], alert: true, _alertTouched: true, when: 'ALWAYS', prompt: ' 已有人吗 ' }
  steps = moveStep(steps, 0, 2, opts)
  assert.deepEqual(steps.map(s => s.when), Array(5).fill('ALWAYS'))
  steps = removeStepAt(steps, 4, opts)
  assert.deepEqual(steps.map(s => s.alert), [true, false, false, true])
  steps[3].when = 'HIT'
  const payload = buildFlowPayload({ form: { ...FLOW_DEFAULTS, name: ' 测试 ' }, cameras: ['grant'], operationId: 'new', steps,
    models, providers, enabled: true, revision: 7, isEdit: true })
  assert.equal('nodeId' in payload, false)
  assert.equal('detectionMode' in payload, false)
  assert.equal(payload.revision, 7)
  assert.equal(payload.steps[0].prompt, '已有人吗')
  assert.equal(payload.steps[2].modelId, primary.modelId)
  assert.equal(payload.steps[2].when, 'ALWAYS')
  assert.equal(payload.steps[3].when, 'HIT')
  assert.deepEqual(serializeFlowSteps(hydrateInitialSteps({ ...payload, id: 'stored' }), models, providers), payload.steps)
})

test('each type retains only its own thresholds and segmentation area is persisted as a fraction', () => {
  for (const name of ['__background__', '背景', 'bg', ' Background ']) assert.equal(isBackgroundClassLabel(name), true, name)
  assert.equal(isBackgroundClassLabel('person'), false)
  for (const annotationType of ['instance_segmentation', 'semantic_segmentation', 'image_classification', 'object_detection']) {
    const model = { ...semantic, annotationType }
    const step = createDraftStep('SMALL', { ...model, classes: [1, 3, 1], minAreaRatio: percentToAreaRatio(4.2) })
    const [body] = serializeFlowSteps([step], [model], [])
    assert.deepEqual(body.classes, [1, 3])
    assert.equal(body.annotationType, annotationType)
    if (annotationType.endsWith('segmentation')) {
      assert.equal(body.minAreaRatio, 0.042)
      assert.equal(areaRatioToPercent(body.minAreaRatio), 4.2)
    } else assert.equal('minAreaRatio' in body, false)
  }
})

test('the locked hardware step stays out of the cloud payload and its edge may be edited', () => {
  const opts = { isCreateMode: true, isDeviceMode: true, model: semantic }
  let { steps } = insertStepAt([], 0, 'SMALL', opts)
  assert.equal(steps[0].when, 'ALWAYS')
  steps = insertStepAt(steps, 1, 'JEV', { ...opts, provider: providers[0] }).steps
  assert.equal(steps[1].when, 'ALWAYS')
  steps[1].when = 'HIT'
  steps[1].prompt = '确认'
  const suffix = buildDeviceReviewPayload({ deviceAlert: true, steps, models, providers })
  assert.equal(suffix.steps.length, 2)
  assert.equal(suffix.steps[0].alert, false)
  assert.equal(suffix.steps[0].when, 'ALWAYS')
  assert.equal(suffix.steps[0].minAreaRatio, 0.01)
  assert.equal('reportInterval' in suffix.steps[0], false)
  assert.equal(suffix.steps[1].providerId, providers[0].id)
  assert.equal(suffix.steps[1].alert, true)
  assert.equal(suffix.steps[1].when, 'HIT')
  const reopened = hydrateDeviceReview(cloneReviewFlow(suffix))
  assert.deepEqual(buildDeviceReviewPayload({ ...reopened, models, providers }), suffix)
})

test('new edges always continue, including prepending, reordering and extending a saved flow', () => {
  const opts = { isCreateMode: true, model: primary }
  let steps = insertStepAt([], 0, 'SMALL', opts).steps
  steps = insertStepAt(steps, 0, 'VISION', { ...opts, provider: providers[2] }).steps
  assert.deepEqual(steps.map(s => [s.when, s.alert]), [['ALWAYS', false], ['ALWAYS', true]])
  steps = moveStep(steps, 1, 0, opts)
  assert.deepEqual(steps.map(s => s.when), ['ALWAYS', 'ALWAYS'])
  steps[1].when = 'HIT'
  const saved = hydrateInitialSteps({ id: 'old', steps })
  const extended = insertStepAt(saved, 1, 'JEV', { provider: providers[0] }).steps
  assert.deepEqual(extended.map(s => s.when), ['ALWAYS', 'ALWAYS', 'HIT'])
  assert.deepEqual(extended.map(s => s.alert), [false, false, true])
  assert.equal(hydrateDeviceReview({ steps: [steps[1]] }).steps[0].when, 'HIT')
})

test('only direct video flows choose between the latest segment and the ordered queue', () => {
  const steps = [createDraftStep('VISION', { providerId: '5', prompt: '出现人员' })]
  const draft = { steps, models, providers, cameras: ['grant'], operationId: 'new', enabled: true }
  const form = hydrateInitialForm({})
  const payload = buildFlowPayload({ ...draft, form })
  assert.equal(payload.detectionMode, 'REALTIME')
  assert.equal(hydrateInitialForm({ ...payload, id: 'stored' }).detectionMode, 'REALTIME')
  assert.equal(hydrateInitialForm({ id: 'old', steps }).detectionMode, 'COMPLETE')
  form.detectionMode = 'COMPLETE'
  const ordered = buildFlowPayload({ ...draft, form, isEdit: true, revision: 3 })
  assert.equal(ordered.detectionMode, 'COMPLETE')
  assert.equal(hydrateInitialForm({ ...ordered, id: 'stored' }).detectionMode, 'COMPLETE')
  assert.equal('detectionMode' in buildDeviceReviewPayload({ ...draft, form }), false)
})

test('automatic defaults require no advanced inputs and preserve custom source and node settings', () => {
  assert.deepEqual(hydrateInitialForm({}), { name: '', detectionMode: 'REALTIME', sampleFps: 1, preSeconds: 5, postSeconds: 10 })
  const form = { name: '夜间巡查', detectionMode: 'COMPLETE', sampleFps: 0.4, preSeconds: 0, postSeconds: 18 }
  assert.deepEqual(hydrateInitialForm({ id: 'stored', ...form }), form)
  for (const kind of ALLOWED_STEP_KINDS) {
    const step = createDraftStep(kind)
    assert.equal(step.confidence, kind === 'SMALL' ? 0.5 : 0.8)
    assert.equal(step.reportInterval, 30)
    assert.equal(step.when, 'ALWAYS')
  }
  const steps = [createDraftStep('SMALL', { modelName: '安全帽', confidence: 0.63, reportInterval: 45 }), createDraftStep('VISION')]
  assert.equal(suggestedFlowName(steps), '安全帽 → 视觉模型')
  assert.ok(suggestedFlowName(Array(32).fill(steps[1])).length <= 64)
  assert.equal(steps[0].confidence, 0.63)
  assert.equal(steps[0].reportInterval, 45)
})

test('untouched settings validate for a full cloud flow and a device review, invalid advanced fields remain visible to validation', () => {
  const ctx = {
    identityCurrent: true, canReview: true, smallModelsLoaded: true,
    models: [{ ...semantic, available: true }], providers: [{ ...providers[2], available: true }]
  }
  const small = insertStepAt([], 0, 'SMALL', { model: semantic, isCreateMode: true }).steps
  const { steps } = insertStepAt(small, 1, 'VISION', { provider: ctx.providers[0], isCreateMode: true })
  steps[1].prompt = '前方有人吗'
  const form = { ...FLOW_DEFAULTS, name: suggestedFlowName(steps) }
  const input = { form, steps, targets: [{ stream: 'main' }], ctx }
  assert.equal(validateFlow({ ...input, form: hydrateInitialForm({}), steps: [] }).summaryReason, '请至少添加 1 个模型节点')
  assert.equal(validateFlow(input).valid, true)
  assert.equal(validateDeviceReview({ deviceModel: primary, steps, ctx }).valid, true)
  assert.deepEqual(sourceSettingErrors(form), [])
  assert.deepEqual(stepSettingErrors(steps[0], true, false), [])
  form.sampleFps = 0
  assert.equal(validateFlow(input).targetKey, 'source')
  assert.equal(sourceSettingErrors(form).length, 1)
  form.sampleFps = 2
  steps[0].minAreaRatio = 1.5
  assert.equal(validateFlow(input).targetKey, steps[0]._key)
  assert.equal(stepSettingErrors(steps[0], true, false).length, 1)
  steps[0].minAreaRatio = 0
  steps[1].reportInterval = 0
  assert.equal(validateFlow(input).targetKey, steps[1]._key)
  assert.equal(validateDeviceReview({ deviceModel: primary, steps, ctx }).valid, true)
  steps[1].confidence = 0
  assert.equal(validateDeviceReview({ deviceModel: primary, steps, ctx }).targetKey, steps[1]._key)
})

test('geometry fixes the first edge, allows any later models and survives editing without leaking into device steps', () => {
  const lineCrossing = { ax: 0, ay: .2, bx: 1, by: .2, classId: 0, positiveIn: true, keepAlerts: true }
  const steps = hydrateInitialSteps({ id: 'a', steps: [
    { kind: 'SMALL', modelId: '0', lineCrossing, classes: [12], alert: false },
    { kind: 'VISION', providerId: '5', prompt: '过线', when: 'ALWAYS', alert: true },
    { kind: 'SMALL', modelId: '0', alert: false }
  ] })
  assert.deepEqual(steps.map(step => step.when), ['ALWAYS', 'HIT', 'ALWAYS'])
  assert.equal(insertStepAt(steps, 0, 'SMALL').inserted, null)
  assert.equal(moveStep(steps, 0, 1), steps)
  assert.equal(moveStep(steps, 2, 0), steps)
  const payload = serializeFlowSteps(steps, [], providers)
  assert.deepEqual(payload[0].lineCrossing, { ...lineCrossing, keepAlerts: false })
  assert.deepEqual(payload[0].classes, [])
  assert.equal(payload[1].when, 'HIT')
  assert.equal(payload[2].when, 'ALWAYS')
  assert.equal('lineCrossing' in serializeFlowSteps(steps, [], providers, { isDeviceMode: true })[0], false)
})

test('only the drawn member is updated, and a secondary line still gates review after reloading', () => {
  const rows = ['0', '2'].map(modelId => ({ kind: 'SMALL', modelId, classes: [3] }))
  const steps = hydrateInitialSteps({ id: 'a', steps: [
    { ...rows[0], models: rows }, { kind: 'VISION', providerId: '5', prompt: '过线', when: 'ALWAYS' }
  ] })
  const line = { ax: 0, ay: .6, bx: 1, by: .6, classId: 1, positiveIn: true }
  Object.assign(steps[0], passagePatch(steps[0], 1, line))
  assert.ok(hasPassage(steps[0]))
  assert.equal(reconcileSteps(steps)[1].when, 'HIT')
  assert.equal(moveStep(steps, 1, 0), steps)
  const payload = serializeFlowSteps(steps, [], providers)
  assert.equal(payload[1].when, 'HIT')
  assert.deepEqual(payload[0].models[0].classes, [3])
  assert.deepEqual(payload[0].models[1].classes, [])
  assert.equal(payload[0].models[0].lineCrossing, undefined)
  const edited = hydrateInitialSteps({ id: 'a', steps: payload })[0]
  Object.assign(edited, passagePatch(edited, 0, { ...line, ay: .4 }))
  assert.deepEqual(passageRules(edited).map(item => item.ay), [.4, .6])
  Object.assign(edited, passagePatch(edited, 1, null))
  assert.deepEqual(passageRules(edited).map(item => item.ay), [.4])
})

test('long conditions are validated per model in both cloud and device review', () => {
  assert.equal(MAX_PROMPT_LENGTH, 2000)
  for (const provider of providers) {
    const step = createDraftStep(provider.kind, { providerId: provider.id, prompt: '人'.repeat(2000) })
    for (const isDeviceMode of [true, false]) {
      assert.equal(serializeFlowSteps([step], [], providers, { isDeviceMode })[0].prompt, step.prompt)
    }
    const ctx = { providers: [{ ...provider, available: true }], canReview: true, providersLoaded: true }
    assert.doesNotMatch(validateStep(step, 0, ctx).join(), /判断条件/)
    step.prompt += '车'
    assert.match(validateStep(step, 0, ctx, (key, params) => key.replace('{max}', params?.max)).join(), /2000/)
  }
})

test('converting an old detector transfers the automatic alert to the last review only', () => {
  const steps = hydrateInitialSteps({ id: 'old', legacyBinding: true, steps: [
    { kind: 'SMALL', modelId: '0', lineCrossing: { ax: .1 }, alert: true }
  ] })
  const chain = insertStepAt(steps, 1, 'VISION', { isCreateMode: true }).steps
  assert.deepEqual(chain.map(s => s.alert), [false, true])
  const more = insertStepAt(chain, 1, 'JEV', { isCreateMode: true }).steps
  assert.deepEqual(more.map(s => s.when), ['ALWAYS', 'HIT', 'ALWAYS'])
  chain[0]._alertTouched = true
  chain[0].alert = true
  assert.deepEqual(insertStepAt(chain, 2, 'JEV', { isCreateMode: true }).steps.map(s => s.alert), [true, false, true])
})

test('same-kind groups preserve independent settings, link, alert and exact ids in both editors', () => {
  const rows = [
    { kind: 'SMALL', ...primary, classes: [0], confidence: 0.44 },
    { kind: 'SMALL', ...semantic, classes: [1], minAreaRatio: 0.05, confidence: 0.73 }
  ]
  const small = { ...rows[0], match: 'ALL', models: rows, alert: false }
  const pair = ['9207199254740993', '9207199254740994'].map((providerId, i) => ({
    kind: 'JEV', providerId, confidence: i ? 0.88 : 0.75, prompt: i ? '条件乙' : '条件甲'
  }))
  const flow = { id: 'id', steps: [small, { ...pair[0], when: 'HIT', models: pair, alert: true }] }
  for (const isDeviceMode of [false, true]) {
    const steps = isDeviceMode ? hydrateDeviceReview(flow).steps : hydrateInitialSteps(flow)
    assert.deepEqual([...distinctSmallModelIds(steps)], [primary.modelId, semantic.modelId])
    const saved = serializeFlowSteps(steps, models, providers, { isDeviceMode })
    assert.deepEqual(saved.map(item => item.match), ['ALL', 'ANY'])
    assert.equal(saved[0].models[1].minAreaRatio, 0.05)
    assert.deepEqual(saved[0].models.map(item => item.classes), [[0], [1]])
    assert.deepEqual(saved[1].models.map(item => item.prompt), ['条件甲', '条件乙'])
    assert.deepEqual(saved[1].models.map(item => item.providerId), pair.map(item => item.providerId))
    assert.ok(saved[1].models.every(item => item.when === 'HIT' && item.alert && !item.models))
    steps[1].others[0].prompt = ''
    assert.match(validateStep(steps[1], 1, { providers, canReview: true, providersLoaded: true }).join(), /判断条件/)
    steps[1].others[0].providerId = pair[0].providerId
    assert.match(validateStep(steps[1], 1, {}).join(), /重复/)
  }
})

test('preview of a nearby frame is never the picture of the reported hit', () => {
  const burst = { frames: 2, capturedAt: 9010, feedbackAt: 9200, previewAt: 9010 }
  assert.equal(isFeedbackFrame(burst), false)
  assert.equal(isFeedbackFrame({ ...burst, previewAt: 9200 }), true)
  assert.equal(isFeedbackFrame({ frames: 0, capturedAt: 9010, previewAt: 9010 }), false)
  assert.equal(isFeedbackFrame({ frames: 18, capturedAt: 9010, previewAt: 9010 }), true)
  assert.equal(isFeedbackFrame({ frames: 18, capturedAt: 9010, previewAt: 9000 }), false)
  assert.equal(isFeedbackFrame({ frames: 1, capturedAt: 9010 }), false)
})
