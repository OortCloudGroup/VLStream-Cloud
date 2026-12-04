<template>
  <section class="billing-panel" :class="{ compact }" :aria-label="uiText('平台余额与付费实例')">
    <div class="account-line">
      <div class="account-summary">
        <strong class="account-label"><el-icon aria-hidden="true"><Wallet /></el-icon>{{ uiText('平台账户余额') }}</strong>
        <span v-if="account" class="account-amount" :aria-label="currency(account.availableQuota)" aria-live="polite"><span>{{ balanceParts.integer }}</span><span v-if="balanceParts.fraction" class="account-fraction">.{{ balanceParts.fraction }}</span></span>
        <span v-else class="account-placeholder">{{ uiText(capabilities.accountAvailable ? '使用当前统一平台账户' : '平台账户配置待确认') }}</span>
      </div>
      <el-button class="account-query" :icon="Refresh" :disabled="!capabilities.accountAvailable" :loading="busy === 'account'" @click="checkAccount">{{ uiText('查询余额') }}</el-button>
    </div>
    <el-alert v-if="capabilities.unavailableReason" type="info" :title="uiText(capabilities.unavailableReason)" :closable="false" show-icon />
    <el-alert v-if="error" type="warning" :title="uiText(error)" :closable="false" show-icon />
    <div v-for="run in (inlineActions ? visibleRuns : [])" :key="run.runId" class="paid-run" :data-run-id="run.runId">
      <div><strong>{{ resourceName(run.nodeId) }}</strong><span>{{ uiText(paidRunState(run)) }}</span><small>{{ phrase('已结算 {amount} {unit}', { amount: run.chargedQuota, unit: run.quotaUnit }) }}<template v-if="run.remainingQuota !== null"> · {{ phrase('待释放/可抵扣 {amount} {unit}', { amount: run.remainingQuota, unit: run.quotaUnit }) }}</template></small><small v-if="run.archiveRecovery">{{ uiText('本次为付费归档恢复，仅取回原任务产物，不重新训练。') }}</small><small v-if="run.archiveRecoveryAvailable">{{ uiText('原任务产物仍待归档；恢复需要确认新的报价和冻结额度。原产物保留在原实例，仍受供应商磁盘保留期限限制。') }}</small><el-alert v-if="settlementErrors[run.runId]" type="warning" :title="uiText(settlementErrors[run.runId])" :closable="false" show-icon /><el-alert v-else-if="run.errorCode || run.startFailureCode" :type="paidRunErrorPresentation(run).type" :title="uiText(paidRunErrorPresentation(run).message)" :closable="false" show-icon /></div>
      <div class="run-actions">
        <el-button v-if="showArchiveRecovery(run)" :disabled="!capabilities.paidAdmissionEnabled" :loading="busy === `archive:${recoverySourceId(run)}`" @click="recoverArchive(run)">{{ uiText(recoveryActionLabel(run)) }}</el-button>
        <el-button v-if="run.state === 'RUNNING' && !run.archiveRecovery" @click="prepareTraining(run)">{{ uiText('检查环境并前往训练') }}</el-button>
        <el-button v-if="paidRunActive(run) && !run.physicallyStopped" type="danger" plain :loading="busy === run.runId" @click="stop(run)">{{ uiText('停止并结算') }}</el-button>
      </div>
    </div>
  </section>
</template>

<script setup>
import { translateUiMessage as uiText, translatePhrase as phrase } from '@/i18n'
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Refresh, Wallet } from '@element-plus/icons-vue'
import { getComputeBillingCapabilities, checkComputeBillingAccount, quoteComputePaidRun, quoteComputeArchiveRecovery, listComputePaidRuns, acceptComputePaidRun, stopComputePaidRun, resumeComputeSettlement } from '@/api/computeBilling'
import { refreshComputeHealth } from '@/api/compute'
import { captureComputeIdentity } from '@/utils/computeIdentityRequest'
import { requireComputePlatformAuthorization, isComputeAuthorizationCurrent } from '@/utils/computePlatformAuth'
import { billingCurrency, paidRunState, paidRunActive, paidRunErrorPresentation, paidRunQuoteText } from '@/utils/computeBillingPresentation.mjs'

