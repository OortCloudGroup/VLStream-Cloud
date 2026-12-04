import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import test from 'node:test'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { LANGUAGES, RTL_CODES, matchLocale, normalizeLocale } from '../src/i18n/languages.js'
import { localeOptions, phraseCatalog } from '../src/i18n/catalog.js'
import { groupLocaleOptions, matchesLocale } from '../src/i18n/localeSearch.js'
import { tableHeaderEnglish } from '../src/i18n/tableHeaders.js'

const testDir = path.dirname(fileURLToPath(import.meta.url))
const srcI18nDir = path.resolve(testDir, '../src/i18n')

const detectionClassesSrc = fs.readFileSync(path.join(srcI18nDir, 'detectionClasses.js'), 'utf8')
const detectionChineseNames = [...detectionClassesSrc.matchAll(/^\s*\["[^"]+","([^"]+)"/gm)].map(m => m[1])

test('71-locale registry and catalog invariants', () => {
  assert.equal(LANGUAGES.length, 71)
  assert.equal(localeOptions.length, 71)

  const codes = localeOptions.map(item => item.code)
  assert.equal(new Set(codes).size, 71, 'locale codes must be unique')

  assert.deepEqual(
    [...RTL_CODES].sort(),
    ['ar', 'ar-EG', 'fa-IR', 'he-IL', 'ur-PK'],
    'RTL set must contain the exact 5 RTL locales'
  )

  const sourceKeys = Object.keys(phraseCatalog['zh-CN'])
  for (const option of localeOptions) {
    assert.deepEqual(
      Object.keys(phraseCatalog[option.code]),
      sourceKeys,
      `${option.code} keys must match zh-CN`
    )
  }

  assert.equal(phraseCatalog['ar-EG'], phraseCatalog.ar, 'ar-EG must share the ar catalog object')
  assert.equal(phraseCatalog['pcm-NG'], phraseCatalog['en-US'], 'pcm-NG must share the en-US catalog object')
})

test('locale alias resolution and matching', () => {
  assert.equal(normalizeLocale('es-MX'), 'es-ES')
  assert.equal(normalizeLocale('es-419'), 'es-ES')
  assert.equal(matchLocale('zh-HK'), 'zh-TW')
  assert.equal(matchLocale('zh-Hant-TW'), 'zh-TW')
  assert.equal(matchLocale('sn-ZN'), 'sn-ZW')
  assert.equal(matchLocale('xx-YY'), undefined)
  assert.equal(normalizeLocale('xx-YY'), 'zh-CN')
})

test('lazy locale dictionaries preserve keys, placeholders, and non-empty values', async () => {
  const localesDir = path.join(srcI18nDir, 'locales')
  if (!fs.existsSync(localesDir)) return

  const files = fs.readdirSync(localesDir).filter(name => name.endsWith('.js'))
  if (!files.length) return

  const allowedKeys = new Set([
    ...Object.keys(phraseCatalog['zh-CN']),
    ...Object.keys(tableHeaderEnglish),
    ...detectionChineseNames
  ])
  const placeholders = text => (text.match(/\{\w+\}/g) || []).slice().sort()

  for (const file of files) {
    const mod = await import(pathToFileURL(path.join(localesDir, file)).href)
    const dict = mod.default
    assert.ok(dict && typeof dict === 'object' && !Array.isArray(dict), `${file} must export an object`)
    for (const [key, value] of Object.entries(dict)) {
      assert.ok(allowedKeys.has(key), `${file}: unexpected key ${JSON.stringify(key)}`)
      assert.ok(typeof value === 'string' && value.trim().length > 0, `${file}: empty value for ${JSON.stringify(key)}`)
      assert.deepEqual(
        placeholders(value),
        placeholders(key),
        `${file}: placeholder mismatch for ${JSON.stringify(key)}`
      )
    }
  }
})

test('localeSearch filters by accent-folded names, localized names, and codes', () => {
  const bySpanish = localeOptions.filter(opt => matchesLocale(opt, 'espanol'))
  assert.ok(bySpanish.some(opt => opt.code === 'es-ES'))

  const byKhmerEn = localeOptions.filter(opt => matchesLocale(opt, 'khmer'))
  const byKhmerZh = localeOptions.filter(opt => matchesLocale(opt, '高棉'))
  assert.ok(byKhmerEn.some(opt => opt.code === 'km-KH'))
  assert.ok(byKhmerZh.some(opt => opt.code === 'km-KH'))

  const byKa = localeOptions.filter(opt => matchesLocale(opt, 'ka-ge'))
  assert.ok(byKa.some(opt => opt.code === 'ka-GE'))

  const allGroups = groupLocaleOptions(localeOptions, '', { common: 'Common', more: 'More' })
  assert.equal(allGroups.length, 2)
  assert.equal(allGroups[0].options.length, 25)
  assert.equal(allGroups.reduce((sum, g) => sum + g.options.length, 0), 71)

  assert.deepEqual(groupLocaleOptions(localeOptions, 'zzzz', { common: 'Common', more: 'More' }), [])
})
