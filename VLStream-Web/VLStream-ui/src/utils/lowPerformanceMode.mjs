export function isLowEndHardware(nav) {
    return (nav?.hardwareConcurrency > 0 && nav.hardwareConcurrency <= 2) ||
        (nav?.deviceMemory > 0 && nav.deviceMemory <= 4)
}

export function resolveInitialLowPerformance({ override, sticky, nav } = {}) {
    if (override === '1') return true
    if (override === '0') return false
    if (sticky === '1') return true
    return isLowEndHardware(nav)
}

/** Feeds tick timestamps; reports once after `slowWindows` consecutive windows below `slowRate` ticks per second. */
export function createTickRateMonitor({ onSlow, slowRate = 10, windowMs = 1000, slowWindows = 3 }) {
    let windowStart = 0, frames = 0, streak = 0, done = false
    const reset = () => { windowStart = 0; frames = 0; streak = 0 }
    const frame = time => {
        if (done) return true
        if (!windowStart) { windowStart = time; return false }
        frames++
        const elapsed = time - windowStart
        if (elapsed < windowMs) return false
        const rate = frames * 1000 / elapsed
        streak = rate < slowRate ? streak + 1 : 0
        windowStart = time
        frames = 0
        if (streak < slowWindows) return false
        done = true
        onSlow()
        return true
    }
    return { frame, reset }
}
