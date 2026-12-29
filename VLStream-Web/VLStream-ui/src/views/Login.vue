<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<template>
  <div class="login-shell">
    <aside class="hero-pane" :aria-label="$tp('智能 AI 视频汇聚物联网平台')">
      <div class="hero-frame">
        <img class="hero-artwork" :src="loginHeroImg" alt="" />
        <div class="hero-scrim" aria-hidden="true"></div>
        <div class="hero-overlay">
          <div class="hero-brand" aria-label="VLStream Cloud">
            <span class="brand-mark" aria-hidden="true">
              <svg width="36" height="36" viewBox="0 0 40 40" fill="none" xmlns="http://www.w3.org/2000/svg">
                <circle cx="20" cy="20" r="18" fill="#FFFFFF" stroke="#FFFFFF" stroke-width="2" />
                <text x="20" y="25" text-anchor="middle" fill="#4086F5" font-family="Arial, sans-serif" font-size="14" font-weight="bold">VLS</text>
              </svg>
            </span>
            <span class="brand-title">VLStream Cloud</span>
          </div>

          <div class="hero-copy">
            <h2>{{ $tp('全域视频汇聚，智联云边视界') }}</h2>
            <p>{{ $tp('多协议接入 · 云边 AI 推理 · 物联网视觉管理') }}</p>
          </div>
        </div>
      </div>
    </aside>

    <main class="auth-pane">
      <header class="auth-topbar">
        <div class="mobile-brand" aria-label="VLStream Cloud">
          <span class="brand-mark" aria-hidden="true">
            <svg width="32" height="32" viewBox="0 0 40 40" fill="none" xmlns="http://www.w3.org/2000/svg">
              <circle cx="20" cy="20" r="18" fill="#FFFFFF" stroke="#4086F5" stroke-width="2" />
              <text x="20" y="25" text-anchor="middle" fill="#4086F5" font-family="Arial, sans-serif" font-size="14" font-weight="bold">VLS</text>
            </svg>
          </span>
          <span class="mobile-brand-title">VLStream Cloud</span>
        </div>
        <div class="login-locale-switcher">
          <LocalePicker class="login-locale-picker" variant="login" />
        </div>
      </header>

      <section class="auth-body">
        <div
          class="auth-content"
          :class="{
            'is-auth-error': authErrorActive && !loginSuccess,
            'is-auth-success': loginSuccess
          }"
        >
          <div
            ref="cameraAnchorRef"
            class="camera-anchor"
            :class="{ 'is-handed-off': cameraHandedOff }"
          >
            <LoginCameraEye
              :phase="cameraPhase"
              :user-text-length="loginForm.loginId.length"
              :error-pulse="cameraErrorPulse"
              :error-active="authErrorActive && !loginSuccess"
              :reduced-motion="isReducedMotion"
            />
          </div>

          <template v-if="tenantMode === 'single'">
            <div class="auth-header">
              <h1 class="auth-title">{{ $tp('欢迎回来') }}</h1>
              <p class="auth-subtitle">{{ $tp('登录您的工作空间') }}</p>
            </div>
            <div
              class="auth-form"
              :class="{ 'is-form-shake': formShakeActive && !isReducedMotion }"
              @pointerdown="completeScanImmediately"
              @focusin="completeScanImmediately"
            >
              <el-form
                ref="loginFormRef"
                :model="loginForm"
                :rules="loginRules"
                label-position="top"
                @submit.prevent="handleLogin"
              >
                <el-form-item
                  prop="loginId"
                  :label="$tp('用户名')"
                  :class="['scan-slot', slotScanClass(1)]"
                >
                  <div
                    class="scan-control-wrap"
                    :class="controlWrapClass('user')"
                  >
                    <el-input
                      v-model="loginForm.loginId"
                      autocomplete="username"
                      :disabled="loginSuccess"
                      :placeholder="$tp('请输入用户名')"
                      :prefix-icon="User"
                      size="large"
                      @focus="handleFieldFocus('user')"
                      @blur="handleFieldBlur('user')"
                      @input="handleCredentialInput"
                    />
                    <span class="optical-beam" aria-hidden="true"></span>
                    <span class="scan-reticle" aria-hidden="true"></span>
                  </div>
                </el-form-item>

                <el-form-item
                  prop="password"
                  :label="$tp('密码')"
                  :class="['scan-slot', slotScanClass(2)]"
                >
                  <div
                    ref="passwordWrapRef"
                    class="scan-control-wrap"
                    :class="controlWrapClass('password')"
                    @click.capture="handlePasswordWrapClick"
                  >
                    <el-input
                      v-model="loginForm.password"
                      autocomplete="current-password"
                      type="password"
                      :disabled="loginSuccess"
                      :placeholder="$tp('请输入密码')"
                      :prefix-icon="Lock"
                      size="large"
                      show-password
                      @focus="handleFieldFocus('password')"
                      @blur="handleFieldBlur('password')"
                      @input="handlePasswordInput"
                      @keyup.enter="handleLogin"
                    />
                    <span class="optical-beam" aria-hidden="true"></span>
                    <span class="scan-reticle" aria-hidden="true"></span>
                    <span
                      v-if="errorSweepActive && !isReducedMotion"
                      class="error-laser-sweep"
                      aria-hidden="true"
                    ></span>
                  </div>
                </el-form-item>

                <el-form-item :class="['scan-slot', 'scan-slot--action', slotScanClass(3)]">
                  <div
                    class="scan-control-wrap"
                    :class="controlWrapClass('submit')"
                  >
                    <el-button
                      type="primary"
                      size="large"
                      :loading="loginLoading"
                      :aria-disabled="loginSuccess ? 'true' : undefined"
                      class="auth-submit"
                      :class="{
                        'is-verifying': loginLoading,
                        'is-verified': loginSuccess
                      }"
                      @mouseenter="submitHovered = true"
                      @mouseleave="submitHovered = false"
                      @click="handleLogin"
                    >
                      <span v-if="loginSuccess" class="auth-submit-verified">
                        <svg class="auth-submit-check" viewBox="0 0 16 16" fill="none" aria-hidden="true">
                          <path d="M3.2 8.4L6.5 11.6L12.8 4.8" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" />
                        </svg>
                        <span>{{ $tp('验证通过') }}</span>
                      </span>
                      <span v-else>{{ loginLoading ? $tp('登录中...') : $tp('登录') }}</span>
                    </el-button>
                    <span class="optical-beam" aria-hidden="true"></span>
                    <span class="scan-reticle" aria-hidden="true"></span>
                  </div>
                </el-form-item>
              </el-form>
            </div>
          </template>

          <div
            v-else-if="tenantMode === 'multi'"
            class="portal-state portal-state--multi"
            @pointerdown="completeScanImmediately"
          >
            <div class="portal-head scan-slot" :class="slotScanClass(1)">
              <h1 class="auth-title">{{ $tp('请从应用平台进入') }}</h1>
              <p class="portal-desc">{{ $tp('当前服务已启用多租户模式，请从应用平台点击 VLStream 进入。') }}</p>
              <div v-if="platformLoginError" class="portal-alert" role="alert">
                <el-icon><WarningFilled /></el-icon>
                <span>{{ platformLoginError }}</span>
              </div>
              <span class="scan-reticle" aria-hidden="true"></span>
            </div>
            <div class="portal-action scan-slot scan-slot--action" :class="slotScanClass(3)">
              <el-button type="primary" size="large" class="auth-submit" @click="handlePlatformLogin">
                {{ $tp('前往应用平台') }}
              </el-button>
              <span class="scan-reticle" aria-hidden="true"></span>
            </div>
          </div>

          <div v-else-if="tenantMode === 'error'" class="portal-state portal-state--error" role="status">
            <div class="portal-icon-badge portal-icon-badge--danger" aria-hidden="true">
              <el-icon><WarningFilled /></el-icon>
            </div>
            <p class="portal-desc">{{ $tp('服务暂时不可用，请稍后重试') }}</p>
            <el-button type="primary" size="large" class="auth-submit" @click="initializeLogin">
              {{ $tp('重试') }}
            </el-button>
          </div>

          <div v-else class="portal-state portal-state--loading" role="status">
            <span class="login-spinner" aria-hidden="true"></span>
            <p class="portal-desc">{{ $tp('正在读取登录模式...') }}</p>
          </div>
        </div>
      </section>

      <footer class="auth-footer">
        <span>VLStream Cloud</span>
        <span class="footer-sep" aria-hidden="true"></span>
        <span>{{ $tp('智能 AI 视频汇聚物联网平台') }}</span>
      </footer>
    </main>
  </div>
