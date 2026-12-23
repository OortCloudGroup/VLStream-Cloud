// 71-locale registry derived from VLS multi-language matrix v4.0.
// Existing 13 locale codes are preserved; ar-EG shares Arabic and pcm-NG falls back to English.
export const LANGUAGES = [
  // Core (25) -> group: 'common'
  { code: 'zh-CN', native: '简体中文', chinese: '简体中文', english: 'Simplified Chinese', dir: 'ltr', script: 'Han', tier: 'core', group: 'common', dictionary: null, catalogAlias: null },
  { code: 'zh-TW', native: '繁體中文', chinese: '繁体中文', english: 'Traditional Chinese', dir: 'ltr', script: 'Han', tier: 'core', group: 'common', dictionary: 'zh-TW', catalogAlias: null },
  { code: 'en-US', native: 'English', chinese: '英语', english: 'English', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: null, catalogAlias: null },
  { code: 'es-ES', native: 'Español', chinese: '西班牙语', english: 'Spanish', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'es-ES', catalogAlias: null },
  { code: 'pt-BR', native: 'Português', chinese: '葡萄牙语', english: 'Portuguese', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'pt-BR', catalogAlias: null },
  { code: 'fr-FR', native: 'Français', chinese: '法语', english: 'French', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'fr-FR', catalogAlias: null },
  { code: 'de-DE', native: 'Deutsch', chinese: '德语', english: 'German', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'de-DE', catalogAlias: null },
  { code: 'ja-JP', native: '日本語', chinese: '日语', english: 'Japanese', dir: 'ltr', script: 'Japanese', tier: 'core', group: 'common', dictionary: 'ja-JP', catalogAlias: null },
  { code: 'ko-KR', native: '한국어', chinese: '韩语', english: 'Korean', dir: 'ltr', script: 'Hangul', tier: 'core', group: 'common', dictionary: 'ko-KR', catalogAlias: null },
  { code: 'it-IT', native: 'Italiano', chinese: '意大利语', english: 'Italian', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'it-IT', catalogAlias: null },
  { code: 'ru-RU', native: 'Русский', chinese: '俄语', english: 'Russian', dir: 'ltr', script: 'Cyrillic', tier: 'core', group: 'common', dictionary: 'ru-RU', catalogAlias: null },
  { code: 'pl-PL', native: 'Polski', chinese: '波兰语', english: 'Polish', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'pl-PL', catalogAlias: null },
  { code: 'nl-NL', native: 'Nederlands', chinese: '荷兰语', english: 'Dutch', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'nl-NL', catalogAlias: null },
  { code: 'cs-CZ', native: 'Čeština', chinese: '捷克语', english: 'Czech', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'cs-CZ', catalogAlias: null },
  { code: 'tr-TR', native: 'Türkçe', chinese: '土耳其语', english: 'Turkish', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'tr-TR', catalogAlias: null },
  { code: 'th-TH', native: 'ไทย', chinese: '泰语', english: 'Thai', dir: 'ltr', script: 'Thai', tier: 'core', group: 'common', dictionary: 'th-TH', catalogAlias: null },
  { code: 'vi-VN', native: 'Tiếng Việt', chinese: '越南语', english: 'Vietnamese', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'vi-VN', catalogAlias: null },
  { code: 'id-ID', native: 'Bahasa Indonesia', chinese: '印尼语', english: 'Indonesian', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'id-ID', catalogAlias: null },
  { code: 'ms-MY', native: 'Bahasa Melayu', chinese: '马来语', english: 'Malay', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'ms-MY', catalogAlias: null },
  { code: 'hi-IN', native: 'हिन्दी', chinese: '印地语', english: 'Hindi', dir: 'ltr', script: 'Devanagari', tier: 'core', group: 'common', dictionary: 'hi-IN', catalogAlias: null },
  { code: 'ar', native: 'العربية', chinese: '阿拉伯语', english: 'Arabic', dir: 'rtl', script: 'Arabic', tier: 'core', group: 'common', dictionary: 'ar', catalogAlias: null },
  { code: 'he-IL', native: 'עברית', chinese: '希伯来语', english: 'Hebrew', dir: 'rtl', script: 'Hebrew', tier: 'core', group: 'common', dictionary: 'he-IL', catalogAlias: null },
  { code: 'ro-RO', native: 'Română', chinese: '罗马尼亚语', english: 'Romanian', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'ro-RO', catalogAlias: null },
  { code: 'hu-HU', native: 'Magyar', chinese: '匈牙利语', english: 'Hungarian', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'hu-HU', catalogAlias: null },
  { code: 'ca-ES', native: 'Català', chinese: '加泰罗尼亚语', english: 'Catalan', dir: 'ltr', script: 'Latin', tier: 'core', group: 'common', dictionary: 'ca-ES', catalogAlias: null },

  // Tier 1 (2) -> group: 'more'
  { code: 'bn-BD', native: 'বাংলা', chinese: '孟加拉语', english: 'Bengali', dir: 'ltr', script: 'Bengali', tier: 't1', group: 'more', dictionary: 'bn-BD', catalogAlias: null },
  { code: 'ur-PK', native: 'اردو', chinese: '乌尔都语', english: 'Urdu', dir: 'rtl', script: 'Arabic', tier: 't1', group: 'more', dictionary: 'ur-PK', catalogAlias: null },

  // Tier 2 (12) -> group: 'more'
  { code: 'mr-IN', native: 'मराठी', chinese: '马拉地语', english: 'Marathi', dir: 'ltr', script: 'Devanagari', tier: 't2', group: 'more', dictionary: 'mr-IN', catalogAlias: null },
  { code: 'te-IN', native: 'తెలుగు', chinese: '泰卢固语', english: 'Telugu', dir: 'ltr', script: 'Telugu', tier: 't2', group: 'more', dictionary: 'te-IN', catalogAlias: null },
  { code: 'ta-IN', native: 'தமிழ்', chinese: '泰米尔语', english: 'Tamil', dir: 'ltr', script: 'Tamil', tier: 't2', group: 'more', dictionary: 'ta-IN', catalogAlias: null },
  { code: 'gu-IN', native: 'ગુજરાતી', chinese: '古吉拉特语', english: 'Gujarati', dir: 'ltr', script: 'Gujarati', tier: 't2', group: 'more', dictionary: 'gu-IN', catalogAlias: null },
  { code: 'pa-IN', native: 'ਪੰਜਾਬੀ', chinese: '西旁遮普语', english: 'Punjabi', dir: 'ltr', script: 'Gurmukhi', tier: 't2', group: 'more', dictionary: 'pa-IN', catalogAlias: null },
  { code: 'fa-IR', native: 'فارسی', chinese: '波斯语', english: 'Persian', dir: 'rtl', script: 'Arabic', tier: 't2', group: 'more', dictionary: 'fa-IR', catalogAlias: null },
  { code: 'ar-EG', native: 'العامية المصرية', chinese: '埃及阿拉伯语', english: 'Egyptian Arabic', dir: 'rtl', script: 'Arabic', tier: 't2', group: 'more', dictionary: 'ar', catalogAlias: 'ar' },
  { code: 'am-ET', native: 'አማርኛ', chinese: '阿姆哈拉语', english: 'Amharic', dir: 'ltr', script: 'Ethiopic', tier: 't2', group: 'more', dictionary: 'am-ET', catalogAlias: null },
  { code: 'ha-NG', native: 'Hausa', chinese: '豪萨语', english: 'Hausa', dir: 'ltr', script: 'Latin', tier: 't2', group: 'more', dictionary: 'ha-NG', catalogAlias: null },
  { code: 'my-MM', native: 'မြန်မာ', chinese: '缅甸语', english: 'Burmese', dir: 'ltr', script: 'Burmese', tier: 't2', group: 'more', dictionary: 'my-MM', catalogAlias: null },
  { code: 'ne-NP', native: 'नेपाली', chinese: '尼泊尔语', english: 'Nepali', dir: 'ltr', script: 'Devanagari', tier: 't2', group: 'more', dictionary: 'ne-NP', catalogAlias: null },
  { code: 'si-LK', native: 'සිංහල', chinese: '僧伽罗语', english: 'Sinhala', dir: 'ltr', script: 'Sinhala', tier: 't2', group: 'more', dictionary: 'si-LK', catalogAlias: null },

  // Tier 3 (7) -> group: 'more'
  { code: 'az-AZ', native: 'Azərbaycan', chinese: '阿塞拜疆语', english: 'Azerbaijani', dir: 'ltr', script: 'Latin', tier: 't3', group: 'more', dictionary: 'az-AZ', catalogAlias: null },
  { code: 'uz-UZ', native: 'Oʻzbek', chinese: '乌兹别克语', english: 'Uzbek', dir: 'ltr', script: 'Latin', tier: 't3', group: 'more', dictionary: 'uz-UZ', catalogAlias: null },
  { code: 'kk-KZ', native: 'Қазақ тілі', chinese: '哈萨克语', english: 'Kazakh', dir: 'ltr', script: 'Cyrillic', tier: 't3', group: 'more', dictionary: 'kk-KZ', catalogAlias: null },
  { code: 'hy-AM', native: 'Հայերեն', chinese: '亚美尼亚语', english: 'Armenian', dir: 'ltr', script: 'Armenian', tier: 't3', group: 'more', dictionary: 'hy-AM', catalogAlias: null },
  { code: 'ka-GE', native: 'ქართული', chinese: '格鲁吉亚语', english: 'Georgian', dir: 'ltr', script: 'Georgian', tier: 't3', group: 'more', dictionary: 'ka-GE', catalogAlias: null },
  { code: 'uk-UA', native: 'Українська', chinese: '乌克兰语', english: 'Ukrainian', dir: 'ltr', script: 'Cyrillic', tier: 't3', group: 'more', dictionary: 'uk-UA', catalogAlias: null },
  { code: 'el-GR', native: 'Ελληνικά', chinese: '希腊语', english: 'Greek', dir: 'ltr', script: 'Greek', tier: 't3', group: 'more', dictionary: 'el-GR', catalogAlias: null },

  // Tier 4 (17) -> group: 'more'
  { code: 'eu-ES', native: 'Euskara', chinese: '巴斯克语', english: 'Basque', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'eu-ES', catalogAlias: null },
  { code: 'gl-ES', native: 'Galego', chinese: '加利西亚语', english: 'Galician', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'gl-ES', catalogAlias: null },
  { code: 'sr-RS', native: 'Српски', chinese: '塞尔维亚语', english: 'Serbian', dir: 'ltr', script: 'Cyrillic', tier: 't4', group: 'more', dictionary: 'sr-RS', catalogAlias: null },
  { code: 'bg-BG', native: 'Български', chinese: '保加利亚语', english: 'Bulgarian', dir: 'ltr', script: 'Cyrillic', tier: 't4', group: 'more', dictionary: 'bg-BG', catalogAlias: null },
  { code: 'da-DK', native: 'Dansk', chinese: '丹麦语', english: 'Danish', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'da-DK', catalogAlias: null },
  { code: 'fi-FI', native: 'Suomi', chinese: '芬兰语', english: 'Finnish', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'fi-FI', catalogAlias: null },
  { code: 'nb-NO', native: 'Norsk bokmål', chinese: '挪威语', english: 'Norwegian', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'nb-NO', catalogAlias: null },
  { code: 'sk-SK', native: 'Slovenčina', chinese: '斯洛伐克语', english: 'Slovak', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'sk-SK', catalogAlias: null },
  { code: 'lt-LT', native: 'Lietuvių', chinese: '立陶宛语', english: 'Lithuanian', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'lt-LT', catalogAlias: null },
  { code: 'sl-SI', native: 'Slovenščina', chinese: '斯洛文尼亚语', english: 'Slovenian', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'sl-SI', catalogAlias: null },
  { code: 'lv-LV', native: 'Latviešu', chinese: '拉脱维亚语', english: 'Latvian', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'lv-LV', catalogAlias: null },
  { code: 'et-EE', native: 'Eesti', chinese: '爱沙尼亚语', english: 'Estonian', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'et-EE', catalogAlias: null },
  { code: 'is-IS', native: 'Íslenska', chinese: '冰岛语', english: 'Icelandic', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'is-IS', catalogAlias: null },
  { code: 'cy-GB', native: 'Cymraeg', chinese: '威尔士语', english: 'Welsh', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'cy-GB', catalogAlias: null },
  { code: 'ga-IE', native: 'Gaeilge', chinese: '爱尔兰语', english: 'Irish', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'ga-IE', catalogAlias: null },
  { code: 'sw-KE', native: 'Kiswahili', chinese: '斯瓦希里语', english: 'Swahili', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'sw-KE', catalogAlias: null },
  { code: 'zu-ZA', native: 'isiZulu', chinese: '祖鲁语', english: 'Zulu', dir: 'ltr', script: 'Latin', tier: 't4', group: 'more', dictionary: 'zu-ZA', catalogAlias: null },

  // Tier 5 (8) -> group: 'more'
  { code: 'pcm-NG', native: 'Naijá', chinese: '尼日利亚皮钦英语', english: 'Nigerian Pidgin', dir: 'ltr', script: 'Latin', tier: 't5', group: 'more', dictionary: null, catalogAlias: 'en-US' },
  { code: 'ff-CM', native: 'Pulaar', chinese: '富拉语', english: 'Fulah', dir: 'ltr', script: 'Latin', tier: 't5', group: 'more', dictionary: 'ff-CM', catalogAlias: null },
  { code: 'yo-NG', native: 'Èdè Yorùbá', chinese: '约鲁巴语', english: 'Yoruba', dir: 'ltr', script: 'Latin', tier: 't5', group: 'more', dictionary: 'yo-NG', catalogAlias: null },
  { code: 'ig-NG', native: 'Asụsụ Igbo', chinese: '伊博语', english: 'Igbo', dir: 'ltr', script: 'Latin', tier: 't5', group: 'more', dictionary: 'ig-NG', catalogAlias: null },
  { code: 'ln-CD', native: 'Lingála', chinese: '林加拉语', english: 'Lingala', dir: 'ltr', script: 'Latin', tier: 't5', group: 'more', dictionary: 'ln-CD', catalogAlias: null },
  { code: 'sn-ZW', native: 'chiShona', chinese: '绍纳语', english: 'Shona', dir: 'ltr', script: 'Latin', tier: 't5', group: 'more', dictionary: 'sn-ZW', catalogAlias: null },
  { code: 'km-KH', native: 'ភាសាខ្មែរ', chinese: '高棉语', english: 'Khmer', dir: 'ltr', script: 'Khmer', tier: 't5', group: 'more', dictionary: 'km-KH', catalogAlias: null },
  { code: 'lo-LA', native: 'ພາສາລາວ', chinese: '老挝语', english: 'Lao', dir: 'ltr', script: 'Lao', tier: 't5', group: 'more', dictionary: 'lo-LA', catalogAlias: null }
]

