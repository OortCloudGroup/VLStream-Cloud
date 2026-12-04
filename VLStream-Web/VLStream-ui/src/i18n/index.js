import { computed, shallowReactive, watch } from 'vue'
import { createI18n } from 'vue-i18n'
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import en from 'element-plus/es/locale/lang/en'
import { DEFAULT_LOCALE, ELEMENT_LOCALE_LOADERS, LANGUAGES, matchLocale, normalizeLocale } from './languages'
import { applyLocaleDictionary, localeOptions, messages, phraseCatalog } from './catalog'
import { tableHeaderEnglish } from './tableHeaders'

export { DEFAULT_LOCALE, matchLocale, normalizeLocale }
export const STORAGE_KEY = 'language'

const languageByCode = new Map(LANGUAGES.map(item => [item.code, item]))

const detectBrowserLocale = () => {
  if (typeof navigator === 'undefined') return undefined
  const candidates = Array.isArray(navigator.languages) && navigator.languages.length
    ? navigator.languages
    : [navigator.language]
  for (const candidate of candidates) {
    const matched = matchLocale(candidate)
    if (matched) return matched
  }
  return undefined
}

const savedLocale = typeof localStorage !== 'undefined' ? matchLocale(localStorage.getItem(STORAGE_KEY)) : undefined
const initialLocale = savedLocale ?? detectBrowserLocale() ?? 'en-US'

export const i18n = createI18n({
  legacy: false,
  globalInjection: true,
  locale: initialLocale,
  fallbackLocale: DEFAULT_LOCALE,
  messages
})

const elementLocaleCache = shallowReactive({
  'zh-CN': zhCn,
  'en-US': en
})

const localeLoaders = import.meta.glob('./locales/*.js')
const loadedDictionaries = new Set(['zh-CN', 'en-US'])
const pendingLocaleLoads = new Map()

export const currentLocale = i18n.global.locale
export const elementLocale = computed(() =>
  elementLocaleCache[currentLocale.value] || (currentLocale.value.startsWith('zh') ? zhCn : en)
)
export const currentLocaleOption = computed(() => localeOptions.find(item => item.code === currentLocale.value) || localeOptions[0])

export const translatePhrase = (source, locale = currentLocale.value) => {
  if (typeof source !== 'string' || !source) return source
  const params = typeof locale === 'object' && locale !== null ? locale : null
  const normalizedLocale = normalizeLocale(params ? currentLocale.value : locale)
  const isChinese = normalizedLocale.startsWith('zh')
  const translated = phraseCatalog[normalizedLocale]?.[source]
    || (!isChinese ? phraseCatalog['en-US'][source] || tableHeaderEnglish[source] : undefined)
    || source
  return params ? translated.replace(/\{(\w+)\}/g, (placeholder, key) =>
    Object.prototype.hasOwnProperty.call(params, key) ? String(params[key]) : placeholder) : translated
}

// Match complete, catalogued UI messages. Never translate fragments of device
// names or other business data, and retain unknown diagnostic messages verbatim.
const numericMessageTemplate = source => /^\{\w+\}\s*(?:台设备|画面|米|公里|秒前|分钟前|小时前)$/.test(source)
const messageTemplates = Object.keys(phraseCatalog['en-US']).filter(source => /\{\w+\}/.test(source)
  // Very short open-ended prefixes such as “设备{name}” also match arbitrary
  // resource names and raw diagnostics. Require a meaningful fixed UI phrase.
  && (source.replace(/\{\w+\}/g, '').trim().length >= 4 || numericMessageTemplate(source))).map(source => {
  const keys = []
  let pattern = ''
  let offset = 0
  const escape = value => value.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')
  for (const match of source.matchAll(/\{(\w+)\}/g)) {
    pattern += escape(source.slice(offset, match.index)) + (numericMessageTemplate(source) ? '(\\d+(?:\\.\\d+)?)' : '([\\s\\S]*?)')
    keys.push(match[1])
    offset = match.index + match[0].length
  }
  pattern += escape(source.slice(offset))
  return { source, keys, pattern: new RegExp(`^${pattern}$`) }
}).sort((left, right) => right.source.replace(/\{\w+\}/g, '').length - left.source.replace(/\{\w+\}/g, '').length)