const props = defineProps({ resources: { type: Array, default: () => [] }, inlineActions: { type: Boolean, default: true }, compact: { type: Boolean, default: false } })
const emit = defineEmits(['changed'])
const router = useRouter()
const capabilities = ref({ accountAvailable: false, paidAdmissionEnabled: false })
const canReadRuns = () => capabilities.value.identityAvailable ?? capabilities.value.accountAvailable
const account = ref(null), runs = ref([]), busy = ref(''), error = ref('')
const settlementRetryAt = new Map()
const settlementErrors = ref({})
const submittedRuns = new Set()
const recoveryAttempts = ref({})
const visibleRuns = computed(() => runs.value.filter(run => paidRunActive(run)))
const resourceName = id => props.resources.find(item => String(item.id) === id)?.name || uiText('付费实例')
const currency = quota => billingCurrency(quota, account.value.numerator, account.value.denominator)
const balanceParts = computed(() => {
  const [integer, fraction = ''] = account.value ? currency(account.value.availableQuota).split('.') : ['']
  return { integer: integer.replace(/\B(?=(\d{3})+(?!\d))/g, ','), fraction }
})
let active = true, polling = false, timer, revision = 0
let identity = captureComputeIdentity()
const reset = () => { revision++; settlementRetryAt.clear(); settlementErrors.value = {}; submittedRuns.clear(); account.value = null; runs.value = []; recoveryAttempts.value = {}; busy.value = ''; error.value = ''; identity = captureComputeIdentity() }
const current = (snapshot, epoch) => {
  if (!active || epoch !== revision) return false
  try { snapshot.assertCurrent(); return true } catch { reset(); return false }
}
const recoverySourceId = run => run.archiveRecoverySourceRunId || run.runId
const recoveryAttempt = run => recoveryAttempts.value[recoverySourceId(run)]
const showArchiveRecovery = run => run.archiveRecoveryAvailable === true
  || ['QUOTED', 'QUOTE_UNKNOWN', 'ACCEPT_UNKNOWN'].includes(recoveryAttempt(run)?.phase)
const recoveryActionLabel = run => ['QUOTE_UNKNOWN', 'ACCEPT_UNKNOWN'].includes(recoveryAttempt(run)?.phase)
  ? '核对归档恢复订单' : recoveryAttempt(run)?.phase === 'QUOTED' ? '继续确认归档恢复' : '恢复归档（付费）'
