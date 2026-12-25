import { CanceledError } from 'axios'
import request from '@/utils/request'
import wvpRequest from '@/utils/wvpRequest'
import { authManager } from '@/utils/auth'
import { cloudData } from './cloudAi'

async function call(config, client = request, identity = authManager.getIdentitySnapshot()) {
  const check = () => {
    if (!authManager.isIdentityCurrent(identity)) throw new CanceledError('登录身份已变化')
  }
  check()
  const response = await client({
    ...config, silentError: true, localAuthToken: identity.token,
    transformRequest: [value => { check(); return value }, ...[].concat(client.defaults.transformRequest || [])]
  })
  check()
  return cloudData(response)
}

const ruleUrl = id => '/audio-monitor/rules/' + encodeURIComponent(id)
export const audioMonitor = {
  runtime: () => call({ url: '/audio-monitor/runtime' }),
  models: taskType => call({ url: '/audio-monitor/models', params: { taskType } }),
  algorithms: () => call({ url: '/audio-monitor/algorithms' }),
  async bindSource(selection) {
    const identity = authManager.getIdentitySnapshot()
    const grant = await call({ url: '/video/cloud-ai/grants', method: 'post', data: selection }, wvpRequest, identity)
    return call({ url: '/audio-monitor/sources', method: 'post', data: { token: grant.grantToken } }, request, identity)
  },
  rules: params => call({ url: '/audio-monitor/rules', params }),
  create: data => call({ url: '/audio-monitor/rules', method: 'post', data }),
  update: (id, data) => call({ url: ruleUrl(id), method: 'put', data }),
  toggle: ({ id, revision, enabled }) => call({
    url: ruleUrl(id) + '/enabled', method: 'put', data: { revision, enabled: !enabled }
  }),
  remove: id => call({ url: ruleUrl(id), method: 'delete' }),
  simulate(id, file, createEvent = true) {
    const data = new FormData()
    data.append('file', file)
    data.append('createEvent', String(createEvent))
    return call({
      url: ruleUrl(id) + '/simulate', method: 'post', data, timeout: 180000,
      headers: { 'Content-Type': 'multipart/form-data' }
    })
  },
  events: params => call({ url: '/audio-monitor/events', params }),
  event: id => call({ url: '/audio-monitor/events/' + encodeURIComponent(id) })
}
