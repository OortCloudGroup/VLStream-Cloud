import request from '@/utils/request'
import wvpRequest from '@/utils/wvpRequest'
import { authManager } from '@/utils/auth'
import { CanceledError } from 'axios'
const call = async (client, config) => {
  const identity = authManager.getIdentitySnapshot()
  const check = () => { if (!authManager.isIdentityCurrent(identity)) throw new CanceledError('登录身份已变化') }
  check()
  const result = await client({ ...config, localAuthToken: identity.token, silentError: true,
    transformRequest: [value => { check(); return value }, ...[].concat(client.defaults.transformRequest || [])] })
  check(); return result?.data ?? result
}
export const cloudDevice = {
  visionRules: () => call(request, { url: '/cloud-device/vision' }),
  saveVision: data => call(request, { url: '/cloud-device/vision', method: 'post', data }),
  changeVision: (row, data) => call(request, { url: '/cloud-device/vision/' + encodeURIComponent(row.id),
    method: 'put', data: { ...data, revision: row.revision } }),
  deleteVision: row => call(request, { url: '/cloud-device/vision/' + encodeURIComponent(row.id),
    method: 'delete', params: { revision: row.revision } }),
  cameras: () => call(request, { url: '/cloud-device/cameras' }),
  cameraDetails: (protocol, ids) => call(wvpRequest, {
    url: '/video/cloud-ai/devices/' + encodeURIComponent(protocol) + '/selected', params: { ids: ids.join(',') }
  }),
  addCameras: rows => call(request, { url: '/cloud-device/cameras', method: 'post',
    data: rows.map(({ protocol, id }) => ({ protocol, id: String(id) })) }),
  removeCamera: ({ protocol, id }) => call(request, {
    url: '/cloud-device/cameras/' + encodeURIComponent(protocol) + '/' + encodeURIComponent(id), method: 'delete'
  }),
  nodes: () => call(request, { url: '/cloud-device/nodes' }),
  environment: id => call(request, {
    url: '/cloud-device/nodes/' + encodeURIComponent(id) + '/environment', method: 'post', timeout: 240000
  }),
  models: nodeId => call(request, { url: '/cloud-device/models', params: { nodeId } }),
  list: params => call(request, { url: '/cloud-device/bindings', params }),
  events: params => call(request, { url: '/cloud-device/events', params }),
  event: id => call(request, { url: `/cloud-device/events/${encodeURIComponent(id)}` }),
  openPreview: data => call(wvpRequest, { url: '/video/cloud-ai/previews', method: 'post', data, timeout: 55000 }),
  renewPreview: (id, data) => call(wvpRequest, { url: '/video/cloud-ai/previews/' + encodeURIComponent(id), method: 'put', data }),
  closePreview: (id, data) => call(wvpRequest, { url: '/video/cloud-ai/previews/' + encodeURIComponent(id), method: 'delete', data }),
  latestEvent: (engine, id) => call(request, {
    url: '/cloud-device/' + (engine === 'vision' ? 'vision' : 'bindings') + '/' + encodeURIComponent(id) + '/latest-event'
  }),
  calibration: id => call(request, { url: `/cloud-device/bindings/${encodeURIComponent(id)}/calibration` }),
  setLineCrossing: (id, revision, lineCrossing) => call(request, {
    url: `/cloud-device/bindings/${encodeURIComponent(id)}/${lineCrossing?.zones?.length ? 'passage-rules' : 'line-crossing'}`,
    method: 'put',
    data: { revision, lineCrossing }
  }),
  setReviews: (revisions, review) => call(request, {
    url: '/cloud-device/bindings/review', method: 'put', data: { revisions, review }
  }),
  passageReport: day => call(request, { url: '/cloud-device/passage-report', params: { day } }),
  save: data => call(request, { url: '/cloud-device/bindings', method: 'post', data }),
  toggle: row => call(request, { url: `/cloud-device/bindings/${encodeURIComponent(row.id)}/enabled`, method: 'put', data: { revision: row.revision, enabled: !row.enabled } }),
  deleteBinding: row => call(request, { url: `/cloud-device/bindings/${encodeURIComponent(row.id)}`, method: 'delete', params: { revision: row.revision } }),
  samplePreview: (id, sample) => call(request, {
    url: '/cloud-device/flows/' + encodeURIComponent(id) + '/samples/' + encodeURIComponent(sample) + '/preview'
  }),
  samples: (id, params) => call(request, { url: '/cloud-device/flows/' + encodeURIComponent(id) + '/samples', params }),
  flows: params => call(request, { url: '/cloud-device/flows', params }),
  flowModels: (refresh = false, includePreset = false) => call(request, { url: '/cloud-device/flows/models', method: 'post', params: { refresh, includePreset }, timeout: 240000 }),
  flowCompute: () => call(request, { url: '/cloud-device/flows/compute' }),
  passageRules: modelId => call(request, { url: '/cloud-device/flows/models/' + encodeURIComponent(String(modelId)) + '/passage-rules' }),
  flowModelLabels: modelId => call(request, { url: '/cloud-device/flows/models/' + encodeURIComponent(String(modelId)) + '/labels' }),
  flowProviders: () => call(request, { url: '/cloud-device/flows/providers' }),
  saveFlow: data => call(request, { url: '/cloud-device/flows', method: 'post', data }),
  updateFlow: (id, data) => call(request, {
    url: '/cloud-device/flows/' + encodeURIComponent(id),
    method: 'put',
    data
  }),
  toggleFlow: row => call(request, {
    url: `/cloud-device/flows/${encodeURIComponent(row.id)}/enabled`,
    method: 'put',
    data: { revision: row.revision, enabled: !row.enabled }
  }),
  deleteFlow: row => call(request, {
    url: `/cloud-device/flows/${encodeURIComponent(row.id)}`,
    method: 'delete',
    params: { revision: row.revision }
  }),
  async bind(selection) {
    const identity = authManager.getIdentitySnapshot()
    const grant = await call(wvpRequest, { url: '/video/cloud-ai/grants', method: 'post', data: selection })
    if (!authManager.isIdentityCurrent(identity)) throw new CanceledError('登录身份已变化')
    return call(request, { url: '/cloud-device/sources', method: 'post', data: { token: grant.grantToken } })
  }
}
