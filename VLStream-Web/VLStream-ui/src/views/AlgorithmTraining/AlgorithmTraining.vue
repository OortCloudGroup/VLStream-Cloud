<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<template>
  <div class="page-container tenant_Page draHeaPB">
    <div class="tenant_content">
    <!--  -->
    <div v-if="!showTrainingConfig && !showVersionConfig && !showValidationView" class="list-view">
      <!--  -->
      <div class="intro-section">
        <div class="intro-header">
          <h2 class="intro-title">{{ $tp('零代码训练介绍') }}</h2>
          <CollapseToggle
            :is-expanded="isIntroExpanded"
            @toggle="handleIntroToggle"
          />
        </div>

        <div v-show="isIntroExpanded" class="intro-content">
          <p class="intro-text"> {{ $tp('所有训练任务均由平台创建和管理，所选算力实例负责执行。请准备好标注及训练/验证集划分，再配置训练参数；完成后可自动保存模型，实际效果仍需独立样本验证。') }} </p>

          <!-- workflow -->
          <div class="process-steps">
            <div class="step-item">
              <div class="step-icon step-1">
                <img :src="trainIcon" :alt="$tp('发起训练')" class="step-img" />
              </div>
              <h3>{{ $tp('1.发起训练') }}</h3>
              <p>{{ $tp('选择训练方式并发起成功训练参数配置') }}</p>
              <el-icon class="arrow-icon"><ArrowRight /></el-icon>
            </div>

            <div class="step-item">
              <div class="step-icon step-2">
                <img :src="selectDatasetIcon" :alt="$tp('选择标注集')" class="step-img" />
              </div>
              <h3>{{ $tp('2.选择标注集') }}</h3>
              <p>{{ $tp('选择已标注且独立划分训练集和验证集的数据集') }}</p>
              <el-icon class="arrow-icon"><ArrowRight /></el-icon>
            </div>

            <div class="step-item">
              <div class="step-icon step-3">
                <img :src="evaluateIcon" :alt="$tp('评估校验')" class="step-img" />
              </div>
              <h3>{{ $tp('3.评估校验') }}</h3>
              <p>{{ $tp('算法训练完成后，通过评估报告，校验验证性能效果') }}</p>
              <el-icon class="arrow-icon"><ArrowRight /></el-icon>
            </div>

            <div class="step-item">
              <div class="step-icon step-4">
                <img :src="publishModelIcon" :alt="$tp('发布为模型')" class="step-img" />
              </div>
              <h3>{{ $tp('4.发布为模型') }}</h3>
              <p>{{ $tp('效果满足业务需求的任务可发布为模型，进行部署操作') }}</p>
            </div>
          </div>
        </div>
      </div>

      <div class="tableTenBox flexRowAC" style="flex-direction:column;padding-top:0;">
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
        :data="currentPageData"
        stripe
        v-loading="loading"
        @selection-change="handleSelectionChange"
        @row-click="handleRowClick"
      >
        <el-table-column type="selection" :width="clacPXToVW(55)" align="center" />
        <el-table-column prop="modelId" :label="$tp('模型ID')" min-width="180" align="center" />
        <el-table-column prop="algorithmName" :label="$tp('算法名称')" min-width="160" show-overflow-tooltip />
        <el-table-column prop="trainAlgorithm" :label="$tp('训练算法')" min-width="140" show-overflow-tooltip />
        <el-table-column prop="trainStatus" :label="$tp('训练状态')" min-width="180" align="center">
          <template #default="scope">
            <div class="training-status-cell">
            <el-tag
              :type="getStatusType(scope.row.trainStatus)"
              size="small"
              class="status-tag">
              <span class="status-dot" :class="getStatusClass(scope.row.trainStatus)"></span>
              {{ executionStatusText(scope.row) }}
            </el-tag>
            <div v-if="scope.row.originalData.executionMessage || scope.row.originalData.errorMessage" class="training-status-message">
              {{ scope.row.originalData.executionMessage || scope.row.originalData.errorMessage }}
            </div>
            </div>
          </template>
        </el-table-column>
        <el-table-column prop="modelEffect" :label="$tp('模型效果')" align="center">
          <template #default="scope">
            <div v-if="scope.row.trainStatus === '训练完成'" class="model-metrics">
              <div class="metric-item">
                <span class="metric-label">mapValue:</span>
                <span class="metric-value">{{ scope.row.mapValue }}</span>
                <el-icon class="info-icon"><QuestionFilled /></el-icon>
              </div>
              <div class="metric-item">
                <span class="metric-label">{{ $tp('精确度:') }}</span>
                <span class="metric-value">{{ scope.row.precision }}</span>
                <el-icon class="info-icon"><QuestionFilled /></el-icon>
              </div>
              <div class="metric-item">
                <span class="metric-label">{{ $tp('召回率:') }}</span>
                <span class="metric-value">{{ scope.row.recall }}</span>
                <el-icon class="info-icon"><QuestionFilled /></el-icon>
              </div>
              <el-button type="text" size="small" class="detail-link">{{ $tp('完整评估结果') }}</el-button>
            </div>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column prop="targetModel" :label="$tp('对应模型')" align="center">
          <template #default="scope">
            <span v-if="scope.row.targetModel">{{ scope.row.targetModel }}</span>
            <span v-else>-</span>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('操作')" :min-width="clacPXToVW(420)" fixed="right" align="right">
          <template #default="scope">
            <div class="operate" @click.stop>
              <!-- null / empty : training and -->
              <template v-if="!scope.row.trainStatus || scope.row.trainStatus === '等待'">
                <div v-if="isCloudTrainingRow(scope.row) && canStopTraining(scope.row)" class="new_table_svg_group" @click="handleStopTraining(scope.row)">
                  <span>{{ $tp('取消排队') }}</span>
                </div>
                <div class="new_table_svg_group" @click="handleTrain(scope.row)">
                  <span>{{ $tp('训练') }}</span>
                </div>
                <el-dropdown @command="(command) => handleMoreAction(command, scope.row)">
                  <div class="new_table_svg_group">
                    <oort-svg-icon width="14" height="14" name="table_more" class="new_table_svg_group_svg" />
                    <span>{{ $tp('更多') }}</span>
                  </div>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="version">{{ $tp('查看版本配置') }}</el-dropdown-item>
                      <el-dropdown-item command="history">{{ $tp('历史版本') }}</el-dropdown-item>
                      <el-dropdown-item command="delete" divided>
                        <span style="color: #F62E2E;">{{ $tp('删除') }}</span>
                      </el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </template>

              <!-- training in : training and -->
              <template v-else-if="scope.row.trainStatus === '训练中'">
                <div v-if="canStopTraining(scope.row)" class="new_table_svg_group" @click="handleStopTraining(scope.row)">
                  <span style="color: #F62E2E;">{{ $tp('终止训练') }}</span>
                </div>
                <el-dropdown @command="(command) => handleMoreAction(command, scope.row)">
                  <div class="new_table_svg_group">
                    <oort-svg-icon width="14" height="14" name="table_more" class="new_table_svg_group_svg" />
                    <span>{{ $tp('更多') }}</span>
                  </div>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="version">{{ $tp('查看版本配置') }}</el-dropdown-item>
                      <el-dropdown-item command="history">{{ $tp('历史版本') }}</el-dropdown-item>
                      <el-dropdown-item command="delete" divided>
                        <span style="color: #F62E2E;">{{ $tp('删除') }}</span>
                      </el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </template>

              <!-- training : model、 new training、 to model、Validate and -->
              <template v-else-if="scope.row.trainStatus === '训练完成'">
                <div class="new_table_svg_group" @click="handleViewTrainingLogs(scope.row)">
                  <span>{{ $tp('查看日志') }}</span>
                </div>
                <div class="new_table_svg_group" @click="handleDownloadModel(scope.row)">
                  <span>{{ $tp('下载模型') }}</span>
                </div>
                <div class="new_table_svg_group" @click="handleRetrainModel(scope.row)">
                  <span>{{ $tp('重新训练') }}</span>
                </div>
                <div class="new_table_svg_group" @click="handlePublishModel(scope.row)">
                  <span>{{ $tp('发布为模型') }}</span>
                </div>
                <div class="new_table_svg_group" @click="handleValidateModel(scope.row)">
                  <span>{{ $tp('校验') }}</span>
                </div>
                <el-dropdown @command="(command) => handleMoreAction(command, scope.row)">
                  <div class="new_table_svg_group">
                    <oort-svg-icon width="14" height="14" name="table_more" class="new_table_svg_group_svg" />
                    <span>{{ $tp('更多') }}</span>
                  </div>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="version">{{ $tp('查看版本配置') }}</el-dropdown-item>
                      <el-dropdown-item command="history">{{ $tp('历史版本') }}</el-dropdown-item>
                      <el-dropdown-item command="delete" divided>
                        <span style="color: #F62E2E;">{{ $tp('删除') }}</span>
                      </el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </template>

              <!-- trainingfailed : new training and -->
              <template v-else-if="scope.row.trainStatus === '训练失败'">
                <div class="new_table_svg_group" @click="handleTrain(scope.row)">
                  <span>{{ $tp('重新训练') }}</span>
                </div>
                <el-dropdown @command="(command) => handleMoreAction(command, scope.row)">
                  <div class="new_table_svg_group">
                    <oort-svg-icon width="14" height="14" name="table_more" class="new_table_svg_group_svg" />
                    <span>{{ $tp('更多') }}</span>
                  </div>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="version">{{ $tp('查看版本配置') }}</el-dropdown-item>
                      <el-dropdown-item command="history">{{ $tp('历史版本') }}</el-dropdown-item>
                      <el-dropdown-item command="delete" divided>
                        <span style="color: #F62E2E;">{{ $tp('删除') }}</span>
                      </el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </template>

              <!-- : -->
              <template v-else>
                <el-dropdown @command="(command) => handleMoreAction(command, scope.row)">
                  <div class="new_table_svg_group">
                    <oort-svg-icon width="14" height="14" name="table_more" class="new_table_svg_group_svg" />
                    <span>{{ $tp('更多') }}</span>
                  </div>
                  <template #dropdown>
                    <el-dropdown-menu>
                      <el-dropdown-item command="version">{{ $tp('查看版本配置') }}</el-dropdown-item>
                      <el-dropdown-item command="history">{{ $tp('历史版本') }}</el-dropdown-item>
                      <el-dropdown-item command="delete" divided>
                        <span style="color: #F62E2E;">{{ $tp('删除') }}</span>
                      </el-dropdown-item>
                    </el-dropdown-menu>
                  </template>
                </el-dropdown>
              </template>
            </div>
          </template>
        </el-table-column>
      </TableSelf>

      <div class="paginationBox flexRowAC">
        <el-pagination
          background
          :current-page="currentPage"
          :page-size="pageSize"
          :page-sizes="[5, 10, 20, 50]"
          layout="total, prev, pager, next, sizes"
          class="justifyAlign"
          :total="total"
          @size-change="handleSizeChange"
          @current-change="handleCurrentChange"
        />
      </div>
        </div>
      </div>
    </div>

    <!-- configuration -->
    <div v-if="showVersionConfig" class="version-config-view">
      <!--  -->
      <div class="content-header">
        <div class="breadcrumb">
          <span class="breadcrumb-item" @click="handleBackFromVersion">{{ $tp('算法训练') }}</span>
          <span class="breadcrumb-separator">></span>
          <span class="breadcrumb-item active">{{ $tp('查看版本配置') }}</span>
        </div>
      </div>

      <div class="version-config-container">
        <div class="version-content-block">
          <!-- info -->
                    <!-- Basic Info -->
          <div class="basic-info-section">
            <h3 class="section-title">{{ $tp('基础信息') }}</h3>
            <div class="info-grid">
              <div class="info-row">
                <div class="info-item">
                  <span class="info-label">{{ $tp('训练名称：') }}</span>
                  <span class="info-value">{{ currentVersionItem?.algorithmName || currentVersionItem?.originalData?.taskName || '-' }}</span>
                </div>
              </div>
              <div class="info-row">
                <div class="info-item">
                  <span class="info-label">{{ $tp('训练算法：') }}</span>
                  <span class="info-value">{{ currentVersionItem?.originalData?.algorithmName || currentVersionItem?.trainAlgorithm || '-' }}</span>
                </div>
                <div class="info-item">
                  <span class="info-label">{{ $tp('训练状态：') }}</span>
                  <span class="info-value">{{ getTrainStatusText(currentVersionItem?.trainStatus)}}</span>
                </div>
              </div>
            </div>
          </div>

          <!-- History Models -->
          <div class="data-details-section">
            <h3 class="section-title">{{ $tp('历史版本') }}</h3>
            <el-table
              :data="modelHistoryList"
              v-loading="modelHistoryLoading"
              class="history-table"
            >
              <el-table-column type="index" :label="$tp('序号')" width="70" />
              <el-table-column prop="modelName" :label="$tp('模型名称')" min-width="140" />
              <el-table-column prop="version" :label="$tp('版本')" width="80" />
              <el-table-column prop="modelFormatDesc" :label="$tp('格式')" width="90" />
              <el-table-column prop="statusDesc" :label="$tp('状态')" width="90" />
              <el-table-column prop="formattedAccuracy" label="Accuracy" width="110" />
              <el-table-column prop="modelPath" :label="$tp('模型路径')" min-width="220" show-overflow-tooltip />
              <el-table-column prop="description" :label="$tp('描述')" min-width="200" show-overflow-tooltip />
              <el-table-column prop="downloadCount" :label="$tp('下载次数')" width="110" />
              <el-table-column prop="createTime" :label="$tp('创建时间')" width="170" />
            </el-table>

            <div class="history-pagination">
              <el-pagination
                v-model:current-page="modelHistoryCurrentPage"
                v-model:page-size="modelHistoryPageSize"
                :page-sizes="[5, 10, 20, 50]"
                layout="total, sizes, prev, pager, next, jumper"
                :total="modelHistoryTotal"
                @size-change="handleHistorySizeChange"
                @current-change="handleHistoryCurrentChange"
              />
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- Validate model -->
    <div v-if="showValidationView" class="validation-view">
      <!--  -->
      <div class="content-header">
        <div class="breadcrumb">
          <span class="breadcrumb-item" @click="handleBackFromValidation">{{ $tp('算法训练') }}</span>
          <span class="breadcrumb-separator">></span>
          <span class="breadcrumb-item active">{{ $tp('校验模型') }}</span>
        </div>
      </div>

      <div class="validation-config-container">
        <div class="validation-content-block">
          <!-- model -->
          <div class="model-selection-section">
            <div class="model-info-inputs">
              <el-select
                v-model="validationModelName"
                class="model-name-select"
                :placeholder="$tp('选择模型')"
              >
                <el-option
                  v-for="item in modelNameOptions"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
              <el-select
                v-model="validationVersion"
                class="model-version-select"
                :placeholder="$tp('选择版本')"
              >
                <el-option
                  v-for="item in versionOptions"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
            </div>
          </div>

          <!-- and value configuration -->
          <div class="upload-threshold-section">
            <!--  -->
            <div class="image-upload-area">
              <div
                class="upload-area"
                @click="handleImageUpload"
                @drop="handleImageDrop"
                @dragover.prevent
                @dragenter.prevent
              >
                <div class="upload-icon">
                  <svg width="64" height="64" viewBox="0 0 64 64" fill="none">
                    <rect x="8" y="16" width="48" height="36" rx="4" stroke="#d9d9d9" stroke-width="2"/>
                    <circle cx="20" cy="28" r="4" stroke="#d9d9d9" stroke-width="2"/>
                    <path d="M40 44L32 36L24 44H40Z" stroke="#d9d9d9" stroke-width="2"/>
                  </svg>
                </div>
                <el-button type="primary" class="upload-btn"> {{ $tp('点击添加图片') }} </el-button>
                <div class="upload-tips">
                  <p class="drag-tip">{{ $tp('或拖拽图片至此处') }}</p>
                  <p class="format-tip">{{ $tp('图片类型为jpg、png、bmp、jpeg，图片大小限制在4M内') }}</p>
                </div>
              </div>
            </div>

            <!-- value configuration -->
            <div class="threshold-config-area">
              <div class="threshold-section">
                <div class="threshold-header">
                  <span class="threshold-label">{{ $tp('调整阈值') }}</span>
                  <span class="threshold-value">{{ confidenceThreshold }}</span>
                </div>
                <div class="threshold-slider">
                  <el-slider
                    v-model="confidenceThreshold"
                    :min="0"
                    :max="100"
                    :step="1"
                    show-stops
                  />
                </div>
                <div class="threshold-info">
                  <div class="threshold-tag">
                    <span class="tag-label">{{ $tp('预测标签') }}</span>
                  </div>
                  <div class="confidence-display"> {{ $tp('置信度>') }}{{ confidenceThreshold }}.00%
                  </div>
                </div>
              </div>

              <!--  -->
              <div class="prediction-result">
                <span class="no-result-text">{{ $tp('没有满足检测的目标结果') }}</span>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>

    <!-- trainingconfiguration -->
    <div v-if="showTrainingConfig" class="training-config-view">
      <!--  -->
      <div class="content-header">
        <div class="breadcrumb">
          <span class="breadcrumb-item" @click="handleBackToList">{{ $tp('算法训练') }}</span>
          <span class="breadcrumb-separator">></span>
          <span class="breadcrumb-item active">{{ $tp('训练') }}</span>
        </div>
      </div>

      <div class="training-config-container">
        <!-- configuration -->
        <div class="config-sidebar">
          <div class="config-section">
            <h3 class="section-title">{{ $tp('训练算力') }}</h3>
            <TrainingComputeSelector v-model="computeNodeId" :nodes="computeNodes" :disabled="isTraining || trainingSubmitting" :loading="computeNodesLoading" :node-label="computeLabel" @change="selectCompute" @reload="loadComputeNodes" />
            <div v-if="computeSelectionHint" class="config-tip" role="status">{{ computeSelectionHint }}</div>
            <el-button v-if="computeNodesError" link type="primary" :disabled="computeNodesLoading || trainingSubmitting || isTraining" @click="loadComputeNodes">{{ $tp('重新加载') }}</el-button>
            <div v-if="computeNodeId" class="config-tip">{{ $tp('使用已标注并划分的数据集，自动上传到所选实例；本期输出 PT 和类别文件。') }}</div>
            <div v-if="selectedSharedCompute" class="config-tip">{{ $tp('免费共享GPU按任务排队，本地与线上共用同一物理GPU队列；本轮模型和类别文件归档确认后释放资源。任务、日志和模型仅本人可访问。') }}</div>
            <template v-if="computeNodeId">
              <p>{{ $tp('起始模型') }}</p>
              <el-select v-model="cloudModelSource" :disabled="isTraining" class="config-select">
                <el-option :label="$tp('系统基础模型（新实例已预下载）')" value="preset" />
                <el-option :label="$tp(selectedSharedCompute ? '算法指定模型（须为本人共享池归档模型）' : '算法指定模型（必须已存入 MinIO）')" value="algorithm" />
              </el-select>
            </template>
            <el-button link type="primary" @click="goCompute('/compute-market')">{{ $tp('算力市场') }}</el-button>
            <el-button link type="primary" @click="goCompute('/compute-management')">{{ $tp('算力管理') }}</el-button>
          </div>
          <!-- training -->
          <div class="config-section">
            <h3 class="section-title">{{ $tp('训练方式') }}</h3>
            <div class="training-mode-tabs">
              <div
                class="mode-tab"
                :class="{ active: trainingMode === 'auto' }"
                @click="selectTrainingMode('auto')"
              > {{ $tp('默认配置') }} </div>
              <div
                class="mode-tab"
                :class="{ active: trainingMode === 'advanced' }"
                @click="selectTrainingMode('advanced')"
              > {{ $tp('自定义参数') }} </div>
            </div>
          </div>

          <!-- trainingconfiguration -->
          <div class="config-section">
            <h3 class="section-title">{{ $tp('训练配置') }}</h3>

            <!-- Export -->
