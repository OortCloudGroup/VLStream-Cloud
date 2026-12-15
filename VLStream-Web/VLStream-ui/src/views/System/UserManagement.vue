<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<template>
  <div class="user-management tenant_Page draHeaPB">
    <el-alert v-if="tenantMode === 'multi'" type="info" :closable="false"
      :title="$tp('SSO 账号的创建和密码由统一身份平台管理')">
      <el-link :href="platformLoginUrl">{{ $tp('前往统一身份平台') }}</el-link>
    </el-alert>
    <div class="tenant_content">
      <div class="tableTenBox flexRowAC">
        <div class="tableTenItU">
          <div class="depNameBox_out flexRowAC">
            <div class="depNameBox flexRowAC">
              <div class="exportBtnBox flexRowAC">
                <button v-if="tenantMode === 'single'" type="button" class="exportBtn newBtn flexRowAC" @click="handleCreate">
                  <el-icon class="BtnImg">
                    <Plus />
                  </el-icon> {{ $tp('新建') }} </button>
                <button-group :button-list="toolbarButtonList" />
              </div>
            </div>
            <div class="searchHeight_out flexRowAC">
              <search-height-box
                keyword="keyword"
                :placeholder="$tp('搜索')"
                :data="searchData"
                @handle="searchResetFn"
              />
              <export-excel-pdf :item="exportItem" @handle="handleExport" />
            </div>
          </div>

          <TableSelf
            class="new_table"
            header-cell-class-name="header_tenant_cell"
            stripe
            v-loading="loading"
            :data="tableData"
            @selection-change="handleSelectionChange"
          >
            <el-table-column type="selection" :width="clacPXToVW(55)" />
            <el-table-column :label="$tp('序号')" :width="clacPXToVW(65)">
              <template #default="scope">
                {{ scope.$index + (pagination.current - 1) * pagination.size + 1 }}
              </template>
            </el-table-column>
            <el-table-column prop="account" :label="$tp('账号')" show-overflow-tooltip />
            <el-table-column prop="name" :label="$tp('昵称')" show-overflow-tooltip />
            <el-table-column prop="realName" :label="$tp('姓名')" show-overflow-tooltip />
            <el-table-column prop="email" :label="$tp('邮箱')" show-overflow-tooltip />
            <el-table-column prop="phone" :label="$tp('手机')" show-overflow-tooltip />
            <el-table-column prop="sexName" :label="$tp('性别')" :width="clacPXToVW(80)" align="center">
              <template #default="scope">
                <span>{{ scope.row.sex === 1 ? $tp('男') : scope.row.sex === 2 ? $tp('女') : $tp('未知') }}</span>
              </template>
            </el-table-column>
            <el-table-column prop="roleName" :label="$tp('角色')" show-overflow-tooltip />
            <el-table-column prop="deptName" :label="$tp('部门')" show-overflow-tooltip />
            <el-table-column prop="postName" :label="$tp('岗位')" show-overflow-tooltip />
            <el-table-column :label="$tp('操作')" :width="clacPXToVW(310)" fixed="right" align="right">
              <template #default="scope">
                <div class="operateAppBox flexRowAC" @click.stop>
                  <div class="new_table_svg_group" @click="handleEdit(scope.row)">
                    <oort-svg-icon width="14" height="14" name="edit_icon" class="new_table_svg_group_svg" />
                    <span>{{ $tp('编辑') }}</span>
                  </div>
                  <el-button v-if="tenantMode === 'single' && !scope.row.platformUserId && String(scope.row.id) !== '1'"
                    link type="primary" @click="handleResetPassword(scope.row)">{{ $tp('重置密码') }}</el-button>
                  <span v-if="scope.row.platformUserId">{{ $tp('SSO 账号') }}</span>
                  <div class="new_table_svg_group" @click="handleSingleRemove(scope.row)">
                    <oort-svg-icon color="red" width="14" height="14" name="delete_icon" class="new_table_svg_group_svg" />
                    <span>{{ $tp('删除') }}</span>
                  </div>
                  <el-dropdown trigger="click">
                    <div class="new_table_svg_group">
                      <oort-svg-icon width="14" height="14" name="more" class="new_table_svg_group_svg" />
                      <span>{{ $tp('更多') }}</span>
                    </div>
                    <template #dropdown>
                      <el-dropdown-menu>
                        <el-dropdown-item @click="handleUnlock(scope.row)">{{ $tp('解锁账号') }}</el-dropdown-item>
                        <el-dropdown-item @click="handleOpenGrant(scope.row)">{{ $tp('分配角色') }}</el-dropdown-item>
                      </el-dropdown-menu>
                    </template>
                  </el-dropdown>
                </div>
              </template>
            </el-table-column>
          </TableSelf>

          <div class="paginationBox flexRowAC">
            <el-pagination
              background
              :current-page="pagination.current"
              :page-size="pagination.size"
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

  <!-- Add / user -->
  <el-dialog
    v-model="dialogVisible"
    :title="dialogTitle"
    width="40%"
    destroy-on-close
    @closed="clearCreationPassword"
  >
    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      label-width="100px"
      style="padding: 10px 20px"
    >
      <el-row :gutter="20">
        <el-col v-if="!form.id" :span="12">
          <el-form-item :label="$tp('密码')" prop="password">
            <el-input v-model="form.password" type="password" show-password autocomplete="new-password" maxlength="20" />
          </el-form-item>
        </el-col>
        <el-col v-if="!form.id" :span="12">
          <el-form-item :label="$tp('确认密码')" prop="confirmPassword">
            <el-input v-model="form.confirmPassword" type="password" show-password autocomplete="new-password" maxlength="20" />
          </el-form-item>
        </el-col>
      </el-row>
      <el-row :gutter="20">
        <el-col :span="12">
          <el-form-item :label="$tp('用户账号')" prop="account">
            <el-input v-model="form.account" :placeholder="$tp('请输入账号')" :disabled="form.id !== undefined" />
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item :label="$tp('真实姓名')" prop="realName">
            <el-input v-model="form.realName" :placeholder="$tp('请输入姓名')" />
          </el-form-item>
        </el-col>
      </el-row>

      <el-row :gutter="20">
        <el-col :span="12">
          <el-form-item :label="$tp('用户昵称')" prop="name">
            <el-input v-model="form.name" :placeholder="$tp('请输入昵称')" />
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item :label="$tp('用户邮箱')" prop="email">
            <el-input v-model="form.email" :placeholder="$tp('请输入邮箱')" />
          </el-form-item>
        </el-col>
      </el-row>

      <el-row :gutter="20">
        <el-col :span="12">
          <el-form-item :label="$tp('手机号码')" prop="phone">
            <el-input v-model="form.phone" :placeholder="$tp('请输入手机')" />
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item :label="$tp('用户性别')" prop="sex">
            <el-select v-model="form.sex" :placeholder="$tp('请选择性别')" style="width: 100%">
              <el-option :value="1" :label="$tp('男')" />
              <el-option :value="2" :label="$tp('女')" />
            </el-select>
          </el-form-item>
        </el-col>
      </el-row>

      <el-row :gutter="20">
        <el-col :span="12">
          <el-form-item :label="$tp('出生日期')" prop="birthday">
            <el-date-picker
              v-model="form.birthday"
              type="date"
              :placeholder="$tp('选择日期')"
              value-format="YYYY-MM-DD"
              style="width: 100%"
            />
          </el-form-item>
        </el-col>
      </el-row>

      <el-row :gutter="20">
        <el-col :span="12">
          <el-form-item :label="$tp('所属部门')" prop="deptId">
            <el-tree-select
              v-model="form.deptId"
              :data="options.depts"
              node-key="id"
              :props="{ label: 'label', children: 'children' }"
              :placeholder="$tp('请选择部门')"
              check-strictly
              style="width: 100%"
              clearable
            />
          </el-form-item>
        </el-col>
        <el-col :span="12">
          <el-form-item :label="$tp('所属岗位')" prop="postId">
            <el-select v-model="form.postId" :placeholder="$tp('请选择岗位')" style="width: 100%" clearable>
              <el-option
                v-for="item in options.posts"
                :key="item.id"
                :label="item.postName"
                :value="item.id"
              />
            </el-select>
          </el-form-item>
        </el-col>
      </el-row>

      <el-row :gutter="20">
        <el-col :span="24">
          <el-form-item :label="$tp('分配角色')" prop="roleId">
            <el-tree-select
              v-model="form.roleId"
              :data="options.roles"
              node-key="id"
              :props="{ label: 'label', children: 'children' }"
              :placeholder="$tp('请选择角色')"
              check-strictly
              style="width: 100%"
              clearable
            />
          </el-form-item>
          <p v-if="!form.id">{{ $tp('未选择角色时默认分配普通用户，管理和公司发布权限需单独授权。') }}</p>
        </el-col>
      </el-row>
    </el-form>

    <template #footer>
      <el-button @click="dialogVisible = false" class="common_btn">{{ $tp('取消') }}</el-button>
      <el-button type="primary" :loading="saving" @click="handleSaveSubmit" class="common_btn">{{ $tp('确定') }}</el-button>
    </template>
  </el-dialog>

  <LocalPasswordDialog v-model="passwordVisible" :user-id="String(passwordUser.id || '')" :account="passwordUser.account" />

  <!-- role -->
  <el-dialog
    v-model="grantVisible"
    :title="$tp('分配角色')"
    width="30%"
    destroy-on-close
  >
    <div style="padding: 10px 20px" v-loading="grantLoading">
      <div style="margin-bottom: 15px">
        <span>{{ $tp('当前用户：') }}</span>
        <strong>{{ activeUser?.realName || activeUser?.account }}</strong>
      </div>
      <el-form label-width="80px">
        <el-form-item :label="$tp('选择角色')">
          <el-tree-select
            v-model="grantForm.roleIds"
            :data="options.roles"
            node-key="id"
            :props="{ label: 'label', children: 'children' }"
            :placeholder="$tp('请选择角色')"
            check-strictly
            style="width: 100%"
            multiple
            show-checkbox
          />
        </el-form-item>
      </el-form>
    </div>
    <template #footer>
      <el-button @click="grantVisible = false" class="common_btn">{{ $tp('取消') }}</el-button>
      <el-button type="primary" :loading="saving" @click="handleGrantSubmit" class="common_btn">{{ $tp('确定') }}</el-button>
    </template>
  </el-dialog>
  </div>