const observeRecoveryAttempts = rows => {
  for (const [sourceId, attempt] of Object.entries(recoveryAttempts.value)) {
    const matches = rows.filter(run => run.archiveRecovery === true && run.archiveRecoverySourceRunId === sourceId
      && (attempt.quote ? run.runId === attempt.quote.runId : run.state === 'QUOTED' && Number(run.quoteUntilMs) > Date.now()))
    if (matches.length !== 1) continue
    const observed = matches[0]
    if (attempt.phase === 'QUOTE_UNKNOWN' && observed.state === 'QUOTED') {
      recoveryAttempts.value[sourceId] = { phase: 'QUOTED', quote: observed }
    } else if (['ACCEPT_UNKNOWN', 'ACCEPTED', 'OBSERVED'].includes(attempt.phase) && observed.state !== 'QUOTED') {
      recoveryAttempts.value[sourceId] = { phase: 'OBSERVED', quote: observed }
    }
  }
}
// Only the original payer's authenticated session can renew a missing grant.
const settleStoppedRuns = async (snapshot, epoch) => {
  const pending = runs.value.filter(run => run.state === 'STOPPING' && run.physicallyStopped && run.settlementAuthorizationRequired)
  for (const id of settlementRetryAt.keys()) {
    if (!pending.some(run => run.runId === id)) {
      settlementRetryAt.delete(id)
      delete settlementErrors.value[id]
    }
  }
  for (const { runId } of pending) {
    if (!current(snapshot, epoch)) return
    if (Date.now() < (settlementRetryAt.get(runId) || 0)) continue
    settlementRetryAt.set(runId, Date.now() + 60000)
    try {
      const { data } = await resumeComputeSettlement(runId)
      if (!current(snapshot, epoch)) return
      delete settlementErrors.value[runId]
      if (data?.runId === runId) {
        runs.value = runs.value.map(run => run.runId === runId ? data : run)
        emit('changed')
      }
    } catch (failure) {
      if (!current(snapshot, epoch)) return
      settlementErrors.value[runId] = failure?.data?.msg || failure?.message || '操作尚未确认，请查看原单状态。'
    }
  }
}
const refreshRuns = async () => {
  if (!active || polling) return
  const snapshot = captureComputeIdentity(), epoch = revision
  polling = true
  try {
    const response = await listComputePaidRuns()
    if (current(snapshot, epoch)) {
      runs.value = response.data || []; observeRecoveryAttempts(runs.value)
      for (const run of runs.value) {
        if (!submittedRuns.has(run.runId)) continue
        if (run.startFailureCode || run.state === 'CANCELLED') {
          ElMessage.warning(uiText(paidRunErrorPresentation(run)?.message || '本次开机已取消，请重新选择可用资源。'))
          submittedRuns.delete(run.runId)
        } else if (['RUNNING', 'COMPLETED'].includes(run.state)) {
          submittedRuns.delete(run.runId)
        }
      }
      await settleStoppedRuns(snapshot, epoch)
    }
  }
  catch { current(snapshot, epoch) /* Background polling keeps the last known orders; explicit actions report their own errors. */ }
  finally { polling = false }
}
const execute = async (id, action, onFailure = message => { error.value = message }) => {
  if (busy.value) return
  const snapshot = captureComputeIdentity(), epoch = revision
  busy.value = id; error.value = ''
  try {
    const proof = await requireComputePlatformAuthorization()
    if (!proof || !current(snapshot, epoch) || !isComputeAuthorizationCurrent(proof)) return
    await action(proof, () => current(snapshot, epoch) && isComputeAuthorizationCurrent(proof))
    if (current(snapshot, epoch)) { await refreshRuns(); emit('changed') }
  } catch (failure) { if (current(snapshot, epoch)) onFailure(failure?.data?.msg || failure?.data?.message || failure?.message || '操作尚未确认，请查看原单状态。') }
  finally { if (current(snapshot, epoch)) busy.value = '' }
}
const checkAccount = () => execute('account', async (proof, valid) => {
  if (!valid()) return
  const response = await checkComputeBillingAccount()
  if (valid()) account.value = response.data
}, message => {
  error.value = message === 'Billing configuration unavailable' ? '平台计费配置不可用' : message
})
const start = item => execute(String(item.id), async (proof, valid) => {
  if (!capabilities.value.paidAdmissionEnabled || !item.paidAdmissionEnabled) throw new Error(item.paidUnavailableReason || capabilities.value.unavailableReason || '当前实例计费配置尚未确认，请刷新后重试')
  if (!valid()) return
  const quote = (await quoteComputePaidRun(item.id)).data
  if (!valid()) return
  const accepted = await ElMessageBox.confirm(uiText(paidRunQuoteText(quote)), uiText('确认开机吗？'), { confirmButtonText: uiText('确定'), cancelButtonText: uiText('取消'), type: 'warning' }).then(() => true).catch(() => false)
  if (!accepted || !valid()) return
  submittedRuns.add(quote.runId)
  await acceptComputePaidRun(quote.runId)
}, message => ElMessage.warning(uiText(message)))
const archiveQuoteText = (quote, run) => {
  if (quote?.archiveRecovery !== true || quote.archiveRecoverySourceRunId !== recoverySourceId(run)
    || String(quote.nodeId) !== String(run.nodeId) || !quote.runId || quote.runId === run.runId
    || !Array.isArray(quote.archiveRecoveryJobIds) || !quote.archiveRecoveryJobIds.length
    || quote.archiveRecoveryJobIds.some(id => typeof id !== 'string' || !id.trim())
    || !Number.isSafeInteger(quote.quoteUntilMs) || quote.quoteUntilMs <= Date.now()) throw new Error('归档恢复报价尚未确认或已过期，请核对原订单。')
  // Reuse the existing strict money/rate validation without its normal-training copy.
  paidRunQuoteText(quote)
  return `归档恢复价格 ${quote.hourlyPrice} ${quote.currency}/整实例小时。本次使用新订单、新冻结 ${quote.reserveQuota} ${quote.quotaUnit}（含停止安全预留），不会复用旧订单冻结。开机后仅取回原任务产物，不重新训练；原产物仍受供应商磁盘保留期限限制。运行时限 ${quote.maximumRunSeconds} 秒；归档完成或到期会请求停止，实际确认关机前仍计费，停止与对账后释放未消费余额。允许 VLS 查询余额并按已确认用量扣费；统一平台可能保存此计费授权，可在平台撤销。是否确认报价并开机恢复归档？`
}
const recoverArchive = run => execute(`archive:${recoverySourceId(run)}`, async (proof, valid) => {
  if (!capabilities.value.paidAdmissionEnabled) throw new Error(capabilities.value.unavailableReason || '当前归档恢复计费配置尚未确认，请刷新后重试')
  const sourceId = recoverySourceId(run)
  let attempt = recoveryAttempts.value[sourceId]
  if (['QUOTE_UNKNOWN', 'ACCEPT_UNKNOWN', 'ACCEPTED'].includes(attempt?.phase)) {
    await refreshRuns()
    if (valid()) error.value = recoveryAttempts.value[sourceId]?.phase === 'QUOTED'
      ? '已查到原恢复报价，请再次点击并核对报价；尚未开机。'
      : recoveryAttempts.value[sourceId]?.phase === 'OBSERVED' ? '' : '恢复请求结果仍未确认，仅查询原订单；不会自动新建订单或再次开机。'
    return
  }
  if (attempt?.phase === 'OBSERVED' && !['COMPLETED', 'CANCELLED'].includes(attempt.quote.state)) return
  if (attempt?.phase === 'QUOTED' && Number.isSafeInteger(attempt.quote?.quoteUntilMs) && attempt.quote.quoteUntilMs <= Date.now()) attempt = null
  if (!attempt || attempt.phase === 'OBSERVED') {
    if (run.archiveRecoveryAvailable !== true) throw new Error('当前原任务尚不可恢复归档，请刷新订单状态')
    recoveryAttempts.value[sourceId] = { phase: 'QUOTE_UNKNOWN', quote: null }
    let quote
    try { quote = (await quoteComputeArchiveRecovery(run.runId)).data }
    catch { throw new Error('归档恢复报价结果未确认，请先核对原订单；不会自动重复创建。') }
    if (!valid()) return
    // Keep the returned ID even when its fields fail validation; never silently create another order.
    attempt = { phase: 'QUOTED', quote }
    recoveryAttempts.value[sourceId] = attempt
  }
  const quote = attempt.quote
  const message = archiveQuoteText(quote, run)
  const accepted = await ElMessageBox.confirm(uiText(message), uiText('确认付费归档恢复'), { confirmButtonText: uiText('确认报价并开机恢复'), cancelButtonText: uiText('取消'), type: 'warning' }).then(() => true).catch(() => false)
  if (!accepted || !valid()) return
  archiveQuoteText(quote, run)
  recoveryAttempts.value[sourceId] = { phase: 'ACCEPT_UNKNOWN', quote }
  try { await acceptComputePaidRun(quote.runId) }
  catch { throw new Error('归档恢复订单受理结果未确认，请核对原订单；不会自动再次提交。') }
  if (valid()) recoveryAttempts.value[sourceId] = { phase: 'ACCEPTED', quote }
})
const stop = run => execute(run.runId, async (proof, valid) => {
  const official = props.resources.some(item => String(item.id) === String(run.nodeId) && item.configurationManaged === true && item.provider === 'autodl' && item.billingType === 'POINTS')
  const message = official || run.archiveRecovery
    ? '将请求停止本次实例。系统确认本轮训练进程退出后限时等待归档，正在回存的模型最多额外等待两分钟，受本单运行预算限制；到期保留原磁盘和产物并请求关机，未归档产物仍待明确恢复。按实际确认关机前的运行用量结算，未消费冻结余额在停止和对账后释放；请等待状态完成。'
    : '将结束本实例中您自己的训练任务，等待产物回存后请求停止。按已确认的运行用量结算，未消费冻结余额在停止和对账后释放；请等待状态完成。'
  const accepted = await ElMessageBox.confirm(uiText(message), uiText('停止并结算'), { confirmButtonText: uiText('停止并结算'), cancelButtonText: uiText('继续运行'), type: 'warning' }).then(() => true).catch(() => false)
  if (accepted && valid()) await stopComputePaidRun(run.runId)
})
const prepareTraining = run => execute(run.runId, async (proof, valid) => {
  if (run.archiveRecovery) throw new Error('归档恢复订单仅取回原产物，不能启动新训练')
  const response = await refreshComputeHealth(run.nodeId, proof.platformToken)
  if (!valid()) return
  await ElMessageBox.alert(uiText(typeof response.data === 'string' ? response.data : '环境检查已提交。请在训练配置中等待实例就绪后开始训练。'), uiText('训练环境'))
  if (valid()) await router.push({ path: '/algorithm-training', query: { nodeId: run.nodeId } })
})
const activeRun = nodeId => visibleRuns.value.find(run => String(run.nodeId) === String(nodeId))
const recoverableRun = nodeId => runs.value.find(run => String(run.nodeId) === String(nodeId)
  && !run.archiveRecovery && showArchiveRecovery(run))
