const STORAGE_KEY = 'vls-assistant-compact-mode'
const COMPACT_MODES = new Set(['orb', 'capsule'])

function clamp(value, min, max) {
    const upper = Math.max(min, max)
    return Math.min(Math.max(value, min), upper)
}

function readCompactMode(storage) {
    try {
        const saved = storage?.getItem?.(STORAGE_KEY)
        return COMPACT_MODES.has(saved) ? saved : 'capsule'
    } catch {
        return 'capsule'
    }
}

function writeCompactMode(storage, mode) {
    if (!COMPACT_MODES.has(mode)) return
    try {
        storage?.setItem?.(STORAGE_KEY, mode)
    } catch {
        // Ignore quota or privacy-mode storage failures; keep in-memory preference.
    }
}

export function createAssistantShellState({ storage, onChange } = {}) {
    let compactMode = readCompactMode(storage)
    let mode = compactMode
    let panelReady = false
    let pending = false
    let unreadReply = false

    function getState() {
        const panelVisible = mode === 'panel' && panelReady
        const compactVisible = !panelVisible
        const openingPanel = mode === 'panel' && !panelReady
        const orbVisualState = pending || openingPanel ? 'thinking' : unreadReply ? 'ready' : 'idle'
        return {
            mode,
            compactMode,
            panelReady,
            pending,
            unreadReply,
            compactVisible,
            panelVisible,
            orbVisualState,
        }
    }

    function emit() {
        onChange?.(getState())
    }

    function openPanel() {
        mode = 'panel'
        unreadReply = false
        emit()
        return 'panel'
    }

    function collapseToCapsule() {
        compactMode = 'capsule'
        writeCompactMode(storage, compactMode)
        mode = 'capsule'
        emit()
        return 'capsule'
    }

    function minimizeToOrb() {
        compactMode = 'orb'
        writeCompactMode(storage, compactMode)
        mode = 'orb'
        emit()
        return 'orb'
    }

    function activateOrb() {
        if (unreadReply) return openPanel()
        unreadReply = false
        return collapseToCapsule()
    }

    function togglePanel() {
        if (mode === 'panel') {
            mode = compactMode
            emit()
            return mode
        }
        return openPanel()
    }

    function stepBackEscape() {
        if (mode === 'panel') return collapseToCapsule()
        if (mode === 'capsule') return minimizeToOrb()
        return 'orb'
    }

    function markPanelReady() {
        if (panelReady) return
        panelReady = true
        emit()
    }

    function notifyPendingChange(nextPending) {
        const active = Boolean(nextPending)
        if (pending && !active && mode !== 'panel') unreadReply = true
        pending = active
        emit()
    }

    function resetIdentityState() {
        pending = false
        unreadReply = false
        emit()
    }

    return {
        getState,
        openPanel,
        collapseToCapsule,
        minimizeToOrb,
        activateOrb,
        togglePanel,
        stepBackEscape,
        markPanelReady,
        notifyPendingChange,
        resetIdentityState,
    }
}

export function exceedsDragThreshold(startX, startY, currentX, currentY, threshold = 5) {
    return Math.hypot(currentX - startX, currentY - startY) > threshold
}

export function snapOrbPosition({
    left,
    top,
    width,
    height,
    vw,
    vh,
    gutter = 16,
    snapThreshold = 48,
}) {
    const clampedLeft = clamp(Math.round(left), gutter, vw - width - gutter)
    const clampedTop = clamp(Math.round(top), gutter, vh - height - gutter)
    if (clampedLeft <= gutter + snapThreshold) {
        return { left: gutter, top: clampedTop, snappedEdge: 'left' }
    }
    if (vw - (clampedLeft + width) <= gutter + snapThreshold) {
        return { left: Math.max(gutter, vw - width - gutter), top: clampedTop, snappedEdge: 'right' }
    }
    return { left: clampedLeft, top: clampedTop, snappedEdge: null }
}

export function anchorFromRect(
    { left, top, width, height },
    { vw, vh, gutter = 16, snapThreshold = 48 }
) {
    const safeVw = Math.max(1, vw)
    const clampedLeft = clamp(Math.round(left), gutter, vw - width - gutter)
    const clampedTop = clamp(Math.round(top), gutter, vh - height - gutter)
    const bottomOffset = Math.max(gutter, Math.round(vh - (clampedTop + height)))
    const xRatio = (clampedLeft + width / 2) / safeVw

    if (clampedLeft <= gutter + snapThreshold) {
        return { dock: 'left', edgeOffset: clampedLeft, xRatio, bottomOffset }
    }
    if (vw - (clampedLeft + width) <= gutter + snapThreshold) {
        return {
            dock: 'right',
            edgeOffset: Math.max(gutter, Math.round(vw - (clampedLeft + width))),
            xRatio,
            bottomOffset,
        }
    }
    return { dock: 'free', edgeOffset: gutter, xRatio, bottomOffset }
}

export function computeAnchoredPosition(
    anchor,
    { width, height, vw, vh, gutter = 16, bottomMargin = 24 }
) {
    if (!anchor) {
        return {
            left: clamp(Math.round((vw - width) / 2), gutter, vw - width - gutter),
            top: clamp(Math.round(vh - height - bottomMargin), gutter, vh - height - gutter),
        }
    }
    let rawLeft
    if (anchor.dock === 'left') rawLeft = anchor.edgeOffset
    else if (anchor.dock === 'right') rawLeft = vw - width - anchor.edgeOffset
    else rawLeft = Math.round(anchor.xRatio * vw - width / 2)

    const left = clamp(Math.round(rawLeft), gutter, vw - width - gutter)
    const top = clamp(Math.round(vh - anchor.bottomOffset - height), gutter, vh - height - gutter)
    return { left, top }
}

export function computeTransformOrigin(sourceRect, targetRect) {
    if (!sourceRect || !targetRect) return '50% 100%'
    const ox = clamp(
        Math.round(sourceRect.left + sourceRect.width / 2 - targetRect.left),
        16,
        Math.max(16, Math.round(targetRect.width - 16))
    )
    const oy = clamp(
        Math.round(sourceRect.top + sourceRect.height / 2 - targetRect.top),
        16,
        Math.max(16, Math.round(targetRect.height - 16))
    )
    return `${ox}px ${oy}px`
}