</template>

<script setup>
import { translatePhrase as uiText } from '@/i18n'

import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Plus } from '@element-plus/icons-vue'
import { clacPXToVW } from '@/utils/index'
import {
  getUserList,
  getUserDetail,
  submitUser,
  updateUser,
  removeUsers,
  grantUserRoles,
  unlockUsers
} from '@/api/system/user'
import { getAssignableRoles } from '@/api/system/role'
import { getDeptTree } from '@/api/system/dept'
import { getPostSelect } from '@/api/system/post'
import { getPayload, getRecords, getTotal, normalizeTree, joinIds, isSuccess } from './utils/response'
import { getTenantMode } from '@/api/system/localAuth'
import { buildPlatformLoginUrl } from '@/utils/platformSession'
import { localPasswordRules } from '@/utils/localPassword'
import LocalPasswordDialog from '@/components/LocalPasswordDialog.vue'

const SINGLE_TENANT_ID = '000000'
const tenantMode = ref('')
const platformLoginUrl = buildPlatformLoginUrl()
const passwordVisible = ref(false)
const passwordUser = ref({})

// and Load
const loading = ref(false)
const saving = ref(false)
const dialogVisible = ref(false)
const dialogTitle = ref('新增用户')
const selectedRows = ref([])
const tableData = ref([])
const exportItem = ref({ isDisabledExcel: false })
const searchData = ref([
  { label: '账号', value: 'account', type: 'text', default: '' },
  { label: '姓名', value: 'realName', type: 'text', default: '' }
])

