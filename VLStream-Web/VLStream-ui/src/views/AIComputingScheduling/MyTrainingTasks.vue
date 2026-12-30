<template>
  <section class="compute-tasks">
    <header class="page-header">
      <div class="page-title-group">
        <h2 class="page-title">{{ $tp('算力任务') }}</h2>
        <p class="page-subtitle">{{ $tp('按服务器查看本租户的训练和推理任务，其他环境仅供查看') }}</p>
      </div>
      <div v-if="canConfigure || canTrain" class="page-actions">
        <el-button v-if="canConfigure" :icon="Setting" @click="goToCloudConfig">
          {{ $tp('云端配置') }}
        </el-button>
        <el-button v-if="canTrain" type="primary" :icon="Plus" @click="goToTraining">
          {{ $tp('创建训练任务') }}
        </el-button>
      </div>
    </header>

    <el-alert
      v-if="identityChanged"
      type="warning"
      :closable="false"
      show-icon
      class="page-alert"
      :title="$tp('登录身份已变化，请刷新页面后重新查看。')"
    >
      <el-button link type="primary" @click="reloadPage">{{ $tp('刷新页面') }}</el-button>
    </el-alert>

    <div class="workbench" v-loading="!initialized && loading">
      <!-- Left Independent Server List -->
      <aside class="server-panel" :aria-label="$tp('算力服务器')">
        <div class="server-panel-head">
          <h3 class="server-panel-title">
            <span>{{ $tp('算力服务器') }}</span>
            <span class="count-pill">{{ servers.length }}</span>
          </h3>
        </div>

        <div class="server-search-wrap">
          <el-input
            v-model="serverKeyword"
            size="small"
            clearable
            :prefix-icon="Search"
            :placeholder="$tp('搜索服务器名称')"
          />
        </div>

        <div v-if="filteredServers.length" class="server-list" role="listbox" :aria-label="$tp('算力服务器')">
          <button
            v-for="server in filteredServers"
            :key="server.serverId"
            type="button"
            role="option"
            class="server-item"
            :class="{
              'is-active': server.serverId === activeServerId,
              'is-idle': server.total === 0
            }"
            :aria-selected="server.serverId === activeServerId"
            @click="selectServer(server)"
          >
            <div class="server-item-top">
              <span class="server-name-wrap">
                <span
                  class="server-dot"
                  :class="{
                    'is-running': server.running > 0,
                    'is-queued': server.running === 0 && server.queued > 0
                  }"
                  aria-hidden="true"
                />
                <span class="server-name" data-i18n-ignore :title="serverLabel(server.serverName)">
                  {{ serverLabel(server.serverName) }}
                </span>
              </span>
            </div>
            <div class="server-item-metrics">
              <span class="server-kind-pair">
                <span>{{ $tp('训练') }} <strong>{{ server.training }}</strong></span>
                <span class="metric-sep" aria-hidden="true">·</span>
                <span>{{ $tp('推理') }} <strong>{{ server.inference }}</strong></span>
              </span>
              <span class="server-running-badge" :class="{ 'has-running': server.running > 0 }">
                {{ $tp('运行中') }} {{ server.running }}
              </span>
              <span v-if="server.queued > 0" class="server-queued-tag">
                {{ $tp('排队') }} {{ server.queued }}
              </span>
            </div>
          </button>
        </div>

        <div v-else-if="initialized && serverKeyword.trim()" class="server-empty">
          <p>{{ $tp('未找到匹配的服务器') }}</p>
          <el-button link type="primary" size="small" @click="serverKeyword = ''">
            {{ $tp('清空搜索') }}
          </el-button>
        </div>

        <div v-else-if="initialized" class="server-empty">
          <p>{{ error ? $tp('服务器列表加载失败') : $tp('暂无已分配的服务器') }}</p>
        </div>
      </aside>

      <!-- Right Compact Task View (Scoped Strictly to Active Server) -->
      <main class="main-panel">
        <div class="server-banner">
          <div class="server-banner-left">
            <span class="server-emblem" aria-hidden="true">
              <el-icon><Monitor /></el-icon>
            </span>
            <h3
              class="active-server-title"
              :data-i18n-ignore="Boolean(activeServerTitle)"
              :title="activeServerTitle"
            >
              {{ activeServerTitle || $tp(servers.length ? '请选择服务器' : '暂无已分配的服务器') }}
            </h3>
            <template v-if="activeServerId">
              <span class="banner-pill" :class="counts.running > 0 ? 'is-running' : 'is-muted'">
                <span class="pill-dot" aria-hidden="true" />
                {{ $tp('运行中') }} <strong>{{ counts.running }}</strong>
              </span>
              <span v-if="counts.queued > 0" class="banner-pill is-queued">
                <span class="pill-dot" aria-hidden="true" />
                {{ $tp('排队中') }} <strong>{{ counts.queued }}</strong>
              </span>
            </template>
          </div>

          <div class="server-banner-right">
            <span v-if="lastUpdatedText" class="refresh-hint">
              {{ $tp('每 15 秒自动更新') }} · <span data-i18n-ignore>{{ lastUpdatedText }}</span>
            </span>
            <el-button
              size="small"
              :icon="Refresh"
              :loading="loading && initialized"
              :disabled="identityChanged"
              @click="handleRefresh"
            >
              {{ $tp('刷新') }}
            </el-button>
          </div>
        </div>

        <div class="controls-bar">
          <div class="tabs-strip">
            <div class="kind-segmented" role="tablist" :aria-label="$tp('任务类型')">
              <button
                v-for="tab in kindTabs"
                :key="tab.value || 'ALL'"
                type="button"
                role="tab"
                class="kind-tab"
                :class="{ 'is-active': applied.kind === tab.value }"
                :aria-selected="applied.kind === tab.value"
                :disabled="!activeServerId && initialized"
                @click="selectKind(tab.value)"
              >
                <span>{{ $tp(tab.label) }}</span>
                <span class="kind-tab-count">{{ tab.count }}</span>
              </button>
            </div>
            <span v-if="activeServerId" class="match-summary">
              {{ $tp(hasRightFilters ? '筛选匹配 {count} 条' : '共 {count} 条任务', { count: total }) }}
            </span>
          </div>

          <div class="filter-row">
            <el-input
              v-model="draft.name"
              class="filter-keyword"
              :maxlength="100"
              clearable
              :prefix-icon="Search"
              :placeholder="$tp('搜索任务或摄像机')"
              @keyup.enter="applyFilters"
            />
            <el-select
              v-model="draft.state"
              class="filter-state"
              clearable
              :placeholder="$tp('全部状态')"
            >
              <el-option
                v-for="option in stateOptions"
                :key="option.value"
                :label="$tp(option.label)"
                :value="option.value"
              />
            </el-select>

            <div class="filter-actions">
              <el-button
                class="more-btn"
                :class="{ 'is-highlighted': moreOpen || hasAppliedTime }"
                :aria-expanded="moreOpen"
                @click="moreOpen = !moreOpen"
              >
                <el-icon class="btn-icon-left"><Clock /></el-icon>
                <span>{{ $tp('更多') }}</span>
                <span v-if="hasAppliedTime" class="more-badge">1</span>
                <el-icon class="btn-icon-right">
                  <ArrowUp v-if="moreOpen" />
                  <ArrowDown v-else />
                </el-icon>
              </el-button>

              <el-button
                type="primary"
                plain
                class="search-btn"
                :disabled="identityChanged"
                @click="applyFilters"
              >
                <span>{{ $tp('查询') }}</span>
                <span
                  v-if="hasPendingDraft"
                  class="draft-dot"
                  :title="$tp('有待应用的筛选条件')"
                  aria-hidden="true"
                />
              </el-button>

              <el-button :disabled="identityChanged" @click="resetFilters">
                {{ $tp('重置') }}
              </el-button>
            </div>
          </div>

          <!-- Collapsible Secondary Time Range Filter -->
          <div v-show="moreOpen" class="more-panel">
            <span class="more-label">{{ $tp('创建时间') }}</span>
            <div class="preset-group">
              <button
                v-for="preset in timePresets"
                :key="preset.key"
                type="button"
                class="preset-chip"
                :class="{ 'is-active': activePreset === preset.key }"
                @click="togglePreset(preset.key)"
              >
                {{ $tp(preset.label) }}
              </button>
            </div>
            <el-date-picker
              v-model="draft.dates"
              class="more-date-picker"
              size="small"
              type="datetimerange"
              value-format="YYYY-MM-DD HH:mm:ss"
              :range-separator="$tp('至')"
              :start-placeholder="$tp('开始时间')"
              :end-placeholder="$tp('结束时间')"
              clearable
              @change="activePreset = ''"
            />
            <div class="more-panel-actions">
              <el-button size="small" type="primary" :disabled="identityChanged" @click="applyFilters">
                {{ $tp('应用') }}
              </el-button>
              <el-button
                size="small"
                :disabled="!draft.dates && !hasAppliedTime"
                @click="clearTimeFilter"
              >
                {{ $tp('清空时间') }}
              </el-button>
            </div>
          </div>

          <!-- Applied Filter Summary Chips -->
          <div v-if="appliedChips.length" class="active-chips">
            <span v-for="chip in appliedChips" :key="chip.key" class="active-chip">
              <span>{{ $tp(chip.label) }}：</span>
              <span v-if="chip.raw" data-i18n-ignore>{{ chip.value }}</span>
              <span v-else>{{ $tp(chip.value) }}</span>
              <button
                type="button"
                class="chip-close"
                :aria-label="$tp('移除筛选')"
                @click="removeAppliedFilter(chip.key)"
              >
                ×
              </button>
            </span>
          </div>
        </div>

        <el-alert
          v-if="error && !identityChanged"
          type="error"
          :title="error"
          :closable="false"
          show-icon
          class="inline-alert"
        >
          <el-button link type="primary" @click="retryLoad">{{ $tp('重试') }}</el-button>
        </el-alert>

        <!-- Task Table Area -->
        <div class="table-wrap" v-loading="initialized && loading">
          <div v-if="initialized && !loading && !visibleRecords.length" class="table-empty">
            <span class="table-empty-icon" aria-hidden="true">
              <el-icon :size="20"><Monitor /></el-icon>
            </span>
            <p class="table-empty-title">{{ $tp(emptyStateTitle) }}</p>
            <p class="table-empty-desc">{{ $tp(emptyStateDescription) }}</p>
            <div class="table-empty-actions">
              <el-button v-if="error" size="small" type="primary" @click="retryLoad">
                {{ $tp('重试') }}
              </el-button>
              <el-button v-else-if="hasRightFilters" size="small" @click="resetFilters">
                {{ $tp('重置筛选') }}
              </el-button>
              <template v-else-if="activeServerId || !servers.length">
                <el-button
                  v-if="canConfigure && applied.kind !== 'TRAINING'"
                  size="small"
                  @click="goToCloudConfig"
                >
                  {{ $tp('云端配置') }}
                </el-button>
                <el-button
                  v-if="canTrain && applied.kind !== 'INFERENCE'"
                  size="small"
                  type="primary"
                  @click="goToTraining"
                >
                  {{ $tp('创建训练任务') }}
                </el-button>
              </template>
            </div>
          </div>

          <el-table
            v-else
            :data="visibleRecords"
            row-key="id"
            class="task-table"
            max-height="max(230px, calc(100dvh - 392px))"
            :empty-text="loading ? $tp('加载中') : $tp('暂无数据')"
          >
            <el-table-column :label="$tp('任务名称')" min-width="172">
              <template #default="{ row }">
                <div class="task-identity">
                  <div class="task-name-cell">
                    <span
                      class="kind-badge"
                      :class="row.kind === 'TRAINING' ? 'is-training' : 'is-inference'"
                    >
                      {{ $tp(row.kind === 'TRAINING' ? '训练' : '推理') }}
                    </span>
                    <span class="task-title" data-i18n-ignore :title="row.taskName || ''">
                      {{ row.taskName || '—' }}
                    </span>
                  </div>
                  <div class="origin-label" :title="row.environment">
                    {{ $tp(!row.environment ? '历史记录' : row.remote ? '其他环境' : '当前环境') }}
                    <span v-if="row.environment" data-i18n-ignore> · {{ row.environment }}</span>
                  </div>
                </div>
              </template>
            </el-table-column>

            <el-table-column :label="$tp('任务概况')" min-width="190">
              <template #default="{ row }">
                <template v-if="row.kind === 'TRAINING'">
                  <div v-if="hasNumericProgress(row.progress)" class="training-overview">
                    <div class="progress-track">
                      <div
                        class="progress-fill"
                        :class="progressFillClass(row.executionState)"
                        :style="{ width: `${formatProgress(row.progress)}%` }"
                      />
                    </div>
                    <span class="progress-pct">{{ formatProgress(row.progress) }}%</span>
                  </div>
                  <span v-else class="overview-muted">{{ $tp('等待开始') }}</span>
                  <span
                    v-if="row.modelName"
                    class="training-model-meta"
                    data-i18n-ignore
                    :title="row.modelName"
                  >
                    {{ row.modelName }}
                  </span>
                </template>

                <div v-else class="inference-overview">
                  <div class="inference-line">
                    <el-icon class="overview-icon" aria-hidden="true"><VideoCamera /></el-icon>
                    <span class="inference-camera" data-i18n-ignore :title="row.cameraName || ''">
                      {{ row.cameraName || '—' }}
                    </span>
                    <span class="stream-tag" :class="{ 'is-live': row.executionState === 'RUNNING' }">
                      {{ $tp(sourceInfo[row.source]?.label || '推理') }}
                    </span>
                  </div>
                  <div class="inference-line">
                    <el-icon class="overview-icon" aria-hidden="true"><Cpu /></el-icon>
                    <span class="inference-model" data-i18n-ignore :title="row.modelName || ''">
                      {{ row.modelName || '—' }}
                    </span>
                  </div>
                </div>
              </template>
            </el-table-column>

            <el-table-column :label="$tp('状态')" width="96">
              <template #default="{ row }">
                <span class="state-pill" :class="`tone-${stateTone(row.executionState)}`">
                  <span class="state-dot" aria-hidden="true" />
                  <span :data-i18n-ignore="!isKnownState(row.executionState)">
                    {{ isKnownState(row.executionState) ? $tp(stateLabel(row.executionState)) : (row.executionState || '—') }}
                  </span>
                </span>
              </template>
            </el-table-column>

            <el-table-column :label="$tp('创建时间')" width="158">
              <template #default="{ row }">
                <span class="time-text" data-i18n-ignore>{{ row.createTime || '—' }}</span>
              </template>
            </el-table-column>

            <el-table-column :label="$tp('操作')" width="80" align="right" fixed="right">
              <template #default="{ row }">
                <el-button
                  v-if="row.canOpen"
                  link
                  type="primary"
                  class="row-action-btn"
                  @click="openRow(row)"
                >
                  {{ $tp(sourceInfo[row.source].action) }}
                </el-button>
                <span v-else class="row-dash">{{ $tp('只读') }}</span>
              </template>
            </el-table-column>
          </el-table>
        </div>

        <footer class="table-footer">
          <span class="footer-note">{{ $tp('仅展示已分配至当前服务器的训练任务与摄像机推理流程') }}</span>
          <el-pagination
            background
            size="small"
            :current-page="current"
            :page-size="size"
            :total="activeServerId ? total : 0"
            :page-sizes="[10, 20, 50, 100]"
            layout="total, sizes, prev, pager, next"
            @current-change="handlePageChange"
            @size-change="handleSizeChange"
          />
        </footer>
      </main>
    </div>
  </section>