defineExpose({ recoverableRun, recoverArchive, recoveryActionLabel, start, stop, settlementErrors, prepareTraining, activeRun, busy })
onMounted(async () => {
  const epoch = revision
  try {
    const response = await getComputeBillingCapabilities()
    if (current(identity, epoch)) {
      capabilities.value = response.data || capabilities.value
      if (canReadRuns()) await refreshRuns()
    }
  } catch { /* Existing free-resource flow remains available. */ }
  window.addEventListener('modelHubAuthChanged', reset)
  timer = setInterval(() => {
    try { identity.assertCurrent() } catch { reset(); return }
    if (canReadRuns()) refreshRuns()
  }, 10000)
})
onUnmounted(() => { active = false; clearInterval(timer); window.removeEventListener('modelHubAuthChanged', reset) })
</script>

<style scoped>
.billing-panel { max-width: 1280px; margin: 0 auto 16px; }
.account-line, .paid-run { display: flex; gap: 12px; align-items: center; justify-content: space-between; padding: 10px 0; }
.account-line { min-height: 0; box-sizing: border-box; gap: 24px; padding: 14px 20px; border-radius: 12px; background: #f5f8ff; }
.account-summary { display: flex; flex-direction: row; align-items: center; flex-wrap: wrap; gap: 8px 16px; min-width: 0; }
.account-label { display: flex; align-items: center; gap: 8px; color: #526482; font-size: 13px; font-weight: 500; line-height: 20px; }
.account-label .el-icon { color: #2454d6; font-size: 17px; }
.account-amount { color: #172b4d; font-size: 24px; font-weight: 600; line-height: 1.2; letter-spacing: -0.6px; font-variant-numeric: tabular-nums; overflow-wrap: anywhere; }
.account-fraction { color: #526482; font-size: 15px; font-weight: 500; letter-spacing: 0; }
.account-placeholder { min-height: 0; display: flex; align-items: center; color: #64748b; font-size: 14px; }
.account-query { flex-shrink: 0; min-height: 38px; padding: 0 16px; border-color: #dce5fa; border-radius: 8px; background: #fff; color: #2454d6; font-weight: 500; }
.account-query:not(:disabled):hover { background: #edf2ff; border-color: #b5c8ff; }
.account-query:focus-visible { outline: 2px solid #2454d6; outline-offset: 3px; }
.billing-panel > .el-alert { margin-top: 12px; }
.paid-run span, .paid-run small { display: block; margin-top: 5px; color: #606266; }
.paid-run { border-top: 1px solid #eee; margin-top: 8px; }
.run-actions { display: flex; flex-wrap: wrap; gap: 8px; justify-content: flex-end; }
@media (max-width: 700px) { .paid-run { align-items: flex-start; flex-direction: column; } .account-line { flex-wrap: wrap; gap: 12px; padding: 14px 16px; } .account-amount { font-size: 22px; } .account-fraction { font-size: 14px; } .account-query { margin-left: auto; } }
/* Compact variant: a balance pill for page headers. */
.billing-panel.compact { max-width: 440px; margin: 0; }
.billing-panel.compact .account-line { min-height: 0; flex-wrap: nowrap; gap: 16px; padding: 6px 6px 6px 14px; border: 1px solid #e3eafb; border-radius: 10px; background: #f7f9ff; }
.billing-panel.compact .account-summary { gap: 4px 12px; }
.billing-panel.compact .account-amount { font-size: 20px; letter-spacing: -0.3px; }
.billing-panel.compact .account-fraction { font-size: 13px; }
.billing-panel.compact .account-placeholder { font-size: 13px; }
.billing-panel.compact .account-query { min-height: 32px; margin-left: 0; padding: 0 12px; }
.billing-panel.compact > .el-alert { margin-top: 8px; }
</style>
