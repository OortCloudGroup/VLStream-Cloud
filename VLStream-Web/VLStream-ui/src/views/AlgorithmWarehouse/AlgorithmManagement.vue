<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<template>
  <div class="algorithm-management tenant_Page draHeaPB">
    <AlgorithmCatalogView
      ref="catalogRef"
      @add="openCatalogAlgorithmAdd"
      @test="openAudioAlgorithmTest"
      @edit="editAlgorithm"
      @deploy="deployAlgorithm"
      @publish="publishToModelHub"
    />
    <AudioAlgorithmTestDialog v-if="audioTest" :algorithm="audioTest" @close="audioTest = null" />
    <!-- Tab + ModelHub -->
    <div v-if="false" class="top-tabs-header" v-loading="repositoriesLoading">
      <el-tabs
        v-model="activeTopMenu"
        class="tenanat-tabs"
        @tab-change="setActiveTopMenu"
      >
        <el-tab-pane
          v-for="menu in topMenus"
          :key="menu.key"
          :label="menu.label"
          :name="menu.key"
        />
      </el-tabs>
      <a
        class="modelhub-button"
        href="https://vls.oortcloudsmart.com/zh/ModelHub/ModelHub"
        target="_blank"
        rel="noopener noreferrer"
      >
        Model_Hub
      </a>
    </div>

    <div v-if="false" class="tenant_content">
      <!-- : tab (tenanat-tabs_act) -->
      <div
        v-if="showAddButton && typeOptions.length > 0"
        class="category-tabs-wrap"
      >
        <el-tabs
          v-model="activeCategory"
          class="tenanat-tabs_act"
          @tab-change="setActiveCategory"
        >
          <el-tab-pane
            v-for="category in typeOptions"
            :key="category.value"
            :label="category.label"
            :name="category.value"
          />
        </el-tabs>
      </div>

      <!-- category-tabs : button -->
      <div v-if="showAddButton" class="add-toolbar">
        <div class="exportBtnBox flexRowAC">
          <button type="button" class="exportBtn newBtn flexRowAC" @click="addAlgorithm">
            <el-icon class="BtnImg">
              <Plus />
            </el-icon> {{ $tp('添加') }} </button>
        </div>
      </div>

      <!-- algorithm -->
      <div v-if="activeTopMenu !== 'management'" class="algorithm-grid" v-loading="algorithmsLoading">
        <div
          v-for="algorithm in currentPageAlgorithms"
          :key="algorithm.id"
          class="algorithm-card"
        >
          <div class="card-image">
            <img
              :src="getAlgorithmCardBackground(algorithm, currentRepositoryId)"
              :alt="algorithm.name"
              @click="editAlgorithm(algorithm)"
            />
            <div class="card-menu">
              <el-dropdown trigger="click" placement="bottom-end">
                <div class="menu-trigger">
                  <el-icon><MoreFilled /></el-icon>
                </div>
                <template #dropdown>
                  <el-dropdown-menu>
                    <el-dropdown-item @click="editAlgorithm(algorithm)">
                      <el-icon><Edit /></el-icon> {{ $tp('编辑') }} </el-dropdown-item>
                    <el-dropdown-item @click="deployAlgorithm(algorithm)">
                      <el-icon><Download /></el-icon> {{ $tp('下发到摄像机') }} </el-dropdown-item>
                    <el-dropdown-item @click="publishToModelHub(algorithm)">
                      <el-icon><Upload /></el-icon> {{ $tp('发布到 Model Hub') }} </el-dropdown-item>
                    <el-dropdown-item divided @click="handleDeleteAlgorithm(algorithm)">
                      <el-icon><Delete /></el-icon> {{ $tp('删除') }} </el-dropdown-item>
                  </el-dropdown-menu>
                </template>
              </el-dropdown>
            </div>
          </div>
          <div class="card-content">
            <div class="card-title">{{ algorithm.name }}</div>
            <div class="card-subtitle">{{ algorithm.categoryName }}</div>
            <div class="card-description">{{ algorithm.description }}</div>
          </div>
        </div>
      </div>

      <!-- algorithm table -->
      <div v-if="activeTopMenu === 'management'" class="algorithm-management-container">
        <div class="depNameBox_out flexRowAC">
          <div class="depNameBox flexRowAC">
            <div class="exportBtnBox flexRowAC">
              <button type="button" class="exportBtn newBtn flexRowAC" @click="addAlgorithmLibrary">
                <el-icon class="BtnImg">
                  <Plus />
                </el-icon> {{ $tp('新增') }} </button>
              <button-group :button-list="managementToolbarButtonList" />
            </div>
          </div>
        </div>

        <TableSelf
            class="new_table"
            header-cell-class-name="header_tenant_cell"
            stripe
            v-loading="repositoriesLoading"
            :data="currentPageRepositories"
            @selection-change="handleLibrarySelectionChange"
        >
          <el-table-column type="selection" :width="clacPXToVW(55)" />
          <el-table-column :label="$tp('序号')" :width="clacPXToVW(80)" align="center">
            <template #default="scope">
              {{ scope.$index + (repositoryCurrentPage - 1) * repositoryPageSize + 1 }}
            </template>
          </el-table-column>
          <el-table-column prop="name" :label="$tp('名称')" show-overflow-tooltip />
          <el-table-column prop="remark" :label="$tp('备注')" show-overflow-tooltip />
          <el-table-column prop="algorithmCount" :label="$tp('拥有算法')" :width="clacPXToVW(120)" align="center" />
          <el-table-column prop="repositoryType" :label="$tp('类型')" :width="clacPXToVW(120)" align="center">
            <template #default="scope">
              <el-tag :type="getRepositoryTypeTagType(scope.row.repositoryType)">
                {{ getRepositoryTypeText(scope.row.repositoryType) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="status" :label="$tp('状态')" :width="clacPXToVW(100)" align="center">
            <template #default="scope">
              <el-tag
                  :type="scope.row.status === 1 ? 'success' : 'danger'"
                  size="small"
              >
                {{ scope.row.status === 1 ? $tp('启用') : $tp('禁用') }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column prop="createTime" :label="$tp('创建时间')" :width="clacPXToVW(180)" />
          <el-table-column :label="$tp('操作')" :width="clacPXToVW(220)" fixed="right" align="right">
            <template #default="scope">
              <div class="operateAppBox flexRowAC" @click.stop>
                <div class="new_table_svg_group" @click="editLibraryItem(scope.row)">
                  <oort-svg-icon width="14" height="14" name="edit_icon" class="new_table_svg_group_svg" />
                  <span>{{ $tp('编辑') }}</span>
                </div>
                <div class="new_table_svg_group" @click="toggleRepositoryStatus(scope.row)">
                  <oort-svg-icon width="14" height="14" name="enable" class="new_table_svg_group_svg" />
                  <span>{{ scope.row.status === 1 ? $tp('禁用') : $tp('启用') }}</span>
                </div>
                <div
                    class="new_table_svg_group"
                    :class="{ 'is-disabled': scope.row.repositoryType === 'basic' }"
                    @click="scope.row.repositoryType !== 'basic' && deleteLibraryItem(scope.row)"
                >
                  <oort-svg-icon
                      color="red"
                      width="14"
                      height="14"
                      name="delete_icon"
                      class="new_table_svg_group_svg"
                  />
                  <span>{{ $tp('删除') }}</span>
                </div>
              </div>
            </template>
          </el-table-column>
        </TableSelf>

        <div class="paginationBox flexRowAC">
          <el-pagination
              background
              :current-page="repositoryCurrentPage"
              :page-size="repositoryPageSize"
              :page-sizes="[10, 20, 50, 100]"
              :total="repositoryTotal"
              layout="total, prev, pager, next, sizes"
              class="justifyAlign"
              @size-change="handleRepositorySizeChange"
              @current-change="handleRepositoryCurrentChange"
          />
        </div>
      </div>
    </div>

    <!-- Add / algorithm -->
    <el-dialog
        v-model="showAddDialog"
        :title="editingRepository ? $tp('编辑算法库') : $tp('新增算法库')"
        width="30%"
        :close-on-click-modal="!submitting"
    >
      <el-form :model="addForm" :rules="addFormRules" ref="addFormRef" label-width="80px" class="add-form">
        <el-form-item :label="$tp('名称')" prop="name" required>
          <el-input
              v-model="addForm.name"
              :placeholder="$tp('请输入算法库名称')"
              clearable
          />
        </el-form-item>
        <el-form-item :label="$tp('类型')" prop="repositoryType" required>
          <el-select
              v-model="addForm.repositoryType"
              :placeholder="$tp('请选择仓库类型')"
              style="width: 100%"
              :disabled="editingRepository && editingRepository.repositoryType === 'basic'"
          >
            <el-option :label="$tp('基础算法库')" value="basic" />
            <el-option :label="$tp('扩展算法库')" value="extended" />
            <el-option :label="$tp('测试算法库')" value="test" />
          </el-select>
        </el-form-item>
        <el-form-item :label="$tp('状态')" prop="status">
          <el-select
              v-model="addForm.status"
              :placeholder="$tp('请选择状态')"
              style="width: 100%"
          >
            <el-option :label="$tp('启用')" :value="1" />
            <el-option :label="$tp('禁用')" :value="0" />
          </el-select>
        </el-form-item>
        <el-form-item :label="$tp('备注')" prop="remark">
          <el-input
              v-model="addForm.remark"
              type="textarea"
              :placeholder="$tp('请输入备注')"
              :rows="4"
              resize="none"
          />
        </el-form-item>
      </el-form>

      <template #footer>
        <div class="dialog-footer">
          <el-button @click="handleAddCancel" class="common_btn">{{ $tp('取消') }}</el-button>
          <el-button type="primary" @click="handleAddConfirm" :loading="submitting" class="common_btn">
            {{ editingRepository ? $tp('更新') : $tp('创建') }}
          </el-button>
        </div>
      </template>
    </el-dialog>

    <!-- algorithm -->
    <el-dialog
        v-model="showAlgorithmEditDialog"
        :title="editingAlgorithm ? $tp('编辑算法') : $tp('添加算法')"
        width="min(620px, 94vw)"
        top="5vh"
        :close-on-press-escape="!submitting"
        :show-close="!submitting"
        :close-on-click-modal="!submitting"
        @close="handleAlgorithmImageClose" destroy-on-close
    >
      <el-form :model="algorithmEditForm" :rules="algorithmEditFormRules" ref="algorithmEditFormRef" label-width="auto" class="add-form algorithm-form" :disabled="submitting || !!draftGeneration">
        <el-form-item :label="$tp('所属算法库')" prop="repositoryId" label-width="100px" required>
          <el-tree-select v-model="algorithmEditForm.repositoryId" :data="repositoryChoices"
            node-key="id" :props="{ label: 'name', children: 'children', disabled: 'disabled' }"
            check-strictly filterable default-expand-all :loading="repositoryChoicesLoading"
            :disabled="repositoryChoicesLoading || submitting" :placeholder="$tp('请选择所属算法库')" style="width:100%" />
        </el-form-item>
        <el-form-item :label="$tp('算法名称')" prop="name" required>
          <el-input
              v-model="algorithmEditForm.name"
              @change="refreshRecommendedPrompt"
              :placeholder="$tp('请输入算法名称')"
              clearable
          />
        </el-form-item>
        <el-form-item :label="editingAlgorithm ? $tp('算法分类') : $tp('算法类型')" prop="category" required>
          <el-select
              v-model="algorithmEditForm.category"
              @change="refreshRecommendedPrompt"
              :placeholder="$tp('请选择算法类型')"
              style="width: 100%">
            <el-option-group v-for="group in editGroups" :key="group.key" :label="$tp(group.label)">
              <el-option v-for="item in group.items" :key="item.value" :label="$tp(item.label)" :value="item.value" />
            </el-option-group>
          </el-select>
        </el-form-item>
        <el-form-item :label="$tp('是否为系统预置算法')" label-width="140px">
          <el-radio-group v-model="algorithmEditForm.isSystem">
            <el-radio value="YES">{{ $tp('是') }}</el-radio>
            <el-radio value="NO">{{ $tp('否') }}</el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item v-if="algorithmEditForm.isSystem === 'NO'" :label="$tp('pt算法模型')" prop="ptModelFilePath" label-width="100px">
          <el-input
              v-model="algorithmEditForm.ptModelFilePath"
              :placeholder="$tp('请输入算法模型')"
              clearable/>
        </el-form-item>
        <el-form-item v-if="algorithmEditForm.isSystem === 'NO'" :label="$tp('onnx算法模型')" prop="onnxModelFilePath" label-width="110px">
          <el-input
              v-model="algorithmEditForm.onnxModelFilePath"
              :placeholder="$tp('请输入onnx算法模型')"
              clearable/>
        </el-form-item>
        <el-form-item :label="$tp('算法图片')">
          <div class="algorithm-image-editor">
            <el-upload
                class="algorithm-image-uploader"
                :http-request="uploadAlgorithmImage"
                accept="image/jpeg,image/png,image/webp"
                :show-file-list="false"
                :multiple="false"
                :disabled="imageUploading || submitting || !!draftGeneration"
                :before-upload="beforeAlgorithmImageUpload"
            >
              <div class="algorithm-image-preview">
                <img
                    :src="algorithmImagePreview || getAlgorithmCardBackground({ id: editingAlgorithm?.id }, algorithmEditForm.repositoryId || currentRepositoryId)"
                    :alt="$tp('算法图片')"
                />
                <div class="algorithm-image-overlay">
                  {{ imageUploading ? $tp('上传中...') : $tp(editingAlgorithm || pendingCover ? '点击更换图片' : '点击上传图片') }}
                </div>
              </div>
            </el-upload>
            <div v-if="!editingAlgorithm || algorithmEditForm.imageUrl" class="algorithm-image-actions">
              <el-select v-if="!editingAlgorithm && builtinOptions.length" v-model="draftVision" size="small"
                :disabled="!!draftGeneration" :aria-label="$tp('生成模型')" style="width: 148px">
                <el-option v-for="p in builtinOptions" :key="p.id" :value="!!p.visionProvider"
                  :label="p.visionProvider ? $tp('内置视觉 · 免费') : 'OortCloud LLM'" :disabled="!p.authorized" />
              </el-select>
              <el-button
                  v-if="!editingAlgorithm"
                  class="algorithm-generate-button" type="primary" :icon="MagicStick"
                  :loading="!!draftGeneration" :disabled="imageUploading || submitting"
                  :title="$tp('根据算法名称和类型生成场景插画和描述')"
                  @click="generateAlgorithmForm"
              >{{ $tp(draftGeneration ? 'OortCloud 生成中…' : '一键生成') }}</el-button>
              <el-button
                  v-if="algorithmEditForm.imageUrl || pendingCover"
                  type="danger" link size="small"
                  :disabled="imageUploading || submitting || !!draftGeneration"
                  @click="clearAlgorithmImage"
              >{{ $tp('清除图片') }}</el-button>
            </div>
            <span class="algorithm-image-tip">{{ $tp('支持 JPG、PNG、WEBP，大小不超过 5MB') }}</span>
          </div>
        </el-form-item>
        <el-form-item :label="$tp('算法描述')" prop="description">
          <el-input
              v-model="algorithmEditForm.description"
              type="textarea"
              :placeholder="$tp('请输入算法描述')"
              :rows="4"
              resize="none"
          />
        </el-form-item>
        <el-alert v-if="audioForm" type="info" :closable="false" :title="$tp('音频算法支持在线试跑与音频模型导入，暂不支持视觉事件复核与摄像机下发。')" />
        <template v-else>
        <el-divider content-position="left">{{ $tp('大模型复核（可选）') }}</el-divider>
        <el-alert v-if="!llmReviewConfigLoaded && !reviewLoading" :title="editingAlgorithm ? $tp('复核配置未加载，保存仅更新算法信息，原复核设置保持不变；重新打开编辑可重试。') : $tp('大模型复核配置加载失败，可稍后重试')" type="warning" :closable="false" show-icon />
        <el-form-item :label="$tp('开启复核')" label-width="100px">
          <el-switch v-model="llmReviewForm.enabled" :disabled="!llmReviewConfigLoaded" @change="handleLlmReviewToggle" />
          <span class="llm-review-tip">{{ $tp('关闭此规则不影响设备和分类复核') }}</span>
        </el-form-item>
        <template v-if="llmReviewForm.enabled">
          <el-form-item :label="$tp('复核模型')" label-width="100px">
            <el-select v-model="llmReviewForm.providerId" :placeholder="$tp('请选择视觉大模型')" style="width: 100%">
              <el-option v-for="provider in availableLlmProviders" :key="provider.id" :label="providerOptionLabel(provider)" :value="provider.id" :disabled="!isUsable(provider)" />
            </el-select>
            <el-alert v-if="!isUsable(selectedLlmProvider)" :title="$tp('当前模型不可用，请切换模型或在大模型管理中检查授权。')" type="warning" :closable="false" show-icon />
            <span v-else class="llm-review-tip">{{ $tp(selectedLlmProvider.visionProvider ? '免费调用，不消耗 OortCloud 额度。' : '画面将发送给所选模型，可能产生用量费用。') }}</span>
          </el-form-item>
          <el-form-item :label="$tp('提示词')" label-width="100px">
            <el-input v-model="llmReviewForm.promptTemplate" :placeholder="$tp('留空使用系统默认提示词')" type="textarea" :rows="4" maxlength="8000" show-word-limit />
            <div class="prompt-tools">
              <span>{{ $tp('可修改判断依据，证据不足时转人工复核。') }}</span>
              <el-button link type="primary" :loading="suggesting" @click="restorePrompt(true)">{{ $tp('恢复推荐提示词') }}</el-button>
            </div>
          </el-form-item>
          <el-form-item :label="$tp('确认阈值')" label-width="100px">
            <el-input-number v-model="llmReviewForm.decisionThreshold" :min="0" :max="1" :step="0.05" :precision="2" />
            <span class="llm-review-tip">{{ $tp('模型结论为 confirmed 且置信度达到阈值才进入正式事件流程') }}</span>
          </el-form-item>
          <el-form-item :label="$tp('失败重试')" label-width="100px">
            <el-input-number v-model="llmReviewForm.maxRetries" :min="0" :max="5" />
          </el-form-item>
          <el-form-item :label="$tp('图片范围')" label-width="100px">
            <el-radio-group v-model="llmReviewForm.imageMode">
              <el-radio value="FULL_AND_CROP">{{ $tp('完整图 + 目标框') }}</el-radio>
              <el-radio value="FULL">{{ $tp('仅完整图') }}</el-radio>
              <el-radio value="CROP">{{ $tp('仅目标框') }}</el-radio>
            </el-radio-group>
          </el-form-item>
          <el-alert :title="$tp('调用超时或重试耗尽后进入人工复核，不会直接生成主动安全事件。')" type="info" :closable="false" />
        </template>
        </template>
      </el-form>

      <template #footer>
        <div class="dialog-footer">
          <el-button :disabled="submitting" @click="handleAlgorithmEditCancel" class="common_btn">{{ $tp('取消') }}</el-button>
          <el-button type="primary" @click="editingAlgorithm ? handleAlgorithmEditConfirm() : handleAlgorithmAddConfirm()" :disabled="imageUploading || !!draftGeneration" :loading="submitting" class="common_btn"> {{ editingAlgorithm ? $tp('更新') : $tp('添加') }} </el-button>
        </div>
      </template>
    </el-dialog>

    <!--  -->
    <el-drawer
        v-model="showDeviceDrawer"
        :title="$tp('下发到摄像机')"
        direction="rtl"
        size="55%"
        destroy-on-close
        :before-close="handleDrawerClose"
        class="device-deploy-drawer"
    >
      <DeviceClassificationLayout
          class="device-drawer-content"
          protocol-type="VLSTREAM"
          :show-assignment="false"
          readonly
          @filter-change="handleDeviceFilterChange"
      >
        <div class="device-table-panel">
          <div class="depNameBox_out flexRowAC">
            <div class="depNameBox flexRowAC">
              <div class="exportBtnBox flexRowAC">
                <el-select v-model="dispatchModelType" style="width: 170px" :placeholder="$tp('选择模型格式')">
                  <el-option
                      v-for="item in modelTypeOptions"
                      :key="item.value"
                      :label="item.label"
                      :value="item.value"
                  />
                </el-select>
                <button type="button" class="exportBtn newBtn flexRowAC" @click="handleDeployToDevice">
                  <el-icon class="BtnImg">
                    <Plus />
                  </el-icon> {{ $tp('下发') }} </button>
              </div>
            </div>
          </div>

          <TableSelf
              class="new_table"
              header-cell-class-name="header_tenant_cell"
              stripe
              v-loading="deviceLoading"
              :data="deviceTableData"
              height="450"
              @selection-change="handleDeviceSelectionChange"
          >
            <el-table-column type="selection" :width="clacPXToVW(55)" />
            <el-table-column :label="$tp('序号')" :width="clacPXToVW(65)" align="center">
              <template #default="scope">
                {{ scope.row.index || (scope.$index + (currentPage - 1) * pageSize + 1) }}
              </template>
            </el-table-column>
            <el-table-column prop="deviceName" :label="$tp('设备名称')" show-overflow-tooltip />
            <el-table-column prop="deviceId" :label="$tp('设备ID')" show-overflow-tooltip />
            <el-table-column prop="deviceModel" :label="$tp('设备型号')" show-overflow-tooltip />
            <el-table-column prop="deviceSerial" :label="$tp('序列号')" show-overflow-tooltip />
            <el-table-column :label="$tp('状态')" :width="clacPXToVW(90)">
              <template #default="scope">
                <el-tag :type="scope.row.online ? 'success' : 'info'">
                  {{ scope.row.online ? $tp('在线') : $tp('离线') }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column prop="ipAddr" label="IP" show-overflow-tooltip />
            <el-table-column prop="firmwareVersion" :label="$tp('RootFS版本')" show-overflow-tooltip />
            <el-table-column prop="lastHeartbeatTime" :label="$tp('最后心跳')" show-overflow-tooltip />
          </TableSelf>

          <div class="paginationBox flexRowAC">
            <el-pagination
                background
                :current-page="currentPage"
                :page-size="pageSize"
                :page-sizes="[10, 20, 50, 100]"
                :total="totalDevices"
                layout="total, sizes, prev, pager, next, jumper"
                class="justifyAlign"
                @size-change="handleSizeChange"
                @current-change="handleCurrentChange"
            />
          </div>
        </div>
      </DeviceClassificationLayout>
    </el-drawer>
  </div>
</template>

<script setup>
import { currentLocale, translatePhrase as uiText } from '@/i18n'

import AudioAlgorithmTestDialog from './components/AudioAlgorithmTestDialog.vue'
import { MODALITY_GROUPS, VISION_CATEGORIES, getDefaultFormats, isAudioCategory } from '@/utils/algorithmTaxonomy.mjs'
import {watch, computed, onBeforeUnmount, ref, shallowRef} from 'vue'
import { useRouter } from 'vue-router'
import {ElMessage, ElMessageBox} from 'element-plus'
import {Delete, Download, Edit, MagicStick, MoreFilled, Plus, Upload} from '@element-plus/icons-vue'
import { clacPXToVW } from '@/utils/index'
import DeviceClassificationLayout from '@/components/DeviceClassificationLayout/index.vue'
import AlgorithmCatalogView from './components/AlgorithmCatalogView.vue'
import {
  getCloudPlatformUserPath,
  getModelHubAccessToken,
  startModelHubLogin
} from '@/utils/modelHubAuth'
import {
  batchDeleteAlgorithmRepositories,
  createAlgorithm,
  createAlgorithmRepository,
  deleteAlgorithm,
  deleteAlgorithmRepository,
  generateAlgorithmDraft,
  getAlgorithmPage,
  getAlgorithmCatalogCategories,
  getAlgorithmRepositoryPage,
  updateAlgorithm,
  uploadAlgorithmCover,
  updateAlgorithmRepository,
  updateAlgorithmRepositoryStatus
} from '@/api/algorithmManagement'
import { algorithmRepositoryOptions } from '@/utils/algorithmRepositoryOptions.mjs'
import { algorithmImageUrl } from '@/utils/algorithmCover'
import {dispatchAlgorithmToDevices} from '@/api/device'
import {getMqttDevicePage} from '@/api/vlstreamMqttDevice'
import {
  getAlgorithmLlmReviewConfig,
  suggestReviewPrompt,
  getLlmProviders,
  saveAlgorithmLlmReviewConfig
} from '@/api/llmReview'

const router = useRouter()
const catalogRef = ref(null)
const repositoryChoices = ref([])
const repositoryChoicesLoading = ref(false)

// Load
const repositoriesLoading = ref(false)
const algorithmsLoading = ref(false)
const submitting = ref(false)
const imageUploading = ref(false)
const algorithmImagePreview = ref('')
let imageUploadVersion = 0

// current menu
const activeTopMenu = ref('management')

// current
const activeCategory = ref('all')

// device relateddata
const showDeviceDrawer = ref(false)
const currentPage = ref(1)
const pageSize = ref(10)
const totalDevices = ref(0)
const deviceLoading = ref(false)
const deviceFilter = ref({})

// algorithm data
const algorithmRepositories = ref([])
const repositoryCurrentPage = ref(1)
const repositoryPageSize = ref(10)
const repositoryTotal = ref(0)

// algorithmdata
const algorithms = ref([])
const algorithmTotal = ref(0)
const currentRepositoryId = ref(null)
const algorithmRequestId = ref(0)

// from current algorithm in all
const typeOptions = ref([
  { label: '全部', value: 'all' },
  { label: '目标检测算法', value: 'detect' },
  { label: '实例分割算法', value: 'segment' },
  { label: '语义分割算法', value: 'semanticSeg' },
  { label: '图像分类算法', value: 'classify' },
  { label: '关键点检测算法', value: 'pose' },
  { label: '旋转目标检测算法', value: 'obb' }
])

// devicetabledata
const deviceTableData = ref([])
const selectedDeviceRows = ref([])
const dispatchModelType = ref('om')
const modelTypeOptions = [
  { label: 'OM（昇腾/海思）', value: 'om' },
  { label: 'RKNN（瑞芯微）', value: 'rknn' },
  { label: 'INT8 RKNN', value: 'int8-rknn' },
  { label: 'ONNX（通用）', value: 'onnx' },
  { label: 'PT（PyTorch）', value: 'pt' }
]

// algorithm related
const selectedRepositories = ref([])
const showAddDialog = ref(false)
const editingRepository = ref(null)
const addForm = ref({
  name: '',
  repositoryType: 'extended',
  status: 1,
  remark: ''
})

// algorithm related
const showAlgorithmEditDialog = ref(false)
const editingAlgorithm = ref(null)
const newAlgorithmForm = (repositoryId = null) => ({
  repositoryId, name: '', category: '', description: '', imageUrl: '',
  isSystem: 'YES', ptModelFilePath: '', onnxModelFilePath: ''
})
const algorithmEditForm = ref(newAlgorithmForm())
const pendingCover = ref(null)
const draftGeneration = shallowRef(null)
const reviewLoading = ref(false)
const llmProviders = ref([])
const builtinOptions = computed(() => llmProviders.value.filter(p => p.systemProvider))
const draftVision = ref(false)
const isUsable = p => Boolean(p?.enabled && p.apiKeyConfigured && (!p.systemProvider || p.authorized) &&
  (p.visionProvider || ['VIDEO', 'FRAMES'].includes(p.mediaCapability)))
const availableLlmProviders = computed(() => llmProviders.value.filter(p => p.systemProvider || p.enabled || String(p.id) === String(llmReviewForm.value.providerId)))
const suggesting = ref(false)
const defaultLlmReviewForm = () => ({
  enabled: false,
  providerId: null,
  promptTemplate: '',
  decisionThreshold: 0.8,
  maxRetries: 2,
  failureStrategy: 'MANUAL_REVIEW',
  imageMode: 'FULL_AND_CROP'
})
const llmReviewForm = ref(defaultLlmReviewForm())
const llmReviewConfigLoaded = ref(false)
const selectedLlmProvider = computed(() => llmProviders.value.find((provider) => String(provider.id) === String(llmReviewForm.value.providerId)) || null)

let suggestionVersion = 0
let lastRecommendedPrompt = ''
function refreshRecommendedPrompt() {
  const form = llmReviewForm.value
  if (form.enabled && !audioForm.value && form.promptTemplate === lastRecommendedPrompt) void restorePrompt()
}

async function restorePrompt(confirm = false) {
  const form = llmReviewForm.value
  const { name, category } = algorithmEditForm.value
  const previous = form.promptTemplate
  const version = ++suggestionVersion
  suggesting.value = true
  try {
    if (confirm && previous?.trim()) await ElMessageBox.confirm(uiText('用当前算法的推荐提示词替换已填写的内容？'), uiText('恢复推荐提示词'))
    const response = await suggestReviewPrompt({ name, category })
    if (version !== suggestionVersion || form !== llmReviewForm.value || form.promptTemplate !== previous
        || name !== algorithmEditForm.value.name || category !== algorithmEditForm.value.category) return
    if (response.code !== 200 || !response.data) throw Error()
    lastRecommendedPrompt = response.data
    form.promptTemplate = response.data
  } catch (e) {
    if (version === suggestionVersion && !['cancel', 'close'].includes(e)) ElMessage.warning(uiText('未能加载推荐提示词，原内容已保留。'))
  } finally {
    if (version === suggestionVersion) suggesting.value = false
  }
}

const handleLlmReviewToggle = (enabled) => {
  if (!enabled) return
  if (!llmReviewForm.value.providerId || (!llmReviewForm.value.id && !isUsable(selectedLlmProvider.value))) {
    llmReviewForm.value.providerId = availableLlmProviders.value.find(isUsable)?.id ?? null
  }
  if (!llmReviewForm.value.promptTemplate?.trim() || llmReviewForm.value.promptTemplate === lastRecommendedPrompt) void restorePrompt()
}

const providerOptionLabel = provider => (provider.visionProvider ? uiText('内置视觉 · 免费') : provider.systemProvider ? 'OortCloud LLM' : provider.name)
  + ' / ' + provider.modelName + (isUsable(provider) ? '' : ' · ' + uiText('不可用'))

// form
const addFormRules = ref({
  name: [
    { required: true, message: '请输入算法库名称', trigger: 'blur' },
    { min: 2, max: 50, message: '长度在 2 到 50 个字符', trigger: 'blur' }
  ],
  repositoryType: [
    { required: true, message: '请选择仓库类型', trigger: 'change' }
  ]
})

const algorithmEditFormRules = ref({
  repositoryId: [{ required: true, message: '请选择所属算法库', trigger: 'change' }],
  name: [
    { required: true, message: '请输入算法名称', trigger: 'blur' },
    { min: 2, max: 50, message: '长度在 2 到 50 个字符', trigger: 'blur' }
  ],
  category: [
    { required: true, message: '请输入算法类型', trigger: 'blur' }
  ]
})

const addFormRef = ref(null)
const algorithmEditFormRef = ref(null)

// algorithmrelated
const selectedAlgorithm = ref(null)

// - 300x200
const cardBackgrounds = [
  // main
  'data:image/svg+xml;base64,PHN2ZyB3aWR0aD0iMzAwIiBoZWlnaHQ9IjIwMCIgeG1sbnM9Imh0dHA6Ly93d3cudzMub3JnLzIwMDAvc3ZnIj48ZGVmcz48bGluZWFyR3JhZGllbnQgaWQ9ImJsdWVHcmFkaWVudCIgeDE9IjAlIiB5MT0iMCUiIHgyPSIxMDAlIiB5Mj0iMTAwJSI+PHN0b3Agb2Zmc2V0PSIwJSIgc3R5bGU9InN0b3AtY29sb3I6IzQwOTZmZjtzdG9wLW9wYWNpdHk6MSIgLz48c3RvcCBvZmZzZXQ9IjEwMCUiIHN0eWxlPSJzdG9wLWNvbG9yOiMxODY3YzA7c3RvcC1vcGFjaXR5OjEiIC8+PC9saW5lYXJHcmFkaWVudD48L2RlZnM+PHJlY3Qgd2lkdGg9IjEwMCUiIGhlaWdodD0iMTAwJSIgZmlsbD0idXJsKCNibHVlR3JhZGllbnQpIi8+PGNpcmNsZSBjeD0iMjUwIiBjeT0iNTAiIHI9IjMwIiBmaWxsPSJyZ2JhKDI1NSwyNTUsMjU1LDAuMSkiLz48Y2lyY2xlIGN4PSI1MCIgY3k9IjE1MCIgcj0iMjAiIGZpbGw9InJnYmEoMjU1LDI1NSwyNTUsMC4xNSkiLz48cmVjdCB4PSIyMDAiIHk9IjEyMCIgd2lkdGg9IjgwIiBoZWlnaHQ9IjgwIiByeD0iMTAiIGZpbGw9InJnYmEoMjU1LDI1NSwyNTUsMC4wOCkiLz48L3N2Zz4=',

  // main
  'data:image/svg+xml;base64,PHN2ZyB3aWR0aD0iMzAwIiBoZWlnaHQ9IjIwMCIgeG1sbnM9Imh0dHA6Ly93d3cudzMub3JnLzIwMDAvc3ZnIj48ZGVmcz48bGluZWFyR3JhZGllbnQgaWQ9ImdyZWVuR3JhZGllbnQiIHgxPSIwJSIgeTE9IjAlIiB4Mj0iMTAwJSIgeTI9IjEwMCUiPjxzdG9wIG9mZnNldD0iMCUiIHN0eWxlPSJzdG9wLWNvbG9yOiM2N0M5MkE7c3RvcC1vcGFjaXR5OjEiIC8+PHN0b3Agb2Zmc2V0PSIxMDAlIiBzdHlsZT0ic3RvcC1jb2xvcjojNDE4MDE5O3N0b3Atb3BhY2l0eToxIiAvPjwvbGluZWFyR3JhZGllbnQ+PC9kZWZzPjxyZWN0IHdpZHRoPSIxMDAlIiBoZWlnaHQ9IjEwMCUiIGZpbGw9InVybCgjZ3JlZW5HcmFkaWVudCkiLz48cG9seWdvbiBwb2ludHM9IjAsMCAxMDAsMCA1MCw1MCIgZmlsbD0icmdiYSgyNTUsMjU1LDI1NSwwLjEpIi8+PGNpcmNsZSBjeD0iMjMwIiBjeT0iMTcwIiByPSIyNSIgZmlsbD0icmdiYSgyNTUsMjU1LDI1NSwwLjEyKSIvPjxwYXRoIGQ9Ik0yMDAgNTBMMjUwIDUwTDIyNSAxMDBaIiBmaWxsPSJyZ2JhKDI1NSwyNTUsMjU1LDAuMDgpIi8+PC9zdmc+',

  // main
  'data:image/svg+xml;base64,PHN2ZyB3aWR0aD0iMzAwIiBoZWlnaHQ9IjIwMCIgeG1sbnM9Imh0dHA6Ly93d3cudzMub3JnLzIwMDAvc3ZnIj48ZGVmcz48bGluZWFyR3JhZGllbnQgaWQ9Im9yYW5nZUdyYWRpZW50IiB4MT0iMCUiIHkxPSIwJSIgeDI9IjEwMCUiIHkyPSIxMDAlIj48c3RvcCBvZmZzZXQ9IjAlIiBzdHlsZT0ic3RvcC1jb2xvcjojRkY5ODAwO3N0b3Atb3BhY2l0eToxIiAvPjxzdG9wIG9mZnNldD0iMTAwJSIgc3R5bGU9InN0b3AtY29sb3I6I0VGNkMwMDtzdG9wLW9wYWNpdHk6MSIgLz48L2xpbmVhckdyYWRpZW50PjwvZGVmcz48cmVjdCB3aWR0aD0iMTAwJSIgaGVpZ2h0PSIxMDAlIiBmaWxsPSJ1cmwoI29yYW5nZUdyYWRpZW50KSIvPjxlbGxpcHNlIGN4PSI4MCIgY3k9IjYwIiByeD0iNDAiIHJ5PSIyNSIgZmlsbD0icmdiYSgyNTUsMjU1LDI1NSwwLjEpIi8+PHJlY3QgeD0iMjAwIiB5PSIzMCIgd2lkdGg9IjYwIiBoZWlnaHQ9IjYwIiByeD0iMzAiIGZpbGw9InJnYmEoMjU1LDI1NSwyNTUsMC4xMikiLz48cG9seWdvbiBwb2ludHM9IjUwLDE1MCA5MCwxNTAgNzAsMTkwIiBmaWxsPSJyZ2JhKDI1NSwyNTUsMjU1LDAuMDgpIi8+PC9zdmc+',

  // main
  'data:image/svg+xml;base64,PHN2ZyB3aWR0aD0iMzAwIiBoZWlnaHQ9IjIwMCIgeG1sbnM9Imh0dHA6Ly93d3cudzMub3JnLzIwMDAvc3ZnIj48ZGVmcz48bGluZWFyR3JhZGllbnQgaWQ9InB1cnBsZUdyYWRpZW50IiB4MT0iMCUiIHkxPSIwJSIgeDI9IjEwMCUiIHkyPSIxMDAlIj48c3RvcCBvZmZzZXQ9IjAlIiBzdHlsZT0ic3RvcC1jb2xvcjojOWM0ZGNjO3N0b3Atb3BhY2l0eToxIiAvPjxzdG9wIG9mZnNldD0iMTAwJSIgc3R5bGU9InN0b3AtY29sb3I6IzVhNjc5ODtzdG9wLW9wYWNpdHk6MSIgLz48L2xpbmVhckdyYWRpZW50PjwvZGVmcz48cmVjdCB3aWR0aD0iMTAwJSIgaGVpZ2h0PSIxMDAlIiBmaWxsPSJ1cmwoI3B1cnBsZUdyYWRpZW50KSIvPjxjaXJjbGUgY3g9IjYwIiBjeT0iNDAiIHI9IjE4IiBmaWxsPSJyZ2JhKDI1NSwyNTUsMjU1LDAuMTUpIi8+PHJlY3QgeD0iMTgwIiB5PSIxMjAiIHdpZHRoPSI5MCIgaGVpZ2h0PSI0MCIgcng9IjIwIiBmaWxsPSJyZ2JhKDI1NSwyNTUsMjU1LDAuMSkiLz48Y2lyY2xlIGN4PSIyNDAiIGN5PSI3MCIgcj0iMjIiIGZpbGw9InJnYmEoMjU1LDI1NSwyNTUsMC4wOCkiLz48L3N2Zz4=',

  // main
  'data:image/svg+xml;base64,PHN2ZyB3aWR0aD0iMzAwIiBoZWlnaHQ9IjIwMCIgeG1sbnM9Imh0dHA6Ly93d3cudzMub3JnLzIwMDAvc3ZnIj48ZGVmcz48bGluZWFyR3JhZGllbnQgaWQ9InJlZEdyYWRpZW50IiB4MT0iMCUiIHkxPSIwJSIgeDI9IjEwMCUiIHkyPSIxMDAlIj48c3RvcCBvZmZzZXQ9IjAlIiBzdHlsZT0ic3RvcC1jb2xvcjojZjU2YzZjO3N0b3Atb3BhY2l0eToxIiAvPjxzdG9wIG9mZnNldD0iMTAwJSIgc3R5bGU9InN0b3AtY29sb3I6I2UzMzY0NTtzdG9wLW9wYWNpdHk6MSIgLz48L2xpbmVhckdyYWRpZW50PjwvZGVmcz48cmVjdCB3aWR0aD0iMTAwJSIgaGVpZ2h0PSIxMDAlIiBmaWxsPSJ1cmwoI3JlZEdyYWRpZW50KSIvPjxyZWN0IHg9IjIwIiB5PSIyMCIgd2lkdGg9IjUwIiBoZWlnaHQ9IjUwIiByeD0iOCIgZmlsbD0icmdiYSgyNTUsMjU1LDI1NSwwLjEyKSIvPjxjaXJjbGUgY3g9IjIyMCIgY3k9IjE0MCIgcj0iMzUiIGZpbGw9InJnYmEoMjU1LDI1NSwyNTUsMC4wOCkiLz48cG9seWdvbiBwb2ludHM9IjEyMCwzMCAxNzAsMzAgMTQ1LDgwIiBmaWxsPSJyZ2JhKDI1NSwyNTUsMjU1LDAuMSkiLz48L3N2Zz4=',

  // main
  'data:image/svg+xml;base64,PHN2ZyB3aWR0aD0iMzAwIiBoZWlnaHQ9IjIwMCIgeG1sbnM9Imh0dHA6Ly93d3cudzMub3JnLzIwMDAvc3ZnIj48ZGVmcz48bGluZWFyR3JhZGllbnQgaWQ9ImN5YW5HcmFkaWVudCIgeDE9IjAlIiB5MT0iMCUiIHgyPSIxMDAlIiB5Mj0iMTAwJSI+PHN0b3Agb2Zmc2V0PSIwJSIgc3R5bGU9InN0b3AtY29sb3I6IzE3YTJiODtzdG9wLW9wYWNpdHk6MSIgLz48c3RvcCBvZmZzZXQ9IjEwMCUiIHN0eWxlPSJzdG9wLWNvbG9yOiMxMzc5OGU7c3RvcC1vcGFjaXR5OjEiIC8+PC9saW5lYXJHcmFkaWVudD48L2RlZnM+PHJlY3Qgd2lkdGg9IjEwMCUiIGhlaWdodD0iMTAwJSIgZmlsbD0idXJsKCNjeWFuR3JhZGllbnQpIi8+PGVsbGlwc2UgY3g9IjE1MCIgY3k9IjQ0IiByeD0iNjAiIHJ5PSIyMCIgZmlsbD0icmdiYSgyNTUsMjU1LDI1NSwwLjEpIi8+PGNpcmNsZSBjeD0iNzAiIGN5PSIxMzAiIHI9IjI4IiBmaWxsPSJyZ2JhKDI1NSwyNTUsMjU1LDAuMTIpIi8+PHJlY3QgeD0iMjIwIiB5PSIxMzAiIHdpZHRoPSI1MCIgaGVpZ2h0PSI1MCIgcng9IjI1IiBmaWxsPSJyZ2JhKDI1NSwyNTUsMjU1LDAuMDgpIi8+PC9zdmc+',

  // main - to 7
  'data:image/svg+xml;base64,PHN2ZyB3aWR0aD0iMzAwIiBoZWlnaHQ9IjIwMCIgeG1sbnM9Imh0dHA6Ly93d3cudzMub3JnLzIwMDAvc3ZnIj48cmVjdCB3aWR0aD0iMTAwJSIgaGVpZ2h0PSIxMDAlIiBmaWxsPSIjZjVmNWY1Ii8+PHBhdGggZD0iTTEwMCA5MGMwIDEyLjQxOCAxMC4wODIgMjIuNSAyMi41IDIyLjVzMjIuNS0xMC4wODIgMjIuNS0yMi41Uzg3LjQxOCA2Ny41IDc1IDY3LjUgMTAwIDc3LjU4MiAxMDAgOTB6bTc4IDkwTDE1MCAyMDBsLTMwLTMwLTQwIDQweiIgZmlsbD0iI2RkZCIvPjx0ZXh0IHg9IjE1MCIgeT0iMTgwIiBmb250LWZhbWlseT0iQXJpYWwiIGZvbnQtc2l6ZT0iMTQiIGZpbGw9IiM5OTkiIHRleHQtYW5jaG9yPSJtaWRkbGUiPjMwMCB4IDIwMDwvdGV4dD48L3N2Zz4='
]

// algorithm ID after Long, JavaScript .
const getNumericModulo = (value, divisor) => {
  const digits = String(value ?? '')
  if (!/^\d+$/.test(digits)) return 0

  let remainder = 0
  for (const digit of digits) {
    remainder = (remainder * 10 + Number(digit)) % divisor
  }
  return remainder
}

// Get algorithm
const getAlgorithmCardBackground = (algorithm, repositoryId) => {
  const imageUrl = algorithmImageUrl(algorithm)
  if (imageUrl) return imageUrl

  // algorithmID and ID
  const algorithmIndex = getNumericModulo(algorithm.id, cardBackgrounds.length)
  const repoIndex = getNumericModulo(repositoryId, cardBackgrounds.length)
  const backgroundIndex = (algorithmIndex + repoIndex) % cardBackgrounds.length

  return cardBackgrounds[backgroundIndex]
}

// property

// menu ( Generate )
const topMenus = computed(() => {
  const menus = []

  // all algorithm
  algorithmRepositories.value.forEach(repo => {
    if (repo.status === 1) {
      menus.push({
        key: repo.id.toString(),
        label: repo.name
      })
    }
  })

  // algorithm
  menus.push({
    key: 'management',
    label: '算法库管理'
  })

  return menus
})

// current
const currentPageRepositories = computed(() => {
  return algorithmRepositories.value
})

// current algorithm
const currentPageAlgorithms = computed(() => {
  if (activeCategory.value === 'all') {
    return algorithms.value
  }
  return algorithms.value.filter(alg => alg.category === activeCategory.value)
})

// whether button
const showAddButton = computed(() => {
  // algorithm page button
  if (activeTopMenu.value === 'management') {
    return false
  }

  // current
  const currentRepo = algorithmRepositories.value.find(repo =>
      repo.id.toString() === activeTopMenu.value
  )

  // only algorithm button
  return currentRepo
})

// method
const formatDateTime = (dateStr) => {
  if (!dateStr) return '-'
  try {
    return new Date(dateStr).toLocaleString('zh-CN', {
      year: 'numeric',
      month: '2-digit',
      day: '2-digit',
      hour: '2-digit',
      minute: '2-digit'
    }).replace(/\//g, '-')
  } catch (e) {
    return dateStr
  }
}

const getRepositoryTypeText = (type) => {
  const typeMap = {
    'basic': '基础算法库',
    'extended': '扩展算法库',
    'test': '测试算法库'
  }
  return typeMap[type] || type
}

const getRepositoryTypeTagType = (type) => {
  const typeMap = {
    'basic': 'primary',
    'extended': 'success',
    'test': 'warning'
  }
  return typeMap[type] || ''
}

// API method

const normalizeRepositoryId = (repositoryId) => {
  const normalizedRepositoryId = String(repositoryId ?? '').trim()
  if (!/^\d+$/.test(normalizedRepositoryId) || /^0+$/.test(normalizedRepositoryId)) {
    return null
  }
  return normalizedRepositoryId
}

// Load algorithm
const loadAlgorithmRepositories = async () => {
  try {
    repositoriesLoading.value = true
    const response = await getAlgorithmRepositoryPage({
      current: repositoryCurrentPage.value,
      size: repositoryPageSize.value
    })

    if (response.code === 200) {
      algorithmRepositories.value = response.data.records || []
      repositoryTotal.value = response.data.total || 0

      // Format create time
      algorithmRepositories.value.forEach(repo => {
        repo.createTime = formatDateTime(repo.createTime)
      })
    } else {
      ElMessage.error(response.message || uiText('加载算法仓库失败'))
    }
  } catch (error) {
    console.error('加载算法仓库失败:', error)
    ElMessage.error(uiText('加载算法仓库失败'))
  } finally {
    repositoriesLoading.value = false
  }
}

// Load algorithm
const loadAlgorithmsByRepository = async (repositoryId) => {
  const requestId = ++algorithmRequestId.value
  const normalizedRepositoryId = normalizeRepositoryId(repositoryId)
  if (!normalizedRepositoryId) {
    algorithms.value = []
    algorithmTotal.value = 0
    currentRepositoryId.value = null
    algorithmsLoading.value = false
    return
  }

  // algorithm after null / empty old data, before algorithm.
  algorithms.value = []
  algorithmTotal.value = 0
  currentRepositoryId.value = normalizedRepositoryId

  try {
    algorithmsLoading.value = true
    const response = await getAlgorithmPage({
      current: 1,
      size: 1000, // page Get all algorithm
      repositoryId: normalizedRepositoryId
    })

    // algorithm , , data page.
    if (requestId !== algorithmRequestId.value) {
      return
    }

    if (response.code === 200) {
      algorithms.value = response.data.records || []
      algorithmTotal.value = response.data.total || 0
    } else {
      ElMessage.error(response.message || uiText('加载算法列表失败'))
    }
  } catch (error) {
    console.error('加载算法列表失败:', error)
    ElMessage.error(uiText('加载算法列表失败'))
  } finally {
    if (requestId === algorithmRequestId.value) {
      algorithmsLoading.value = false
    }
  }
}

const loadDeviceList = async () => {
  deviceLoading.value = true
  try {
    const response = await getMqttDevicePage({
      pageNum: currentPage.value,
      pageSize: pageSize.value,
      ...deviceFilter.value
    })
    const devices = Array.isArray(response?.rows) ? response.rows : []
    const startIndex = (currentPage.value - 1) * pageSize.value
    deviceTableData.value = devices.map((device, idx) => ({
      ...device,
      index: startIndex + idx + 1
    }))
    totalDevices.value = Number(response?.total || 0)
  } catch (error) {
    console.error('load device list failed:', error)
    ElMessage.error(uiText('加载设备列表失败'))
  } finally {
    deviceLoading.value = false
  }
}

// Initialize data
const initData = async () => {
  await loadAlgorithmRepositories()
  // if , Load algorithm
  if (algorithmRepositories.value.length > 0) {
    const firstEnabledRepo = algorithmRepositories.value.find(repo => repo.status === 1)
    if (firstEnabledRepo) {
      activeTopMenu.value = firstEnabledRepo.id.toString()
      await loadAlgorithmsByRepository(firstEnabledRepo.id)
    }
  }
}

// method
const setActiveTopMenu = async (menu) => {
  console.log('切换顶部菜单到:', menu)
  activeTopMenu.value = menu
  // menu , to " full "
  activeCategory.value = 'all'

  if (menu === 'management') {
    // algorithm page
    console.log('切换到算法库管理页面')
  } else {
    // algorithm , Load algorithm
    await loadAlgorithmsByRepository(menu)
  }
}

const setActiveCategory = (category) => {
  activeCategory.value = category
}

// algorithmrelatedoperation
const addAlgorithm = () => {
  // Get current algorithm ID
  const repositoryId = normalizeRepositoryId(activeTopMenu.value)
  if (!repositoryId) {
    ElMessage.error(uiText('无法获取算法库信息'))
    return
  }

  editingAlgorithm.value = null
  algorithmEditForm.value = newAlgorithmForm(repositoryId)
  openAlgorithmForm()
}

const openAlgorithmForm = async () => {
  const version = ++imageUploadVersion
  const algorithmId = editingAlgorithm.value?.id
  llmReviewForm.value = defaultLlmReviewForm()
  llmReviewConfigLoaded.value = false
  llmProviders.value = []
  draftVision.value = false
  suggestionVersion++
  lastRecommendedPrompt = ''
  suggesting.value = false
  reviewLoading.value = true
  showAlgorithmEditDialog.value = true
  try {
    const [providers, config] = await Promise.all([
      getLlmProviders(), algorithmId ? getAlgorithmLlmReviewConfig(algorithmId) : null
    ])
    if (version !== imageUploadVersion) return
    if (providers.code !== 200 || (algorithmId && (config?.code !== 200 || !config.data))) throw new Error()
    llmProviders.value = providers.data || []
    draftVision.value = Boolean(builtinOptions.value.find(isUsable)?.visionProvider)
    if (config && !audioForm.value) {
      llmReviewForm.value = { ...defaultLlmReviewForm(), ...config.data }
      if (!config.data.id) lastRecommendedPrompt = config.data.promptTemplate || ''
    }
    llmReviewConfigLoaded.value = true
  } catch {
    if (version === imageUploadVersion) ElMessage.warning(uiText('大模型复核配置加载失败，可稍后重试'))
  } finally {
    if (version === imageUploadVersion) reviewLoading.value = false
  }
}

const audioTest = ref(null)
const openAudioAlgorithmTest = algorithm => { audioTest.value = algorithm }
const audioForm = computed(() => isAudioCategory(algorithmEditForm.value.category))
const editGroups = computed(() => MODALITY_GROUPS.map(group => group.key === 'vision' &&
  ['personDetect', 'faceDetect'].includes(editingAlgorithm.value?.category) ? { ...group, items: VISION_CATEGORIES } : group))
watch(audioForm, audio => { if (audio) llmReviewForm.value.enabled = false })

async function loadChoices() {
  repositoryChoicesLoading.value = true
  repositoryChoices.value = []
  try {
    const response = await getAlgorithmCatalogCategories()
    repositoryChoices.value = algorithmRepositoryOptions(response.data || [])
    return true
  } catch {
    ElMessage.error(uiText('算法库加载失败，请稍后重试'))
    return false
  } finally {
    repositoryChoicesLoading.value = false
  }
}
const editAlgorithm = async (algorithm) => {
  if (!await loadChoices()) return
  imageUploadVersion++
  imageUploading.value = false
  algorithmImagePreview.value = algorithmImageUrl(algorithm)
  // Set algorithm
  editingAlgorithm.value = algorithm

  // Load algorithmdata form
  algorithmEditForm.value = {
    name: algorithm.name || '',
    category: algorithm.category || '',
    type: algorithm.type || 'detect',
    ptModelFilePath: algorithm.ptModelFilePath,
    onnxModelFilePath: algorithm.onnxModelFilePath,
    isSystem: algorithm.isSystem || 'NO',
    imageUrl: algorithm.imageUrl || '',
    description: algorithm.description || '',
    repositoryId: normalizeRepositoryId(algorithm.repositoryId)
  }

  openAlgorithmForm()
}

const openCatalogAlgorithmAdd = async payload => {
  if (!await loadChoices()) return
  const { categoryId, modality, type } = typeof payload === 'object' ? payload : { categoryId: payload }
  const flatten = nodes => nodes.flatMap(node => [node, ...flatten(node.children)])
  const available = flatten(repositoryChoices.value).filter(node => !node.disabled)
  const selected = available.find(node => node.id === normalizeRepositoryId(categoryId)) ||
    (modality === 'audio' && available.find(node => node.name === '智能语音'))
  editingAlgorithm.value = null
  algorithmEditForm.value = { ...newAlgorithmForm(selected?.id), category: type || '' }
  openAlgorithmForm()
}

const coverMimeTypes = ['image/jpeg', 'image/png', 'image/webp']
const coverSizeLimit = 5 * 1024 * 1024

const beforeAlgorithmImageUpload = (file) => {
  const isImage = coverMimeTypes.includes(file.type)
  const isWithinLimit = file.size <= coverSizeLimit

  if (!isImage) {
    ElMessage.error(uiText('图片格式仅支持 JPG、PNG 或 WEBP'))
  }
  if (!isWithinLimit) {
    ElMessage.error(uiText('图片大小不能超过 5MB'))
  }

  if (isImage && isWithinLimit) {
    imageUploading.value = true
  }
  return isImage && isWithinLimit
}

const uploadAlgorithmImage = async ({ file }) => {
  const version = imageUploadVersion
  try {
    if (!editingAlgorithm.value) {
      setPendingCover(file)
      return
    }
    const response = await uploadAlgorithmCover(editingAlgorithm.value.id, file)
    if (version !== imageUploadVersion) return
    if (response?.code !== 200 || !response?.data?.imageUrl || !response?.data?.imagePreviewUrl) {
      throw new Error(response?.message || response?.msg || uiText('图片上传失败'))
    }
    algorithmEditForm.value.imageUrl = response.data.imageUrl
    algorithmImagePreview.value = response.data.imagePreviewUrl
    ElMessage.success(uiText('图片上传成功'))
  } catch (error) {
    if (version === imageUploadVersion) ElMessage.error(error.message || uiText('图片上传失败'))
  } finally {
    if (version === imageUploadVersion) imageUploading.value = false
  }
}

const clearAlgorithmImage = () => {
  if (pendingCover.value) URL.revokeObjectURL(algorithmImagePreview.value)
  pendingCover.value = null
  algorithmEditForm.value.imageUrl = ''
  algorithmImagePreview.value = ''
}

const setPendingCover = (file) => {
  const preview = URL.createObjectURL(file)
  clearAlgorithmImage()
  pendingCover.value = file
  algorithmImagePreview.value = preview
}

const generateAlgorithmForm = async () => {
  if (draftGeneration.value || imageUploading.value || submitting.value || editingAlgorithm.value) return
  const controller = new AbortController()
  draftGeneration.value = controller
  try {
    await algorithmEditFormRef.value.validateField(['name', 'category'])
    if (controller.signal.aborted) return
    const { name, category, description } = algorithmEditForm.value
    if (!name.trim()) {
      ElMessage.warning(uiText('请输入算法名称'))
      return
    }
    if (description.trim() || pendingCover.value) {
      await ElMessageBox.confirm(uiText('生成成功后将替换表单中已有的图片和描述。'), uiText('确认生成'), {
        confirmButtonText: uiText('继续生成'), cancelButtonText: uiText('取消'), type: 'warning'
      })
    }
    if (controller.signal.aborted) return
    const response = await generateAlgorithmDraft({
      name: name.trim(), category, description: description.trim(), language: currentLocale.value, visionProvider: draftVision.value
    }, controller.signal)
    if (controller.signal.aborted) return
    const { description: draft, imageBase64, imageMimeType } = response?.data || {}
    if (typeof draft !== 'string' || !draft.trim() || !coverMimeTypes.includes(imageMimeType)
        || typeof imageBase64 !== 'string' || !imageBase64 || imageBase64.length > 4 * Math.ceil(coverSizeLimit / 3)) {
      throw new Error(uiText('生成结果缺少有效的图片或描述，请重试'))
    }
    const bytes = Uint8Array.from(atob(imageBase64), character => character.charCodeAt(0))
    if (!bytes.length || bytes.length > coverSizeLimit) throw new Error(uiText('生成结果缺少有效的图片或描述，请重试'))
    setPendingCover(new File([bytes], 'cover.' + imageMimeType.split('/')[1], { type: imageMimeType }))
    algorithmEditForm.value.description = draft.trim()
  } catch (error) {
    // Validation and confirmation cancellation already have feedback in the form.
    if (!controller.signal.aborted && error?.message) ElMessage.error(uiText(error.response?.data?.msg || error.message))
  } finally {
    if (draftGeneration.value === controller) draftGeneration.value = null
  }
}

const handleAlgorithmImageClose = () => {
  draftGeneration.value?.abort()
  draftGeneration.value = null
  clearAlgorithmImage()
  imageUploadVersion++
  imageUploading.value = false
}

onBeforeUnmount(handleAlgorithmImageClose)

const deployAlgorithm = async (algorithm) => {
  selectedAlgorithm.value = algorithm
  showDeviceDrawer.value = true
  selectedDeviceRows.value = []
  currentPage.value = 1
  deviceFilter.value = {}
  await loadDeviceList()
}

/* * Model Hub: token , token userinfo */
const publishToModelHub = (algorithm) => {
  const pending = algorithm
      ? {
        algorithmId: algorithm.id,
        algorithmName: algorithm.name,
        from: 'algorithm-management'
      }
      : { from: 'algorithm-management' }

  if (!getModelHubAccessToken()) {
    ElMessage.info(uiText('请先登录后继续发布到 Model Hub'))
    startModelHubLogin(pending)
    return
  }

  router.push(getCloudPlatformUserPath())
}

const handleDeleteAlgorithm = async (algorithm) => {
  try {
    await ElMessageBox.confirm(
        uiText('确定要删除算法"{value0}"吗？', { value0: algorithm.name }),
        uiText('确认删除'),
        {
          confirmButtonText: uiText('确定'),
          cancelButtonText: uiText('取消'),
          type: 'warning'
        }
    )

    const response = await deleteAlgorithm(algorithm.id)
    if (response.code === 200) {
      ElMessage.success(uiText('删除成功'))
      // new Load current algorithm
      if (currentRepositoryId.value) {
        await loadAlgorithmsByRepository(currentRepositoryId.value)
      }
    } else {
      ElMessage.error(response.message || uiText('删除失败'))
    }
  } catch (error) {
    if (error !== 'cancel') {
      console.error('删除算法失败:', error)
      ElMessage.error(uiText('删除失败'))
    }
  }
}

// device related method
const handleDrawerClose = (done) => {
  done()
}

const handleDeviceFilterChange = async (filter) => {
  deviceFilter.value = filter || {}
  currentPage.value = 1
  selectedDeviceRows.value = []
  await loadDeviceList()
}

const handleDeviceSelectionChange = (selection) => {
  selectedDeviceRows.value = selection
}

const handleDeployToDevice = async () => {
  if (!selectedAlgorithm.value) {
    ElMessage.warning(uiText('请先选择要下发的算法'))
    return
  }

  const deviceIds = selectedDeviceRows.value
      .map(item => item.deviceId)
      .filter(Boolean)

  if (deviceIds.length === 0) {
    ElMessage.warning(uiText('请选择要下发的设备'))
    return
  }

  const deviceIdsStr = deviceIds.join(',')

  try {
    const response = await dispatchAlgorithmToDevices(
        selectedAlgorithm.value.id,
        deviceIdsStr,
        dispatchModelType.value
    )
    if (response.code === 200) {
      ElMessage.success(uiText('下发成功'))
      showDeviceDrawer.value = false
    } else {
      ElMessage.error(response.msg || response.message || uiText('下发失败'))
    }
  } catch (error) {
    console.error('下发失败:', error)
    // already after , prompt / tip .
  }
}

// algorithm
const handleRepositorySizeChange = async (val) => {
  repositoryPageSize.value = val
  repositoryCurrentPage.value = 1
  await loadAlgorithmRepositories()
}

const handleRepositoryCurrentChange = async (val) => {
  repositoryCurrentPage.value = val
  await loadAlgorithmRepositories()
}



// devicerelated method
const handleSizeChange = async (val) => {
  pageSize.value = val
  currentPage.value = 1
  await loadDeviceList()
}

const handleCurrentChange = async (val) => {
  currentPage.value = val
  await loadDeviceList()
}

// algorithm related method
const handleLibrarySelectionChange = (selection) => {
  selectedRepositories.value = selection
}

const addAlgorithmLibrary = () => {
  editingRepository.value = null
  addForm.value = {
    name: '',
    repositoryType: 'extended',
    status: 1,
    remark: ''
  }
  showAddDialog.value = true
}

const editAlgorithmLibrary = () => {
  if (selectedRepositories.value.length === 0) {
    ElMessage.warning(uiText('请先选择要编辑的算法库'))
    return
  }

  const repository = selectedRepositories.value[0]
  editingRepository.value = repository
  addForm.value = {
    name: repository.name,
    repositoryType: repository.repositoryType,
    status: repository.status,
    remark: repository.remark || ''
  }
  showAddDialog.value = true
}

const batchDeleteAlgorithmLibrary = async () => {
  if (selectedRepositories.value.length === 0) {
    ElMessage.warning(uiText('请先选择要删除的算法库'))
    return
  }

  try {
    const basicRepos = selectedRepositories.value.filter(repo => repo.repositoryType === 'basic')
    if (basicRepos.length > 0) {
      ElMessage.warning(uiText('基础算法库不能删除'))
      return
    }

    await ElMessageBox.confirm(
        uiText('确定要删除选中的 {value0} 个算法库吗？', { value0: selectedRepositories.value.length }),
        uiText('确认删除'),
        {
          confirmButtonText: uiText('确定'),
          cancelButtonText: uiText('取消'),
          type: 'warning'
        }
    )

    const ids = selectedRepositories.value.map(repo => repo.id)
    const response = await batchDeleteAlgorithmRepositories(ids)

    if (response.code === 200) {
      ElMessage.success(uiText('删除成功'))
      selectedRepositories.value = []
      await loadAlgorithmRepositories()
    } else {
      ElMessage.error(response.message || uiText('删除失败'))
    }
  } catch (error) {
    if (error !== 'cancel') {
      console.error('批量删除失败:', error)
      ElMessage.error(uiText('删除失败'))
    }
  }
}

const managementToolbarButtonList = computed(() => [
  { name: '编辑', svg: 'table_edit', clickFn: editAlgorithmLibrary },
  { name: '删除', svg: 'table_del', clickFn: batchDeleteAlgorithmLibrary }
])

const editLibraryItem = (row) => {
  editingRepository.value = row
  addForm.value = {
    name: row.name,
    repositoryType: row.repositoryType,
    status: row.status,
    remark: row.remark || ''
  }
  showAddDialog.value = true
}

const deleteLibraryItem = async (row) => {
  if (row.repositoryType === 'basic') {
    ElMessage.warning(uiText('基础算法库不能删除'))
    return
  }

  try {
    await ElMessageBox.confirm(
        uiText('确定要删除算法库"{value0}"吗？', { value0: row.name }),
        uiText('确认删除'),
        {
          confirmButtonText: uiText('确定'),
          cancelButtonText: uiText('取消'),
          type: 'warning'
        }
    )

    const response = await deleteAlgorithmRepository(row.id)
    if (response.code === 200) {
      ElMessage.success(uiText('删除成功'))
      await loadAlgorithmRepositories()
    } else {
      ElMessage.error(response.message || uiText('删除失败'))
    }
  } catch (error) {
    if (error !== 'cancel') {
      console.error('删除失败:', error)
      ElMessage.error(uiText('删除失败'))
    }
  }
}

const toggleRepositoryStatus = async (row) => {
  try {
    const newStatus = row.status === 1 ? 0 : 1
    const response = await updateAlgorithmRepositoryStatus(row.id, newStatus)

    if (response.code === 200) {
      ElMessage.success(uiText('{value0}成功', { value0: newStatus === 1 ? uiText('启用') : uiText('禁用') }))
      await loadAlgorithmRepositories()
    } else {
      ElMessage.error(response.message || uiText('状态更新失败'))
    }
  } catch (error) {
    console.error('状态更新失败:', error)
    ElMessage.error(uiText('状态更新失败'))
  }
}

const handleAddConfirm = async () => {
  if (!addFormRef.value) return

  try {
    await addFormRef.value.validate()
    submitting.value = true

    const formData = {
      name: addForm.value.name.trim(),
      repositoryType: addForm.value.repositoryType,
      status: addForm.value.status,
      remark: addForm.value.remark.trim()
    }

    let response
    if (editingRepository.value) {
      //
      response = await updateAlgorithmRepository(editingRepository.value.id, formData)
    } else {
      // Add
      response = await createAlgorithmRepository(formData)
    }

    if (response.code === 200) {
      ElMessage.success(uiText('{value0}成功', { value0: editingRepository.value ? uiText('更新') : uiText('创建') }))
      showAddDialog.value = false
      await loadAlgorithmRepositories()

      // form
      addForm.value = {
        name: '',
        repositoryType: 'extended',
        status: 1,
        remark: ''
      }
      editingRepository.value = null
    } else {
      ElMessage.error(response.message || uiText('{value0}失败', { value0: editingRepository.value ? uiText('更新') : uiText('创建') }))
    }
  } catch (error) {
    if (typeof error === 'object' && error.message) {
      // form
      return
    }
    console.error('操作失败:', error)
    ElMessage.error(uiText('操作失败'))
  } finally {
    submitting.value = false
  }
}

const handleAddCancel = () => {
  showAddDialog.value = false
  editingRepository.value = null
  addForm.value = {
    name: '',
    repositoryType: 'extended',
    status: 1,
    remark: ''
  }
  if (addFormRef.value) {
    addFormRef.value.resetFields()
  }
}

function reviewValid() {
  if (audioForm.value || !llmReviewConfigLoaded.value || !llmReviewForm.value.enabled) return true
  if (isUsable(selectedLlmProvider.value)) return true
  ElMessage.warning(uiText('当前模型不可用，请切换模型或在大模型管理中检查授权。'))
  return false
}

const handleAlgorithmAddConfirm = async () => {
  if (!reviewValid() || suggesting.value) return
  if (imageUploading.value || submitting.value || draftGeneration.value) return
  submitting.value = true
  try {
    await algorithmEditFormRef.value.validate()
    const form = algorithmEditForm.value
    const data = {
      ...form,
      ptModelFilePath: form.isSystem === 'NO' ? form.ptModelFilePath : '',
      onnxModelFilePath: form.isSystem === 'NO' ? form.onnxModelFilePath : '',
      imageUrl: audioForm.value || pendingCover.value ? '' : cardBackgrounds[Math.floor(Math.random() * cardBackgrounds.length)],
      ...getDefaultFormats(form.category), gpuRequired: 0
    }
    const review = !audioForm.value && llmReviewForm.value.enabled ? llmReviewForm.value : null
    const response = await createAlgorithm(data, pendingCover.value, review)
    if (response.code !== 200) throw new Error(response.msg || response.message || uiText('算法添加失败'))
    showAlgorithmEditDialog.value = false
    ElMessage.success(uiText('算法添加成功'))
    await Promise.all([loadAlgorithmsByRepository(form.repositoryId), catalogRef.value?.refreshAll()])
  } catch (error) {
    if (error.message) ElMessage.error(error.message)
  } finally {
    submitting.value = false
  }
}

const handleAlgorithmEditConfirm = async () => {
  if (!reviewValid() || suggesting.value) return
  if (imageUploading.value) return
  let algorithmSaved = false
  try {
    // form
    await algorithmEditFormRef.value.validate()

    submitting.value = true

    // new data
    const updateData = {
      repositoryId: algorithmEditForm.value.repositoryId,
      name: algorithmEditForm.value.name,
      category: algorithmEditForm.value.category,
      ptModelFilePath: algorithmEditForm.value.isSystem === 'YES'
        ? (editingAlgorithm.value.isSystem === 'YES' ? editingAlgorithm.value.ptModelFilePath : '') : algorithmEditForm.value.ptModelFilePath,
      onnxModelFilePath: algorithmEditForm.value.isSystem === 'YES'
        ? (editingAlgorithm.value.isSystem === 'YES' ? editingAlgorithm.value.onnxModelFilePath : '') : algorithmEditForm.value.onnxModelFilePath,
      isSystem: algorithmEditForm.value.isSystem,
      description: algorithmEditForm.value.description,
      ...getDefaultFormats(algorithmEditForm.value.category),
      gpuRequired: 0,
      imageUrl: algorithmEditForm.value.imageUrl.trim()
    }

    // algorithm new API
    const response = await updateAlgorithm(editingAlgorithm.value.id, updateData)

    if (response.code === 200) {
      algorithmSaved = true
      // Refresh immediately: moving the algorithm has succeeded even if optional review saving fails.
      await catalogRef.value?.refreshAll()
      if (!audioForm.value && llmReviewConfigLoaded.value) {
        const reviewResponse = await saveAlgorithmLlmReviewConfig(
          editingAlgorithm.value.id,
          llmReviewForm.value
        )
        if (reviewResponse.code !== 200) {
          throw new Error(reviewResponse.message || '大模型复核配置保存失败')
        }
      }
      ElMessage.success(uiText(audioForm.value ? '算法更新成功' : llmReviewConfigLoaded.value ? '算法及大模型复核配置更新成功' : '算法更新成功，原复核配置保持不变'))
      showAlgorithmEditDialog.value = false

      // new Load current algorithm algorithm
      if (algorithmEditForm.value.repositoryId) {
        await loadAlgorithmsByRepository(algorithmEditForm.value.repositoryId)
      }
      await catalogRef.value?.refreshAll()
    } else {
      ElMessage.error(response.message || uiText('算法更新失败'))
    }

  } catch (error) {
    if (error.message) {
      console.error('算法更新失败:', error)
      ElMessage.error(algorithmSaved ? uiText('算法已保存，但{value0}', { value0: error.message }) : error.message)
    }
  } finally {
    submitting.value = false
  }
}

const handleAlgorithmEditCancel = () => {
  showAlgorithmEditDialog.value = false
}



</script>

<style scoped>
.algorithm-form {
  max-height: 64vh;
  overflow-y: auto;
  padding-inline: 4px 12px;
}

.llm-review-tip {
  margin-left: 10px;
  color: #8c8c8c;
  font-size: 12px;
}
.llm-system-provider {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  width: 100%;
}
.llm-system-provider + :deep(.el-alert) {
  margin-top: 8px;
}
.algorithm-management {
  height: 100%;
  margin: 0;
  padding: 0;
  background: #fff;
  border-radius: var(--common-border-radius) var(--common-border-radius) 0 0;
  overflow: hidden;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
}

.tenant_content {
  flex: 1;
  min-height: 0;
  overflow: auto;
  padding: 0 20px 20px;
  box-sizing: border-box;
}

/* Tab + ModelHub ( tenanat-tabs) */
.top-tabs-header {
  display: flex;
  align-items: flex-end;
  background: #fff;
  flex-shrink: 0;
  padding-right: 16px;
  border-radius: var(--common-border-radius) var(--common-border-radius) 0 0;
}

.top-tabs-header :deep(.tenanat-tabs) {
  flex: 1;
  min-width: 0;
  padding-right: 0;
}

.modelhub-button {
  flex-shrink: 0;
  align-self: center;
  margin: 0 0 8px 12px;
  color: #409eff;
  font-size: 14px;
  line-height: 20px;
  text-decoration: underline;
  text-underline-offset: 2px;
  transition: color 0.2s;
}

.modelhub-button:hover {
  color: #3d70ff;
}

/* category-tabs button */
.add-toolbar {
  padding: 8px 0 16px;
}

/* : in ( ) */
.category-tabs-wrap {
  margin: 0 -20px;
  background: #fff;
}

:deep(.tenanat-tabs_act) {
  .el-tabs__header {
    padding: 0 20px;
    margin-bottom: 0;
  }

  .el-tabs__nav-wrap::after {
    display: none;
  }

  .el-tabs__active-bar {
    display: none;
  }

  .el-tabs__item {
    position: relative;
    color: #999;
    font-size: 16px;
    font-weight: 400;
    height: 44px;
    line-height: 44px;
    padding: 0 20px !important;
  }

  /* Element Plus tab padding-left:0, will , */
  .el-tabs__item:nth-child(2) {
    padding-left: 20px !important;
  }

  .el-tabs__item:hover {
    color: var(--el-color-primary);
  }

  .el-tabs__item.is-active {
    color: var(--el-color-primary);
    font-weight: 500;
  }

  .el-tabs__item.is-active::after {
    content: '';
    position: absolute;
    left: 50%;
    bottom: 6px;
    transform: translateX(-50%);
    width: 20px;
    height: 3px;
    border-radius: 2px;
    background: var(--el-color-primary);
  }
}

/* algorithm */
.algorithm-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
  gap: 20px;
  padding: 0;
  width: 100%;
}

.algorithm-card {
  background: white;
  border-radius: 8px;
  overflow: hidden;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
  transition: all 0.3s ease;
  cursor: pointer;
}

.algorithm-card:hover {
  transform: translateY(-4px);
  box-shadow: 0 8px 24px rgba(0, 0, 0, 0.15);
}

.card-image {
  width: 100%;
  height: 200px;
  overflow: hidden;
  position: relative;
}

.card-image img {
  width: 100%;
  height: 100%;
  object-fit: cover;
  cursor: pointer;
  transition: transform 0.3s ease;
}

.algorithm-card:hover .card-image img {
  transform: scale(1.05);
}

.algorithm-image-editor {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
}

.algorithm-image-actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.algorithm-image-actions .el-button + .el-button {
  margin-left: 0;
}

.algorithm-image-actions .el-button.algorithm-generate-button {
  min-height: 32px;
  padding: 0 14px;
  font-size: 14px;
  font-weight: 600;
  color: #fff;
  background: #214dcc;
  border-color: #214dcc;
}

.algorithm-image-actions .algorithm-generate-button :deep(span),
.algorithm-image-actions .algorithm-generate-button :deep(.el-icon) {
  color: #fff;
}

.algorithm-image-uploader :deep(.el-upload) {
  display: block;
}

.algorithm-image-preview {
  position: relative;
  width: 220px;
  height: 146px;
  overflow: hidden;
  border: 1px dashed #dcdfe6;
  border-radius: 6px;
  background: #f5f7fa;
  cursor: pointer;
}

.algorithm-image-preview img {
  display: block;
  width: 100%;
  height: 100%;
  object-fit: cover;
}

.algorithm-image-overlay {
  position: absolute;
  inset: 0;
  display: flex;
  align-items: center;
  justify-content: center;
  color: #fff;
  font-size: 14px;
  background: rgba(0, 0, 0, 0.45);
  opacity: 0;
  transition: opacity 0.2s;
}

.algorithm-image-preview:hover .algorithm-image-overlay {
  opacity: 1;
}

.algorithm-image-tip {
  color: #909399;
  font-size: 12px;
  line-height: 18px;
}

.card-menu {
  position: absolute;
  top: 12px;
  right: 12px;
  z-index: 10;
}

.menu-trigger {
  width: 32px;
  height: 32px;
  background: rgba(255, 255, 255, 0.9);
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  cursor: pointer;
  transition: all 0.3s ease;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
}

.menu-trigger:hover {
  background: rgba(255, 255, 255, 1);
  transform: scale(1.1);
  box-shadow: 0 4px 12px rgba(0, 0, 0, 0.15);
}

.menu-trigger .el-icon {
  color: #606266;
  font-size: 16px;
}

/* menu */
:deep(.el-dropdown-menu__item) {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 8px 16px;
}

:deep(.el-dropdown-menu__item .el-icon) {
  font-size: 14px;
  color: #606266;
}

:deep(.el-dropdown-menu__item:hover .el-icon) {
  color: #409eff;
}

.card-content {
  padding: 16px 20px 20px;
}

.card-title {
  font-size: 16px;
  font-weight: 600;
  color: #303133;
  margin-bottom: 8px;
  line-height: 1.4;
}

.card-subtitle {
  font-size: 14px;
  color: #909399;
  line-height: 1.4;
  margin-bottom: 8px;
}

.card-description {
  font-size: 13px;
  color: #606266;
  line-height: 1.5;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}

.card-meta {
  margin-top: 12px;
  display: flex;
  align-items: center;
  gap: 10px;
}

.version {
  font-size: 12px;
  color: #909399;
}



/* tableoperationbutton */
.table-action-buttons {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
}

/* operationbutton to */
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

/* table */
.table-pagination {
  display: flex;
  justify-content: flex-end;
  padding-top: 16px;
  border-top: 1px solid #f0f0f0;
}

/*  */
@media (max-width: 1200px) {
  .algorithm-grid {
    grid-template-columns: repeat(auto-fill, minmax(280px, 1fr));
    gap: 20px;
  }
}

@media (max-width: 768px) {
  .algorithm-management {
    padding: 16px;
  }

  .top-tabs-header {
    overflow-x: auto;
    padding-right: 12px;
  }

  .modelhub-button {
    flex-shrink: 0;
    margin-left: 8px;
  }

  .category-tabs-wrap {
    margin: 0 -16px;
  }

  .algorithm-grid {
    grid-template-columns: repeat(auto-fill, minmax(250px, 1fr));
    gap: 16px;
  }
}

@media (max-width: 480px) {
  .algorithm-grid {
    grid-template-columns: 1fr;
  }
}

/* Load */
.algorithm-card {
  animation: fadeInUp 0.5s ease forwards;
}

@keyframes fadeInUp {
  from {
    opacity: 0;
    transform: translateY(20px);
  }
  to {
    opacity: 1;
    transform: translateY(0);
  }
}

/* to */
.algorithm-card:nth-child(1) { animation-delay: 0.1s; }
.algorithm-card:nth-child(2) { animation-delay: 0.2s; }
.algorithm-card:nth-child(3) { animation-delay: 0.3s; }
.algorithm-card:nth-child(4) { animation-delay: 0.4s; }
.algorithm-card:nth-child(5) { animation-delay: 0.5s; }
.algorithm-card:nth-child(6) { animation-delay: 0.6s; }

/*  */
.algorithm-card::before {
  content: '';
  position: absolute;
  top: 0;
  left: 0;
  right: 0;
  bottom: 0;
  background: linear-gradient(135deg, rgba(64, 158, 255, 0.1) 0%, rgba(64, 158, 255, 0.05) 100%);
  opacity: 0;
  transition: opacity 0.3s ease;
  pointer-events: none;
}

.algorithm-card:hover::before {
  opacity: 1;
}

/* device */
.device-drawer-content {
  height: 100%;
  padding: 0;
  background: #fff;

  :deep(.tenant_content),
  :deep(.tableTenBox) {
    height: 100%;
    padding: 0;
  }
}

.device-table-panel {
  flex: 1;
  min-width: 0;
  height: 100%;
  overflow: auto;
  display: flex;
  flex-direction: column;
}

/* algorithm */
.algorithm-management-container {
  margin-top: 0;
  padding: 0;
  height: 100%;
  display: flex;
  flex-direction: column;
  margin-top: 20px;
}

.algorithm-management-container :deep(.header_tenant_cell) {
  background: #F8F8F9;
}

.paginationBox {
  justify-content: center;
  height: 100px;
}

.operateAppBox {
  justify-content: flex-end;
  gap: 2px;
}

.operateAppBox .new_table_svg_group.is-disabled {
  opacity: 0.4;
  cursor: not-allowed;
  pointer-events: none;
}

/* table */
:deep(.el-table) {
  border: 1px solid #ebeef5;
  border-radius: 4px;
}

:deep(.el-table th) {
  background-color: #fafafa;
  font-weight: 600;
  color: #262626;
  border-bottom: 1px solid #ebeef5;
}

:deep(.el-table .el-table__row:hover > td) {
  background-color: #f5f7fa;
}

:deep(.el-table td) {
  border-bottom: 1px solid #ebeef5;
}

/* Drawer */
:deep(.el-drawer__header) {
  margin-bottom: 0;
  padding: 20px 24px 16px;
  border-bottom: 1px solid #f0f0f0;
  background: #fafafa;
}

/* tableoperation button */
.table-action-buttons {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
}

/* Add */
.add-form {
  padding: 20px 0;
}

.add-form :deep(.el-form-item__label) {
  font-weight: 500;
  color: #262626;
}

.add-form :deep(.el-form-item__label::before) {
  color: #ff4d4f;
}

.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
}

:deep(.el-drawer__title) {
  font-size: 16px;
  font-weight: 400;
  color: #191919;
  letter-spacing: 0.4px;
}

:deep(.el-drawer__body) {
  padding: 24px;
  height: calc(100% - 60px);
  box-sizing: border-box;
}

.prompt-tools { width: 100%; display: flex; align-items: baseline; justify-content: space-between; gap: 12px; padding-top: 6px; font-size: 12px; color: var(--el-text-color-secondary); line-height: 1.6; }
.prompt-tools .el-button { flex-shrink: 0; font-size: 12px; color: var(--el-color-primary); }
.prompt-tools .el-button:hover { text-decoration: underline; }
</style>
