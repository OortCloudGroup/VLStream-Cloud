<template>
  <section class="compute-market" v-loading="loading">
    <header class="market-header">
      <div class="market-heading">
        <h2 class="market-title">{{ marketText('算力市场') }}</h2>
        <p class="market-subtitle">{{ marketText('按需选择 GPU 算力，用于模型训练') }}</p>
      </div>
      <div class="market-header-side">
        <el-button v-if="route.query.returnTo === 'training'" type="primary" @click="router.push('/algorithm-training')">{{ marketText('返回训练配置') }}</el-button>
        <ComputeBillingPanel ref="billingPanel" compact :resources="resources" :inline-actions="false" @changed="load" />
      </div>
    </header>
    <div v-if="resources.length" class="market-filter" role="group" :aria-label="marketText('算力市场')">
      <button v-for="filter in marketFilters" :key="filter.value" type="button" class="filter-option" :class="{ active: billingFilter === filter.value }" :aria-pressed="billingFilter === filter.value" @click="billingFilter = filter.value">{{ marketText(filter.label) }}<span class="filter-count">{{ marketStats[filter.value] }}</span></button>
    </div>
    <div ref="marketScroll" class="market-scroll">
      <el-alert v-if="marketError" class="market-error" show-icon type="warning" :closable="false" :title="marketText(marketError)" />
      <el-empty v-if="!loading && !resources.length && !marketError" :description="marketText('暂无已发布算力')" />
      <el-empty v-else-if="!loading && resources.length && !filteredResources.length" :description="marketText('暂无匹配资源')" />
      <div class="cards">
        <article v-for="item in pagedResources" :key="item.id" class="compute-card" :class="{ selected: item.id === route.query.nodeId, 'tone-free': item.billingType === 'FREE' }" :aria-label="marketResourceName(item)" data-i18n-ignore-attributes :data-resource-id="item.id">
          <header class="card-hero">
            <div class="hero-top">
              <span class="machine-meta" data-i18n-ignore :title="marketResourceName(item)">{{ marketResourceName(item) || marketText('名称未提供') }}</span>
              <span class="status-pill" :class="'status-' + marketAvailability(item).tone"><i class="status-dot" aria-hidden="true"></i>{{ marketText(marketAvailability(item).label) }}</span>
            </div>
            <h3 class="gpu-model">{{ splitMarketGpuLabel(getMarketSpecifications(item)?.gpuLabel || item.gpuModel).model || marketText('规格未登记') }}</h3>
            <p v-if="splitMarketGpuLabel(getMarketSpecifications(item)?.gpuLabel || item.gpuModel).memory" class="gpu-memory"><strong>{{ splitMarketGpuLabel(getMarketSpecifications(item)?.gpuLabel || item.gpuModel).memory }}</strong><span>{{ splitMarketGpuLabel(getMarketSpecifications(item)?.gpuLabel || item.gpuModel).unit }}</span><em>{{ marketText('显存') }}</em></p>
            <el-icon class="hero-mark" aria-hidden="true"><Cpu /></el-icon>
          </header>
          <div class="resource-specs">
            <template v-if="getMarketSpecifications(item)">
              <div class="metric-grid" :title="getMarketSpecifications(item).note ? marketText(getMarketSpecifications(item).note) : null">
                <div class="metric">
                  <span class="metric-label">CPU</span>
                  <strong class="metric-value">{{ marketCpuParts(getMarketSpecifications(item), marketText).value }}</strong>
                  <span class="metric-detail" :title="marketCpuParts(getMarketSpecifications(item), marketText).detail">{{ marketCpuParts(getMarketSpecifications(item), marketText).detail }}</span>
                </div>
                <div class="metric">
                  <span class="metric-label">{{ marketText('内存') }}</span>
                  <strong class="metric-value">{{ getMarketSpecifications(item).memory }}</strong>
                  <span class="metric-detail">{{ marketText(getMarketSpecifications(item).shared ? '共享主机配置' : '每GPU分配') }}</span>
                </div>
                <div class="metric">
                  <span class="metric-label">{{ marketText('硬盘') }}</span>
                  <strong class="metric-value">{{ getMarketSpecifications(item).systemDisk }}</strong>
                  <span class="metric-detail">{{ getMarketSpecifications(item).dataDiskShared ? marketText('与系统盘共用') : getMarketSpecifications(item).dataDisk ? marketText('数据盘') + ' ' + getMarketSpecifications(item).dataDisk : '' }}</span>
                </div>
              </div>
              <div class="spec-chips">
                <span v-if="getMarketSpecifications(item).cudaMax" class="spec-chip" :title="marketText('驱动报告的CUDA上限，不代表训练环境内置运行时版本')">CUDA ≤ {{ getMarketSpecifications(item).cudaMax }}</span>
                <span v-if="getMarketSpecifications(item).driver" class="spec-chip">{{ marketText('GPU驱动') }} {{ getMarketSpecifications(item).driver }}</span>
              </div>
            </template>
            <p v-else class="spec-unverified">{{ marketText('硬件规格待核验。') }}</p>
          </div>
          <div class="resource-price" :class="{ free: item.billingType === 'FREE', 'price-pending': item.billingType !== 'FREE' && marketPricePresentation(item) === null }">
            <div class="price-block">
              <div class="price-line"><strong>{{ item.billingType === 'FREE' ? marketText('免费') : marketPricePresentation(item)?.amount ?? marketText('价格待确认') }}</strong><small v-if="item.billingType !== 'FREE' && marketPricePresentation(item) !== null">{{ marketText(marketPricePresentation(item).unit) }}</small></div>
              <p v-if="!(item.billingType === 'FREE' && item.schedulingMode === 'SHARED_GPU_QUEUE')" class="price-note">{{ marketText(item.billingType === 'FREE' ? '整实例独享' : marketPricePresentation(item)?.reference ? '参考价 · 磁盘另费' : '确认报价后按用量结算') }}</p>
            </div>
            <div v-if="item.workUpOffer && !billingPanel?.activeRun(item.id) && !billingPanel?.recoverableRun(item.id)" class="price-actions">
              <a class="workup-link" :href="workUpDestination(item)" target="_blank" rel="noopener noreferrer">{{ marketText(item.billingType === 'FREE' ? '去 WorkUp 训练' : '去 WorkUp 查看报价') }}</a>
            </div>
            <div v-else class="price-actions">
              <template v-if="item.billingType === 'POINTS' && billingPanel?.activeRun(item.id)">
                <p class="price-note">{{ marketText(paidRunState(billingPanel.activeRun(item.id))) }}</p>
                <el-button v-if="billingPanel.activeRun(item.id).startFailureCode && ['CANCELLING', 'RELEASING'].includes(billingPanel.activeRun(item.id).state)" type="primary" disabled>{{ marketText('付费开机') }}</el-button>
                <el-button v-else-if="billingPanel.activeRun(item.id).physicallyStopped" disabled>{{ marketText('已关机') }}</el-button>
                <el-button v-else type="danger" plain :loading="billingPanel.busy === billingPanel.activeRun(item.id).runId" :disabled="['STOPPING', 'RELEASING', 'CANCELLING'].includes(billingPanel.activeRun(item.id).state)" @click="billingPanel.stop(billingPanel.activeRun(item.id))">{{ marketText('关机') }}</el-button>
                <el-button v-if="billingPanel.activeRun(item.id).state === 'RUNNING' && !billingPanel.activeRun(item.id).archiveRecovery" type="primary" :disabled="!!billingPanel.busy" @click="billingPanel.prepareTraining(billingPanel.activeRun(item.id))">{{ marketText('前往训练') }}</el-button>
                <p v-if="billingPanel.settlementErrors[billingPanel.activeRun(item.id).runId]" class="price-note">{{ marketText(billingPanel.settlementErrors[billingPanel.activeRun(item.id).runId]) }}</p>
                <p v-else-if="paidRunErrorPresentation(billingPanel.activeRun(item.id))" class="price-note">{{ marketText(paidRunErrorPresentation(billingPanel.activeRun(item.id)).message) }}</p>
              </template>
              <el-button v-else-if="item.billingType === 'POINTS' && billingPanel?.recoverableRun(item.id)" type="primary"
                :disabled="!!billingPanel.busy || !item.paidAdmissionEnabled"
                @click="billingPanel.recoverArchive(billingPanel.recoverableRun(item.id))">{{ marketText(billingPanel.recoveryActionLabel(billingPanel.recoverableRun(item.id))) }}</el-button>
              <el-button v-else-if="item.billingType === 'POINTS' && !['FREE', 'MINE'].includes(item.claimState)" disabled>{{ marketText(paidClaimLabel(item.claimState)) }}</el-button>
              <el-button v-else-if="item.canClaim" type="primary" :disabled="item.billingType === 'POINTS'" :loading="operating === item.id" @click="claim(item)">{{ marketText('占用整实例') }}</el-button>
              <el-button v-else-if="item.billingType === 'POINTS'" type="primary" :disabled="!item.paidAdmissionEnabled || item.operationPending || !['FREE', 'MINE'].includes(item.claimState) || (item.powerState !== 'STOPPED' && !(item.configurationManaged && item.provider === 'autodl' && item.powerState === 'UNKNOWN'))" @click="billingPanel?.start(item)">{{ marketText('付费开机') }}</el-button>
              <p v-if="item.billingType === 'POINTS' && item.paidUnavailableReason" class="price-note">{{ marketText(item.paidUnavailableReason) }}</p>
              <el-button v-else-if="item.schedulingMode === 'SHARED_GPU_QUEUE' && ['OCCUPIED', 'OWNED', 'UNKNOWN'].includes(item.executionOccupancy)" disabled>{{ marketText(item.executionOccupancy === 'UNKNOWN' ? '状态待确认' : '占用中') }}</el-button>
              <template v-else-if="item.schedulingMode === 'SHARED_GPU_QUEUE'">
                <el-button v-if="item.canRefreshEnvironment && item.executionOccupancy === 'FREE' && !item.schedulable" :loading="operating === item.id" @click="health(item)">{{ marketText('刷新环境') }}</el-button>
                <el-button type="primary" @click="router.push('/algorithm-training')">{{ marketText('前往训练') }}</el-button>
              </template>
            </div>
          </div>
          <p v-if="item.operationPending" class="status-note">{{ marketText('实例操作处理中') }}</p>
          <div v-if="item.billingType !== 'POINTS' && item.canQueryProvider && item.apiControl" class="detail-actions">
            <el-button v-if="item.canQueryProvider && item.apiControl" link type="primary" :loading="operating === item.id" @click="refresh(item)">{{ marketText('查询厂商状态') }}</el-button>
            <el-button v-if="item.canQueryProvider && item.operationPending && item.apiControl" link type="primary" :loading="operating === item.id" @click="refresh(item, true)">{{ marketText('恢复挂起记录') }}</el-button>
          </div>
          <div v-if="(item.claimState === 'MINE' && (item.billingType !== 'POINTS' || item.workspaceDirty)) || (item.billingType !== 'POINTS' && (item.canOperate || (item.canRefreshEnvironment && item.schedulingMode !== 'SHARED_GPU_QUEUE'))) || item.canManage" class="card-actions">
            <el-button v-if="item.claimState === 'MINE' && (item.billingType !== 'POINTS' || item.workspaceDirty)" :loading="operating === item.id" @click="release(item)">{{ marketText('释放占用') }}</el-button>
            <el-button v-if="item.canOperate && item.billingType !== 'POINTS'" type="primary" :loading="operating === item.id" :disabled="item.operationPending || item.capacityState === 'UNAVAILABLE' || item.provider === 'self' || item.powerState === 'RUNNING'" @click="power(item, 'start')">{{ marketText(item.apiControl ? '启动实例' : '开机指引') }}</el-button>
            <el-button v-if="item.canOperate && item.billingType !== 'POINTS'" :disabled="item.operationPending || item.taskCount > 0 || item.provider === 'self' || item.powerState === 'STOPPED'" :loading="operating === item.id" @click="power(item, 'stop')">{{ marketText(item.apiControl ? '停止实例' : '关机指引') }}</el-button>
            <el-button v-if="item.billingType !== 'POINTS' && (item.canRefreshEnvironment || item.canOperate) && item.schedulingMode !== 'SHARED_GPU_QUEUE'" type="primary" plain :disabled="item.operationPending || (item.schedulingMode !== 'SHARED_GPU_QUEUE' && item.powerState !== 'RUNNING')" :loading="operating === item.id" @click="health(item)">{{ marketText('刷新环境') }}</el-button>
            <el-button v-if="item.canManage" class="manage-action" link @click="router.push({ path: '/compute-management', query: { ...route.query, nodeId: item.id } })">{{ marketText('管理') }}<el-icon><ArrowRight /></el-icon></el-button>
          </div>
        </article>
      </div>
      <el-pagination v-if="filteredResources.length > marketPageSizes[0]" class="market-pagination" v-model:current-page="page" v-model:page-size="pageSize" :page-sizes="marketPageSizes" :pager-count="5" background :total="filteredResources.length" layout="total, sizes, prev, pager, next" />
    </div>
  </section>