export const RTL_CODES = new Set(
  LANGUAGES.filter(item => item.dir === 'rtl').map(item => item.code)
)

// Explicit dynamic imports let Vite split each Element Plus locale into its own chunk.
// 50 locales come from Element Plus; 18 use custom modules in ./elementLocales/*.js.
// zh-CN and en-US are statically imported in src/i18n/index.js; pcm-NG shares en-US.
export const ELEMENT_LOCALE_LOADERS = {
  'zh-TW': () => import('element-plus/es/locale/lang/zh-tw'),
  'es-ES': () => import('element-plus/es/locale/lang/es'),
  'pt-BR': () => import('element-plus/es/locale/lang/pt-br'),
  'fr-FR': () => import('element-plus/es/locale/lang/fr'),
  'de-DE': () => import('element-plus/es/locale/lang/de'),
  'ja-JP': () => import('element-plus/es/locale/lang/ja'),
  'ko-KR': () => import('element-plus/es/locale/lang/ko'),
  'it-IT': () => import('element-plus/es/locale/lang/it'),
  'ru-RU': () => import('element-plus/es/locale/lang/ru'),
  'pl-PL': () => import('element-plus/es/locale/lang/pl'),
  'nl-NL': () => import('element-plus/es/locale/lang/nl'),
  'cs-CZ': () => import('element-plus/es/locale/lang/cs'),
  'tr-TR': () => import('element-plus/es/locale/lang/tr'),
  'th-TH': () => import('element-plus/es/locale/lang/th'),
  'vi-VN': () => import('element-plus/es/locale/lang/vi'),
  'id-ID': () => import('element-plus/es/locale/lang/id'),
  'ms-MY': () => import('element-plus/es/locale/lang/ms'),
  'hi-IN': () => import('element-plus/es/locale/lang/hi'),
  ar: () => import('element-plus/es/locale/lang/ar'),
  'he-IL': () => import('element-plus/es/locale/lang/he'),
  'ro-RO': () => import('element-plus/es/locale/lang/ro'),
  'hu-HU': () => import('element-plus/es/locale/lang/hu'),
  'ca-ES': () => import('element-plus/es/locale/lang/ca'),
  'bn-BD': () => import('element-plus/es/locale/lang/bn'),
  'ur-PK': () => import('./elementLocales/ur-PK.js'),
  'mr-IN': () => import('./elementLocales/mr-IN.js'),
  'te-IN': () => import('element-plus/es/locale/lang/te'),
  'ta-IN': () => import('element-plus/es/locale/lang/ta'),
  'gu-IN': () => import('./elementLocales/gu-IN.js'),
  'pa-IN': () => import('element-plus/es/locale/lang/pa'),
  'fa-IR': () => import('element-plus/es/locale/lang/fa'),
  'ar-EG': () => import('element-plus/es/locale/lang/ar-eg'),
  'am-ET': () => import('./elementLocales/am-ET.js'),
  'ha-NG': () => import('./elementLocales/ha-NG.js'),
  'my-MM': () => import('element-plus/es/locale/lang/my'),
  'ne-NP': () => import('./elementLocales/ne-NP.js'),
  'si-LK': () => import('./elementLocales/si-LK.js'),
  'az-AZ': () => import('element-plus/es/locale/lang/az'),
  'uz-UZ': () => import('element-plus/es/locale/lang/uz-uz'),
  'kk-KZ': () => import('element-plus/es/locale/lang/kk'),
  'hy-AM': () => import('element-plus/es/locale/lang/hy-am'),
  'ka-GE': () => import('./elementLocales/ka-GE.js'),
  'uk-UA': () => import('element-plus/es/locale/lang/uk'),
  'el-GR': () => import('element-plus/es/locale/lang/el'),
  'eu-ES': () => import('element-plus/es/locale/lang/eu'),
  'gl-ES': () => import('./elementLocales/gl-ES.js'),
  'sr-RS': () => import('element-plus/es/locale/lang/sr'),
  'bg-BG': () => import('element-plus/es/locale/lang/bg'),
  'da-DK': () => import('element-plus/es/locale/lang/da'),
  'fi-FI': () => import('element-plus/es/locale/lang/fi'),
  'nb-NO': () => import('element-plus/es/locale/lang/nb-no'),
  'sk-SK': () => import('element-plus/es/locale/lang/sk'),
  'lt-LT': () => import('element-plus/es/locale/lang/lt'),
  'sl-SI': () => import('element-plus/es/locale/lang/sl'),
  'lv-LV': () => import('element-plus/es/locale/lang/lv'),
  'et-EE': () => import('element-plus/es/locale/lang/et'),
  'is-IS': () => import('./elementLocales/is-IS.js'),
  'cy-GB': () => import('./elementLocales/cy-GB.js'),
  'ga-IE': () => import('./elementLocales/ga-IE.js'),
  'sw-KE': () => import('element-plus/es/locale/lang/sw'),
  'zu-ZA': () => import('./elementLocales/zu-ZA.js'),
  'ff-CM': () => import('./elementLocales/ff-CM.js'),
  'yo-NG': () => import('./elementLocales/yo-NG.js'),
  'ig-NG': () => import('./elementLocales/ig-NG.js'),
  'ln-CD': () => import('./elementLocales/ln-CD.js'),
  'sn-ZW': () => import('./elementLocales/sn-ZW.js'),
  'km-KH': () => import('element-plus/es/locale/lang/km'),
  'lo-LA': () => import('element-plus/es/locale/lang/lo')
}

