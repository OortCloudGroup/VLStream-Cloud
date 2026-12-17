<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<template>
  <DeviceClassificationLayout protocol-type="CUSTOM" :selected-device-keys="classificationDeviceKeys"
    @filter-change="handleClassificationFilter" @assigned="loadDevices">
    <div class="device-table-panel custom-device-panel">
      <div class="depNameBox_out custom-toolbar flexRowAC">
        <div class="depNameBox custom-toolbar-left flexRowAC">
          <div class="exportBtnBox flexRowAC">
            <button type="button" class="exportBtn newBtn custom-add-btn flexRowAC" @click="openAdd">
              <el-icon class="BtnImg"><Plus /></el-icon>{{ $tp('新增') }}
            </button>
            <button-group :button-list="toolbarButtonList" />
          </div>
          <span class="media-chip" :class="'is-' + mediaTagType" :title="mediaError || $tp(mediaLabel)">
            <i class="media-dot" aria-hidden="true"></i>WVP ZLM {{ $tp(mediaLabel) }}
          </span>
          <span v-if="selectedIds.length > 0" class="selection-chip">
            {{ $tp('已选') }} {{ selectedIds.length }}
          </span>
        </div>
        <div class="searchHeight_out custom-toolbar-right flexRowAC">
          <search-height-box
            inline
            keyword="deviceName"
            :placeholder="$tp('搜索设备名称')"
            :data="searchData"
            @handle="searchResetFn"
          />
          <export-excel-pdf :item="exportItem" :busy="exporting" @handle="handleExport" />
        </div>
      </div>

      <div class="custom-table-wrap">
        <el-table
          v-loading="loading"
          :data="devices"
          row-key="id"
          height="100%"
          stripe
          scrollbar-always-on
          class="custom-device-table"
          header-cell-class-name="header_tenant_cell"
          @selection-change="handleSelectionChange"
        >
          <el-table-column type="selection" width="44" fixed="left" />
          <el-table-column type="index" :index="rowIndex" :label="$tp('序号')" width="52" align="center" />
          <el-table-column prop="deviceName" :label="$tp('设备名称')" min-width="156" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="device-name ellipsis-text">{{ row.deviceName }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="$tp('源状态')" width="132">
            <template #default="{ row }">
              <CustomAvailabilityBadge :device="row" :now="statusClock" show-reason />
            </template>
          </el-table-column>
          <el-table-column prop="deviceCode" :label="$tp('设备 ID')" min-width="156" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="mono-text ellipsis-text">{{ row.deviceCode }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="deviceType" :label="$tp('设备类型')" width="88">
            <template #default="{ row }">
              <span v-if="row.deviceType" class="type-chip">{{ row.deviceType }}</span>
              <span v-else class="muted-value">–</span>
            </template>
          </el-table-column>
          <el-table-column :label="$tp('区域')" min-width="88" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="ellipsis-text" :class="{ 'muted-value': !row.regionName }">{{ row.regionName || $tp('未设置') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="$tp('分组')" min-width="88" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="ellipsis-text" :class="{ 'muted-value': !row.groupName }">{{ row.groupName || $tp('未设置') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="$tp('标签')" min-width="112">
            <template #default="{ row }">
              <div v-if="row.tagNames" class="tag-list">
                <el-tag v-for="tag in splitTags(row.tagNames)" :key="tag" size="small" effect="plain" class="tag-item">{{ tag }}</el-tag>
              </div>
              <span v-else class="muted-value">{{ $tp('未设置') }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="streamUrl" :label="$tp('视频流路径')" min-width="200" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="mono-text stream-url ellipsis-text">{{ row.streamUrl }}</span>
            </template>
          </el-table-column>
          <el-table-column prop="createTime" :label="$tp('创建时间')" width="156">
            <template #default="{ row }">
              <span class="mono-text time-text">{{ row.createTime || '–' }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="$tp('操作')" width="246" fixed="right" align="right">
            <template #default="{ row }">
              <div class="device-actions" @click.stop>
                <el-button link type="primary" @click="preview(row)">{{ $tp('预览') }}</el-button>
                <PlatformRecordingActions protocol="CUSTOM" :row-id="row.id" />
                <el-button link type="primary" @click="openEdit(row)">{{ $tp('编辑') }}</el-button>
                <el-dropdown popper-class="custom-device-action-menu" @command="command => handleRowMore(command, row)">
                  <el-button link type="primary" class="more-action-btn">
                    <span>{{ $tp('更多') }}</span>
                    <el-icon class="more-action-icon"><ArrowDown /></el-icon>
                  </el-button>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="record">{{ $tp('旧版录像') }}</el-dropdown-item>
                      <el-dropdown-item command="delete" divided class="is-danger">{{ $tp('删除') }}</el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </div>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <div v-show="total > 0" class="paginationBox custom-pagination-box flexRowAC">
        <pagination
          :total="total"
          v-model:page="query.pageNum"
          v-model:limit="query.pageSize"
          @pagination="loadDevices"
        />
      </div>

      <el-dialog
        v-model="formVisible"
        class="locale-dialog custom-form-dialog"
        :title="form.id ? $tp('修改设备') : $tp('新增设备')"
        width="min(680px, 92vw)"
        top="8vh"
        append-to-body
        destroy-on-close
        @close="closeLocationPicker"
      >
        <el-form ref="formRef" :model="form" :rules="rules" label-width="96px" class="custom-device-form">
          <el-row :gutter="16">
            <el-col :xs="24" :sm="12">
              <el-form-item :label="$tp('设备名称')" prop="deviceName">
                <el-input v-model="form.deviceName" clearable :placeholder="$tp('请输入设备名称')" />
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="12">
              <el-form-item :label="$tp('设备 ID')" prop="deviceCode">
                <el-input v-model="form.deviceCode" clearable :placeholder="$tp('请输入设备ID')" />
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="12">
              <el-form-item :label="$tp('设备类型')" prop="deviceType">
                <el-select v-model="form.deviceType" style="width: 100%">
                  <el-option v-for="type in deviceTypes" :key="type" :label="type" :value="type" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="12">
              <el-form-item :label="$tp('配置状态')" prop="status">
                <el-select v-model="form.status" style="width: 100%">
                  <el-option :label="$tp('在线')" value="ONLINE" />
                  <el-option :label="$tp('离线')" value="OFFLINE" />
                  <el-option :label="$tp('未知')" value="UNKNOWN" />
                </el-select>
              </el-form-item>
            </el-col>
            <el-col :span="24">
              <el-form-item :label="$tp('视频流路径')" prop="streamUrl">
                <el-input v-model="form.streamUrl" clearable :placeholder="$tp('rtsp://、rtmp:// 或 http(s)://')" />
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="12">
              <el-form-item :label="$tp('经度')" prop="longitude">
                <el-input-number v-model="form.longitude" :precision="7" :min="-180" :max="180" controls-position="right" style="width: 100%" />
              </el-form-item>
            </el-col>
            <el-col :xs="24" :sm="12">
              <el-form-item :label="$tp('纬度')" prop="latitude">
                <el-input-number v-model="form.latitude" :precision="7" :min="-90" :max="90" controls-position="right" style="width: 100%" />
              </el-form-item>
            </el-col>
            <el-col :span="24">
              <el-form-item :label="$tp('地址')" prop="address">
                <el-input v-model="form.address" clearable :placeholder="$tp('请输入地址')">
                  <template #append>
                    <el-button class="map-picker-btn" @click="openLocationPicker">
                      <el-icon><Location /></el-icon>
                      <span>{{ $tp('地图选点') }}</span>
                    </el-button>
                  </template>
                </el-input>
              </el-form-item>
            </el-col>
            <el-col :span="24">
              <el-form-item :label="$tp('备注')" prop="remark">
                <el-input v-model="form.remark" type="textarea" :rows="3" :placeholder="$tp('请输入内容')" />
              </el-form-item>
            </el-col>
          </el-row>
        </el-form>
        <template #footer>
          <div class="dialog-footer">
            <el-button class="common_btn" @click="formVisible = false">{{ $tp('取消') }}</el-button>
            <el-button type="primary" class="common_btn" :loading="saving" @click="saveDevice">{{ $tp('保存') }}</el-button>
          </div>
        </template>
      </el-dialog>

      <el-dialog
        v-model="locationVisible"
        class="locale-dialog custom-map-dialog"
        :title="$tp('地图选点')"
        width="min(860px, 92vw)"
        top="6vh"
        append-to-body
        destroy-on-close
        @opened="initializeLocationPicker"
        @close="closeLocationPicker"
      >
        <MapLocation ref="locationMap" :auto-initialize="false" :position="locationPosition"
          :toponym="form.address || ''" @update-value="confirmLocation" />
      </el-dialog>

      <el-dialog
        v-model="previewVisible"
        class="locale-dialog custom-preview-dialog"
        :title="previewTitle"
        width="min(920px, 92vw)"
        top="6vh"
        append-to-body
        destroy-on-close
      >
        <div class="player">
          <SquareProtocolDevicePlayer v-if="previewVisible" :key="previewDevice.id"
            :source="previewSource" :device-name="previewDevice.deviceName" />
        </div>
      </el-dialog>

      <el-dialog
        v-model="recordVisible"
        class="locale-dialog custom-record-dialog"
        :title="$tp('{value0} - 录像管理', { value0: recordDevice.deviceName || '' })"
        width="min(600px, 92vw)"
        top="10vh"
        append-to-body
        destroy-on-close
      >
        <el-alert :title="$tp('录像及计划由 WVP 的 ZLMediaKit 执行；跨午夜计划按开始日归属。')" type="info" :closable="false" show-icon class="record-alert" />
        <el-form :model="recordPlan" label-width="96px" class="custom-record-form">
          <el-form-item :label="$tp('当前状态')">
            <div class="record-status-card">
              <span class="record-status-pill" :class="{ 'is-recording': recording }">
                <i class="record-status-dot" aria-hidden="true"></i>
                {{ recording ? $tp('录像中') : $tp('未录像') }}
              </span>
              <el-button
                v-if="!recording"
                type="primary"
                size="small"
                :loading="recordBusy"
                :disabled="!mediaAvailable"
                @click="startRecord"
              >
                {{ $tp('立即开始') }}
              </el-button>
              <el-button
                v-else
                type="danger"
                size="small"
                :loading="recordBusy"
                @click="stopRecord"
              >
                {{ $tp('立即停止') }}
              </el-button>
            </div>
          </el-form-item>
          <el-form-item :label="$tp('启用计划')">
            <el-switch v-model="recordPlan.enabled" />
          </el-form-item>
          <el-form-item :label="$tp('录像星期')">
            <el-checkbox-group v-model="selectedDays" class="record-weekdays">
              <el-checkbox v-for="day in weekOptions" :key="day.value" :label="day.value">{{ $tp(day.label) }}</el-checkbox>
            </el-checkbox-group>
          </el-form-item>
          <el-form-item :label="$tp('录像时段')">
            <el-time-picker
              v-model="timeRange"
              is-range
              value-format="HH:mm"
              format="HH:mm"
              :start-placeholder="$tp('开始')"
              :end-placeholder="$tp('结束')"
              style="width: 100%"
            />
          </el-form-item>
        </el-form>
        <template #footer>
          <div class="dialog-footer">
            <el-button class="common_btn" @click="recordVisible = false">{{ $tp('取消') }}</el-button>
            <el-button type="primary" class="common_btn" :loading="savingRecordPlan" @click="saveRecordPlanForm">{{ $tp('保存计划') }}</el-button>
          </div>
        </template>
      </el-dialog>
    </div>
  </DeviceClassificationLayout>
</template>

<script setup>
import { translatePhrase as uiText } from '@/i18n'

import { nextTick, onMounted, onBeforeUnmount, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import DeviceClassificationLayout from '@/components/DeviceClassificationLayout/index.vue'
import PlatformRecordingActions from '@/components/PlatformRecordingActions.vue'
import SquareProtocolDevicePlayer from './components/SquareProtocolDevicePlayer.vue'
import { stampCustomStatus } from '@/utils/customDeviceState'
import { useCustomAvailabilityClock } from '@/utils/useCustomAvailabilityClock'
import { useWvpMediaStatus } from '@/utils/useWvpMediaStatus'
import CustomAvailabilityBadge from '@/components/CustomAvailabilityBadge.vue'
import MapLocation from '@/components/MapLocation/index.vue'
import {
  addCustomDevice, deleteCustomDevices, exportCustomDevices, getCustomDevice, getCustomMediaStatus,
  getCustomRecordPlan, getCustomRecordStatus, listCustomDevices,
  saveCustomRecordPlan, startCustomRecord, stopCustomRecord, updateCustomDevice
} from '@/api/customDevice'

const loading = ref(false), devices = ref([]), total = ref(0), exporting = ref(false)
const { mediaAvailable, mediaLabel, mediaTagType, mediaError, loadMediaStatus } = useWvpMediaStatus(getCustomMediaStatus)
const selectedIds = ref([]), classificationDeviceKeys = ref([]), formVisible = ref(false), formRef = ref(), saving = ref(false)
const previewVisible = ref(false), previewTitle = ref('视频预览'), previewDevice = ref({})
const previewSource = ref({})
const statusClock = useCustomAvailabilityClock(() => devices.value)
let statusTimer, disposed = false, listGeneration = 0
const refreshPresence = () => {
  statusClock.value = Date.now()
  if (!document.hidden && !loading.value && !disposed) { loadDevices(); loadMediaStatus() }
}
const recordVisible = ref(false), recording = ref(false), recordBusy = ref(false), savingRecordPlan = ref(false)
const recordDevice = ref({}), selectedDays = ref([]), timeRange = ref(['00:00', '23:59'])
const query = reactive({ pageNum: 1, pageSize: 10, deviceName: '', deviceCode: '', status: undefined })
const emptyForm = () => ({ id: undefined, deviceName: '', deviceCode: '', streamUrl: '', deviceType: '摄像头', status: 'UNKNOWN', longitude: undefined, latitude: undefined, address: '', remark: '' })
const form = reactive(emptyForm())
const locationVisible = ref(false), locationMap = ref(null), locationPosition = ref(null)
const recordPlan = reactive({ enabled: false, weekDays: '1,2,3,4,5,6,7', startTime: '00:00', endTime: '23:59' })
const rules = {
  deviceName: [{ required: true, message: '设备名称不能为空', trigger: 'blur' }],
  deviceCode: [{ required: true, message: '设备 ID 不能为空', trigger: 'blur' }],
  streamUrl: [{ required: true, message: '视频流路径不能为空', trigger: 'blur' }, { pattern: /^(rtsp|rtmp|https?):\/\//i, message: '请输入有效的视频流地址', trigger: 'blur' }]
}
const deviceTypes = ['球机', '云台', '摄像头', '枪机', '半球', '其他']
const weekOptions = [['1', '周一'], ['2', '周二'], ['3', '周三'], ['4', '周四'], ['5', '周五'], ['6', '周六'], ['7', '周日']].map(([value, label]) => ({ value, label }))
const exportItem = { isDisabledExcel: false }
const searchData = ref([
  { label: '设备名称', value: 'deviceName', type: 'text', default: '' },
  { label: '设备 ID', value: 'deviceCode', type: 'text', default: '' },
  {
    label: '状态',
    value: 'status',
    type: 'select',
    option: [
      { label: '全部状态', value: '' },
      { label: '在线', value: 'ONLINE' },
      { label: '离线', value: 'OFFLINE' },
      { label: '未知', value: 'UNKNOWN' }
    ],
    default: ''
  }
])
const toolbarButtonList = [
  { name: '修改', svg: 'table_edit', clickFn: handleToolbarEdit },
  { name: '删除', svg: 'table_del', clickFn: handleToolbarDelete }
]

function errorMessage(error, fallback) { return error?.response?.data?.msg || error?.message || fallback }
function rowIndex(index) { return (query.pageNum - 1) * query.pageSize + index + 1 }
function splitTags(tagNames) { return String(tagNames || '').split(',').map(tag => tag.trim()).filter(Boolean) }

async function loadDevices() {
  const generation = ++listGeneration, requestedAt = Date.now()
  loading.value = true
  try {
    const list = await listCustomDevices({ ...query })
    if (disposed || generation !== listGeneration) return
    statusClock.value = Date.now()
    devices.value = (list?.rows || []).map(row => stampCustomStatus(row, requestedAt)); total.value = Number(list?.total || 0)
  } catch {
    if (disposed || generation !== listGeneration) return
    devices.value = []; total.value = 0
    selectedIds.value = []; classificationDeviceKeys.value = []
    // The request layer reports the actual list error; media status is independent.
  } finally { if (generation === listGeneration) loading.value = false }
}
function searchResetFn(val) {
  query.pageNum = 1
  query.deviceName = typeof val?.deviceName === 'string' ? val.deviceName.trim() : ''
  query.deviceCode = typeof val?.deviceCode === 'string' ? val.deviceCode.trim() : ''
  query.status = val?.status || undefined
  loadDevices()
}
function handleClassificationFilter(filter) { Object.assign(query, filter, { pageNum: 1 }); loadDevices() }
function handleSelectionChange(rows) { selectedIds.value = rows.map(row => String(row.id)); classificationDeviceKeys.value = [...selectedIds.value] }
function handleToolbarEdit() {
  if (selectedIds.value.length !== 1) return ElMessage.warning(uiText('请选择一条要修改的数据'))
  openEdit()
}
function handleToolbarDelete() {
  if (!selectedIds.value.length) return ElMessage.warning(uiText('请选择要删除的数据'))
  removeDevices()
}
function handleRowMore(command, row) {
  if (command === 'record') openRecord(row)
  else if (command === 'delete') removeDevices(row)
}
function closeLocationPicker() { locationVisible.value = false; locationMap.value?.Destruction(); locationPosition.value = null }
function initializeLocationPicker() { if (locationVisible.value && formVisible.value) locationMap.value?.initialize() }
function validCoordinate(value, limit) {
  return ['number', 'string'].includes(typeof value) && String(value).trim() !== '' && Number.isFinite(Number(value)) && Math.abs(Number(value)) <= limit
}
function openLocationPicker() {
  if (!formVisible.value) return
  // Leaflet/OSM selections use WGS84 longitude and latitude.
  locationPosition.value = validCoordinate(form.longitude, 180) && validCoordinate(form.latitude, 90)
    ? [Number(form.longitude), Number(form.latitude)] : null
  locationVisible.value = true
}
function confirmLocation(value) {
  if (!locationVisible.value || !formVisible.value ||
    !validCoordinate(value?.lng, 180) || !validCoordinate(value?.lat, 90)) return
  form.longitude = Number(value.lng); form.latitude = Number(value.lat)
  const address = [value.address, value.detailedStreet].filter(part => typeof part === 'string').join('').trim()
  form.address = address
  closeLocationPicker()
}
function resetForm() { closeLocationPicker(); Object.assign(form, emptyForm()); nextTick(() => formRef.value?.clearValidate()) }
function openAdd() { resetForm(); formVisible.value = true }
async function openEdit(row) {
  resetForm(); const id = row?.id || selectedIds.value[0]
  const device = (await getCustomDevice(id))?.data || {}
  Object.assign(form, device, { status: device.configuredStatus ?? device.status ?? 'UNKNOWN' }); formVisible.value = true
}
async function saveDevice() {
  await formRef.value.validate(); saving.value = true
  try { form.id ? await updateCustomDevice({ ...form }) : await addCustomDevice({ ...form }); ElMessage.success(form.id ? uiText('修改成功') : uiText('新增成功')); formVisible.value = false; loadDevices() }
  finally { saving.value = false }
}
async function removeDevices(row) {
  const ids = row?.id ? [String(row.id)] : selectedIds.value
  if (!ids.length) return
  try {
    await ElMessageBox.confirm(uiText('确定删除选中的 {value0} 台设备吗？', { value0: ids.length }), uiText('删除设备'), { type: 'warning' })
    await deleteCustomDevices(ids.join(',')); ElMessage.success(uiText('删除成功')); loadDevices()
  } catch (error) { if (error !== 'cancel' && error !== 'close') ElMessage.error(errorMessage(error, uiText('删除失败'))) }
}
async function exportDevices() { await exportCustomDevices({ ...query }); ElMessage.success(uiText('导出任务已完成')) }
async function handleExport(format) {
  if (format !== 'Excel' || exporting.value) return
  exporting.value = true
  try { await exportDevices() }
  catch (error) { ElMessage.error(errorMessage(error, uiText('导出失败'))) }
  finally { exporting.value = false }
}

function preview(row) {
  if (!row.streamUrl) return ElMessage.warning(uiText('设备未配置视频流地址'))
  previewDevice.value = row; previewSource.value = { protocol: 'CUSTOM', rowId: String(row.id) }
  previewTitle.value = `${row.deviceName} - 视频预览`; previewVisible.value = true
}

async function openRecord(row) {
  recordDevice.value = row
  const [plan, status] = await Promise.all([getCustomRecordPlan(row.id), getCustomRecordStatus(row.id)])
  Object.assign(recordPlan, plan?.data || {}); selectedDays.value = (recordPlan.weekDays || '').split(',').filter(Boolean)
  timeRange.value = [recordPlan.startTime || '00:00', recordPlan.endTime || '23:59']; recording.value = Boolean(status?.data); recordVisible.value = true
}
async function startRecord() {
  if (recordBusy.value) return
  recordBusy.value = true
  try { await startCustomRecord(recordDevice.value.id); recording.value = true; ElMessage.success(uiText('录像已启动')) }
  finally { recordBusy.value = false }
}
async function stopRecord() {
  if (recordBusy.value) return
  recordBusy.value = true
  try { await stopCustomRecord(recordDevice.value.id); recording.value = false; ElMessage.success(uiText('录像已停止')) }
  finally { recordBusy.value = false }
}
async function saveRecordPlanForm() {
  if (!timeRange.value?.length) return ElMessage.warning(uiText('请选择录像时段'))
  if (savingRecordPlan.value) return
  savingRecordPlan.value = true
  try {
    Object.assign(recordPlan, { weekDays: selectedDays.value.join(','), startTime: timeRange.value[0], endTime: timeRange.value[1] })
    await saveCustomRecordPlan(recordDevice.value.id, { ...recordPlan }); ElMessage.success(uiText('录像计划已保存')); recordVisible.value = false
  } finally { savingRecordPlan.value = false }
}
onMounted(() => {
  loadDevices(); loadMediaStatus(); statusTimer = window.setInterval(refreshPresence, 30000)
  window.addEventListener('focus', refreshPresence)
  document.addEventListener('visibilitychange', refreshPresence)
})
onBeforeUnmount(() => {
  closeLocationPicker()
  disposed = true; previewVisible.value = false; window.clearInterval(statusTimer)
  window.removeEventListener('focus', refreshPresence)
  document.removeEventListener('visibilitychange', refreshPresence)
})
</script>

<style scoped>
.custom-device-panel {
  gap: 0;
}

.custom-toolbar {
  flex-wrap: wrap;
  gap: 10px 16px;
  padding-top: 2px;
  padding-bottom: 16px;
}

.custom-toolbar-left {
  flex-wrap: wrap;
  gap: 10px 12px;
  min-width: 0;
  font-weight: 400;
}

.custom-toolbar-right {
  flex-wrap: nowrap;
  gap: 12px;
  margin-inline-start: auto;
}

.custom-add-btn {
  height: 36px;
  padding: 0 16px;
  font-weight: 500;
  transition: background-color 0.18s ease, box-shadow 0.18s ease, transform 0.18s ease;
}

.custom-add-btn:hover {
  box-shadow: 0 2px 6px rgba(64, 134, 245, 0.28);
}

.custom-add-btn:active {
  transform: translateY(1px);
}

.custom-toolbar :deep(.exportExcelPDF .exportBtn.Btn2) {
  height: 36px;
  border-radius: 8px;
  padding: 0 12px;
  transition: border-color 0.18s ease, color 0.18s ease, background-color 0.18s ease;
}

.custom-toolbar :deep(.exportExcelPDF .exportBtn.Btn2:hover) {
  border-color: var(--el-color-primary-light-5);
  color: var(--el-color-primary);
  background-color: var(--el-color-primary-hb);
}

.media-chip {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 28px;
  padding: 0 11px;
  border-radius: 999px;
  background: #f2f4f8;
  color: #64748b;
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
}

.media-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: currentColor;
  flex-shrink: 0;
}

.media-chip.is-success {
  background: #eaf7f0;
  color: #1f7a4d;
}

.media-chip.is-success .media-dot {
  background: #22a06b;
  box-shadow: 0 0 0 3px rgba(34, 160, 107, 0.16);
}

.media-chip.is-danger {
  background: #fdeeee;
  color: #c93b3b;
}

.media-chip.is-danger .media-dot {
  background: #ef4444;
  box-shadow: 0 0 0 3px rgba(239, 68, 68, 0.15);
}

.selection-chip {
  display: inline-flex;
  align-items: center;
  height: 28px;
  padding: 0 10px;
  border-radius: 999px;
  background: var(--el-color-primary-hb);
  color: var(--el-color-primary);
  font-size: 12px;
  font-weight: 500;
  white-space: nowrap;
  font-variant-numeric: tabular-nums;
}

.custom-table-wrap {
  flex: 1;
  min-height: 240px;
  min-width: 0;
}

.custom-device-table {
  --el-table-header-bg-color: #f7f8fb;
}

.custom-device-table :deep(.el-table__cell) {
  padding: 8px 0 !important;
}

.custom-device-table :deep(th.el-table__cell) {
  color: #64748b;
  font-size: 13px;
  font-weight: 600;
}

.custom-device-table :deep(th.is-center .cell),
.custom-device-table :deep(td.is-center .cell) {
  justify-content: center;
}

.custom-device-table :deep(th.is-right .cell),
.custom-device-table :deep(td.is-right .cell) {
  justify-content: flex-end;
}

.ellipsis-text {
  display: block;
  min-width: 0;
  max-width: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.device-name {
  color: #172b4d;
  font-weight: 600;
}

.mono-text {
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}

.stream-url {
  color: var(--el-text-color-regular);
}

.time-text {
  color: var(--el-text-color-secondary);
  font-size: 12px;
  white-space: nowrap;
}

.type-chip {
  display: inline-flex;
  align-items: center;
  height: 24px;
  padding: 0 8px;
  border-radius: 6px;
  background: #f2f5fb;
  color: #475569;
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
}

.muted-value {
  color: var(--el-text-color-placeholder);
  font-size: 13px;
}

.tag-list {
  display: flex;
  flex-wrap: wrap;
  gap: 4px;
}

.tag-item {
  margin: 0;
}

.custom-device-table :deep(.device-actions) {
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  flex-wrap: wrap;
  gap: 2px;
}

.custom-device-table :deep(.device-actions .recording-actions) {
  display: inline-flex;
  align-items: center;
  gap: 2px;
}

.custom-device-table :deep(.device-actions .el-button) {
  height: 28px;
  min-width: 0;
  margin: 0 !important;
  padding: 0 7px !important;
  border: 0 !important;
  border-radius: 6px;
  background: transparent !important;
  background-image: none !important;
  box-shadow: none !important;
  color: var(--el-color-primary) !important;
  font-size: 13px;
  font-weight: 500;
  line-height: 1;
  transform: none !important;
  transition: background-color 0.16s ease, color 0.16s ease;
}

.custom-device-table :deep(.device-actions .el-button:not(.is-disabled):hover),
.custom-device-table :deep(.device-actions .el-button:not(.is-disabled):focus-visible) {
  border: 0 !important;
  background-color: var(--el-color-primary-hb) !important;
  color: var(--el-color-primary) !important;
}

.custom-device-table :deep(.device-actions .el-button:not(.is-disabled):active) {
  background-color: var(--el-color-primary-hb2) !important;
}

.custom-device-table :deep(.device-actions .el-button.is-disabled) {
  background: transparent !important;
  color: var(--el-text-color-placeholder) !important;
}

.more-action-icon {
  margin-inline-start: 2px;
  font-size: 12px;
}

.custom-pagination-box {
  height: 56px !important;
  padding-top: 8px;
}

.custom-pagination-box :deep(.pagination-container) {
  margin-top: 0;
  padding: 0;
}

.custom-device-form :deep(.el-form-item) {
  margin-bottom: 18px;
}

.custom-device-form :deep(.el-input-group__append) {
  padding: 0;
  background-color: #f6f8fb;
}

.custom-device-form :deep(.map-picker-btn) {
  height: 100%;
  margin: 0 !important;
  padding: 0 14px;
  border: 0 !important;
  border-radius: 0 var(--el-border-radius-base) var(--el-border-radius-base) 0;
  background: transparent !important;
  color: var(--el-color-primary);
  font-weight: 500;
  gap: 4px;
}

.custom-device-form :deep(.map-picker-btn:hover) {
  background-color: var(--el-color-primary-hb) !important;
  color: var(--el-color-primary);
}

.player {
  aspect-ratio: 16 / 9;
  min-height: clamp(280px, 48vh, 480px);
  max-height: calc(82vh - 96px);
  border-radius: 10px;
  overflow: hidden;
  background: #0b1120;
  display: flex;
  align-items: center;
  justify-content: center;
}

.player :deep(.square-protocol-player) {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: #0b1120;
}

.player :deep(video) {
  max-height: 100%;
}

.oplayer-container {
  width: 100%;
  height: 100%;
}

.player :deep(#webRtcPlayerBox),
.player :deep(#rtcPlayer) {
  width: 100%;
  max-height: 100%;
}

.record-alert {
  margin-bottom: 16px;
}

.record-status-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
  padding: 8px 12px;
  border-radius: 8px;
  background: #f6f8fb;
  border: 1px solid var(--el-border-color-lighter);
}

.record-status-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  color: var(--el-text-color-secondary);
  font-size: 13px;
  font-weight: 500;
}

.record-status-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #94a3b8;
}

.record-status-pill.is-recording {
  color: var(--el-color-danger);
}

.record-status-pill.is-recording .record-status-dot {
  background: var(--el-color-danger);
  box-shadow: 0 0 0 3px rgba(239, 68, 68, 0.16);
}

.record-weekdays {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 12px;
}

.record-weekdays :deep(.el-checkbox) {
  margin-right: 0;
}

@media (max-width: 1440px) {
  .custom-toolbar {
    gap: 10px 12px;
    padding-bottom: 14px;
  }

  .custom-toolbar-right {
    gap: 10px;
  }

  .custom-toolbar-right :deep(.searchHeightOut--inline) {
    width: 230px;
  }

  .custom-pagination-box :deep(.el-pagination__jump) {
    display: none;
  }
}

@media (max-width: 1180px) {
  .custom-toolbar-right {
    width: 100%;
    margin-inline-start: 0;
    justify-content: space-between;
  }

  .custom-toolbar-right :deep(.searchHeightOut--inline) {
    flex: 1;
    width: auto;
  }
}

@media (prefers-reduced-motion: reduce) {
  .custom-add-btn,
  .custom-toolbar :deep(.exportExcelPDF .exportBtn.Btn2),
  .custom-device-table :deep(.device-actions .el-button) {
    transition: none;
  }
}

:global(.custom-device-action-menu .is-danger) {
  color: var(--el-color-danger);
}

:global(.custom-device-action-menu .is-danger:not(.is-disabled):hover),
:global(.custom-device-action-menu .is-danger:not(.is-disabled):focus) {
  background-color: var(--el-color-danger-light-9) !important;
  color: var(--el-color-danger) !important;
}
</style>