const toolbarButtonList = computed(() => [
  { name: '编辑', svg: 'table_edit', clickFn: handleToolbarEdit },
  { name: '删除', svg: 'table_del', clickFn: handleBatchRemove },
  { name: '分配角色', svg: 'more', clickFn: handleToolbarGrant }
])

// data
const pagination = reactive({
  current: 1,
  size: 10,
  total: 0
})

// parameter
const queryParams = reactive({
  account: '',
  realName: ''
})

// formobject and formValidate
const formRef = ref()
const form = ref({
  password: '',
  confirmPassword: '',
  account: '',
  name: '',
  realName: '',
  email: '',
  phone: '',
  sex: null,
  birthday: '',
  tenantId: SINGLE_TENANT_ID,
  deptId: '',
  postId: '',
  roleId: ''
})

const rules = computed(() => ({
  ...(!form.value.id ? localPasswordRules(() => form.value.password, uiText) : {}),
  account: [{ required: true, message: '请输入用户账号', trigger: 'blur' }],
  realName: [{ required: true, message: '请输入真实姓名', trigger: 'blur' }]
}))

// item data
const options = reactive({
  roles: [],
  depts: [],
  posts: []
})

// roledialogdata
const grantVisible = ref(false)
const grantLoading = ref(false)
const activeUser = ref(null)
const grantForm = reactive({
  roleIds: []
})

async function loadOptions() {
  const results = await Promise.allSettled([
    getAssignableRoles().then(roles => { options.roles = normalizeTree(roles) }),
    getDeptTree().then(res => { options.depts = normalizeTree(getPayload(res) || []) }),
    getPostSelect().then(res => { options.posts = getPayload(res) || [] })
  ])
  results.forEach(result => {
    if (result.status === 'rejected') console.error('加载系统选项参数失败:', result.reason)
  })
}