<!--            <div class="config-item">-->
<!-- <label class="config-label">Export -->
<!--                <el-icon class="help-icon"><QuestionFilled /></el-icon>-->
<!--              </label>-->
<!--              <div class="radio-options">-->
<!-- <el-radio v-model="exportType" label=" Export model"> -->
<!-- Export model -->
<!--                  <el-icon class="help-icon"><QuestionFilled /></el-icon>-->
<!--                </el-radio>-->
<!-- <el-radio v-model="exportType" label="Export model and SDK"> -->
<!-- Export model and SDK -->
<!--                  <el-icon class="help-icon"><QuestionFilled /></el-icon>-->
<!--                </el-radio>-->
<!--              </div>-->
<!--            </div>-->

            <!-- algorithm -->
<!--            <div class="config-item">-->
<!-- <label class="config-label"> algorithm -->
<!--                <el-icon class="help-icon"><QuestionFilled /></el-icon>-->
<!--              </label>-->
<!--              <div class="algorithm-options">-->
<!-- <el-radio v-model="selectedAlgorithm" label=" "> -->
<!--  -->
<!--                  <el-icon class="help-icon"><QuestionFilled /></el-icon>-->
<!--                </el-radio>-->
<!-- <el-radio v-model="selectedAlgorithm" label=" "> -->
<!--  -->
<!--                  <el-icon class="help-icon"><QuestionFilled /></el-icon>-->
<!--                </el-radio>-->
<!-- <el-radio v-model="selectedAlgorithm" label=" "> -->
<!--  -->
<!--                  <el-icon class="help-icon"><QuestionFilled /></el-icon>-->
<!--                </el-radio>-->
<!--              </div>-->
<!--            </div>-->

            <div class="config-tip">{{ $tp('默认使用任务轮数、批大小 16、输入尺寸 640；自定义参数可调整实际训练配置。') }}</div>
            <div class="config-item">
              <label class="config-label">{{ $tp('训练轮数') }}</label>
              <el-input-number v-model="epochTotal" :min="1" :max="10000" :step="1" :disabled="trainingMode === 'auto' || isTraining" />
            </div>
            <div class="config-item">
              <label class="config-label">{{ $tp('批大小') }}</label>
              <el-input-number v-model="batchSize" :min="1" :max="256" :step="1" :disabled="trainingMode === 'auto' || isTraining" />
            </div>
            <div v-if="!isAudioTraining" class="config-item">
              <label class="config-label">{{ $tp('输入尺寸') }}</label>
              <el-select v-model="trainImgSize" :disabled="trainingMode === 'auto' || isTraining" class="config-select">
                <el-option v-for="size in [320, 416, 512, 640, 768, 960, 1280]" :key="size" :label="String(size)" :value="size" />
              </el-select>
            </div>

            <!-- training after to model -->
            <div class="config-item">
              <label class="config-label">{{ $tp('训练完成后保存到算法模型') }} <el-icon class="help-icon"><QuestionFilled /></el-icon>
              </label>
              <div class="publish-options">
                <el-radio v-model="autoPublish" label="yes" :disabled="isTraining">{{ $tp('是') }}</el-radio>
                <el-radio v-model="autoPublish" label="no" :disabled="isTraining">{{ $tp('否') }}</el-radio>
              </div>
            </div>
          </div>

          <div v-if="publicationState" class="config-section">
            <div role="status">{{ $tp('模型保存状态：') }}{{ $tp(publicationLabels[publicationState]) || publicationState }}</div>
            <el-button v-if="publicationState === 'FAILED'" @click="retryAutoPublication">{{ $tp('重试保存模型') }}</el-button>
          </div>
          <el-alert v-if="!trainingBackendReady" type="warning" :closable="false" :title="$tp('训练服务尚未就绪，请完成后端更新后重新打开配置页面。')" />

          <!-- dataset -->
          <div class="config-section">
            <h3 class="section-title">{{ $tp('添加数据集') }}</h3>

            <div class="config-item">
<!-- <label class="config-label"> annotation *</label> -->
              <el-button type="text" class="add-dataset-btn" @click="openDatasetSelector">
                <el-icon><Plus /></el-icon> {{ $tp('请选择') }} </el-button>

              <!-- dataset -->
              <div class="dataset-table" v-if="selectedDatasets.length > 0">
                <div class="dataset-header">
                  <span>{{ $tp('数据集') }}</span>
                  <span>{{ $tp('类型') }}</span>
                  <span>{{ $tp('进度') }}</span>
                  <span>{{ $tp('操作') }}</span>
                </div>
                <div
                  v-for="dataset in selectedDatasets"
                  :key="dataset.value"
                  class="dataset-row">
                  <span>{{ dataset.annotationName }}</span>
                  <span>{{ dataset.typeLabel }}</span>
                  <span>{{ dataset.progress }}% · {{ datasetStateLabel(dataset) }}</span>
                  <el-button
                    type="text"
                    class="remove-btn"
                    @click="removeDataset(dataset.value)"> {{ $tp('移除') }} </el-button>
                </div>
              </div>

              <!-- null / empty prompt / tip -->
              <div v-else class="empty-dataset-hint">
                <el-text type="info">{{ $tp('请点击上方"请选择"按钮添加数据集') }}</el-text>
              </div>
            </div>

            <!-- Custom -->
<!--            <div class="config-item">-->
<!--              <div class="switch-item">-->
<!-- <span class="switch-label">Custom -->
<!--                  <el-icon class="help-icon"><QuestionFilled /></el-icon>-->
<!--                </span>-->
<!--                -->
<!--              </div>-->
<!--              <el-switch v-model="customValidation" />-->
<!-- <label class="config-label"> </label> -->
<!--              <el-button type="text" class="add-dataset-btn">-->
<!--                <el-icon><Plus /></el-icon>-->
<!--  -->
<!--              </el-button>-->
<!-- <div class="config-hint"> and training full . to model, data </div> -->
<!--            </div>-->
<!--            <div class="switch-item">-->
<!-- <span class="switch-label">Custom -->
<!--                  <el-icon class="help-icon"><QuestionFilled /></el-icon>-->
<!--                </span>-->
<!--                -->
<!--            </div>-->
<!--              <el-switch v-model="customValidation" />-->
<!--            <div class="config-item">-->
<!-- <label class="config-label"> </label> -->
<!--              <el-button type="text" class="add-dataset-btn">-->
<!--                <el-icon><Plus /></el-icon>-->
<!--  -->
<!--              </el-button>-->
<!-- <div class="config-hint"> is training sub full </div> -->
<!--            </div>-->

<!-- &lt;!&ndash; data &ndash;&gt; -->
<!--            <div class="config-item">-->
<!-- <label class="config-label">data *</label> -->
<!--              <div class="strategy-options">-->
<!-- <el-radio v-model="dataStrategy" label="default"> configuration</el-radio> -->
<!-- <el-radio v-model="dataStrategy" label="manual"> configuration</el-radio> -->
<!--              </div>-->
<!--            </div>-->
          </div>

          <!-- training -->
          <!-- starttrainingbutton -->
          <div class="training-actions">
            <el-button
              type="primary"
              @click="handleStartTraining"
              class="start-training-btn"
              :disabled="!trainingBackendReady || computeNodesLoading || computeNodesError || !selectedCompute?.schedulable || selectedDatasets.length !== 1 || !isDatasetReady(selectedDatasets[0])"
              :loading="isTraining || trainingSubmitting"
            >
              {{ isTraining ? $tp('训练中...') : $tp('开始训练') }}
            </el-button>
            <el-button v-if="computeNodeId && isTraining && canStopTraining(currentTrainingItem)" @click="handleStopTraining(currentTrainingItem)">{{ $tp('请求停止') }}</el-button>
            <div v-if="selectedDatasets.length === 0" class="training-hint">
              <el-text type="warning" size="small">{{ $tp('请先选择数据集') }}</el-text>
            </div>
          </div>
        </div>

        <!-- SSH -->
        <div class="ssh-terminal-container">
          <div class="terminal-header">
            <h3 class="terminal-title">{{ $tp('训练日志') }}</h3>
            <div class="terminal-controls">
              <el-button size="small" @click="clearTerminal">{{ $tp('清空') }}</el-button>
            </div>
          </div>
          <div class="terminal-content" ref="terminalRef">
            <div class="terminal-output" v-html="terminalOutput"></div>
            <div class="terminal-input-line">
              <span class="terminal-prompt">{{ $tp('提示') }}</span>
              <div class="terminal-input disabled-hint">{{ $tp('终端仅展示后台日志，命令输入已关闭') }}</div>
            </div>
          </div>
        </div>
      </div>
    </div>

  <!-- to modeldialog -->
  <el-dialog
    v-model="showDeployDialog"
    :title="$tp('发布至模型仓库')"
    width="35%"
    :before-close="handleDeployCancel"
  >
    <el-form :model="deployForm" label-width="100px" style="max-width: 500px">
      <!-- model -->
      <el-form-item :label="$tp('模型名称')" required>
        <el-input
          v-model="deployForm.modelName"
          :placeholder="$tp('请输入')"
          style="width: 100%"
        />
      </el-form-item>

      <!-- model -->
      <el-form-item :label="$tp('模型类型')">
        <el-input
          v-model="deployForm.modelType"
          disabled
          style="width: 100%"
        />
      </el-form-item>

      <!--  -->
      <el-form-item :label="$tp('发布仓库')" required>
        <el-select
          v-model="deployForm.repository"
          :placeholder="$tp('选择仓库')"
          style="width: 100%"
          suffix-icon="ArrowRight"
        >
          <el-option
            v-for="item in repositoryOptions"
            :key="item.value"
            :label="item.label"
            :value="item.value"
          />
        </el-select>
      </el-form-item>

      <!-- model -->
      <el-form-item :label="$tp('模型版本')">
        <el-input
          v-model="deployForm.modelVersion"
          style="width: 100%"
        />
      </el-form-item>

      <!--  -->
      <el-form-item :label="$tp('版本描述')">
        <el-input
          v-model="deployForm.versionDescription"
          type="textarea"
          :rows="4"
          :placeholder="$tp('请输入...')"
          style="width: 100%"
        />
      </el-form-item>
    </el-form>

    <template #footer>
      <div class="dialog-footer">
        <el-button @click="handleDeployCancel" class="common_btn">{{ $tp('取消') }}</el-button>
        <el-button type="primary" @click="handleDeployConfirm" class="common_btn">{{ $tp('确认') }}</el-button>
      </div>
    </template>
  </el-dialog>



  <!-- Add trainingtaskdialog -->
  <el-dialog
    v-model="showAddDialog"
    :title="$tp('新增训练任务')"
    width="35%"
    :before-close="handleCloseDialog"
  >
    <el-form
      ref="addFormRef"
      :model="addForm"
      :rules="addFormRules"
      label-width="100px"
      label-position="left"
    >
      <el-form-item :label="$tp('任务名称')" prop="taskName" required>
        <el-input
          v-model="addForm.taskName"
          :placeholder="$tp('请输入任务名称')"
          clearable
        />
      </el-form-item>

      <el-form-item :label="$tp('选择算法')" prop="algorithmId" required>
        <el-select
          v-model="addForm.algorithmId"
          :placeholder="$tp('请选择算法')"
          style="width: 100%"
          :loading="algorithmLoading"
          filterable
          remote
          :remote-method="loadAlgorithmOptions"
          clearable>
          <el-option
            v-for="algorithm in algorithmOptions"
            :key="algorithm.value"
            :label="algorithm.label"
            :value="algorithm.value"
          >
            <div class="algorithm-option">
              <div class="algorithm-name">{{ algorithm.name }}</div>
              <div class="algorithm-meta">
                <span class="algorithm-version">{{ $tp('版本：') }}{{ algorithm.version || '-' }}</span>
                <span class="algorithm-type">{{ algorithm.type || $tp('算法') }}</span>
              </div>
            </div>
          </el-option>
        </el-select>
      </el-form-item>

      <el-form-item :label="$tp('选择数据集')" prop="datasetId" required>
        <el-select
          v-model="addForm.datasetId"
          :placeholder="$tp('请选择数据集')"
          style="width: 100%"
          :loading="datasetLoading"
          filterable
          clearable
        >
          <el-option
            v-for="dataset in datasetOptions"
            :key="dataset.value"
            :label="dataset.label"
            :value="dataset.value"
            :disabled="!isDatasetReady(dataset)"
          >
            <div class="dataset-option">
              <div class="dataset-name">{{ dataset.annotationName }}</div>
              <div class="dataset-info">
                <el-tag size="small" :type="getStatusTagType(dataset.status)">
                  {{ datasetStateLabel(dataset) }}
                </el-tag>
                <span class="dataset-type">{{ dataset.typeLabel }}</span>
                <span class="dataset-progress">{{ dataset.progress }}%</span>
              </div>
            </div>
          </el-option>
        </el-select>
        <el-button type="text" @click="goToGenerateDataset">{{ $tp('去生成数据集') }}</el-button>
      </el-form-item>

      <el-form-item :label="$tp('训练轮数')" prop="epochTotal" required>
        <el-input-number
          v-model="addForm.epochTotal"
          :min="1"
          :max="1000"
          :placeholder="$tp('请输入训练轮数')"
          style="width: 100%"
        />
      </el-form-item>

      <el-form-item :label="$tp('配置参数')" prop="configParams">
        <el-input
          v-model="addForm.configParams"
          type="textarea"
          :rows="4"
          :placeholder="$tp('请输入JSON格式的配置参数（可选）')"
          maxlength="500"
          show-word-limit
        />
      </el-form-item>

      <el-form-item :label="$tp('任务描述')" prop="description">
        <el-input
          v-model="addForm.description"
          type="textarea"
          :rows="3"
          :placeholder="$tp('请输入任务描述（可选）')"
          maxlength="200"
          show-word-limit
        />
      </el-form-item>
    </el-form>

    <template #footer>
      <div class="dialog-footer">
        <el-button @click="handleCloseDialog" class="common_btn">{{ $tp('取消') }}</el-button>
        <el-button type="primary" @click="handleConfirmAdd" class="common_btn">{{ $tp('确定') }}</el-button>
      </div>
    </template>
  </el-dialog>

  <!-- trainingtaskdialog -->
  <el-dialog
    v-model="showEditDialog"
    :title="$tp('编辑训练任务')"
    width="35%"
    :before-close="handleCloseEditDialog"
  >
    <el-form
      ref="editFormRef"
      :model="editForm"
      :rules="editFormRules"
      label-width="100px"
      label-position="left"
    >
      <el-form-item :label="$tp('任务名称')" prop="taskName" required>
        <el-input
          v-model="editForm.taskName"
          :placeholder="$tp('请输入任务名称')"
          clearable
        />
      </el-form-item>

      <el-form-item :label="$tp('选择算法')" prop="algorithmId" required>
        <el-select
          v-model="editForm.algorithmId"
          :placeholder="$tp('请选择算法')"
          style="width: 100%"
          :loading="algorithmLoading"
          filterable
          remote
          :remote-method="loadAlgorithmOptions"
          clearable
        >
          <el-option
            v-for="algorithm in algorithmOptions"
            :key="algorithm.value"
            :label="algorithm.label"
            :value="algorithm.value"
          >
            <div class="algorithm-option">
              <div class="algorithm-name">{{ algorithm.name }}</div>
              <div class="algorithm-meta">
                <span class="algorithm-version">{{ $tp('版本：') }}{{ algorithm.version || '-' }}</span>
                <span class="algorithm-type">{{ algorithm.type || $tp('算法') }}</span>
              </div>
            </div>
          </el-option>
        </el-select>
      </el-form-item>

      <el-form-item :label="$tp('选择数据集')" prop="datasetId" required>
        <el-select
          v-model="editForm.datasetId"
          :placeholder="$tp('请选择数据集')"
          style="width: 100%"
          :loading="datasetLoading"
          filterable
          clearable
        >
          <el-option
            v-for="dataset in datasetOptions"
            :key="dataset.value"
            :label="dataset.label"
            :value="dataset.value"
            :disabled="!isDatasetReady(dataset)"
          >
            <div class="dataset-option">
              <div class="dataset-name">{{ dataset.annotationName }}</div>
              <div class="dataset-info">
                <el-tag size="small" :type="getStatusTagType(dataset.status)">
                  {{ datasetStateLabel(dataset) }}
                </el-tag>
                <span class="dataset-type">{{ dataset.typeLabel }}</span>
                <span class="dataset-progress">{{ dataset.progress }}%</span>
              </div>
            </div>
          </el-option>
        </el-select>
      </el-form-item>

      <el-form-item :label="$tp('训练轮数')" prop="epochTotal" required>
        <el-input-number
          v-model="editForm.epochTotal"
          :min="1"
          :max="1000"
          :placeholder="$tp('请输入训练轮数')"
          style="width: 100%"
        />
      </el-form-item>

      <el-form-item :label="$tp('配置参数')" prop="configParams">
        <el-input
          v-model="editForm.configParams"
          type="textarea"
          :rows="4"
          :placeholder="$tp('请输入JSON格式的配置参数（可选）')"
          maxlength="500"
          show-word-limit
        />
      </el-form-item>

      <el-form-item :label="$tp('任务描述')" prop="description">
        <el-input
          v-model="editForm.description"
          type="textarea"
          :rows="3"
          :placeholder="$tp('请输入任务描述（可选）')"
          maxlength="200"
          show-word-limit
        />
      </el-form-item>
    </el-form>

    <template #footer>
      <div class="dialog-footer">
        <el-button @click="handleCloseEditDialog" class="common_btn">{{ $tp('取消') }}</el-button>
        <el-button type="primary" @click="handleConfirmEdit" class="common_btn">{{ $tp('确定') }}</el-button>
      </div>
    </template>
  </el-dialog>

  <!-- dataset dialog -->
  <el-dialog
    v-model="showDatasetSelector"
    :title="$tp('选择数据集')"
    width="45%"
    :before-close="handleCloseDatasetSelector"
  >
    <div class="dataset-selector-content">
      <p>{{ showAddDialog || showEditDialog ? $tp('请选择与算法类型一致的数据集，训练前需准备好标注和训练/验证集划分。') : $tp('请选择已标注并划分训练集、验证集的数据集。开始训练时，平台会自动生成训练数据包并传到所选算力实例，无需提前手动生成。') }}</p>
      <!--  -->
      <div class="dataset-search">
        <el-input
          v-model="datasetSearchKeyword"
          :placeholder="$tp('搜索数据集名称...')"
          :prefix-icon="Search"
          clearable
          @input="handleDatasetSearch"
        />
      </div>

      <!-- dataset -->
      <div class="dataset-list" v-loading="datasetLoading">
        <div
          v-for="dataset in filteredDatasetOptions"
          :key="dataset.value"
          class="dataset-item"
          :class="{ selected: selectedDatasetIds.includes(dataset.value), disabled: !isDatasetReady(dataset) }"
          @click="toggleDatasetSelection(dataset)"
        >
          <div class="dataset-checkbox">
            <el-checkbox
              :model-value="selectedDatasetIds.includes(dataset.value)"
              :disabled="!isDatasetReady(dataset)"
              @click.stop
              @change="toggleDatasetSelection(dataset)"
            />
          </div>
          <div class="dataset-content">
            <div class="dataset-header">
              <h4 class="dataset-name">{{ dataset.annotationName }}</h4>
              <el-tag size="small" :type="getStatusTagType(dataset.status)">
                {{ datasetStateLabel(dataset) }}
              </el-tag>
            </div>
            <div class="dataset-details">
              <span class="dataset-type">{{ dataset.typeLabel }}</span>
              <span class="dataset-progress">{{ $tp('进度:') }} {{ dataset.progress }}%</span>
              <span class="dataset-count">{{ dataset.annotatedCount }}/{{ dataset.totalCount }}</span>
              <el-button v-if="!isDatasetReady(dataset)" type="text" @click.stop="goToGenerateDataset"> {{ $tp('去准备训练数据') }} </el-button>
            </div>
          </div>
        </div>

        <!-- null / empty -->
        <div v-if="filteredDatasetOptions.length === 0 && !datasetLoading" class="empty-state">
          <el-empty :description="$tp('暂无数据集')" />
        </div>
      </div>
    </div>

    <template #footer>
      <div class="dialog-footer">
        <el-button @click="handleCloseDatasetSelector" class="common_btn">{{ $tp('取消') }}</el-button>
        <el-button type="primary" @click="handleConfirmDatasetSelection" class="common_btn"> {{ $tp('确定 (') }}{{ selectedDatasetIds.length }})
        </el-button>
      </div>
    </template>
  </el-dialog>
    </div>
  </div>
