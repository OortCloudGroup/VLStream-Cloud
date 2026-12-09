import test from 'node:test'
import assert from 'node:assert/strict'
import { readFileSync } from 'node:fs'
import {
  createTickRateMonitor,
  isLowEndHardware,
  resolveInitialLowPerformance,
} from '../src/utils/lowPerformanceMode.mjs'

test('isLowEndHardware identifies low-core or low-memory Win11 devices', () => {
  assert.equal(isLowEndHardware({ hardwareConcurrency: 2 }), true)
  assert.equal(isLowEndHardware({ hardwareConcurrency: 8, deviceMemory: 4 }), true)
  assert.equal(isLowEndHardware({ hardwareConcurrency: 8, deviceMemory: 8 }), false)
  assert.equal(isLowEndHardware({}), false)
})

test('resolveInitialLowPerformance respects manual overrides before sticky and hardware', () => {
  assert.equal(
    resolveInitialLowPerformance({
      override: '0',
      sticky: '1',
      nav: { hardwareConcurrency: 2, deviceMemory: 2 },
    }),
    false,
  )
  assert.equal(
    resolveInitialLowPerformance({
      override: '1',
      sticky: null,
      nav: { hardwareConcurrency: 16, deviceMemory: 32 },
    }),
    true,
  )
  assert.equal(
    resolveInitialLowPerformance({
      override: null,
      sticky: '1',
      nav: { hardwareConcurrency: 16, deviceMemory: 32 },
    }),
    true,
  )
})

test('createTickRateMonitor triggers only after three consecutive slow windows', () => {
  const stepTimestamps = (monitor, startMs, ratePerSec, durationMs) => {
    const interval = 1000 / ratePerSec
    for (let t = startMs; t <= startMs + durationMs + 0.001; t += interval) {
      monitor.frame(t)
    }
    return startMs + durationMs + interval
  }

  let fastHits = 0
  const fastMonitor = createTickRateMonitor({ onSlow: () => { fastHits++ } })
  stepTimestamps(fastMonitor, 100, 20, 5000)
  assert.equal(fastHits, 0)

  let slowHits = 0
  const slowMonitor = createTickRateMonitor({ onSlow: () => { slowHits++ } })
  stepTimestamps(slowMonitor, 100, 5, 3500)
  assert.equal(slowHits, 1)

  let interruptedHits = 0
  const interruptedMonitor = createTickRateMonitor({ onSlow: () => { interruptedHits++ } })
  let next = stepTimestamps(interruptedMonitor, 100, 5, 2000)
  next = stepTimestamps(interruptedMonitor, next, 20, 1000)
  stepTimestamps(interruptedMonitor, next, 5, 2000)
  assert.equal(interruptedHits, 0)

  let resetHits = 0
  const resetMonitor = createTickRateMonitor({ onSlow: () => { resetHits++ } })
  next = stepTimestamps(resetMonitor, 100, 5, 2100)
  resetMonitor.reset()
  next = stepTimestamps(resetMonitor, next + 500, 5, 2100)
  assert.equal(resetHits, 0)
  stepTimestamps(resetMonitor, next, 5, 1200)
  assert.equal(resetHits, 1)

  let singleStallHits = 0
  const singleStallMonitor = createTickRateMonitor({ onSlow: () => { singleStallHits++ } })
  singleStallMonitor.frame(100)
  singleStallMonitor.frame(1100)
  stepTimestamps(singleStallMonitor, 1150, 20, 4000)
  assert.equal(singleStallHits, 0)
})

test('loading CSS, heartbeat probe and marquee callers wire low-performance safeguards', () => {
  const css = readFileSync(new URL('../src/views/VideoAggregation/video-square-loading.css', import.meta.url), 'utf8')
  assert.match(css, /vls-loading-spin/)
  assert.match(css, /backdrop-filter:\s*none/)
  assert.match(css, /\.path\b[\s\S]*?display:\s*none/)
  assert.doesNotMatch(css, /prefers-reduced-motion/)

  const polish = readFileSync(new URL('../src/assets/style/polish.scss', import.meta.url), 'utf8')
  assert.match(polish, /animation-iteration-count:\s*1\s*!important/)
  assert.match(polish, /html:not\(\.vls-low-performance\)\s+\.el-loading-spinner\s+\.circular/)
  assert.match(polish, /html:not\(\.vls-low-performance\)\s+\.camera-rtc-spinner/)
  assert.match(polish, /html:not\(\.vls-low-performance\)\s+\.el-icon\.is-loading/)
  assert.match(polish, /html\.vls-low-performance[\s\S]*?\.camera-rtc-spinner[\s\S]*?display:\s*none/)

  const thumb = readFileSync(new URL('../src/views/VideoAggregation/components/VideoSquareThumbnailStrip.vue', import.meta.url), 'utf8')
  assert.match(thumb, /\.thumbnail-live-player\s+:deep\(\.camera-rtc-spinner\)\s*\{\s*width:\s*28px;\s*height:\s*28px;/)

  const composable = readFileSync(new URL('../src/composables/useLowPerformanceMode.mjs', import.meta.url), 'utf8')
  assert.match(composable, /setTimeout\(tick/)
  assert.doesNotMatch(composable, /requestAnimationFrame/)

  const marquee = readFileSync(new URL('../src/composables/useVideoMarquee.mjs', import.meta.url), 'utf8')
  assert.match(marquee, /toValue\(still\)/)

  for (const rel of [
    '../src/views/VideoAggregation/components/VideoSquareThumbnailStrip.vue',
    '../src/components/VideoLayoutDialog.vue',
  ]) {
    const src = readFileSync(new URL(rel, import.meta.url), 'utf8')
    assert.match(src, /still:\s*lowPerformanceMode/)
  }
})
