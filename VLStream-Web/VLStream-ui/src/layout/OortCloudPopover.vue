<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<template>
  <el-popover
    v-model:visible="popoverVisible"
    placement="bottom-end"
    trigger="hover"
    :show-after="200"
    :hide-after="300"
    :width="560"
    :offset="10"
    popper-class="oortcloud-welcome-popper"
    @show="handlePopoverShow"
  >
    <template #reference>
      <button class="oortcloud-entry" :class="{ 'is-logged-in': isLoggedIn }" type="button" :aria-label="$tp('打开 OortCloud')" @click="popoverVisible = true">
        <img class="entry-logo" src="@/assets/img/OortCloud@3x.png" alt="" aria-hidden="true" />
        <span>OortCloud</span>
      </button>
    </template>

    <div v-loading="loading" class="oortcloud-card" :class="{ 'account-view': isLoggedIn }">
      <div class="brand">
        <img class="brand-logo" src="@/assets/img/OortCloud@3x.png" alt="" aria-hidden="true" />
        <div class="brand-copy">
          <div class="brand-name">OortCloud</div>
          <div class="brand-slogan">{{ $tp('安全、合规AI能力') }}</div>
        </div>
      </div>

      <el-alert v-if="loadError" class="account-error" :title="loadError" type="warning" :closable="false" show-icon />

      <template v-if="!isLoggedIn">
        <h2>{{ $tp('欢迎使用 OortCloud！') }}</h2>
        <p class="description">{{ $tp('订阅 OortCloud Token Plan，20元/月起，Qwen，DeepSeek，Kimi，GLM等顶级模型尝鲜，更有OortCodex和DSH For OortCloud Work以及VLStream数据分析生态共享额度，高效开启AI生产力。') }}</p>
        <p class="prompt">{{ $tp('开始使用，登录你的 OortCloud 账户。获得强大模型、高质量的工程、成本分析等。') }}</p>
        <el-button class="login-button" type="primary" round @click="handleLogin">{{ $tp('登录 OortCloud') }}</el-button>
      </template>

      <el-button v-else-if="!authVerified && !loading" @click="handleRefreshClick">{{ $tp('重试') }}</el-button>
      <template v-else-if="authVerified">
        <div class="welcome-row">
          <strong>{{ $tp('欢迎') }}</strong>
          <el-avatar :size="36" :src="account.photo">{{ accountInitial }}</el-avatar>
          <strong class="user-name">{{ account.userName || $tp('OortCloud 用户') }}</strong>
          <span v-if="accountBadge" class="plan-badge">{{ accountBadge }}</span>
        </div>

        <section class="content-section">
          <h3>{{ $tp('用量明细') }}</h3>
          <div class="resource-list">
            <article v-for="resource in resources" :key="resource.id" class="content-panel resource-card">
              <div class="resource-heading">{{ resource.title }}</div>
              <p class="resource-description">{{ resource.description }}</p>
              <div class="resource-usage">
                <span><strong>{{ formatCredits(resource.usedCredits) }}</strong> / {{ resource.unlimited ? $tp('无限') : formatCredits(resource.totalCredits) }}<template v-if="!resource.unlimited">{{ $tp('（已使用') }}{{ resource.percentage }}%）</template></span>
                <span v-if="!resource.unlimited">{{ $tp('剩余') }} <strong>{{ formatCredits(resource.remainingCredits) }}</strong></span>
              </div>
              <el-progress v-if="!resource.unlimited" :percentage="resource.percentage" :show-text="false" :stroke-width="5" />
              <div v-else class="unlimited-line">{{ $tp('当前订阅为无限额度') }}</div>
            </article>

            <article class="content-panel upgrade-card">
              <div class="resource-heading">{{ $tp('获取更多Credits') }}</div>
              <p class="resource-description">{{ $tp('你可以随时通过升级订阅计划或购买资源包，获取更多Credits') }}</p>
              <el-button type="primary" class="upgrade-button" @click="handleUpgrade">{{ $tp('升级至企业版') }}</el-button>
              <el-button type="primary" plain class="resource-pack-button" :loading="resourcePackLoading" @click="handleBuyResourcePack">{{ $tp('购买资源包') }}</el-button>
            </article>
          </div>
        </section>

        <section class="content-section records-section">
          <h3>{{ $tp('Credits记录') }}</h3>
          <div class="content-panel records-panel">
            <div class="records-toolbar">
              <el-button type="primary" :loading="recordsLoading || refreshing" @click="handleRefreshClick"><el-icon><Refresh /></el-icon>{{ $tp('刷新') }}</el-button>
              <el-date-picker v-model="dateRange" type="daterange" unlink-panels range-separator="-" start-placeholder="开始日期" end-placeholder="结束日期" :clearable="false" :teleported="false" @change="loadUsageRecords()" />
            </div>
            <p class="records-note">{{ $tp('当前您已享受到模型的优惠价格。下方明细为按对话合并计费后的汇总数据，具体消耗以此为准。') }}</p>

            <el-table v-if="usageRecords.length" :data="usageRecords" class="records-table" size="small">
              <el-table-column :label="$tp('时间')" min-width="112"><template #default="scope">{{ formatRecordTime(scope.row.created_at) }}</template></el-table-column>
              <el-table-column :label="$tp('来源')" min-width="115" show-overflow-tooltip><template #default="scope">{{ scope.row.content || scope.row.group || '--' }}</template></el-table-column>
              <el-table-column :label="$tp('模型分级')" min-width="90" show-overflow-tooltip><template #default="scope">{{ scope.row.model_name || '--' }}</template></el-table-column>
              <el-table-column label="Credits" min-width="78"><template #default="scope">{{ formatCredits(scope.row.credits) }}</template></el-table-column>
              <el-table-column :label="$tp('参考费用')" min-width="78"><template #default="scope">{{ formatReferenceCost(scope.row) }}</template></el-table-column>
            </el-table>
            <div v-else-if="recordsLoading" class="records-loading-state">{{ $tp('加载中') }}...</div>
            <el-empty v-else :image-size="54" :description="$tp('当前时间范围内暂无 Credits 记录')" />
            <el-pagination
              v-if="recordsTotal > 0"
              class="records-pagination"
              small
              :current-page="recordsPage"
              :page-size="recordsPageSize"
              :total="recordsTotal"
              :pager-count="5"
              :disabled="recordsLoading"
              layout="total, prev, pager, next"
              @current-change="loadUsageRecords"
            />
          </div>
        </section>

        <div class="account-actions">
          <el-button class="account-action visit-button" type="primary" round @click="handleVisitOortCloud"><el-icon><Link /></el-icon>{{ $tp('访问 OortCloud') }}</el-button>
          <el-button v-if="!usesPlatformSession" class="account-action logout-button" round @click="handleLogout"><el-icon><SwitchButton /></el-icon>{{ $tp('退出登录') }}</el-button>
        </div>
        <p v-if="usesPlatformSession" class="records-note">{{ $tp('使用当前平台账号，切换或退出请使用右上角账号菜单。') }}</p>
      </template>
    </div>
  </el-popover>