</template>

<script setup>
import { getTaskTypeLabel, isAudioAlgorithm, isAudioAnnotationType } from '@/utils/algorithmTaxonomy.mjs'
import { translatePhrase as uiText } from '@/i18n'

import {computed, h, nextTick, onMounted, onUnmounted, ref} from 'vue'
import {useRouter} from 'vue-router'
import { buildTrainingOptions } from '@/utils/trainingOptions'
import {ElMessage, ElMessageBox, ElRadio, ElRadioGroup} from 'element-plus'
import {Plus, QuestionFilled, Search} from '@element-plus/icons-vue'
import { clacPXToVW } from '@/utils/index'
import {
  batchDeleteTraining,
  convertModel,
  createTraining,
  deleteTraining,
  downloadTrainingModel,
  getTrainingTask,
  getTrainingLogs,
  getTrainingPage,
  getTrainingStatus,
  getTrainingPublication,
  retryTrainingPublication,
  stopTraining,
  updateTraining
} from '@/api/algorithmTraining.js'
import {createModel, getModelPage} from '@/api/algorithmModel.js'
import {getAlgorithmAnnotationPage, getAlgorithmAnnotationById} from '@/api/algorithmAnnotation.js'
import {getTrainingAlgorithmOptions} from '@/api/algorithmManagement.js'
import CollapseToggle from '@/components/CollapseToggle.vue'
import TrainingComputeSelector from './components/TrainingComputeSelector.vue'
import { listComputeSelection, startCloudTraining } from '@/api/compute'

// Import
import trainIcon from '@/assets/start-training@3x.png'
import selectDatasetIcon from '@/assets/select-dataset@3x.png'
import evaluateIcon from '@/assets/validation@3x.png'
import publishModelIcon from '@/assets/publish-model@3x.png'
import { captureComputeIdentity } from '@/utils/computeIdentityRequest'
import { getLocalSessionToken } from '@/utils/request'
import SHA256 from 'crypto-js/sha256'
import { requireComputePlatformAuthorization, isComputeAuthorizationCurrent, bindComputeDraftToActor, canRestoreComputeDraft } from '@/utils/computePlatformAuth'

// form
const router = useRouter()
const normalizeComputeNodeId = value => typeof value === 'string' && /^(?:\d+|-[1-9]\d*)$/.test(value) ? value : Number.isSafeInteger(value) && value !== 0 ? String(value) : ''
const computeNodeId = ref('')
const cloudModelSource = ref('preset')
const computeNodes = ref([])
const computeNodesLoading = ref(false)
const computeNodesError = ref(false)
const trainingSubmitting = ref(false)
let computeRequestGeneration = 0
let trainingConfigGeneration = 0
let trainingSubmitGeneration = 0
const selectedCompute = computed(() => computeNodes.value.find(node => String(node.id) === computeNodeId.value))
const selectedSharedCompute = computed(() => selectedCompute.value?.schedulingMode === 'SHARED_GPU_QUEUE')
const computeSelectionHint = computed(() => {
  if (computeNodesLoading.value) return uiText('正在加载 GPU 设备')
  if (computeNodesError.value) return uiText('GPU 设备加载失败，请重新加载后再试')
  if (computeNodeId.value && !selectedCompute.value) return uiText('原选 GPU 设备已不可用或无权访问，请重新选择')
  if (!computeNodes.value.length) return uiText('暂无可用 GPU 设备，请前往算力市场或算力管理查看')
  if (!computeNodeId.value) return uiText('请选择实际 GPU 设备后开始训练')
  if (!selectedCompute.value?.schedulable) return uiText('所选 GPU 设备尚不可训练，请检查状态或选择其他设备')
  return ''
})
const isCloudTrainingRow = row => {
  try {
    const value = row?.originalData?.configParams
    return !!(typeof value === 'string' ? JSON.parse(value) : value)?.cloudJobId
  } catch { return false }
}
const loadComputeNodes = async () => {
  const generation = ++computeRequestGeneration
  const identity = captureComputeIdentity()
  const current = () => {
    try {
      identity.assertCurrent()
      return generation === computeRequestGeneration
    } catch { return false }
  }
  let updated = false
  const applySnapshot = response => {
    if (!current()) return false
    if (!Array.isArray(response.data)) throw new Error('Invalid GPU selection response')
    computeNodes.value = response.data
    computeNodesError.value = false
    return true
  }
  computeNodesLoading.value = true
  computeNodesError.value = false
  try {
    const response = await listComputeSelection(response => {
      if (applySnapshot(response)) updated = true
    })
    return updated ? current() : applySnapshot(response)
  } catch {
    if (!current()) return false
    computeNodes.value = []
    computeNodesError.value = true
    return false
  } finally {
    if (current()) computeNodesLoading.value = false
  }
}
const computeClaimLabels = { FREE: '空闲，请先占用整实例', MINE: '我的占用', OTHER: '他人占用', ISOLATED: '隔离' }
const computeLabel = node => {
  // Presentation only: keep the stored name and submission ID unchanged.
  const name = String(node.name || node.gpuModel || node.id).replace(/^免费\s*/, '')
  const model = String(node.gpuModel || '').trim()
  const namedModel = [...name.matchAll(/[（(]([^）)]+)[）)]/g)].some(([, part]) => model.toLowerCase().includes(part.toLowerCase()))
  const parts = [name]
  if (model && !name.includes(model) && !namedModel) parts.push(model)
  parts.push(`GPU ${node.gpuIndex}`)
  if (node.requiresClaim) parts.push(uiText(computeClaimLabels[node.claimState] || '隔离'))
  if (node.stopped) parts.push(uiText(node.schedulingMode === 'SHARED_GPU_QUEUE' ? '请管理员检查共享环境' : '已关机，请先开机'))
  else if (node.billingType === 'POINTS') parts.push(uiText(node.schedulable ? '付费实例运行中' : '请先完成付费开机与环境检查'))
  else if (!node.schedulable && !node.canClaim) parts.push(uiText('暂不可训练'))
  return parts.join(' · ')
}
const computeDraftKey = 'vls-training-compute-return'
const saveComputeDraft = () => {
  sessionStorage.setItem(computeDraftKey, JSON.stringify({ session: SHA256(getLocalSessionToken() || '').toString(), savedAt: Date.now(), task: currentTrainingItem.value, computeNodeId: computeNodeId.value, cloudModelSource: cloudModelSource.value,
    epochTotal: epochTotal.value, batchSize: batchSize.value, trainImgSize: trainImgSize.value, trainingMode: trainingMode.value,
    autoPublish: autoPublish.value, selectedDatasets: selectedDatasets.value, selectedDatasetIds: selectedDatasetIds.value,
    dataStrategy: dataStrategy.value, resolution: resolution.value, epochMode: epochMode.value, customValidation: customValidation.value }))
}
const goCompute = path => { saveComputeDraft(); router.push({ path, query: { returnTo: 'training', nodeId: computeNodeId.value } }) }
const selectCompute = async id => {
  const identity = captureComputeIdentity()
  const generation = trainingConfigGeneration
  const node = computeNodes.value.find(n => String(n.id) === String(id))
  const stillSelected = () => {
    try {
      identity.assertCurrent()
      return generation === trainingConfigGeneration && computeNodeId.value === String(id) && showTrainingConfig.value
    } catch { return false }
  }
  if (node?.requiresClaim && node.claimState !== 'MINE') {
    try { await ElMessageBox.confirm(uiText('请先到算力市场占用整实例。当前训练配置将保留。'), uiText('整实例占用')) } catch { return }
    if (stillSelected()) goCompute('/compute-market'); return
  }
  if (!node?.stopped) return
  try { await ElMessageBox.confirm(uiText(node.schedulingMode === 'SHARED_GPU_QUEUE' ? '共享GPU尚未就绪，请管理员检查环境。当前训练配置将保留。' : '此实例已关机，请先前往算力市场开机。当前训练配置将保留。'), uiText('算力未就绪')) } catch { return }
  if (stillSelected()) goCompute(node.scope === 'PLATFORM' ? '/compute-market' : '/compute-management')
}
const hasGeneratedDataset = dataset => typeof dataset?.datasetPath === 'string' && !!dataset.datasetPath.trim()
const isDatasetReady = dataset => Number(dataset?.annotatedCount || 0) > 0
const datasetStateLabel = dataset => hasGeneratedDataset(dataset) ? uiText('训练数据已生成') : Number(dataset?.annotatedCount || 0) > 0 ? uiText('已有标注') : uiText('尚未标注')
const goToGenerateDataset = () => router.push('/algorithm-standard')

const searchForm = ref({
  trainName: '',
  dateRange: []
})

// tabledata
const tableData = ref([])
const loading = ref(false)

// related
const currentPage = ref(1)
const pageSize = ref(5)
const total = ref(0)

// current data
const currentPageData = computed(() => {
  return tableData.value
})

// in
const selectedRow = ref(null)
const selectedRows = ref([])

// trainingconfiguration control
const showTrainingConfig = ref(false)
const currentTrainingItem = ref(null)

// configuration control
const showVersionConfig = ref(false)
const currentVersionItem = ref(null)
const modelHistoryList = ref([])
const modelHistoryLoading = ref(false)
const modelHistoryCurrentPage = ref(1)
const modelHistoryPageSize = ref(10)
const modelHistoryTotal = ref(0)
const historyTrainingId = ref(null)

// Validate model control
const showValidationView = ref(false)
const currentValidationItem = ref(null)

// control - already , dialog

// to modeldialog control
const showDeployDialog = ref(false)
const currentDeployItem = ref(null)

// to modelformdata
const deployForm = ref({
  modelName: '',
  modelType: '物体检测',
  repository: '',
  versionDescription: ''
})

// Validate relateddata
const validationModelName = ref('螺丝螺母识别')
const validationVersion = ref('V1')
const confidenceThreshold = ref(30)
const uploadedImage = ref(null)
const detectionResults = ref([])

// item data
const modelNameOptions = ref([
  { label: '螺丝螺母识别', value: '螺丝螺母识别' },
  { label: '螺栓检测模型', value: '螺栓检测模型' },
  { label: '工件识别模型', value: '工件识别模型' }
])

// Add dialogrelated
const showAddDialog = ref(false)
const addFormRef = ref(null)
const addForm = ref({
  taskName: '',
  algorithmId: '',
  datasetId: '',
  epochTotal: 10,
  configParams: '',
  description: ''
})

// dialogrelated
const showEditDialog = ref(false)
const editFormRef = ref(null)
const editForm = ref({
  taskName: '',
  algorithmId: '',
  datasetId: '',
  epochTotal: 10,
  configParams: '',
  description: ''
})
const editingTrainingItem = ref(null)

// SSH relateddata
const sshConnected = ref(true)
const terminalOutput = ref('')
const currentCommand = ref('')
const terminalRef = ref(null)
const logPollingTimer = ref(null)
const statusPollingTimer = ref(null)
const conversionPollingTimer = ref(null)
const finalizingTrainingTasks = new Set()
const MODEL_CONVERSION_MAX_POLLS = 900
const lastLogContent = ref('')
const lastLogCount = ref(0)
const lastModelPath = ref('')
const lastLogPath = ref('')

// form
const addFormRules = {
  taskName: [
    { required: true, message: '请输入任务名称', trigger: 'blur' },
    { min: 2, max: 50, message: '长度在 2 到 50 个字符', trigger: 'blur' }
  ],
  algorithmId: [
    { required: true, message: '请选择算法', trigger: 'change' }
  ],
  datasetId: [
    { required: true, message: '请选择数据集', trigger: 'change' }
  ],
  epochTotal: [
    { required: true, message: '请输入训练轮数', trigger: 'blur' },
    { type: 'number', min: 1, max: 1000, message: '训练轮数在 1 到 1000 之间', trigger: 'blur' }
  ]
}

const editFormRules = {
  taskName: [
    { required: true, message: '请输入任务名称', trigger: 'blur' },
    { min: 2, max: 50, message: '长度在 2 到 50 个字符', trigger: 'blur' }
  ],
  algorithmId: [
    { required: true, message: '请选择算法', trigger: 'change' }
  ],
  datasetId: [
    { required: true, message: '请选择数据集', trigger: 'change' }
  ],
  epochTotal: [
    { required: true, message: '请输入训练轮数', trigger: 'blur' },
    { type: 'number', min: 1, max: 1000, message: '训练轮数在 1 到 1000 之间', trigger: 'blur' }
  ]
}

const versionOptions = ref([
  { label: 'V1', value: 'V1' },
  { label: 'V2', value: 'V2' },
  { label: 'V3', value: 'V3' }
])

// item data
const repositoryOptions = ref([
  { label: '私有仓库', value: 'private' },
  { label: '公共仓库', value: 'public' },
  { label: '项目仓库', value: 'project' }
])

// trainingconfigurationrelateddata
const trainingMode = ref('auto')
const publicationState = ref('')
const trainingBackendReady = ref(false)
let publicationTimer = null
const publicationLabels = { PENDING: '等待训练产物就绪，后台自动保存', COMPLETED: '已保存', FAILED: '保存失败，可重试', DISABLED: '未启用' }
const resolution = ref('auto')
const epochMode = ref('auto')
const autoPublish = ref('yes')
const refreshPublication = async (taskId) => {
  const response = await getTrainingPublication(taskId)
  if (String(currentTrainingItem.value?.originalData?.id ?? currentTrainingItem.value?.id) === String(taskId)) {
    trainingBackendReady.value = true
    publicationState.value = response.data?.publication_state || 'DISABLED'
    if (publicationState.value !== 'PENDING') {
      clearTimeout(publicationTimer)
      publicationTimer = null
    } else {
      clearTimeout(publicationTimer)
      publicationTimer = setTimeout(() => refreshPublication(taskId).catch(() => {}), 10000)
    }
  }
}
const retryAutoPublication = async () => {
  const taskId = currentTrainingItem.value?.originalData?.id ?? currentTrainingItem.value?.id
  await retryTrainingPublication(taskId)
  await refreshPublication(taskId)
  ElMessage.success(uiText('已提交后台重试'))
}
const customValidation = ref(true)
const dataStrategy = ref('default')

// training item /
const TRAIN_TYPE_OPTIONS = [
  { label: '目标检测算法', value: 'detect' },
  { label: '实例分割算法', value: 'segment' },
  { label: '图像分类算法', value: 'classify' },
  { label: '语义分割算法', value: 'semanticSeg' },
  { label: '关键点检测算法', value: 'pose' },
  { label: '旋转目标检测算法', value: 'obb' }
]

const TRAIN_TYPE_LABELS = {
  detect: '目标检测算法',
  segment: '实例分割算法',
  classify: '图像分类算法',
  semanticSeg: '语义分割算法',
  pose: '关键点检测算法',
  obb: '旋转目标检测算法'
}

//
const isIntroExpanded = ref(true)

// trainingconfigurationparameter
const epochTotal = ref(10)
const batchSize = ref(16)
const trainImgSize = ref(640)
const isAudioTraining = computed(() => {
  const ds = selectedDatasets.value[0]
  if (ds && isAudioAnnotationType(ds.annotationType)) return true
  const task = currentTrainingItem.value?.originalData || currentTrainingItem.value
  const algo = algorithmOptions.value.find(item => String(item.value) === String(task?.algorithmId))
  return isAudioAlgorithm(algo) || isAudioAnnotationType(task?.annotationType)
})

