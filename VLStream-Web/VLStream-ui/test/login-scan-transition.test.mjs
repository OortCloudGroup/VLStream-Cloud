import { test } from 'node:test'
import assert from 'node:assert/strict'
import {
  loginScanTransitionState,
  prefetchRouteTarget,
  resetLoginScanTransition,
  runLoginScanTransition
} from '../src/utils/loginScanTransition.mjs'

const fakeWin = {
  requestAnimationFrame: (cb) => setTimeout(cb, 0)
}

test('runLoginScanTransition runs lift -> cover -> scanning -> reveal -> exit and preserves originRect', async () => {
  resetLoginScanTransition()
  const phasesObserved = []
  let phaseDuringNavigate = null
  let originRectDuringLift = null
  const sampleRect = { left: 920, top: 210, width: 136, height: 118 }

  const result = await runLoginScanTransition({
    originRect: sampleRect,
    win: fakeWin,
    flushDom: async () => {
      phasesObserved.push(loginScanTransitionState.phase)
      if (loginScanTransitionState.phase === 'lift') {
        originRectDuringLift = { ...loginScanTransitionState.originRect }
      }
    },
    timings: { liftMs: 5, coverMs: 5, minScanMs: 5, revealMs: 5, exitMs: 5 },
    navigate: async () => {
      phaseDuringNavigate = loginScanTransitionState.phase
      assert.equal(loginScanTransitionState.active, true)
    }
  })

  assert.equal(result.mode, 'camera-sweep')
  assert.deepEqual(originRectDuringLift, sampleRect)
  assert.equal(phaseDuringNavigate, 'scanning')
  assert.deepEqual(phasesObserved, ['lift', 'cover', 'scanning', 'reveal', 'exit'])
  assert.equal(loginScanTransitionState.active, false)
  assert.equal(loginScanTransitionState.phase, 'idle')
  assert.equal(loginScanTransitionState.originRect, null)
})

test('runLoginScanTransition bypasses camera sweep under reduced motion', async () => {
  resetLoginScanTransition()
  let navigated = false

  const result = await runLoginScanTransition({
    originRect: { left: 100, top: 100, width: 136, height: 118 },
    win: fakeWin,
    reducedMotion: true,
    navigate: async () => {
      navigated = true
    }
  })

  assert.equal(result.mode, 'reduced')
  assert.equal(navigated, true)
  assert.equal(loginScanTransitionState.active, false)
  assert.equal(loginScanTransitionState.phase, 'idle')
})

test('runLoginScanTransition resets state cleanly if navigation throws', async () => {
  resetLoginScanTransition()

  await assert.rejects(
    runLoginScanTransition({
      originRect: { left: 100, top: 100, width: 136, height: 118 },
      win: fakeWin,
      flushDom: () => Promise.resolve(),
      timings: { liftMs: 5, coverMs: 5, minScanMs: 5, revealMs: 5, exitMs: 5 },
      navigate: async () => {
        throw new Error('route guard blocked')
      }
    }),
    /route guard blocked/
  )

  assert.equal(loginScanTransitionState.active, false)
  assert.equal(loginScanTransitionState.phase, 'idle')
  assert.equal(loginScanTransitionState.originRect, null)
})

test('prefetchRouteTarget loads lazy route components and swallows loader failures', async () => {
  const loaded = []
  const fakeRouter = {
    resolve: () => ({
      matched: [
        { components: { default: async () => { loaded.push('layout') } } },
        { components: { default: async () => { throw new Error('chunk error') } } },
        { components: { default: async () => { loaded.push('workspace') } } }
      ]
    })
  }

  await prefetchRouteTarget(fakeRouter, '/workspace')
  assert.deepEqual(loaded, ['layout', 'workspace'])
})
