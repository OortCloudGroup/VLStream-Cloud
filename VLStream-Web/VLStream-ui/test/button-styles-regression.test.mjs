import test from 'node:test'
import assert from 'node:assert/strict'
import fs from 'node:fs'
import path from 'node:path'

const srcDir = path.resolve(new URL('../src', import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, '$1'))

function walk(dir, out = []) {
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (entry.name === 'locales' || entry.name === 'node_modules') continue
    const full = path.join(dir, entry.name)
    if (entry.isDirectory()) walk(full, out)
    else if (/\.(vue|scss|css)$/.test(entry.name)) out.push(full)
  }
  return out
}

function stripComments(css) {
  return css
    .replace(/\/\*[\s\S]*?\*\//g, '')
    .replace(/(^|[^:])\/\/[^\n]*/g, '$1')
}

test('global button styles never paint solid fills onto link/text/plain/disabled buttons or hijack dialog bodies', () => {
  const common = stripComments(fs.readFileSync(path.join(srcDir, 'assets/style/common.scss'), 'utf8'))
  const polish = stripComments(fs.readFileSync(path.join(srcDir, 'assets/style/polish.scss'), 'utf8'))

  // Regression guard for blue-text-on-blue-background dialog footer link buttons (e.g. 清空选择).
  assert.doesNotMatch(common, /\.el-dialog__footer\s*>\s*div[\s\S]*?\.el-button\.el-button--primary\s*\{\s*background\s*:/,
    'common.scss must not force solid background on .el-button--primary inside dialog footers')
  assert.doesNotMatch(common, /\.el-dialog\s*>\s*\.el-dialog__body\s*>\s*div/,
    'common.scss must not apply blanket button sizing/background rules to dialog body divs')
  assert.doesNotMatch(polish, /\.el-dialog\s*>\s*\.el-dialog__body\s*>\s*div/,
    'polish.scss must not force fixed button dimensions onto dialog body divs')

  // Guard against blanket !important hover backgrounds that turn danger/success/link buttons blue.
  assert.doesNotMatch(common, /\.el-button\s*,\s*\.appBtn\s*\{[\s\S]*?background-color\s*:[^}]*!important/,
    'common.scss must not override hover backgrounds on all .el-button instances')

  // Verify polish.scss explicitly keeps link buttons transparent and excludes link/text/circle/small from footer sizing.
  assert.match(polish, /\.el-button\.is-link\s*\{[\s\S]*?background-color:\s*transparent/)
  assert.match(polish, /\.el-dialog__footer\s*>\s*div\s*>\s*\.el-button:not\(\.is-link\):not\(\.is-text\):not\(\.el-button--text\):not\(\.is-circle\):not\(\.el-button--small\)/)
})

test('no view or component paints solid backgrounds onto unguarded :deep(.el-button--primary) selectors', () => {
  const offenders = []
  const ruleRe = /([^{};]*:deep\([^)]*\.el-button--primary[^)]*\)[^{};]*)\{([^}]*)\}/g

  for (const file of walk(srcDir)) {
    if (!file.endsWith('.vue')) continue
    const content = fs.readFileSync(file, 'utf8')
    const styles = [...content.matchAll(/<style\b[^>]*>([\s\S]*?)<\/style>/gi)]
    for (const [, rawCss] of styles) {
      const css = stripComments(rawCss)
      for (const m of css.matchAll(ruleRe)) {
        const selector = m[1].trim().replace(/\s+/g, ' ')
        const body = m[2]
        if (!/\bbackground(?:-color)?\s*:/i.test(body)) continue
        if (/background(?:-color)?\s*:\s*transparent/i.test(body)) continue
        // Explicit .is-link / .is-text rules must never apply solid primary fills
        if (/\.el-button--primary\.(?:is-link|is-text)\b/.test(selector)) {
          if (/background(?:-color)?\s*:\s*(?:var\(--el-color-primary\)|#1A53FF|#4086F5)\b/i.test(body)) {
            offenders.push(`${path.relative(srcDir, file).replace(/\\/g, '/')} -> ${selector} (solid primary bg on link/text button)`)
          }
          continue
        }
        const guards = ['.is-link', '.is-text', '.is-plain', '.is-disabled']
        const missing = guards.filter(g => !selector.includes(g))
        if (missing.length) {
          offenders.push(`${path.relative(srcDir, file).replace(/\\/g, '/')} -> ${selector} (missing ${missing.join(', ')})`)
        }
      }
    }
  }

  assert.deepEqual(offenders, [], `Found unguarded :deep(.el-button--primary) background overrides:\n${offenders.join('\n')}`)
})

test('no el-button uses deprecated Element UI 2 size="mini"', () => {
  const offenders = []
  for (const file of walk(srcDir)) {
    if (!file.endsWith('.vue')) continue
    const content = fs.readFileSync(file, 'utf8')
    const tpl = content.match(/<template\b[^>]*>([\s\S]*)<\/template>/i)?.[1] || ''
    for (const m of tpl.matchAll(/<el-button\b[^>]*\bsize=["']mini["'][^>]*>/gi)) {
      offenders.push(`${path.relative(srcDir, file).replace(/\\/g, '/')} -> ${m[0].replace(/\s+/g, ' ').slice(0, 100)}`)
    }
  }
  assert.deepEqual(offenders, [], `Found deprecated size="mini" on <el-button>:\n${offenders.join('\n')}`)
})