// Get
const getStatusType = (status) => {
  switch (status) {
    case 'completed':
      return 'success'
    case 'training':
      return 'warning'
    case 'pending':
      return 'info'
    case 'failed':
      return 'danger'
    default:
      return 'info'
  }
}

// Get
const getStatusClass = (status) => {
  switch (status) {
    case 'completed':
      return 'status-success'
    case 'training':
      return 'status-warning'
    case 'pending':
      return 'status-info'
    case 'failed':
      return 'status-danger'
    default:
      return 'status-info'
  }
}

// eventProcess
const handleAdd = async () => {
  showAddDialog.value = true
  // form
  addForm.value = {
    taskName: '',
    algorithmId: '',
    datasetId: '',
    epochTotal: 10,
    configParams: '',
    description: ''
  }
  // Load algorithm and dataset item
  await Promise.all([loadAlgorithmOptions(), loadDatasetOptions()])
}

const handleConfirmAdd = async () => {
  if (!addFormRef.value) return
  const valid = await addFormRef.value.validate().catch(() => false)
  if (!valid) return
  try {
    let parsedConfig = null
    if (addForm.value.configParams) {
      try {
        parsedConfig = JSON.parse(addForm.value.configParams)
      } catch (e) {
        ElMessage.error(uiText('配置参数需为合法的 JSON 格式'))
        return
      }
    }

    const formData = {
      taskName: addForm.value.taskName,
      algorithmId: String(addForm.value.algorithmId),
      datasetId: addForm.value.datasetId ? String(addForm.value.datasetId) : null,
      epochTotal: addForm.value.epochTotal,
      configParams: parsedConfig === null ? null : JSON.stringify(parsedConfig),
      description: addForm.value.description
    }

    await createTraining(formData)
    ElMessage.success(uiText('训练任务创建成功'))
    showAddDialog.value = false
    selectedRows.value = []
    addFormRef.value.resetFields()
    loadTrainingData()
  } catch (error) {
    console.error('新增训练任务失败:', error)
    ElMessage.error(uiText('新增训练任务失败：') + (error?.message || uiText('未知错误')))
  }
}

const handleEdit = () => {
  if (selectedRows.value.length === 1) {
    const training = selectedRows.value[0]
    handleEditRow(training)
  }
}

const handleDelete = async () => {
  if (selectedRows.value.length === 0) {
    ElMessage.warning(uiText('请选择要删除的训练任务'))
    return
  }

  try {
    if (selectedRows.value.length === 1) {
      await ElMessageBox.confirm(uiText('确认要删除训练任务"{value0}"吗？', { value0: selectedRows.value[0].algorithmName }), uiText('确认删除'), {
        type: 'warning'
      })
      await deleteTraining(selectedRows.value[0].originalData.id)
      ElMessage.success(uiText('删除成功'))
    } else {
      await ElMessageBox.confirm(uiText('确认要批量删除{value0}个训练任务吗？', { value0: selectedRows.value.length }), uiText('确认批量删除'), {
        type: 'warning'
      })
      const ids = selectedRows.value.map(row => row.originalData.id)
      await batchDeleteTraining(ids)
      ElMessage.success(uiText('批量删除{value0}个任务成功', { value0: selectedRows.value.length }))
    }

    selectedRows.value = []
    loadTrainingData()
  } catch (error) {
    if (error !== 'cancel') {
      ElMessage.error(uiText('删除失败：') + error.message)
    }
  }
}

const handleSelectionChange = (selection) => {
  selectedRows.value = selection
}

const handleRowClick = (row) => {
  selectedRow.value = row
}

const handleTrain = async (row) => {
  publicationState.value = ''
  trainingMode.value = 'auto'
  currentTrainingItem.value = row
  stopAllPolling()
  lastLogCount.value = 0
  lastLogContent.value = ''
  lastModelPath.value = ''
  lastLogPath.value = ''
  terminalOutput.value = ''

  // null / empty dataset - new training from null / empty configurationstart
  selectedDatasets.value = []
  selectedDatasetIds.value = []

  // trainingconfiguration to value
  dataStrategy.value = 'default'
  resolution.value = 'auto'
  epochMode.value = 'auto'
  autoPublish.value = 'yes'
  customValidation.value = true
  epochTotal.value = row?.originalData?.epochTotal
  batchSize.value = row?.originalData?.batchSize || 16
  trainImgSize.value = row?.originalData?.imgSize || 640

  showTrainingConfig.value = true
  await restoreTrainingConfig(row.originalData || row)
  if (currentTrainingItem.value !== row) return
  await refreshPublication(row.originalData?.id || row.id).catch(() => {})
  if (currentTrainingItem.value !== row) return

  // already in training in task, startlog/
  const taskId = row.originalData?.id || row.id
  const rawStatus = row.originalData?.trainStatus || row.trainStatus
  if (rawStatus === 'training' || rawStatus === '训练中') {
    startPollingForTask(taskId, true)
  }
}

// algorithmconfiguration、task and history training Parse PT model .
const resolveBaseModelPath = (algorithm, trainingData) => {
  const candidates = [
    algorithm?.ptModelFilePath,
    trainingData?.targetModel,
    trainingData?.ptModelFilePath,
    trainingData?.modelPath,
    trainingData?.modelOutputPath
  ]
  const matchedPath = candidates.find(path => typeof path === 'string' && path.trim())
  return matchedPath?.trim() || ''
}

// Validate current task and dataset, Build after starttraininginterface parameter.
const buildTrainingPayload = async () => {
  if (!currentTrainingItem.value) {
    throw new Error('请先选择训练任务')
  }
  if (selectedDatasets.value.length !== 1) {
    throw new Error(uiText('请选择一个数据集'))
  }
  const dataset = selectedDatasets.value[0]
  const trainingData = currentTrainingItem.value.originalData || currentTrainingItem.value
  const taskId = trainingData.id || currentTrainingItem.value.id
  if (!taskId) {
    throw new Error('无法获取训练任务 ID')
  }
  if (!isDatasetReady(dataset)) {
    throw new Error(uiText('请先准备好数据标注和训练/验证集划分'))
  }
  // Annotation changes invalidate the generated path; do not start from a stale selection.
  const latestDataset = await getAlgorithmAnnotationById(dataset.value)
  if (latestDataset.code !== 200 || !latestDataset.data) {
    throw new Error('无法核对数据集状态，请刷新后重试')
  }
  dataset.datasetPath = latestDataset.data.datasetPath
  dataset.annotatedCount = latestDataset.data.annotatedCount
  if (!isDatasetReady(dataset)) {
    throw new Error(uiText('数据集标注状态已变化，请核对标注和训练/验证集划分'))
  }

  if (!algorithmOptions.value.length) {
    await loadAlgorithmOptions()
  }
  const algorithmId = trainingData.algorithmId ?? currentTrainingItem.value.algorithmId
  const algorithm = algorithmOptions.value.find(
    item => String(item.value) === String(algorithmId)
  )
  const modelFilePath = resolveBaseModelPath(algorithm, trainingData)
  const trainType = trainingData.trainType || algorithm?.type || 'detect'
  const options = buildTrainingOptions({ mode: trainingMode.value, epochs: epochTotal.value, batchSize: batchSize.value, imgSize: trainImgSize.value, autoPublish: autoPublish.value })

  return {
    taskId,
    dataset,
    modelFilePath,
    trainType,
    params: {
      datasetId: String(dataset.value),
      ...options
    }
  }
}

// starttraining
const handleStartTraining = async () => {
  if (isTraining.value || trainingSubmitting.value) return
  if (!trainingBackendReady.value) { ElMessage.warning(uiText('训练服务尚未就绪，请更新后端后重试')); return }
  if (!computeNodeId.value) { ElMessage.warning(uiText('请选择实际 GPU 设备后开始训练')); return }
  const identity = captureComputeIdentity()
  const generation = trainingConfigGeneration
  const submission = ++trainingSubmitGeneration
  const item = currentTrainingItem.value
  const nodeId = computeNodeId.value
  const modelSource = cloudModelSource.value
  const configuration = () => JSON.stringify([selectedDatasetIds.value, trainingMode.value, epochTotal.value, batchSize.value, trainImgSize.value, autoPublish.value])
  const originalConfiguration = configuration()
  const assertCurrent = () => {
    identity.assertCurrent()
    if (generation !== trainingConfigGeneration || item !== currentTrainingItem.value || !showTrainingConfig.value || nodeId !== computeNodeId.value || modelSource !== cloudModelSource.value || originalConfiguration !== configuration()) {
      throw new Error(uiText('训练配置已变化，请核对后重新开始'))
    }
  }
  const refreshResource = async () => {
    const loaded = await loadComputeNodes()
    assertCurrent()
    if (!loaded) throw new Error(uiText('GPU 设备加载失败，请重新加载后再试'))
    const resource = computeNodes.value.find(node => String(node.id) === nodeId)
    if (!resource) throw new Error(uiText('原选 GPU 设备已不可用或无权访问，请重新选择'))
    return resource
  }
  trainingSubmitting.value = true
  let submitted = false
  try {
    let platformProof
    let resource = await refreshResource()
    if (resource.requiresClaim && resource.billingType !== 'POINTS') {
      platformProof = await requireComputePlatformAuthorization(context => { saveComputeDraft(); bindComputeDraftToActor(context) })
      assertCurrent()
      if (!platformProof) return
      resource = await refreshResource()
    }
    if (resource.billingType === 'POINTS') {
      platformProof = await requireComputePlatformAuthorization(context => { saveComputeDraft(); bindComputeDraftToActor(context) })
      assertCurrent()
      if (!platformProof) return
      resource = await refreshResource()
      if (!resource.paidAdmissionEnabled || !resource.schedulable) throw new Error(uiText('请先在算力市场完成本次付费开机与环境检查'))
    }
    if (!resource.schedulable) throw new Error(uiText('所选算力状态已变化或检查已过期，请刷新并检查后重试'))
    const original = currentTrainingItem.value?.originalData
    if (original?.modelOutputPath) {
      await ElMessageBox.confirm(uiText('该任务已有训练结果。重新训练会更新任务状态和产物路径，已保存到算法模型的记录保留。确认重新训练？'), uiText('重新训练'), { type: 'warning' })
      assertCurrent()
    }
    stopAllPolling()
    lastModelPath.value = ''
    lastLogPath.value = ''
    const { taskId, params } = await buildTrainingPayload()
    assertCurrent()
    // Recheck after dataset loading and confirmations; never replace the selected node.
    resource = await refreshResource()
    if (!resource.schedulable || resource.billingType === 'POINTS' && !resource.paidAdmissionEnabled) throw new Error(uiText('所选算力状态已变化或检查已过期，请刷新并检查后重试'))

    appendLogLines(`[INFO] 准备启动训练任务 #${taskId}`)
    // appendLogLines(`[INFO] dataset: ${dataset.annotationName || dataset.label || params.datasetPath}`)
    appendLogLines('[INFO] 将固定本轮数据集版本并上传到所选算力实例')
    appendLogLines('[INFO] 正在向后端提交训练请求...')

    if (platformProof && !isComputeAuthorizationCurrent(platformProof)) throw new Error(uiText('登录账户已变化，请重新选择操作'))
    await startCloudTraining(taskId, { ...params, nodeId, modelSource }, platformProof?.platformToken)
    submitted = true
    assertCurrent()
    isTraining.value = true
    await refreshPublication(taskId).catch(() => {})
    assertCurrent()

    appendLogLines('[INFO] 训练请求已入队，等待GPU调度；开始监听日志与状态...')
    startPollingForTask(taskId, false)
    await loadTrainingData()
  } catch (error) {
    if (generation !== trainingConfigGeneration || item !== currentTrainingItem.value) return
    if (error === 'cancel' || error === 'close') return
    console.error('启动训练失败:', error)
    appendLogLines(`[ERROR] 训练启动失败: ${error?.message || error}`)
    ElMessage.error(uiText('训练启动失败：') + (error?.message || uiText('未知错误')))
    if (!submitted) isTraining.value = false
  } finally {
    if (submission === trainingSubmitGeneration) trainingSubmitting.value = false
  }
}

//
const handleBackToList = () => {
  trainingConfigGeneration++
  trainingSubmitGeneration++
  trainingSubmitting.value = false
  stopAllPolling()
  isTraining.value = false
  showTrainingConfig.value = false
  currentTrainingItem.value = null
  selectedDatasets.value = []
  selectedDatasetIds.value = []
  terminalOutput.value = ''
  loadTrainingData()
}

const handleStopTraining = async (row) => {
  try {
    await ElMessageBox.confirm(uiText('确认要终止训练任务"{value0}"吗？', { value0: row.algorithmName }), uiText('确认终止'), {
      type: 'warning'
    })

    if (!canStopTraining(row)) return
    const result = await stopTraining(row.originalData.id)
    if (result.data === 'stop_requested') {
      stoppingTrainingIds.value.add(row.id)
      ElMessage.info(uiText('停止请求已提交，等待实例确认'))
      appendLogLines('[INFO] 等待实例确认停止，当前任务状态将由后台更新')
      await loadTrainingData()
      return
    }
    ElMessage.success(uiText('训练任务已终止'))
    appendLogLines('[INFO] 训练已停止')
    stopAllPolling()
    isTraining.value = false
    await loadTrainingData()
  } catch (error) {
    if (error !== 'cancel') {
      ElMessage.error(uiText('终止训练失败：') + error.message)
    }
  }
}

const handleEditRow = async (row) => {
  editingTrainingItem.value = row
  editForm.value = {
    taskName: row.algorithmName,
    trainType: row.trainType,
    algorithmId: row.originalData.algorithmId || '',
    datasetId: row.originalData.datasetId || '',
    epochTotal: row.originalData.epochTotal,
    configParams: typeof row.originalData.configParams === 'string'
      ? row.originalData.configParams : JSON.stringify(row.originalData.configParams, null, 2) || '',
    description: row.originalData.description || ''
  }
  showEditDialog.value = true
  // Load algorithm and dataset item
  await Promise.all([loadAlgorithmOptions(), loadDatasetOptions()])
}

const handleDeleteRow = async (row) => {
  try {
    await ElMessageBox.confirm(uiText('确认要删除训练任务"{value0}"吗？', { value0: row.algorithmName }), uiText('确认删除'), {
      type: 'warning'
    })

    await deleteTraining(row.originalData.id)
    ElMessage.success(uiText('训练任务已删除'))
    loadTrainingData()
  } catch (error) {
    if (error !== 'cancel') {
      ElMessage.error(uiText('删除训练任务失败：') + error.message)
    }
  }
}

const resolveHistoryTrainingId = (item) => item?.originalData?.id ?? item?.id

const normalizeHistoryRecord = (record) => {
  const data = record || {}
  const accuracyValue = data.formattedAccuracy
  const fallbackAccuracy = data.accuracy !== undefined && data.accuracy !== null
    ? `${Number(data.accuracy).toFixed(2)}%`
    : '-'

  return {
    ...data,
    modelName: data.modelName || data.name || '-',
    version: data.version ?? '-',
    modelFormatDesc: data.modelFormatDesc || data.modelFormat || '-',
    statusDesc: data.statusDesc || data.status || '-',
    formattedAccuracy: accuracyValue || fallbackAccuracy,
    modelPath: data.modelPath || '-',
    description: data.description || '-',
    downloadCount: data.downloadCount ?? 0,
    deployCount: data.deployCount ?? 0,
    createTime: data.createTime || '-',
    updatedTime: data.updatedTime || '-'
  }
}

const loadModelHistory = async (trainingId) => {
  const resolvedTrainingId = trainingId ?? historyTrainingId.value
  if (!resolvedTrainingId) {
    modelHistoryList.value = []
    modelHistoryTotal.value = 0
    return
  }

  historyTrainingId.value = resolvedTrainingId
  modelHistoryLoading.value = true
  try {
    const response = await getModelPage({
      current: modelHistoryCurrentPage.value,
      size: modelHistoryPageSize.value,
      trainingId: resolvedTrainingId
    })

    if (response?.code === 200) {
      const records = response?.data?.records || []
      modelHistoryList.value = records.map(normalizeHistoryRecord)
      modelHistoryTotal.value = response?.data?.total || 0
    } else {
      modelHistoryList.value = []
      modelHistoryTotal.value = 0
      ElMessage.error(response?.message || 'Failed to load history')
    }
  } catch (error) {
    console.error('Failed to load model history:', error)
    modelHistoryList.value = []
    modelHistoryTotal.value = 0
    ElMessage.error('Failed to load history')
  } finally {
    modelHistoryLoading.value = false
  }
}

const openHistoryView = async (item) => {
  currentVersionItem.value = item
  showVersionConfig.value = true
  modelHistoryCurrentPage.value = 1

  const trainingId = resolveHistoryTrainingId(item)
  await loadModelHistory(trainingId)
}

const handleHistorySizeChange = (size) => {
  modelHistoryPageSize.value = size
  modelHistoryCurrentPage.value = 1
  loadModelHistory()
}

const handleHistoryCurrentChange = (page) => {
  modelHistoryCurrentPage.value = page
  loadModelHistory()
}

const handleMoreAction = async (command, data) => {
  switch (command) {
    case 'deploy':
      currentDeployItem.value = data
      deployForm.value.modelName = data.algorithmName || ''
      showDeployDialog.value = true
      break
    case 'validate':
      currentValidationItem.value = data
      showValidationView.value = true
      break
    case 'history':
      await openHistoryView(data)
      break
    case 'version':
      await openHistoryView(data)
      break
    case 'delete':
      handleDeleteTraining(data)
      break
  }
}

