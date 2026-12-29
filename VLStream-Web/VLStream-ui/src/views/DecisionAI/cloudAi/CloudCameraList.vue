<template>
  <section v-loading="loading" class="managed-cameras">
    <el-alert v-if="error" type="error" :title="error" :closable="false" show-icon>
      <el-button link type="primary" @click="reload">{{ $tp('重试') }}</el-button>
    </el-alert>
    <el-empty v-if="!roster.length && !loading && !error" :image-size="100" :description="$tp('还没有纳入云端管理的摄像机')">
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
          <el-button :disabled="!selection.length" @click="emit('configure', selection)">
            {{ $tp('批量配置') }}<span v-if="selection.length">&nbsp;· {{ selection.length }}</span>
          </el-button>
          <el-button type="primary" :icon="Plus" @click="adding = true">{{ $tp('添加摄像机') }}</el-button>
        </div>
      </div>
      <el-table :data="result.rows" :row-key="cameraKey" stripe @selection-change="selection = $event">
        <el-table-column type="selection" width="46" :selectable="canConfigureCamera" />
        <el-table-column :label="$tp('设备名称')" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">{{ row.unavailable ? $tp('设备不存在或无权访问') : row.deviceName || row.deviceId || row.id }}</template>
        </el-table-column>
        <el-table-column :label="$tp('设备ID')" min-width="208" show-overflow-tooltip>
          <template #default="{ row }">{{ row.deviceId || row.id }}</template>
        </el-table-column>
        <el-table-column :label="$tp('设备协议')" width="120">
          <template #default="{ row }">{{ $tp(protocols[row.protocol]) }}</template>
        </el-table-column>
        <el-table-column :label="$tp('状态')" width="115">
          <template #default="{ row }">
            <el-tag size="small" :type="row.state === 'ONLINE' ? 'success' : 'info'">{{ $tp(cameraStatus(row)) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('操作')" width="150" fixed="right">
          <template #default="{ row }">
            <el-button link type="primary" :disabled="!canConfigureCamera(row)" @click="emit('configure', [row])">{{ $tp('配置') }}</el-button>
            <el-button link type="danger" :disabled="removing" @click="remove(row)">{{ $tp('移出') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination :current-page="result.page" :total="result.total" :page-size="10" background
        layout="total, prev, pager, next" @current-change="showPage" />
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
const emit = defineEmits(['configure'])
const roster = ref([]), selection = ref([]), protocol = ref(''), keyword = ref(''), filter = ref('')
const result = ref({ page: 1, total: 0, rows: [] })
const loading = ref(true), adding = ref(false), removing = ref(false), error = ref('')
const managedProtocols = computed(() => [...new Set(roster.value.map(row => row.protocol))].sort())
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
    const data = await cameraPage(roster.value, { protocol: protocol.value, keyword: filter.value, page },
      (key, ids) => cloudDevice.cameraDetails(key, ids))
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
    await ElMessageBox.confirm(t('将「{name}」移出云端管理？停用的算法配置和历史记录会保留。', { name }),
      t('移出云端管理'), { type: 'warning', confirmButtonText: t('移出'), cancelButtonText: t('取消') })
    if (!current()) return
    await cloudDevice.removeCamera(row)
    if (!current()) return
    ElMessage.success(t('已移出云端管理'))
    await reload()
  } catch (e) {
    if (!['cancel', 'close'].includes(e) && current()) ElMessage.error(t(cloudError(e)))
  } finally { removing.value = false }
}
onMounted(reload)
onUnmounted(() => { disposed = true; generation++ })
</script>
<style scoped>
.managed-cameras { min-height:220px; }
.camera-tools,.camera-actions { display:flex; align-items:center; flex-wrap:wrap; gap:10px; }
.camera-tools { margin:16px 0; }
.camera-actions { margin-inline-start:auto; }
.camera-tools .el-select { width:138px; }
.camera-tools .el-input { width:clamp(175px,17vw,245px); }
.camera-tools .el-button + .el-button { margin:0; }
.el-pagination { margin-top:20px; justify-content:flex-end; flex-wrap:wrap; }
.managed-cameras :deep(.el-table .cell:has(>.el-button)) { display:flex; gap:6px; }
</style>
