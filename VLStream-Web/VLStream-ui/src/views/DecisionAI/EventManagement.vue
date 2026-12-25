<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<template>
  <div class="event-management">
    <!-- page -->
    <div v-if="showDetailView" class="detail-view">
      <div class="detail-header">
        <div class="breadcrumb-nav">
          <span class="breadcrumb-item" @click="showDetailView = false">{{ $tp('事件列表') }}</span>
          <span class="breadcrumb-separator">></span>
          <span class="breadcrumb-item active">{{ $tp('事件详情') }}</span>
        </div>
      </div>

      <div class="detail-content">
        <!-- event -->
        <div class="detail-section">
          <h2 class="section-title">{{ $tp('事件详情') }}</h2>

          <!-- event -->
          <div class="detail-item">
            <div class="detail-icon">
              <el-icon>
                <Document/>
              </el-icon>
            </div>
            <div class="detail-content-wrapper">
              <span class="detail-label">{{ $tp('事件描述') }}</span>
              <div class="detail-value">
                <p class="event-description">
                  {{ selectedEvent?.eventDesc || $tp('暂无事件描述') }}
                </p>
                <el-tag :type="getStatusType(selectedEvent?.status)" size="small" class="status-tag">
                  {{ selectedEvent?.status }}
                </el-tag>
              </div>
            </div>
          </div>

          <div class="detail-item">
            <div class="detail-icon">
              <span class="icon-text">ID</span>
            </div>
            <div class="detail-content-wrapper">
              <span class="detail-label">{{ $tp('事件ID') }}</span>
              <span class="detail-value">{{ selectedEvent?.id || '--' }}</span>
            </div>
          </div>

          <!-- device -->
          <div class="detail-item">
            <div class="detail-icon">
              <el-icon>
                <Monitor/>
              </el-icon>
            </div>
            <div class="detail-content-wrapper">
              <span class="detail-label">{{ $tp('上报设备') }}</span>
              <span class="detail-value">{{ selectedEvent?.reportDevice || '--' }}</span>
            </div>
          </div>

          <div class="detail-item">
            <div class="detail-icon">
              <el-icon>
                <Picture/>
              </el-icon>
            </div>
            <div class="detail-content-wrapper">
              <span class="detail-label">{{ $tp('上报图片') }}</span>
              <div class="detail-value">
                <div class="report-images">
                  <div v-if="selectedEvent?.imageUrl" class="image-item">
                    <el-image
                      class="preview-image"
                      :src="selectedEvent.imageUrl"
                      :alt="$tp('上报图片')"
                      fit="cover"
                      :preview-src-list="[selectedEvent.imageUrl]"
                      :hide-on-click-modal="true"
                      preview-teleported
                      lazy
                    >
                      <template #error><span class="no-image">{{ $tp('图片加载失败') }}</span></template>
                    </el-image>
                  </div>
                  <span v-else class="no-image">{{ $tp('暂无图片') }}</span>
                </div>
              </div>
            </div>
          </div>

          <div v-if="selectedEvent?.audioUrl" class="detail-item">
            <div class="detail-icon"><el-icon><Headset /></el-icon></div>
            <div class="detail-content-wrapper">
              <span class="detail-label">{{ $tp('录音证据') }}</span>
              <div class="detail-value audio-row">
                <audio controls preload="metadata" :src="selectedEvent.audioUrl" style="width:100%;max-width:460px" />
                <a :href="selectedEvent.audioUrl" download>{{ $tp('下载音频') }}</a>
              </div>
            </div>
          </div>
          <!--  -->
          <div class="detail-item">
            <div class="detail-icon">
              <el-icon>
                <Clock/>
              </el-icon>
            </div>
            <div class="detail-content-wrapper">
              <span class="detail-label">{{ $tp('上报时间') }}</span>
              <span class="detail-value">{{ selectedEvent?.reportTime || '--' }}</span>
            </div>
          </div>

          <div class="detail-item">
            <div class="detail-icon">
              <el-icon>
                <Location/>
              </el-icon>
            </div>
            <div class="detail-content-wrapper">
              <span class="detail-label">{{ $tp('上报位置') }}</span>
              <span class="detail-value">{{ reportedLocation(selectedEvent) }}</span>
            </div>
          </div>

          <div class="detail-item">
            <div class="detail-icon">
              <el-icon>
                <Document/>
              </el-icon>
            </div>
            <div class="detail-content-wrapper">
              <span class="detail-label">{{ $tp('事件数据') }}</span>
              <div class="detail-value event-data-block">
                <AudioMonitorEvidence v-if="isAudioMonitorEvent" :event-id="String(selectedEvent.id)" />
                <CloudDeviceEvidence v-else-if="isCloudDeviceEvent" :event-id="String(selectedEvent.id)" />
                <CloudEventEvidence v-else-if="isCloudEvent" :event-id="String(selectedEvent.id)" />
                <pre v-else-if="selectedEvent?.eventData" class="event-data">{{ selectedEvent.eventData }}</pre>
                <span v-else>--</span>
              </div>
            </div>
          </div>
        </div>

        <!-- event -->
        <div class="feedback-section">
          <h2 class="section-title">{{ $tp('事件反馈') }}</h2>

          <!--  -->
          <div class="detail-item">
            <div class="detail-icon">
              <el-icon>
                <Document/>
              </el-icon>
            </div>
            <div class="detail-content-wrapper">
              <span class="detail-label">{{ $tp('反馈描述') }}</span>
              <div class="detail-value">
                <el-input
                    v-model="feedbackForm.description"
                    type="textarea"
                    :placeholder="$tp('请输入')"
                    :rows="4"
                    maxlength="500"
                    show-word-limit
                    class="feedback-textarea"
                    :autosize="false"
                />
              </div>
            </div>
          </div>

          <!--  -->
          <div class="detail-item">
            <div class="detail-icon">
              <el-icon>
                <Picture/>
              </el-icon>
            </div>
            <div class="detail-content-wrapper">
              <span class="detail-label">{{ $tp('上传图像') }}</span>
              <div class="detail-value">
                <div class="upload-area">
                  <el-upload
                      class="image-uploader"
                      :show-file-list="false"
                      :before-upload="beforeUpload"
                      :on-success="handleUploadSuccess"
                      action="/api/upload"
                  >
                    <div v-if="!feedbackForm.uploadImage" class="upload-placeholder">
                      <el-icon class="upload-icon">
                        <Plus/>
                      </el-icon>
                    </div>
                    <img v-else :src="feedbackForm.uploadImage" class="uploaded-image"/>
                  </el-upload>
                </div>
              </div>
            </div>
          </div>

          <!-- event -->
          <div class="detail-item">
            <div class="detail-icon">
              <el-icon>
                <CircleCheck/>
              </el-icon>
            </div>
            <div class="detail-content-wrapper">
              <span class="detail-label">{{ $tp('事件状态') }}</span>
              <div class="detail-value">
                <el-radio-group v-model="feedbackForm.status" class="status-radio-group">
                  <el-radio value="未完成" :label="$tp('未完成')">{{ $tp('未完成') }}</el-radio>
                  <el-radio value="已完成" :label="$tp('已完成')">{{ $tp('已完成') }}</el-radio>
                </el-radio-group>
              </div>
            </div>
          </div>
        </div>

        <!-- operationbutton -->
        <div class="action-buttons">
          <el-button type="primary" size="large" @click="handleSubmitFeedback" class="common_btn"> {{ $tp('确定') }} </el-button>
          <el-button size="large" @click="showDetailView = false" class="common_btn"> {{ $tp('取消') }} </el-button>
        </div>
      </div>
    </div>

    <!-- page -->
    <div v-else class="list-view tenant_Page draHeaPB">
      <div class="tenant_content">
        <div class="tableTenBox flexRowAC">
          <div class="tableTenItU">
            <div class="depNameBox_out flexRowAC">
              <div class="depNameBox flexRowAC">
                <button-group :button-list="toolbarButtonList" />
              </div>
              <div class="searchHeight_out flexRowAC">
                <search-height-box
                  keyword="keyword"
                  :placeholder="$tp('搜索')"
                  :data="searchData"
                  @handle="searchResetFn"
                />
                <export-excel-pdf :item="exportItem" @handle="handleExportEvents" />
              </div>
            </div>

            <TableSelf
              class="new_table"
              header-cell-class-name="header_tenant_cell"
              stripe
              :data="paginatedData"
              @selection-change="handleSelectionChange"
            >
              <el-table-column type="selection" :width="clacPXToVW(55)" />
              <el-table-column :label="$tp('序号')" :width="clacPXToVW(65)">
                <template #default="scope">
                  {{ scope.$index + (pagination.currentPage - 1) * pagination.pageSize + 1 }}
                </template>
              </el-table-column>
              <el-table-column prop="eventDesc" :label="$tp('事件描述')" show-overflow-tooltip />
              <el-table-column prop="reportLocation" :label="$tp('上报位置')" show-overflow-tooltip>
                <template #default="{ row }">{{ reportedLocation(row) }}</template>
              </el-table-column>
              <el-table-column prop="reportDevice" :label="$tp('上报设备')" show-overflow-tooltip />
              <el-table-column prop="reportTime" :label="$tp('上报时间')" />
              <el-table-column prop="reportImg" :label="$tp('上报图片')">
                <template #default="scope">
                  <el-image
                    v-if="scope.row.imageUrl"
                    class="table-report-img"
                    :src="scope.row.imageUrl"
                    :alt="$tp('上报图片')"
                    fit="cover"
                    :preview-src-list="[scope.row.imageUrl]"
                    :hide-on-click-modal="true"
                    preview-teleported
                    lazy
                  >
                    <template #error><span class="no-image">{{ $tp('图片加载失败') }}</span></template>
                  </el-image>
                  <el-tag v-else-if="scope.row.audioUrl" type="success" role="button" tabindex="0" style="cursor:pointer"
                    @click.stop="handleDetail(scope.row)" @keydown.enter.stop="handleDetail(scope.row)"
                    @keydown.space.prevent.stop="handleDetail(scope.row)">♫ {{ $tp('录音证据') }}</el-tag>
                  <span v-else class="no-image">{{ $tp('暂无图片') }}</span>
                </template>
              </el-table-column>
              <el-table-column prop="status" :label="$tp('执行状态')">
                <template #default="scope">
                  <el-tag
                    :type="getStatusType(scope.row.status)"
                    size="small"
                  >
                    {{ scope.row.status }}
                  </el-tag>
                </template>
              </el-table-column>
              <el-table-column prop="executor" :label="$tp('执行人')" show-overflow-tooltip>
                <template #default="scope">
                  <div v-if="scope.row.executor" class="executor-info">
                    <div class="executor-avatars">
                      <img
                        v-for="(avatar, index) in scope.row.executorAvatars"
                        :key="index"
                        :src="avatar"
                        class="executor-avatar"
                        :style="{ zIndex: scope.row.executorAvatars.length - index }"
                      />
                    </div>
                    <span class="executor-names">{{ scope.row.executor }}</span>
                  </div>
                  <span v-else class="no-executor">{{ $tp('暂无执行人') }}</span>
                </template>
              </el-table-column>
              <el-table-column fixed="right" align="right" :label="$tp('操作')" width="320">
                <template #default="scope">
                  <div class="operateAppBox flexRowAC" @click.stop>
                      <EventLlmReviewButton v-if="!isAudioEvent(scope.row)" :event-id="scope.row.id" />
                    <div class="new_table_svg_group" @click="handleAssignExecutor(scope.row)">
                      <oort-svg-icon width="14" height="14" name="allocation" class="new_table_svg_group_svg" />
                      <span>{{ $tp('选择执行人') }}</span>
                    </div>
                    <div class="new_table_svg_group" @click="handleDetail(scope.row)">
                      <oort-svg-icon width="14" height="14" name="detail_icon" class="new_table_svg_group_svg" />
                      <span>{{ $tp('详情') }}</span>
                    </div>
                  </div>
                </template>
              </el-table-column>
            </TableSelf>

            <div class="paginationBox flexRowAC">
              <el-pagination
                background
                :current-page="pagination.currentPage"
                :page-size="pagination.pageSize"
                :page-sizes="[10, 20, 50, 100]"
                :total="pagination.total"
                layout="total, prev, pager, next, sizes"
                class="justifyAlign"
                @size-change="handleSizeChange"
                @current-change="handleCurrentChange"
              />
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { translatePhrase as uiText } from '@/i18n'