// model
const promptDownloadModelType = async (row) => {
  const modelData = row?.originalData || row || {}
  const modelTypes = [
    { type: 'pt', path: modelData.modelOutputPath },
    ...(String(modelData.modelOutputPath || '').startsWith('cloud-training/') ? [{ type: 'classes', label: '类别 YAML', path: modelData.modelOutputPath }] : []),
    {
      type: 'onnx',
      path: modelData.onnxModelOutputPath,
      status: modelData.onnxConversionStatus,
      error: modelData.onnxConversionError
    },
    { type: 'rknn', path: modelData.rknnModelOutputPath },
    { type: 'int8-rknn', path: modelData.int8RknnModelOutputPath },
    {
      type: 'om',
      path: modelData.omModelOutputPath,
      status: modelData.omConversionStatus,
      error: modelData.omConversionError
    }
  ]
  const firstAvailableType = modelTypes.find(item => item.path)?.type
  if (!firstAvailableType) {
    ElMessage.warning(uiText('当前训练任务还没有可下载的模型文件'))
    return null
  }
  let chosenType = firstAvailableType

  const TypeSelector = {
    name: 'DownloadModelTypeSelector',
    setup() {
      const localType = ref(chosenType)
      const updateType = (value) => {
        localType.value = value
        chosenType = value
      }

      return () => h('div', [
        h(
          ElRadioGroup,
          {
            modelValue: localType.value,
            'onUpdate:modelValue': updateType
          },
          () => modelTypes.filter(item => item.path || item.status !== 'not_required').map(item => h(
            ElRadio,
            { label: item.type, disabled: !item.path },
            () => {
              if (item.path) return item.label || item.type
              if (item.status === 'converting') return uiText('{value0}（转换中）', { value0: item.type })
              if (item.status === 'failed') {
                const error = item.error ? String(item.error).slice(0, 120) : '未返回失败原因'
                return uiText('{value0}（失败：{value1}）', { value0: item.type, value1: error })
              }
              return uiText('{value0}（未生成）', { value0: item.type })
            }
          ))
        )
      ])
    }
  }

  try {
    await ElMessageBox({
      title: '下载模型',
      message: h(TypeSelector),
      showCancelButton: true,
      confirmButtonText: '确认',
      cancelButtonText: '取消',
      closeOnClickModal: false
    })
    return chosenType
  } catch (error) {
    return null
  }
}

let trainingLogRequestGeneration = 0
let trainingLogsUnmounted = false
const handleViewTrainingLogs = async (row) => {
  const generation = ++trainingLogRequestGeneration
  try {
    const identity = captureComputeIdentity()
    const trainingId = row?.originalData?.id ?? row?.id
    if (!trainingId) return
    const [logsResponse, statusResponse] = await Promise.all([
      getTrainingLogs(trainingId), getTrainingStatus(trainingId)
    ])
    if (trainingLogsUnmounted || generation !== trainingLogRequestGeneration) return
    identity.assertCurrent()
    const logs = logsResponse?.data ?? logsResponse
    const status = statusResponse?.data ?? statusResponse
    await ElMessageBox({
      title: uiText('训练日志'),
      message: h('div', [
        h('p', String(status?.message || status?.status || '')),
        h('pre', { style: 'max-height:60vh;overflow:auto;white-space:pre-wrap;word-break:break-word' },
          String(logs?.logContent || uiText('暂无日志')))
      ]),
      confirmButtonText: uiText('关闭'),
      customClass: 'training-log-dialog'
    })
  } catch (error) {
    if (trainingLogsUnmounted || generation !== trainingLogRequestGeneration) return
    if (error !== 'cancel' && error !== 'close') ElMessage.error(uiText('读取训练日志失败'))
  }
}

const handleDownloadModel = async (row) => {
  try {
    const identity = captureComputeIdentity()
    const trainingId = row?.originalData?.id ?? row?.id
    if (!trainingId) {
      ElMessage.warning(uiText('训练ID'))
      return
    }

    const downloadType = await promptDownloadModelType(row)
    identity.assertCurrent()
    if (!downloadType) {
      return
    }

    const taskName = row?.originalData?.taskName || row?.algorithmName || 'model'
    const modelFileName = `${taskName}.${downloadType === 'classes' ? 'classes.yaml' : downloadType}`

    const blob = await downloadTrainingModel(trainingId, downloadType)
    identity.assertCurrent()

    if (blob instanceof Blob && blob.type && blob.type.includes('application/json')) {
      const text = await blob.text()
      identity.assertCurrent()
      let message = '下载模型'
      try {
        const payload = JSON.parse(text)
        message = payload?.message || payload?.msg || message
      } catch (parseError) {
        message = text || message
      }
      throw new Error(message)
    }

    identity.assertCurrent()
    const blobUrl = window.URL.createObjectURL(blob)
    const link = document.createElement('a')
    link.href = blobUrl
    link.download = modelFileName
    link.style.display = 'none'
    document.body.appendChild(link)
    link.click()
    document.body.removeChild(link)
    window.URL.revokeObjectURL(blobUrl)

    ElMessage.success(uiText('下载模型成功: {value0}', { value0: modelFileName }))

    if (sshConnected.value) {
      terminalOutput.value += `<div class="terminal-line"><span class="terminal-success">Downloading model: ${modelFileName}</span></div>`
      terminalOutput.value += `<div class="terminal-line"><span class="terminal-info">Model type: ${downloadType}</span></div>`
      terminalOutput.value += `<div class="terminal-line"><span class="terminal-info">Training ID: ${trainingId}</span></div>`
      scrollToBottom()
    }
  } catch (error) {
    console.error('模型下载错误:', error)
    ElMessage.error(uiText('模型下载错误：') + error.message)
  }
}

const handleRetrainModel = async (row) => {
  const identity = captureComputeIdentity()
  const generation = trainingConfigGeneration
  try {
    console.log('重新训练模型 - 原始数据:', row)

    // Get trainingconfiguration
    const originalData = row.originalData
    if (!originalData) {
      ElMessage.error(uiText('无法获取原始训练配置'))
      return
    }

    // new training
    await ElMessageBox.confirm(
      uiText('确认要重新训练任务"{value0}"吗？这将打开训练配置页面，您可以查看和修改配置后再开始训练。', { value0: originalData.taskName }),
      uiText('重新训练'),
      {
        type: 'info',
        confirmButtonText: uiText('打开训练配置'),
        cancelButtonText: uiText('取消')
      }
    )

    identity.assertCurrent()
    if (generation !== trainingConfigGeneration) return
    // Set current training item
    currentTrainingItem.value = {
      id: originalData.id,
      name: originalData.taskName,
      algorithmName: originalData.taskName,
      trainType: originalData.trainType,
      originalData: originalData
    }

    const trainingItem = currentTrainingItem.value
    // trainingconfiguration
    await restoreTrainingConfig(originalData)
    if (currentTrainingItem.value !== trainingItem) return
    await refreshPublication(originalData.id).catch(() => {})
    if (currentTrainingItem.value !== trainingItem) return

    // trainingconfigurationpage
    showTrainingConfig.value = true

    // new traininginfo
    ElMessage.success(uiText('已打开训练配置页面，基于任务"{value0}"的原有配置', { value0: originalData.taskName }))

    // in SSH new traininginfo
    if (sshConnected.value) {
      terminalOutput.value += `<div class="terminal-line"><span class="terminal-info">[INFO]</span> 🔄 重新训练任务: ${originalData.taskName}</div>`
      terminalOutput.value += `<div class="terminal-line"><span class="terminal-info">[INFO]</span> 📋 已加载原始训练配置</div>`
      if (originalData.datasetId) {
        terminalOutput.value += `<div class="terminal-line"><span class="terminal-info">[INFO]</span> 📊 已恢复数据集选择</div>`
      }
      terminalOutput.value += `<div class="terminal-line"><span class="terminal-success">[SUCCESS]</span> ✅ 配置页面已打开，可以查看和修改配置</div>`
      scrollToBottom()
    }

  } catch (error) {
    if (error !== 'cancel') {
      console.error('重新训练失败:', error)
      ElMessage.error(uiText('重新训练失败：') + error.message)
    }
  }
}

// trainingconfiguration
const restoreTrainingConfig = async (originalData) => {
  const generation = ++trainingConfigGeneration
  trainingSubmitting.value = false
  trainingSubmitGeneration++
  trainingBackendReady.value = false
  isTraining.value = false
  computeNodeId.value = ''
  cloudModelSource.value = 'preset'
  try {
    const saved = typeof originalData.configParams === 'string' ? JSON.parse(originalData.configParams) : originalData.configParams
    computeNodeId.value = normalizeComputeNodeId(saved?.computeNodeId)
    cloudModelSource.value = saved?.modelSource === 'algorithm' ? 'algorithm' : 'preset'
  } catch { /* Historical configuration can be empty. */ }
  epochTotal.value = Number(originalData.epochTotal || 10)
  batchSize.value = 16
  trainImgSize.value = 640
  trainingMode.value = 'auto'
  publicationState.value = ''
  try {
    console.log('恢复训练配置:', originalData)

    // 2. trainingparameterconfiguration
    if (originalData.configParams) {
      try {
        const config = typeof originalData.configParams === 'string'
          ? JSON.parse(originalData.configParams)
          : originalData.configParams

        console.log('恢复训练参数配置:', config)

        // configurationparameter
        if (config.dataStrategy) dataStrategy.value = config.dataStrategy
        trainingMode.value = config.mode === 'advanced' ? 'advanced' : 'auto'
        trainImgSize.value = Number(config.imgSize || config.imgsz || (config.resolution !== 'auto' && config.resolution) || 640)
        if (config.epochMode) epochMode.value = config.epochMode
        if (config.autoPublish !== undefined) autoPublish.value = config.autoPublish === true || config.autoPublish === 'yes' ? 'yes' : 'no'
        if (config.customValidation !== undefined) customValidation.value = config.customValidation
        if (config.epochs && trainingMode.value === 'advanced') epochTotal.value = config.epochs
        if (config.batchSize && trainingMode.value === 'advanced') batchSize.value = config.batchSize
        if (trainingMode.value === 'auto') trainImgSize.value = 640

      } catch (parseError) {
        console.error('解析训练配置失败:', parseError)
        // configuration
        resetToDefaultConfig()
      }
    } else {
      console.log('没有保存的训练配置，使用默认配置')
      resetToDefaultConfig()
    }

    // Restore local fields before any remote lookup; inventory refresh never blocks them.
    void loadComputeNodes()
    selectedDatasets.value = []
    selectedDatasetIds.value = []
    if (originalData.datasetId) {
      if (datasetOptions.value.length === 0) {
        await loadDatasetOptions()
        if (generation !== trainingConfigGeneration) return
      }
      const dataset = datasetOptions.value.find(d => d.value === String(originalData.datasetId))
      if (isDatasetReady(dataset)) {
        selectedDatasets.value = [dataset]
        selectedDatasetIds.value = [dataset.value]
      }
    }

  } catch (error) {
    console.error('恢复训练配置失败:', error)
    ElMessage.error(uiText('恢复训练配置失败：') + error.message)
    // configuration
    resetToDefaultConfig()
  }
}

// to configuration
const resetToDefaultConfig = () => {
  trainingMode.value = 'auto'
  batchSize.value = 16
  trainImgSize.value = 640
  dataStrategy.value = 'default'
  resolution.value = 'auto'
  epochMode.value = 'auto'
  autoPublish.value = 'yes'
  customValidation.value = true
}

// trainingconfiguration data
const selectTrainingMode = (mode) => {
  if (isTraining.value) return
  trainingMode.value = mode
  if (mode === 'auto') {
    epochTotal.value = currentTrainingItem.value?.originalData?.epochTotal || 10
    batchSize.value = 16
    trainImgSize.value = 640
  }
}

// to model
const handlePublishModel = async (row) => {
  try {
    await ElMessageBox.confirm(uiText('确认要将训练任务"{value0}"发布为模型吗？', { value0: row.algorithmName }), uiText('确认发布'), {
      type: 'warning'
    })

    // Build modeldata
    const modelData = {
      modelName: row.algorithmName,
      algorithmId: row.originalData.algorithmId,
      trainingId: row.originalData.id,
      modelFormat: 'pt',  // model
      accuracy: row.originalData.accuracy || 0.0,  //
    }

    await createModel(modelData)
    ElMessage.success(uiText('模型发布成功'))
    await loadTrainingData()
  } catch (error) {
    if (error !== 'cancel') {
      ElMessage.error(uiText('发布模型失败：') + error.message)
    }
  }
}

// Validate model
const handleValidateModel = (row) => {
  try {
    // Set current Validate item
    currentValidationItem.value = row
    showValidationView.value = true
    ElMessage.info(uiText('进入模型校验页面'))
  } catch (error) {
    ElMessage.error(uiText('进入校验页面失败：') + error.message)
  }
}

// Delete trainingtask
const handleDeleteTraining = async (row) => {
  try {
    await ElMessageBox.confirm(uiText('确认要删除训练任务"{value0}"吗？', { value0: row.algorithmName }), uiText('确认删除'), {
      type: 'warning'
    })

    await deleteTraining(row.originalData.id)
    ElMessage.success(uiText('训练任务已删除'))
    await loadTrainingData()
  } catch (error) {
    if (error !== 'cancel') {
      ElMessage.error(uiText('删除训练任务失败：') + error.message)
    }
  }
}

const handleSizeChange = (val) => {
  pageSize.value = val
  currentPage.value = 1
  loadTrainingData()
}

const handleCurrentChange = (val) => {
  currentPage.value = val
  loadTrainingData()
}

// Load trainingdata
let stopRefreshTimer
let listRequest = 0
const loadTrainingData = async () => {
  clearTimeout(stopRefreshTimer)
  const request = ++listRequest
  try {
    loading.value = true
    const params = {
      current: currentPage.value,
      size: pageSize.value,
      taskName: searchForm.value.trainName,
    }

    // Process
    if (searchForm.value.dateRange && searchForm.value.dateRange.length === 2) {
      params.createdTimeBegin = searchForm.value.dateRange[0]
      params.createdTimeEnd = searchForm.value.dateRange[1]
    }

    const response = await getTrainingPage(params)
    if (request !== listRequest || trainingLogsUnmounted) return
    if (response.data) {
      tableData.value = response.data.records.map(item => ({
        id: item.id,
        modelId: item.id,
        algorithmName: item.taskName,
        trainType: item.trainType,
        targetModel: item.targetModel,
        trainAlgorithm: item.algorithmName || '-',
        trainStatus: getTrainStatusText(item.trainStatus),
        mAP: item.mapValue ? `${(item.mapValue * 100).toFixed(1)}%` : null,
        precision: item.precisionValue ? `${(item.precisionValue * 100).toFixed(1)}%` : null,
        recall: item.recallValue ? `${(item.recallValue * 100).toFixed(1)}%` : null,
        correspondingModel: null,
        originalData: item
      }))
      for (const item of response.data.records) {
        const detail = currentTrainingItem.value?.originalData
        if (detail && detail.id === item.id) {
          detail.executionStage = item.executionStage
          detail.cancelRequested = item.cancelRequested
        }
        if (typeof item.cancelRequested === 'boolean' || terminalTrainingStages.has(item.executionStage) || ['stop', 'completed', 'failed'].includes(item.trainStatus)) {
          stoppingTrainingIds.value.delete(item.id)
        }
      }
      total.value = response.data.total
      if (tableData.value.some(row => stopPending(row) && row.originalData.executionStage !== 'ARCHIVE_PENDING' && !terminalTrainingStages.has(row.originalData.executionStage))) {
        stopRefreshTimer = setTimeout(loadTrainingData, 5000)
      }
    }
  } catch (error) {
    ElMessage.error(uiText('加载训练数据失败：') + error.message)
  } finally {
    loading.value = false
  }
}

// training Convert
const getTrainStatusText = (status) => {
  const statusMap = {
    'pending': '等待',
    'training': '训练中',
    'completed': '训练完成',
    'failed': '训练失败',
    'stop': '停止'
  }
  return statusMap[status] || status
}

const stoppingTrainingIds = ref(new Set())
const terminalTrainingStages = new Set(['COMPLETED', 'FAILED', 'CANCELLED'])
const stopPending = row => row?.originalData?.cancelRequested || stoppingTrainingIds.value.has(row?.id)
const canStopTraining = row => Boolean(row) && !stopPending(row) &&
  row.originalData?.executionStage !== 'ARCHIVE_PENDING' && !terminalTrainingStages.has(row.originalData?.executionStage)

const executionStatusText = row => {
  const stages = { QUEUED: '排队中', PREPARING: '准备训练数据', RUNNING: '训练中', ARCHIVING: '回存训练产物', COMPLETED: '训练完成', FAILED: '训练失败', CANCELLED: '已取消' }
  const stage = row.originalData?.executionStage
  if (stage === 'ARCHIVE_PENDING') return uiText('训练已结束，等待归档')
  if (!terminalTrainingStages.has(stage) && stopPending(row)) return uiText('停止请求已提交，等待实例确认')
  if (stages[stage]) return uiText(stages[stage])
  return uiText(row.trainStatus === '等待' && !isCloudTrainingRow(row) ? '待启动' : getTrainStatusText(row.trainStatus))
}

const appendTerminalInfo = (message) => {
  terminalOutput.value += `<div class="terminal-line"><span class="terminal-info">[INFO]</span> ${message}</div>`
  scrollToBottom()
}

const updateTrainingMeta = (item, taskId, statusValue, modelPath, logPath) => {
  if (!item) return
  const itemId = item.originalData?.id ?? item.id
  if (itemId !== taskId) return

  if (statusValue) {
    item.trainStatus = getTrainStatusText(statusValue)
    if (item.originalData) {
      item.originalData.trainStatus = statusValue
    }
  }
  if (item.originalData) {
    if (modelPath) item.originalData.modelOutputPath = modelPath
    if (logPath) item.originalData.logPath = logPath
  }
}

const appendTrainingPaths = (modelPath, logPath) => {
  if (modelPath && modelPath !== lastModelPath.value) {
    lastModelPath.value = modelPath
    appendTerminalInfo(`\u6a21\u578b\u8def\u5f84: ${modelPath}`)
  }
  if (logPath && logPath !== lastLogPath.value) {
    lastLogPath.value = logPath
    appendTerminalInfo(`\u65e5\u5fd7\u8def\u5f84: ${logPath}`)
  }
}

const detectStatusFromLogs = (logContent) => {
  if (!logContent) return null
  const text = Array.isArray(logContent) ? logContent.join('\n') : String(logContent)
  if (!text.trim()) return null
  if (/(?:\u8bad\u7ec3\u5b8c\u6210|training completed)/i.test(text)) return 'completed'
  if (/(?:\u8bad\u7ec3\u5931\u8d25|training failed)/i.test(text)) return 'failed'
  if (/(?:\u5df2\u505c\u6b62|stopped)/i.test(text)) return 'stopped'
  return null
}

const isFinishedStatus = (statusValue) => {
  if (!statusValue) return false
  const normalized = String(statusValue)
  return ['completed', 'failed', 'stopped', '\u8bad\u7ec3\u5b8c\u6210', '\u8bad\u7ec3\u5931\u8d25', '\u8bad\u7ec3\u7ec8\u6b62'].includes(normalized)
}

const isCompletedStatus = (statusValue) => {
  if (!statusValue) return false
  const normalized = String(statusValue)
  return ['completed', '\u8bad\u7ec3\u5b8c\u6210'].includes(normalized)
}

