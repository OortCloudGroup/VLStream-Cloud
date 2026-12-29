/*
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 */

import { nextTick, readonly, reactive } from 'vue'

export const LOGIN_SCAN_LIFT_MS = 260
export const LOGIN_SCAN_COVER_MS = 340
export const LOGIN_SCAN_REVEAL_MS = 440
export const LOGIN_SCAN_EXIT_MS = 200
export const LOGIN_SCAN_MIN_SCAN_MS = 60

const state = reactive({
  active: false,
  phase: 'idle', // 'idle' | 'lift' | 'cover' | 'scanning' | 'reveal' | 'exit'
  originRect: null,
  runId: 0
})

export const loginScanTransitionState = readonly(state)

const resetState = () => {
  state.active = false
  state.phase = 'idle'
  state.originRect = null
}

const wait = (ms) => new Promise((resolve) => {
  setTimeout(resolve, ms)
})

const waitForPaintedFrames = (win = typeof window !== 'undefined' ? window : null) => new Promise((resolve) => {
  if (win && typeof win.requestAnimationFrame === 'function') {
    win.requestAnimationFrame(() => {
      win.requestAnimationFrame(() => resolve())
    })
  } else {
    setTimeout(resolve, 16)
  }
})

/**
 * Best-effort prefetch of lazy route chunks for the destination path so the
 * Workspace mounts rapidly behind the optical scan veil.
 */
export function prefetchRouteTarget(router, targetPath) {
  if (!router || typeof router.resolve !== 'function' || !targetPath) {
    return Promise.resolve()
  }
  try {
    const resolved = router.resolve(targetPath)
    const loaders = []
    for (const record of resolved?.matched || []) {
      const comp = record?.components?.default
      if (typeof comp === 'function') {
        loaders.push(Promise.resolve().then(() => comp()).catch(() => {}))
      }
    }
    return Promise.all(loaders)
  } catch {
    return Promise.resolve()
  }
}

/**
 * Runs the physically-grounded ceiling PTZ camera fan-beam scan transition:
 * 1. `lift`     — emerald camera detaches seamlessly from Login and glides to top-center mount
 * 2. `cover`    — PTZ camera pans left -> right shooting an emerald fan beam from its lens across Login
 * 3. `scanning` — Workspace navigates, mounts, and paints invisibly behind the live scanned veil
 * 4. `reveal`   — PTZ camera pans right -> left sweeping its fan beam back to unveil the live Workspace
 * 5. `exit`     — camera gently tucks upward out of view
 */
export async function runLoginScanTransition({
  navigate,
  originRect = null,
  reducedMotion = false,
  win = typeof window !== 'undefined' ? window : null,
  flushDom = nextTick,
  timings = {}
} = {}) {
  if (typeof navigate !== 'function') {
    return { mode: 'noop' }
  }

  const runId = state.runId + 1
  state.runId = runId

  if (reducedMotion) {
    resetState()
    await navigate()
    return { mode: 'reduced' }
  }

  const liftMs = timings.liftMs ?? LOGIN_SCAN_LIFT_MS
  const coverMs = timings.coverMs ?? LOGIN_SCAN_COVER_MS
  const revealMs = timings.revealMs ?? LOGIN_SCAN_REVEAL_MS
  const exitMs = timings.exitMs ?? LOGIN_SCAN_EXIT_MS
  const minScanMs = timings.minScanMs ?? LOGIN_SCAN_MIN_SCAN_MS

  // Phase 1: Seamless handoff & glide from Login camera position to top-center ceiling vantage
  state.originRect = originRect ? { ...originRect } : null
  state.active = true
  state.phase = 'lift'
  if (typeof flushDom === 'function') {
    await flushDom()
  }
  await wait(liftMs)

  if (state.runId !== runId) {
    return { mode: 'cancelled' }
  }

  // Phase 2: Camera pans left -> right, projecting emerald volumetric scan fan straight from lens
  state.phase = 'cover'
  if (typeof flushDom === 'function') {
    await flushDom()
  }
  await wait(coverMs)

  if (state.runId !== runId) {
    return { mode: 'cancelled' }
  }

  // Phase 3: Mount and paint destination Workspace behind the active ceiling camera & scan grid
  state.phase = 'scanning'
  const scanStart = Date.now()

  try {
    await navigate()
    if (typeof flushDom === 'function') {
      await flushDom()
    }
    await waitForPaintedFrames(win)
  } catch (err) {
    if (state.runId === runId) {
      resetState()
    }
    throw err
  }

  if (state.runId !== runId) {
    return { mode: 'cancelled' }
  }

  const elapsedScan = Date.now() - scanStart
  if (elapsedScan < minScanMs) {
    await wait(minScanMs - elapsedScan)
  }

  if (state.runId !== runId) {
    return { mode: 'cancelled' }
  }

  // Phase 4: Camera pans right -> left, unveiling live Workspace directly behind its green scan beam
  state.phase = 'reveal'
  if (typeof flushDom === 'function') {
    await flushDom()
  }
  await wait(revealMs)

  if (state.runId !== runId) {
    return { mode: 'cancelled' }
  }

  // Phase 5: Camera smoothly tucks upward out of frame
  state.phase = 'exit'
  if (typeof flushDom === 'function') {
    await flushDom()
  }
  await wait(exitMs)

  if (state.runId === runId) {
    resetState()
  }
  return { mode: 'camera-sweep' }
}

export function resetLoginScanTransition() {
  state.runId += 1
  resetState()
}