</template>

<script setup>
import { translatePhrase as uiText } from '@/i18n'

import { computed, nextTick, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { Lock, User, WarningFilled } from '@element-plus/icons-vue'
import smCrypto from 'sm-crypto'
import { safeAuthReturnPath } from '@/utils/authRedirect.mjs'
import { isSessionExpiryError } from '@/utils/sessionExpiry'
import { AuthManager } from '@/utils/auth'
import { extractAuthCallbackParams, stripAuthCallbackParams } from '@/utils/authCallbackParams.mjs'
import { logSafeRequestError } from '@/utils/safeRequestError.mjs'
import { loginUser } from '@/api/auth'
import { lowPerformanceMode } from '@/composables/useLowPerformanceMode.mjs'
import { prefetchRouteTarget, runLoginScanTransition } from '@/utils/loginScanTransition.mjs'
import LocalePicker from '@/components/LocalePicker.vue'
import LoginCameraEye from '@/components/LoginCameraEye.vue'
import loginHeroImg from '@/assets/img/login-hero.jpg'

const router = useRouter()
const route = useRoute()
const authManager = new AuthManager()
const { sm2 } = smCrypto
const BLADE_AUTH_PUBLIC_KEY = import.meta.env.VITE_BLADE_AUTH_PUBLIC_KEY || '049787e408dea94acb3655acc5a7c7c7010bb9f140c84926c667ea616366082a118141c8dcb3e78a9d85d64fb765a250ff73448b18938f2219b94f782e28e1df64'
const SINGLE_TENANT_ID = '000000'
// form
const loginFormRef = ref()

// formdata
const loginForm = reactive({
  loginId: '',
  password: '',
  tenantId: SINGLE_TENANT_ID
})

//
const loginLoading = ref(false)
const loginSuccess = ref(false)
const cameraHandedOff = ref(false)
const cameraAnchorRef = ref(null)
const tenantMode = ref('loading')
const platformLoginError = ref('')
const authErrorActive = ref(false)
const errorAlerting = ref(false)
const formShakeActive = ref(false)
const errorSweepActive = ref(false)

// form
const loginRules = {
  loginId: [
    { required: true, message: '请输入用户名', trigger: 'blur' }
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    { min: 6, message: '密码长度至少6位', trigger: 'blur' }
  ]
}

// after configuration SM2 .
const encryptPassword = (password) => {
  return sm2.doEncrypt(password, BLADE_AUTH_PUBLIC_KEY, 0)
}

const handlePlatformLogin = () => {
  authManager.redirectToPlatformLogin(safeAuthReturnPath(route.query.redirect, import.meta.env.BASE_URL))
}

// 表单校验：Element Plus 的 validate() 校验失败时是 reject 而不是返回 false，
// 必须单独捕获，否则会落进下面请求失败的 catch 里被误报成“网络错误”。
const isLoginFormValid = async () => {
  try {
    await loginFormRef.value.validate()
    return true
  } catch {
    return false
  }
}

// 只有真正发出去并失败的请求才提示网络类错误，业务错误优先展示后端原文。
const resolveLoginErrorMessage = (error) => {
  const payload = error.response?.data || error.data
  const businessMessage = payload?.msg || payload?.message || (typeof payload === 'string' ? payload : '')
  if (businessMessage) return businessMessage
  if (error.code === 'ECONNABORTED' || error.code === 'ETIMEDOUT') return uiText('请求超时，请稍后重试')
  if (!error.response) return uiText('服务暂时不可用，请检查网络或稍后重试')
  const status = Number(error.response.status)
  if (status === 400 || status === 401) return uiText('账号或密码错误')
  if (status === 403) return uiText('账号无登录权限')
  if (status === 503) return uiText('服务暂时不可用，请稍后重试')
  if (status >= 500) return uiText('服务异常，请稍后重试')
  return error.message || uiText('登录失败')
}

// Process
// 同步占位：校验是异步的，仅靠 loginLoading 在 await 期间仍有空窗，
// 连续两次回车或回车+点击会重复提交。
let loginPending = false
let errorAlertTimer = 0
let formShakeTimer = 0
let errorSweepTimer = 0

const clearErrorFeedback = () => {
  authErrorActive.value = false
  errorAlerting.value = false
  if (errorAlertTimer) {
    window.clearTimeout(errorAlertTimer)
    errorAlertTimer = 0
  }
}

const triggerLoginErrorFeedback = () => {
  authErrorActive.value = true
  errorAlerting.value = true
  cameraErrorPulse.value += 1

  if (errorAlertTimer) window.clearTimeout(errorAlertTimer)
  errorAlertTimer = window.setTimeout(() => {
    errorAlerting.value = false
    errorAlertTimer = 0
  }, 1500)

  if (!isReducedMotion.value) {
    formShakeActive.value = false
    errorSweepActive.value = false
    window.requestAnimationFrame(() => {
      formShakeActive.value = true
      errorSweepActive.value = true
    })
    if (formShakeTimer) window.clearTimeout(formShakeTimer)
    formShakeTimer = window.setTimeout(() => {
      formShakeActive.value = false
      formShakeTimer = 0
    }, 420)
    if (errorSweepTimer) window.clearTimeout(errorSweepTimer)
    errorSweepTimer = window.setTimeout(() => {
      errorSweepActive.value = false
      errorSweepTimer = 0
    }, 560)
  }
}

const handleCredentialInput = () => {
  if (authErrorActive.value || errorAlerting.value) {
    clearErrorFeedback()
  }
}

const handlePasswordInput = () => {
  handleCredentialInput()
  syncPasswordVisibility()
}

const handleLogin = async () => {
  if (!loginFormRef.value || loginPending || loginSuccess.value) return
  loginPending = true

  try {
    if (!(await isLoginFormValid())) {
      triggerLoginErrorFeedback()
      return
    }

    clearErrorFeedback()
    loginLoading.value = true

    // Build SpringBlade parameter
    const loginData = {
      grantType: 'password',
      tenantId: SINGLE_TENANT_ID,
      account: loginForm.loginId,
      password: encryptPassword(loginForm.password)
    }

    // interface
    const response = await loginUser(loginData)

    if (response.code === 200) {
      const authInfo = response.data
      const userData = {
        ...authInfo,
        loginId: authInfo.account,
        userName: authInfo.userName || authInfo.account
      }

      // userinfo data
      authManager.invalidatePendingIdentity()
      await authManager.saveUserToLocal(userData)

      const targetPath = safeAuthReturnPath(route.query.redirect, import.meta.env.BASE_URL)
      loginLoading.value = false
      loginSuccess.value = true

      // Ensure the emerald camera and verified checkmark button paint crisply before the laser curtain sweeps down.
      await nextTick()
      await new Promise((resolve) => window.requestAnimationFrame(() => window.requestAnimationFrame(resolve)))

      const prefetchPromise = prefetchRouteTarget(router, targetPath)
      const lockDelayMs = isReducedMotion.value ? 180 : 220
      await Promise.all([
        prefetchPromise,
        new Promise((resolve) => window.setTimeout(resolve, lockDelayMs))
      ])

      const camEl = cameraAnchorRef.value?.querySelector('.camera-eye-svg') || cameraAnchorRef.value
      const rect = camEl?.getBoundingClientRect()
      const originRect = rect ? { left: rect.left, top: rect.top, width: rect.width, height: rect.height } : null

      if (!isReducedMotion.value) {
        cameraHandedOff.value = true
      }

      await runLoginScanTransition({
        originRect,
        reducedMotion: isReducedMotion.value,
        navigate: () => router.replace(targetPath)
      })

    } else {
      const errMsg = response.msg || uiText('账号或密码错误')
      triggerLoginErrorFeedback()
      ElMessage.error(errMsg)
    }

  } catch (error) {
    if (isSessionExpiryError(error)) return
    loginSuccess.value = false
    cameraHandedOff.value = false
    const errMsg = resolveLoginErrorMessage(error)
    triggerLoginErrorFeedback()
    logSafeRequestError('登录失败', error)
    ElMessage.error(uiText('登录失败: ') + errMsg)
  } finally {
    loginLoading.value = false
    if (!loginSuccess.value) {
      loginPending = false
    }
  }
}

// pageLoad whether already
const initializeLogin = async () => {
  tenantMode.value = 'loading'
  const callbackHref = window.location.href
  const { accessToken: token } = extractAuthCallbackParams(callbackHref)
  authManager.cleanUrlToken()
  const cleanRoute = router.resolve(stripAuthCallbackParams(route.fullPath))
  if (cleanRoute.fullPath !== route.fullPath) {
    await router.replace({ path: cleanRoute.path, query: cleanRoute.query, hash: cleanRoute.hash })
  }
  try {
    tenantMode.value = await authManager.getTenantMode()
  } catch (error) {
    logSafeRequestError('获取租户模式失败', error)
    tenantMode.value = 'error'
    return
  }
  if (route.query.platformCallbackError === '1') platformLoginError.value = '平台登录凭证校验失败，请返回统一平台重新进入。'

  if (token) {
    try {
      const userInfo = await authManager.checkUrlToken(callbackHref)
      if (userInfo) {
        const redirect = safeAuthReturnPath(route.query.redirect, import.meta.env.BASE_URL)
        await router.replace(redirect)
        return
      }
      if (tenantMode.value === 'multi') {
        platformLoginError.value = '平台登录凭证校验失败，请返回统一平台重新进入。'
      }
    } catch (error) {
      logSafeRequestError('平台回调校验失败', error)
      platformLoginError.value = '平台登录失败，请重新授权或稍后重试'
    }
  }

  if (tenantMode.value === 'multi') {
    return
  }

  // token
  const localToken = authManager.getCurrentToken()
  if (localToken) {
    try {
      const userInfo = await authManager.checkLocalToken()
      if (userInfo) {
        await router.replace(safeAuthReturnPath(route.query.redirect, import.meta.env.BASE_URL))
        return
      }
    } catch (error) {
      logSafeRequestError('本地会话验证失败', error)
    }
  }
}
const prefersReducedMotion = ref(false)
const scanStage = ref(0)
const focusedField = ref('')
const passwordVisible = ref(false)
const passwordWrapRef = ref(null)
const submitHovered = ref(false)
const cameraErrorPulse = ref(0)

let scanTimers = []
let blurTimer = 0
let motionMediaQuery = null

const isReducedMotion = computed(() => prefersReducedMotion.value || lowPerformanceMode.value)

const clearScanTimers = () => {
  scanTimers.forEach((timerId) => window.clearTimeout(timerId))
  scanTimers = []
}

const completeScanImmediately = () => {
  clearScanTimers()
  if (scanStage.value !== 4) {
    scanStage.value = 4
  }
}

const startIntroScan = (mode) => {
  clearScanTimers()
  if (mode === 'loading') {
    scanStage.value = 0
    return
  }
  if (isReducedMotion.value || mode === 'error') {
    scanStage.value = 4
    return
  }
  scanStage.value = 0
  if (mode === 'single') {
    scanTimers.push(window.setTimeout(() => { scanStage.value = 1 }, 90))
    scanTimers.push(window.setTimeout(() => { scanStage.value = 2 }, 470))
    scanTimers.push(window.setTimeout(() => { scanStage.value = 3 }, 850))
    scanTimers.push(window.setTimeout(() => { scanStage.value = 4 }, 1260))
  } else if (mode === 'multi') {
    scanTimers.push(window.setTimeout(() => { scanStage.value = 1 }, 90))
    scanTimers.push(window.setTimeout(() => { scanStage.value = 3 }, 480))
    scanTimers.push(window.setTimeout(() => { scanStage.value = 4 }, 880))
  } else {
    scanStage.value = 4
  }
}

const syncPasswordVisibility = async () => {
  await nextTick()
  const input = passwordWrapRef.value?.querySelector('input')
  if (input) {
    passwordVisible.value = input.type === 'text'
  }
  window.requestAnimationFrame(() => {
    const delayedInput = passwordWrapRef.value?.querySelector('input')
    if (delayedInput) {
      passwordVisible.value = delayedInput.type === 'text'
    }
  })
}

let targetPrefetched = false
const warmWorkspaceTarget = () => {
  if (targetPrefetched || tenantMode.value !== 'single') return
  targetPrefetched = true
  const targetPath = safeAuthReturnPath(route.query.redirect, import.meta.env.BASE_URL)
  prefetchRouteTarget(router, targetPath)
}

const handleFieldFocus = (field) => {
  completeScanImmediately()
  if (blurTimer) {
    window.clearTimeout(blurTimer)
    blurTimer = 0
  }
  focusedField.value = field
  if (field === 'password') {
    syncPasswordVisibility()
    warmWorkspaceTarget()
  }
}

const handleFieldBlur = (field) => {
  if (blurTimer) {
    window.clearTimeout(blurTimer)
  }
  blurTimer = window.setTimeout(() => {
    blurTimer = 0
    if (field === 'password' && passwordWrapRef.value?.contains(document.activeElement)) {
      syncPasswordVisibility()
      return
    }
    if (focusedField.value === field) {
      focusedField.value = ''
      if (field === 'password') {
        passwordVisible.value = false
      }
    }
  }, 45)
}

const handlePasswordWrapClick = () => {
  completeScanImmediately()
  if (blurTimer) {
    window.clearTimeout(blurTimer)
    blurTimer = 0
  }
  focusedField.value = 'password'
  syncPasswordVisibility()
}

const slotScanClass = (slotIndex) => {
  if (isReducedMotion.value || scanStage.value >= 4 || scanStage.value > slotIndex) {
    return 'is-scan-done'
  }
  if (scanStage.value === slotIndex) {
    return 'is-scan-active'
  }
  return 'is-scan-pending'
}

const cameraPhase = computed(() => {
  if (loginSuccess.value) return 'success'
  if (tenantMode.value === 'loading') return 'loading'
  if (tenantMode.value === 'error') return 'error'
  if (loginLoading.value) return 'submitting'
  if (errorAlerting.value) return 'error'
  if (scanStage.value === 1) return 'scan-1'
  if (scanStage.value === 2) return 'scan-2'
  if (scanStage.value === 3) return 'scan-3'
  if (focusedField.value === 'password') {
    return passwordVisible.value ? 'peek-password' : 'focus-password'
  }
  if (focusedField.value === 'user') return 'focus-user'
  if (submitHovered.value && tenantMode.value === 'single') return 'focus-submit'
  return 'idle'
})

const controlWrapClass = (slot) => {
  if (slot === 'submit') {
    return {
      'is-beam-active': (loginLoading.value || loginSuccess.value) && !isReducedMotion.value,
      'is-beam-success': loginSuccess.value,
      'is-beam-verifying': loginLoading.value
    }
  }
  const isFocused = focusedField.value === slot
  const isPasswordError = slot === 'password' && authErrorActive.value && !loginSuccess.value
  return {
    'is-beam-active': (isFocused || isPasswordError) && !loginSuccess.value && !isReducedMotion.value,
    'is-beam-privacy': slot === 'password' && isFocused && !passwordVisible.value && !authErrorActive.value,
    'is-beam-error': isPasswordError,
    'is-field-error-glow': isPasswordError
  }
}

const handleMotionPreferenceChange = (event) => {
  prefersReducedMotion.value = Boolean(event.matches)
  if (isReducedMotion.value) {
    completeScanImmediately()
  }
}

watch(tenantMode, (mode) => {
  startIntroScan(mode)
}, { immediate: true })

onMounted(() => {
  if (typeof window !== 'undefined' && typeof window.matchMedia === 'function') {
    motionMediaQuery = window.matchMedia('(prefers-reduced-motion: reduce)')
    prefersReducedMotion.value = motionMediaQuery.matches
    if (typeof motionMediaQuery.addEventListener === 'function') {
      motionMediaQuery.addEventListener('change', handleMotionPreferenceChange)
    } else if (typeof motionMediaQuery.addListener === 'function') {
      motionMediaQuery.addListener(handleMotionPreferenceChange)
    }
    if (isReducedMotion.value) {
      completeScanImmediately()
    }
  }
  initializeLogin()
})

onBeforeUnmount(() => {
  clearScanTimers()
  if (blurTimer) {
    window.clearTimeout(blurTimer)
    blurTimer = 0
  }
  if (errorAlertTimer) {
    window.clearTimeout(errorAlertTimer)
    errorAlertTimer = 0
  }
  if (formShakeTimer) {
    window.clearTimeout(formShakeTimer)
    formShakeTimer = 0
  }
  if (errorSweepTimer) {
    window.clearTimeout(errorSweepTimer)
    errorSweepTimer = 0
  }
  if (motionMediaQuery) {
    if (typeof motionMediaQuery.removeEventListener === 'function') {
      motionMediaQuery.removeEventListener('change', handleMotionPreferenceChange)
    } else if (typeof motionMediaQuery.removeListener === 'function') {
      motionMediaQuery.removeListener(handleMotionPreferenceChange)
    }
    motionMediaQuery = null
  }
})
</script>

<style scoped>
.login-shell {
  box-sizing: border-box;
  display: grid;
  grid-template-columns: minmax(0, 1.18fr) minmax(420px, 0.82fr);
  width: 100%;
  height: 100vh;
  height: 100svh;
  min-height: 600px;
  background: var(--vls-surface, #FFFFFF);
  color: var(--el-text-color-primary, #1F2329);
  overflow: hidden;
}

.hero-pane {
  box-sizing: border-box;
  min-width: 0;
  min-height: 0;
  padding: 16px 0 16px 16px;
}

.hero-frame {
  position: relative;
  width: 100%;
  height: 100%;
  border-radius: 24px;
  overflow: hidden;
  background: linear-gradient(150deg, #4086F5 0%, #1F55D0 58%, #153896 100%);
  box-shadow: 0 24px 60px -24px rgba(24, 62, 152, 0.38);
}

.hero-artwork {
  position: absolute;
  inset: 0;
  width: 100%;
  height: 100%;
  object-fit: cover;
  object-position: 52% 48%;
  display: block;
  user-select: none;
  pointer-events: none;
}

.hero-scrim {
  position: absolute;
  inset: 0;
  z-index: 1;
  background:
    linear-gradient(180deg, rgba(16, 42, 108, 0.24) 0%, rgba(16, 42, 108, 0) 24%),
    linear-gradient(0deg, rgba(11, 29, 82, 0.56) 0%, rgba(14, 38, 98, 0.16) 30%, rgba(14, 38, 98, 0) 52%);
  pointer-events: none;
}

.hero-overlay {
  position: relative;
  z-index: 2;
  box-sizing: border-box;
  height: 100%;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  padding: clamp(28px, 4.2vh, 44px) clamp(28px, 3.6vw, 48px);
  color: #FFFFFF;
  text-align: start;
}

.hero-brand {
  display: inline-flex;
  align-items: center;
  gap: 11px;
  align-self: flex-start;
  user-select: none;
}

.brand-mark {
  display: flex;
  align-items: center;
  justify-content: center;
  flex-shrink: 0;
}

.brand-title {
  color: #FFFFFF;
  font-size: 20px;
  font-weight: 600;
  letter-spacing: -0.2px;
  white-space: nowrap;
  text-shadow: 0 2px 10px rgba(13, 35, 92, 0.28);
}

.hero-copy {
  max-width: 460px;
}

.hero-copy h2 {
  margin: 0 0 10px;
  color: #FFFFFF;
  font-size: clamp(26px, 2.25vw, 34px);
  font-weight: 600;
  letter-spacing: 0.2px;
  line-height: 1.28;
  text-shadow: 0 2px 16px rgba(13, 35, 92, 0.34);
}

.hero-copy p {
  margin: 0;
  color: rgba(255, 255, 255, 0.88);
  font-size: clamp(13px, 1vw, 15px);
  line-height: 1.65;
  text-shadow: 0 1px 10px rgba(13, 35, 92, 0.28);
}

.auth-pane {
  box-sizing: border-box;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  justify-content: space-between;
  padding: clamp(20px, 3vh, 32px) clamp(28px, 4vw, 56px);
  background: var(--vls-surface, #FFFFFF);
}

.auth-topbar {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 16px;
}

.mobile-brand {
  display: none;
  align-items: center;
  gap: 9px;
  user-select: none;
}

.mobile-brand-title {
  color: var(--el-color-primary, #4086F5);
  font-size: 18px;
  font-weight: 600;
  letter-spacing: -0.2px;
  white-space: nowrap;
}

.login-locale-switcher {
  width: 168px;
  flex-shrink: 0;
}

.login-locale-switcher :deep(.locale-picker-trigger) {
  height: 36px;
  border-radius: 10px;
  background: var(--el-fill-color-light, #F6F8FB);
  color: var(--el-text-color-regular, #303133);
  box-shadow: inset 0 0 0 1px var(--el-border-color-light, #E4E7ED);
}

.login-locale-switcher :deep(.locale-picker-trigger:hover),
.login-locale-switcher :deep(.locale-picker-trigger.is-open) {
  background: #FFFFFF;
  color: var(--el-color-primary, #4086F5);
  box-shadow: inset 0 0 0 1px var(--el-color-primary-light-5, #A0C2FA), var(--vls-ring, 0 0 0 3px rgba(64, 134, 245, 0.16));
}

.auth-body {
  flex: 1 0 auto;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  padding: clamp(16px, 3vh, 32px) 0;
}

.auth-content {
  width: 100%;
  max-width: 380px;
  animation: login-enter 0.45s cubic-bezier(0.2, 0, 0, 1) both;
}

.auth-header {
  position: relative;
  z-index: 5;
  margin-bottom: 18px;
  text-align: center;
}

.camera-anchor.is-handed-off {
  visibility: hidden;
}

.auth-form.is-form-shake {
  animation: vls-form-error-shake 0.38s cubic-bezier(0.36, 0.07, 0.19, 0.97) both;
}

.auth-title {
  margin: 0 0 8px;
  color: var(--el-text-color-primary, #1F2329);
  font-size: 28px;
  font-weight: 600;
  letter-spacing: -0.4px;
  line-height: 1.28;
}

.auth-subtitle {
  margin: 0;
  color: var(--el-text-color-secondary, #606266);
  font-size: 14px;
  line-height: 1.6;
}

.scan-slot {
  position: relative;
}

.scan-control-wrap {
  position: relative;
  width: 100%;
  border-radius: 12px;
}

.optical-beam {
  position: absolute;
  inset: -1.5px;
  border-radius: 13.5px;
  padding: 1.5px;
  pointer-events: none;
  opacity: 0;
  z-index: 2;
  --vls-beam-c1: rgba(64, 134, 245, 0);
  --vls-beam-c2: #4086F5;
  --vls-beam-c3: #38BDF8;
  background: conic-gradient(
    from var(--vls-beam-angle),
    transparent 0deg 250deg,
    var(--vls-beam-c1) 268deg,
    var(--vls-beam-c2) 308deg,
    var(--vls-beam-c3) 340deg,
    transparent 360deg
  );
  -webkit-mask:
    linear-gradient(#fff 0 0) content-box,
    linear-gradient(#fff 0 0);
  -webkit-mask-composite: xor;
  mask-composite: exclude;
  transition: opacity 0.22s ease;
}

.scan-control-wrap.is-beam-active .optical-beam {
  opacity: 1;
  animation: vls-optical-beam-spin 2.4s linear infinite;
}

.scan-control-wrap.is-beam-privacy .optical-beam {
  --vls-beam-c2: #F59E0B;
  --vls-beam-c3: #FCD34D;
}

.scan-control-wrap.is-beam-error .optical-beam {
  --vls-beam-c2: #EF4444;
  --vls-beam-c3: #FCA5A5;
  animation-duration: 1.45s;
}

.scan-control-wrap.is-beam-verifying .optical-beam {
  --vls-beam-c2: #4086F5;
  --vls-beam-c3: #7DD3FC;
  animation-duration: 1.15s;
}

.scan-control-wrap.is-beam-success .optical-beam {
  --vls-beam-c2: #10B981;
  --vls-beam-c3: #6EE7B7;
  animation-duration: 1.1s;
}

.error-laser-sweep {
  position: absolute;
  inset: 0;
  border-radius: 12px;
  overflow: hidden;
  pointer-events: none;
  z-index: 3;
}

.error-laser-sweep::after {
  content: '';
  position: absolute;
  top: 0;
  bottom: 0;
  width: 34%;
  left: -36%;
  background: linear-gradient(90deg, transparent 0%, rgba(239, 68, 68, 0.24) 48%, rgba(248, 113, 113, 0.45) 54%, transparent 100%);
  animation: vls-error-field-sweep 0.52s cubic-bezier(0.22, 1, 0.36, 1) forwards;
}

.scan-reticle {
  position: absolute;
  inset: -4px;
  border-radius: 14px;
  pointer-events: none;
  opacity: 0;
  z-index: 3;
  background:
    linear-gradient(#4086F5, #4086F5) 0 0 / 12px 2px no-repeat,
    linear-gradient(#4086F5, #4086F5) 0 0 / 2px 12px no-repeat,
    linear-gradient(#4086F5, #4086F5) 100% 0 / 12px 2px no-repeat,
    linear-gradient(#4086F5, #4086F5) 100% 0 / 2px 12px no-repeat,
    linear-gradient(#4086F5, #4086F5) 0 100% / 12px 2px no-repeat,
    linear-gradient(#4086F5, #4086F5) 0 100% / 2px 12px no-repeat,
    linear-gradient(#4086F5, #4086F5) 100% 100% / 12px 2px no-repeat,
    linear-gradient(#4086F5, #4086F5) 100% 100% / 2px 12px no-repeat;
}

.scan-reticle::after {
  content: '';
  position: absolute;
  left: 4px;
  right: 4px;
  top: 0;
  height: 2px;
  border-radius: 999px;
  background: linear-gradient(90deg, transparent 0%, #60A5FA 22%, #38BDF8 50%, #60A5FA 78%, transparent 100%);
  box-shadow: 0 0 10px rgba(56, 189, 248, 0.72);
  opacity: 0;
}

.scan-slot.is-scan-pending {
  opacity: 0.06;
  transform: translateY(6px);
  transition: opacity 0.2s ease, transform 0.2s ease;
}

.scan-slot.is-scan-active {
  opacity: 1;
  transform: translateY(0);
}

.scan-slot.is-scan-active :deep(.el-form-item__label),
.scan-slot.is-scan-active :deep(.el-input),
.scan-slot.is-scan-active :deep(.el-button),
.scan-slot.is-scan-active > .auth-title,
.scan-slot.is-scan-active > .portal-desc {
  animation: vls-field-materialize 0.34s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.scan-slot.is-scan-active .scan-reticle {
  animation: vls-reticle-lock 0.38s cubic-bezier(0.22, 1, 0.36, 1) both;
}

.scan-slot.is-scan-active .scan-reticle::after {
  animation: vls-laser-sweep 0.36s linear both;
}

.scan-slot.is-scan-done {
  opacity: 1;
  transform: none;
  clip-path: none;
  overflow: visible;
  transition: opacity 0.22s ease, transform 0.22s ease;
}

.scan-slot.is-scan-done :deep(.el-form-item__content) {
  overflow: visible;
}

.scan-slot.is-scan-done .scan-reticle {
  opacity: 0;
  transition: opacity 0.16s ease;
}

.auth-form :deep(.el-form-item) {
  margin-bottom: 20px;
}

.auth-form :deep(.el-form-item__label) {
  font-size: 13px;
  font-weight: 500;
  color: var(--el-text-color-regular, #303133);
  margin-bottom: 8px;
  line-height: 20px;
}

.auth-form :deep(.el-form-item__label::before) {
  display: none;
}

.auth-form :deep(.el-form-item:last-child) {
  margin: 28px 0 0;
}

.auth-pane .auth-form :deep(.el-input) {
  height: 48px;
}

.auth-pane .auth-form :deep(.el-input__wrapper) {
  min-height: 48px;
  height: 48px;
  box-sizing: border-box;
  padding: 4px 14px;
  border-radius: 12px;
  background: var(--el-fill-color-light, #F6F8FB);
  border: 1px solid transparent;
  box-shadow: inset 0 0 0 1px var(--el-border-color-light, #E4E7ED) !important;
  transition: background-color 0.18s ease, box-shadow 0.18s ease;
}

.auth-pane .auth-form :deep(.el-input__wrapper:hover) {
  background: #FFFFFF;
  box-shadow: inset 0 0 0 1px var(--el-color-primary-light-5, #A0C2FA) !important;
}

.auth-pane .auth-form :deep(.el-input__wrapper.is-focus) {
  background: #FFFFFF;
  box-shadow: inset 0 0 0 1px var(--el-color-primary, #4086F5), var(--vls-ring, 0 0 0 3px rgba(64, 134, 245, 0.16)) !important;
}

.auth-pane .auth-form :deep(.el-input__prefix-inner) {
  color: var(--el-text-color-placeholder, #8A8F99);
  font-size: 16px;
  transition: color 0.18s ease;
}

.auth-pane .auth-form :deep(.el-input__wrapper.is-focus .el-input__prefix-inner) {
  color: var(--el-color-primary, #4086F5);
}

.auth-pane .auth-form .scan-control-wrap.is-beam-privacy :deep(.el-input__wrapper.is-focus) {
  background: #FFFDF8;
  box-shadow: inset 0 0 0 1px rgba(245, 158, 11, 0.72), 0 0 0 3px rgba(245, 158, 11, 0.14) !important;
}

.auth-pane .auth-form .scan-control-wrap.is-beam-privacy :deep(.el-input__wrapper.is-focus .el-input__prefix-inner) {
  color: #D97706;
}

.auth-pane .auth-form .scan-control-wrap.is-field-error-glow :deep(.el-input__wrapper),
.auth-pane .auth-form .scan-control-wrap.is-field-error-glow :deep(.el-input__wrapper:hover),
.auth-pane .auth-form .scan-control-wrap.is-field-error-glow :deep(.el-input__wrapper.is-focus) {
  background: #FFF8F8;
  box-shadow: inset 0 0 0 1.5px rgba(239, 68, 68, 0.85), 0 0 0 3.5px rgba(239, 68, 68, 0.15) !important;
}

.auth-pane .auth-form .scan-control-wrap.is-field-error-glow :deep(.el-input__prefix-inner) {
  color: #EF4444;
}

.auth-pane .auth-form :deep(.el-input__inner) {
  color: var(--el-text-color-primary, #1F2329);
  font-size: 14px;
  background: transparent;
}

.auth-pane .auth-form :deep(.el-input__inner::placeholder) {
  color: var(--el-text-color-placeholder, #8A8F99);
  font-size: 13px;
}

.auth-pane .auth-form :deep(input:-webkit-autofill) {
  -webkit-box-shadow: 0 0 0 1000px #F6F8FB inset;
  -webkit-text-fill-color: #1F2329;
  border-radius: 10px;
}

.login-shell .auth-pane .el-button.auth-submit {
  position: relative;
  overflow: hidden;
  width: 100%;
  height: 48px;
  border: 0;
  border-radius: 12px;
  background: var(--el-color-primary, #4086F5) !important;
  background-image: linear-gradient(180deg, rgba(255, 255, 255, 0.1), rgba(255, 255, 255, 0)) !important;
  color: #FFFFFF !important;
  font-size: 15px;
  font-weight: 500;
  box-shadow: 0 2px 6px rgba(64, 134, 245, 0.24), 0 10px 22px -8px rgba(64, 134, 245, 0.42);
  transition: background-color 0.24s ease, box-shadow 0.24s ease, transform 0.18s ease;
}

.login-shell .auth-pane .el-button.auth-submit::after {
  content: '';
  position: absolute;
  top: 0;
  bottom: 0;
  left: -70%;
  width: 56%;
  pointer-events: none;
  background: linear-gradient(105deg, transparent 0%, rgba(255, 255, 255, 0.28) 50%, transparent 100%);
  transform: skewX(-18deg);
  transition: left 0.56s cubic-bezier(0.22, 1, 0.36, 1);
}

.login-shell .auth-pane .el-button.auth-submit:hover::after {
  left: 125%;
}

.login-shell .auth-pane .el-button.auth-submit:hover {
  background-color: var(--el-color-primary-dark-2, #336BC4) !important;
  box-shadow: 0 4px 10px rgba(64, 134, 245, 0.28), 0 12px 24px -8px rgba(64, 134, 245, 0.48);
  transform: translateY(-1px);
}

.login-shell .auth-pane .el-button.auth-submit:active {
  transform: translateY(0) scale(0.99);
}

.login-shell .auth-pane .el-button.auth-submit.is-verified,
.login-shell .auth-pane .el-button.el-button--primary.auth-submit.is-verified,
.login-shell .auth-pane .el-button.el-button--primary.auth-submit.is-verified:hover,
.login-shell .auth-pane .el-button.el-button--primary.auth-submit.is-verified:focus {
  pointer-events: none;
  background-color: #10B981 !important;
  background-image: linear-gradient(180deg, #10B981 0%, #059669 100%) !important;
  box-shadow: 0 4px 14px rgba(16, 185, 129, 0.36), 0 12px 26px -8px rgba(16, 185, 129, 0.56);
  opacity: 1 !important;
  transform: none;
  transition: background-color 0.12s ease, box-shadow 0.12s ease;
}

.auth-submit-verified {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
}

.auth-submit-check {
  width: 16px;
  height: 16px;
  flex-shrink: 0;
  animation: vls-submit-check-pop 0.18s cubic-bezier(0.22, 1.25, 0.36, 1) forwards;
}

.login-shell .auth-pane .el-button.auth-submit:focus-visible {
  outline: 2px solid var(--el-color-primary, #4086F5);
  outline-offset: 3px;
}

.portal-state {
  display: flex;
  flex-direction: column;
  align-items: center;
  text-align: center;
}

.portal-head,
.portal-action {
  position: relative;
  width: 100%;
}

.portal-head .scan-reticle {
  inset: -6px -10px;
}

.portal-state--loading {
  align-items: center;
  text-align: center;
  padding: 28px 0;
  gap: 16px;
}

.portal-icon-badge {
  display: grid;
  place-items: center;
  width: 48px;
  height: 48px;
  margin-bottom: 20px;
  border-radius: 14px;
  background: var(--el-color-primary-hb, #ECF3FE);
  color: var(--el-color-primary, #4086F5);
  font-size: 22px;
}

.portal-icon-badge--danger {
  background: var(--el-color-danger-light-9, #FDECEC);
  color: var(--el-color-danger, #EF4444);
}

.portal-desc {
  margin: 0 0 26px;
  color: var(--el-text-color-secondary, #606266);
  font-size: 14px;
  line-height: 1.75;
}

.portal-state--loading .portal-desc {
  margin: 0;
}

.portal-alert {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  box-sizing: border-box;
  width: 100%;
  margin: -6px 0 24px;
  padding: 11px 14px;
  border-radius: 10px;
  border: 1px solid rgba(239, 68, 68, 0.18);
  background: var(--el-color-danger-light-9, #FDECEC);
  color: var(--el-color-danger, #EF4444);
  font-size: 13px;
  line-height: 1.55;
}

.portal-alert .el-icon {
  flex-shrink: 0;
  margin-top: 2px;
}

.login-spinner {
  width: 32px;
  height: 32px;
  border: 3px solid var(--el-color-primary-light-8, #D9E7FD);
  border-top-color: var(--el-color-primary, #4086F5);
  border-radius: 50%;
  animation: login-spin 0.9s linear infinite;
}

.auth-footer {
  flex-shrink: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 12px;
  padding-top: 8px;
  color: var(--el-text-color-placeholder, #8A8F99);
  font-size: 12px;
}

.footer-sep {
  width: 1px;
  height: 11px;
  background: var(--el-border-color, #DCDFE6);
}

@keyframes login-enter {
  from {
    opacity: 0;
    transform: translateY(10px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

@keyframes login-spin {
  to {
    transform: rotate(360deg);
  }
}

@keyframes vls-field-materialize {
  0% {
    opacity: 0.12;
    clip-path: inset(0 0 100% 0);
  }
  100% {
    opacity: 1;
    clip-path: inset(0 0 0% 0);
  }
}

@keyframes vls-reticle-lock {
  0% {
    opacity: 0;
    transform: scale(1.03);
  }
  25% {
    opacity: 1;
    transform: scale(1);
  }
  82% {
    opacity: 0.9;
    transform: scale(1);
  }
  100% {
    opacity: 0;
    transform: scale(0.99);
  }
}

@keyframes vls-laser-sweep {
  0% {
    top: 0%;
    opacity: 0.95;
  }
  100% {
    top: calc(100% - 2px);
    opacity: 0.2;
  }
}

@keyframes vls-optical-beam-spin {
  from {
    --vls-beam-angle: 0deg;
  }
  to {
    --vls-beam-angle: 360deg;
  }
}

@keyframes vls-form-error-shake {
  0%, 100% {
    transform: translateX(0);
  }
  18% {
    transform: translateX(-6px);
  }
  38% {
    transform: translateX(6px);
  }
  58% {
    transform: translateX(-4px);
  }
  78% {
    transform: translateX(3px);
  }
}

@keyframes vls-error-field-sweep {
  0% {
    left: -36%;
    opacity: 0.95;
  }
  100% {
    left: 110%;
    opacity: 0;
  }
}

@keyframes vls-submit-check-pop {
  0% {
    opacity: 0.75;
    transform: scale(0.68);
  }
  100% {
    opacity: 1;
    transform: scale(1);
  }
}

@media (max-height: 780px) and (min-width: 901px) {
  .auth-body {
    padding: 8px 0;
  }

  .auth-header {
    margin-bottom: 14px;
  }

  .auth-form :deep(.el-form-item) {
    margin-bottom: 16px;
  }

  .auth-form :deep(.el-form-item:last-child) {
    margin-top: 22px;
  }
}

@media (max-width: 1120px) {
  .login-shell {
    grid-template-columns: minmax(0, 1fr) minmax(380px, 440px);
  }

  .hero-artwork {
    object-position: 64% 48%;
  }

  .auth-pane {
    padding: 24px 32px;
  }
}

@media (max-width: 900px) {
  .login-shell {
    grid-template-columns: 1fr;
    grid-template-rows: auto 1fr;
    height: auto;
    min-height: 100vh;
    min-height: 100svh;
    overflow-y: auto;
  }

  .hero-pane {
    padding: 12px 12px 0;
  }

  .hero-frame {
    height: 168px;
    border-radius: 18px;
  }

  .hero-artwork {
    object-position: 56% 42%;
  }

  .hero-overlay {
    justify-content: flex-end;
    padding: 18px 20px;
  }

  .hero-brand {
    display: none;
  }

  .hero-copy h2 {
    font-size: 22px;
    margin-bottom: 4px;
  }

  .hero-copy p {
    font-size: 13px;
  }

  .auth-pane {
    padding: 14px 20px 18px;
  }

  .auth-topbar {
    justify-content: space-between;
  }

  .mobile-brand {
    display: inline-flex;
  }

  .login-locale-switcher {
    width: 148px;
  }

  .login-locale-switcher :deep(.locale-picker-trigger) {
    height: 34px;
    font-size: 12px;
  }

  .auth-body {
    padding: 10px 0 10px;
  }

  .auth-header {
    margin-bottom: 14px;
  }

  .auth-title {
    font-size: 24px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .auth-content,
  .auth-form,
  .scan-slot :deep(*),
  .scan-reticle,
  .scan-reticle::after,
  .optical-beam,
  .error-laser-sweep::after,
  .auth-submit-check {
    animation: none !important;
  }

  .optical-beam {
    display: none;
  }

  .scan-slot,
  .scan-slot.is-scan-pending,
  .scan-slot.is-scan-active,
  .scan-slot.is-scan-done {
    opacity: 1;
    transform: none;
    clip-path: none;
    overflow: visible;
  }

  .scan-reticle {
    display: none;
  }

  .auth-pane :deep(*) {
    transition: none !important;
  }
}

:global(html.vls-low-performance) .auth-content,
:global(html.vls-low-performance) .auth-form,
:global(html.vls-low-performance) .scan-slot :deep(*),
:global(html.vls-low-performance) .scan-reticle,
:global(html.vls-low-performance) .scan-reticle::after,
:global(html.vls-low-performance) .optical-beam,
:global(html.vls-low-performance) .error-laser-sweep::after,
:global(html.vls-low-performance) .auth-submit-check {
  animation: none !important;
}

:global(html.vls-low-performance) .optical-beam {
  display: none;
}

:global(html.vls-low-performance) .scan-slot {
  opacity: 1;
  transform: none;
  clip-path: none;
  overflow: visible;
}

:global(html.vls-low-performance) .scan-reticle {
  display: none;
}
</style>