const resolveAutoPublishItem = (taskId) => {
  const tableItem = tableData.value.find(item => item.id === taskId)
  if (tableItem?.originalData) return tableItem
  const currentId = currentTrainingItem.value?.originalData?.id ?? currentTrainingItem.value?.id
  if (currentTrainingItem.value && currentId === taskId) {
    return currentTrainingItem.value
  }
  return null
}

// traininglog and
const appendLogLines = (logData) => {
  if (logData === undefined || logData === null) return
  const raw = Array.isArray(logData) ? logData.join('\n') : String(logData)
  if (!raw.trim()) return
  let content = raw.replace(/\r\n/g, '\n').replace(/\r/g, '\n')
  content = content.replace(/\u001b\[[0-9;?]*[ -/]*[@-~]/g, '')
  if (!content.trim()) return

  let newContent = content
  if (lastLogContent.value && content.startsWith(lastLogContent.value)) {
    newContent = content.slice(lastLogContent.value.length)
  }

  lastLogContent.value = content
  const lines = newContent.split('\n')
  if (lines.length && lines[lines.length - 1] === '') {
    lines.pop()
  }
  lastLogCount.value = lines.length
  if (!lines.length) return

  lines.forEach(line => {
    terminalOutput.value += `<div class=\"terminal-line\">${line}</div>`
  })
  scrollToBottom()
}

const stopLogPolling = () => {
  if (logPollingTimer.value) {
    clearInterval(logPollingTimer.value)
    logPollingTimer.value = null
  }
}

const stopStatusPolling = () => {
  if (statusPollingTimer.value) {
    clearInterval(statusPollingTimer.value)
    statusPollingTimer.value = null
  }
}

const stopConversionPolling = () => {
  if (conversionPollingTimer.value) {
    clearInterval(conversionPollingTimer.value)
    conversionPollingTimer.value = null
  }
}

const stopAllPolling = () => {
  clearTimeout(publicationTimer)
  publicationTimer = null
  stopLogPolling()
  stopStatusPolling()
  stopConversionPolling()
}

const isConversionTerminal = (status) => ['completed', 'failed', 'not_required'].includes(status)

const startConversionPolling = (taskId, trainingStatus, displayStatus, automaticCloud = false) => {
  stopConversionPolling()
  let polling = false
  let attempts = 0

  const fetchOnce = async () => {
    if (polling) return
    polling = true
    try {
      attempts += 1
      const res = await getTrainingTask(taskId)
      const payload = res?.data ?? res
      const data = payload?.data ?? payload
      const onnxStatus = data?.onnxConversionStatus
      const omStatus = data?.omConversionStatus
      // Give the durable backend scanner time to discover a newly completed cloud job.
      if (automaticCloud && omStatus === 'not_required' && attempts < 6) return
      if (!isConversionTerminal(onnxStatus) || !isConversionTerminal(omStatus)) {
        if (attempts >= MODEL_CONVERSION_MAX_POLLS) {
          stopConversionPolling()
          appendTerminalInfo('模型转换等待超时，请稍后刷新列表查看转换结果。')
        }
        return
      }

      stopConversionPolling()
      await loadTrainingData()
      if (onnxStatus === 'not_required' && omStatus === 'not_required') {
        appendTerminalInfo('PT模型已就绪，可保存模型或用于智能标注。')
        await refreshPublication(taskId)
        return
      }
      if (onnxStatus === 'completed') {
        appendTerminalInfo(`ONNX转换完成: ${data.onnxModelOutputPath}`)
      } else if (onnxStatus === 'failed') {
        appendLogLines(`[ERROR] ONNX转换失败: ${data.onnxConversionError || '未返回失败原因'}`)
      }
      if (omStatus === 'completed') {
        appendTerminalInfo(`OM转换完成: ${data.omModelOutputPath}`)
      } else if (omStatus === 'failed') {
        appendLogLines(`[ERROR] OM转换失败: ${data.omConversionError || '未返回失败原因'}`)
      }
      await refreshPublication(taskId)
    } catch (error) {
      console.error('查询模型转换状态失败:', error)
      if (attempts >= MODEL_CONVERSION_MAX_POLLS) {
        stopConversionPolling()
        appendLogLines(`[ERROR] 查询模型转换状态失败: ${error?.message || error}`)
      }
    } finally {
      polling = false
    }
  }

  conversionPollingTimer.value = setInterval(fetchOnce, 2000)
  fetchOnce()
}

const handleTrainingFinished = async (taskId, statusValue) => {
  if (finalizingTrainingTasks.has(taskId)) return
  finalizingTrainingTasks.add(taskId)
  isTraining.value = false
  stopLogPolling()
  stopStatusPolling()

  const displayStatus = getTrainStatusText(statusValue)
  appendTerminalInfo(`训练状态: ${displayStatus}`)
  if (!isCompletedStatus(statusValue) && !isCompletedStatus(displayStatus)) {
    await loadTrainingData()
    return
  }

  try {
    if (isCloudTrainingRow(currentTrainingItem.value)) {
      appendTerminalInfo(uiText('PT已回存，已启用的 OM 服务会由后台自动处理。'))
      startConversionPolling(taskId, statusValue, displayStatus, true)
      return
    }
    const conversion = await convertModel(taskId)
    appendTerminalInfo(conversion?.msg || '训练完成，正在查询模型产物处理状态...')
    startConversionPolling(taskId, statusValue, displayStatus)
  } catch (error) {
    appendLogLines(`[ERROR] 提交模型转换失败: ${error?.message || error}`)
    await loadTrainingData()
    finalizingTrainingTasks.delete(taskId)
  }
}

const startLogPolling = (taskId) => {
  stopLogPolling()
  lastLogContent.value = ''
  lastLogCount.value = 0
  const fetchOnce = async () => {
    try {
      const res = await getTrainingLogs(taskId)
      const payload = res?.data ?? res
      const data = payload?.data ?? payload
      const logs = data?.logContent ?? data?.data ?? data
      const statusValue = data?.status ?? data?.trainStatus ?? payload?.status ?? payload?.trainStatus
      const completedFlag = data?.completed ?? payload?.completed
      const modelPath = data?.modelOutputPath ?? data?.modelPath ?? data?.modelFilePath ?? payload?.modelOutputPath ?? payload?.modelPath ?? payload?.modelFilePath
      const logPath = data?.logPath ?? data?.logFilePath ?? data?.logFile ?? payload?.logPath ?? payload?.logFilePath ?? payload?.logFile
      appendLogLines(logs)

      const detectedStatus = detectStatusFromLogs(logs)
      let resolvedStatus = statusValue
      if (completedFlag === true) {
        resolvedStatus = 'completed'
      }
      if (!data?.serverManaged && detectedStatus && (!resolvedStatus || !isFinishedStatus(resolvedStatus))) {
        resolvedStatus = detectedStatus
      }

      updateTrainingMeta(currentTrainingItem.value, taskId, resolvedStatus, modelPath, logPath)
      const tableItem = tableData.value.find(item => item.id === taskId)
      if (tableItem && tableItem !== currentTrainingItem.value) {
        updateTrainingMeta(tableItem, taskId, resolvedStatus, modelPath, logPath)
      }

      appendTrainingPaths(modelPath, logPath)

      if (isFinishedStatus(resolvedStatus)) {
		await handleTrainingFinished(taskId, resolvedStatus)
      }

      // loginterface , before
    } catch (error) {
      console.error('拉取训练日志失败:', error)
    }
  }
  fetchOnce()
  logPollingTimer.value = setInterval(fetchOnce, 2000)
}

const startStatusPolling = (taskId) => {
  stopStatusPolling()
  let lastStatusMessage = ''
  statusPollingTimer.value = setInterval(async () => {
    try {
      const res = await getTrainingStatus(taskId)
      const payload = res?.data ?? res
      let statusValue = payload?.status ?? payload?.trainStatus ?? payload?.completed ?? payload
      if (statusValue === true) {
        statusValue = 'completed'
      }
      if (!statusValue) return
      const statusMessage = payload?.message || ''
      if (statusMessage && statusMessage !== lastStatusMessage) {
        appendTerminalInfo(statusMessage)
        lastStatusMessage = statusMessage
      }

      const displayStatus = getTrainStatusText(statusValue)
      const tableItem = tableData.value.find(item => item.id === taskId)
      if (tableItem) {
        tableItem.trainStatus = displayStatus
      }

      if (isFinishedStatus(statusValue) || isFinishedStatus(displayStatus)) {
		await handleTrainingFinished(taskId, statusValue)
      }
    } catch (error) {
      console.error('Failed to fetch training status:', error)
    }
  }, 3000)
}

// log+
const startPollingForTask = (taskId, tip = true) => {
  if (!taskId) return
  if (tip) {
    appendLogLines(`[INFO] 开始监听训练任务 ${taskId} 的日志...`)
  }
  startLogPolling(taskId)
  startStatusPolling(taskId)
}

// and Process
const handleSearch = () => {
  currentPage.value = 1
  loadTrainingData()
}

const handleReset = () => {
  searchForm.value = {
    trainName: '',
    dateRange: []
  }
  currentPage.value = 1
  loadTrainingData()
}

// page - already , dialog

// form - already , dialog

// dialogrelated method
const handleCloseDialog = () => {
  showAddDialog.value = false
  // form
  if (addFormRef.value) {
    addFormRef.value.resetFields()
  }
}

const handleCloseEditDialog = () => {
  showEditDialog.value = false
  // form
  if (editFormRef.value) {
    editFormRef.value.resetFields()
  }
  editingTrainingItem.value = null
}

const handleConfirmEdit = async () => {
  if (!editFormRef.value) return
  const valid = await editFormRef.value.validate().catch(() => false)
  if (!valid) return

  try {

    const formData = {
      id: editingTrainingItem.value.originalData.id,
      taskName: editForm.value.taskName,
      algorithmId: String(editForm.value.algorithmId),
      datasetId: editForm.value.datasetId ? String(editForm.value.datasetId) : null,
      epochTotal: editForm.value.epochTotal,
      configParams: editForm.value.configParams ? JSON.stringify(JSON.parse(editForm.value.configParams)) : null,
      description: editForm.value.description
    }

    await updateTraining(formData)
    ElMessage.success(uiText('训练任务更新成功'))

    showEditDialog.value = false
    editingTrainingItem.value = null
    selectedRows.value = []
    loadTrainingData()
  } catch (error) {
    console.error('更新失败:', error)
    ElMessage.error(uiText('更新失败：') + error.message)
  }
}

// SSH related: after log, interface
const connectSSH = () => {
  sshConnected.value = true
  appendLogLines('[INFO] 终端已连接，开始展示后台实时日志')
}

const disconnectSSH = () => {
  sshConnected.value = false
  appendLogLines('[INFO] 终端连接已关闭')
}

const clearTerminal = () => {
  terminalOutput.value = ''
}

const executeCommand = () => {
  currentCommand.value = ''
  appendLogLines('[WARN] 训练命令由后台触发，前端终端仅用于展示日志')
}

// training Execute already , interface
const executeCommandInternal = async () => {
  appendLogLines('[WARN] 训练命令执行已移除，终端仅展示后台日志')
}

// new log
const scrollToBottom = () => {
  nextTick(() => {
    if (terminalRef.value) {
      terminalRef.value.scrollTop = terminalRef.value.scrollHeight
    }
  })
}

// to model
const handleDeployModel = async () => {
  try {
    if (!deployForm.value.modelName) {
      ElMessage.error(uiText('请输入模型名称'))
      return
    }

    const trainingData = currentDeployItem.value.originalData
    const modelData = {
      modelName: deployForm.value.modelName,
      algorithmId: trainingData.algorithmId,
      trainingId: trainingData.id,
      version: deployForm.value.modelVersion,
      modelFormat: 'pt', //
      accuracy: trainingData.accuracy
    }

    await createModel(modelData)
    ElMessage.success(uiText('模型发布成功'))
    showDeployDialog.value = false

    // form
    deployForm.value = {
      modelName: '',
      modelType: '物体检测',
      repository: '',
      versionDescription: ''
    }
  } catch (error) {
    ElMessage.error(uiText('发布模型失败：') + error.message)
  }
}

const toolbarButtonList = [
  { name: '编辑', svg: 'table_edit', clickFn: handleEdit },
  { name: '删除', svg: 'table_del', clickFn: handleDelete },
]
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
  console.log('高级搜索:', searchData)

  // new form
  if (searchData.keyword) {
    searchForm.value.trainName = searchData.keyword
  }
  if (searchData.trainName) {
    searchForm.value.trainName = searchData.trainName
  }
  if (searchData.dateRange && searchData.dateRange.length > 0) {
    searchForm.value.dateRange = searchData.dateRange
  }

  handleSearch()
}

const handleAdvancedSearchReset = () => {
  console.log('重置高级搜索')
  searchForm.value.trainName = ''
  searchForm.value.dateRange = []
  handleReset()
}

const handleExport = () => {
  console.log('导出数据')
  ElMessage.success(uiText('导出数据'))
}

const handleUpload = () => {
  console.log('上传文件')
  ElMessage.success(uiText('上传功能'))
}

const handleDownloadTemplate = () => {
  console.log('下载模板')
  ElMessage.success(uiText('下载模板'))
}

const handleBatchOperation = () => {
  console.log('批量操作')
  ElMessage.success(uiText('批量操作'))
}

// page Load data
const onTrainingIdentityChanged = () => {
  stoppingTrainingIds.value.clear()
  clearTimeout(stopRefreshTimer)
  listRequest++
  trainingConfigGeneration++
  trainingSubmitGeneration++
  trainingSubmitting.value = false
  trainingLogRequestGeneration++
  ElMessageBox.close()
  stopAllPolling()
  tableData.value = []; total.value = 0; selectedRows.value = []
  computeNodes.value = []; computeNodeId.value = ''
  currentTrainingItem.value = null; currentVersionItem.value = null
  modelHistoryList.value = []; modelHistoryTotal.value = 0; historyTrainingId.value = null
  currentValidationItem.value = null; currentDeployItem.value = null
  showTrainingConfig.value = false; showVersionConfig.value = false; showValidationView.value = false
  showDeployDialog.value = false; showAddDialog.value = false; showEditDialog.value = false; showDatasetSelector.value = false
  terminalOutput.value = ''; publicationState.value = ''; trainingBackendReady.value = false
  isTraining.value = false; finalizingTrainingTasks.clear()
  selectedDatasets.value = []; selectedDatasetIds.value = []
  loadTrainingData()
}

onMounted(async () => {
  window.addEventListener('modelHubAuthChanged', onTrainingIdentityChanged)
  loadTrainingData()
  try {
    const draft = JSON.parse(sessionStorage.getItem(computeDraftKey) || 'null')
    sessionStorage.removeItem(computeDraftKey)
    if (await canRestoreComputeDraft(draft)) {
      currentTrainingItem.value = draft.task; showTrainingConfig.value = true
      computeNodeId.value = normalizeComputeNodeId(draft.computeNodeId); cloudModelSource.value = draft.cloudModelSource
      epochTotal.value = draft.epochTotal; batchSize.value = draft.batchSize; trainImgSize.value = draft.trainImgSize
      trainingMode.value = draft.trainingMode; autoPublish.value = draft.autoPublish
      dataStrategy.value = draft.dataStrategy; resolution.value = draft.resolution; epochMode.value = draft.epochMode; customValidation.value = draft.customValidation
      selectedDatasets.value = draft.selectedDatasets; selectedDatasetIds.value = draft.selectedDatasetIds
      await loadComputeNodes()
      if (draft.authorizationActor) {
        // Server paths are never persisted across platform authorization; reload the current dataset by its selection ID.
        await loadDatasetOptions()
        selectedDatasets.value = datasetOptions.value.filter(dataset => (draft.selectedDatasetIds || []).includes(dataset.value))
      }
      refreshPublication(draft.task.originalData?.id || draft.task.id).catch(() => {})
    }
  } catch { sessionStorage.removeItem(computeDraftKey) }
})

onUnmounted(() => {
  trainingConfigGeneration++
  computeRequestGeneration++
  clearTimeout(stopRefreshTimer)
  trainingLogsUnmounted = true
  trainingLogRequestGeneration++
  ElMessageBox.close()
  window.removeEventListener('modelHubAuthChanged', onTrainingIdentityChanged)
  stopAllPolling()
})

// configurationpage method
const handleBackFromVersion = () => {
  showVersionConfig.value = false
  currentVersionItem.value = null
  modelHistoryLoading.value = false
  modelHistoryList.value = []
  modelHistoryCurrentPage.value = 1
  modelHistoryTotal.value = 0
  historyTrainingId.value = null
}

// Validate page method
const handleBackFromValidation = () => {
  showValidationView.value = false
  currentValidationItem.value = null
  uploadedImage.value = null
  detectionResults.value = []
}

// related method
const handleImageUpload = () => {
  ElMessage.info(uiText('点击选择图片'))
}

const handleImageDrop = (event) => {
  event.preventDefault()
  const files = event.dataTransfer.files
  if (files.length > 0) {
    const file = files[0]
    if (validateImageFile(file)) {
      uploadedImage.value = file
      ElMessage.success(uiText('图片上传成功'))
    }
  }
}

const validateImageFile = (file) => {
  const validTypes = ['image/jpeg', 'image/jpg', 'image/png', 'image/bmp']
  const maxSize = 4 * 1024 * 1024 // 4MB

  if (!validTypes.includes(file.type)) {
    ElMessage.error(uiText('图片格式不支持，请上传jpg、png、bmp、jpeg格式的图片'))
    return false
  }

  if (file.size > maxSize) {
    ElMessage.error(uiText('图片大小不能超过4M'))
    return false
  }

  return true
}

// to modelrelated method
const handleDeployConfirm = () => {
  handleDeployModel()
}

const handleDeployCancel = () => {
  showDeployDialog.value = false

  // form
  deployForm.value = {
    modelName: '',
    modelType: '物体检测',
    repository: '',
    versionDescription: ''
  }
}

// / Process
const handleIntroToggle = () => {
  isIntroExpanded.value = !isIntroExpanded.value
}

// datasetrelatedvariable
const datasetOptions = ref([])
const datasetLoading = ref(false)

// algorithm ( algorithm )
const algorithmOptions = ref([])
const algorithmLoading = ref(false)

// dataset dialogrelated
const showDatasetSelector = ref(false)
const datasetSearchKeyword = ref('')
const selectedDatasetIds = ref([])
const selectedDatasets = ref([])
const isTraining = ref(false)
const filteredDatasetOptions = computed(() => {
  if (!datasetSearchKeyword.value.trim()) {
    return datasetOptions.value
  }
  return datasetOptions.value.filter(dataset =>
    dataset.annotationName.toLowerCase().includes(datasetSearchKeyword.value.toLowerCase())
  )
})

