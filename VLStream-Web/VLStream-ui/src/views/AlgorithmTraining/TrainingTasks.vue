<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<template>
  <div class="page-container tenant_Page draHeaPB">
    <div class="tenant_content">
      <div class="tableTenBox flexRowAC">
        <div class="tableTenItU">
          <div class="depNameBox_out flexRowAC">
            <div class="depNameBox flexRowAC">
              <div class="exportBtnBox flexRowAC">
                <button type="button" class="exportBtn newBtn flexRowAC" @click="handleAdd">
                  <el-icon class="BtnImg">
                    <Plus />
                  </el-icon> {{ $tp('新建') }} </button>
                <button-group :button-list="toolbarButtonList" />
              </div>
            </div>
            <div class="searchHeight_out flexRowAC">
              <el-input v-model="queryForm.taskName" :placeholder="$tp('请输入任务名称')" clearable style="width: 200px; margin-right: 8px;" />
              <el-select v-model="queryForm.status" :placeholder="$tp('请选择状态')" clearable style="width: 140px; margin-right: 8px;">
                <el-option :label="$tp('全部')" value="" />
                <el-option :label="$tp('等待中')" value="pending" />
                <el-option :label="$tp('训练中')" value="training" />
                <el-option :label="$tp('已完成')" value="completed" />
                <el-option :label="$tp('失败')" value="failed" />
              </el-select>
              <el-button type="primary" @click="handleSearch">{{ $tp('搜索') }}</el-button>
              <el-button @click="handleReset">{{ $tp('重置') }}</el-button>
            </div>
          </div>

          <TableSelf
            class="new_table"
            header-cell-class-name="header_tenant_cell"
            stripe
            :data="currentPageData"
            @selection-change="handleSelectionChange"
          >
            <el-table-column type="selection" :width="clacPXToVW(55)" />
            <el-table-column :label="$tp('序号')" :width="clacPXToVW(80)" align="center">
              <template #default="scope">{{ scope.$index + 1 }}</template>
            </el-table-column>
            <el-table-column prop="taskName" :label="$tp('任务名称')" show-overflow-tooltip />
            <el-table-column prop="datasetName" :label="$tp('数据集')" show-overflow-tooltip />
            <el-table-column prop="baseModel" :label="$tp('基础模型')" show-overflow-tooltip />
            <el-table-column prop="trainStatusDesc" :label="$tp('状态')" align="center">
              <template #default="scope">
                <el-tag :type="getStatusType(scope.row.trainStatus)" size="small">
                  {{ scope.row.trainStatusDesc }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="progress" :label="$tp('进度')" align="center">
              <template #default="scope">
                <el-progress
                  :percentage="scope.row.progress || 0"
                  :status="getProgressStatus(scope.row.trainStatus)"
                  :stroke-width="8"
                />
              </template>
            </el-table-column>
            <el-table-column prop="createTime" :label="$tp('创建时间')" />
            <el-table-column :label="$tp('操作')" :width="clacPXToVW(220)" fixed="right" align="right">
              <template #default="scope">
                <div class="operateAppBox flexRowAC" @click.stop>
                  <div class="new_table_svg_group" @click="handleDetailRow(scope.row)">
                    <oort-svg-icon width="14" height="14" name="detail_icon" class="new_table_svg_group_svg" />
                    <span>{{ $tp('详情') }}</span>
                  </div>
                  <div class="new_table_svg_group" @click="handleEditRow(scope.row)">
                    <oort-svg-icon width="14" height="14" name="edit_icon" class="new_table_svg_group_svg" />
                    <span>{{ $tp('编辑') }}</span>
                  </div>
                  <div class="new_table_svg_group" @click="handleDeleteRow(scope.row)">
                    <oort-svg-icon color="red" width="14" height="14" name="delete_icon" class="new_table_svg_group_svg" />
                    <span>{{ $tp('删除') }}</span>
                  </div>
                </div>
              </template>
            </el-table-column>
          </TableSelf>

          <div class="paginationBox flexRowAC">
            <el-pagination
              background
              :current-page="currentPage"
              :page-size="pageSize"
              :page-sizes="[10, 20, 50, 100]"
              :total="filteredData.length"
              layout="total, prev, pager, next, sizes"
              class="justifyAlign"
              @size-change="handleSizeChange"
              @current-change="handleCurrentChange"
            />
          </div>
        </div>
      </div>
    </div>
    <el-dialog
      v-model="dialogVisible"
      :title="dialogTitle"
      width="35%"
    >
      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        label-width="120px"
      >
        <el-form-item :label="$tp('任务名称')" prop="taskName">
          <el-input v-model="form.taskName" :placeholder="$tp('请输入任务名称')" />
        </el-form-item>
        <el-form-item :label="$tp('数据集')" prop="datasetName">
          <el-input v-model="form.datasetName" :placeholder="$tp('请输入数据集名称')" />
        </el-form-item>
        <el-form-item :label="$tp('基础模型')" prop="baseModel">
          <el-input v-model="form.baseModel" :placeholder="$tp('请输入基础模型')" />
        </el-form-item>
        <el-form-item :label="$tp('训练参数')" prop="trainParams">
          <el-input
            v-model="form.trainParams"
            type="textarea"
            :rows="4"
            :placeholder="$tp('请输入训练参数（JSON格式）')"
          />
        </el-form-item>
      </el-form>
      <template #footer>
        <div class="dialog-footer">
          <el-button @click="dialogVisible = false" class="common_btn">{{ $tp('取消') }}</el-button>
          <el-button type="primary" @click="handleSubmit" class="common_btn">{{ $tp('确定') }}</el-button>
        </div>
      </template>
    </el-dialog>

    <!--  -->
    <el-dialog
      v-model="detailVisible"
      :title="$tp('训练任务详情')"
      width="45%"
    >
      <el-descriptions :column="2" border>
        <el-descriptions-item :label="$tp('任务名称')">{{ detailData.taskName }}</el-descriptions-item>
        <el-descriptions-item :label="$tp('数据集')">{{ detailData.datasetName }}</el-descriptions-item>
        <el-descriptions-item :label="$tp('基础模型')">{{ detailData.baseModel }}</el-descriptions-item>
        <el-descriptions-item :label="$tp('状态')">
          <el-tag :type="getStatusType(detailData.trainStatus)">
            {{ detailData.trainStatusDesc }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item :label="$tp('进度')">
          <el-progress
            :percentage="detailData.progress || 0"
            :status="getProgressStatus(detailData.trainStatus)"
          />
        </el-descriptions-item>
        <el-descriptions-item :label="$tp('创建时间')">{{ detailData.createTime }}</el-descriptions-item>
        <el-descriptions-item :label="$tp('开始时间')">{{ detailData.startTime || '-' }}</el-descriptions-item>
        <el-descriptions-item :label="$tp('结束时间')">{{ detailData.endTime || '-' }}</el-descriptions-item>
        <el-descriptions-item :label="$tp('训练时长')" :span="2">
          {{ detailData.durationMinutes ? detailData.durationMinutes + $tp('分钟') : '-' }}
        </el-descriptions-item>
        <el-descriptions-item :label="$tp('训练参数')" :span="2">
          <pre>{{ detailData.trainParams || '-' }}</pre>
        </el-descriptions-item>
      </el-descriptions>
    </el-dialog>
  </div>
</template>

<script setup>
import { translatePhrase as uiText } from '@/i18n'

import { ref, reactive, computed, onMounted } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import {Search, Refresh, Plus } from '@element-plus/icons-vue'
import { clacPXToVW } from '@/utils/index'
import {
  listTrainingTasks,
  getTrainingTask,
  addTrainingTask,
  updateTrainingTask,
  delTrainingTask,
  startTraining,
  stopTraining,
  getTrainingProgress
} from '@/api/algorithmTraining'

// data
const queryForm = reactive({
  taskName: '',
  status: ''
})

const tableData = ref([])
const selectedRows = ref([])
const currentPage = ref(1)
const pageSize = ref(10)

// related
const dialogVisible = ref(false)
const detailVisible = ref(false)
const dialogTitle = ref('')
const formRef = ref()
const form = reactive({
  id: null,
  taskName: '',
  datasetName: '',
  baseModel: '',
  trainParams: ''
})
const detailData = ref({})

// form
const rules = {
  taskName: [
    { required: true, message: '请输入任务名称', trigger: 'blur' }
  ],
  datasetName: [
    { required: true, message: '请输入数据集名称', trigger: 'blur' }
  ],
  baseModel: [
    { required: true, message: '请输入基础模型', trigger: 'blur' }
  ]
}

// property
const filteredData = computed(() => {
  let filtered = tableData.value

  if (queryForm.taskName) {
    filtered = filtered.filter(item =>
      item.taskName.toLowerCase().includes(queryForm.taskName.toLowerCase())
    )
  }

  if (queryForm.status) {
    filtered = filtered.filter(item => item.trainStatus === queryForm.status)
  }

  return filtered
})

const currentPageData = computed(() => {
  const start = (currentPage.value - 1) * pageSize.value
  const end = start + pageSize.value
  return filteredData.value.slice(start, end)
})

// method
const loadData = async () => {
  try {
    const response = await listTrainingTasks()
    if (response.code === 200) {
      tableData.value = response.data || []
    }
  } catch (error) {
    console.error('加载数据失败:', error)
    ElMessage.error(uiText('加载数据失败'))
  }
}

const handleSearch = () => {
  currentPage.value = 1
  ElMessage.success(uiText('搜索完成'))
}

const handleReset = () => {
  Object.keys(queryForm).forEach(key => {
    queryForm[key] = ''
  })
  currentPage.value = 1
  ElMessage.info(uiText('搜索条件已重置'))
}

const handleSelectionChange = (selection) => {
  selectedRows.value = selection
}

const handleSizeChange = (val) => {
  pageSize.value = val
  currentPage.value = 1
}

const handleCurrentChange = (val) => {
  currentPage.value = val
}

// operation
const handleAdd = () => {
  dialogTitle.value = '新增训练任务'
  Object.keys(form).forEach(key => {
    form[key] = key === 'id' ? null : ''
  })
  dialogVisible.value = true
}

const handleEdit = () => {
  if (selectedRows.value.length !== 1) {
    ElMessage.warning(uiText('请选择一条记录进行编辑'))
    return
  }
  handleEditRow(selectedRows.value[0])
}

const toolbarButtonList = computed(() => [
  { name: '编辑', svg: 'table_edit', clickFn: handleEdit },
  { name: '删除', svg: 'table_del', clickFn: handleDelete },
])

const handleDelete = async () => {
  if (selectedRows.value.length === 0) {
    ElMessage.warning(uiText('请选择要删除的记录'))
    return
  }

  try {
    await ElMessageBox.confirm(
      uiText('确定要删除选中的 {value0} 条记录吗？', { value0: selectedRows.value.length }),
      uiText('确认删除'),
      { type: 'warning' }
    )

    const ids = selectedRows.value.map(row => row.id)
    const response = await delTrainingTask(ids)

    if (response.code === 200) {
      ElMessage.success(uiText('删除成功'))
      loadData()
      selectedRows.value = []
    }
  } catch (error) {
    if (error !== 'cancel') {
      console.error('删除失败:', error)
      ElMessage.error(uiText('删除失败'))
    }
  }
}

// table operation
const handleDetailRow = async (row) => {
  try {
    const response = await getTrainingTask(row.id)
    if (response.code === 200) {
      detailData.value = response.data
      detailVisible.value = true
    }
  } catch (error) {
    console.error('获取详情失败:', error)
    ElMessage.error(uiText('获取详情失败'))
  }
}

const handleEditRow = (row) => {
  dialogTitle.value = '编辑训练任务'
  Object.keys(form).forEach(key => {
    form[key] = row[key] || ''
  })
  dialogVisible.value = true
}

const handleDeleteRow = async (row) => {
  try {
    await ElMessageBox.confirm(
      uiText('确定要删除任务"{value0}"吗？', { value0: row.taskName }),
      uiText('确认删除'),
      { type: 'warning' }
    )

    const response = await delTrainingTask([row.id])

    if (response.code === 200) {
      ElMessage.success(uiText('删除成功'))
      loadData()
    }
  } catch (error) {
    if (error !== 'cancel') {
      console.error('删除失败:', error)
      ElMessage.error(uiText('删除失败'))
    }
  }
}

const handleSubmit = async () => {
  try {
    await formRef.value.validate()

    const submitData = { ...form }
    let response

    if (form.id) {
      response = await updateTrainingTask(submitData)
    } else {
      response = await addTrainingTask(submitData)
    }

    if (response.code === 200) {
      ElMessage.success(form.id ? uiText('更新成功') : uiText('创建成功'))
      dialogVisible.value = false
      loadData()
    }
  } catch (error) {
    console.error('提交失败:', error)
    ElMessage.error(uiText('提交失败'))
  }
}

// related method
const getStatusType = (status) => {
  switch (status) {
    case 'pending': return 'info'
    case 'training': return 'warning'
    case 'completed': return 'success'
    case 'failed': return 'danger'
    default: return 'info'
  }
}

const getProgressStatus = (status) => {
  switch (status) {
    case 'completed': return 'success'
    case 'failed': return 'exception'
    default: return ''
  }
}

//
onMounted(() => {
  loadData()
})
</script>

<style scoped lang="scss">

.tenant_Page {
  height: 100%;
  width: 100%;
  border-radius: var(--common-border-radius) var(--common-border-radius) 0 0;
  background: #f0f2f5;
  .tenant_content { width: 100%; height: 100%; border-radius: 8px; }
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
.operateAppBox { justify-content: flex-end; gap: 2px; flex-wrap: wrap; }

.page-container {
  height: 100%;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.query-bar {
  background: #F0F2F5;
  border-radius: 8px 8px 0 0;
  padding: 20px;
}

.query-content {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
}

.search-item {
  display: flex;
  align-items: center;
  flex-shrink: 0;
}

.search-item:first-child {
  min-width: 240px;
}

.search-item:nth-child(2) {
  min-width: 200px;
}

.search-buttons {
  display: flex;
  gap: 12px;
  flex-shrink: 0;
}

.main-content {
  flex: 1;
  background: white;
  border-radius: 0 0 8px 8px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 16px;
  overflow: hidden;
}

.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.toolbar-left {
  display: flex;
  align-items: center;
}

.table-content {
  flex: 1;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.table-pagination {
  display: flex;
  justify-content: flex-end;
  padding-top: 16px;
  border-top: 1px solid #f0f0f0;
}

.table-action-buttons {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
}

.table-action-buttons :deep(.el-button--primary.is-text:not(.is-disabled)) {
  color: var(--el-color-primary) !important;
  background: transparent !important;
  border: none !important;
  padding: 2px 8px !important;
}

.table-action-buttons :deep(.el-button--primary.is-text:not(.is-disabled):hover) {
  color: var(--el-color-primary-dark-2) !important;
  background: var(--el-color-primary-hb) !important;
  border: none !important;
}

.table-action-buttons :deep(.el-button--danger.is-text:not(.is-disabled)) {
  color: var(--el-color-danger) !important;
  background: transparent !important;
  border: none !important;
  padding: 2px 8px !important;
}

.table-action-buttons :deep(.el-button--danger.is-text:not(.is-disabled):hover) {
  color: #dc2626 !important;
  background: var(--el-color-danger-light-9) !important;
  border: none !important;
}

.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
}

pre {
  background: #f5f5f5;
  padding: 8px;
  border-radius: 4px;
  margin: 0;
  white-space: pre-wrap;
  word-break: break-all;
}
</style>