const generatedAliases = {}
for (const item of LANGUAGES) {
  const lower = item.code.toLowerCase()
  const underscore = lower.replace(/-/g, '_')
  const prefix = lower.split('-')[0]
  generatedAliases[lower] = item.code
  generatedAliases[underscore] = item.code
  if (!(prefix in generatedAliases)) {
    generatedAliases[prefix] = item.code
  }
}

export const LOCALE_ALIASES = {
  ...generatedAliases,
  zh: 'zh-CN',
  'zh-hans': 'zh-CN',
  'zh-sg': 'zh-CN',
  'zh-hk': 'zh-TW',
  'zh-mo': 'zh-TW',
  'zh-hant': 'zh-TW',
  es: 'es-ES',
  'es-mx': 'es-ES',
  'es-us': 'es-ES',
  'es-419': 'es-ES',
  pt: 'pt-BR',
  'pt-pt': 'pt-BR',
  en: 'en-US',
  'en-gb': 'en-US',
  'en-au': 'en-US',
  'ar-sa': 'ar',
  'ar-ae': 'ar',
  ar: 'ar',
  no: 'nb-NO',
  nn: 'nb-NO',
  'sr-latn': 'sr-RS',
  iw: 'he-IL',
  in: 'id-ID',
  pcm: 'pcm-NG',
  'sn-zn': 'sn-ZW'
}

export const DEFAULT_LOCALE = 'zh-CN'

export const matchLocale = value => {
  const raw = String(value || '').trim().toLowerCase()
  if (!raw) return undefined
  const normalized = raw.replace(/_/g, '-')
  if (LOCALE_ALIASES[raw]) return LOCALE_ALIASES[raw]
  if (LOCALE_ALIASES[normalized]) return LOCALE_ALIASES[normalized]
  const parts = normalized.split('-')
  for (let len = parts.length - 1; len >= 1; len--) {
    const prefix = parts.slice(0, len).join('-')
    if (LOCALE_ALIASES[prefix]) return LOCALE_ALIASES[prefix]
  }
  return undefined
}

export const normalizeLocale = value => matchLocale(value) || DEFAULT_LOCALE
