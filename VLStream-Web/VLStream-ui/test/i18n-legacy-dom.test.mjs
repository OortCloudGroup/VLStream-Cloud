import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import test from 'node:test'

const source = readFileSync(new URL('../src/i18n/legacyDom.js', import.meta.url), 'utf8')
const factory = new Function('deps', `
  const { currentLocale, translateUiMessage, document, window, Node, Element, NodeFilter, MutationObserver, requestAnimationFrame } = deps
  ${source
    .replace(/^import .*$/gm, '')
    .replace(/export const installLegacyDomI18n =/g, 'const installLegacyDomI18n =')
    .replace(/export const uninstallLegacyDomI18n =/g, 'const uninstallLegacyDomI18n =')}
  return { installLegacyDomI18n, uninstallLegacyDomI18n }
`)

const NodeTypes = { ELEMENT_NODE: 1, TEXT_NODE: 3, DOCUMENT_FRAGMENT_NODE: 11 }

class FakeElement {
  constructor(tag, attrs = {}, children = []) {
    this.tagName = tag
    this.nodeType = NodeTypes.ELEMENT_NODE
    this.attrs = { ...attrs }
    this.children = children
    for (const child of children) child.parentElement = this
  }
  closest() { return null }
  hasAttribute(name) { return Object.prototype.hasOwnProperty.call(this.attrs, name) }
  getAttribute(name) { return this.attrs[name] }
  setAttribute(name, value) { this.attrs[name] = value }
}

class FakeText {
  constructor(value, parentElement = null) {
    this.nodeType = NodeTypes.TEXT_NODE
    this.nodeValue = value
    this.parentElement = parentElement
  }
}

function createHarness() {
  const currentLocale = { value: 'zh-CN' }
  const translations = {
    'en-US': { '算法配置': 'Algorithm configuration', '已配置算法': 'Configured algorithms', '设备名称': 'Device name' },
    'ja-JP': { '算法配置': 'アルゴリズム設定', '已配置算法': '設定済みアルゴリズム', '设备名称': 'デバイス名' },
    'zh-TW': { '算法配置': '演算法設定', '已配置算法': '已設定演算法', '设备名称': '裝置名稱' },
    'fr-FR': { '算法配置': 'Configuration des algorithmes', '已配置算法': 'Algorithmes configurés', '设备名称': 'Nom de l’appareil' }
  }
  const translateUiMessage = text => {
    if (currentLocale.value === 'zh-CN') return text
    return translations[currentLocale.value]?.[text] || text
  }

  const listeners = new Map()
  const observers = []
  let scheduled = []

  const vueText = new FakeText('算法配置')
  const legacyText = new FakeText('已配置算法')
  const vueInput = new FakeElement('input', { placeholder: '设备名称' })
  const legacyInput = new FakeElement('input', { placeholder: '设备名称', 'aria-label': '算法配置' })
  const root = new FakeElement('body', {}, [
    new FakeElement('div', {}, [vueText]),
    new FakeElement('div', {}, [legacyText]),
    vueInput,
    legacyInput
  ])

  const walk = node => {
    const out = []
    for (const child of node.children || []) {
      out.push(child)
      if (child.nodeType === NodeTypes.ELEMENT_NODE) out.push(...walk(child))
    }
    return out
  }

  const document = {
    body: root,
    createTreeWalker(start) {
      const nodes = walk(start)
      let i = 0
      return { nextNode: () => nodes[i++] || null }
    }
  }
  const window = {
    addEventListener(type, fn) { listeners.set(type, fn) },
    removeEventListener(type) { listeners.delete(type) }
  }
  class FakeObserver {
    constructor(cb) { this.cb = cb; observers.push(this) }
    observe() {}
    disconnect() {}
  }

  const flush = () => {
    const batch = scheduled.splice(0)
    batch.forEach(fn => fn())
  }

  const mod = factory({
    currentLocale,
    translateUiMessage,
    document,
    window,
    Node: NodeTypes,
    Element: FakeElement,
    NodeFilter: { SHOW_ELEMENT: 1, SHOW_TEXT: 4 },
    MutationObserver: FakeObserver,
    requestAnimationFrame: fn => scheduled.push(fn)
  })
  mod.installLegacyDomI18n()
  flush()

  const switchLocale = locale => {
    currentLocale.value = locale
    listeners.get('vlstream:locale-changed')?.()
    flush()
  }

  const notifyText = node => observers[0].cb([{ type: 'characterData', target: node, addedNodes: [] }])
  const notifyAttr = el => observers[0].cb([{ type: 'attributes', target: el, addedNodes: [] }])

  return { vueText, legacyText, vueInput, legacyInput, switchLocale, notifyText, notifyAttr, uninstall: mod.uninstallLegacyDomI18n }
}