</template>

<script setup>
import { translatePhrase as uiText } from '@/i18n'

import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { Link, Refresh, SwitchButton } from '@element-plus/icons-vue'
import { ElMessage } from 'element-plus'
import { getModelHubUserInfo, logoutModelHubSession } from '@/api/modelHubUser'
import { getPlatformAccessToken } from '@/utils/request'
import { getOortCloudAccountStats, getOortCloudQuotaConfig, getOortCloudSubscriptionPlans, getOortCloudSubscriptions, getOortCloudUsageLogs } from '@/api/oortCloudAccount'
import { clearModelHubAuth, getModelHubAccessToken, openOortCloudModelHub, openOortCodexPricing, startModelHubLogin } from '@/utils/modelHubAuth'
import { getOortCloudSession } from '@/utils/oortCloudSession'
import { redirectToPlatformLogin } from '@/utils/platformSession'
import { isLoginFailureResponse } from '@/utils/sessionExpiry'
import { getOortCloudTopupInfo, PLATFORM_ORIGIN } from '@/api/oortCloudAccount'
import { resolvePopoverRefreshAction, shouldRefreshStaticCatalog } from '@/utils/oortCloudPopoverCache.mjs'

const props = defineProps({ tenantMode: { type: String, default: 'single' } })
const usesPlatformSession = computed(() => props.tenantMode === 'multi')
const currentSession = () => getOortCloudSession(props.tenantMode)
const isCurrentSession = session => {
  const current = currentSession()
  return current.accessToken === session.accessToken && current.tenantId === session.tenantId
    && current.usesPlatformSession === session.usesPlatformSession
}
let loadedSession = null
let accountLoadedAt = 0
let catalogLoadedAt = 0
let accountInFlight = false
const popoverVisible = ref(false)
let accountRequestId = 0
const authVerified = ref(false)
const loading = ref(false)
const refreshing = ref(false)
const recordsLoading = ref(false)
const resourcePackLoading = ref(false)
const accountError = ref('')
const recordsError = ref('')
const loadError = computed(() => [accountError.value, recordsError.value].filter(Boolean).join('，'))
const subscriptions = ref([])
const plans = ref([])
const usageRecords = ref([])
const recordsPageSize = 5
const recordsPage = ref(1)
const recordsTotal = ref(0)
let recordsRequestId = 0
const creditsPerCny = ref(25)