</template>

<script setup>
import { computed, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  ArrowDown,
  ArrowUp,
  Clock,
  Cpu,
  Monitor,
  Plus,
  Refresh,
  Search,
  Setting,
  VideoCamera
} from '@element-plus/icons-vue'
import { listComputeTasks } from '@/api/compute'
import { translatePhrase, translateUiMessage } from '@/i18n'
import { authManager } from '@/utils/auth'

const POLL_INTERVAL_MS = 15000

const sourceInfo = Object.freeze({
  TRAINING: { label: '训练', action: '算法训练', path: '/algorithm-training' },
  CAMERA: { label: '持续检测', action: '云端配置', path: '/cloud-algorithm-config' },
  SCHEDULE: { label: '定时检测', action: '任务配置', path: '/algorithm-task' },
  REVIEW: { label: '设备复核', action: '设备管理', path: '/vlstream/device' }
})

const stateOptions = [
  { value: 'AWAITING_EVENT', label: '等待告警', tone: 'muted' },
  { value: 'UNKNOWN', label: '待确认', tone: 'warning' },
  { value: 'DEGRADED', label: '部分异常', tone: 'warning' },
  { value: 'PENDING', label: '待启动', tone: 'muted' },
  { value: 'QUEUED', label: '排队中', tone: 'warning' },
  { value: 'PREPARING', label: '准备中', tone: 'primary' },
  { value: 'RUNNING', label: '运行中', tone: 'running' },
  { value: 'ARCHIVING', label: '回存中', tone: 'indigo' },
  { value: 'STOPPING', label: '停止中', tone: 'warning' },
  { value: 'COMPLETED', label: '已完成', tone: 'success' },
  { value: 'FAILED', label: '失败', tone: 'danger' },
  { value: 'CANCELLED', label: '已取消', tone: 'muted' },
  { value: 'STOPPED', label: '已停止', tone: 'muted' },
  { value: 'DISABLED', label: '已停用', tone: 'muted' },
  { value: 'SKIPPED', label: '已跳过', tone: 'muted' }
]
const stateMap = Object.fromEntries(stateOptions.map(item => [item.value, item]))

