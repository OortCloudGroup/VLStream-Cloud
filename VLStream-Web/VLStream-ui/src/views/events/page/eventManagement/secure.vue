<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<!-- eslint-disable no-unused-vars -->

<template>
  <div class="event-management-page">
    <DeviceClassificationLayout
      protocol-type="ALL"
      :show-assignment="false"
      @filter-change="handleClassificationFilter"
    >
      <div class="device-table-panel">
          <div class="depNameBox_out flexRowAC">
            <div class="depNameBox flexRowAC">
              <div class="exportBtnBox flexRowAC">
                <div v-if="editShow" class="exportBtn newBtn flexRowAC">
                  <el-icon class="BtnImg">
                    <Plus />
                  </el-icon>{{ $tp('新增事件') }} </div>
                <div v-if="showMoreDelete" class="exportBtn newBtn flexRowAC">
                  <el-icon class="BtnImg">
                    <UploadFilled />
                  </el-icon>{{ $tp('导出') }} </div>
                <div class="oort_button_group">
                  <div v-if="editShow" class="oort_button_group_item">
                    <el-icon>
                      <Edit />
                    </el-icon>
                    <span>{{ $tp('编辑') }}</span>
                  </div>
                  <div v-if="editShow" class="oort_button_group_line" />
                  <!--                  <div class="oort_button_group_item" @click="deleteTask">-->
                  <!--                    <el-icon>-->
                  <!--                      <Delete />-->
                  <!--                    </el-icon>-->
                  <!-- <span>Delete </span> -->
                  <!--                  </div>-->
                  <button-group
                    :button-list="[
                      {svg: 'table_del', name: '删除' ,clickFn: deleteTask},
                      {svg: 'table_incomingRecord', name: itemTemp||'事件类型' ,clickFn: '',children:eventItemList},
                    ]"
                  />
                </div>
              </div>
            </div>
            <div class="tabs-btn">
              <el-radio-group v-model="tabActive" size="default" @change="tabsAChange">
                <el-radio-button value="0"> {{ $tp('全部') }} </el-radio-button>
                <el-radio-button value="2"> {{ $tp('正在处理') }} </el-radio-button>
                <el-radio-button value="1"> {{ $tp('已完成') }} </el-radio-button>
              </el-radio-group>
            </div>
            <div class="searchHeight_out flexRowAC">
              <search-height-box inline keyword="keyword" :placeholder="$tp('搜索')" :data="searchData" @handle="searchResetFn" />
              <EventColumnSettings v-model="eventColumns" @reset="resetEventColumns" />
              <export-excel-pdf :item="exportOptions" :busy="listLoading || deleting" @handle="format => eventExportRef.open(format)" />
            </div>
          </div>
          <el-table
            ref="eventTableRef"
            :key="columnLayoutKey"
            v-loading="listLoading"
            class="new_table vertically-centered-actions"
            scrollbar-always-on
            header-cell-class-name="header_tenant_cell"
            stripe
            :row-class-name="tableRowClassName"
            :data="tableData"
            row-key="id"
            highlight-current-row
            @row-click="handleRowClick"
            @selection-change="handleSelectionChange"
          >
            <el-table-column type="selection" width="48" />
            <el-table-column :label="$tp('序号')" min-width="64">
              <template #default="scope">
                {{ scope.$index + (page - 1) * pagesize + 1 }}
              </template>
            </el-table-column>
            <el-table-column v-for="column in visibleEventColumns" :key="column.key"
              :prop="column.key" :label="$tp(column.label)" :min-width="column.width"
              :show-overflow-tooltip="!['pics', 'video', 'status', 'position'].includes(column.key)">
              <template #default="scope">
                <el-tag v-if="column.key === 'status'" :type="getStatusType(scope.row.status)">
                  {{ getStatusText(scope.row.status) }}
                </el-tag>
                <template v-else-if="column.key === 'pics'">
                <div v-if="scope.row.pics?.length > 0">
                  <el-image
                    :src="covertCurrentLocationURL(scope.row.pics[0])"
                    :preview-src-list="scope.row.pics.map((pic: any) => covertCurrentLocationURL(pic))"
                    :initial-index="0"
                    class="eventImg"
                    fit="cover"
                    :preview-teleported="true"
                  />
                  <span class="eventImgText">+{{ scope.row.pics?.length }}</span>
                </div>
                <span v-else>{{ $tp('暂无图片') }}</span>
                </template>
                <template v-else-if="column.key === 'video'">
                <div v-if="hasEventVideoReferences(scope.row)" class="video-container" role="button" tabindex="0" :aria-label="$tp('播放视频')"
                  @click.stop="openVideoDialog(scope.row)" @keydown.enter="openVideoDialog(scope.row)" @keydown.space.prevent="openVideoDialog(scope.row)">
                  <span aria-hidden="true">▶</span>
                </div>
                <el-tag v-else-if="hasEventAudio(scope.row)" type="success" role="button" tabindex="0" style="cursor:pointer"
                  @click.stop="confirmAlert(scope.row, 'ignore')" @keydown.enter.stop="confirmAlert(scope.row, 'ignore')"
                  @keydown.space.prevent.stop="confirmAlert(scope.row, 'ignore')">♫ {{ $tp('录音') }}</el-tag>
                <div v-else class="no-video">
                  <span>{{ $tp('暂无视频') }}</span>
                </div>
                </template>
                <EventLocation v-else-if="column.key === 'position'" :event="scope.row" />
                <template v-else>{{ scope.row[column.key] }}</template>
              </template>
            </el-table-column>
            <el-table-column fixed="right" align="right" :label="$tp('操作')" width="240">
              <template #default="scope">
                <div class="operateAppBox flexRowAC">
                  <EventLlmReviewButton v-if="!isAudioEvent(scope.row)" :event-id="scope.row.id" />
                  <div v-if="scope.row.status !== 1 && scope.row.mod_status === 0&&false" class="new_table_svg_group" @click="confirmAlert(scope.row, 'confirm')">
                    <oort-svg-icon
                      width="14"
                      height="14"
                      name="enable"
                      class="new_table_svg_group_svg"
                    />
                    <span>{{ $tp('确认事件') }}</span>
                  </div>
                  <template v-else>
                    <div class="new_table_svg_group" @click="phoneFBackFn(scope.row)">
                      <oort-svg-icon width="14" height="14" name="table_incoming" class="new_table_svg_group_svg" />
                      <span>{{ $tp('反馈') }}</span>
                    </div>
                    <div class="new_table_svg_group" role="button" tabindex="0" :aria-label="$tp('详情')" :title="$tp('详情')" @click.stop="confirmAlert(scope.row, 'ignore')" @keydown.enter.stop="confirmAlert(scope.row, 'ignore')" @keydown.space.prevent.stop="confirmAlert(scope.row, 'ignore')">
                      <oort-svg-icon
                        width="14"
                        height="14"
                        name="table_detail"
                        class="new_table_svg_group_svg"
                      />
                    </div>
                  </template>
                  <div v-if="scope.row.status === 2&&false" class="new_table_svg_group" @click="taskAssignment(scope.row)">
                    <oort-svg-icon
                      width="14"
                      height="14"
                      name="allocation"
                      class="new_table_svg_group_svg"
                    />
                    <span>{{ $tp('任务分配') }}</span>
                  </div>
                </div>
              </template>
            </el-table-column>
          </el-table>
          <div class="paginationBox flexRowAC">
            <el-pagination
              background
              :page-sizes="[10, 20, 50, 100]"
              :page-size="pagesize"
              layout="total, prev, pager, next, sizes"
              :total="count"
              class="justifyAlign"
              @size-change="handleSizeChange"
              @current-change="handleCurrentChange"
            />
          </div>
      </div>
    </DeviceClassificationLayout>
    <EventExportDialog ref="eventExportRef" :rows="tableData" :selected-rows="selectedRows"
      :columns="visibleEventColumns" :query="buildEventQuery()" :page-offset="(page - 1) * pagesize" :total="Number(count)" />
    <!-- event/ event -->
    <!-- <ConfirmAlertDialog
      v-model:visible="confirmAlertVis"
      :data="currentItem"
      :dialog-type="dialogType"
      @success="sucessFun"
      @close="confirmAlertVis = false"
    /> -->
    <ConfirmEventDialog v-model:visible="confirmAlertVis" :data="currentItem" @refresh="getList" />
    <!-- event -->
    <event-phone-f-back v-model:visible="eventDetailsFBVis" :data="currentItem" @close="eventDetailsFBVis = false" />
    <!--  -->
    <event-details-dialog v-model="eventDetailsVis" :data="currentItem" @close="eventDetailsVis = false" />
    <!-- event -->
    <event-phone-confirm v-model:visible="eventDetailsCoVis" :data="currentItem" @close="eventDetailsCoVis = false" @refresh="getList" />
    <!-- dialog -->
    <el-dialog
      v-model="videoDialogVisible"
      class="locale-dialog locale-dialog--wide"
      :title="$tp('视频播放')"
      :before-close="closeVideoDialog"
    >
      <EventRecordedVideos :event-id="currentVideo.id" :active="videoDialogVisible" />
    </el-dialog>
    <!-- task -->
    <SchedulingDialog
      v-model:visible="schedulingVisible"
      :current-item="currentItem"
      @refresh="getList"
    />
  </div>
