/*
 * SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
 * SPDX-License-Identifier: MIT
 * Created by: ChaoQun Lei
 * Updated by: ChaoQun Lei
 */

/**
 * Model Hub
 * 1. , appname + redirect_uri
 * 2. successfully after redirect_uri?accessToken=xxx
 * 3. accessToken, after getUserInfo userinfo
 */

/**
 * 获取统一平台的基础 Origin（例如生产环境 https://workup.oortcloudsmart.com:2443 或测试环境 https://workup-dev.myoumuamua.com:6433）
 * 优先从环境变量 VITE_PLATFORM_LOGIN_URL 中提取 origin，解析异常或未配置时回退到 fallback
 *
 * @param {string} [fallback='https://workup.oortcloudsmart.com:2443'] 默认兜底平台基地址
 * @returns {string} 统一平台的基础 Origin 地址（不带末尾斜杠）
 */

import { notifyAssistantPlatformChange } from './assistantPlatformScope.mjs'
import { extractAuthCallbackParams, stripAuthCallbackParams } from '@/utils/authCallbackParams.mjs'
import { markOortCloudLogin, cancelOortCloudLoginIntent } from '@/utils/oortCloudLoginIntent.mjs'
export function getPlatformOrigin(fallback = 'https://workup.oortcloudsmart.com:2443') {
  const loginUrl = import.meta.env.VITE_PLATFORM_LOGIN_URL
  if (loginUrl) {
    try {
      return new URL(loginUrl, window.location.origin).origin
    } catch {
      // 忽略无效 URL 异常，回退至 fallback
    }
  }
  return fallback
}

const PLATFORM_BASE_URL = getPlatformOrigin()
const PLATFORM_LOGIN_URL = import.meta.env.VITE_PLATFORM_LOGIN_URL || `${PLATFORM_BASE_URL}/bus/apaas-web/loginPage/index.html`
const OORTCLOUD_MODEL_HUB_URL = import.meta.env.VITE_OORTCLOUD_MODEL_HUB_URL || 'https://vls.oortcloudsmart.com/zh/dashboard'
// 企业版订阅页。地址可被 VITE_OORTCODEX_PRICING_URL 覆盖；部署环境如配置了该变量需同步更新，
// 否则运行时仍会跳旧地址。accessToken 由 searchParams 追加，会自动排在 #hash 之前。
const OORTCODEX_PRICING_URL = import.meta.env.VITE_OORTCODEX_PRICING_URL || 'https://workup.oortcloudsmart.com:2443/bus/apaas-web/oortcodexweb/pricing/index.html#enterprise-subscription'
const APP_NAME = import.meta.env.VITE_PLATFORM_APP_NAME || 'VLStream'
const ACCESS_TOKEN_KEY = 'modelHubAccessToken'
const PENDING_PUBLISH_KEY = 'pendingPublishToModelHub'
const AUTH_PENDING_KEY = 'modelHubAuthPendingAt'
const RETURN_LOCATION_KEY = 'modelHubReturnLocation'
const AUTH_CALLBACK_PATH_KEY = 'modelHubAuthCallbackPath'
const AUTH_PENDING_MAX_AGE = 30 * 60 * 1000

const appPath = path => new URL(path, new URL(import.meta.env.BASE_URL, window.location.origin))

/* * Build */
export function buildModelHubLoginUrl(redirectUri) {
  let loginUrl = new URL(PLATFORM_LOGIN_URL, window.location.origin)
  const proxyTarget = import.meta.env.VITE_PLATFORM_PROXY_TARGET
  // The platform login page writes token and tenantId to its own browser storage.
  if (import.meta.env.DEV && proxyTarget && loginUrl.origin === window.location.origin) {
    loginUrl = new URL(loginUrl.pathname + loginUrl.search + loginUrl.hash, proxyTarget)
  }
  loginUrl.searchParams.set('appname', APP_NAME)
  loginUrl.searchParams.set('redirect_uri', redirectUri)
  if (!loginUrl.hash) loginUrl.hash = '/'
  return loginUrl.toString()
}

export function getModelHubRedirectUri() {
  return appPath('cloud-platform/callback').toString()
}

/* * ; algorithminfo, after Process */
export function startModelHubLogin(pendingPayload) {
  if (pendingPayload) {
    sessionStorage.setItem(PENDING_PUBLISH_KEY, JSON.stringify(pendingPayload))
  }
  sessionStorage.setItem(AUTH_PENDING_KEY, String(Date.now()))
  sessionStorage.setItem(
    RETURN_LOCATION_KEY,
    stripAuthCallbackParams(`${window.location.pathname}${window.location.search}${window.location.hash}`)
  )
  const redirectUri = getModelHubRedirectUri()
  sessionStorage.setItem(AUTH_CALLBACK_PATH_KEY, new URL(redirectUri).pathname)
  window.location.href = buildModelHubLoginUrl(redirectUri)
}

/* * userinfo ( ) */
export function getCloudPlatformUserPath() {
  return { path: '/cloud-platform', query: { tab: 'user' } }
}

function clearPendingModelHubAuth() {
  sessionStorage.removeItem(AUTH_PENDING_KEY)
  sessionStorage.removeItem(RETURN_LOCATION_KEY)
  sessionStorage.removeItem(AUTH_CALLBACK_PATH_KEY)
}

