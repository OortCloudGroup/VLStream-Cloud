import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import { deviceDeploymentRows } from '../src/utils/deviceModelDeployment.mjs'
import { deploymentStatus, deploymentTag } from '../src/utils/modelDispatchBatch.mjs'

test('device reports distinguish a disabled model from a stopped or running model', async () => {
  const source = readFileSync(new URL('../src/utils/deviceStateDisplay.js', import.meta.url), 'utf8')
    .replace("import { currentLocale, translatePhrase } from '@/i18n'", 'const translatePhrase = value => value')
  const { modelStatusText } = await import('data:text/javascript,' + encodeURIComponent(source))
  assert.equal(modelStatusText('disabled'), '已停用')
  assert.equal(modelStatusText('DISABLED'), '已停用')
  assert.equal(modelStatusText('running'), '运行中')
  assert.equal(modelStatusText('stopped'), '已停止')
  assert.equal(modelStatusText('custom'), 'custom')
  assert.equal(modelStatusText(null), '未上报')
})

test('device deployment status is scoped to the selected device and expires to unknown', () => {
  const now = 1_800_000_000_000
  const rows = deviceDeploymentRows([
    { requestId:'pending', deviceId:17, fileName:'model-a', dispatchStatus:'PUBLISHED', downloadExpiresAt:Math.floor(now / 1000) + 60 },
    { requestId:'expired', deviceId:'17', trainingId:'training-b', dispatchStatus:'DOWNLOADED', downloadExpiresAt:Math.floor(now / 1000) - 1 },
    { requestId:'other-device', deviceId:18, fileName:'model-c', dispatchStatus:'SUCCESS' }
  ], '17', now)

  assert.equal(rows.length, 1)
  assert.equal(rows[0].requestId, 'pending')
  assert.equal(rows[0].modelName, 'model-a')
  assert.equal(rows[0].label, deploymentStatus({ state:'PUBLISHED' }))
  assert.equal(rows[0].type, deploymentTag({ state:'PUBLISHED' }))
  assert.equal(rows.some(row => row.requestId === 'expired'), false)
})