</template>
<script setup>
import { ref, computed, watch, onMounted, onUnmounted } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessageBox } from 'element-plus'
import { ArrowRight, Cpu } from '@element-plus/icons-vue'
import { listMarketForDisplay, requestPublicComputePower, claimComputeInstance, releaseComputeClaim, refreshPublicComputeProviderState, refreshComputeHealth } from '@/api/compute'
import { translateUiMessage as uiText } from '@/i18n'
import { requireComputePlatformAuthorization, isComputeAuthorizationCurrent, bindComputeDraftToActor } from '@/utils/computePlatformAuth'
import { captureComputeIdentity } from '@/utils/computeIdentityRequest'
import { marketResourceName, marketPricePresentation, marketDisplayResources, marketAvailability } from '@/utils/computeMarketPresentation'
import { workUpDestination } from '@/utils/workUpComputeMarket.mjs'
import { getMarketSpecifications, splitMarketGpuLabel, marketCpuParts } from '@/utils/computeMarketSpecifications'
import ComputeBillingPanel from './components/ComputeBillingPanel.vue'
import { paidRunState, paidRunErrorPresentation, paidClaimLabel } from '@/utils/computeBillingPresentation.mjs'
const billingPanel = ref(null)
const marketText = uiText
const route = useRoute(), router = useRouter()
const resources = ref([]), operating = ref('')
const loadPending = ref(false)
const initialLoadFinished = ref(false)
const loading = computed(() => loadPending.value && !initialLoadFinished.value)
const marketError = ref('')
// Page sizes divide evenly into 2/3/4/6 grid columns, so the last row is never half empty.
const marketPageSizes = [12, 24, 48]
const page = ref(1), pageSize = ref(marketPageSizes[0])
const marketScroll = ref(null)
const billingFilter = ref('ALL')
const marketFilters = [{ value: 'ALL', label: '全部' }, { value: 'FREE', label: '免费' }, { value: 'PAID', label: '收费' }]
const isFreeResource = item => item.billingType === 'FREE'
const marketStats = computed(() => {
  const free = resources.value.filter(isFreeResource).length
  return { ALL: resources.value.length, FREE: free, PAID: resources.value.length - free }
})
const filteredResources = computed(() => billingFilter.value === 'ALL' ? resources.value
  : resources.value.filter(item => (billingFilter.value === 'FREE') === isFreeResource(item)))