const timePresets = [
  { key: '24h', label: '近 24 小时' },
  { key: '7d', label: '近 7 天' },
  { key: '30d', label: '近 30 天' }
]

const router = useRouter()
const route = useRoute()

const identity = authManager.getIdentitySnapshot()
const identityChanged = ref(false)
let disposed = false
let requestSeq = 0
let activeBgSeq = 0
let backgroundLoading = false
let timer = null

const servers = ref([])
const activeServerId = ref(null)
const serverKeyword = ref('')

const records = ref([])
const total = ref(0)
const current = ref(1)
const size = ref(20)
const counts = ref({ total: 0, training: 0, inference: 0, running: 0, queued: 0 })

const canTrain = ref(false)
const canConfigure = ref(false)

const loading = ref(false)
const initialized = ref(false)
const error = ref('')
const lastUpdatedText = ref('')

const moreOpen = ref(false)
const activePreset = ref('')

// Unconfirmed draft filter controls (never auto-submitted by polling)
const draft = reactive({
  name: '',
  state: '',
  dates: null
})

// Confirmed filter conditions used by loadTasks, pagination, refresh, and 15s polling
const applied = reactive({
  serverId: null,
  kind: '',
  state: '',
  name: '',
  start: '',
  end: ''
})

const isCurrent = () => !disposed && authManager.isIdentityCurrent(identity)