test('legacyDom never overwrites Vue-managed CJK text or attributes across locale switches', () => {
  const h = createHarness()

  // Simulate Vue updating its own text/attribute for ja-JP before MutationObserver fires.
  h.switchLocale('ja-JP')
  h.vueText.nodeValue = 'アルゴリズム設定'
  h.vueInput.setAttribute('placeholder', 'デバイス名')
  h.notifyText(h.vueText)
  h.notifyAttr(h.vueInput)
  assert.equal(h.legacyText.nodeValue, '設定済みアルゴリズム')
  assert.equal(h.legacyInput.getAttribute('placeholder'), 'デバイス名')
  assert.equal(h.legacyInput.getAttribute('aria-label'), 'アルゴリズム設定')

  // Switch to zh-TW: Vue writes Traditional Chinese, legacy switches to Traditional Chinese.
  h.switchLocale('zh-TW')
  h.vueText.nodeValue = '演算法設定'
  h.vueInput.setAttribute('placeholder', '裝置名稱')
  h.notifyText(h.vueText)
  h.notifyAttr(h.vueInput)
  assert.equal(h.legacyText.nodeValue, '已設定演算法')
  assert.equal(h.legacyInput.getAttribute('placeholder'), '裝置名稱')

  // Switch through en-US and fr-FR.
  h.switchLocale('en-US')
  h.vueText.nodeValue = 'Algorithm configuration'
  h.vueInput.setAttribute('placeholder', 'Device name')
  h.notifyText(h.vueText)
  h.notifyAttr(h.vueInput)
  assert.equal(h.legacyText.nodeValue, 'Configured algorithms')
  assert.equal(h.legacyInput.getAttribute('placeholder'), 'Device name')

  h.switchLocale('fr-FR')
  h.vueText.nodeValue = 'Configuration des algorithmes'
  h.vueInput.setAttribute('placeholder', 'Nom de l’appareil')
  h.notifyText(h.vueText)
  h.notifyAttr(h.vueInput)
  assert.equal(h.legacyText.nodeValue, 'Algorithmes configurés')

  // Switch back to zh-CN: Vue nodes stay Simplified Chinese, legacy restores Simplified Chinese.
  h.vueText.nodeValue = '算法配置'
  h.vueInput.setAttribute('placeholder', '设备名称')
  h.switchLocale('zh-CN')
  h.notifyText(h.vueText)
  h.notifyAttr(h.vueInput)
  assert.equal(h.vueText.nodeValue, '算法配置')
  assert.equal(h.vueInput.getAttribute('placeholder'), '设备名称')
  assert.equal(h.legacyText.nodeValue, '已配置算法')
  assert.equal(h.legacyInput.getAttribute('placeholder'), '设备名称')
  assert.equal(h.legacyInput.getAttribute('aria-label'), '算法配置')

  h.uninstall()
})

test('legacyDom handles Vue mounting directly in ja-JP or zh-TW without poisoning source cache', () => {
  const h = createHarness()

  // Jump straight to zh-TW and mount a brand new Vue-localized Traditional Chinese node.
  h.switchLocale('zh-TW')
  const newlyMountedVueNode = new FakeText('演算法設定', new FakeElement('span'))
  h.notifyText(newlyMountedVueNode)
  // Switching back to zh-CN must NOT restore '演算法設定' over Vue's '算法配置'.
  newlyMountedVueNode.nodeValue = '算法配置'
  h.switchLocale('zh-CN')
  assert.equal(newlyMountedVueNode.nodeValue, '算法配置')

  h.uninstall()
})
