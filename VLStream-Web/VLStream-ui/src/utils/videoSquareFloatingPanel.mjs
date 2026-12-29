const finiteSize = value => Number.isFinite(value) ? Math.max(0, value) : 0

export const FLOATING_PTZ_BASE_WIDTH = 320
export const FLOATING_PTZ_MIN_SCALE = 0.55
export const FLOATING_PTZ_MAX_SCALE = 1.5
export const FLOATING_PTZ_SCALE_STEP = 0.1
export const FLOATING_PTZ_SCALE_STORAGE_KEY = 'vlstream:video-square:floating-ptz-scale'

const RESIZE_DIRECTIONS = new Set(['n', 's', 'e', 'w', 'ne', 'nw', 'se', 'sw'])

export const roundFloatingPanelScale = scale => (
    Number.isFinite(scale) ? Math.round(scale * 1000) / 1000 : 1
)

export function getFloatingPanelScaleLimits(stageBounds, baseWidth = FLOATING_PTZ_BASE_WIDTH, margin = 8) {
    const safeBaseWidth = finiteSize(baseWidth)
    const availW = Math.max(0, finiteSize(stageBounds?.width) - finiteSize(margin) * 2)
    if (availW <= 0 || safeBaseWidth <= 0) {
        return { min: FLOATING_PTZ_MIN_SCALE, max: FLOATING_PTZ_MAX_SCALE }
    }
    const widthCap = availW / safeBaseWidth
    const min = Math.min(FLOATING_PTZ_MIN_SCALE, widthCap)
    const max = Math.max(min, Math.min(FLOATING_PTZ_MAX_SCALE, widthCap))
    return {
        min: roundFloatingPanelScale(min),
        max: roundFloatingPanelScale(max),
    }
}

export function clampFloatingPanelScale(scale, stageBounds, baseWidth = FLOATING_PTZ_BASE_WIDTH, margin = 8) {
    const { min, max } = getFloatingPanelScaleLimits(stageBounds, baseWidth, margin)
    const raw = Number.isFinite(scale) ? scale : 1
    return roundFloatingPanelScale(Math.min(max, Math.max(min, raw)))
}

export function computeAutoFitPanelScale(stageBounds, baseSize, margin = 8) {
    const availW = Math.max(0, finiteSize(stageBounds?.width) - finiteSize(margin) * 2)
    const availH = Math.max(0, finiteSize(stageBounds?.height) - finiteSize(margin) * 2)
    const baseW = finiteSize(baseSize?.width) || FLOATING_PTZ_BASE_WIDTH
    const baseH = finiteSize(baseSize?.height)
    if (availW <= 0 || availH <= 0 || baseH <= 0) return 1
    const fit = Math.min(1, availW / baseW, availH / baseH)
    return clampFloatingPanelScale(fit, stageBounds, baseW, margin)
}

export function stepFloatingPanelScale(currentScale, direction, stageBounds, baseWidth = FLOATING_PTZ_BASE_WIDTH, margin = 8) {
    const safeCurrent = Number.isFinite(currentScale) ? currentScale : 1
    const target = direction > 0
        ? (Math.floor(safeCurrent * 10 + 1e-6) + 1) / 10
        : direction < 0
            ? (Math.ceil(safeCurrent * 10 - 1e-6) - 1) / 10
            : safeCurrent
    return clampFloatingPanelScale(target, stageBounds, baseWidth, margin)
}