/**
 * Query user list, record tabledata
 */
async function loadData() {
  loading.value = true
  try {
    const res = await getUserList({
      current: pagination.current,
      size: pagination.size,
      account: queryParams.account,
      realName: queryParams.realName
    })
    tableData.value = getRecords(res)
    pagination.total = getTotal(res)
  } catch (error) {
    console.error('获取用户列表失败:', error)
    ElMessage.error(uiText('获取用户数据失败'))
  } finally {
    loading.value = false
  }
}

/**
 * Process Query , current to 1 Load data
 */
function handleSearch() {
  pagination.current = 1
  loadData()
}

/**
 * item , current to 1 new Query list
 */
function handleReset() {
  queryParams.account = ''
  queryParams.realName = ''
  pagination.current = 1
  loadData()
}

const searchResetFn = (val, reset) => {
  if (reset && !(val && (val.keyword || val.account || val.realName))) {
    handleReset()
    return
  }
  queryParams.account = val?.account || val?.keyword || ''
  queryParams.realName = val?.realName || ''
  handleSearch()
}

const handleExport = () => {
  ElMessage.success(uiText('导出数据'))
}

function handleToolbarEdit() {
  if (selectedRows.value.length !== 1) {
    ElMessage.warning(uiText('请选择一条记录进行编辑'))
    return
  }
  handleEdit(selectedRows.value[0])
}

function handleToolbarGrant() {
  if (selectedRows.value.length !== 1) {
    ElMessage.warning(uiText('请选择一条记录分配角色'))
    return
  }
  handleOpenGrant(selectedRows.value[0])
}

/**
 * new Load data
 * @param {Number} size
 */
function handleSizeChange(size) {
  pagination.size = size
  pagination.current = 1
  loadData()
}

/**
 * current new Load data
 * @param {Number} current current
 */
function handleCurrentChange(current) {
  pagination.current = current
  loadData()
}

/**
 * Process table in
 * @param {Array} rows in data
 */
function handleSelectionChange(rows) {
  selectedRows.value = rows
}

/**
 * Add userdialog
 */
function handleCreate() {
  if (tenantMode.value !== 'single') return
  dialogTitle.value = '新增用户'
  form.value = {
    password: '',
    confirmPassword: '',
    account: '',
    name: '',
    realName: '',
    email: '',
    phone: '',
    sex: null,
    birthday: '',
    tenantId: SINGLE_TENANT_ID,
    deptId: '',
    postId: '',
    roleId: ''
  }
  dialogVisible.value = true
}

function clearCreationPassword() {
  form.value.password = ''
  form.value.confirmPassword = ''
}

/**
 * userdialog, from interface user info
 * @param {Object} row user data
 */
async function handleEdit(row) {
  if (!row?.id) return
  try {
    const res = await getUserDetail({ id: row.id })
    const payload = getPayload(res)
    if (payload) {
      form.value = { ...payload }
    } else {
      // data
      form.value = { ...row }
    }
    dialogTitle.value = '编辑用户'
    dialogVisible.value = true
  } catch (error) {
    console.warn('获取用户详情失败，已降级回显行数据', error)
    form.value = { ...row }
    dialogTitle.value = '编辑用户'
    dialogVisible.value = true
  }
}

/**
 * Add user form, Validate after after submit interface
 */
async function handleSaveSubmit() {
  if (!formRef.value) return
  await formRef.value.validate(async (valid) => {
    if (valid) {
      saving.value = true
      try {
        let res
        if (form.value.id) {
          res = await updateUser(form.value)
        } else {
          res = await submitUser(form.value)
        }
        if (isSuccess(res)) {
          ElMessage.success(uiText('保存成功'))
          dialogVisible.value = false
          form.value.password = ''
          form.value.confirmPassword = ''
          loadData()
        } else {
          ElMessage.error(res?.msg || uiText('保存失败'))
        }
      } catch (error) {
        ElMessage.error(uiText('网络或服务器异常，提交失败'))
      } finally {
        saving.value = false
      }
    }
  })
}

/**
 * Execute Delete operation, prompt / tip
 * @param {String} ids user ID
 * @param {String} msg prompt / tip
 */