</template>

<script setup lang="ts">
import EventLocation from './components/EventLocation.vue'
import EventLlmReviewButton from '@/views/DecisionAI/EventLlmReviewButton.vue'
import EventExportDialog from './components/EventExportDialog.vue'
import { translatePhrase as uiText } from '@/i18n'
import EventRecordedVideos from './components/EventRecordedVideos.vue'
import { hasEventAudio, isAudioEvent } from '@/utils/audioMonitor.mjs'
import { hasEventVideoReferences } from './components/eventVideos.mjs'

import { ref, onMounted, onUnmounted, reactive, computed, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { authManager } from '@/utils/auth'
import EventColumnSettings from './components/EventColumnSettings.vue'
import { normalizeEventColumns } from './components/eventColumns.mjs'
import { ElMessage, ElMessageBox } from 'element-plus'
// import { Delete } from '@element-plus/icons-vue'
import SchedulingDialog from './components/schedulingDialog.vue'
import ConfirmEventDialog from './components/confirmEventDialog/index.vue'
import eventDetailsDialog from './components/eventDetailsDialog/index.vue'
import DeviceClassificationLayout from '@/components/DeviceClassificationLayout/index.vue'
import { getClassificationDeviceIds } from '@/api/device/classification'
import { delEvent, eventList, eventDetail, event_item_list } from '@/api/smartCity/events'
import { clacPXToVW } from '@/utils/index'
import { useUserStore } from '@/store/modules/useraPaas'
import EventPhoneFBack from '@/pages/events/views/page/eventManagement/eventPhoneFBack.vue'
import EventPhoneConfirm from '@/pages/events/views/page/eventManagement/eventPhoneConfirm.vue'
import { covertCurrentLocationURL } from '@/utils/converGatewayPath'
import dayjs from 'dayjs'
import { translatePhrase } from '@/i18n'

const store = useUserStore()
const getAccessToken = () => store.userInfo?.accessToken || store.token || sessionStorage.getItem('token') || sessionStorage.getItem('accessToken') || localStorage.getItem('apaas_token') || localStorage.getItem('accessToken') || ''
// Match existing browser-local UI preferences, scoped to the signed-in tenant/user.
const columnStorageKey = computed(() => `vls:event-columns:v1:${store.tenantId || store.userInfo?.tenantId || store.userInfo?.tenant_id || 'default'}:${store.userInfo?.user_id || store.userInfo?.userId || store.userInfo?.id || 'anonymous'}`)
const eventColumns = ref(normalizeEventColumns())
const visibleEventColumns = computed(() => eventColumns.value.filter(column => column.visible))
const columnLayoutKey = computed(() => visibleEventColumns.value.map(column => column.key).join(','))
watch(columnStorageKey, key => {
  try {
    eventColumns.value = normalizeEventColumns(JSON.parse(localStorage.getItem(key) || 'null'))
  } catch {
    eventColumns.value = normalizeEventColumns()
  }
}, { immediate: true })
const resetEventColumns = () => {
  eventColumns.value = normalizeEventColumns()
}
watch(eventColumns, columns => {
  selectedRows.value = []
  try {
    localStorage.setItem(columnStorageKey.value, JSON.stringify(columns.map(({ key, visible }) => ({ key, visible }))))
  } catch {
    ElMessage.warning(uiText('列设置无法保存，刷新后将恢复默认'))
  }
}, { deep: true })
const editShow = ref(false)
const showMoreDelete = ref(false)
const eventDetailsFBVis = ref(false) // event
const eventDetailsCoVis = ref(false) // event
const tabActive = ref('0')
const currentItem = ref<any>(null)
const eventDetailsVis = ref(false)
const videoDialogVisible = ref(false)
const currentVideo = ref<any>({})
const selectedRows = ref<any[]>([])
const eventTableRef = ref()
const eventExportRef = ref()
const exportOptions = Object.fromEntries(['Excel', 'PDF', 'HTML', 'XML', 'JSON', 'CSV'].map(format => [`isDisabled${format}`, false]))
const deleting = ref(false)
const listLoading = ref(false)
let listRequestId = 0
const eventItemList = ref<any[]>([]) // event
const itemTemp = ref<any>('') // event value
const tableRowClassName = ({ row }) => {
  if (row.status === 2) {
    return 'blueFont'
  } else {
    return ''
  }
}
const tabsAChange = () => {
  params.status = Number(tabActive.value)
  params.page = 1
  getList()
}

const getStatusType = (status: string | number) => {
  const statusMap = {
    '0': 'warning',
    // '1': 'success',
    '1': 'plain1',
    '2': 'primary'
  }
  return statusMap[status] || 'info'
}
const schedulingVisible = ref(false)

const taskAssignment = (data) => {
  currentItem.value = data
  schedulingVisible.value = true
}

const getStatusText = (status) => {
  const statusTextMap = {
    '1': '已完成',
    '2': '正在处理'
  }
  return statusTextMap[String(status)] || uiText('未知状态')
}
const getStatusType2 = (status: string | number) => {
  const statusMap = {
    '0': 'warning',
    '1': 'success',
    '2': 'primary'
  }
  return statusMap[status] || 'info'
}

const getStatusText2 = (status: string | number) => {
  const statusTextMap = {
    '0': '待确认',
    '1': '真实告警',
    '2': '维保',
    '3': '误报'
  }
  return statusTextMap[String(status)] || uiText('未知状态')
}

const confirmAlertVis = ref(false)
const dialogType = ref('confirm')

const count = ref<any>(0)
const page = ref<number>(1)
const pagesize = ref<number>(10)
const tableData = ref<any[]>([])
// const sucessFun = () => {
// }
const params = reactive({
  accessToken: store.token,
  keyword: '',
  page: 1,
  pagesize: 10,
  status: 0, // 1:已完成 2:正在处理 0:全部
  mod_type: 2 // main full
})
const classificationFilter = reactive({
  active: false,
  deviceIds: [] as string[]
})

const handleClassificationFilter = async(filter: { categoryType?: string, categoryId?: string }) => {
  params.page = 1
  page.value = 1
  if (!filter.categoryType || !filter.categoryId) {
    classificationFilter.active = false
    classificationFilter.deviceIds = []
    await getList()
    return
  }
  try {
    const response: any = await getClassificationDeviceIds(filter.categoryType, filter.categoryId)
    classificationFilter.active = true
    classificationFilter.deviceIds = (response.data || []).map((id: any) => String(id))
    await getList()
  } catch (error: any) {
    ElMessage.error(error.message || uiText('获取分类设备失败'))
  }
}

const buildEventQuery = () => {
  const data: Record<string, any> = {
    ...params,
    item: itemTemp.value,
    device_filter_active: classificationFilter.active,
    device_ids: classificationFilter.active ? [...classificationFilter.deviceIds] : undefined
  }
  if (datePickerTime.value?.length) {
    data.start_at = dayjs(datePickerTime.value[0]).format('YYYY-MM-DD HH:mm:ss')
    data.end_at = dayjs(datePickerTime.value[1]).format('YYYY-MM-DD 23:59:59')
  }
  return data
}

const getList = async() => {
  const requestId = ++listRequestId
  listLoading.value = true
  selectedRows.value = []
  eventTableRef.value?.clearSelection()
  try {
    const res:any = await eventList(buildEventQuery())
    if (requestId !== listRequestId) return
    if (res.code === 200) {
      tableData.value = res.data.list
      count.value = res.data.count
    } else {
      ElMessage.error(res.msg || uiText('获取数据失败'))
    }
  } catch (error: any) {
    if (requestId !== listRequestId) return
    ElMessage.error(error.message || uiText('获取数据失败'))
  } finally {
    if (requestId === listRequestId) listLoading.value = false
  }
}
const handleSizeChange = (val: number) => {
  pagesize.value = val
  params.pagesize = val
  getList()
}

const handleCurrentChange = (val: number) => {
  page.value = val
  params.page = val
  getList()
}

const _editTask = (data) => {
  console.log(data)
}

// Process table
const handleSelectionChange = (selection: any[]) => {
  selectedRows.value = listLoading.value ? [] : selection
}

const handleRowClick = (row: any) => {
  if (listLoading.value || deleting.value) return
  eventTableRef.value?.toggleRowSelection(row)
}

const deleteTask = async() => {
  if (deleting.value) return
  if (selectedRows.value.length === 0) {
    ElMessage.warning(uiText('请选择要删除的事件'))
    return
  }

  const ids = [...new Set(selectedRows.value.map(row => row.id))]
  deleting.value = true
  try {
    try {
      await ElMessageBox.confirm(
        translatePhrase('确定删除所选事件吗？'),
        translatePhrase('删除确认'),
        {
          confirmButtonText: uiText('确定'),
          cancelButtonText: uiText('取消'),
          type: 'warning'
        }
      )
    } catch {
      return
    }

    const results = await Promise.allSettled(ids.map(id =>
      Promise.resolve().then(() => delEvent({ id }))
    ))
    const succeeded = results.filter(result =>
      result.status === 'fulfilled' && result.value?.code === 200
    ).length
    const failed = results.length - succeeded
    if (failed === 0) {
      ElMessage.success(uiText('已删除 {count} 条事件', { count: succeeded }))
    } else if (succeeded > 0) {
      ElMessage.warning(uiText('已删除 {success} 条事件，{failed} 条删除失败，请重试', { success: succeeded, failed }))
    } else {
      ElMessage.error(uiText('{count} 条事件删除失败，请重试', { count: failed }))
    }
    await getList()
  } finally {
    deleting.value = false
  }
}

// event
const phoneFBackFn = (data) => {
  eventDetailsFBVis.value = true
  currentItem.value = data
}

const confirmAlert = (data, type = 'confirm') => {
  currentItem.value = data
  dialogType.value = type
  if (type === 'confirm') {
    eventDetailsCoVis.value = true
  } else {
    confirmAlertVis.value = true
  }
}

const openVideoDialog = (data) => {
  currentVideo.value = data
  if (hasEventVideoReferences(data)) videoDialogVisible.value = true
}

const closeVideoDialog = () => {
  videoDialogVisible.value = false
  currentVideo.value = {}
}

// related
const datePickerTime = ref([])
const searchData = ref<any>([])
searchData.value = [
  { label: '设备名称', value: 'keyword', type: 'text', default: '' },
  { label: '时间', value: 'datePickerTime', type: 'daterange', default: [] }
]
const searchResetFn = (val: any, reset) => {
  if (reset) {
    params.page = 1
  }
  params.keyword = val?.keyword || ''
  datePickerTime.value = val.datePickerTime
  getList()
}

// event - new
const itemFn = (tt) => {
  itemTemp.value = tt.item
  getList()
}

// event
const event_item_listFn = async() => {
  let data = {
    accessToken: getAccessToken(),
    mod_type: 2 // event 1:event 2: main full
  }
  let res: any = await event_item_list(data)
  if (res.code === 200) {
    let list = res.data?.list?.map(tt => ({
      ...tt,
      name: `${tt.item}`,
      svg: 'table_incomingRecord',
      clickFn: () => itemFn(tt)
    }))
    eventItemList.value = list || []
  }
}

const route = useRoute(), router = useRouter()
let linkedEventRequest = 0
watch(() => route.query.eventId, async eventId => {
  const request = ++linkedEventRequest
  if (typeof eventId !== 'string' || !eventId) return
  const identity = authManager.getIdentitySnapshot()
  try {
    const response: any = await eventDetail({ id: eventId })
    if (request !== linkedEventRequest || !authManager.isIdentityCurrent(identity)) return
    if (response.code !== 200 || String(response.data?.id ?? '') !== eventId) throw new Error(response.msg || '事件不存在或无权访问')
    currentItem.value = response.data
    confirmAlertVis.value = true
    const query = { ...route.query }
    delete query.eventId
    delete query.from
    await router.replace({ path: route.path, query })
  } catch (error: any) {
    if (request === linkedEventRequest && authManager.isIdentityCurrent(identity)) ElMessage.error(error.message || '加载关联事件失败')
  }
}, { immediate: true })
onUnmounted(() => { linkedEventRequest++; listRequestId++ })
onMounted(() => {
  event_item_listFn() // event -list
  getList()
})
</script>
<style>
.vertically-centered-actions .el-table__body tr.hover-row > td:last-child,
.vertically-centered-actions .el-table__body tr.current-row > td:last-child {
  display: table-cell;
  vertical-align: middle;
}
.vertically-centered-actions .el-table__body tr.hover-row > td:last-child > .cell,
.vertically-centered-actions .el-table__body tr.current-row > td:last-child > .cell {
  position: absolute;
  top: 0;
  bottom: 0;
  right: 0;
  display: flex;
  align-items: center;
  width: max-content;
  padding-left: 28px;
  background-color: var(--el-table-tr-bg-color, #fff);
}
.vertically-centered-actions .el-table__body tr.el-table__row--striped > td:last-child > .cell {
  background-color: var(--el-fill-color-lighter);
}
.vertically-centered-actions .el-table__body tr.hover-row:hover:not(.current-row) > td:last-child > .cell {
  background-color: var(--el-color-primary-hb);
}
.vertically-centered-actions .el-table__body tr.current-row > td:last-child > .cell {
  background-color: var(--el-color-primary-hb2);
}
.blueFont .el-table__cell .cell{
  color: blue !important;
}

</style>
<style lang="scss" scoped>
.event-management-page {
  height: 100%;
  width: 100%;
}

.device-table-panel {
  flex: 1;
  min-width: 0;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

:deep(.depNameBox_out) {
  padding: 0 20px;
  min-height: 52px;
  display: flex !important;
  align-items: center;
  flex-wrap: wrap;
  gap: 10px 16px;

  .el-tabs__item {
    color: #999999;
  }

  .el-tabs__item.is-active {
    color: var(--el-color-primary);
  }

  .el-radio-group {
    border-radius: 40px !important;
    background-color: #fafafa;

    .el-radio-button {
      border-radius: 40px !important;
      overflow: hidden;
      background-color: #fafafa;
      border: none;
    }

    .el-radio-button__inner {
      background-color: #fafafa;
      border: none;
    }

    .is-active {
      .el-radio-button__inner {
        background-color: var(--el-color-primary);
      }
    }
  }
}

.tabs-btn {
  position: static;
  flex: 1 1 300px;
  min-width: 0;
  display: flex;
  justify-content: center;
}

:deep(.tableTenBox) {
  align-items: flex-start;

  .header_tenant_cell {
    background: #F8F8F9;
  }
}

.exportBtnBox {
  gap: 12px;
}

.exportBtn {
  cursor: pointer;
  justify-content: center;
  padding: 0 12px;
  height: 32px;
  background: var(--el-color-primary);
  border-radius: 5px;
  border: 1px solid var(--el-color-primary);
  font-size: 14px;
  color: #FFFFFF;
  box-shadow: 0px 2px 0px 0px rgba(0, 0, 0, 0.04);

  .BtnImg {
    width: 14px;
    height: 14px;
    margin-right: 8px;
    background-size: cover;
  }

  &.Btn2 {
    background: #FFFFFF;
    color: #333333;
    border: 1px solid rgba(217, 217, 217, 1);
  }

  .line {
    width: 1px;
    height: 14px;
    margin-right: 8px;
    background-color: var(--el-border-color);
  }
}

.paginationBox {
  justify-content: flex-end;
  height: 100px;
}

.operateAppBox {
  justify-content: flex-end;
  gap: 2px;

  .appBtn {
    line-height: 22px;
    cursor: pointer;
    padding: 6px 12px;
    border: 0.5px solid rgba(220, 223, 230, 1);
    border-radius: 2px;
  }
}

.depNameBox {
  font-size: 16px;
  color: #333333;
  font-weight: 700;
  gap: 8px;

  >span {
    font-size: 12px;
    color: #939393;
    font-weight: 400;
  }

  >.depNameImg {
    width: 24px;
    height: 24px;
    margin: 0 0.25rem;
    border-radius: 50%
  }

  &_out {
    justify-content: space-between;
    padding-bottom: 10px;
  }

  &.column {
    flex-direction: column;
    align-items: flex-start;
    gap: 0;
  }
}

.searchHeight_out {
  gap: 12px;
  flex: 0 1 auto;
  min-width: 0;
  margin-inline-start: auto;
}

:deep(.el-table .cell) {
  word-break: normal;
  overflow-wrap: normal;
}

:deep(.el-table th .cell) {
  min-height: 40px;
  line-height: 1.2;
  white-space: normal;
}

:deep(.el-table td .cell) {
  white-space: nowrap;
}

@media (max-width: 1400px) {
  :deep(.depNameBox_out) {
    padding-inline: 12px;
  }

  .tabs-btn {
    order: 3;
    flex-basis: 100%;
  }
}

.oort_button_group {
  border-radius: 20px;
  background: var(--el-menu-hover-bg-color);
  height: 36px;
  display: flex;
  align-items: center;

  &_item {
    padding: 0 12px;
    height: 100%;
    cursor: pointer;
    display: flex;
    align-items: center;
    flex-direction: row;

    span {
      color: var(--el-color-primary);
      font-size: 14px;
      margin: 0 4px;
      font-weight: 500;
    }
  }

  &_item:first-child:hover {
    background: var(--el-color-primary-hb);
    border-top-left-radius: 20px;
    border-bottom-left-radius: 20px;
  }

  &_item:hover {
    background: var(--el-color-primary-hb);
  }

  &_item:last-child:hover {
    background: var(--el-color-primary-hb);
    border-top-right-radius: 20px;
    border-bottom-right-radius: 20px;
  }

  &_line {
    width: 1px;
    height: 16px;
    background: var(--el-color-primary-hb2);
  }
}

.delete_row {
  text-decoration: line-through;
  color: #999;
}

.new_table_svg_group {
  cursor: pointer;
  padding: 4px;
  border-radius: 4px;

  &:hover {
    background-color: var(--el-color-primary-hb);
  }

  .new_table_svg_group_svg {
    fill: var(--el-color-primary) !important;

    svg {
      fill: var(--el-color-primary) !important;
    }

    use {
      fill: var(--el-color-primary) !important;
    }

    path {
      fill: var(--el-color-primary) !important;
    }

    * {
      fill: var(--el-color-primary) !important;
    }
  }
}
.oort_button_group_item{
  color: var(--el-color-primary);
}

.eventImg {
  width: 48px;
  height: 48px;
  border-radius: 4px;
}

.eventImgText {
  /*  */
  pointer-events: none;
  position: absolute;
  top: 20px;
  left: 28px;
  font-family: PingFangSC-Regular;
  font-size: 14px;
  color: #FFFFFF;
  font-weight: 400;
}
.eventImg {
  width: 48px;
  height: 48px;
  border-radius: 4px;
}

.video-container {
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  width: 48px;
  height: 48px;
  border-radius: 4px;
  overflow: hidden;
  background: #0a0a0a;
  position: relative;
  cursor: pointer;

  :deep(.xgplayer) {
    width: 100% !important;
    height: 100% !important;
  }

  :deep(.xgplayer-video) {
    width: 100% !important;
    height: 100% !important;
    object-fit: cover;
  }

  :deep(.xgplayer-controls) {
    display: none; // control null / empty
  }

  .video-play-overlay {
    position: absolute;
    top: 0;
    left: 0;
    right: 0;
    bottom: 0;
    display: flex;
    align-items: center;
    justify-content: center;
    background: rgba(0, 0, 0, 0.3);
    opacity: 0;
    transition: opacity 0.3s ease;

    .play-icon {
      color: white;
      font-size: 16px;
    }
  }

  &:hover .video-play-overlay {
    opacity: 1;
  }
}

.no-video {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 48px;
  height: 48px;
  background: #f5f5f5;
  border-radius: 4px;
  color: #999;
  font-size: 10px;
}

.video-dialog-container {
  width: 100%;
  height: 800px;
  border-radius: var(--common-border-radius);
  overflow: hidden;
  background: #000;

  :deep(.xgplayer) {
    width: 100% !important;
    height: 100% !important;
  }

  :deep(.xgplayer-video) {
    width: 100% !important;
    height: 100% !important;
  }
}
.el-table :deep(.xgplayer .xgplayer-start) {
  width: 30px !important;
  height: 30px !important;
}

</style>
<!-- <style>
.el-dialog {
  border-radius: 20px !important;
}

.el-dialog__header.show-close {
  border-bottom: 1.5px solid #e5e7eb !important;
  margin-bottom: 15px !important;
}
</style> -->