export function computeFloatingPanelDimensions(baseSize, scale, stageBounds, margin = 8) {
    const baseW = finiteSize(baseSize?.width) || FLOATING_PTZ_BASE_WIDTH
    const baseH = finiteSize(baseSize?.height)
    const safeScale = clampFloatingPanelScale(scale, stageBounds, baseW, margin)
    const availW = finiteSize(stageBounds?.width) > 0
        ? Math.max(0, finiteSize(stageBounds.width) - finiteSize(margin) * 2)
        : Infinity
    const availH = finiteSize(stageBounds?.height) > 0
        ? Math.max(0, finiteSize(stageBounds.height) - finiteSize(margin) * 2)
        : Infinity
    const panelWidth = Math.round(Math.min(availW, baseW * safeScale))
    const unclampedHeight = baseH * safeScale
    const panelHeight = baseH > 0 ? Math.round(Math.min(availH, unclampedHeight)) : 0
    const canvasHeight = baseH > 0 && safeScale > 0 ? panelHeight / safeScale : baseH
    const scrollable = baseH > 0 && unclampedHeight > availH + 1
    return { scale: safeScale, panelWidth, panelHeight, canvasHeight, scrollable }
}

export function loadSavedFloatingPanelScale(storage, key = FLOATING_PTZ_SCALE_STORAGE_KEY) {
    if (!storage || typeof storage.getItem !== 'function') return null
    try {
        const raw = storage.getItem(key)
        if (raw == null || raw === '') return null
        const parsed = Number(raw)
        if (!Number.isFinite(parsed)) return null
        return roundFloatingPanelScale(Math.min(FLOATING_PTZ_MAX_SCALE, Math.max(FLOATING_PTZ_MIN_SCALE, parsed)))
    } catch {
        return null
    }
}

export function saveFloatingPanelScale(scale, storage, key = FLOATING_PTZ_SCALE_STORAGE_KEY) {
    if (!storage || typeof storage.setItem !== 'function' || !Number.isFinite(scale)) return false
    try {
        const clamped = roundFloatingPanelScale(Math.min(FLOATING_PTZ_MAX_SCALE, Math.max(FLOATING_PTZ_MIN_SCALE, scale)))
        storage.setItem(key, String(clamped))
        return true
    } catch {
        return false
    }
}

export function clampFloatingPanelPosition(position, bounds, margin = 8) {
    const availableX = Math.max(0, finiteSize(bounds.width) - finiteSize(bounds.panelWidth))
    const availableY = Math.max(0, finiteSize(bounds.height) - finiteSize(bounds.panelHeight))
    const gapX = Math.min(finiteSize(margin), availableX / 2)
    const gapY = Math.min(finiteSize(margin), availableY / 2)
    const clamp = (value, lower, upper) => Math.min(upper, Math.max(lower, Number.isFinite(value) ? value : lower))
    return {
        x: clamp(position.x, gapX, availableX - gapX),
        y: clamp(position.y, gapY, availableY - gapY),
    }
}

// The handle owns drag listeners; no events or commands are sent to the PTZ body.
export function createFloatingPanelDrag({ readBounds, readPosition, writePosition, eventTarget, onDragChange = () => {}, margin = 8 }) {
    let active = null
    let disposed = false
    const fit = () => {
        if (!disposed) writePosition(clampFloatingPanelPosition(readPosition(), readBounds(), margin))
    }
    const stop = event => {
        if (!active || (event?.pointerId != null && event.pointerId !== active.pointerId)) return
        const current = active
        active = null
        eventTarget.removeEventListener('pointermove', move)
        eventTarget.removeEventListener('pointerup', stop)
        eventTarget.removeEventListener('pointercancel', stop)
        eventTarget.removeEventListener('blur', blur)
        try {
            if (current.handle?.hasPointerCapture?.(current.pointerId)) current.handle.releasePointerCapture(current.pointerId)
        } catch { /* The browser may already have released capture. */ }
        onDragChange(false)
    }
    const blur = () => stop()
    const move = event => {
        if (!active || event.pointerId !== active.pointerId || !Number.isFinite(event.clientX) || !Number.isFinite(event.clientY)) return
        const position = readPosition()
        const next = { x: position.x + event.clientX - active.x, y: position.y + event.clientY - active.y }
        active.x = event.clientX
        active.y = event.clientY
        writePosition(clampFloatingPanelPosition(next, readBounds(), margin))
        event.preventDefault?.()
    }
    const start = event => {
        if (disposed || active || event.button !== 0 || event.isPrimary === false || !Number.isFinite(event.pointerId) || !Number.isFinite(event.clientX) || !Number.isFinite(event.clientY)) return false
        fit()
        active = { pointerId: event.pointerId, x: event.clientX, y: event.clientY, handle: event.currentTarget }
        try { active.handle?.setPointerCapture?.(active.pointerId) } catch { /* Window listeners still cover uncaptured pointers. */ }
        eventTarget.addEventListener('pointermove', move, { passive: false })
        eventTarget.addEventListener('pointerup', stop)
        eventTarget.addEventListener('pointercancel', stop)
        eventTarget.addEventListener('blur', blur)
        onDragChange(true)
        event.preventDefault?.()
        return true
    }
    const moveByKey = event => {
        if (disposed || active) return
        const delta = { ArrowLeft: [-1, 0], ArrowRight: [1, 0], ArrowUp: [0, -1], ArrowDown: [0, 1] }[event.key]
        if (!delta) return
        const step = event.shiftKey ? 20 : 10
        const position = readPosition()
        writePosition(clampFloatingPanelPosition({ x: position.x + delta[0] * step, y: position.y + delta[1] * step }, readBounds(), margin))
        event.preventDefault?.()
        event.stopPropagation?.()
    }
    return {
        start, stop, fit, moveByKey,
        destroy() { stop(); disposed = true },
        isDragging: () => active !== null,
    }
}