const today = new Date()
const sevenDaysAgo = new Date(today)
sevenDaysAgo.setDate(today.getDate() - 6)
sevenDaysAgo.setHours(0, 0, 0, 0)
const dateRange = ref([sevenDaysAgo, today])

const account = reactive({ userId: '', userName: '', photo: '', totalCredits: 0, usedCredits: 0, remainingCredits: 0 })
// The session owns the header indicator. Hover only loads the account details.
const isLoggedIn = ref(Boolean(currentSession().accessToken))
const accountInitial = computed(() => (account.userName || 'O').slice(0, 1))
const planMap = computed(() => new Map(plans.value.map((plan) => [Number(plan.id), plan])))
const accountBadge = computed(() => {
  if (subscriptions.value.length > 1) return uiText('多订阅')
  if (subscriptions.value.length === 1) return planMap.value.get(Number(subscriptions.value[0].plan_id))?.title || uiText('订阅版')
  return uiText('按量版')
})

const normalizeNumber = (value, fallback = 0) => {
  const number = Number(value)
  return Number.isFinite(number) ? number : fallback
}

const normalizePercentage = (used, total) => {
  const denominator = normalizeNumber(total)
  if (denominator <= 0) return 0
  return Math.min(100, Math.max(0, Math.round(normalizeNumber(used) / denominator * 100)))
}

const resources = computed(() => {
  if (!subscriptions.value.length) {
    return [{ id: 'wallet', title: '按量付费资源', description: '当前账户公共 Credits 钱包', totalCredits: account.totalCredits, usedCredits: account.usedCredits, remainingCredits: account.remainingCredits, unlimited: false, percentage: normalizePercentage(account.usedCredits, account.totalCredits) }]
  }
  return subscriptions.value.map((subscription) => {
    const plan = planMap.value.get(Number(subscription.plan_id))
    const unlimited = normalizeNumber(subscription.amount_total) === 0
    return {
      id: subscription.id,
      title: subscriptions.value.length > 1 ? `${plan?.title || '订阅资源'} · 订阅 #${subscription.id}` : (plan?.title || '订阅版本的资源'),
      description: `当前计划的月度配额与使用情况（有效期：${formatDate(subscription.start_time)} - ${formatDate(subscription.end_time)}）。`,
      totalCredits: subscription.total_credits,
      usedCredits: subscription.used_credits,
      remainingCredits: subscription.remaining_credits,
      unlimited,
      percentage: unlimited ? 0 : normalizePercentage(subscription.used_credits, subscription.total_credits)
    }
  })
})