// annotation
const ANNOTATION_TYPES = {
  OBJECT_DETECTION: 'object_detection',
  IMAGE_CLASSIFICATION: 'image_classification',
  INSTANCE_SEGMENTATION: 'instance_segmentation',
  SEMANTIC_SEGMENTATION: 'semantic_segmentation'
}

// annotation
const ANNOTATION_TYPE_LABELS = {
  [ANNOTATION_TYPES.OBJECT_DETECTION]: '物体检测',
  [ANNOTATION_TYPES.IMAGE_CLASSIFICATION]: '图像分类',
  [ANNOTATION_TYPES.INSTANCE_SEGMENTATION]: '实例分割',
  [ANNOTATION_TYPES.SEMANTIC_SEGMENTATION]: '语义分割'
}

// annotation
const ANNOTATION_STATUS = {
  NONE: 'none',
  PARTIAL: 'partial',
  COMPLETED: 'completed'
}

// annotation
const ANNOTATION_STATUS_LABELS = {
  [ANNOTATION_STATUS.NONE]: '未标注',
  [ANNOTATION_STATUS.PARTIAL]: '标注中',
  [ANNOTATION_STATUS.COMPLETED]: '已完成'
}

// Get
const getProgressPercentage = (annotatedCount, totalCount) => {
  if (totalCount === 0) return 0
  return Math.round((annotatedCount / totalCount) * 100)
}

// Get
const getStatusTagType = (status) => {
  switch(status) {
    case ANNOTATION_STATUS.NONE:
      return 'info'
    case ANNOTATION_STATUS.PARTIAL:
      return 'warning'
    case ANNOTATION_STATUS.COMPLETED:
      return 'success'
    default:
      return 'info'
  }
}

// Load dataset item
const loadDatasetOptions = async () => {
  datasetLoading.value = true
  try {
    const params = {
      current: 1,
      size: 1000 // Get all dataset,
    }

    const response = await getAlgorithmAnnotationPage(params)
    if (response.code === 200) {
      datasetOptions.value = response.data.records.map(item => ({
        value: String(item.id),
        label: `${item.annotationName} (${item.annotatedCount}/${item.totalCount}) · ${datasetStateLabel(item)}`,
        annotationName: item.annotationName,
        annotationType: item.annotationType,
        typeLabel: ANNOTATION_TYPE_LABELS[item.annotationType] || getTaskTypeLabel(item.annotationType),
        annotatedCount: item.annotatedCount,
        totalCount: item.totalCount,
        progress: getProgressPercentage(item.annotatedCount, item.totalCount),
        datasetPath: item.datasetPath,
        status: item.annotationStatus,
        statusLabel: ANNOTATION_STATUS_LABELS[item.annotationStatus]
      }))
    }
  } catch (error) {
    console.error('加载数据集失败:', error)
    ElMessage.error(uiText('加载数据集失败'))
  } finally {
    datasetLoading.value = false
  }
}

// Load algorithm
let algorithmOptionRequest = 0
const loadAlgorithmOptions = async (name = '') => {
  const request = ++algorithmOptionRequest
  algorithmLoading.value = true
  try {
    const params = {
      current: 1,
      size: 500,
      name: name.trim() || undefined
    }
    const response = await getTrainingAlgorithmOptions(params)
    const records = response?.data?.records || response?.records || []
    if (request !== algorithmOptionRequest) return
    algorithmOptions.value = records.map(item => {
      const name = item.catalogName ? `${item.catalogName} / ${item.name}` : item.name
      return {
        value: item.id,
        label: `${name}${item.version ? ` (${item.version})` : ''}`,
        name,
        type: item.type || item.category || '',
        ptModelFilePath: item.ptModelFilePath
      }
    })
  } catch (error) {
    if (request !== algorithmOptionRequest) return
    console.error('加载算法列表失败:', error)
    ElMessage.error(uiText('加载算法列表失败'))
  } finally {
    if (request === algorithmOptionRequest) algorithmLoading.value = false
  }
}

// dataset related method
const handleDatasetSearch = () => {
  // already in property in Process
}

const toggleDatasetSelection = (dataset) => {
  if (!isDatasetReady(dataset)) return
  const index = selectedDatasetIds.value.indexOf(dataset.value)
  if (index > -1) {
    selectedDatasetIds.value.splice(index, 1)
    const datasetIndex = selectedDatasets.value.findIndex(d => d.value === dataset.value)
    if (datasetIndex > -1) {
      selectedDatasets.value.splice(datasetIndex, 1)
    }
  } else {
    selectedDatasetIds.value = [dataset.value]
    selectedDatasets.value = [dataset]
  }
}

const handleCloseDatasetSelector = () => {
  showDatasetSelector.value = false
  //
  datasetSearchKeyword.value = ''
}

const handleConfirmDatasetSelection = () => {
  if (selectedDatasetIds.value.length === 0) {
    ElMessage.warning(uiText('请至少选择一个数据集'))
    return
  }

  // new datasettable
  updateDatasetTable()

  // dialog
  showDatasetSelector.value = false
  datasetSearchKeyword.value = ''

  ElMessage.success(uiText('已选择 {value0} 个数据集', { value0: selectedDatasetIds.value.length }))
}

const updateDatasetTable = () => {
  // new trainingconfigurationpage in datasettable
  console.log('选中的数据集:', selectedDatasets.value)
}

const removeDataset = (datasetId) => {
  const index = selectedDatasetIds.value.indexOf(datasetId)
  if (index > -1) {
    selectedDatasetIds.value.splice(index, 1)
  }

  const datasetIndex = selectedDatasets.value.findIndex(d => d.value === datasetId)
  if (datasetIndex > -1) {
    const removedDataset = selectedDatasets.value.splice(datasetIndex, 1)[0]
    ElMessage.success(uiText('已移除数据集: {value0}', { value0: removedDataset.annotationName }))
  }
}

// dataset Load data
const openDatasetSelector = async () => {
  showDatasetSelector.value = true
  await loadDatasetOptions()
  selectedDatasets.value = datasetOptions.value.filter(dataset =>
    selectedDatasetIds.value.includes(dataset.value) && isDatasetReady(dataset)
  ).slice(0, 1)
  selectedDatasetIds.value = selectedDatasets.value.map(dataset => dataset.value)
}
</script>

<style scoped lang="scss">
.training-status-cell {
  display: flex;
  flex-direction: column;
  align-items: center;
  width: 100%;
}
.training-status-message {
  margin-top: 6px;
  font-size: 12px;
  line-height: 1.5;
  overflow-wrap: anywhere;
  color: var(--el-text-color-secondary);
}
:deep(.new_table .el-table__body tr.hover-row > td:last-child),
:deep(.new_table .el-table__body tr.current-row > td:last-child) {
  display: table-cell;
  vertical-align: middle;
}

:deep(.new_table .el-table__body tr.hover-row > td:last-child > .cell),
:deep(.new_table .el-table__body tr.current-row > td:last-child > .cell) {
  position: absolute;
  top: 0;
  bottom: 0;
  right: 0;
  display: flex;
  align-items: center;
  width: max-content;
  background-color: var(--el-table-tr-bg-color, #fff);
}

:deep(.new_table .el-table__body tr.el-table__row--striped > td:last-child > .cell) {
  background-color: var(--el-fill-color-lighter);
}

:deep(.new_table .el-table__body tr.hover-row:hover:not(.current-row) > td:last-child > .cell) {
  background-color: var(--el-color-primary-hb);
}

:deep(.new_table .el-table__body tr.current-row > td:last-child > .cell) {
  background-color: var(--el-color-primary-hb2);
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
    flex: 1;
    background: #fff;
    align-items: flex-start;
    border-radius: 0;
  }
}
.tableTenItU {
  flex: 1;
  width: 100%;
  max-width: 100%;
  min-width: 0;
  height: 100%;
  box-sizing: border-box;
  overflow: auto;
  :deep(.header_tenant_cell) { background: #F8F8F9; }
}
.paginationBox { justify-content: center; height: 100px; }

.operate {
  display: flex;
  flex-direction: row;
  flex-wrap: nowrap;
  align-items: center;
  justify-content: flex-end;
  white-space: nowrap;
}

.page-container {
  height: 100%;
  min-height: 0;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.list-view {
  flex: 1;
  min-height: 0;
  display: flex;
  flex-direction: column;
  gap: 0;
  overflow-y: auto;

  .intro-section,
  .tableTenBox {
    flex-shrink: 0;
  }

  .tableTenBox {
    flex: none;
    height: auto;
  }

  .tableTenItU {
    flex: none;
    height: auto;
  }
}

/* main */
.main-content {
  background: white;
  border-radius: 0 0 8px 8px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
  padding: 20px;
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-height: 0;
  flex: 1;
}

/*  */
.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.toolbar-left {
  display: flex;
  align-items: center;
}

/*  */
.search-section {
  background: #F5F5F5;
  border-radius: 8px 8px 0 0;
  padding: 20px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
}

.search-form {
  display: flex;
  align-items: center;
  gap: 16px;
  flex-wrap: wrap;
}

.search-input {
  width: 200px;
}

/* page */
.page-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  background: white;
  border-radius: 8px;
  padding: 20px 24px;
  margin-bottom: 20px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
}

.page-header h1 {
  font-size: 18px;
  font-weight: 600;
  color: #262626;
  margin: 0;
}

.collapse-btn {
  color: #409eff;
  font-size: 14px;
  padding: 0;
}

/*  */
.intro-section {
  background: white;
  border-radius: var(--common-border-radius) var(--common-border-radius) 0 0;
  padding: 24px 20px 0;
  box-shadow: none;
  border-top: none;
  margin-bottom: 0;
}

.intro-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 20px;
}

.intro-title {
  font-size: 24px;
  font-weight: 600;
  color: #262626;
  margin: 0;
}

.intro-content {
  font-size: 16px;
  color: #666;
  line-height: 1.6;
  margin: 0 0 32px 0;
}

.intro-text {
  margin: 0 0 32px 0;
  font-size: 16px;
}

/* workflow */
.process-steps {
  display: flex;
  justify-content: space-between;
  align-items: flex-start;
  gap: 40px;
}

.step-item {
  flex: 1;
  text-align: center;
  position: relative;
}

.step-icon {
  width: 70px;
  height: 70px;
  border-radius: 50%;
  display: flex;
  align-items: center;
  justify-content: center;
  margin: 0 auto 16px;
  color: white;
  position: relative;
}

.step-1, .step-2, .step-3, .step-4 {
  background: transparent;
}

.step-img {
  width: 68px;
  height: 68px;
  object-fit: contain;
}

.step-item h3 {
  font-size: 16px;
  font-weight: 600;
  color: #262626;
  margin: 0 0 8px 0;
}

.step-item p {
  font-size: 14px;
  color: #666;
  line-height: 1.5;
  margin: 0;
}

.arrow-icon {
  position: absolute;
  right: -25px;
  top: 30px;
  color: #d9d9d9;
  font-size: 20px;
  z-index: 1;
}

.step-item:last-child .arrow-icon {
  display: none;
}

/*  */
.toolbar-section {
  background: white;
  border-radius: 0;
  padding: 16px 20px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
  border-top: 1px solid #e8e8e8;
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.toolbar-left {
  display: flex;
  gap: 12px;
}

.toolbar-right {
  display: flex;
  align-items: center;
}

/* Add buttonCustom */
.add-btn-custom {
  width: 82px !important;
  height: 36px !important;
  border-radius: 18px !important;
  background: #1A53FF !important;
  border-color: #1A53FF !important;
  padding: 0 !important;
  font-size: 14px;
  font-weight: 500;
  color: white !important;
  display: flex !important;
  align-items: center !important;
  justify-content: center !important;
  gap: 6px !important;
}

.add-btn-custom:hover,
.add-btn-custom:focus {
  background: #1A53FF !important;
  border-color: #1A53FF !important;
  color: white !important;
  opacity: 0.8;
}

.add-btn-custom:active {
  background: #1A53FF !important;
  border-color: #1A53FF !important;
  color: white !important;
  opacity: 0.9;
}

/* Delete button */
.edit-delete-group {
  display: flex;
  align-items: center;
  margin: 0;
  padding: 0;
}

.edit-delete-group .el-button + .el-button {
  margin-left: 0 !important;
}

/* buttonCustom */
.edit-btn-custom {
  height: 36px !important;
  border-radius: 18px 0 0 18px !important;
  border-right: none !important;
  padding: 0 16px !important;
  font-size: 14px;
  font-weight: 500;
  display: flex !important;
  align-items: center !important;
  justify-content: center !important;
  gap: 6px !important;
  margin-right: 0 !important;
  border-color: #d9d9d9 !important;
}

.edit-btn-custom:hover,
.edit-btn-custom:focus {
  border-right: none !important;
  border-color: #409eff !important;
}

.edit-btn-custom:disabled {
  border-right: none !important;
  border-color: #e4e7ed !important;
}

/* Delete buttonCustom */
.delete-btn-custom {
  height: 36px !important;
  border-radius: 0 18px 18px 0 !important;
  border-left: none !important;
  padding: 0 16px !important;
  font-size: 14px;
  font-weight: 500;
  display: flex !important;
  align-items: center !important;
  justify-content: center !important;
  gap: 6px !important;
  background: white !important;
  color: #f56c6c !important;
  border-color: #d9d9d9 !important;
  margin-left: 0 !important;
}

.delete-btn-custom:hover,
.delete-btn-custom:focus {
  border-left: none !important;
  background: white !important;
  color: #f56c6c !important;
  border-color: #f56c6c !important;
}

.delete-btn-custom:active {
  background: white !important;
  color: #f56c6c !important;
  border-color: #f56c6c !important;
  border-left: none !important;
}

.delete-btn-custom:disabled {
  border-left: none !important;
  background: #f5f5f5 !important;
  color: #c0c4cc !important;
  border-color: #e4e7ed !important;
}

/* table */
.table-section {
  background: white;
  border-radius: 0;
  padding: 20px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
  overflow: hidden;
  border-top: 1px solid #e8e8e8;
}

:deep(.el-table) {
  border: 1px solid #ebeef5;
  border-radius: 4px;
  width: 100%;
}

:deep(.el-table__fixed-right) {
  border-left: 1px solid #ebeef5;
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

/*  */
.status-tag {
  display: flex;
  align-items: center;
  gap: 6px;
}

.status-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
}

.status-success {
  background-color: #67c23a;
}

.status-warning {
  background-color: #e6a23c;
}

.status-info {
  background-color: #909399;
}

.status-danger {
  background-color: #f56c6c;
}

/* model */
.model-metrics {
  text-align: left;
}

.metric-item {
  display: flex;
  align-items: center;
  gap: 4px;
  margin-bottom: 4px;
  font-size: 12px;
}

.metric-label {
  color: #666;
}

.metric-value {
  color: #262626;
  font-weight: 500;
}

.info-icon {
  color: #ccc;
  font-size: 12px;
  cursor: pointer;
}

.detail-link {
  color: #409eff;
  font-size: 12px;
  padding: 0;
  margin-top: 4px;
}

/* operationbutton */
.action-buttons {
  display: flex;
  justify-content: center;
  align-items: center;
  gap: 8px;
  white-space: nowrap;
  flex-wrap: nowrap;
}

/*  */
.pagination-section {
  display: flex;
  justify-content: center;
  background: white;
  border-radius: 0 0 8px 8px;
  padding: 16px;
  margin-bottom: 20px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
  border-top: 1px solid #e8e8e8;
  flex-shrink: 0;
}

/* trainingconfiguration */
.training-config-view {
  flex: 1;
  display: flex;
  flex-direction: column;
  background: #fff;
  border-radius: var(--common-border-radius) var(--common-border-radius) 0 0;
  overflow: hidden;
}

/*  */
.content-header {
  background: #fff;
  border-bottom: 1px solid #f0f0f0;
  margin-bottom: 0;
  padding: 16px 20px;
}

.breadcrumb {
  display: flex;
  align-items: center;
  font-size: 14px;
  color: #606266;
}

.breadcrumb-item {
  color: var(--el-color-primary);
  cursor: pointer;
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

/* trainingconfiguration */
.training-config-container {
  display: flex;
  gap: 20px;
  flex: 1;
  min-height: 0;
  padding: 0 20px 40px 0;
  align-items: flex-start;
  overflow-y: auto;
  overscroll-behavior: contain;
}

/* configuration */
.config-sidebar {
  width: 100%;
  max-width: 720px;
  background: white;
  border-radius: 8px;
  padding: 20px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
  overflow-y: visible;
  height: fit-content;
  min-height: 600px;
}

.config-section {
  margin-bottom: 32px;
}

.config-section:last-child {
  margin-bottom: 0;
}

.section-title {
  font-size: 16px;
  font-weight: 600;
  color: #262626;
  margin: 0 0 20px 0;
}

/* training */
.training-mode-tabs {
  display: flex;
  width: 320px;
  border: 1px solid #e8e8e8;
  border-radius: 8px;
  overflow: hidden;
}

.mode-tab {
  flex: 1;
  padding: 12px 24px;
  text-align: center;
  cursor: pointer;
  background: #f8f9fa;
  color: #666;
  transition: all 0.3s;
  font-size: 14px;
  white-space: nowrap;
}

.mode-tab.active {
  background: #409eff;
  color: white;
}

/* configuration item */
.config-item {
  margin-bottom: 24px;
}

.config-label {
  display: flex;
  align-items: center;
  font-size: 14px;
  font-weight: 500;
  color: #262626;
  margin-bottom: 12px;
}

.help-icon {
  margin-left: 6px;
  color: #999;
  cursor: help;
  font-size: 14px;
}

.radio-options,
.algorithm-options,
.epoch-options,
.publish-options,
.strategy-options {
  display: flex;
  flex-direction: row;
  gap: 24px;
  flex-wrap: wrap;
  align-items: center;
}

.radio-hint {
  font-size: 12px;
  color: #999;
  margin-left: 24px;
}

.switch-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
}

.switch-label {
  display: flex;
  align-items: center;
  font-size: 14px;
  color: #262626;
}

.config-tip,
.config-hint {
  font-size: 12px;
  color: #999;
  line-height: 1.5;
  margin-top: 8px;
}

.config-select {
  width: 200px;
}

.add-dataset-btn {
  display: flex;
  align-items: center;
  gap: 6px;
  color: #409eff;
  padding: 0;
  margin-bottom: 16px;
}

/* datasettable */
.dataset-table {
  border: 1px solid #e8e8e8;
  border-radius: 6px;
  overflow: hidden;
  font-size: 14px;
}

.dataset-header {
  display: grid;
  grid-template-columns: 2fr 1fr 1fr 1fr;
  background: #f8f9fa;
  padding: 12px 16px;
  font-weight: 500;
  color: #666;
  border-bottom: 1px solid #e8e8e8;
}

.dataset-row {
  display: grid;
  grid-template-columns: 2fr 1fr 1fr 1fr;
  padding: 12px 16px;
  align-items: center;
  color: #262626;
}

.remove-btn {
  color: #409eff;
  padding: 0;
}

/* training */
.detail-link {
  color: #409eff;
  padding: 0;
  margin-bottom: 16px;
}

.environment-info {
  background: #f8f9fa;
  border-radius: 6px;
  padding: 16px;
}

.env-item {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 12px;
  font-size: 14px;
}

.env-item:last-child {
  margin-bottom: 0;
}

.env-label {
  color: #666;
  font-weight: 500;
}

.env-value {
  color: #262626;
}

/* trainingoperationbutton */
.training-actions {
  margin-top: 32px;
  padding: 20px 0;
  border-top: 1px solid #f0f0f0;
  text-align: left;
}

.start-training-btn {
  width: 120px;
  height: 40px;
  font-size: 14px;
  font-weight: 500;
  border-radius: 6px;
}

/* configuration */
.version-config-view {
  flex: 1;
  display: flex;
  flex-direction: column;
  background: #fff;
  border-radius: var(--common-border-radius) var(--common-border-radius) 0 0;
  overflow: hidden;
  min-height: 0;
}

.version-config-container {
  flex: 1;
  padding: 20px;
  overflow: auto;
}

.version-content-block {
  background: #fff;
  width: 100%;
  overflow: hidden;
}

/* in */
.version-config-view .breadcrumb {
  margin: 0;
}

/* info */
.basic-info-section {
  background: white;
  border-radius: 0;
  padding: 20px;
  margin-bottom: 0;
  border-top: none;
  box-shadow: none;
}

.info-grid {
  margin-top: 20px;
}

.info-row {
  display: flex;
  margin-bottom: 20px;
}

.info-row:last-child {
  margin-bottom: 0;
}

.info-item {
  flex: 1;
  display: flex;
  flex-direction: column;
  margin-right: 40px;
}

.info-item:last-child {
  margin-right: 0;
}

.info-label {
  font-size: 14px;
  color: #666;
  margin-bottom: 8px;
  font-weight: 500;
}

.info-value {
  font-size: 14px;
  color: #262626;
  line-height: 1.5;
}

/* data */
.data-details-section {
  background: white;
  border-radius: 0;
  padding: 20px;
  border-top: 1px solid #f0f0f0;
  box-shadow: none;
}

.dataset-title {
  font-size: 14px;
  color: #262626;
  margin: 20px 0 16px 0;
  font-weight: 500;
}

.dataset-table {
  border: 1px solid #e8e8e8;
  border-radius: 6px;
  overflow: hidden;
}

.dataset-table-header {
  display: grid;
  grid-template-columns: 80px 1fr 2fr;
  background: #f8f9fa;
  padding: 12px 16px;
  font-size: 14px;
  font-weight: 500;
  color: #666;
  border-bottom: 1px solid #e8e8e8;
}

.dataset-table-row {
  display: grid;
  grid-template-columns: 80px 1fr 2fr;
  padding: 12px 16px;
  font-size: 14px;
  color: #262626;
  border-bottom: 1px solid #f0f0f0;
}

.dataset-table-row:last-child {
  border-bottom: none;
}

.history-pagination {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

.col-no,
.col-name,
.col-effect {
  display: flex;
  align-items: center;
}

/* Validate model */
.validation-view {
  flex: 1;
  display: flex;
  flex-direction: column;
  background: #fff;
  border-radius: var(--common-border-radius) var(--common-border-radius) 0 0;
  overflow: hidden;
  min-height: 0;
}

.validation-config-container {
  flex: 1;
  padding: 20px;
  overflow: auto;
}

.validation-content-block {
  background: #fff;
  width: 100%;
  overflow: hidden;
  padding-bottom: 40px;
}

.validation-view .breadcrumb {
  margin: 0;
}

/* model */
.model-selection-section {
  padding: 20px 20px 0;
}

.model-info-inputs {
  display: flex;
  gap: 16px;
  max-width: 500px;
}

.model-name-select,
.model-version-select {
  flex: 1;
}

.model-name-select :deep(.el-select__wrapper) {
  background: white;
  border: 1px solid #e8e8e8;
  border-radius: 6px;
  box-shadow: none;
}

.model-version-select :deep(.el-select__wrapper) {
  background: white;
  border: 1px solid #e8e8e8;
  border-radius: 6px;
  box-shadow: none;
}

.model-name-select :deep(.el-select__wrapper:hover),
.model-version-select :deep(.el-select__wrapper:hover) {
  border-color: #409eff;
}

.model-name-select :deep(.el-select__wrapper.is-focused),
.model-version-select :deep(.el-select__wrapper.is-focused) {
  border-color: #409eff;
  box-shadow: 0 0 0 2px rgba(64, 158, 255, 0.1);
}

/* and value configuration */
.upload-threshold-section {
  display: flex;
  gap: 40px;
  padding: 20px;
  border-top: 1px solid #f0f0f0;
  align-items: flex-start;
  width: 100%;
}

.image-upload-area {
  flex: 2;
  min-width: 600px;
  max-width: 800px;
}

.threshold-config-area {
  flex: 1;
  min-width: 350px;
  max-width: 450px;
  display: flex;
  flex-direction: column;
  height: 100%;
}

.threshold-section {
  width: 100%;
  margin-bottom: 16px;
}

.threshold-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-bottom: 16px;
}

.threshold-label {
  font-size: 14px;
  color: #666;
  font-weight: 500;
}

.threshold-value {
  font-size: 16px;
  color: #262626;
  font-weight: 600;
}

.threshold-slider {
  margin-bottom: 20px;
}

.threshold-slider :deep(.el-slider__runway) {
  background-color: #e8e8e8;
}

.threshold-slider :deep(.el-slider__bar) {
  background-color: #409eff;
}

.threshold-slider :deep(.el-slider__button) {
  border: 2px solid #409eff;
  background-color: white;
}

.threshold-info {
  display: flex;
  justify-content: space-between;
  align-items: center;
  margin-top: 16px;
}

.threshold-tag {
  display: flex;
  align-items: center;
}

.tag-label {
  font-size: 14px;
  color: #666;
}

.confidence-display {
  font-size: 14px;
  color: #262626;
  font-weight: 500;
}

/*  */
.upload-area {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 400px;
  border: 2px dashed #d9d9d9;
  border-radius: 8px;
  background: #fafafa;
  cursor: pointer;
  transition: all 0.3s;
}

.upload-area:hover {
  border-color: #409eff;
  background: #f0f9ff;
}

.upload-icon {
  margin-bottom: 20px;
}

.upload-btn {
  margin-bottom: 16px;
  background: #409eff;
  border-color: #409eff;
  padding: 10px 24px;
  border-radius: 6px;
}

.upload-tips {
  text-align: center;
}

.drag-tip {
  font-size: 14px;
  color: #666;
  margin: 0 0 8px 0;
}

.format-tip {
  font-size: 12px;
  color: #999;
  margin: 0;
  line-height: 1.4;
}

/*  */
.prediction-result {
  flex: 1;
  display: flex;
  align-items: center;
  justify-content: center;
  border: 1px solid #e8e8e8;
  border-radius: 8px;
  background: white;
  min-height: 200px;
  text-align: center;
}

.no-result-text {
  font-size: 14px;
  color: #999;
  font-style: italic;
}

/* to modeldialog */
.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
}