function getSafeReturnLocation() {
  const fallback = appPath('workspace').pathname
  const rawLocation = sessionStorage.getItem(RETURN_LOCATION_KEY)
  if (!rawLocation) {
    return fallback
  }

  try {
    const returnUrl = new URL(rawLocation, window.location.origin)
    const appBasePath = appPath('').pathname
    if (
      returnUrl.origin === window.location.origin &&
      returnUrl.pathname.startsWith(appBasePath)
    ) {
      return stripAuthCallbackParams(`${returnUrl.pathname}${returnUrl.search}${returnUrl.hash}`)
    }
  } catch {
    // ignore invalid or unsafe return location
  }
  return fallback
}

// Run before Vue Router reads the URL. A cloud callback never creates a VLS session.
export function capturePendingModelHubCallback() {
  const href = window.location.href
  const url = new URL(href)
  // Also recognize pending callbacks started before the dedicated path was introduced.
  const pendingPathMatches = url.pathname === sessionStorage.getItem(AUTH_CALLBACK_PATH_KEY)
  if (!pendingPathMatches && url.pathname !== new URL(getModelHubRedirectUri()).pathname) return null

  const pendingAt = Number(sessionStorage.getItem(AUTH_PENDING_KEY))
  const returnLocation = getSafeReturnLocation()
  clearPendingModelHubAuth()
  window.history.replaceState({}, '', returnLocation)

  const age = Date.now() - pendingAt
  if (!pendingPathMatches || !pendingAt || age < 0 || age > AUTH_PENDING_MAX_AGE || url.searchParams.has('error')) return null
  const { accessToken, tenantId } = extractAuthCallbackParams(href)
  if (!accessToken) return null
  if (tenantId) {
    sessionStorage.setItem('modelHubTenantId', tenantId)
    localStorage.setItem('modelHubTenantId', tenantId)
  }
  markOortCloudLogin({ accessToken, tenantId: tenantId || sessionStorage.getItem('modelHubTenantId') || localStorage.getItem('modelHubTenantId') || '', usesPlatformSession: false })
  saveModelHubAccessToken(accessToken)
  return accessToken
}

/* * from URL in Parse accessToken */
export function captureModelHubTokenFromUrl() {
  const href = window.location.href
  const { accessToken, tenantId } = extractAuthCallbackParams(href)
  window.history.replaceState({}, '', stripAuthCallbackParams(href))

  if (!accessToken) {
    return null
  }

  saveModelHubAccessToken(accessToken)
  if (tenantId) {
    sessionStorage.setItem('modelHubTenantId', tenantId)
    localStorage.setItem('modelHubTenantId', tenantId)
  }

  // parameter, , tab=user
  const cleanUrl = new URL('/bus/vls-ui/cloud-platform', window.location.origin)
  cleanUrl.searchParams.set('tab', 'user')
  window.history.replaceState({}, '', cleanUrl.toString())

  return accessToken
}

export function saveModelHubAccessToken(accessToken) {
  if (!accessToken) return
  sessionStorage.setItem(ACCESS_TOKEN_KEY, accessToken)
  localStorage.setItem(ACCESS_TOKEN_KEY, accessToken)
  notifyAssistantPlatformChange('modelHubAuthChanged')
}

export function getModelHubAccessToken() {
  return (
    localStorage.getItem(ACCESS_TOKEN_KEY) ||
    ''
  )
}

/* * only OortCloud , VLStream main will . */
export function clearModelHubAuth() {
  cancelOortCloudLoginIntent()
  ;[sessionStorage, localStorage].forEach((storage) => {
    storage.removeItem(ACCESS_TOKEN_KEY)
    storage.removeItem('modelHubTenantId')
  })
  sessionStorage.removeItem(PENDING_PUBLISH_KEY)
  clearPendingModelHubAuth()
  notifyAssistantPlatformChange('modelHubAuthChanged')
}

export function getPendingModelHubPublish() {
  try {
    const raw = sessionStorage.getItem(PENDING_PUBLISH_KEY)
    return raw ? JSON.parse(raw) : null
  } catch {
    return null
  }
}

export function clearPendingModelHubPublish() {
  sessionStorage.removeItem(PENDING_PUBLISH_KEY)
}

/* * Model Hub. Prefer the caller-provided platform token, then Model Hub auth. */
export function openOortCloudModelHub(platformAccessToken = '', destination = OORTCLOUD_MODEL_HUB_URL) {
  const targetUrl = new URL(destination)
  const accessToken = platformAccessToken || getModelHubAccessToken()
  if (accessToken) {
    targetUrl.searchParams.set('accessToken', accessToken)
  }
  window.open(targetUrl.toString(), '_blank', 'noopener,noreferrer')
}

export function openOortCodexPricing(platformAccessToken = '') {
  const targetUrl = new URL(OORTCODEX_PRICING_URL)
  const accessToken = platformAccessToken || getModelHubAccessToken()
  if (accessToken) {
    targetUrl.searchParams.set('accessToken', accessToken)
  }
  window.open(targetUrl.toString(), '_blank', 'noopener,noreferrer')
}