function executeRemove(ids, msg) {
  ElMessageBox.confirm(msg, uiText('提示'), {
    confirmButtonText: uiText('确定'),
    cancelButtonText: uiText('取消'),
    type: 'warning'
  }).then(async () => {
    try {
      const res = await removeUsers(ids)
      if (isSuccess(res)) {
        ElMessage.success(uiText('删除成功'))
        loadData()
      } else {
        ElMessage.error(res?.msg || uiText('删除失败'))
      }
    } catch (error) {
      console.error('删除用户失败:', error)
      ElMessage.error(uiText('删除用户操作失败'))
    }
  }).catch(() => {})
}

/**
 * item Delete operation
 * @param {Object} row Delete user
 */
function handleSingleRemove(row) {
  executeRemove(String(row.id), `确定删除用户 [${row.realName || row.account}] 吗？`)
}

/**
 * Batch delete already all user
 */
function handleBatchRemove() {
  if (selectedRows.value.length === 0) {
    ElMessage.warning(uiText('请选择要删除的记录'))
    return
  }
  const ids = joinIds(selectedRows.value)
  executeRemove(ids, `确定删除选中的 ${selectedRows.value.length} 个用户吗？`)
}

/**
 * role dialog, current already role ID
 * @param {Object} row userdata
 */
function handleOpenGrant(row) {
  activeUser.value = row
  grantForm.roleIds = row.roleId ? row.roleId.split(',') : []
  grantVisible.value = true
}

/**
 * role Update , after /system/user/authRole interface
 */
async function handleGrantSubmit() {
  if (!activeUser.value?.id) return
  saving.value = true
  try {
    const userIds = String(activeUser.value.id)
    const roleIds = grantForm.roleIds.join(',')
    const res = await grantUserRoles(userIds, roleIds)
    if (isSuccess(res)) {
      ElMessage.success(uiText('分配角色成功'))
      grantVisible.value = false
      loadData()
    } else {
      ElMessage.error(res?.msg || uiText('分配角色失败'))
    }
  } catch (error) {
    console.error('分配角色失败:', error)
    ElMessage.error(uiText('分配角色失败'))
  } finally {
    saving.value = false
  }
}

/**
 * prompt / tip user
 * @param {Object} row userdata
 */
function handleResetPassword(row) {
  if (tenantMode.value !== 'single' || row.platformUserId || String(row.id) === '1') return
  passwordUser.value = row
  passwordVisible.value = true
}

/**
 * prompt / tip
 * @param {Object} row userdata
 */
function handleUnlock(row) {
  ElMessageBox.confirm(uiText('确定解锁用户 [{value0}] 吗？', { value0: row.realName || row.account }), uiText('提示'), {
    confirmButtonText: uiText('确定'),
    cancelButtonText: uiText('取消'),
    type: 'warning'
  }).then(async () => {
    try {
      const res = await unlockUsers(String(row.id))
      if (isSuccess(res)) {
        ElMessage.success(uiText('解锁成功'))
      } else {
        ElMessage.error(res?.msg || uiText('解锁失败'))
      }
    } catch (error) {
      console.error('解锁账号操作异常:', error)
      ElMessage.error(uiText('解锁账号操作异常'))
    }
  }).catch(() => {})
}

// Load dict/configuration item user data
onMounted(async () => {
  try {
    const response = await getTenantMode()
    const payload = getPayload(response)
    tenantMode.value = payload?.tenantType || ''
  } catch {
    ElMessage.error(uiText('获取认证模式失败'))
  }
  loadOptions()
  loadData()
})
</script>

<style scoped lang="scss">
.tenant_Page {
  height: 100%;
  width: 100%;
  border-radius: var(--common-border-radius) var(--common-border-radius) 0 0;
  background: #f0f2f5;
  display: flex;
  flex-direction: column;

  .tenant_content {
    width: 100%;
    flex: 1;
    min-height: 0;
    display: flex;
    flex-direction: column;
    border-radius: 8px;
  }

  .tableTenBox {
    padding: 20px;
    width: 100%;
    height: 100%;
    flex: 1;
    background: #fff;
    align-items: flex-start;
    min-height: 0;
    border-radius: var(--common-border-radius) var(--common-border-radius) 0 0;
  }
}

.tableTenItU {
  flex: 1;
  height: 100%;
  overflow: auto;
  min-width: 0;

  :deep(.header_tenant_cell) {
    background: #F8F8F9;
  }
}

.paginationBox {
  justify-content: center;
  height: 100px;
}

.operateAppBox {
  justify-content: flex-end;
  gap: 2px;
}

.user-management {
  height: 100%;
  display: flex;
  flex-direction: column;
  background: #f0f2f5;
  overflow: hidden;
}

:deep(.el-dialog) {
  border-radius: 8px;
}
</style>