function normalizeId(value) {
  if (value === null || value === undefined || value === '') return null
  return String(value)
}

function toSafeCount(value) {
  const num = Number(value)
  return Number.isFinite(num) && num >= 0 ? num : 0
}

function pad2(num) {
  return String(num).padStart(2, '0')
}

function formatDateTime(date) {
  return `${date.getFullYear()}-${pad2(date.getMonth() + 1)}-${pad2(date.getDate())} ${pad2(date.getHours())}:${pad2(date.getMinutes())}:${pad2(date.getSeconds())}`
}

function formatClock(date) {
  return `${pad2(date.getHours())}:${pad2(date.getMinutes())}:${pad2(date.getSeconds())}`
}

function extractErrorMessage(err) {
  const raw = err?.response?.data?.msg || err?.response?.data?.message || err?.message
  if (typeof raw === 'string' && raw.trim()) return translateUiMessage(raw.trim())
  return translatePhrase('加载算力任务失败，请稍后重试')
}

function stopPolling() {
  if (timer !== null) {
    window.clearInterval(timer)
    timer = null
  }
}

function markIdentityChanged() {
  stopPolling()
  ++requestSeq
  backgroundLoading = false
  if (disposed) return
  identityChanged.value = true
  loading.value = false
  servers.value = []
  records.value = []
  activeServerId.value = null
  total.value = 0
  counts.value = { total: 0, training: 0, inference: 0, running: 0, queued: 0 }
  canTrain.value = false
  canConfigure.value = false
}

function reloadPage() {
  window.location.reload()
}

function redirectIfCloudTab(tabValue) {
  const tab = Array.isArray(tabValue) ? tabValue[0] : tabValue
  if (tab === 'cloud') {
    stopPolling()
    ++requestSeq
    router.replace('/compute-management')
    return true
  }
  return false
}

const isKnownState = state => Boolean(state && stateMap[state])
const stateLabel = state => stateMap[state]?.label || state || '—'
const stateTone = state => stateMap[state]?.tone || 'muted'

function hasNumericProgress(value) {
  return value !== null && value !== undefined && value !== '' && Number.isFinite(Number(value))
}

function formatProgress(value) {
  const pct = Math.round(Number(value))
  return Math.max(0, Math.min(100, pct))
}

function progressFillClass(state) {
  if (state === 'COMPLETED') return 'is-success'
  if (state === 'FAILED') return 'is-danger'
  if (['CANCELLED', 'STOPPED', 'DISABLED', 'SKIPPED'].includes(state)) return 'is-muted'
  return ''
}

// The legacy scheduler seeded English training-server names. Keep their original
// value searchable and never change the identifier used for task assignment.
function serverLabel(name) {
  const match = /^yolo(v?\d+(?:\.\d+)*)?\s+training server$/i.exec(name)
  if (!match) return name
  return [translatePhrase('小模型训练服务器'), match[1]].filter(Boolean).join(' ')
}

const filteredServers = computed(() => {
  const q = serverKeyword.value.trim().toLowerCase()
  if (!q) return servers.value
  return servers.value.filter(server => server.serverName.toLowerCase().includes(q)
    || serverLabel(server.serverName).toLowerCase().includes(q))
})

const activeServer = computed(() => {
  if (!activeServerId.value) return null
  return servers.value.find(server => server.serverId === activeServerId.value) || null
})

const activeServerTitle = computed(() => {
  if (activeServer.value) return serverLabel(activeServer.value.serverName)
  if (activeServerId.value) return activeServerId.value
  return ''
})

// Never render rows unless scoped to a single active server
const visibleRecords = computed(() => (activeServerId.value ? records.value : []))

const kindTabs = computed(() => [
  { value: '', label: '全部', count: counts.value.total },
  { value: 'TRAINING', label: '训练', count: counts.value.training },
  { value: 'INFERENCE', label: '推理', count: counts.value.inference }
])

const hasAppliedTime = computed(() => Boolean(applied.start || applied.end))

const hasRightFilters = computed(() => Boolean(
  applied.kind || applied.state || applied.name || applied.start || applied.end
))

function readDraftDateRange() {
  if (!Array.isArray(draft.dates)) return ['', '']
  return [draft.dates[0] || '', draft.dates[1] || '']
}

const hasPendingDraft = computed(() => {
  const [draftStart, draftEnd] = readDraftDateRange()
  return (
    draft.name.trim() !== applied.name
    || (draft.state || '') !== applied.state
    || draftStart !== applied.start
    || draftEnd !== applied.end
  )
})

const appliedChips = computed(() => {
  const chips = []
  if (applied.name) {
    chips.push({ key: 'name', label: '关键字', value: applied.name, raw: true })
  }
  if (applied.state) {
    chips.push({
      key: 'state',
      label: '状态',
      value: isKnownState(applied.state) ? stateLabel(applied.state) : applied.state,
      raw: !isKnownState(applied.state)
    })
  }
  if (applied.start || applied.end) {
    chips.push({
      key: 'time',
      label: '时间',
      value: `${applied.start || '—'} ~ ${applied.end || '—'}`,
      raw: true
    })
  }
  return chips
})

const emptyStateTitle = computed(() => {
  if (error.value) return '算力任务加载失败'
  if (!servers.value.length) return '暂无已分配的算力任务'
  if (!activeServerId.value) return '请选择左侧算力服务器'
  if (hasRightFilters.value) return '当前筛选条件下暂无匹配任务'
  return '当前服务器暂无算力任务'
})

const emptyStateDescription = computed(() => {
  if (error.value) return '请检查网络或服务状态后重试'
  if (!servers.value.length) return '有任务分配到 GPU 服务器后，将在这里显示'
  if (!activeServerId.value) return '选择一台服务器后查看其下的模型训练与摄像机推理任务'
  if (hasRightFilters.value) return '可调整筛选条件或重置后查看当前服务器的全部任务'
  return '已分配至当前服务器的训练任务与摄像机推理流程会显示在此处'
})

