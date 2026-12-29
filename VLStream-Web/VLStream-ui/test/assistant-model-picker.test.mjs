import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  buildAssistantModelOptions,
  resolveActiveAssistantModel
} from '../src/utils/assistantModelPicker.mjs'

test('buildAssistantModelOptions includes both LLM and built-in vision when available', () => {
  const options = buildAssistantModelOptions({
    llm: 'glm-5.4',
    vision: 'oort-vl-2b'
  })

  assert.equal(options.length, 2)
  assert.equal(options[0].id, 'llm')
  assert.equal(options[0].value, false)
  assert.equal(options[0].title, 'glm-5.4')
  assert.equal(options[0].badge, 'LLM')
  assert.equal(options[0].disabled, false)

  assert.equal(options[1].id, 'vision')
  assert.equal(options[1].value, true)
  assert.equal(options[1].titleKey, '内置视觉')
  assert.equal(options[1].badgeKey, '免费')
  assert.equal(options[1].modelName, 'oort-vl-2b')
  assert.equal(options[1].disabled, false)
})

test('buildAssistantModelOptions omits LLM when missing and disables vision when missing', () => {
  const visionOnly = buildAssistantModelOptions({ vision: 'oort-vl-2b' })
  assert.equal(visionOnly.length, 1)
  assert.equal(visionOnly[0].id, 'vision')
  assert.equal(visionOnly[0].disabled, false)

  const llmOnly = buildAssistantModelOptions({ llm: 'glm-5.4' })
  assert.equal(llmOnly.length, 2)
  assert.equal(llmOnly[0].id, 'llm')
  assert.equal(llmOnly[1].id, 'vision')
  assert.equal(llmOnly[1].disabled, true)
  assert.equal(llmOnly[1].descriptionKey, '暂不可用')
})

test('resolveActiveAssistantModel matches current boolean value with safe fallback', () => {
  const options = buildAssistantModelOptions({ llm: 'glm-5.4', vision: 'oort-vl-2b' })
  assert.equal(resolveActiveAssistantModel(options, false)?.id, 'llm')
  assert.equal(resolveActiveAssistantModel(options, true)?.id, 'vision')

  const visionOnly = buildAssistantModelOptions({ vision: 'oort-vl-2b' })
  assert.equal(resolveActiveAssistantModel(visionOnly, false)?.id, 'vision')
})
