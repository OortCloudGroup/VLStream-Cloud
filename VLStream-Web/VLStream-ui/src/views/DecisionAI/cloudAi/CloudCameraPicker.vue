<template>
  <el-dialog :model-value="true" :title="$tp('添加摄像机')" width="min(780px, 94vw)" align-center
    :show-close="!saving" :close-on-click-modal="false" :close-on-press-escape="!saving" @close="emit('close')">
    <section class="directory">
      <div class="filters">
        <el-select v-model="protocol" :aria-label="$tp('设备协议')" @change="changeProtocol">
          <el-option v-for="(label, key) in protocols" :key="key" :value="key" :label="$tp(label)" />
        </el-select>
        <el-input v-model="keyword" clearable :placeholder="$tp('摄像机名称或 ID')" @keyup.enter="search" @clear="search" />
        <el-button type="primary" plain @click="search">{{ $tp('搜索') }}</el-button>
      </div>
      <el-alert v-if="error" type="error" :title="error" :closable="false" show-icon />
      <el-table ref="table" :data="rows" v-loading="loading" :row-key="cameraKey" max-height="min(47vh, 450px)"
        @selection-change="selection = $event">
        <el-table-column type="selection" width="46" reserve-selection :selectable="canAdd" />
        <el-table-column :label="$tp('设备名称')" min-width="158" show-overflow-tooltip>
          <template #default="{ row }">{{ row.deviceName || row.deviceId || row.id }}</template>
        </el-table-column>
        <el-table-column :label="$tp('设备ID')" min-width="220" show-overflow-tooltip>
          <template #default="{ row }">{{ row.deviceId || row.id }}</template>
        </el-table-column>
        <el-table-column :label="$tp('状态')" width="110">
          <template #default="{ row }">
            <el-tag size="small" :type="row.state === 'ONLINE' ? 'success' : 'info'">{{ $tp(cameraStatus(row)) }}</el-tag>
          </template>
        </el-table-column>
        <el-table-column width="98" align="right">
          <template #default="{ row }">
            <span v-if="!canAdd(row)" class="already"><el-icon><Check /></el-icon>{{ $tp('已添加') }}</span>
          </template>
        </el-table-column>
      </el-table>
      <el-pagination :current-page="page" :total="total" :page-size="10" :pager-count="5" background
        layout="total, prev, pager, next" @current-change="load" />
    </section>
    <template #footer>
      <div class="picker-footer">
        <span v-if="selection.length > 0" :class="{ excess: selection.length > 20 }">{{ $tp('已选 {count} 台', { count: selection.length }) }} / 20</span>
        <el-button v-if="selection.length" link type="primary" :disabled="saving" @click="table.clearSelection()">{{ $tp('清空选择') }}</el-button>
        <el-button class="cancel" :disabled="saving" @click="emit('close')">{{ $tp('取消') }}</el-button>
        <el-button type="primary" :loading="saving" :disabled="!selection.length || selection.length > 20 || loading" @click="save">
          {{ $tp('确认添加') }}
        </el-button>
      </div>
    </template>
  </el-dialog>
</template>
<script setup>
import { computed, onMounted, onUnmounted, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Check } from '@element-plus/icons-vue'
import { translatePhrase as t } from '@/i18n'
import { cloudAi, cloudError } from '@/api/cloudAi'
import { cloudDevice } from '@/api/cloudDevice'
import { authManager } from '@/utils/auth'
import { cameraKey, cameraStatus } from './managedCameras.mjs'

const props = defineProps({ protocols: { type: Object, required: true }, roster: { type: Array, required: true } })
const emit = defineEmits(['added', 'close'])
const table = ref(null), selection = ref([]), rows = ref([]), total = ref(0), page = ref(1)
const protocol = ref('VLSTREAM'), keyword = ref(''), filter = ref(''), error = ref('')
const loading = ref(false), saving = ref(false)
const known = computed(() => new Set(props.roster.map(cameraKey)))
const canAdd = row => !known.value.has(cameraKey(row))
const identity = authManager.getIdentitySnapshot()
let generation = 0
let disposed = false
const current = () => !disposed && authManager.isIdentityCurrent(identity)

async function load(nextPage) {
  const seq = ++generation
  const key = protocol.value
  page.value = nextPage
  loading.value = true
  error.value = ''
  rows.value = []
  try {
    const data = await cloudAi.devices(key, { pageNum: nextPage, pageSize: 10, name: filter.value })
    if (seq !== generation || !current()) return
    rows.value = data.rows.map(row => ({ ...row, protocol: key }))
    total.value = Number(data.total || 0)
  } catch (e) {
    if (seq === generation) {
      error.value = cloudError(e)
      total.value = 0
    }
  } finally {
    if (seq === generation) loading.value = false
  }
}
function search() {
  filter.value = keyword.value.trim()
  return load(1)
}
function changeProtocol() {
  keyword.value = ''
  return search()
}
async function save() {
  if (saving.value || loading.value || !current() || !selection.value.length || selection.value.length > 20) return
  saving.value = true
  error.value = ''
  try {
    await cloudDevice.addCameras(selection.value)
    if (!current()) return
    ElMessage.success(t('已添加到云端管理'))
    emit('added')
  } catch (e) {
    error.value = cloudError(e)
  } finally { saving.value = false }
}
onMounted(search)
onUnmounted(() => { disposed = true; generation++ })
</script>
<style scoped>
.directory { max-height:calc(100dvh - 195px); overflow:auto; }
.filters, .picker-footer, .already { display:flex; align-items:center; gap:10px; }
.filters { margin-bottom:14px; }
.filters .el-select { width:150px; flex:none; }
.filters .el-input { min-width:0; max-width:320px; }
.el-pagination { margin-top:14px; justify-content:flex-end; flex-wrap:wrap; }
.already { color:var(--el-text-color-secondary); font-size:12px; gap:4px; justify-content:flex-end; }
.picker-footer { flex-wrap:wrap; color:var(--el-text-color-secondary); font-size:13px; }
.picker-footer .el-button { margin:0; }
.picker-footer .cancel { margin-inline-start:auto; }
.excess { color:var(--el-color-danger); }
</style>