async function loadTasks({ background = false } = {}) {
  if (!isCurrent()) {
    markIdentityChanged()
    return
  }

  const seq = ++requestSeq
  if (background) {
    activeBgSeq = seq
    backgroundLoading = true
  } else {
    loading.value = true
    error.value = ''
  }

  const params = {
    serverId: applied.serverId ?? undefined,
    kind: applied.kind || undefined,
    state: applied.state || undefined,
    name: applied.name || undefined,
    start: applied.start || undefined,
    end: applied.end || undefined,
    current: current.value,
    size: size.value
  }

  try {
    const response = await listComputeTasks(params)
    if (!isCurrent()) {
      markIdentityChanged()
      return
    }
    if (seq !== requestSeq) return

    const data = response?.data || {}
    const nextServers = Array.isArray(data.servers)
      ? data.servers
        .filter(item => item && normalizeId(item.serverId) !== null)
        .map(item => ({
          serverId: String(item.serverId),
          serverName: item.serverName ? String(item.serverName) : String(item.serverId),
          total: toSafeCount(item.total),
          training: toSafeCount(item.training),
          inference: toSafeCount(item.inference),
          running: toSafeCount(item.running),
          queued: toSafeCount(item.queued)
        }))
      : []

    const effectiveServerId = normalizeId(data.serverId)
    const nextRecords = effectiveServerId && Array.isArray(data.records)
      ? data.records.map(item => ({
        id: item?.id == null ? '' : String(item.id),
        taskName: item?.taskName ? String(item.taskName) : '',
        kind: String(item?.kind || '').toUpperCase() === 'TRAINING' ? 'TRAINING' : 'INFERENCE',
        executionState: item?.executionState ? String(item.executionState) : '',
        progress: hasNumericProgress(item?.progress) ? Number(item.progress) : null,
        cameraName: item?.cameraName ? String(item.cameraName) : '',
        modelName: item?.modelName ? String(item.modelName) : '',
        createTime: item?.createTime ? String(item.createTime) : '',
        source: item?.source,
        environment: item?.environment || '',
        remote: item?.remote !== false,
        canOpen: item?.canOpen === true && item.remote === false && !!item.environment && !!sourceInfo[item.source]?.path
      }))
      : []

    const rawCounts = data.counts || {}
    const trainingCount = toSafeCount(rawCounts.training)
    const inferenceCount = toSafeCount(rawCounts.inference)
    const totalCount = rawCounts.total != null ? toSafeCount(rawCounts.total) : (trainingCount + inferenceCount)
    const nextTotal = effectiveServerId ? toSafeCount(data.total) : 0
    const nextSize = Number.isInteger(Number(data.size)) && Number(data.size) >= 1
      ? Number(data.size)
      : size.value
    const nextCurrent = Number.isInteger(Number(data.current)) && Number(data.current) >= 1
      ? Number(data.current)
      : current.value

    servers.value = nextServers
    activeServerId.value = effectiveServerId
    applied.serverId = effectiveServerId
    records.value = nextRecords
    total.value = nextTotal
    size.value = nextSize
    current.value = nextCurrent
    counts.value = {
      total: totalCount,
      training: trainingCount,
      inference: inferenceCount,
      running: toSafeCount(rawCounts.running),
      queued: toSafeCount(rawCounts.queued)
    }
    canTrain.value = Boolean(data.canTrain)
    canConfigure.value = Boolean(data.canConfigure)
    error.value = ''
    initialized.value = true
    lastUpdatedText.value = formatClock(new Date())

    const maxPage = Math.max(1, Math.ceil(nextTotal / nextSize))
    if (effectiveServerId && !nextRecords.length && nextTotal > 0 && nextCurrent > maxPage) {
      current.value = maxPage
      loadTasks({ background })
    }
  } catch (err) {
    if (!isCurrent()) {
      markIdentityChanged()
      return
    }
    if (seq !== requestSeq) return
    error.value = extractErrorMessage(err)
    initialized.value = true
  } finally {
    if (background && seq === activeBgSeq) backgroundLoading = false
    if (!background && seq === requestSeq) loading.value = false
  }
}

function selectServer(server) {
  if (!isCurrent()) {
    markIdentityChanged()
    return
  }
  const nextId = normalizeId(server?.serverId)
  if (!nextId) return
  if (nextId === activeServerId.value && !error.value && !loading.value) return
  activeServerId.value = nextId
  applied.serverId = nextId
  records.value = []
  total.value = 0
  counts.value = {
    total: toSafeCount(server?.total),
    training: toSafeCount(server?.training),
    inference: toSafeCount(server?.inference),
    running: toSafeCount(server?.running),
    queued: toSafeCount(server?.queued)
  }
  current.value = 1
  loadTasks()
}

function selectKind(kind) {
  if (!isCurrent()) {
    markIdentityChanged()
    return
  }
  if (applied.kind === kind && !error.value) return
  applied.kind = kind
  current.value = 1
  loadTasks()
}

function applyFilters() {
  if (!isCurrent()) {
    markIdentityChanged()
    return
  }
  const [draftStart, draftEnd] = readDraftDateRange()
  applied.name = draft.name.trim()
  applied.state = draft.state || ''
  applied.start = draftStart
  applied.end = draftEnd
  current.value = 1
  loadTasks()
}

function resetFilters() {
  if (!isCurrent()) {
    markIdentityChanged()
    return
  }
  draft.name = ''
  draft.state = ''
  draft.dates = null
  activePreset.value = ''
  applied.kind = ''
  applied.name = ''
  applied.state = ''
  applied.start = ''
  applied.end = ''
  current.value = 1
  loadTasks()
}

function togglePreset(presetKey) {
  if (activePreset.value === presetKey) {
    activePreset.value = ''
    draft.dates = null
    return
  }
  const end = new Date()
  const start = new Date(end.getTime())
  if (presetKey === '24h') start.setHours(start.getHours() - 24)
  else if (presetKey === '7d') start.setDate(start.getDate() - 7)
  else if (presetKey === '30d') start.setDate(start.getDate() - 30)
  activePreset.value = presetKey
  draft.dates = [formatDateTime(start), formatDateTime(end)]
}

function clearTimeFilter() {
  activePreset.value = ''
  draft.dates = null
  if (!hasAppliedTime.value) return
  applied.start = ''
  applied.end = ''
  current.value = 1
  loadTasks()
}

function removeAppliedFilter(key) {
  if (!isCurrent()) {
    markIdentityChanged()
    return
  }
  if (key === 'name') {
    applied.name = ''
    draft.name = ''
  } else if (key === 'state') {
    applied.state = ''
    draft.state = ''
  } else if (key === 'time') {
    applied.start = ''
    applied.end = ''
    draft.dates = null
    activePreset.value = ''
  }
  current.value = 1
  loadTasks()
}