const formatCredits = (value) => normalizeNumber(value).toLocaleString('zh-CN', { maximumFractionDigits: 6 })
const formatDate = (timestamp) => {
  const value = normalizeNumber(timestamp)
  return value ? new Date(value * 1000).toLocaleDateString('zh-CN', { year: 'numeric', month: 'numeric', day: 'numeric' }) : '--'
}
const formatRecordTime = (timestamp) => {
  const value = normalizeNumber(timestamp)
  return value ? new Date(value * 1000).toLocaleString('zh-CN', { month: 'numeric', day: 'numeric', hour: '2-digit', minute: '2-digit', hour12: false }) : '--'
}
const formatReferenceCost = (record) => {
  const directAmount = normalizeNumber(record?.amount_cny, NaN)
  const amount = Number.isFinite(directAmount) ? directAmount : normalizeNumber(record?.credits) / Math.max(creditsPerCny.value, 1)
  return `¥${amount.toFixed(2)}`
}
const normalizeSubscriptions = (data) => (Array.isArray(data?.subscriptions) ? data.subscriptions : []).map((item) => item?.subscription || item).filter((item) => item && item.id !== undefined)

const applyUserInfo = (response) => {
  if (response?.code !== 200 || !response?.data) {
    const error = new Error(response?.msg || response?.message || 'OortCloud 登录校验失败')
    error.authenticationCode = response?.code
    throw error
  }
  const outer = response.data
  const user = outer.userInfo || outer.user || outer
  account.userId = user.userId || user.user_id || user.oort_uuid || user.id || ''
  account.userName = user.userName || user.user_name || user.oort_name || user.realName || user.name || ''
  account.photo = user.photo || user.oort_photo || user.picture || user.avatar || ''
}

const isAuthenticationFailure = (error) => {
  const response = error?.response
  return isLoginFailureResponse({
    status: response?.status || 200,
    data: { ...response?.data, code: error?.authenticationCode ?? response?.data?.code }
  })
}

const resetAccountState = () => {
  accountRequestId++
  loadedSession = null
  accountLoadedAt = 0
  catalogLoadedAt = 0
  accountInFlight = false
  loading.value = false
  refreshing.value = false
  authVerified.value = false
  Object.assign(account, { userId: '', userName: '', photo: '', totalCredits: 0, usedCredits: 0, remainingCredits: 0 })
  subscriptions.value = []
  plans.value = []
  usageRecords.value = []
  recordsPage.value = 1
  recordsTotal.value = 0
  recordsRequestId++
  recordsLoading.value = false
  accountError.value = ''
  recordsError.value = ''
}

const loadUsageRecords = async (page = 1) => {
  if (!authVerified.value || !dateRange.value?.length) return
  const session = currentSession()
  if (!loadedSession || !isCurrentSession(loadedSession)) return
  const requestId = ++recordsRequestId
  recordsLoading.value = true
  recordsError.value = ''
  try {
    const start = new Date(dateRange.value[0])
    const end = new Date(dateRange.value[1])
    start.setHours(0, 0, 0, 0)
    end.setHours(23, 59, 59, 999)
    const data = await getOortCloudUsageLogs({ p: page, page_size: recordsPageSize, type: 2, start_timestamp: Math.floor(start.getTime() / 1000), end_timestamp: Math.floor(end.getTime() / 1000) }, session)
    if (requestId !== recordsRequestId || !isCurrentSession(session)) return
    usageRecords.value = Array.isArray(data?.items) ? data.items : []
    recordsPage.value = page
    recordsTotal.value = Math.max(0, normalizeNumber(data?.total))
  } catch (error) {
    if (requestId !== recordsRequestId || !isCurrentSession(session)) return
    recordsError.value = error?.response?.data?.message || error?.message || 'Credits 记录加载失败'
  } finally {
    if (requestId === recordsRequestId) recordsLoading.value = false
  }
}

