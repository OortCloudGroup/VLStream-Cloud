import test from 'node:test'
import assert from 'node:assert/strict'
import {
    createAssistantShellState,
    exceedsDragThreshold,
    snapOrbPosition,
    anchorFromRect,
    computeAnchoredPosition,
    computeTransformOrigin,
} from '../src/utils/assistantShellState.mjs'

function memoryStorage(initial = {}) {
    const map = new Map(Object.entries(initial))
    return {
        getItem: key => (map.has(key) ? map.get(key) : null),
        setItem: (key, value) => { map.set(key, String(value)) },
        dump: () => Object.fromEntries(map),
    }
}

test('defaults to capsule mode and persists user transitions between capsule and orb', () => {
    const storage = memoryStorage()
    const shell = createAssistantShellState({ storage })
    assert.equal(shell.getState().mode, 'capsule')
    assert.equal(shell.getState().compactMode, 'capsule')

    shell.minimizeToOrb()
    assert.equal(shell.getState().mode, 'orb')
    assert.equal(shell.getState().compactMode, 'orb')
    assert.equal(storage.getItem('vls-assistant-compact-mode'), 'orb')

    const reloaded = createAssistantShellState({ storage })
    assert.equal(reloaded.getState().mode, 'orb')
    assert.equal(reloaded.getState().compactMode, 'orb')

    assert.equal(reloaded.activateOrb(), 'capsule')
    assert.equal(reloaded.getState().mode, 'capsule')
    assert.equal(storage.getItem('vls-assistant-compact-mode'), 'capsule')
})

test('tolerates invalid stored values or unavailable storage without throwing', () => {
    const corrupt = memoryStorage({ 'vls-assistant-compact-mode': 'unexpected-value' })
    assert.equal(createAssistantShellState({ storage: corrupt }).getState().mode, 'capsule')

    const brokenStorage = {
        getItem() { throw new Error('SecurityError') },
        setItem() { throw new Error('QuotaExceededError') },
    }
    const shell = createAssistantShellState({ storage: brokenStorage })
    assert.equal(shell.getState().mode, 'capsule')
    shell.minimizeToOrb()
    assert.equal(shell.getState().mode, 'orb')
})

test('keeps compact surface visible and orb in thinking state until async panel is ready', () => {
    const shell = createAssistantShellState({ storage: memoryStorage() })
    shell.openPanel()

    const beforeReady = shell.getState()
    assert.equal(beforeReady.mode, 'panel')
    assert.equal(beforeReady.panelReady, false)
    assert.equal(beforeReady.compactVisible, true)
    assert.equal(beforeReady.panelVisible, false)
    assert.equal(beforeReady.orbVisualState, 'thinking')

    shell.markPanelReady()
    const afterReady = shell.getState()
    assert.equal(afterReady.panelReady, true)
    assert.equal(afterReady.compactVisible, false)
    assert.equal(afterReady.panelVisible, true)
    assert.equal(afterReady.orbVisualState, 'idle')
})

test('supports progressive Escape step-back and restores preferred compact mode on panel toggle', () => {
    const shell = createAssistantShellState({ storage: memoryStorage() })
    shell.markPanelReady()
    shell.minimizeToOrb()
    assert.equal(shell.getState().mode, 'orb')

    shell.togglePanel()
    assert.equal(shell.getState().mode, 'panel')
    shell.togglePanel()
    assert.equal(shell.getState().mode, 'orb')

    shell.openPanel()
    assert.equal(shell.stepBackEscape(), 'capsule')
    assert.equal(shell.getState().mode, 'capsule')
    assert.equal(shell.stepBackEscape(), 'orb')
    assert.equal(shell.getState().mode, 'orb')
})

test('marks unread reply when pending finishes while minimized, opens panel directly on orb click, and clears on identity reset', () => {
    const shell = createAssistantShellState({ storage: memoryStorage() })
    shell.markPanelReady()
    shell.openPanel()
    shell.notifyPendingChange(true)
    assert.equal(shell.getState().orbVisualState, 'thinking')

    shell.minimizeToOrb()
    assert.equal(shell.getState().orbVisualState, 'thinking')

    shell.notifyPendingChange(false)
    assert.equal(shell.getState().unreadReply, true)
    assert.equal(shell.getState().orbVisualState, 'ready')

    assert.equal(shell.activateOrb(), 'panel')
    assert.equal(shell.getState().mode, 'panel')
    assert.equal(shell.getState().unreadReply, false)
    assert.equal(shell.getState().orbVisualState, 'idle')

    shell.notifyPendingChange(true)
    shell.collapseToCapsule()
    shell.notifyPendingChange(false)
    assert.equal(shell.getState().unreadReply, true)
    shell.resetIdentityState()
    assert.equal(shell.getState().unreadReply, false)
    assert.equal(shell.getState().orbVisualState, 'idle')
})

test('distinguishes click vs drag by 5px threshold and snaps orb smoothly to viewport edges', () => {
    assert.equal(exceedsDragThreshold(0, 0, 3, 4), false)
    assert.equal(exceedsDragThreshold(10, 10, 14, 14), true)

    const rightSnapped = snapOrbPosition({
        left: 1380,
        top: 700,
        width: 52,
        height: 52,
        vw: 1440,
        vh: 900,
        gutter: 16,
        snapThreshold: 48,
    })
    assert.deepEqual(rightSnapped, { left: 1372, top: 700, snappedEdge: 'right' })

    const leftSnapped = snapOrbPosition({
        left: 30,
        top: -20,
        width: 52,
        height: 52,
        vw: 1440,
        vh: 900,
        gutter: 16,
        snapThreshold: 48,
    })
    assert.deepEqual(leftSnapped, { left: 16, top: 16, snappedEdge: 'left' })

    const freeMid = snapOrbPosition({
        left: 600,
        top: 500,
        width: 52,
        height: 52,
        vw: 1440,
        vh: 900,
        gutter: 16,
        snapThreshold: 48,
    })
    assert.deepEqual(freeMid, { left: 600, top: 500, snappedEdge: null })
})

test('preserves right-docked anchor across orb, capsule, and panel without drifting on collapse', () => {
    const anchor = anchorFromRect(
        { left: 1372, top: 700, width: 52, height: 52 },
        { vw: 1440, vh: 900, gutter: 16, snapThreshold: 48 }
    )
    assert.equal(anchor.dock, 'right')

    const capsuleBox = computeAnchoredPosition(anchor, {
        width: 552,
        height: 54,
        vw: 1440,
        vh: 900,
        gutter: 16,
        bottomMargin: 24,
    })
    assert.equal(capsuleBox.left, 1440 - 552 - 16)
    assert.equal(capsuleBox.top, 698)

    const panelBox = computeAnchoredPosition(anchor, {
        width: 704,
        height: 690,
        vw: 1440,
        vh: 900,
        gutter: 16,
        bottomMargin: 24,
    })
    assert.equal(panelBox.left, 1440 - 704 - 16)
    assert.equal(panelBox.top, 62)

    const orbBack = computeAnchoredPosition(anchor, {
        width: 52,
        height: 52,
        vw: 1440,
        vh: 900,
        gutter: 16,
        bottomMargin: 24,
    })
    assert.deepEqual(orbBack, { left: 1372, top: 700 })

    const origin = computeTransformOrigin(
        { left: 1372, top: 700, width: 52, height: 52 },
        { left: panelBox.left, top: panelBox.top, width: 704, height: 690 }
    )
    assert.equal(origin, '678px 664px')
})