:deep(.el-form-item__label) {
  color: #262626;
  font-weight: 500;
}

:deep(.el-form-item.is-required .el-form-item__label::before) {
  content: '*';
  color: #f56c6c;
  margin-right: 4px;
}

:deep(.el-input__wrapper) {
  border-radius: 6px;
}

:deep(.el-select .el-input__wrapper) {
  border-radius: 6px;
}

:deep(.el-textarea__inner) {
  border-radius: 6px;
  font-family: inherit;
}

/*  */
.edit-view {
  height: 100%;
  display: flex;
  flex-direction: column;
  gap: 0;
  background: #fff;
  border-radius: var(--common-border-radius) var(--common-border-radius) 0 0;
  padding: 0;
  overflow: hidden;
}

.breadcrumb-nav {
  background: #fff;
  border-bottom: 1px solid #f0f0f0;
  padding: 16px 20px;
  display: flex;
  align-items: center;
  flex-shrink: 0;
}

.breadcrumb-item {
  color: var(--el-color-primary);
  cursor: pointer;
  font-size: 14px;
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
  color: #c0c4cc;
  margin: 0 8px;
}

.edit-content {
  flex: 1;
  background: #fff;
  padding: 16px 20px;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.training-form {
  max-width: 600px;
  flex: 1;
  overflow-y: auto;
  padding-right: 10px;
}

/* formfield */
.training-form :deep(.el-form-item) {
  margin-bottom: 16px;
}

.training-form :deep(.el-form-item__label) {
  font-weight: 500;
  color: #303133;
}

.training-form :deep(.el-input),
.training-form :deep(.el-select),
.training-form :deep(.el-input-number) {
  width: 480px;
}

/* Add task prompt / tip */
.status-hint {
  margin-bottom: 16px;
  flex-shrink: 0;
}

.status-hint :deep(.el-alert) {
  border-radius: 8px;
}

.status-hint :deep(.el-alert__title) {
  font-weight: 500;
  color: #1A53FF;
}

.status-hint :deep(.el-alert__description) {
  color: #606266;
  line-height: 1.5;
}

.form-actions {
  margin-top: 24px;
  padding-top: 16px;
  border-top: 1px solid #f0f0f0;
  display: flex;
  gap: 12px;
  flex-shrink: 0;
}

/* tableoperation : */
.operate {
  display: flex;
  flex-direction: row;
  flex-wrap: nowrap;
  align-items: center;
  justify-content: flex-end;
  white-space: nowrap;

  span {
    font-size: 14px;
    margin-left: 4px;
  }
}

/* Add trainingtaskdialog */
.dialog-footer {
  display: flex;
  justify-content: flex-end;
  gap: 12px;
  padding-top: 16px;
}

/* dialogformfield */
:deep(.el-form-item__label) {
  font-weight: 500;
  color: #303133;
}

:deep(.el-input),
:deep(.el-select),
:deep(.el-input-number) {
  width: 100%;
}

:deep(.el-textarea__inner) {
  font-family: 'Monaco', 'Menlo', 'Ubuntu Mono', monospace;
  font-size: 12px;
}

/* dataset item */
.dataset-option {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 4px 0;
}

.dataset-name {
  font-weight: 500;
  color: #303133;
  font-size: 14px;
}

.dataset-info {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
}

.dataset-type {
  color: #606266;
}

.dataset-progress {
  color: #409eff;
  font-weight: 500;
}

.algorithm-option {
  display: flex;
  flex-direction: column;
}

.algorithm-name {
  font-weight: 600;
  color: #262626;
}

.algorithm-meta {
  font-size: 12px;
  color: #8c8c8c;
  display: flex;
  gap: 12px;
  margin-top: 2px;
}

/* dataset */
:deep(.el-select-dropdown__item) {
  padding: 8px 12px;
}

:deep(.el-select-dropdown__item.selected) {
  background-color: #f0f9ff;
  color: #1A53FF;
}

:deep(.el-select-dropdown__item:hover) {
  background-color: #f5f7fa;
}

/* SSH */
.ssh-terminal-container {
  position: sticky;
  top: 20px;
  width: 65%;
  height: 1000px;
  background: white;
  border-radius: 8px;
  box-shadow: 0 2px 8px rgba(0, 0, 0, 0.1);
  display: flex;
  flex-direction: column;
  overflow: hidden;
  flex-shrink: 0;
  z-index: 10;
}

.terminal-header {
  display: flex;
  justify-content: space-between;
  align-items: center;
  padding: 15px 20px;
  background: #f8f9fa;
  border-bottom: 1px solid #e9ecef;
  border-radius: 8px 8px 0 0;
}

.terminal-title {
  margin: 0;
  font-size: 16px;
  font-weight: 600;
  color: #262626;
}

.terminal-controls {
  display: flex;
  gap: 8px;
}

.terminal-content {
  flex: 1;
  background: #1e1e1e;
  color: #ffffff;
  font-family: 'Consolas', 'Monaco', 'Courier New', monospace;
  font-size: 14px;
  line-height: 1.4;
  padding: 15px;
  overflow-y: auto;
  display: flex;
  flex-direction: column;
}

.terminal-output {
  flex: 1;
  overflow-y: auto;
  margin-bottom: 10px;
}

.terminal-line {
  margin-bottom: 4px;
  white-space: pre-wrap;
  word-break: break-word;
  line-height: 1.4;
  display: block;
}

.terminal-prompt {
  color: #00ff00;
  font-weight: bold;
}

.terminal-info {
  color: #17a2b8;
  font-weight: bold;
}

.terminal-success {
  color: #28a745;
  font-weight: bold;
}

.terminal-warning {
  color: #ffc107;
  font-weight: bold;
}

.terminal-error {
  color: #dc3545;
  font-weight: bold;
}

.terminal-response {
  color: #e9ecef;
  margin-left: 0;
}

.terminal-input-line {
  display: flex;
  align-items: center;
  margin-top: auto;
}

.terminal-input {
  flex: 1;
  background: transparent;
  border: none;
  outline: none;
  color: #ffffff;
  font-family: inherit;
  font-size: inherit;
  margin-left: 5px;
}

.terminal-input::placeholder {
  color: #6c757d;
}

.disabled-hint {
  flex: 1;
  color: #c0c4cc;
}

/* - :deep() v-html */
.terminal-output :deep(.terminal-dir) {
  color: #5dade2 !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-file) {
  color: #f8c471 !important;
}

.terminal-output :deep(.terminal-path) {
  color: #85c1e9 !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-user) {
  color: #58d68d !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-host) {
  color: #f7dc6f !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-interface) {
  color: #bb8fce !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-ip) {
  color: #7fb3d3 !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-gpu-header) {
  color: #76d7c4 !important;
}

.terminal-output :deep(.terminal-gpu-name) {
  color: #f39c12 !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-temp) {
  color: #e74c3c !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-power) {
  color: #f1c40f !important;
}

.terminal-output :deep(.terminal-memory) {
  color: #9b59b6 !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-util) {
  color: #2ecc71 !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-python) {
  color: #3498db !important;
}

.terminal-output :deep(.terminal-package) {
  color: #e67e22 !important;
}

.terminal-output :deep(.terminal-env) {
  color: #27ae60 !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-comment) {
  color: #95a5a6 !important;
  font-style: italic;
}

.terminal-output :deep(.terminal-config) {
  color: #f39c12 !important;
}

.terminal-output :deep(.terminal-process) {
  color: #ecf0f1 !important;
}

.terminal-output :deep(.terminal-header) {
  color: #bdc3c7 !important;
  font-weight: bold;
}

/* YOLOtrainingrelated */
.terminal-output :deep(.terminal-training) {
  color: #f39c12 !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-epoch) {
  color: #3498db !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-progress) {
  color: #2ecc71 !important;
}

.terminal-output :deep(.terminal-metrics) {
  color: #ecf0f1 !important;
  font-family: 'Courier New', monospace;
}

.terminal-output :deep(.terminal-validation) {
  color: #9b59b6 !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-prediction) {
  color: #e67e22 !important;
  font-weight: bold;
}

.terminal-output :deep(.terminal-help) {
  color: #95a5a6 !important;
}

/* YOLO */
.terminal-output :deep(.terminal-yolo-output) {
  display: block;
  line-height: 1.6;
  margin: 8px 0;
}

.terminal-output :deep(.terminal-yolo-output br) {
  display: block;
  margin: 4px 0;
  content: "";
}

.terminal-output :deep(.terminal-epoch-block) {
  display: block;
  margin: 8px 0;
  padding: 4px 0;
  border-left: 3px solid #3498db;
  padding-left: 8px;
}

.terminal-output :deep(.terminal-metrics-table) {
  display: block;
  margin: 4px 0;
  font-family: 'Courier New', monospace;
  background-color: rgba(52, 152, 219, 0.1);
  padding: 4px 8px;
  border-radius: 4px;
}

.terminal-output :deep(.terminal-metrics-header) {
  display: block;
  color: #bdc3c7 !important;
  font-weight: bold;
  margin-bottom: 2px;
}

.terminal-output :deep(.terminal-metrics-row) {
  display: block;
  color: #ecf0f1 !important;
}

/*  */
.terminal-output :deep(.terminal-download) {
  color: #27ae60 !important;
  font-weight: bold;
}

.terminal-output :deep(.download-link) {
  color: #3498db !important;
  text-decoration: underline;
  cursor: pointer;
}

.terminal-output :deep(.download-link:hover) {
  color: #2980b9 !important;
}

/* dataset dialog */
.dataset-selector-content {
  max-height: 500px;
  overflow: hidden;
  display: flex;
  flex-direction: column;
}

.dataset-search {
  margin-bottom: 16px;
}

.dataset-list {
  flex: 1;
  overflow-y: auto;
  border: 1px solid #e4e7ed;
  border-radius: 6px;
  max-height: 400px;
}

.dataset-item {
  display: flex;
  align-items: center;
  padding: 12px 16px;
  border-bottom: 1px solid #f0f0f0;
  cursor: pointer;
  transition: background-color 0.3s;
}

.dataset-item:hover {
  background-color: #f5f7fa;
}

.dataset-item.selected {
  background-color: #ecf5ff;
  border-color: #409eff;
}

.dataset-item.disabled {
  cursor: not-allowed;
  background-color: #f5f7fa;
  color: #909399;
}

.dataset-item:last-child {
  border-bottom: none;
}

.dataset-checkbox {
  margin-right: 12px;
}

.dataset-content {
  flex: 1;
}

.dataset-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 4px;
}

.dataset-name {
  margin: 0;
  font-size: 14px;
  font-weight: 500;
  color: #303133;
}

.dataset-details {
  display: flex;
  align-items: center;
  gap: 12px;
  font-size: 12px;
  color: #606266;
}

.dataset-type {
  color: #909399;
}

.dataset-progress {
  color: #409eff;
  font-weight: 500;
}

.dataset-count {
  color: #67c23a;
}

.empty-dataset-hint {
  text-align: center;
  padding: 20px;
  color: #909399;
  background-color: #f8f9fa;
  border-radius: 6px;
  border: 1px dashed #e4e7ed;
}

/* trainingbuttonrelated */
.training-hint {
  margin-top: 8px;
  text-align: center;
}

.start-training-btn:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}
</style>
