/*
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 * Created by: ChaoQun Lei
 * Updated by: ChaoQun Lei
 */

import axios from 'axios'
import { captureRequestIdentity } from '@/utils/sessionExpiry'
import { sessionValue } from '@/utils/requestIdentity.mjs'
import { getPlatformAccessToken, handleSessionFailureAsync } from '@/utils/request'
import { isMultiTenantMode } from '@/utils/platformSession'
const PLATFORM_APP_ID = import.meta.env.VITE_PLATFORM_APP_ID || ''
const PLATFORM_SECRET_KEY = import.meta.env.VITE_PLATFORM_SECRET_KEY || ''

const platformRequest = axios.create()
platformRequest.interceptors.request.use(config => {
  config.platformIdentityOnly = true
  return captureRequestIdentity(config)
})
platformRequest.interceptors.response.use(async response => {
  const sessionError = await handleSessionFailureAsync(response)
  return sessionError ? Promise.reject(sessionError) : response
}, async error => {
  if (axios.isCancel(error)) return Promise.reject(error)
  return Promise.reject(await handleSessionFailureAsync(error) || error)
})

function platformServiceUrl(service, path = '') {
  const base = String(import.meta.env.VITE_PLATFORM_API_BASE || '').replace(/\/$/, '')
  const normalizedService = String(service || '').replace(/^\/+|\/+$/g, '')
  const normalizedPath = String(path || '').replace(/^\/+/, '')
  return `${base}/bus/${normalizedService}${normalizedPath ? `/${normalizedPath}` : ''}`
}

function responseData(response) {
  const body = response?.data || {}
  if (body.code !== undefined && Number(body.code) !== 200) {
    throw new Error(body.msg || body.message || '平台接口请求失败')
  }
  return body.data ?? body
}

function platformHeaders(tenantId = '') {
  const accessToken = getPlatformAccessToken()
  const resolvedTenantId = tenantId || (isMultiTenantMode() ? sessionValue(['tenantId', 'tenant_id']) : '')
  return {
    Accept: 'application/json, text/plain, */*',
    requesttype: 'app',
    ...(accessToken ? { accesstoken: accessToken, Authorization: `Bearer ${accessToken}` } : {}),
    ...(PLATFORM_APP_ID ? { appid: PLATFORM_APP_ID } : {}),
    ...(PLATFORM_SECRET_KEY ? { secretkey: PLATFORM_SECRET_KEY } : {}),
    ...(resolvedTenantId ? { tenantid: resolvedTenantId } : {})
  }
}

/* * Get userinfo, VLS sub user . */
export async function getPlatformHeaderUser(tenantId = '') {
  const response = await platformRequest.post(
    platformServiceUrl('apaas-sso', 'sso/v1/getUserInfo'),
    { accessToken: getPlatformAccessToken() },
    { headers: platformHeaders(tenantId), timeout: 10000 }
  )
  const payload = responseData(response) || {}
  return payload.userInfo || payload.user || payload
}

export async function getPlatformAppModules(userId = '', tenantId = '') {
  const accessToken = getPlatformAccessToken()
  if (!accessToken) return []
  const response = await platformRequest.post(
    platformServiceUrl('apaas-admin-platform', 'client/module/list'),
    { accessToken, befrom: 3, homepageType: 1, pageNum: 1, pageSize: 999, uuid: userId },
    { headers: platformHeaders(tenantId), timeout: 10000 }
  )
  const payload = responseData(response) || {}
  const modules = payload.list || []
  const appUids = [...new Set(
    modules.flatMap(module => (module.app_list || []).map(app => app?.uid).filter(Boolean))
  )]
  if (!appUids.length) return []
  const statusResponse = await platformRequest.post(
    platformServiceUrl('apaas-admin-platform', 'client/getAppApplyStatusList'),
    { accessToken, uids: appUids },
    { headers: platformHeaders(tenantId), timeout: 10000 }
  )
  const accessibleApps = new Map(
    ((responseData(statusResponse) || {}).list || [])
      .filter(app => app?.uid)
      .map(app => [app.uid, app])
  )
  return modules
    .map(module => ({
      ...module,
      apps: (module.app_list || []).map(app => accessibleApps.get(app?.uid)).filter(Boolean)
    }))
    .filter(module => module.apps.length)
}

export async function getPlatformApps(userId = '') {
  const accessToken = getPlatformAccessToken()
  const response = await platformRequest.post(
    platformServiceUrl('apaas-admin-platform', 'client/module/mypclist'),
    { accessToken, uuid: userId, pageNum: 1, pageSize: 999 },
    { headers: platformHeaders(), timeout: 10000 }
  )
  const payload = responseData(response) || {}
  return (payload.list || []).flatMap(item => item.app_list || [])
}

export async function getPlatformAccounts(isMoreAccount = 0) {
  const response = await platformRequest.post(
    platformServiceUrl('apaas-sso', 'sso/v1/userAccountCenter'),
    { accessToken: getPlatformAccessToken(), is_more_account: isMoreAccount },
    { headers: platformHeaders(), timeout: 10000 }
  )
  return responseData(response) || []
}