const pagedResources = computed(() => filteredResources.value.slice((page.value - 1) * pageSize.value, page.value * pageSize.value))
watch(() => filteredResources.value.length, length => { page.value = Math.min(page.value, Math.max(1, Math.ceil(length / pageSize.value))) })
watch(billingFilter, () => { page.value = 1 })
watch(pageSize, () => { page.value = 1 })
watch([page, pageSize], () => marketScroll.value?.scrollTo({ top: 0 }), { flush: 'post' })
let marketActive = true, marketRevision = 0, loadEpoch = 0, operationEpoch = 0
let pageIdentity = captureComputeIdentity()
const invalidateMarket = () => {
  marketRevision++; loadEpoch++; operationEpoch++
  resources.value = []; loadPending.value = false; operating.value = ''; marketError.value = ''
  initialLoadFinished.value = false
}
const ensureMarketIdentity = () => {
  try { pageIdentity.assertCurrent(); return false } catch {
    invalidateMarket(); pageIdentity = captureComputeIdentity(); return true
  }
}
const currentMarketRequest = (request, epoch) => {
  if (!marketActive || request.revision !== marketRevision || request.epoch !== epoch) return false
  try { request.identity.assertCurrent(); return true } catch { return false }
}
const beginOperation = item => {
  ensureMarketIdentity()
  operating.value = ''
  return { id: item.id, epoch: ++operationEpoch, revision: marketRevision, identity: captureComputeIdentity() }
}
const currentOperation = request => currentMarketRequest(request, operationEpoch)
const load = async () => {
  if (!marketActive) return
  ensureMarketIdentity()
  const request = { epoch: ++loadEpoch, revision: marketRevision, identity: captureComputeIdentity() }
  loadPending.value = true
  try {
    const response = await listMarketForDisplay()
    if (!currentMarketRequest(request, loadEpoch)) return
    resources.value = marketDisplayResources(response.data || [])
    marketError.value = ''
  } catch {
    if (currentMarketRequest(request, loadEpoch)) marketError.value = '加载失败，请刷新重试'
  } finally {
    if (currentMarketRequest(request, loadEpoch)) {
      initialLoadFinished.value = true
      loadPending.value = false
    }
  }
}
const runOperation = async (request, execute, title, failure, reloadOnFailure = false) => {
  if (!currentOperation(request)) return
  operating.value = request.id
  try {
    const response = await execute()
    if (!currentOperation(request)) return
    await ElMessageBox.alert(uiText(response.data), uiText(title))
    if (currentOperation(request)) await load()
  } catch (error) {
    if (!currentOperation(request)) return
    await ElMessageBox.alert(uiText(error.data?.msg || error.data?.message || failure), uiText(title))
    if (reloadOnFailure && currentOperation(request)) await load()
  } finally { if (currentOperation(request)) operating.value = '' }
}
const power = async (item, action) => {
  const request = beginOperation(item)
  const needsAuthorization = true
  const proof = needsAuthorization ? await requireComputePlatformAuthorization(async context => { bindComputeDraftToActor(context); await router.replace({ query: { ...route.query, nodeId: item.id } }) }) : null
  if (!currentOperation(request) || needsAuthorization && !proof) return
  if (item.apiControl && !await ElMessageBox.confirm(uiText('将向厂商申请实例启停，可能产生费用或启动失败；停止不保证停止计费。请确认已核对实例与停机模式。'), item.name, { type: 'warning' }).then(() => true).catch(() => false)) return
  if (!currentOperation(request) || proof && !isComputeAuthorizationCurrent(proof)) return
  await runOperation(request, () => requestPublicComputePower(item.id, action, proof?.platformToken), '实例操作说明', '实例操作未完成，请刷新状态后重试')
}
const claim = async item => {
  const request = beginOperation(item)
  const proof = await requireComputePlatformAuthorization(context => { bindComputeDraftToActor(context); return router.replace({ query: { ...route.query, nodeId: item.id } }) })
  if (!currentOperation(request) || !proof || !isComputeAuthorizationCurrent(proof)) return
  await runOperation(request, () => claimComputeInstance(item.id, proof.platformToken), '整实例占用', '占用未完成，实例状态可能已变化，请刷新后重试', true)
}
const release = async item => {
  const request = beginOperation(item)
  const proof = await requireComputePlatformAuthorization()
  if (!currentOperation(request) || !proof || !isComputeAuthorizationCurrent(proof)) return
  if (!await ElMessageBox.confirm(uiText('释放前会删除该实例上的历史训练工作目录；已归档到 MinIO 的模型不受影响。随后实例回到空闲，确认释放？'), uiText('释放占用'), { type: 'warning' }).then(() => true).catch(() => false)) return
  if (!currentOperation(request) || !isComputeAuthorizationCurrent(proof)) return
  await runOperation(request, () => releaseComputeClaim(item.id, proof.platformToken), '释放占用', '释放未完成，请确认任务已结束且实例可连接后重试', true)
}
const refresh = async (item, recover = false) => {
  const request = beginOperation(item)
  const proof = await requireComputePlatformAuthorization()
  if (!currentOperation(request) || !proof || !isComputeAuthorizationCurrent(proof)) return
  if (recover && !await ElMessageBox.confirm(uiText('仅在十分钟后，厂商查询明确返回运行或停止终态时，恢复本地挂起记录；不会重发启停，请先核对厂商控制台。'), item.name, { type: 'warning' }).then(() => true).catch(() => false)) return
  if (!currentOperation(request) || !isComputeAuthorizationCurrent(proof)) return
  await runOperation(request, () => refreshPublicComputeProviderState(item.id, recover, proof.platformToken), '厂商状态查询', '厂商状态查询未完成，请刷新后重试', true)
}
const health = async item => {
  const request = beginOperation(item)
  const shared = item.schedulingMode === 'SHARED_GPU_QUEUE'
  const proof = shared ? null : await requireComputePlatformAuthorization()
  if (!currentOperation(request) || !shared && (!proof || !isComputeAuthorizationCurrent(proof))) return
  await runOperation(request, () => refreshComputeHealth(item.id, proof?.platformToken), '环境检查', '检查未完成，请刷新实例状态后重试', true)
}
let timer
const marketIdentityChanged = () => { ensureMarketIdentity(); load() }
const marketStorageChanged = () => { if (ensureMarketIdentity()) load() }
onMounted(() => {
  window.addEventListener('modelHubAuthChanged', marketIdentityChanged)
  window.addEventListener('storage', marketStorageChanged)
  load()
  timer = setInterval(() => {
    const changed = ensureMarketIdentity()
    if (changed || (!loadPending.value && !operating.value)) load()
  }, 15000)
})
onUnmounted(() => {
  marketActive = false; invalidateMarket(); clearInterval(timer)
  window.removeEventListener('modelHubAuthChanged', marketIdentityChanged)
  window.removeEventListener('storage', marketStorageChanged)
})
</script>
<style scoped>