function handlePageChange(nextPage) {
  if (!isCurrent()) {
    markIdentityChanged()
    return
  }
  if (nextPage === current.value) return
  current.value = nextPage
  loadTasks()
}

function handleSizeChange(nextSize) {
  if (!isCurrent()) {
    markIdentityChanged()
    return
  }
  size.value = nextSize
  current.value = 1
  loadTasks()
}

function handleRefresh() {
  if (!isCurrent()) {
    markIdentityChanged()
    return
  }
  loadTasks()
}

function retryLoad() {
  if (!isCurrent()) {
    markIdentityChanged()
    return
  }
  loadTasks()
}

function goToTraining() {
  if (!isCurrent()) {
    markIdentityChanged()
    return
  }
  if (!canTrain.value) return
  router.push('/algorithm-training')
}

function goToCloudConfig() {
  if (!isCurrent()) {
    markIdentityChanged()
    return
  }
  if (!canConfigure.value) return
  router.push('/cloud-algorithm-config')
}

function openRow(row) {
  if (!isCurrent()) {
    markIdentityChanged()
    return
  }
  if (row?.canOpen && !row.remote && sourceInfo[row.source]?.path) router.push(sourceInfo[row.source].path)
}

function pollTasks() {
  if (disposed) return
  if (!isCurrent()) {
    markIdentityChanged()
    return
  }
  if (globalThis.document?.hidden || loading.value || backgroundLoading) return
  loadTasks({ background: true })
}

function handleVisibilityChange() {
  if (disposed || globalThis.document?.hidden) return
  if (!isCurrent()) markIdentityChanged()
}

watch(() => route.query.tab, tab => {
  redirectIfCloudTab(tab)
})

onMounted(() => {
  if (redirectIfCloudTab(route.query.tab)) return
  globalThis.document?.addEventListener('visibilitychange', handleVisibilityChange)
  loadTasks()
  timer = window.setInterval(pollTasks, POLL_INTERVAL_MS)
})

onUnmounted(() => {
  disposed = true
  ++requestSeq
  stopPolling()
  globalThis.document?.removeEventListener('visibilitychange', handleVisibilityChange)
})
</script>

<style scoped>
.compute-tasks {
  width: 100%;
  min-width: 0;
  height: 100%;
  overflow: auto;
  box-sizing: border-box;
  padding: 16px 20px 18px;
  font-size: 14px;
  color: #1f2329;
  display: flex;
  flex-direction: column;
}

/* Header */
.page-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  padding-bottom: 14px;
  margin-bottom: 14px;
  border-bottom: 1px solid #eef2f7;
}

.page-title-group {
  min-width: 0;
}

.page-title {
  margin: 0;
  font-size: 18px;
  font-weight: 600;
  line-height: 1.3;
  color: #1f2329;
}

.page-subtitle {
  margin: 3px 0 0;
  font-size: 12.5px;
  line-height: 1.4;
  color: #6b778c;
}

.page-actions {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.page-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}

.page-alert {
  margin-bottom: 12px;
}

/* Master-Detail Workbench */
.workbench {
  display: grid;
  grid-template-columns: 264px minmax(0, 1fr);
  gap: 14px;
  min-height: min(520px, calc(100dvh - 160px));
  min-width: 0;
  align-items: stretch;
}

/* Left Server Panel */
.server-panel {
  display: flex;
  flex-direction: column;
  border: 1px solid #e6ebf2;
  border-radius: 10px;
  background: #ffffff;
  overflow: hidden;
  min-width: 0;
}

.server-panel-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  padding: 10px 12px;
  background: #f8fafd;
  border-bottom: 1px solid #eaedf3;
}

.server-panel-title {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  margin: 0;
  font-size: 13.5px;
  font-weight: 600;
  line-height: 1.4;
  color: #1f2329;
}

.count-pill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  height: 18px;
  padding: 0 6px;
  border-radius: 999px;
  background: #edf2f9;
  color: #475569;
  font-size: 11.5px;
  font-weight: 600;
  line-height: 1;
  font-variant-numeric: tabular-nums;
}

.server-search-wrap {
  padding: 9px 10px;
  border-bottom: 1px solid #eef2f7;
  background: #ffffff;
}

.server-list {
  flex: 1;
  overflow-y: auto;
  padding: 8px;
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: calc(100dvh - 250px);
}

.server-item {
  position: relative;
  display: flex;
  flex-direction: column;
  gap: 7px;
  width: 100%;
  text-align: left;
  padding: 10px 11px;
  border: 1px solid transparent;
  border-radius: 8px;
  background: #ffffff;
  font-family: inherit;
  cursor: pointer;
  transition: background-color 0.15s ease, border-color 0.15s ease;
}

.server-item:hover {
  background: #f7faff;
  border-color: #dbe8fd;
}

.server-item:focus-visible {
  outline: 2px solid #4086f5;
  outline-offset: -1px;
}

.server-item.is-active {
  background: #f2f7ff;
  border-color: #c9defc;
}

.server-item.is-active::before {
  content: "";
  position: absolute;
  left: 0;
  top: 8px;
  bottom: 8px;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: #4086f5;
}

.server-item.is-idle:not(.is-active) {
  opacity: 0.78;
}

.server-item-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
}

.server-name-wrap {
  display: flex;
  align-items: center;
  gap: 7px;
  min-width: 0;
  flex: 1;
}

.server-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex: none;
  background: #cbd5e1;
}

.server-dot.is-running {
  background: #10b981;
  box-shadow: 0 0 0 3px rgba(16, 185, 129, 0.15);
}

.server-dot.is-queued {
  background: #f59e0b;
}

.server-name {
  font-size: 13.5px;
  font-weight: 600;
  color: #1f2329;
  line-height: 1.45;
  overflow-wrap: anywhere;
  white-space: normal;
}

.server-item.is-active .server-name {
  color: #1d4ed8;
}

.server-running-badge {
  flex: none;
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
  line-height: 1;
  font-variant-numeric: tabular-nums;
  background: #f1f5f9;
  color: #6b778c;
  white-space: nowrap;
}

.server-running-badge.has-running {
  background: #ecfdf5;
  color: #059669;
}

.server-item-metrics {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  padding-left: 14px;
  font-size: 12px;
  color: #6b778c;
  font-variant-numeric: tabular-nums;
}

