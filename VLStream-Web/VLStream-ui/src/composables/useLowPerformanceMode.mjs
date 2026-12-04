import { onBeforeUnmount, onMounted, readonly, ref, watch } from 'vue'
import { currentLocale, translatePhrase } from '@/i18n'
import {
    createTickRateMonitor,
    isLowEndHardware,
    resolveInitialLowPerformance,
} from '@/utils/lowPerformanceMode.mjs'

export { createTickRateMonitor, isLowEndHardware, resolveInitialLowPerformance }

// localStorage: '1' forces low-performance mode on, '0' forces it off (support switch).
export const OVERRIDE_KEY = 'vls.lowPerformanceMode'
// sessionStorage: remembers a detection for the rest of the browser session.
export const STICKY_KEY = 'vls.lowPerformanceDetected'
export const PROBE_DURATION_MS = 30000
const PROBE_TICK_MS = 50
const HTML_CLASS = 'vls-low-performance'
const LABEL_VARIABLE = '--vls-loading-label'

const readStorage = (storage, key) => {
    try { return storage?.getItem(key) ?? null } catch { return null }
}

const state = ref(false)
let initialized = false
let override = null
let activeMounts = 0

function ensureInit() {
    if (initialized || typeof window === 'undefined') return
    initialized = true
    override = readStorage(window.localStorage, OVERRIDE_KEY)
    state.value = resolveInitialLowPerformance({
        override, sticky: readStorage(window.sessionStorage, STICKY_KEY), nav: window.navigator,
    })
}
ensureInit()

export const lowPerformanceMode = readonly(state)

function apply(on) {
    const root = document.documentElement
    root.classList.toggle(HTML_CLASS, !!on)
    if (on) root.style.setProperty(LABEL_VARIABLE, JSON.stringify(translatePhrase('加载中')))
    else root.style.removeProperty(LABEL_VARIABLE)
}

/** Call once from the video square page: applies the page class and probes main-thread congestion. */
export function useLowPerformanceMode() {
    let timer = 0, deadline = 0, remaining = PROBE_DURATION_MS, stopWatch, monitor
    // Timer lag, not rAF: Chromium throttles rAF to 1 Hz in covered/minimized windows that stay `visible`, while a busy main thread delays timers.
    const cancelTick = () => { clearTimeout(timer); timer = 0 }
    function onVisibility() {
        if (document.hidden) {
            remaining = Math.max(0, deadline - performance.now())
            cancelTick()
        } else if (!timer && remaining > 0 && !state.value) resume()
    }
    const stopProbe = () => {
        cancelTick()
        document.removeEventListener('visibilitychange', onVisibility)
    }
    const tick = () => {
        timer = 0
        if (state.value || performance.now() >= deadline) return stopProbe()
        if (monitor.frame(performance.now())) return stopProbe()
        timer = setTimeout(tick, PROBE_TICK_MS)
    }
    function resume() {
        deadline = performance.now() + remaining
        monitor.reset()
        tick()
    }

    onMounted(() => {
        activeMounts++
        stopWatch = watch([state, currentLocale], ([on]) => apply(on), { immediate: true })
        if (activeMounts !== 1 || override !== null || state.value) return
        monitor = createTickRateMonitor({
            onSlow: () => {
                state.value = true
                try { window.sessionStorage.setItem(STICKY_KEY, '1') } catch { /* Storage may be blocked. */ }
            },
        })
        document.addEventListener('visibilitychange', onVisibility)
        if (!document.hidden) resume()
    })
    onBeforeUnmount(() => {
        stopProbe()
        stopWatch?.()
        activeMounts = Math.max(0, activeMounts - 1)
        if (activeMounts === 0) {
            document.documentElement.classList.remove(HTML_CLASS)
            document.documentElement.style.removeProperty(LABEL_VARIABLE)
        }
    })
    return lowPerformanceMode
}