import {authManager} from '@/utils/auth'
import {computed, onMounted, onBeforeUnmount, reactive, ref, watch} from 'vue'
import {useRouter, useRoute} from 'vue-router'
import CloudEventEvidence from './cloudAi/CloudEventEvidence.vue'
import AudioMonitorEvidence from './cloudAi/AudioMonitorEvidence.vue'
import { isAudioEvent, isMonitorSource } from '@/utils/audioMonitor.mjs'
import CloudDeviceEvidence from './cloudAi/CloudDeviceEvidence.vue'
import EventLlmReviewButton from './EventLlmReviewButton.vue'
import {ElMessage, ElMessageBox} from 'element-plus'
import {Document, Monitor, Location, Clock, User, Picture, Plus, CircleCheck, Headset} from '@element-plus/icons-vue'
import {
  batchDeleteEvents,
  deleteEvent,
  getEventById,
  getEventPage,
  updateEventStatus
} from '@/api/eventManagement'
import { clacPXToVW } from '@/utils/index'

const router = useRouter()
const route = useRoute()

const toolbarButtonList = computed(() => [
  { name: '导出', svg: 'export', clickFn: () => handleExportEvents() }
])

// current
const activeTab = ref('maintenance')

// in data
const selectedRows = ref([])

// control
const showDetailView = ref(false)
const selectedEvent = ref(null)
const isAudioMonitorEvent = computed(() => isMonitorSource(selectedEvent.value?.eventData))
const isCloudEvent = computed(() => {
  try {
    const value = selectedEvent.value?.eventData
    return (typeof value === 'string' ? JSON.parse(value) : value)?.source === 'CLOUD_AI'
  } catch { return false }
})
const isCloudDeviceEvent = computed(() => {
  try {
    const value = selectedEvent.value?.eventData
    return (typeof value === 'string' ? JSON.parse(value) : value)?.source === 'CLOUD_DEVICE'
  } catch { return false }
})

