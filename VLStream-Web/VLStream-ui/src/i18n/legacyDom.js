import { currentLocale, translateUiMessage } from './index'

const translatedAttributes = ['placeholder', 'title', 'aria-label', 'alt']
const originalText = new WeakMap()
const appliedText = new WeakMap()
const originalAttributes = new WeakMap()
let observer
let scheduled = false

const translateTextNode = node => {
  if (node.parentElement?.closest('[data-i18n-ignore], script, style, textarea, pre, code')) return
  const ownsNode = originalText.has(node) && appliedText.has(node) && appliedText.get(node) === node.nodeValue
  if (!ownsNode) {
    // Vue has already localized this node (or it is the first visit). Do not
    // cache untranslatable CJK output (e.g. ja-JP / zh-TW) as source text, or
    // a later locale switch would overwrite Vue's update with stale text.
    originalText.delete(node)
    appliedText.delete(node)
    if (!/[\u3400-\u9fff]/.test(node.nodeValue)) return
    const trimmed = node.nodeValue.trim().replace(/\s+/g, ' ')
    if (!trimmed) return
    if (currentLocale.value === 'zh-CN') {
      originalText.set(node, node.nodeValue)
      appliedText.set(node, node.nodeValue)
      return
    }
    const translated = translateUiMessage(trimmed)
    if (translated === trimmed) return
    originalText.set(node, node.nodeValue)
    const start = node.nodeValue.match(/^\s*/)?.[0] || ''
    const end = node.nodeValue.match(/\s*$/)?.[0] || ''
    const nextValue = `${start}${translated}${end}`
    appliedText.set(node, nextValue)
    if (node.nodeValue !== nextValue) node.nodeValue = nextValue
    return
  }
  const source = originalText.get(node)
  const trimmed = source.trim().replace(/\s+/g, ' ')
  if (!trimmed) return
  const translated = translateUiMessage(trimmed)
  if (translated === trimmed && currentLocale.value !== 'zh-CN') return
  const start = source.match(/^\s*/)?.[0] || ''
  const end = source.match(/\s*$/)?.[0] || ''
  const nextValue = `${start}${translated}${end}`
  appliedText.set(node, nextValue)
  if (node.nodeValue !== nextValue) node.nodeValue = nextValue
}

const translateElement = element => {
  if (!(element instanceof Element) || element.closest('[data-i18n-ignore]')) return
  if (element.hasAttribute('data-i18n-ignore-attributes')) return
  let attributes = originalAttributes.get(element)
  if (!attributes) {
    attributes = {}
    originalAttributes.set(element, attributes)
  }
  translatedAttributes.forEach(name => {
    if (!element.hasAttribute(name)) return
    const value = element.getAttribute(name)
    const ownsAttribute = name in attributes && attributes[name].applied === value
    if (!ownsAttribute) {
      delete attributes[name]
      if (!/[\u3400-\u9fff]/.test(value)) return
      if (currentLocale.value === 'zh-CN') {
        attributes[name] = { source: value, applied: value }
        return
      }
      const translated = translateUiMessage(value)
      if (translated === value) return
      attributes[name] = { source: value, applied: translated }
      element.setAttribute(name, translated)
      return
    }
    const translated = translateUiMessage(attributes[name].source)
    attributes[name].applied = translated
    if (value !== translated) element.setAttribute(name, translated)
  })
}

const translateTree = root => {
  if (!root) return
  if (root.nodeType === Node.TEXT_NODE) {
    translateTextNode(root)
    return
  }
  if (root.nodeType !== Node.ELEMENT_NODE && root.nodeType !== Node.DOCUMENT_FRAGMENT_NODE) return
  if (root.nodeType === Node.ELEMENT_NODE) {
    if (root.closest('[data-i18n-ignore], script, style, textarea, pre, code')) return
    translateElement(root)
  }
  const walker = document.createTreeWalker(root, NodeFilter.SHOW_ELEMENT | NodeFilter.SHOW_TEXT)
  let node = walker.nextNode()
  while (node) {
    if (node.nodeType === Node.TEXT_NODE) translateTextNode(node)
    else translateElement(node)
    node = walker.nextNode()
  }
}

const scheduleTranslation = () => {
  if (scheduled) return
  scheduled = true
  requestAnimationFrame(() => {
    scheduled = false
    translateTree(document.body)
  })
}

export const installLegacyDomI18n = () => {
  scheduleTranslation()
  observer = new MutationObserver(records => {
    records.forEach(record => {
      if (record.type === 'characterData') translateTextNode(record.target)
      if (record.type === 'attributes') translateElement(record.target)
      record.addedNodes.forEach(translateTree)
    })
  })
  const root = document.body
  if (root) observer.observe(root, { childList: true, subtree: true, characterData: true,
    attributes: true, attributeFilter: translatedAttributes })
  window.addEventListener('vlstream:locale-changed', scheduleTranslation)
}

export const uninstallLegacyDomI18n = () => {
  observer?.disconnect()
  observer = undefined
  window.removeEventListener('vlstream:locale-changed', scheduleTranslation)
}