export function createFloatingPanelResize({
    readStageBounds,
    readBaseSize,
    readPosition,
    readScale,
    writeState,
    eventTarget,
    onResizeChange = () => {},
    onResizeCommit = () => {},
    margin = 8,
}) {
    let active = null
    let disposed = false
    const stop = (event, { commit = false } = {}) => {
        if (!active || (event?.pointerId != null && event.pointerId !== active.pointerId)) return
        const current = active
        active = null
        eventTarget.removeEventListener('pointermove', move)
        eventTarget.removeEventListener('pointerup', stop)
        eventTarget.removeEventListener('pointercancel', stop)
        eventTarget.removeEventListener('blur', blur)
        try {
            if (current.handle?.hasPointerCapture?.(current.pointerId)) current.handle.releasePointerCapture(current.pointerId)
        } catch { /* The browser may already have released capture. */ }
        onResizeChange(false)
        if (current.didMove || commit) onResizeCommit(readScale())
    }
    const blur = () => stop()
    const move = event => {
        if (!active || event.pointerId !== active.pointerId || !Number.isFinite(event.clientX) || !Number.isFinite(event.clientY)) return
        const stageBounds = readStageBounds()
        const baseSize = readBaseSize()
        const baseW = finiteSize(baseSize?.width) || FLOATING_PTZ_BASE_WIDTH
        const baseH = finiteSize(baseSize?.height)
        const dx = event.clientX - active.startX
        const dy = event.clientY - active.startY
        let deltaScale = 0
        if (active.direction === 'e') deltaScale = dx / baseW
        else if (active.direction === 'w') deltaScale = -dx / baseW
        else if (active.direction === 's') deltaScale = baseH > 0 ? dy / baseH : 0
        else if (active.direction === 'n') deltaScale = baseH > 0 ? -dy / baseH : 0
        else {
            const signX = active.direction.includes('e') ? 1 : -1
            const signY = active.direction.includes('s') ? 1 : -1
            const dsX = (signX * dx) / baseW
            const dsY = baseH > 0 ? (signY * dy) / baseH : dsX
            deltaScale = Math.abs(dsX) >= Math.abs(dsY) ? dsX : dsY
        }
        const nextScale = clampFloatingPanelScale(active.startScale + deltaScale, stageBounds, baseW, margin)
        const nextDims = computeFloatingPanelDimensions(baseSize, nextScale, stageBounds, margin)
        const x = active.direction.includes('w') ? active.rightEdge - nextDims.panelWidth : active.startPos.x
        const y = active.direction.includes('n') ? active.bottomEdge - nextDims.panelHeight : active.startPos.y
        const nextPos = clampFloatingPanelPosition(
            { x, y },
            { width: stageBounds.width, height: stageBounds.height, panelWidth: nextDims.panelWidth, panelHeight: nextDims.panelHeight },
            margin,
        )
        if (Math.abs(dx) > 0 || Math.abs(dy) > 0) active.didMove = true
        writeState({ scale: nextDims.scale, position: nextPos })
        event.preventDefault?.()
    }
    const start = (direction, event) => {
        if (
            disposed
            || active
            || !RESIZE_DIRECTIONS.has(direction)
            || event?.button !== 0
            || event.isPrimary === false
            || !Number.isFinite(event.pointerId)
            || !Number.isFinite(event.clientX)
            || !Number.isFinite(event.clientY)
        ) return false
        const stageBounds = readStageBounds()
        const baseSize = readBaseSize()
        const startPos = readPosition()
        const startScale = readScale()
        const startDims = computeFloatingPanelDimensions(baseSize, startScale, stageBounds, margin)
        active = {
            pointerId: event.pointerId,
            direction,
            startX: event.clientX,
            startY: event.clientY,
            startPos: { x: startPos.x, y: startPos.y },
            startScale: startDims.scale,
            rightEdge: startPos.x + startDims.panelWidth,
            bottomEdge: startPos.y + startDims.panelHeight,
            handle: event.currentTarget,
            didMove: false,
        }
        try { active.handle?.setPointerCapture?.(active.pointerId) } catch { /* Window listeners still cover uncaptured pointers. */ }
        eventTarget.addEventListener('pointermove', move, { passive: false })
        eventTarget.addEventListener('pointerup', stop)
        eventTarget.addEventListener('pointercancel', stop)
        eventTarget.addEventListener('blur', blur)
        onResizeChange(true)
        event.preventDefault?.()
        return true
    }
    const resizeByKey = event => {
        if (disposed || active) return
        const stageBounds = readStageBounds()
        const baseSize = readBaseSize()
        const baseW = finiteSize(baseSize?.width) || FLOATING_PTZ_BASE_WIDTH
        const currentScale = readScale()
        let nextScale = null
        if (event.key === '+' || event.key === '=' || event.key === 'ArrowRight' || event.key === 'ArrowUp') {
            nextScale = stepFloatingPanelScale(currentScale, 1, stageBounds, baseW, margin)
        } else if (event.key === '-' || event.key === '_' || event.key === 'ArrowLeft' || event.key === 'ArrowDown') {
            nextScale = stepFloatingPanelScale(currentScale, -1, stageBounds, baseW, margin)
        } else if (event.key === '0') {
            nextScale = clampFloatingPanelScale(1, stageBounds, baseW, margin)
        }
        if (nextScale === null) return
        const oldPos = readPosition()
        const oldDims = computeFloatingPanelDimensions(baseSize, currentScale, stageBounds, margin)
        const nextDims = computeFloatingPanelDimensions(baseSize, nextScale, stageBounds, margin)
        const nearRight = finiteSize(stageBounds?.width) - (oldPos.x + oldDims.panelWidth) <= margin * 2
        const nextPos = clampFloatingPanelPosition(
            { x: nearRight ? oldPos.x + oldDims.panelWidth - nextDims.panelWidth : oldPos.x, y: oldPos.y },
            { width: stageBounds.width, height: stageBounds.height, panelWidth: nextDims.panelWidth, panelHeight: nextDims.panelHeight },
            margin,
        )
        writeState({ scale: nextDims.scale, position: nextPos })
        onResizeCommit(nextDims.scale)
        event.preventDefault?.()
        event.stopPropagation?.()
    }
    return {
        start, stop, resizeByKey,
        destroy() { stop(); disposed = true },
        isResizing: () => active !== null,
    }
}
