// Shared marker contains no credentials. A sleeping tab checks it before using a saved conversation.
const key = 'vls.assistant.platform-revision'

export function watchModelAuthorization(refresh, events = window) {
    const onStorage = event => {
        if (event.key === key || event.key === null) refresh()
    }
    events.addEventListener('storage', onStorage)
    events.addEventListener('llmAuthorizationChanged', refresh)
    return () => {
        events.removeEventListener('storage', onStorage)
        events.removeEventListener('llmAuthorizationChanged', refresh)
    }
}

export function notifyAssistantPlatformChange(eventName, storage = localStorage, events = window) {
    storage.setItem(key, Array.from(crypto.getRandomValues(new Uint32Array(4)), n => n.toString(16).padStart(8, '0')).join(''))
    events.dispatchEvent(new Event(eventName))
}

export function platformScopeTracker(shared = localStorage, tab = sessionStorage) {
    let previous
    return session => {
        const revision = shared.getItem(key) || ''
        const changed = (tab.getItem(key) || '') !== revision || Boolean(previous &&
            (previous.accessToken !== session.accessToken || previous.tenantId !== session.tenantId ||
             previous.usesPlatformSession !== session.usesPlatformSession))
        previous = { ...session }
        tab.setItem(key, revision)
        return changed
    }
}

export function assistantLoginRequired(message) {
    return typeof message === 'string' && /请先(?:点击右上角 OortCloud 登录|登录 OortCloud 并授权大模型)|当前平台账号与本租户的大模型授权不匹配/.test(message)
}

export function resolveAssistantAccessAction({ platformSignedIn, accessNotice } = {}) {
    if (!platformSignedIn || assistantLoginRequired(accessNotice)) return 'login'
    return 'warn'
}

// Keep this check in memory. Never persist the question or the platform token here.
export function captureAssistantScope(session, storage = localStorage) {
    const { accessToken, tenantId, usesPlatformSession } = session
    const revision = storage.getItem(key)
    return current => Boolean(accessToken && current.accessToken === accessToken &&
        current.tenantId === tenantId && current.usesPlatformSession === usesPlatformSession &&
        storage.getItem(key) === revision)
}
