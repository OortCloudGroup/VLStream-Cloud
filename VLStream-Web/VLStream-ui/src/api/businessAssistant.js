import request from '@/utils/request'
import { authManager } from '@/utils/auth'

const historyPath = '/vls/assistant/history'
export const listAssistantHistory = (page, signal) => request({
    url: historyPath, params: { page }, signal, silentError: true,
}).then(result => result.data)
export const loadAssistantHistory = (id, before, signal) => request({
    url: historyPath + '/' + encodeURIComponent(id), params: { before }, signal, silentError: true,
}).then(result => result.data)
export const saveAssistantTurn = (id, data) => request({
    url: historyPath + '/' + encodeURIComponent(id) + '/messages', method: 'post', data, silentError: true,
})
export const deleteAssistantHistory = id => request({
    url: historyPath + '/' + encodeURIComponent(id), method: 'delete', silentError: true,
})
export const readAssistantDelivery = (id, eventId, signal) => request({
    url: historyPath + '/' + encodeURIComponent(id) + '/events/' + encodeURIComponent(eventId) + '/delivery',
    signal, silentError: true,
}).then(result => result.data)

export function planAssistantTurn(data, signal) {
    return request({ url: '/vls/assistant/turn', method: 'post', data, signal, silentError: true })
}

// Older local servers expose the same authorized model through page-plan.
// The labels here are workflow entry points, never DOM selectors or API paths.
export function selectAssistantWorkflow(question, labels, previous, signal, visionProvider = false) {
    return request({url:'/vls/assistant/page-plan',method:'post',signal,silentError:true,data:{
        visionProvider, page:'业务助手工具目录。根据意图选一个入口；只问数据或方法选常规问答。用途不清用 ask 追问；多个条件不省略。',question,
        buttons:[...labels,'常规问答'],fields:[],replies:[],history:previous?[previous]:[],
    }})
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
