<template>
  <section v-loading="loading" class="managed-cameras">
    <el-alert v-if="error" type="error" :title="error" :closable="false" show-icon class="camera-alert">
      <el-button link type="primary" @click="reload">{{ $tp('重试') }}</el-button>
    </el-alert>
    <el-empty v-if="!roster.length && !loading && !error" :image-size="92" :description="$tp('还没有纳入云端管理的摄像机')">
      <el-button type="primary" :icon="Plus" @click="adding = true">{{ $tp('添加摄像机') }}</el-button>
    </el-empty>
    <template v-if="roster.length">
      <div class="camera-tools">
        <el-select v-model="protocol" :aria-label="$tp('设备协议')" @change="search">
          <el-option value="" :label="$tp('全部协议')" />
          <el-option v-for="key in managedProtocols" :key="key" :value="key" :label="$tp(protocols[key])" />
        </el-select>
        <el-input v-model="keyword" clearable :placeholder="$tp('摄像机名称或 ID')" @keyup.enter="search" @clear="search" />
        <el-button type="primary" plain @click="search">{{ $tp('搜索') }}</el-button>
        <el-button :icon="Refresh" :aria-label="$tp('刷新')" :title="$tp('刷新')" @click="reload" />
        <div class="camera-actions">
          <span v-if="selection.length > 20" class="batch-limit-warn">{{ $tp('单次最多选择 20 台') }}</span>
          <el-button type="primary" plain :disabled="!canBatch" @click="emit('batch-flow', selection)">
            {{ $tp('批量配置') }}<span v-if="selection.length">&nbsp;· {{ selection.length }}</span>
          </el-button>
          <el-button type="primary" :icon="Plus" @click="adding = true">{{ $tp('添加摄像机') }}</el-button>
        </div>
      </div>

      <el-table class="camera-table" :data="result.rows" :row-key="cameraKey" stripe @selection-change="selection = $event">
        <el-table-column type="selection" width="44" :selectable="canConfigureCamera" />
        <el-table-column :label="$tp('设备名称')" min-width="170" show-overflow-tooltip>
          <template #default="{ row }">
            <button type="button" class="camera-name-link" @click="emit('open', row)">
              <span :data-i18n-ignore="!row.unavailable">{{ row.unavailable ? $tp('设备不存在或无权访问') : row.deviceName || row.deviceId || row.id }}</span>
            </button>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('设备ID')" min-width="200" show-overflow-tooltip>
          <template #default="{ row }"><span class="mono-id" data-i18n-ignore>{{ row.deviceId || row.id }}</span></template>
        </el-table-column>
        <el-table-column :label="$tp('设备协议')" width="112">
          <template #default="{ row }">{{ $tp(protocols[row.protocol] || row.protocol) }}</template>
        </el-table-column>
        <el-table-column :label="$tp('状态')" width="112">
          <template #default="{ row }">
            <el-tag size="small" :type="row.state === 'ONLINE' ? 'success' : row.unavailable ? 'warning' : 'info'">
              {{ $tp(cameraStatus(row)) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('操作')" width="136" fixed="right">
          <template #default="{ row }">
            <div class="row-actions">
              <el-button link type="primary" @click="emit('open', row)">{{ $tp('配置') }}</el-button>
              <el-button link type="danger" :disabled="removing" @click="remove(row)">{{ $tp('移出') }}</el-button>
            </div>
          </template>
        </el-table-column>
      </el-table>

      <el-pagination
        :current-page="result.page"
        :total="result.total"
        :page-size="10"
        background
        layout="total, prev, pager, next"
        @current-change="showPage"
      />
    </template>
    <CloudCameraPicker v-if="adding" :protocols="protocols" :roster="roster" @close="adding = false" @added="afterAdd" />
  </section>
</template>

<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus, Refresh } from '@element-plus/icons-vue'
import { translatePhrase as t } from '@/i18n'
import { cloudError } from '@/api/cloudAi'
import { cloudDevice } from '@/api/cloudDevice'
import { authManager } from '@/utils/auth'
import { cameraKey, cameraPage, cameraStatus, canConfigureCamera } from './managedCameras.mjs'
import CloudCameraPicker from './CloudCameraPicker.vue'

defineProps({ protocols: { type: Object, required: true } })
const emit = defineEmits(['open', 'batch-flow'])
const roster = ref([]), selection = ref([]), protocol = ref(''), keyword = ref(''), filter = ref('')
const result = ref({ page: 1, total: 0, rows: [] })
const loading = ref(true), adding = ref(false), removing = ref(false), error = ref('')
const managedProtocols = computed(() => [...new Set(roster.value.map(row => row.protocol))].sort())
const canBatch = computed(() => selection.value.length > 0 && selection.value.length <= 20)
const identity = authManager.getIdentitySnapshot()
let generation = 0
let disposed = false
const current = () => !disposed && authManager.isIdentityCurrent(identity)

async function showPage(page, refresh = false) {
  const seq = ++generation
  selection.value = []
  error.value = ''
  loading.value = true
  try {
    if (refresh) {
      const cameras = await cloudDevice.cameras()
      if (seq !== generation || !current()) return
      roster.value = cameras
      if (!managedProtocols.value.includes(protocol.value)) protocol.value = ''
    }
    const data = await cameraPage(
      roster.value,
      { protocol: protocol.value, keyword: filter.value, page },
      (key, ids) => cloudDevice.cameraDetails(key, ids)
    )
    if (seq === generation && current()) result.value = data
  } catch (e) {
    if (seq === generation) {
      result.value = { page: 1, total: 0, rows: [] }
      error.value = cloudError(e)
    }
  } finally {
    if (seq === generation) loading.value = false
  }
}

function reload() { return showPage(result.value.page, true) }
function search() {
  filter.value = keyword.value.trim()
  return showPage(1)
}
function afterAdd() {
  adding.value = false
  protocol.value = keyword.value = filter.value = ''
  showPage(1, true)
}

async function remove(row) {
  if (removing.value || !current()) return
  removing.value = true
  try {
    const name = [row.deviceName, row.deviceId || row.id].filter(Boolean).join(' · ')
    await ElMessageBox.confirm(
      t('将「{name}」移出云端管理？停用的算法配置和历史记录会保留。', { name }),
      t('移出云端管理'),
      { type: 'warning', confirmButtonText: t('移出'), cancelButtonText: t('取消') }
    )
    if (!current()) return
    await cloudDevice.removeCamera(row)
    if (!current()) return
    ElMessage.success(t('已移出云端管理'))
    await reload()
  } catch (e) {
    if (!['cancel', 'close'].includes(e) && current()) ElMessage.error(t(cloudError(e)))
  } finally {
    if (!disposed) removing.value = false
  }
}

onMounted(reload)
onUnmounted(() => { disposed = true; generation++ })
</script>

<style scoped>
.managed-cameras { min-height: 220px; font-size: 14px; }
.camera-alert { margin-bottom: 12px; }
.camera-tools, .camera-actions { display: flex; align-items: center; flex-wrap: wrap; gap: 8px; }
.camera-tools { margin: 4px 0 12px; }
.camera-actions { margin-inline-start: auto; }
.camera-tools .el-select { width: 134px; }
.camera-tools .el-input { width: clamp(170px, 18vw, 240px); }
.camera-tools .el-button + .el-button { margin: 0; }
.batch-limit-warn { font-size: 12px; color: var(--el-color-danger); }
.camera-table {
  width: 100%;
  border: 1px solid #e6ebf2;
  border-radius: 8px;
  overflow: hidden;
}
.camera-table :deep(.el-table__inner-wrapper::before) { display: none; }
.camera-table :deep(th.el-table__cell) {
  background: #f8fafd;
  color: #5b677a;
  font-size: 12.5px;
  font-weight: 600;
  padding: 9px 0;
}
.camera-table :deep(td.el-table__cell) { padding: 10px 0; }
.camera-name-link {
  display: inline-block;
  max-width: 100%;
  padding: 0;
  border: 0;
  background: transparent;
  color: #1f2329;
  font: inherit;
  font-weight: 500;
  text-align: left;
  cursor: pointer;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.camera-name-link:hover { color: var(--el-color-primary); }
.mono-id { font-size: 13px; color: #475569; font-variant-numeric: tabular-nums; }
.row-actions { display: inline-flex; align-items: center; gap: 4px; }
.el-pagination { margin-top: 14px; justify-content: flex-end; flex-wrap: wrap; }
</style>