.server-kind-pair {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.server-kind-pair span {
  white-space: nowrap;
}

.server-kind-pair strong {
  font-weight: 600;
  color: #475569;
}

.metric-sep {
  color: #cbd5e1;
}

.server-queued-tag {
  font-size: 11.5px;
  color: #b45309;
  background: #fffbeb;
  padding: 1px 6px;
  border-radius: 4px;
  font-weight: 500;
  white-space: nowrap;
}

.server-empty {
  padding: 28px 12px;
  text-align: center;
  font-size: 12.5px;
  color: #8a94a6;
}

.server-empty p {
  margin: 0 0 6px;
}

/* Right Main Panel */
.main-panel {
  display: flex;
  flex-direction: column;
  border: 1px solid #e6ebf2;
  border-radius: 10px;
  background: #ffffff;
  overflow: hidden;
  min-width: 0;
}

.server-banner {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 14px;
  padding: 10px 16px;
  background: #f8fafd;
  border-bottom: 1px solid #eaedf3;
}

.server-banner-left {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 9px;
  min-width: 0;
  flex: 1;
}

.server-emblem {
  width: 30px;
  height: 30px;
  border-radius: 8px;
  background: #f2f7ff;
  border: 1px solid #d3e3fd;
  color: #4086f5;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
}

.active-server-title {
  margin: 0;
  font-size: 15.5px;
  font-weight: 600;
  line-height: 1.35;
  color: #1f2329;
  max-width: 360px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.banner-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 22px;
  padding: 0 9px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
  font-variant-numeric: tabular-nums;
}

.banner-pill.is-running {
  background: #ecfdf5;
  color: #059669;
}

.banner-pill.is-muted {
  background: #f1f5f9;
  color: #6b778c;
}

.banner-pill.is-queued {
  background: #fffbeb;
  color: #b45309;
}

.pill-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
  flex: none;
}

.banner-pill.is-running .pill-dot {
  background: #10b981;
}

.server-banner-right {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  flex: none;
}

.refresh-hint {
  font-size: 12px;
  color: #8a94a6;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

/* Controls Section */
.controls-bar {
  padding: 12px 16px;
  border-bottom: 1px solid #eef2f7;
  display: flex;
  flex-direction: column;
  gap: 10px;
  background: #ffffff;
}

.tabs-strip {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
}

.kind-segmented {
  display: inline-flex;
  align-items: center;
  padding: 3px;
  border-radius: 8px;
  background: #f2f5fa;
  border: 1px solid #e7edf5;
  gap: 2px;
}

.kind-tab {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 12px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: #475569;
  font-family: inherit;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: background-color 0.15s ease, color 0.15s ease, box-shadow 0.15s ease;
}

.kind-tab:hover:not(.is-active):not(:disabled) {
  color: #1f2329;
  background: rgba(255, 255, 255, 0.65);
}

.kind-tab:disabled {
  opacity: 0.55;
  cursor: not-allowed;
}

.kind-tab.is-active {
  background: #ffffff;
  color: #4086f5;
  font-weight: 600;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08);
}

.kind-tab-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 17px;
  padding: 0 5px;
  border-radius: 999px;
  background: #e4eaf3;
  color: #6b778c;
  font-size: 11.5px;
  font-weight: 600;
  line-height: 1;
  font-variant-numeric: tabular-nums;
}

.kind-tab.is-active .kind-tab-count {
  background: #f2f7ff;
  color: #4086f5;
}

.match-summary {
  font-size: 12.5px;
  color: #6b778c;
  font-variant-numeric: tabular-nums;
}

.filter-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.filter-keyword {
  flex: 1 1 200px;
  max-width: 260px;
  min-width: 165px;
}

.filter-state {
  width: 138px;
  flex: none;
}

.filter-actions {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.filter-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}

.btn-icon-left {
  margin-right: 4px;
}

.btn-icon-right {
  margin-left: 4px;
}

.more-btn.is-highlighted {
  border-color: #c9defc;
  background: #f2f7ff;
  color: #4086f5;
}

.more-badge {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 16px;
  height: 16px;
  margin-left: 5px;
  padding: 0 4px;
  border-radius: 999px;
  background: #4086f5;
  color: #ffffff;
  font-size: 11px;
  font-weight: 600;
  line-height: 1;
}

.draft-dot {
  width: 6px;
  height: 6px;
  margin-left: 5px;
  border-radius: 50%;
  background: #f59e0b;
  flex: none;
}

/* Collapsible More Time Filter */
.more-panel {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px 10px;
  padding: 10px 12px;
  border-radius: 8px;
  background: #f8fafd;
  border: 1px solid #eef2f7;
}

.more-label {
  font-size: 12.5px;
  font-weight: 500;
  color: #475569;
  white-space: nowrap;
}