// form
const feedbackForm = ref({
  description: '',
  uploadImage: '',
  status: '未完成'
})

// form
const searchForm = reactive({
  eventName: '',
  dateRange: []
})

// configuration
const pagination = reactive({
  currentPage: 1,
  pageSize: 10,
  total: 0
})

// Load
const loading = ref(false)

// tabledata
const tableData = ref([])

// data ( after already )
const paginatedData = computed(() => tableData.value)

const statusLabelMap = {
  pending: '待处理',
  processing: '处理中',
  completed: '已完成',
  closed: '已关闭'
}

const statusCodeMap = {
  未完成: 'processing',
  待处理: 'pending',
  处理中: 'processing',
  已完成: 'completed',
  已关闭: 'closed'
}

const isRequestSuccess = (res) => res?.code === 200 || res?.success === true

const formatDateTime = (value) => {
  if (!value) return ''
  if (typeof value === 'string') {
    return value.replace('T', ' ').split('.')[0]
  }
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return ''
  const pad = (n) => (n < 10 ? `0${n}` : n)
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

const eventDescription = (item) => {
  const legacyDescription = `设备上报结构化识别事件：${item.eventType}`
  return item.eventType && item.eventDesc === legacyDescription ? item.eventType : item.eventDesc
}

/** Label heartbeat coordinates so they are never mistaken for the original event position. */
const reportedLocation = (event) => {
  const location = event?.displayLocation
  const { longitude, latitude } = location || {}
  const text = location?.address || (longitude != null && latitude != null ? `${longitude}, ${latitude}` : '')
  if (!text) return event?.reportLocation?.trim() || '—'
  return location.source === 'DEVICE_HEARTBEAT' ? uiText('设备位置参考：{value0}', { value0: text }) : text
}

/** Prefer the signed view URL; older rows may already contain a browser-readable image link. */
const reportImageUrl = (event) => {
  const legacyUrl = event.reportImg?.trim() || ''
  return event.reportImageUrl || (/^(?:https?:\/\/|\/(?![\\/]))/i.test(legacyUrl) ? legacyUrl : '')
}

const normalizeEvent = (item) => ({
  id: item.id,
  eventDesc: eventDescription(item),
  reportLocation: item.reportLocation,
  displayLocation: item.displayLocation,
  reportDevice: item.reportDevice,
  reportTime: formatDateTime(item.reportTime),
  imageUrl: reportImageUrl(item),
  audioUrl: item.audioUrl,
  eventData: item.eventData,
  status: statusLabelMap[item.eventStatus] || item.eventStatus || '待处理',
  eventStatus: item.eventStatus,
  executor: item.executor,
  executorAvatars: []
})

const loadEvents = async () => {
  loading.value = true
  try {
    const params = {
      current: pagination.currentPage,
      size: pagination.pageSize
    }
    if (searchForm.eventName) params.keyword = searchForm.eventName
    if (searchForm.dateRange?.length === 2) {
      params.startTime = searchForm.dateRange[0]
      params.endTime = searchForm.dateRange[1]
    }

    const res = await getEventPage(params)
    if (!isRequestSuccess(res)) {
      ElMessage.error(res?.message || uiText('加载事件列表失败'))
      return
    }

    const pageData = res.data || {}
    tableData.value = (pageData.records || []).map(normalizeEvent)
    pagination.total = pageData.total || 0
    pagination.currentPage = pageData.current || pagination.currentPage
    pagination.pageSize = pageData.size || pagination.pageSize
  } catch (error) {
    console.error('加载事件列表失败', error)
    ElMessage.error(uiText('加载事件列表失败'))
  } finally {
    loading.value = false
  }
}

// method
const handleSelectionChange = (selection) => {
  selectedRows.value = selection
}

const handleSearch = () => {
  pagination.currentPage = 1
  loadEvents()
}

const handleReset = () => {
  searchForm.eventName = ''
  searchForm.dateRange = []
  pagination.currentPage = 1
  loadEvents()
}

const handleExportEvents = () => {
  ElMessage.success(uiText('正在导出事件列表...'))
  // need to after Export interface
}

const handleDelete = async () => {
  if (!selectedRows.value || selectedRows.value.length === 0) {
    ElMessage.warning(uiText('请先选择要删除的事件'))
    return
  }

  try {
    const message = selectedRows.value.length === 1
        ? `确定要删除事件 "${selectedRows.value[0].eventDesc}" 吗？`
        : `确定要删除选中的 ${selectedRows.value.length} 个事件吗？`

    await ElMessageBox.confirm(
        message,
        uiText('确认删除'),
        {
          confirmButtonText: uiText('确定'),
          cancelButtonText: uiText('取消'),
          type: 'warning'
        }
    )

    if (selectedRows.value.length === 1) {
      const res = await deleteEvent(selectedRows.value[0].id)
      if (!isRequestSuccess(res)) {
        ElMessage.error(uiText('删除失败'))
        return
      }
    } else {
      const ids = selectedRows.value.map((row) => row.id)
      const res = await batchDeleteEvents(ids)
      if (!isRequestSuccess(res)) {
        ElMessage.error(uiText('批量删除失败'))
        return
      }
    }

    ElMessage.success(uiText('删除成功'))
    selectedRows.value = []
    loadEvents()
  } catch (error) {
    if (error !== 'cancel') {
      console.error('删除失败', error)
      ElMessage.info(uiText('已取消删除'))
    }
  }
}

let detailRequest=0
onBeforeUnmount(()=>{detailRequest++})
const handleDetail = async (row) => {
  const seq=++detailRequest, identity=authManager.getIdentitySnapshot()
  const current=()=>seq===detailRequest && authManager.isIdentityCurrent(identity)
  showDetailView.value=false
  selectedEvent.value=null
  try {
    const res = await getEventById(row.id)
    if (!current()) return
    const data=res?.data
    if (!isRequestSuccess(res) || !data?.id || String(data.id)!==String(row.id))
      throw Error('无法核对事件详情，请刷新列表后重新选择。')
    selectedEvent.value={...normalizeEvent(data),...data,
      reportTime:formatDateTime(data.reportTime),eventDesc:eventDescription(data),
      createTime:formatDateTime(data.createTime),updateTime:formatDateTime(data.updateTime)}
  } catch (error) {
    if (current()) ElMessage.error(uiText('加载事件详情失败'))
    return
  }
  showDetailView.value = true
  feedbackForm.value = {
    description: '',
    uploadImage: '',
    status: '未完成'
  }
}

const handleAssignExecutor = (row) => {
  ElMessage.info(uiText('选择执行人: {value0}', { value0: row.eventDesc }))
  // item in will Execute dialog
}

const handleTagMaintenance = () => {
  activeTab.value = 'maintenance'
  ElMessage.info(uiText('切换到标签维护'))
  // item in will page
  // router.push('/tag-management')
}

const handleTagDevice = () => {
  activeTab.value = 'device'
  ElMessage.info(uiText('切换到标签设备'))
  // item in will devicepage
}

const getStatusType = (status) => {
  const normalized = statusCodeMap[status] || status
  const statusMap = {
    pending: '待处理',
    processing: '处理中',
    completed: '已完成:',
    closed: '已关闭',
  }
  return statusMap[normalized] || 'info'
}

const handleSizeChange = (val) => {
  pagination.pageSize = val
  pagination.currentPage = 1
  loadEvents()
}

const handleCurrentChange = (val) => {
  pagination.currentPage = val
  loadEvents()
}

// Process
const beforeUpload = (file) => {
  const isJPG = file.type === 'image/jpeg' || file.type === 'image/png'
  const isLt2M = file.size / 1024 / 1024 < 2

  if (!isJPG) {
    ElMessage.error(uiText('上传图片只能是 JPG/PNG 格式!'))
  }
  if (!isLt2M) {
    ElMessage.error(uiText('上传图片大小不能超过 2MB!'))
  }
  return isJPG && isLt2M
}

const handleUploadSuccess = (response, file) => {
  feedbackForm.value.uploadImage = URL.createObjectURL(file.raw)
  ElMessage.success(uiText('图片上传成功'))
}

// -> new interface
const handleSubmitFeedback = async () => {
  if (!feedbackForm.value.description.trim()) {
    ElMessage.warning(uiText('请输入反馈描述'))
    return
  }

  if (!selectedEvent.value?.id) {
    ElMessage.error(uiText('未获取到事件ID'))
    return
  }

  const statusCode = statusCodeMap[feedbackForm.value.status] || 'processing'

  try {
    const res = await updateEventStatus(selectedEvent.value.id, {
      status: statusCode,
      executor: selectedEvent.value.executor,
      handleResult: feedbackForm.value.description
    })
    if (isRequestSuccess(res)) {
      ElMessage.success(uiText('事件反馈提交成功'))
      showDetailView.value = false
      loadEvents()
    } else {
      ElMessage.error(uiText('提交失败'))
    }
  } catch (error) {
    console.error('提交反馈失败', error)
    ElMessage.error(uiText('提交失败'))
  }
}

const exportItem = ref({ isDisabledExcel: false })
const searchData = ref([
  { label: '关键词', value: 'keyword', type: 'text', default: '' }
])

const searchResetFn = (val, reset) => {
  if (reset && !(val && val.keyword)) {
    handleAdvancedSearchReset()
    return
  }
  handleAdvancedSearch(val || {})
}

// related method
const handleAdvancedSearch = (searchData) => {
  // new form
  if (searchData.keyword) {
    searchForm.eventName = searchData.keyword
  }
  if (searchData.eventName) {
    searchForm.eventName = searchData.eventName
  }
  if (searchData.dateRange && searchData.dateRange.length > 0) {
    searchForm.dateRange = searchData.dateRange
  }

  handleSearch()
}

const handleAdvancedSearchReset = () => {
  searchForm.eventName = ''
  searchForm.dateRange = []
  handleReset()
}

const handleUpload = () => {
  ElMessage.success(uiText('上传功能'))
}

const handleDownloadTemplate = () => {
  ElMessage.success(uiText('下载模板'))
}

const handleBatchOperation = () => {
  ElMessage.success(uiText('批量操作'))
}

onMounted(() => {
  loadEvents()
  if (route.query.eventId) handleDetail({ id: String(route.query.eventId) })
})
watch(() => route.query.eventId, id => { if (id) handleDetail({ id: String(id) }) })
</script>

<style scoped lang="scss">
.event-management {
  height: 100%;
  display: flex;
  flex-direction: column;
  gap: 0;
  background-color: #f5f7fa;
  overflow: hidden;
}

.tenant_Page {
  height: 100%;
  width: 100%;
  border-radius: var(--common-border-radius) var(--common-border-radius) 0 0;
  background: #f0f2f5;
  .tenant_content {
    width: 100%;
    height: 100%;
    background: #fff;
    border-radius: var(--common-border-radius) var(--common-border-radius) 0 0;
    overflow: hidden;
    display: flex;
    flex-direction: column;
  }
  .tableTenBox {
    padding: 20px;
    width: 100%;
    height: 100%;
    border-radius: var(--common-border-radius) var(--common-border-radius) 0 0;
    flex: 1;
    background: #fff;
    align-items: flex-start;
  }
}
.tableTenItU {
  flex: 1;
  min-width: 0;
  height: 100%;
  overflow: auto;
  :deep(.header_tenant_cell) { background: #F8F8F9; }
}
.paginationBox { justify-content: center; height: 100px; }
.operateAppBox { justify-content: flex-end; gap: 2px; }

/*  */
.detail-view {
  flex: 1;
  margin: 0;
  background: white;
  border-radius: var(--common-border-radius) var(--common-border-radius) 0 0;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}

.detail-header {
  padding: 16px 20px;
  border-bottom: 1px solid #f0f0f0;
}

.breadcrumb-nav {
  font-size: 14px;
  color: #606266;
}

.breadcrumb-item {
  cursor: pointer;
  color: #1A53FF;
  transition: color 0.3s;
}

.breadcrumb-item:hover {
  color: #3d70ff;
}

.breadcrumb-item.active {
  color: #303133;
  cursor: default;
}

.breadcrumb-separator {
  margin: 0 8px;
  color: #c0c4cc;
}

.detail-content {
  flex: 1;
  padding: 20px;
  overflow-y: auto;
}

.detail-section {
  margin-bottom: 32px;
}

.feedback-section {
  margin-bottom: 32px;
}

.section-title {
  font-size: 18px;
  font-weight: 600;
  color: #1A53FF;
  margin-bottom: 20px;
}

.detail-item {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  margin-bottom: 20px;
}

.detail-icon {
  width: 24px;
  height: 24px;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #909399;
  flex-shrink: 0;
  margin-top: 4px;
}

.icon-text {
  font-size: 12px;
  font-weight: 600;
  color: #909399;
}

.detail-content-wrapper {
  flex: 1;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.detail-label {
  font-size: 14px;
  color: #909399;
  font-weight: 500;
  min-width: 80px;
}

.detail-value {
  font-size: 14px;
  color: #303133;
  font-weight: 400;
  line-height: 1.5;
}

.event-description {
  margin: 0;
  line-height: 1.6;
  color: #303133;
  margin-bottom: 8px;
}

.event-data-block {
  max-width: 100%;
}

.event-data {
  margin: 0;
  white-space: pre-wrap;
  word-break: break-word;
  font-family: monospace;
  background: #f7f8fa;
  padding: 8px;
  border-radius: 6px;
  border: 1px solid #ebeef5;
}

.status-tag {
  margin-left: 0;
  align-self: flex-start;
}

.audio-row { display: flex; align-items: center; gap: 8px; flex-wrap: wrap; }
.audio-row a { color: var(--el-color-primary); }

/* 上报图片 */
.report-images {
  display: flex;
  gap: 12px;
  flex-wrap: wrap;
}

.image-item {
  width: 120px;
  height: 80px;
  border-radius: 8px;
  overflow: hidden;
  border: 1px solid #e4e7ed;
}

.image-item img {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.preview-image {
  width: 120px;
  height: 80px;
  border-radius: 8px;
  object-fit: cover;
}

.table-report-img {
  width: 40px;
  height: 40px;
  border-radius: 4px;
  object-fit: cover;
  display: block;
}

.no-image {
  color: #909399;
  font-size: 12px;
}

/* form */
.feedback-textarea {
  width: 530px;
}

.feedback-textarea :deep(.el-textarea__inner) {
  border-radius: 8px;
  border: 1px solid #dcdfe6;
  padding: 12px;
  font-size: 14px;
  line-height: 1.5;
  width: 530px;
  height: 113px;
  resize: none;
}

.feedback-textarea :deep(.el-textarea__inner):focus {
  border-color: #1A53FF;
}

/*  */
.upload-area {
  width: 120px;
  height: 80px;
}

.image-uploader {
  width: 100%;
  height: 100%;
}

:deep(.el-upload) {
  width: 100%;
  height: 100%;
  border: 2px dashed #d3d3d3;
  border-radius: 8px;
  cursor: pointer;
  position: relative;
  overflow: hidden;
  transition: border-color 0.3s;
}

:deep(.el-upload:hover) {
  border-color: #1A53FF;
}

.upload-placeholder {
  width: 100%;
  height: 100%;
  display: flex;
  align-items: center;
  justify-content: center;
  background: #fafbfc;
}

.upload-icon {
  font-size: 24px;
  color: #8c939d;
}

.uploaded-image {
  width: 100%;
  height: 100%;
  object-fit: cover;
}

/*  */
.status-radio-group {
  display: flex;
  gap: 24px;
}

.status-radio-group :deep(.el-radio) {
  margin-right: 0;
}

.status-radio-group :deep(.el-radio__label) {
  font-size: 14px;
  color: #303133;
}

.status-radio-group :deep(.el-radio__input.is-checked .el-radio__inner) {
  background-color: #1A53FF;
  border-color: #1A53FF;
}

.status-radio-group :deep(.el-radio__input.is-checked + .el-radio__label) {
  color: #1A53FF;
}

/* operationbutton */
.action-buttons {
  display: flex;
  justify-content: flex-start;
  gap: 16px;
  padding-top: 32px;
  border-top: 1px solid #f0f0f0;
  margin-top: 32px;
}

.action-buttons .el-button {
  min-width: 120px;
  height: 40px;
  font-size: 16px;
  font-weight: 500;
  border-radius: 8px;
}

.action-buttons .el-button--primary {
  background-color: #1A53FF;
  border-color: #1A53FF;
}

.action-buttons .el-button--primary:hover {
  background-color: #3d70ff;
  border-color: #3d70ff;
}

/*  */
.list-view {
  height: 100%;
  display: flex;
  flex-direction: column;
  gap: 0;
}

/* Execute info */
.executor-info {
  display: flex;
  align-items: center;
  gap: 8px;
}

.executor-avatars {
  display: flex;
  position: relative;
}

.executor-avatar {
  width: 24px;
  height: 24px;
  border-radius: 50%;
  border: 2px solid white;
  margin-left: -8px;
}

.executor-avatar:first-child {
  margin-left: 0;
}

.executor-names {
  font-size: 12px;
  color: #606266;
  white-space: nowrap;
}

.no-executor {
  color: #909399;
  font-size: 12px;
}

/*  */
:deep(.el-tag) {
  border-radius: 4px;
}

/* main new */
:deep(.el-button--primary) {
  background-color: #1A53FF;
  border-color: #1A53FF;
}

:deep(.el-button--primary:hover) {
  background-color: #3d70ff;
  border-color: #3d70ff;
}
</style>