const loadAccount = async ({ force = false } = {}) => {
  const session = currentSession()
  isLoggedIn.value = Boolean(session.accessToken)
  const sameSession = !!loadedSession && isCurrentSession(loadedSession)
  if (!sameSession) resetAccountState()
  if (!session.accessToken) return

  const now = Date.now()
  const action = resolvePopoverRefreshAction({
    sameSession,
    hasLoadedData: authVerified.value && accountLoadedAt > 0,
    hasError: !!loadError.value,
    lastLoadedAt: accountLoadedAt,
    now,
    force
  })
  if (action === 'fresh') return
  if (accountInFlight && !force) return

  loadedSession = session
  accountInFlight = true
  const requestId = ++accountRequestId
  const current = () => requestId === accountRequestId && isCurrentSession(session)
  if (action === 'blocking') loading.value = true
  else refreshing.value = true
  accountError.value = ''

  const refreshCatalog = shouldRefreshStaticCatalog({
    hasData: plans.value.length > 0 && catalogLoadedAt > 0,
    lastLoadedAt: catalogLoadedAt,
    now,
    force
  })
  const userInfoPromise = getModelHubUserInfo({ desensitize: true }, session)
  const detailsPromise = Promise.allSettled([
    getOortCloudAccountStats(session),
    getOortCloudSubscriptions(session),
    refreshCatalog ? getOortCloudSubscriptionPlans(session) : Promise.resolve(plans.value),
    refreshCatalog ? getOortCloudQuotaConfig(session) : Promise.resolve({ credits_per_cny: creditsPerCny.value })
  ])

  try {
    const userResponse = await userInfoPromise
    if (!current()) return
    applyUserInfo(userResponse)
    authVerified.value = true
    void loadUsageRecords(force ? recordsPage.value : 1)

    const results = await detailsPromise
    if (!current()) return
    const authError = results.find((result) => result.status === 'rejected' && isAuthenticationFailure(result.reason))
    if (authError && !session.usesPlatformSession) throw authError.reason

    const errors = []
    if (results[0].status === 'fulfilled') {
      const stats = results[0].value
      account.totalCredits = stats?.total_credits ?? stats?.quota ?? 0
      account.usedCredits = stats?.used_credits ?? stats?.used_quota ?? 0
      account.remainingCredits = stats?.remaining_credits ?? Math.max(0, normalizeNumber(account.totalCredits) - normalizeNumber(account.usedCredits))
    } else errors.push('账户资源加载失败')
    if (results[1].status === 'fulfilled') subscriptions.value = normalizeSubscriptions(results[1].value)
    else errors.push('订阅资源加载失败')
    if (results[2].status === 'fulfilled') plans.value = results[2].value
    else errors.push('套餐信息加载失败')
    if (results[3].status === 'fulfilled') creditsPerCny.value = normalizeNumber(results[3].value?.credits_per_cny, 25)
    else errors.push('Credits 配置加载失败')

    if (refreshCatalog && results[2].status === 'fulfilled' && results[3].status === 'fulfilled') {
      catalogLoadedAt = Date.now()
    }
    accountError.value = errors.join('，')
    accountLoadedAt = Date.now()
  } catch (error) {
    if (!current()) return
    if (isAuthenticationFailure(error)) {
      resetAccountState()
      if (session.usesPlatformSession) {
        redirectToPlatformLogin()
      } else {
        clearModelHubAuth()
        ElMessage.warning(uiText('OortCloud 登录已失效，请重新登录'))
      }
    } else accountError.value = error?.response?.data?.message || error?.response?.data?.msg || error?.message || 'OortCloud 账户加载失败'
  } finally {
    if (requestId === accountRequestId) {
      loading.value = false
      refreshing.value = false
      accountInFlight = false
    }
  }
}

