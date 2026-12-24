import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import * as taxonomy from '../src/utils/algorithmTaxonomy.mjs'

test('catalog modality, legacy labels and audio task codes', () => {
  assert.deepEqual(
    taxonomy.MODALITY_GROUPS.map((group) => group.items.map((item) => item.value)),
    [
      ['detect', 'semanticSeg', 'segment', 'classify', 'pose', 'obb'],
      [
        'speechRecognition',
        'speechSynthesis',
        'soundClassification',
        'voiceprintRecognition',
        'speechWakeup',
        'speechTranslation'
      ]
    ]
  )
  assert.equal(taxonomy.getCategoryLabel('semanticSeg'), '语义分割算法')
  assert.equal(taxonomy.getCategoryLabel('faceDetect'), '人脸识别算法')
  assert.equal(taxonomy.getCategoryShortLabel('personDetect'), '行人检测')
  for (const { value } of taxonomy.VISION_CATEGORIES) assert.ok(taxonomy.isVisionCategory(value))
  for (const { value, categories, label } of taxonomy.AUDIO_TASK_TYPES) {
    assert.equal(taxonomy.getCategoryModality(categories[0]), 'audio')
    assert.ok(taxonomy.isAudioAnnotationType(value))
    assert.equal(taxonomy.getTaskTypeLabel(value), label)
  }
  assert.equal(taxonomy.formatDurationMs(0), '00:00')
  assert.equal(taxonomy.formatDurationMs(65999), '01:05')
  assert.equal(taxonomy.formatDurationMs(3601000), '01:00:01')
  assert.equal(taxonomy.formatDurationMs(null), '—')
})

test('audio covers use stable SVG variants without replacing uploaded images', async () => {
  const source = readFileSync(new URL('../src/utils/algorithmCover.js', import.meta.url), 'utf8')
    .replace('./algorithmTaxonomy.mjs', new URL('../src/utils/algorithmTaxonomy.mjs', import.meta.url).href)
    .replace('import.meta.glob(', '(() => ({}))(')
  const covers = await import('data:text/javascript,' + encodeURIComponent(source))
  const id = '2105220271139991553'
  for (const row of [
    { id, modality: 'audio' },
    { id, category: 'speechRecognition' }
  ]) {
    const cover = covers.algorithmCoverUrl(row)
    assert.ok(covers.AUDIO_ALGORITHM_COVERS.includes(cover))
    assert.match(cover, /^data:image\/svg/)
    assert.equal(covers.algorithmCoverUrl({ ...row, imageUrl: '/own.png' }), '/own.png')
  }
  assert.ok(covers.ALGORITHM_COVERS.includes(covers.algorithmCoverUrl({ id })))
})