.preset-group {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.preset-chip {
  height: 26px;
  padding: 0 9px;
  border-radius: 5px;
  border: 1px solid #dbe3ef;
  background: #ffffff;
  color: #475569;
  font-family: inherit;
  font-size: 12px;
  cursor: pointer;
  transition: border-color 0.15s ease, color 0.15s ease, background-color 0.15s ease;
}

.preset-chip:hover {
  border-color: #c9defc;
  color: #4086f5;
}

.preset-chip.is-active {
  background: #f2f7ff;
  border-color: #c9defc;
  color: #4086f5;
  font-weight: 500;
}

.more-date-picker {
  width: 320px;
  max-width: 100%;
}

.more-panel-actions {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.more-panel-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}

/* Active Applied Filter Chips */
.active-chips {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.active-chip {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  height: 24px;
  padding: 0 8px;
  border-radius: 999px;
  background: #f2f7ff;
  border: 1px solid #c9defc;
  color: #1d4ed8;
  font-size: 12px;
}

.chip-close {
  border: 0;
  background: transparent;
  color: #4086f5;
  cursor: pointer;
  padding: 0 0 0 3px;
  line-height: 1;
  font-size: 14px;
}

.chip-close:hover {
  color: #1e40af;
}

.inline-alert {
  margin: 10px 16px 0;
}

/* Table */
.table-wrap {
  flex: 1;
  min-width: 0;
}

.task-table {
  width: 100%;
}

.task-table :deep(.el-table__inner-wrapper::before) {
  display: none;
}

.task-table :deep(th.el-table__cell) {
  background: #f8fafd;
  color: #5b677a;
  font-size: 12.5px;
  font-weight: 600;
  padding: 9px 0;
}

.task-table :deep(td.el-table__cell) {
  padding: 10px 0;
  vertical-align: middle;
}

.task-table :deep(.el-table__row:hover > td.el-table__cell) {
  background: #f8fbff;
}

.task-identity {
  display: flex;
  flex-direction: column;
  min-width: 0;
  width: 100%;
}

.origin-label {
  margin-top: 3px;
  color: #66768c;
  font-size: 12px;
  overflow: hidden;
  white-space: nowrap;
  text-overflow: ellipsis;
}

.task-name-cell {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.kind-badge {
  flex: none;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  height: 20px;
  padding: 0 7px;
  border-radius: 5px;
  font-size: 11.5px;
  font-weight: 600;
  line-height: 1;
}

.kind-badge.is-training {
  background: #f2f7ff;
  color: #4086f5;
  border: 1px solid #d3e3fd;
}

.kind-badge.is-inference {
  background: #f0f9ff;
  color: #0284c7;
  border: 1px solid #cde8fb;
}

.task-title {
  font-size: 13.5px;
  font-weight: 600;
  color: #1f2329;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}

/* Overview: Training Progress */
.training-overview {
  display: flex;
  align-items: center;
  gap: 10px;
  max-width: 230px;
}

.progress-track {
  flex: 1;
  height: 6px;
  border-radius: 999px;
  background: #e9eff7;
  overflow: hidden;
  min-width: 72px;
}

.progress-fill {
  height: 100%;
  border-radius: 999px;
  background: #4086f5;
  transition: width 0.25s ease;
}

.progress-fill.is-success {
  background: #10b981;
}

.progress-fill.is-danger {
  background: #ef4444;
}

.progress-fill.is-muted {
  background: #94a3b8;
}

.progress-pct {
  flex: none;
  width: 36px;
  text-align: right;
  font-size: 12.5px;
  font-weight: 600;
  color: #475569;
  font-variant-numeric: tabular-nums;
}

.overview-muted {
  font-size: 12.5px;
  color: #8a94a6;
}

.training-model-meta {
  display: block;
  margin-top: 3px;
  font-size: 12px;
  color: #6b778c;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* Overview: Inference Pipeline */
.inference-overview {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
}

.inference-line {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.overview-icon {
  flex: none;
  font-size: 13px;
  color: #8a94a6;
}

.inference-camera {
  font-size: 13px;
  font-weight: 500;
  color: #1f2329;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}

.stream-tag {
  flex: none;
  display: inline-flex;
  align-items: center;
  height: 18px;
  padding: 0 6px;
  border-radius: 4px;
  font-size: 11px;
  font-weight: 500;
  background: #f1f5f9;
  color: #6b778c;
  white-space: nowrap;
}

.stream-tag.is-live {
  background: #f0f9ff;
  color: #0369a1;
}

.inference-model {
  font-size: 12px;
  color: #6b778c;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  min-width: 0;
}

/* Status Pill */
.state-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
}

.state-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  flex: none;
}

.state-pill.tone-running {
  background: #ecfdf5;
  color: #059669;
}

.state-pill.tone-running .state-dot {
  background: #10b981;
  animation: compute-pulse-dot 2s infinite;
}

.state-pill.tone-primary {
  background: #f2f7ff;
  color: #2563eb;
}

.state-pill.tone-primary .state-dot {
  background: #4086f5;
}

.state-pill.tone-indigo {
  background: #eef2ff;
  color: #4338ca;
}

.state-pill.tone-indigo .state-dot {
  background: #6366f1;
}

.state-pill.tone-warning {
  background: #fffbeb;
  color: #b45309;
}

.state-pill.tone-warning .state-dot {
  background: #f59e0b;
}

.state-pill.tone-success {
  background: #f0fdf4;
  color: #047857;
}

.state-pill.tone-success .state-dot {
  background: #10b981;
}

.state-pill.tone-danger {
  background: #fef2f2;
  color: #dc2626;
}

.state-pill.tone-danger .state-dot {
  background: #ef4444;
}

.state-pill.tone-muted {
  background: #f1f5f9;
  color: #64748b;
}

.state-pill.tone-muted .state-dot {
  background: #94a3b8;
}

@keyframes compute-pulse-dot {
  0%, 100% {
    box-shadow: 0 0 0 0 rgba(16, 185, 129, 0.35);
  }
  50% {
    box-shadow: 0 0 0 4px rgba(16, 185, 129, 0);
  }
}

@media (prefers-reduced-motion: reduce) {
  .state-pill.tone-running .state-dot {
    animation: none;
  }
}

.time-text {
  font-size: 12.5px;
  color: #5b677a;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.row-action-btn {
  padding: 2px 4px;
  font-weight: 500;
}

.row-dash {
  color: #65758b;
}

/* Empty State */
.table-empty {
  padding: 46px 20px;
  text-align: center;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}

.table-empty-icon {
  width: 40px;
  height: 40px;
  border-radius: 10px;
  background: #f8fafd;
  border: 1px solid #e6ebf2;
  color: #94a3b8;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  margin-bottom: 2px;
}

.table-empty-title {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: #475569;
}

.table-empty-desc {
  margin: 0;
  font-size: 12.5px;
  color: #8a94a6;
}

.table-empty-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
}

.table-empty-actions :deep(.el-button + .el-button) {
  margin-left: 0;
}

/* Pagination Footer */
.table-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 8px 12px;
  padding: 10px 16px;
  border-top: 1px solid #eef2f7;
  background: #ffffff;
}

.footer-note {
  font-size: 12px;
  color: #8a94a6;
}

/* Responsive fit for 1366x768 host viewport */
@media (max-width: 1440px) {
  .compute-tasks {
    padding: 14px 16px;
  }

  .workbench {
    grid-template-columns: 240px minmax(0, 1fr);
    gap: 12px;
  }

  .refresh-hint {
    display: none;
  }

  .filter-keyword {
    flex: 1 1 175px;
    max-width: 220px;
  }

  .filter-state {
    width: 126px;
  }

  .more-date-picker {
    width: 296px;
  }
}

/* Narrow viewports: convert left rail to compact horizontal strip */
@media (max-width: 1024px) {
  .workbench {
    grid-template-columns: 1fr;
  }

  .server-list {
    flex-direction: row;
    overflow-x: auto;
    overflow-y: hidden;
    max-height: none;
  }

  .server-item {
    flex: 0 0 216px;
  }
}
</style>