const handlePopoverShow = () => loadAccount()
const handleRefreshClick = () => {
  void loadAccount({ force: true })
}
const handleAuthChanged = () => {
  isLoggedIn.value = Boolean(currentSession().accessToken)
  if (loadedSession && isCurrentSession(loadedSession)) return
  resetAccountState()
  if (popoverVisible.value && isLoggedIn.value) void loadAccount()
}
const handleStorage = event => {
  if (event.key === null || event.key === 'modelHubAccessToken' || event.key === 'modelHubTenantId') handleAuthChanged()
}
const handleVisitOortCloud = () => openOortCloudModelHub(getPlatformAccessToken())
const handleUpgrade = () => openOortCodexPricing(getPlatformAccessToken())
const handleBuyResourcePack = async () => {
  if (resourcePackLoading.value) return
  const session = currentSession()
  resourcePackLoading.value = true
  try {
    const info = await getOortCloudTopupInfo(session)
    if (!isCurrentSession(session)) return
    const configured = String(info.resource_pack_redirect_url || '').trim()
    const consoleBase = `${PLATFORM_ORIGIN}/bus/apaas-newapi/`
    const target = new URL(configured || 'console/topup', consoleBase)
    // NewAPI console routes belong to its gateway mount, not the VLS router.
    if (configured.startsWith('/console/')) target.pathname = `/bus/apaas-newapi${target.pathname}`
    if (!['http:', 'https:'].includes(target.protocol)) throw new Error('资源包购买地址无效')
    // Only hand the platform session to the same platform origin.
    if (target.origin === PLATFORM_ORIGIN && session.accessToken) {
      target.searchParams.set('accessToken', session.accessToken)
    }
    window.location.assign(target.toString())
  } catch (error) {
    if (isCurrentSession(session)) ElMessage.error(error?.message || uiText('资源包购买入口加载失败，请重试'))
  } finally {
    resourcePackLoading.value = false
  }
}
const handleLogout = async () => {
  try { await logoutModelHubSession() } catch { ElMessage.warning(uiText('OortCloud 远端退出失败，已清理本地登录状态')) }
  resetAccountState()
  ElMessage.success(uiText('已退出 OortCloud'))
}
const handleLogin = async () => {
  if (usesPlatformSession.value) {
    if (currentSession().accessToken) await loadAccount({ force: true })
    else redirectToPlatformLogin()
    return
  }
  if (getModelHubAccessToken()) {
    await loadAccount({ force: true })
    return
  }
  startModelHubLogin()
}

onMounted(() => {
  handleAuthChanged()
  window.addEventListener('modelHubAuthChanged', handleAuthChanged)
  window.addEventListener('storage', handleStorage)
  window.addEventListener('pageshow', handleAuthChanged)
})
watch(() => props.tenantMode, handleAuthChanged)
onBeforeUnmount(() => {
  window.removeEventListener('modelHubAuthChanged', handleAuthChanged)
  window.removeEventListener('storage', handleStorage)
  window.removeEventListener('pageshow', handleAuthChanged)
  accountRequestId++
  recordsRequestId++
})
</script>