.market-scroll { flex: 1; min-height: 0; overflow: auto; padding: 16px 6px; }
.compute-market { display: flex; flex-direction: column; height: 100%; padding: 0 24px; width: 100%; min-width: 0; box-sizing: border-box; color: #1f2533; background: #fff; }
.market-header { flex: none; width: 100%; box-sizing: border-box; display: flex; align-items: flex-end; justify-content: space-between; flex-wrap: wrap; gap: 16px; padding: 20px 6px 0; }
.market-heading { min-width: 0; }
.market-title { margin: 0; color: #172b4d; font-size: 20px; font-weight: 600; line-height: 28px; letter-spacing: -0.2px; }
.market-subtitle { margin: 4px 0 0; color: #8a93a6; font-size: 13px; line-height: 20px; }
.market-header-side { display: flex; align-items: center; justify-content: flex-end; flex-wrap: wrap; gap: 12px; min-width: 0; }
.market-filter { flex: none; width: 100%; margin: 16px 0 0; padding: 0 6px; box-sizing: border-box; display: flex; flex-wrap: wrap; gap: 8px; }
.filter-option { display: inline-flex; align-items: center; gap: 6px; height: 32px; padding: 0 8px 0 14px; border: 1px solid #e3e8f2; border-radius: 999px; background: #fff; color: #526482; font: inherit; font-size: 13px; cursor: pointer; transition: border-color 0.2s, color 0.2s, background-color 0.2s; }
.filter-option:hover { border-color: #b5c8ff; color: #2454d6; }
.filter-option:focus-visible { outline: 2px solid #2454d6; outline-offset: 2px; }
.filter-option.active { border-color: #2454d6; background: #2454d6; color: #fff; }
.filter-count { min-width: 18px; padding: 0 6px; box-sizing: border-box; border-radius: 999px; background: #f0f3f9; color: #526482; font-size: 12px; line-height: 18px; text-align: center; font-variant-numeric: tabular-nums; }
.filter-option.active .filter-count { background: rgba(255, 255, 255, 0.22); color: #fff; }
.market-error { margin: 0 0 16px; }
/* Fill the width: cards stay 360px+ so metric values never truncate; columns grow with the screen. */
.cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(360px, 1fr)); gap: 16px; align-items: stretch; }
.compute-card { position: relative; display: flex; flex-direction: column; min-width: 0; border: 1px solid #e6ebf5; border-radius: 12px; background: #fff; overflow: hidden; box-shadow: 0 1px 2px rgba(23, 34, 64, 0.04); transition: border-color 0.2s, box-shadow 0.2s; }
.compute-card:hover { border-color: #c9d7fb; box-shadow: 0 10px 24px -16px rgba(36, 84, 214, 0.35); }
.compute-card.selected { border-color: var(--el-color-primary); box-shadow: 0 0 0 1px var(--el-color-primary); }
@media (prefers-reduced-motion: reduce) { .compute-card, .filter-option { transition: none; } }
.card-hero { position: relative; overflow: hidden; padding: 16px 20px 14px; background: #f3f6ff; border-bottom: 1px solid #e9eef8; }
.tone-free .card-hero { background: #f1f9f4; border-bottom-color: #e3f1e8; }
.hero-top { position: relative; z-index: 1; display: flex; align-items: center; justify-content: space-between; gap: 12px; }
.machine-meta { min-width: 0; overflow: hidden; color: #8a93a6; font-size: 12px; line-height: 18px; white-space: nowrap; text-overflow: ellipsis; }
.status-pill { flex: none; display: inline-flex; align-items: center; gap: 6px; height: 22px; padding: 0 9px; border-radius: 999px; background: rgba(255, 255, 255, 0.85); color: #526482; font-size: 12px; font-weight: 500; }
.status-dot { width: 7px; height: 7px; border-radius: 50%; background: #98a2b3; }
.status-idle { color: #1f7a4d; } .status-idle .status-dot { background: #22a06b; box-shadow: 0 0 0 3px rgba(34, 160, 107, 0.16); }
.status-busy { color: #a55d07; } .status-busy .status-dot { background: #e8890c; }
.status-mine { color: #2454d6; } .status-mine .status-dot { background: #2454d6; }
.status-queue { color: #4f5d7a; } .status-queue .status-dot { background: #6b7a99; }
.gpu-model { position: relative; z-index: 1; margin: 8px 0 0; color: #172b4d; font-size: 18px; font-weight: 600; line-height: 24px; letter-spacing: -0.2px; overflow-wrap: anywhere; }
.gpu-memory { position: relative; z-index: 1; display: flex; align-items: baseline; gap: 4px; margin: 4px 0 0; }
.gpu-memory strong { color: #172b4d; font-size: 30px; font-weight: 700; line-height: 36px; letter-spacing: -0.5px; font-variant-numeric: tabular-nums; }
.gpu-memory span { color: #526482; font-size: 14px; font-weight: 600; }
.gpu-memory em { margin-left: 6px; color: #8a93a6; font-size: 12px; font-style: normal; }
.hero-mark { position: absolute; right: -8px; bottom: -14px; color: #2454d6; font-size: 92px; opacity: 0.07; pointer-events: none; }
.tone-free .hero-mark { color: #1f8a4c; }
.resource-specs { flex: 1; display: flex; flex-direction: column; gap: 12px; padding: 16px 20px; }
.metric-grid { display: grid; grid-template-columns: repeat(3, minmax(0, 1fr)); gap: 8px; }
.metric { min-width: 0; display: flex; flex-direction: column; gap: 2px; padding: 10px 12px; border-radius: 8px; background: #f7f9fc; }
.metric-label { color: #8a93a6; font-size: 12px; line-height: 18px; }
.metric-value { overflow: hidden; color: #172b4d; font-size: 15px; font-weight: 600; line-height: 22px; white-space: nowrap; text-overflow: ellipsis; font-variant-numeric: tabular-nums; }
.metric-detail { min-height: 18px; overflow: hidden; display: -webkit-box; -webkit-box-orient: vertical; -webkit-line-clamp: 2; color: #8a93a6; font-size: 12px; line-height: 18px; overflow-wrap: anywhere; }
.spec-chips { display: flex; flex-wrap: wrap; gap: 6px; }
.spec-chip { display: inline-flex; align-items: center; height: 22px; padding: 0 8px; border: 1px solid #e6ebf5; border-radius: 6px; background: #fff; color: #526482; font-size: 12px; font-variant-numeric: tabular-nums; }
.spec-unverified { margin: 0; color: #999; font-size: 14px; line-height: 24px; }
.resource-price { display: flex; align-items: center; justify-content: space-between; flex-wrap: wrap; gap: 12px; min-height: 76px; box-sizing: border-box; padding: 14px 20px; border-top: 1px solid #eef1f6; background: #fafbfd; }
.price-block { min-width: 0; }
.price-line { display: flex; align-items: baseline; gap: 4px; flex-wrap: wrap; min-height: 28px; }
.price-line strong { color: #e5484d; letter-spacing: -0.3px; font-size: 22px; line-height: 28px; font-weight: 700; overflow-wrap: anywhere; }
.resource-price.free .price-line strong { color: #1f8a4c; }
.price-line small { font-size: 13px; color: #526482; }
.price-pending .price-line strong { font-size: 15px; color: #526482; font-weight: 600; }
.price-note { margin: 2px 0 0; color: #8a93a6; font-size: 12px; line-height: 18px; }
.price-actions { display: flex; flex-wrap: wrap; justify-content: flex-end; align-items: center; gap: 8px; margin-left: auto; }
.workup-link { padding: 7px 14px; color: var(--el-color-white); background: var(--el-color-primary); border-radius: 8px; text-decoration: none; font-size: 14px; text-align: center; }
.workup-link:hover { background: var(--el-color-primary-light-3); }
.price-actions .el-button { margin: 0; height: 32px; min-width: 88px; padding: 0 18px; border-radius: 8px; font-size: 14px; }
.price-actions .price-note { flex-basis: 100%; text-align: right; margin: 0; }
.price-actions .el-button.is-disabled { --el-button-disabled-bg-color: var(--el-color-primary-light-5); --el-button-disabled-border-color: var(--el-color-primary-light-5); }
.status-note { margin: 0; padding: 8px 20px; background: #fff8eb; color: #a46513; font-size: 12px; }
.detail-actions, .card-actions { display: flex; justify-content: flex-end; flex-wrap: wrap; gap: 10px; padding: 10px 20px; border-top: 1px solid #eef1f6; }
.detail-actions:empty { display: none; }
.card-actions .el-button { margin: 0; }
.market-pagination { flex-wrap: wrap; justify-content: flex-end; gap: 4px; margin-top: 20px; }
@media (max-width: 760px) {
  .compute-market { padding: 0 12px; }
  .market-header { padding-top: 16px; }
  .cards { grid-template-columns: 1fr; }
  .card-hero, .resource-specs, .resource-price { padding-left: 16px; padding-right: 16px; }
}
@media (max-width: 640px) {
  /* Keep the market usable inside the console's fixed-width navigation shell. */
  :global(.layout-container:has(.compute-market) .layout-header) { height: auto !important; }
  :global(.layout-container:has(.compute-market) .header-content) { flex-wrap: wrap; padding: 10px 16px 0; }
  :global(.layout-container:has(.compute-market) .logo) { min-width: 0; }
  :global(.layout-container:has(.compute-market) .header-right) { margin-left: auto; }
  :global(.layout-container:has(.compute-market) .top-menu) { order: 3; flex-basis: 100%; justify-content: flex-start; overflow-x: auto; }
  :global(.layout-container:has(.compute-market) .top-menu .menu-item) { flex-shrink: 0; white-space: nowrap; height: 44px; }
  :global(.layout-main:has(.compute-market)) { flex-direction: column; gap: 0; }
  :global(.layout-main:has(.compute-market) .layout-sidebar) { width: 100% !important; height: auto !important; margin-top: 0 !important; }
  :global(.layout-main:has(.compute-market) .sidebar-menu) { display: flex; width: 100%; height: auto !important; padding: 8px; box-sizing: border-box; overflow-x: auto; }
  :global(.layout-main:has(.compute-market) .sidebar-menu .el-menu-item) { flex-shrink: 0; }
  :global(.layout-content:has(> .compute-market)) { width: 100%; min-height: 0; margin-top: 0 !important; }


}
</style>
