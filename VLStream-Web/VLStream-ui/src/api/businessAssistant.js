import request from '@/utils/request'
import { authManager } from '@/utils/auth'

export function queryBusinessAssistant(data, signal) {
    return request({ url: '/vls/assistant/query', method: 'post', data, signal, silentError: true })
}

export function loadAssistantMemory(id, signal) {
    return request({ url: '/vls/assistant/memory/' + encodeURIComponent(id), method: 'get', signal, silentError: true })
}

export function rememberAssistantQuestion(id, question, requestId, signal) {
    const { token } = authManager.getIdentitySnapshot()
    if (!token || signal?.aborted) return Promise.resolve()
    return request({ url: '/vls/assistant/memory/' + encodeURIComponent(id) + '/questions',
        method: 'post', data: { question, requestId }, localAuthToken: token, signal, timeout: 2500, silentError: true })
}

export function eraseAssistantMemory(id) {
    return request({ url: '/vls/assistant/memory/' + encodeURIComponent(id), method: 'delete', silentError: true })
}

export function confirmAssistantAction(id) {
    return request({ url: '/vls/assistant/actions/' + encodeURIComponent(id) + '/confirm', method: 'post', silentError: true })
}

export function cancelAssistantAction(id) {
    return request({ url: '/vls/assistant/actions/' + encodeURIComponent(id), method: 'delete', silentError: true })
}