<style scoped>
/* Logged-in account dashboard popover. */
.oortcloud-entry { flex: none; white-space: nowrap; position: relative; z-index: 1901; display: inline-flex; align-items: center; gap: 6px; padding: 8px 10px; border: 0; border-radius: 6px; color: #8a94a6; background: transparent; font: inherit; font-size: 14px; cursor: pointer; transition: color 0.2s ease, background-color 0.2s ease; }
.oortcloud-entry.is-logged-in { color: #287cff; }
.oortcloud-entry:hover, .oortcloud-entry:focus-visible { background: rgba(138, 148, 166, 0.1); outline: none; }
.oortcloud-entry.is-logged-in:hover, .oortcloud-entry.is-logged-in:focus-visible { background: rgba(40, 124, 255, 0.08); }
.entry-logo { width: 24px; height: 24px; flex: none; filter: grayscale(1); opacity: 0.62; }
.oortcloud-entry.is-logged-in .entry-logo { filter: none; opacity: 1; }
.oortcloud-card { box-sizing: border-box; max-height: calc(100vh - 82px); overflow-y: auto; padding: 22px 24px; color: #30343b; background: #eef6fd; border-radius: 14px; }
.brand { display: flex; align-items: center; gap: 9px; }
.brand-logo { width: 40px; height: 40px; flex: none; }
.brand-copy { line-height: 1.15; }
.brand-name { margin-bottom: 3px; font-size: 18px; font-weight: 500; }
.brand-slogan { font-size: 12px; }
h2 { margin: 36px 0 20px; font-size: 20px; }
p { margin: 0; }
.description { color: #6b6b6b; font-size: 12px; line-height: 1.65; }
.prompt { margin-top: 20px; font-size: 12px; line-height: 1.65; font-weight: 700; }
.login-button { min-width: 146px; height: 36px; margin-top: 22px; background: #287cff; }
.welcome-row { display: flex; align-items: center; gap: 9px; margin: 26px 0 22px; font-size: 22px; }
.welcome-row :deep(.el-avatar) { border: 2px solid #f9cc27; background: #e9f1fb; color: #287cff; }
.user-name { max-width: 230px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.plan-badge { padding: 4px 10px; border-radius: 5px; color: #287cff; background: #ddecff; font-size: 12px; font-weight: 500; }
.account-error { margin-bottom: 14px; }
.content-section { margin-top: 20px; }
.content-section h3 { margin: 0 0 12px; padding-left: 9px; border-left: 3px solid #287cff; font-size: 17px; line-height: 1; }
.resource-list { display: grid; gap: 12px; }
.content-panel { padding: 17px; border-radius: 8px; background: #fff; box-shadow: 0 2px 8px rgba(62, 91, 126, 0.04); }
.resource-heading { font-size: 16px; font-weight: 500; }
.resource-description { margin-top: 6px; color: #999; font-size: 12px; line-height: 1.5; }
.resource-usage { display: flex; justify-content: space-between; margin: 16px 0 8px; color: #666; font-size: 14px; }
.resource-usage strong { color: #30343b; font-size: 16px; font-weight: 500; }
.resource-card :deep(.el-progress-bar__outer) { background: #f1f2f4; }
.resource-card :deep(.el-progress-bar__inner) { background: #287cff; }
.unlimited-line { margin-top: 14px; color: #287cff; font-size: 13px; }
.upgrade-card { padding-bottom: 16px; }
.upgrade-button { margin-top: 14px; background: #287cff; }
.resource-pack-button { margin-top: 14px; }
.records-section { margin-top: 24px; }
.records-panel { padding: 16px; }
.records-toolbar { display: flex; align-items: center; gap: 10px; }
.records-toolbar :deep(.el-date-editor) { width: 300px; }
.records-note { margin: 10px 0 12px; color: #aaa; font-size: 12px; line-height: 1.5; }
.records-table { width: 100%; --el-table-border-color: #e7e9ed; --el-table-header-bg-color: #fff; }
.records-pagination { justify-content: flex-end; margin-top: 14px; }
.records-table :deep(th.el-table__cell) { color: #68707d; font-weight: 500; }
.records-table :deep(.el-table__inner-wrapper::before) { display: none; }
.records-panel :deep(.el-empty) { padding: 12px 0 2px; }
.records-loading-state { padding: 24px 0; text-align: center; color: #8a94a6; font-size: 12px; }
.account-actions { display: grid; grid-template-columns: 1fr; gap: 12px; width: 360px; margin: 20px auto 0; }
.account-action { width: 100%; height: 40px; margin: 0 !important; font-weight: 600; }
.visit-button { border: none; background: #287cff; }
.logout-button { border: none; color: #3f3f3f; background: #e4e4e4; }
.logout-button:hover { color: #287cff; background: #dce8f7; }
@media (max-width: 900px) { .oortcloud-entry span { display: none; } }
</style>

<style>
.el-popper.el-popover.oortcloud-welcome-popper { padding: 0 !important; overflow: hidden; border: none !important; border-radius: 14px !important; background: #eef6fd !important; box-shadow: 0 10px 26px rgba(43, 83, 125, 0.2) !important; }
.el-popper.oortcloud-welcome-popper .el-popper__arrow::before { border: none; background: #eef6fd; }
html.vls-low-performance .el-popper.el-popover.oortcloud-welcome-popper {
  transition: none !important;
  animation: none !important;
  box-shadow: 0 2px 8px rgba(43, 83, 125, 0.14) !important;
}
html.vls-low-performance .el-popper.el-popover.oortcloud-welcome-popper .el-progress-bar__inner {
  transition: none !important;
}
</style>