export async function switchPlatformAccount(account) {
  const response = await platformRequest.post(
    platformServiceUrl('apaas-sso', 'sso/v1/login'),
    {
      accessToken: getPlatformAccessToken(),
      tenant_id: account?.user?.tenant?.tenant_id,
      user_id: account?.user?.user_id,
      indet_type: account?.type
    },
    { headers: platformHeaders(), timeout: 10000 }
  )
  return response?.data
}

export async function getPlatformTenant() {
  const tenantId = sessionValue(['tenantId', 'tenant_id'])
  const response = await platformRequest.post(
    platformServiceUrl('apaas-sso', 'sso/v1/getTenant'),
    { accessToken: getPlatformAccessToken(), tenant_id: tenantId },
    { headers: platformHeaders(), timeout: 10000 }
  )
  return responseData(response) || {}
}

export async function getPlatformUserTenants() {
  const response = await platformRequest.post(
    platformServiceUrl('apaas-sso', 'sso/v1/getUserTenants'),
    { accessToken: getPlatformAccessToken(), isUniqueId: 1 },
    { headers: platformHeaders(), timeout: 10000 }
  )
  const payload = responseData(response) || {}
  if (!Array.isArray(payload.list)) throw new Error('平台未返回组织列表')
  return payload.list
}

export async function getPlatformTenantDetail(tenantId) {
  const response = await platformRequest.post(
    platformServiceUrl('apaas-user', 'tenant/v1/info'),
    { accessToken: getPlatformAccessToken(), tenant_id: tenantId },
    { headers: platformHeaders(), timeout: 10000 }
  )
  return responseData(response) || {}
}

export async function verifyPlatformToken() {
  const response = await platformRequest.post(
    platformServiceUrl('apaas-sso', 'sso/v1/verifyToken'),
    { accessToken: getPlatformAccessToken() },
    { headers: platformHeaders(), timeout: 10000 }
  )
  return response?.data
}

export async function markPlatformMessagesRead() {
  const response = await platformRequest.post(
    platformServiceUrl('apaas-unified-msg', 'msg/v1/instatmsg/batchstatus'),
    { accessToken: getPlatformAccessToken(), status: 1 },
    { headers: platformHeaders(), timeout: 10000 }
  )
  return response?.data
}

export async function getPlatformMessageInfo(messageId) {
  const response = await platformRequest.get(
    platformServiceUrl('apaas-unified-msg', 'msg/v1/instatmsg/info'),
    {
      params: { accessToken: getPlatformAccessToken(), req_id: messageId },
      headers: platformHeaders(),
      timeout: 10000
    }
  )
  return responseData(response) || {}
}

export async function markPlatformMessageRead(messageId) {
  const response = await platformRequest.post(
    platformServiceUrl('apaas-unified-msg', 'msg/v1/instatmsg/status'),
    { accessToken: getPlatformAccessToken(), req_id: Number(messageId), status: 1 },
    { headers: platformHeaders(), timeout: 10000 }
  )
  return response?.data
}

export async function logoutPlatform() {
  const response = await platformRequest.post(
    platformServiceUrl('apaas-sso', 'sso/v1/logout'),
    { accessToken: getPlatformAccessToken() },
    { headers: platformHeaders(), timeout: 10000 }
  )
  return response?.data
}

/* * Get aPaaS in not . */
export async function getPlatformMessages(status = 0, page = 1, pageSize = 6) {
  const response = await platformRequest.get(
    platformServiceUrl('apaas-unified-msg', 'msg/v1/instatmsg/list'),
    {
      params: { accessToken: getPlatformAccessToken(), status, page, pageSize },
      headers: platformHeaders(),
      timeout: 10000
    }
  )
  const payload = responseData(response) || {}
  return {
    count: Number(payload.count || 0),
    total: Number(payload.total || payload.count || 0),
    list: (payload.list || []).map((item, index) => ({
      id: item.id || item.msg_id || index,
      title: item.msg_title || item.title || item.msg_content || item.content || '平台通知',
      content: item.msg_content || item.content || '',
      time: item.created_at || item.create_time || item.send_time || ''
    }))
  }
}

export async function getPlatformCurrentIndustry(userId, tenantId) {
  const response = await platformRequest.post(
    platformServiceUrl('apaas-sso', 'userSceneManage/v1/getLastIndustry'),
    { accessToken: getPlatformAccessToken(), tenant_id: tenantId, entity_id: userId },
    { headers: platformHeaders(), timeout: 10000 }
  )
  return responseData(response) || {}
}

export async function getPlatformIndustryList(tenantId) {
  const response = await platformRequest.post(
    platformServiceUrl('apaas-sso', 'userSceneManage/v1/getMyIndustryList'),
    { accessToken: getPlatformAccessToken(), tenant_id: tenantId },
    { headers: platformHeaders(), timeout: 10000 }
  )
  const payload = responseData(response) || {}
  return payload.list || payload
}

export async function savePlatformIndustry(item, type, tenantId) {
  const response = await platformRequest.post(
    platformServiceUrl('apaas-sso', 'userSceneManage/v1/saveLastIndustry'),
    {
      accessToken: getPlatformAccessToken(),
      industry_id: item?.industry_id,
      set_type: type,
      tenant_id: tenantId
    },
    { headers: platformHeaders(), timeout: 10000 }
  )
  return response?.data
}
