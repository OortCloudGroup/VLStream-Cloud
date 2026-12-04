import request from '@/utils/request'
import { authManager } from '@/utils/auth'

export function planAssistantTurn(data, signal) {
    return request({ url: '/vls/assistant/turn', method: 'post', data, signal, silentError: true })
}

export function queryBusinessAssistant(data, signal) {
    return request({ url: '/vls/assistant/query', method: 'post', data, signal, silentError: true })
}

export function listAssistantOrders(scope,number,signal,localAuthToken) {
    const path={my:'ownWorkOrderList',pending:'todoWorkOrderList',completed:'finishedWorkOrderList'}[scope]
    if (!path) throw Error('未知的工单查询范围')
    return request({url:'/workorder/workorder/'+path,method:'get',signal,localAuthToken,silentError:true,
        params:{workorderNumber:number,categoryType:'WorkOrderAppAll',pageNum:1,pageSize:50}})
}

export function readAssistantOrder(id, signal, localAuthToken) {
    return request({ url: '/workorder/workorder/' + encodeURIComponent(id), method: 'get', signal, localAuthToken, silentError: true })
}

export function readAssistantIncident(id, signal, localAuthToken) {
    return request({ url: '/task/v1/event_info', method: 'post', data: { id }, signal, localAuthToken, silentError: true })
}

export function readAssistantIncidentFeedback(id, page, signal, localAuthToken) {
    return request({url:'/vls/assistant/incidents/'+encodeURIComponent(id)+'/feedback', method:'get', params:{page},
        signal, localAuthToken, silentError:true})
}

export function readAssistantOrderHistory(instance, signal, localAuthToken) {
    return request({ url: '/workflow/process/historyProcNodeList', method: 'get', params: { historicProcIns: instance }, signal, localAuthToken, silentError: true })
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
