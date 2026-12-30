import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'
import test from 'node:test'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { ELEMENT_LOCALE_LOADERS, LANGUAGES, RTL_CODES, matchLocale, normalizeLocale } from '../src/i18n/languages.js'
import { applyLocaleDictionary, localeOptions, phraseCatalog, reviewedPhrases } from '../src/i18n/catalog.js'
import { groupLocaleOptions, matchesLocale } from '../src/i18n/localeSearch.js'
import { tableHeaderEnglish } from '../src/i18n/tableHeaders.js'
import elementEn from '../node_modules/element-plus/es/locale/lang/en.mjs'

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

test('all 71 locales have complete coverage and zero Han leaks outside zh/ja', async () => {
  const localesDir = path.join(srcI18nDir, 'locales')
  const hanRe = /[\u3400-\u9fff]/
  const hanAllowed = new Set(['zh-CN', 'zh-TW', 'ja-JP'])
  const allTargetKeys = [
    ...new Set([
      ...Object.keys(phraseCatalog['zh-CN']),
      ...Object.keys(tableHeaderEnglish),
      ...detectionChineseNames
    ])
  ]

  for (const key of Object.keys(phraseCatalog['zh-CN'])) {
    assert.ok(phraseCatalog['en-US'][key] && !hanRe.test(phraseCatalog['en-US'][key]), `en-US missing or contains Han for ${JSON.stringify(key)}`)
  }

  for (const lang of LANGUAGES) {
    if (lang.code === 'zh-CN' || lang.code === 'en-US' || lang.catalogAlias) continue
    const dictPath = path.join(localesDir, `${lang.dictionary}.js`)
    assert.ok(fs.existsSync(dictPath), `missing dictionary file for ${lang.code}`)
    const dict = (await import(pathToFileURL(dictPath).href)).default
    const reviewed = reviewedPhrases[lang.code] || new Set()

    for (const key of allTargetKeys) {
      const hasDict = Object.prototype.hasOwnProperty.call(dict, key) && typeof dict[key] === 'string' && dict[key].trim().length > 0
      const hasReviewed = reviewed.has(key)
      assert.ok(hasDict || hasReviewed, `${lang.code}: missing translation for ${JSON.stringify(key)}`)
    }

    applyLocaleDictionary(lang.code, dict)
    if (!hanAllowed.has(lang.code)) {
      for (const [key, value] of Object.entries(dict)) {
        assert.ok(!hanRe.test(value), `${lang.code}: Han leak in dictionary for ${JSON.stringify(key)} => ${JSON.stringify(value)}`)
      }
      for (const [key, value] of Object.entries(phraseCatalog[lang.code])) {
        assert.ok(!hanRe.test(value), `${lang.code}: Han leak in catalog for ${JSON.stringify(key)} => ${JSON.stringify(value)}`)
      }
    }
  }
})

test('all non-English locales have Element Plus loaders and valid custom locale packs', async () => {
  const customCodes = [
    'ur-PK', 'mr-IN', 'gu-IN', 'am-ET', 'ha-NG', 'ne-NP', 'si-LK', 'ka-GE', 'gl-ES',
    'is-IS', 'cy-GB', 'ga-IE', 'zu-ZA', 'ff-CM', 'yo-NG', 'ig-NG', 'ln-CD', 'sn-ZW'
  ]
  for (const lang of LANGUAGES) {
    if (lang.code === 'zh-CN' || lang.code === 'en-US' || lang.code === 'pcm-NG') continue
    assert.ok(
      typeof ELEMENT_LOCALE_LOADERS[lang.code] === 'function',
      `missing Element Plus loader for ${lang.code}`
    )
  }

  const allowedEmpty = new Set(['el.datepicker.year', 'el.pagination.pageClassifier'])
  const placeholders = text => (String(text).match(/\{\w+\}/g) || []).slice().sort()
  const hanRe = /[\u3400-\u9fff]/

  function checkShape(obj, ref, prefix, code) {
    assert.deepEqual(Object.keys(obj).sort(), Object.keys(ref).sort(), `${code}: key mismatch at ${prefix || 'root'}`)
    for (const [k, rv] of Object.entries(ref)) {
      const ov = obj[k]
      const full = `${prefix}${k}`
      if (Array.isArray(rv)) {
        assert.ok(Array.isArray(ov) && ov.length === rv.length, `${code}: invalid array at ${full}`)
        ov.forEach((item, idx) => {
          assert.ok(typeof item === 'string' && item.trim().length > 0, `${code}: empty item at ${full}[${idx}]`)
          assert.ok(!hanRe.test(item), `${code}: Han leak at ${full}[${idx}]`)
        })
      } else if (rv && typeof rv === 'object') {
        checkShape(ov, rv, `${full}.`, code)
      } else {
        assert.equal(typeof ov, 'string', `${code}: non-string at ${full}`)
        if (!allowedEmpty.has(full)) {
          assert.ok(ov.trim().length > 0, `${code}: empty string at ${full}`)
        }
        assert.ok(!hanRe.test(ov), `${code}: Han leak at ${full}`)
        assert.deepEqual(placeholders(ov), placeholders(rv), `${code}: placeholder mismatch at ${full}`)
      }
    }
  }

  for (const code of customCodes) {
    const filePath = path.join(srcI18nDir, 'elementLocales', `${code}.js`)
    assert.ok(fs.existsSync(filePath), `missing custom Element Plus file for ${code}`)
    const mod = await import(pathToFileURL(filePath).href)
    checkShape(mod.default, elementEn, '', code)
  }
})

test('CloudAlgorithmConfig key phrases translate cleanly across representative locales', async () => {
  const keyPhrases = [
    '摄像机配置',
    '小模型',
    '复核',
    '检测流程',
    '其他数据',
    '多模态大模型',
    'Jev 决策大模型',
    '命中后继续',
    '始终继续',
    '最小画面占比',
    '检测事件',
    '待核验取流',
    '等待应用',
    '配置已停用',
    '等待应用最新配置',
    '通行规则',
    '通行日报',
    '{models} 个模型 × {cameras} 台摄像机 · 启用后持续检测'
  ]
  const representativeLocales = ['ar', 'it-IT', 'ur-PK', 'ja-JP', 'zh-TW']
  const hanRe = /[\u3400-\u9fff]/

  for (const code of representativeLocales) {
    const dict = (await import(pathToFileURL(path.join(srcI18nDir, 'locales', `${code}.js`)).href)).default
    applyLocaleDictionary(code, dict)
  }

  for (const phrase of keyPhrases) {
    const enVal = phraseCatalog['en-US'][phrase]
    assert.ok(enVal && !hanRe.test(enVal), `en-US invalid for ${phrase}`)
    for (const code of representativeLocales) {
      const value = phraseCatalog[code][phrase]
      assert.ok(value && value.trim().length > 0, `${code} empty for ${phrase}`)
      if (code !== 'zh-TW') {
        assert.notEqual(value, enVal, `${code} fell back to English for ${phrase}`)
      }
      if (code !== 'zh-TW' && code !== 'ja-JP') {
        assert.ok(!hanRe.test(value), `${code} leaked Han for ${phrase}`)
      }
    }
  }
})