export const translateUiMessage = source => {
  if (typeof source !== 'string' || currentLocale.value === DEFAULT_LOCALE) return source
  const exact = translatePhrase(source)
  if (exact !== source) return exact
  for (const template of messageTemplates) {
    const match = source.match(template.pattern)
    if (match) {
      // Captures can contain user names, filenames, model IDs or raw diagnostics.
      // Translate the message shell only; never reinterpret captured business data.
      const params = Object.fromEntries(template.keys.map((key, index) => [key, match[index + 1]]))
      return translatePhrase(template.source, params)
    }
  }
  return source
}

export const formatDateTime = (value, options = {}) => {
  if (value === null || value === undefined || value === '') return ''
  const date = value instanceof Date ? value : new Date(value)
  if (Number.isNaN(date.getTime())) return String(value)
  return new Intl.DateTimeFormat(currentLocale.value, {
    dateStyle: 'medium',
    timeStyle: 'medium',
    ...options
  }).format(date)
}

export const formatNumber = (value, options = {}) => {
  const number = Number(value)
  return Number.isFinite(number) ? new Intl.NumberFormat(currentLocale.value, options).format(number) : String(value ?? '')
}

export const ensureLocaleMessages = async value => {
  const locale = normalizeLocale(value)
  const option = languageByCode.get(locale)
  if (!option) return locale
  if (pendingLocaleLoads.has(locale)) return pendingLocaleLoads.get(locale)

  const task = (async () => {
    const loads = []
    const dictKey = option.dictionary
    if (dictKey && !loadedDictionaries.has(dictKey)) {
      const loader = localeLoaders[`./locales/${dictKey}.js`]
      if (loader) {
        loads.push(
          loader()
            .then(mod => {
              if (mod?.default) {
                applyLocaleDictionary(dictKey, mod.default)
              }
              loadedDictionaries.add(dictKey)
            })
            .catch(err => {
              console.warn(`[i18n] Failed to load locale dictionary "${dictKey}":`, err)
            })
        )
      } else {
        loadedDictionaries.add(dictKey)
      }
    }

    if (!elementLocaleCache[locale] && ELEMENT_LOCALE_LOADERS[locale]) {
      loads.push(
        ELEMENT_LOCALE_LOADERS[locale]()
          .then(mod => {
            if (mod?.default) elementLocaleCache[locale] = mod.default
          })
          .catch(err => {
            console.warn(`[i18n] Failed to load Element Plus locale "${locale}":`, err)
          })
      )
    }

    await Promise.all(loads)
    i18n.global.mergeLocaleMessage(locale, {
      app: {
        name: 'VLStream Cloud',
        language: translatePhrase('语言', locale)
      }
    })
    return locale
  })().finally(() => {
    pendingLocaleLoads.delete(locale)
  })

  pendingLocaleLoads.set(locale, task)
  return task
}

const applyDocumentLocale = locale => {
  if (typeof document === 'undefined') return
  const option = localeOptions.find(item => item.code === locale) || localeOptions[0]
  document.documentElement.lang = option.code
  document.documentElement.dir = option.dir
  document.documentElement.dataset.locale = option.code
  document.documentElement.dataset.script = option.script
  document.title = `VLStream Cloud - ${translatePhrase('视频流管理系统', locale)}`
  document.body?.classList.toggle('is-rtl', option.dir === 'rtl')
}

export const setLocale = async value => {
  const locale = normalizeLocale(value)
  await ensureLocaleMessages(locale)
  currentLocale.value = locale
  if (typeof localStorage !== 'undefined') {
    localStorage.setItem(STORAGE_KEY, locale)
  }
  applyDocumentLocale(locale)
  if (typeof window !== 'undefined') {
    window.dispatchEvent(new CustomEvent('vlstream:locale-changed', { detail: { locale } }))
  }
  return locale
}

export const i18nReady = ensureLocaleMessages(initialLocale)

applyDocumentLocale(initialLocale)
watch(currentLocale, applyDocumentLocale, { flush: 'post' })

export { localeOptions, phraseCatalog }
