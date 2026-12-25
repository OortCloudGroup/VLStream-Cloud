import { shallowReactive, shallowRef } from 'vue'

// The player owns capture and cancellation. The layout owns only the currently selected conversation.
export function createAssistantHosting(openPanel) {
  const active = shallowRef(null)
  const openRevision = shallowRef(0)
  const generation = shallowRef(0)
  const windows = shallowReactive(new Map())
  const open = key => {
    const entry = windows.get(key)
    if (!entry) return
    active.value = entry
    openRevision.value++
    openPanel()
  }
  function register(entry) {
    windows.set(entry.key, entry)
    return () => {
      if (windows.get(entry.key) === entry) windows.delete(entry.key)
      if (active.value === entry) active.value = null
    }
  }
  function clear() {
    for (const entry of windows.values()) entry.session.stop()
    windows.clear()
    active.value = null
    generation.value++
  }
  return { active, openRevision, generation, windows, register, open, clear, leave() { active.value = null } }
}

export function sameVideoSource(a, b) {
  return Boolean(a && b && ['catalogId', 'protocol', 'rowId', 'deviceId', 'channel'].every(k => (a[k] ?? null) === (b[k] ?? null)))
}
