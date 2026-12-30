<template>
  <aside class="inspector-pane" :aria-label="$tp('节点参数配置')">
    <div class="inspector-head">
      <div class="inspector-head-title">
        <span class="inspector-badge" :class="'is-' + headerMeta.tone">
          <el-icon><component :is="headerMeta.icon" /></el-icon>
        </span>
        <div class="inspector-head-text">
          <h3>{{ headerMeta.title }}</h3>
          <span>{{ headerMeta.subtitle }}</span>
        </div>
      </div>

      <div v-if="isDeviceLockedSelected" class="inspector-head-tools">
        <button type="button" class="icon-tool-btn" disabled :title="$tp('设备端步骤已锁定')" :aria-label="$tp('前移一步')">
          <el-icon><ArrowLeft /></el-icon>
        </button>
        <button type="button" class="icon-tool-btn" disabled :title="$tp('设备端步骤已锁定')" :aria-label="$tp('后移一步')">
          <el-icon><ArrowRight /></el-icon>
        </button>
        <button type="button" class="icon-tool-btn is-danger" disabled :title="$tp('设备端步骤已锁定')" :aria-label="$tp('删除节点')">
          <el-icon><Delete /></el-icon>
        </button>
      </div>

      <div v-else-if="activeStep" class="inspector-head-tools">
        <button
          type="button"
          class="icon-tool-btn"
          :disabled="disabled || activeStepIndex <= 0 || (activeStepIndex === 1 && !!steps[0]?.lineCrossing)"
          :title="$tp('前移一步')"
          :aria-label="$tp('前移一步')"
          @click="emit('move', { fromIndex: activeStepIndex, toIndex: activeStepIndex - 1 })"
        >
          <el-icon><ArrowLeft /></el-icon>
        </button>
        <button
          type="button"
          class="icon-tool-btn"
          :disabled="disabled || !!activeStep.lineCrossing || activeStepIndex >= steps.length - 1"
          :title="$tp('后移一步')"
          :aria-label="$tp('后移一步')"
          @click="emit('move', { fromIndex: activeStepIndex, toIndex: activeStepIndex + 1 })"
        >
          <el-icon><ArrowRight /></el-icon>
        </button>
        <button
          type="button"
          class="icon-tool-btn is-danger"
          :disabled="disabled"
          :title="$tp('删除节点')"
          :aria-label="$tp('删除节点')"
          @click="emit('remove', activeStepIndex)"
        >
          <el-icon><Delete /></el-icon>
        </button>
      </div>
    </div>

    <div ref="inspectorBodyRef" class="inspector-body">
      <!-- LOCKED DEVICE STEP 1 INSPECTOR (Device Mode) -->
      <template v-if="isDeviceLockedSelected">
        <div class="inspector-card is-locked">
          <div class="card-head">
            <span class="card-title locked-title">
              <el-icon><Lock /></el-icon>
              {{ $tp('设备端固定起点') }}
            </span>
            <span class="scope-chip">{{ $tp(dispatch ? '待下发' : '已部署') }}</span>
          </div>
          <dl class="kv-list">
            <dt>{{ $tp('设备端小模型') }}</dt>
            <dd data-i18n-ignore :title="deviceModelTitle">{{ deviceModelTitle }}</dd>
            <dt>{{ $tp('模型标识') }}</dt>
            <dd class="tabular is-wrap" data-i18n-ignore>{{ String(deviceModel?.modelId ?? '') }}</dd>
            <dt>{{ $tp('执行位置') }}</dt>
            <dd>{{ $tp('设备端（已锁定）') }}</dd>
          </dl>
          <p class="field-help">
            {{ $tp('首步在设备上运行，已锁定。后续步骤均在云端执行。') }}
          </p>
        </div>
      </template>

      <!-- SOURCE INSPECTOR (Cloud Mode Only) -->
      <template v-else-if="isSourceSelected">
        <el-alert
          v-if="!isEdit && targets.length > MAX_BATCH_CAMERAS"
          type="error"
          :closable="false"
          show-icon
          :title="$tp('单次批量最多配置 {max} 路摄像机，当前已选 {count} 路', { max: MAX_BATCH_CAMERAS, count: targets.length })"
        />

        <div class="inspector-card">
          <div class="card-head">
            <span class="card-title">{{ $tp('流程视频源') }}</span>
            <span class="card-meta tabular">{{ $tp('{count} 路', { count: targets.length }) }}</span>
          </div>

          <div v-if="!targets.length" class="empty-note">{{ $tp('未指定目标摄像机') }}</div>

          <div v-else class="camera-stream-list">
            <div v-for="target in targets" :key="targetCameraKey(target)" class="camera-stream-item">
              <div class="camera-stream-top">
                <strong data-i18n-ignore :title="targetDisplayName(target)">{{ targetDisplayName(target) }}</strong>
                <span class="proto-tag" data-i18n-ignore>{{ target.protocol }}</span>
              </div>

              <div v-if="target.streamError" class="inline-error">
                <span>{{ translateUiMessage(target.streamError) }}</span>
                <el-button link type="primary" size="small" :disabled="disabled" @click="emit('retry-stream', targetCameraKey(target))">
                  {{ $tp('重试') }}
                </el-button>
              </div>

              <span
                v-else-if="target.stream && !target.streamLoading && target.streams.length === 1"
                class="field-help"
              >{{ target.streams[0].name || $tp('主码流') }}</span>
              <el-select
                v-else
                :model-value="target.stream"
                size="default"
                :loading="target.streamLoading"
                :disabled="disabled || target.streamLoading"
                :placeholder="$tp(target.streams.length ? '选择视频源' : '无可用视频源')"
                @change="value => emit('update-target-stream', { targetKey: targetCameraKey(target), stream: value })"
              >
                <el-option
                  v-for="stream in target.streams"
                  :key="stream.streamId || 'main'"
                  :value="stream.streamId || 'main'"
                  :label="stream.name || $tp('主码流')"
                  :disabled="!stream.supported"
                />
              </el-select>
            </div>
          </div>
        </div>
      </template>

      <!-- CLOUD STEP INSPECTOR (Shared by Cloud Mode & Device Cloud Review Steps) -->
      <template v-else-if="activeStep">
        <el-alert
          v-if="activeStepErrors.length"
          type="warning"
          :closable="false"
          show-icon
          :title="activeStepErrors[0]"
        />

        <el-alert
          v-if="activeStep.kind === 'JEV'"
          type="info"
          :closable="false"
          show-icon
          :title="$tp('每次将当前画面和前序结果发给 Jev，可能产生费用。')"
        />

        <el-alert
          v-if="activeStep.kind !== 'SMALL' && !canReview"
          type="error"
          :closable="false"
          show-icon
          :title="$tp('当前账号未获得大模型目录授权，无法配置此节点，请删除后改用小模型或联系管理员。')"
        />

        <el-form label-position="top" :disabled="disabled" class="inspector-form" @submit.prevent>
          <!-- Cloud Small Model Configuration (Tenant-wide catalog, on-demand weight & compute) -->
          <template v-if="activeStep.kind === 'SMALL'">
            <el-form-item required>
              <template #label>
                <div class="label-with-action">
                  <span>{{ $tp('云端小模型') }}</span>
                  <el-button
                    link
                    type="primary"
                    size="small"
                    :icon="Refresh"
                    :loading="smallModelsLoading"
                    :disabled="disabled"
                    @click="emit('retry-models')"
                  >
                    {{ $tp('刷新目录') }}
                  </el-button>
                </div>
              </template>

              <el-popover
                :visible="catalogOpen"
                placement="left-start"
                :width="420"
                :offset="10"
                :show-arrow="false"
                :teleported="true"
                :popper-options="catalogPopperOptions"
                popper-class="small-model-catalog-popover"
              >
                <template #reference>
                  <button
                    ref="catalogTriggerRef"
                    type="button"
                    class="model-picker-trigger"
                    :class="{
                      'is-open': catalogOpen,
                      'is-empty': !hasSelectedSmallModelId,
                      'is-disabled': disabled,
                      'is-warn': Boolean(selectedSmallModelIssue)
                    }"
                    :disabled="disabled"
                    :aria-expanded="catalogOpen"
                    @click="toggleCatalog"
                  >
                    <template v-if="!hasSelectedSmallModelId">
                      <div class="model-picker-empty-row">
                        <span class="model-picker-placeholder">
                          {{ $tp(smallModelsLoading && !models.length ? '正在加载小模型目录…' : '请选择小模型') }}
                        </span>
                        <el-icon class="model-picker-arrow" :class="{ 'is-open': catalogOpen }">
                          <ArrowDown />
                        </el-icon>
                      </div>
                    </template>
                    <template v-else>
                      <div class="model-picker-selected">
                        <div class="model-picker-head">
                          <span
                            class="model-picker-name"
                            data-i18n-ignore
                            :title="selectedSmallDisplayName"
                          >
                            {{ selectedSmallDisplayName }}
                          </span>
                          <el-icon class="model-picker-arrow" :class="{ 'is-open': catalogOpen }">
                            <ArrowDown />
                          </el-icon>
                        </div>
                        <div class="model-picker-badges">
                          <span
                            v-if="activeSmallTypeMeta"
                            class="model-meta-pill is-type"
                            :class="'is-' + activeSmallTypeMeta.tone"
                          >
                            {{ $tp(activeSmallTypeMeta.label) }}
                          </span>
                          <span v-if="selectedSmallModel?.version != null" class="model-meta-pill is-version tabular">
                            v{{ selectedSmallModel.version }}
                          </span>
                          <span
                            v-if="selectedSmallSourceMeta"
                            class="model-meta-pill is-source"
                            :class="'is-' + selectedSmallSourceMeta.tone"
                          >
                            {{ $tp(selectedSmallSourceMeta.label) }}
                          </span>
                          <span v-if="selectedSmallModel && !selectedSmallModel.available" class="model-meta-pill is-unavail">
                            {{ $tp('暂不可选') }}
                          </span>
                          <span
                            v-else-if="smallModelsLoaded && !smallModelsLoading && !selectedSmallModel"
                            class="model-meta-pill is-unavail"
                          >
                            {{ $tp('不在目录中') }}
                          </span>
                        </div>
                        <div
                          v-if="selectedSmallModel?.trainingName && selectedSmallModel.trainingName !== selectedSmallModel.name"
                          class="model-picker-origin"
                          data-i18n-ignore
                          :title="selectedSmallModel.trainingName"
                        >
                          {{ $tp('原任务') }}：{{ selectedSmallModel.trainingName }}
                        </div>
                      </div>
                    </template>
                  </button>
                </template>

                <div ref="catalogPopRef" class="catalog-panel">
                  <div class="catalog-toolbar">
                    <el-input
                      ref="catalogSearchInputRef"
                      v-model="catalogSearch"
                      size="small"
                      clearable
                      :prefix-icon="Search"
                      :placeholder="$tp('按模型名称或原训练任务检索')"
                    />
                    <el-button
                      size="small"
                      plain
                      :icon="Refresh"
                      :loading="smallModelsLoading"
                      :disabled="disabled"
                      @click="emit('retry-models')"
                    >
                      {{ $tp('刷新') }}
                    </el-button>
                  </div>

                  <div class="catalog-type-tabs" role="tablist" :aria-label="$tp('按模型类型筛选')">
                    <button
                      v-for="tab in catalogTypeTabs"
                      :key="tab.value"
                      type="button"
                      role="tab"
                      class="catalog-type-tab"
                      :class="{ 'is-active': catalogTypeFilter === tab.value }"
                      :aria-selected="catalogTypeFilter === tab.value"
                      @click="catalogTypeFilter = tab.value"
                    >
                      <span>{{ $tp(tab.label) }}</span>
                      <em class="tabular">{{ tab.count }}</em>
                    </button>
                  </div>

                  <div v-if="smallModelsError" class="catalog-inline-error">
                    <span>{{ translateUiMessage(smallModelsError) }}</span>
                    <el-button link type="primary" size="small" :loading="smallModelsLoading" @click="emit('retry-models')">
                      {{ $tp('重试') }}
                    </el-button>
                  </div>

                  <div class="catalog-list">
                    <div v-if="smallModelsLoading && !models.length" class="catalog-empty">
                      <p class="catalog-empty-title">{{ $tp('正在加载小模型目录…') }}</p>
                    </div>

                    <div v-else-if="!models.length" class="catalog-empty">
                      <p class="catalog-empty-title">{{ $tp('当前目录暂无已完成的视觉小模型') }}</p>
                      <p class="catalog-empty-desc">
                        {{ $tp('完成视觉模型训练后即可直接在此选用，云端将按需准备文件并分配算力。') }}
                      </p>
                      <el-button size="small" plain :loading="smallModelsLoading" @click="emit('retry-models')">
                        {{ $tp('刷新目录') }}
                      </el-button>
                    </div>

                    <div v-else-if="!filteredCatalogModels.length" class="catalog-empty">
                      <p class="catalog-empty-title">{{ $tp('未找到匹配的小模型') }}</p>
                      <el-button link type="primary" size="small" @click="resetCatalogFilters">
                        {{ $tp('重置筛选') }}
                      </el-button>
                    </div>

                    <template v-else>
                      <button
                        v-for="model in filteredCatalogModels"
                        :key="model.modelId"
                        type="button"
                        class="catalog-item"
                        :class="{
                          'is-selected': isModelSelected(model),
                          'is-unavailable': !model.available
                        }"
                        :disabled="disabled || !model.available"
                        :aria-disabled="disabled || !model.available"
                        @click="pickCatalogModel(model)"
                      >
                        <div class="catalog-item-top">
                          <span class="catalog-item-name" data-i18n-ignore :title="model.name || model.modelId">
                            {{ model.name || model.modelId }}
                          </span>
                          <el-icon v-if="isModelSelected(model)" class="catalog-item-check">
                            <Check />
                          </el-icon>
                          <span v-else-if="!model.available" class="catalog-unavail-pill">
                            {{ $tp('不可选') }}
                          </span>
                        </div>

                        <div class="catalog-item-meta">
                          <span
                            v-if="SMALL_ANNOTATION_META[model.annotationType]"
                            class="model-meta-pill is-type"
                            :class="'is-' + SMALL_ANNOTATION_META[model.annotationType].tone"
                          >
                            {{ $tp(SMALL_ANNOTATION_META[model.annotationType].label) }}
                          </span>
                          <span v-if="model.version != null" class="model-meta-pill is-version tabular">
                            v{{ model.version }}
                          </span>
                          <span
                            v-if="SMALL_MODEL_SOURCE_META[model.source]"
                            class="model-meta-pill is-source"
                            :class="'is-' + SMALL_MODEL_SOURCE_META[model.source].tone"
                          >
                            {{ $tp(SMALL_MODEL_SOURCE_META[model.source].label) }}
                          </span>
                          <span v-if="isModelSelected(model) && !model.available" class="model-meta-pill is-unavail">
                            {{ $tp('当前已选 · 不可用') }}
                          </span>
                        </div>

                        <div
                          v-if="model.trainingName && model.trainingName !== model.name"
                          class="catalog-item-origin"
                          data-i18n-ignore
                          :title="model.trainingName"
                        >
                          {{ $tp('原任务') }}：{{ model.trainingName }}
                        </div>

                        <div
                          v-if="!model.available"
                          class="catalog-item-reason"
                          :title="modelUnavailableReason(model)"
                        >
                          {{ modelUnavailableReason(model) }}
                        </div>
                      </button>
                    </template>
                  </div>

                  <div class="catalog-footer">
                    <span class="tabular">
                      {{ $tp('共 {total} 个 · 可选 {available} 个', { total: models.length, available: availableSmallCount }) }}
                    </span>
                    <span v-if="catalogSearch.trim() || catalogTypeFilter !== 'ALL'" class="tabular">
                      {{ $tp('当前显示 {shown} 个', { shown: filteredCatalogModels.length }) }}
                    </span>
                  </div>
                </div>
              </el-popover>

              <div v-if="smallModelsError" class="inline-error">
                <span>{{ translateUiMessage(smallModelsError) }}</span>
                <el-button link type="primary" size="small" :disabled="disabled || smallModelsLoading" @click="emit('retry-models')">
                  {{ $tp('重试') }}
                </el-button>
              </div>
              <p v-else-if="selectedSmallModelIssue" class="field-warn">
                {{ selectedSmallModelIssue }}
              </p>
              <p v-else-if="smallModelsLoaded && !smallModelsLoading && !models.length" class="field-warn">
                {{ $tp('当前暂无已完成的视觉小模型，训练完成后可点击刷新目录选用。') }}
              </p>
              <p v-else-if="smallModelsLoaded && !smallModelsLoading && !availableSmallCount" class="field-warn">
                {{ $tp('目录中暂无可直接选用的小模型，可打开目录查看原因或刷新重试。') }}
              </p>

              <p v-if="distinctSmallCount > MAX_SMALL_WEIGHTS" class="field-warn">
                {{ $tp('同一流程最多使用 {max} 种小模型权重，当前已选 {count} 种。', { max: MAX_SMALL_WEIGHTS, count: distinctSmallCount }) }}
              </p>
            </el-form-item>

            <div
              v-if="canDraw"
              class="passage-rule-row"
              :class="{ 'is-configured': Boolean(activeStep.lineCrossing) }"
            >
              <template v-if="!activeStep.lineCrossing">
                <span class="passage-rule-title">{{ $tp('过线与区域') }}</span>
                <el-button
                  size="small"
                  plain
                  :disabled="disabled"
                  @click="emit('draw-passage')"
                >
                  {{ $tp('画线 / 画区域') }}
                </el-button>
              </template>
              <template v-else>
                <div class="passage-rule-head">
                  <span class="passage-rule-title">
                    <span class="passage-rule-dot" aria-hidden="true"></span>
                    {{ $tp('过线与区域') }}
                  </span>
                  <el-button
                    link
                    type="primary"
                    size="small"
                    :disabled="disabled"
                    :aria-label="$tp('编辑空间规则')"
                    @click="emit('draw-passage')"
                  >
                    {{ $tp('编辑') }}
                  </el-button>
                </div>
                <div class="passage-rule-stats">
                  <span
                    class="passage-stat-pill"
                    :class="{ 'is-active': Boolean(activeStep.lineCrossing.ax != null) }"
                  >
                    <span>{{ $tp('过线') }}</span>
                    <em class="tabular">{{ (activeStep.lineCrossing.ax != null ? 1 : 0) }}</em>
                  </span>
                  <span
                    class="passage-stat-pill"
                    :class="{ 'is-active': Boolean(activeStep.lineCrossing.zones?.length) }"
                  >
                    <span>{{ $tp('区域') }}</span>
                    <em class="tabular">{{ activeStep.lineCrossing.zones?.length || 0 }}</em>
                  </span>
                </div>
              </template>
            </div>

            <el-form-item v-if="!activeStep.lineCrossing">
              <template #label>
                <div class="label-with-action">
                  <span>{{ $tp(classFieldLabel) }}</span>
                  <span v-if="isActiveStepLabelsLoading" class="label-status">{{ $tp('加载类别中…') }}</span>
                </div>
              </template>

              <el-select
                class="class-multi-select"
                popper-class="cloud-flow-class-select-popper"
                :model-value="activeStep.classes"
                multiple
                clearable
                filterable
                collapse-tags
                collapse-tags-tooltip
                :max-collapse-tags="3"
                :loading="isActiveStepLabelsLoading"
                :disabled="disabled || !hasSelectedSmallModelId || isActiveStepLabelsLoading || (!classOptionItems.length && !activeStep.classes.length)"
                :placeholder="classSelectPlaceholder"
                @update:model-value="val => patchStep({ classes: val })"
              >
                <el-option
                  v-for="item in classOptionItems"
                  :key="item.value"
                  :value="item.value"
                  :label="item.label"
                >
                  <div class="class-option-row" :title="item.label">
                    <span class="class-option-text">{{ item.label }}</span>
                    <span v-if="item.isBackground && isActiveSmallSegmentation" class="class-bg-tag">
                      {{ $tp('默认排除') }}
                    </span>
                  </div>
                </el-option>
              </el-select>

              <div v-if="isActiveStepLabelsError" class="inline-error">
                <span>{{ translateUiMessage(smallLabelsError) }}</span>
                <el-button
                  link
                  type="primary"
                  size="small"
                  :disabled="disabled || isActiveStepLabelsLoading"
                  @click="emit('retry-labels', activeSmallModelId)"
                >
                  {{ $tp('重试') }}
                </el-button>
              </div>
              <p class="field-help">{{ classFieldHelp }}</p>
            </el-form-item>
          </template>

          <!-- Multimodal / Vision / Jev configuration -->
          <template v-else>
            <el-form-item :label="$tp('模型服务')" required>
              <div v-if="providerError && canReview" class="inline-error">
                <span>{{ translateUiMessage(providerError) }}</span>
                <el-button link type="primary" size="small" :disabled="disabled" @click="emit('retry-providers')">
                  {{ $tp('重试') }}
                </el-button>
              </div>
              <template v-else>
                <el-select
                  :model-value="activeStep.providerId !== '' && activeStep.providerId != null ? String(activeStep.providerId) : undefined"
                  filterable
                  :loading="providerLoading"
                  :disabled="disabled || !canReview || providerLoading"
                  :placeholder="$tp(kindProviders.length ? '请选择模型服务' : '暂无可用模型服务')"
                  @change="onProviderChange"
                >
                  <el-option
                    v-if="missingProviderOption"
                    :value="missingProviderOption.value"
                    :label="missingProviderOption.label"
                    disabled
                  />
                  <el-option
                    v-for="opt in kindProviders"
                    :key="String(opt.id)"
                    :value="String(opt.id)"
                    :label="formatProviderLabel(opt, t)"
                    :disabled="!opt.available"
                  >
                    <div class="provider-option-row">
                      <span class="provider-option-name" data-i18n-ignore>{{ formatProviderLabel(opt, t) }}</span>
                      <span v-if="opt.mediaCapability" class="provider-cap-tag">
                        {{ $tp(MEDIA_CAPABILITY_LABELS[opt.mediaCapability] || opt.mediaCapability) }}
                      </span>
                    </div>
                  </el-option>
                </el-select>

                <p v-if="canReview && !providerLoading && !kindProviders.some(o => o.available)" class="field-warn">
                  {{ $tp('当前目录中暂无已授权可用的{name}服务，请在大模型管理中检查配置与授权。', {
                    name: $tp(STEP_KIND_META[activeStep.kind].label)
                  }) }}
                </p>
                <p v-else-if="canReview && !providerLoading && activeStep.providerId && !selectedProvider?.available" class="field-warn">
                  {{ $tp('原配置模型「{name}」当前未授权或不可用，请重新选择。', {
                    name: activeStep.modelName || activeStep.providerId
                  }) }}
                </p>
                <p v-else-if="selectedProvider?.available && activeStep.kind !== 'JEV'" class="field-help">
                  <template v-if="String(selectedProvider.id) === '-1'">
                    {{ $tp('内置视觉服务 · {cap}。', { cap: $tp(MEDIA_CAPABILITY_LABELS[selectedProvider.mediaCapability] || '持续分析') }) }}
                  </template>
                  <template v-else>
                    {{ $tp('将{cap}发送给所选服务，可能产生费用。', { cap: $tp(MEDIA_CAPABILITY_LABELS[selectedProvider.mediaCapability] || '画面分析') }) }}
                  </template>
                </p>
              </template>
            </el-form-item>

            <el-form-item :label="$tp('判断条件')" required>
              <el-input
                :model-value="activeStep.prompt"
                type="textarea"
                :rows="4"
                :maxlength="MAX_PROMPT_LENGTH"
                show-word-limit
                :placeholder="promptPlaceholder"
                @update:model-value="val => patchStep({ prompt: val })"
              />
            </el-form-item>
          </template>
        </el-form>
      </template>

      <!-- END NODE SUMMARY INSPECTOR -->
      <template v-else>
        <div class="inspector-card">
          <div class="card-head">
            <span class="card-title">{{ $tp(isDeviceMode ? '复核流程总览' : '流程输出总览') }}</span>
            <span class="card-meta tabular">
              {{ isDeviceMode
                ? $tp('1 设备 + {count} 云端', { count: steps.length })
                : $tp('{count} / {max} 步', { count: steps.length, max: MAX_STEPS }) }}
            </span>
          </div>
          <dl class="kv-list">
            <dt>{{ $tp('告警步骤') }}</dt>
            <dd class="tabular">{{ $tp('{count} 个', { count: alertingItems.length }) }}</dd>
            <template v-if="isDeviceMode">
              <dt>{{ $tp('设备端模型') }}</dt>
              <dd data-i18n-ignore :title="deviceModelTitle">{{ deviceModelTitle }}</dd>
            </template>
            <template v-else-if="hasCaptureSettings">
              <dt>{{ $tp('采样频率') }}</dt>
              <dd class="tabular">{{ form.sampleFps }} fps</dd>
              <dt>{{ $tp('告警录像') }}</dt>
              <dd class="tabular">{{ $tp('前 {pre} 秒 / 后 {post} 秒', { pre: form.preSeconds, post: form.postSeconds }) }}</dd>
            </template>
          </dl>
          <p v-if="isDeviceMode" class="field-note">{{ $tp(UNIFIED_DEVICE_ALERT_HINT) }}</p>
          <el-button v-else size="small" plain @click="emit('select', 'source')">
            {{ $tp('查看视频源') }}
          </el-button>
        </div>

        <div class="inspector-card">
          <div class="card-head">
            <span class="card-title">{{ $tp('已开启告警的步骤') }}</span>
          </div>
          <div v-if="alertingItems.length" class="alert-step-list">
            <button
              v-for="item in alertingItems"
              :key="item.key"
              type="button"
              class="alert-step-link"
              @click="emit('select', item.key)"
            >
              <span class="alert-step-idx tabular">{{ item.num }}</span>
              <span class="alert-step-name" data-i18n-ignore>{{ item.label }}</span>
              <span v-if="item.meta" class="alert-step-meta tabular">{{ item.meta }}</span>
            </button>
          </div>
          <p v-else class="field-help">
            {{ $tp('当前没有步骤开启告警开关。可在任意步骤中按需开启。') }}
          </p>
        </div>
      </template>

      <CloudMoreSettings
        v-if="hasMoreSettings"
        :key="selectedKey"
        :customized="hasCustomSettings"
        :invalid="invalidSettings"
      >
        <!-- Device Locked Step 1: Device Alert Switch -->
        <div v-if="isDeviceLockedSelected" class="more-settings-group">
          <div class="more-group-head">
            <span class="more-group-title">{{ $tp('设备端告警开关') }}</span>
            <el-switch
              :model-value="deviceAlert"
              :disabled="disabled"
              :aria-label="$tp('开启设备端告警')"
              @update:model-value="val => emit('update-device-alert', val)"
            />
          </div>
          <p class="field-help">
            {{ $tp(deviceAlert
              ? '已开启：设备端命中后直接允许告警。'
              : '未开启：设备端命中仅触发后续云端复核，不直接告警。') }}
          </p>
          <p class="field-note">{{ $tp(UNIFIED_DEVICE_ALERT_HINT) }}</p>
        </div>

        <!-- Camera Source: Sample FPS & Recording Settings -->
        <el-form
          v-else-if="isSourceSelected"
          label-position="top"
          :disabled="disabled"
          class="inspector-form more-settings-form"
          @submit.prevent
        >
          <div class="more-settings-group">
            <el-form-item :label="$tp('采样频率（帧/秒）')" required>
              <el-input-number
                :model-value="form.sampleFps"
                :min="MIN_SAMPLE_FPS"
                :max="MAX_SAMPLE_FPS"
                :step="0.2"
                :precision="1"
                :value-on-clear="1"
                controls-position="right"
                @update:model-value="val => emit('update-form', { sampleFps: val })"
              />
              <p class="field-help">
                {{ $tp('1 帧/秒表示每秒取 1 张画面分析，不改变录像帧率。') }}
              </p>
            </el-form-item>
          </div>

          <div class="more-settings-group">
            <div class="more-group-head">
              <span class="more-group-title">{{ $tp('告警前后录像（秒）') }}</span>
              <el-button
                link
                type="primary"
                size="small"
                :disabled="disabled"
                @click="emit('update-form', { preSeconds: 15, postSeconds: 15 })"
              >
                {{ $tp('前后各 15 秒') }}
              </el-button>
            </div>
            <div class="pair-grid">
              <el-form-item :label="$tp('告警前')" required>
                <el-input-number
                  :model-value="form.preSeconds"
                  :min="MIN_PRE_SECONDS"
                  :max="MAX_PRE_SECONDS"
                  :precision="0"
                  :value-on-clear="5"
                  controls-position="right"
                  @update:model-value="val => emit('update-form', { preSeconds: val })"
                />
              </el-form-item>
              <el-form-item :label="$tp('告警后')" required>
                <el-input-number
                  :model-value="form.postSeconds"
                  :min="MIN_POST_SECONDS"
                  :max="MAX_POST_SECONDS"
                  :precision="0"
                  :value-on-clear="10"
                  controls-position="right"
                  @update:model-value="val => emit('update-form', { postSeconds: val })"
                />
              </el-form-item>
            </div>
          </div>
        </el-form>

        <!-- Model Step: Entering Condition, Alert, Confidence, Area Ratio, Report Interval -->
        <el-form
          v-else-if="activeStep"
          label-position="top"
          :disabled="disabled"
          class="inspector-form more-settings-form"
          @submit.prevent
        >
          <div v-if="showStepWhenControl" class="more-settings-group">
            <div class="more-group-head">
              <span class="more-group-title">{{ $tp('进入条件') }}</span>
              <span v-if="activeStepIndex === 1 && steps[0]?.lineCrossing" class="when-fixed-chip">
                {{ $tp('规则触发后继续') }}
              </span>
              <span v-else class="card-meta">{{ $tp('连线规则') }}</span>
            </div>
            <p v-if="activeStepIndex === 1 && steps[0]?.lineCrossing" class="field-help">
              {{ $tp('过线、入区或满足区域条件后，执行本节点。') }}
            </p>
            <template v-else>
              <el-radio-group
                :model-value="activeStepWhen"
                size="small"
                class="full-radio-group"
                @update:model-value="val => patchStep({ when: val })"
              >
                <el-radio-button value="ALWAYS">{{ $tp('始终继续') }}</el-radio-button>
                <el-radio-button value="HIT">{{ $tp('命中后继续') }}</el-radio-button>
              </el-radio-group>
              <p class="field-help">
                {{ $tp(activeStepWhen === 'HIT'
                  ? '仅当上一步命中时，才继续执行本节点。'
                  : '无论上一步是否命中，均继续执行本节点。') }}
              </p>
            </template>
          </div>

          <div class="more-settings-group">
            <div class="more-group-head">
              <span class="more-group-title">{{ $tp('本节点告警') }}</span>
              <el-switch
                :model-value="activeStep.alert"
                :aria-label="$tp('开启本节点告警')"
                @update:model-value="val => patchStep({ alert: val }, true)"
              />
            </div>
            <p class="field-help">
              <template v-if="isDeviceMode">{{ $tp(UNIFIED_DEVICE_ALERT_HINT) }}</template>
              <template v-else>
                {{ $tp(activeStep.alert
                  ? '本节点命中时告警。可同时开启多个节点。'
                  : '此步骤只传递判断结果，不告警。') }}
              </template>
            </p>

            <el-form-item :label="$tp(activeStep.kind === 'JEV' ? '条件成立概率阈值（0.01 - 1）' : '置信度阈值（0.01 - 1）')" required>
              <div class="slider-input-row">
                <el-slider
                  :model-value="Number(activeStep.confidence) || 0.5"
                  :min="MIN_CONFIDENCE"
                  :max="MAX_CONFIDENCE"
                  :step="0.01"
                  :show-tooltip="false"
                  @update:model-value="val => patchStep({ confidence: val })"
                />
                <el-input-number
                  :model-value="activeStep.confidence"
                  :min="MIN_CONFIDENCE"
                  :max="MAX_CONFIDENCE"
                  :step="0.05"
                  :precision="2"
                  :value-on-clear="defaultConfidenceForKind(activeStep.kind)"
                  controls-position="right"
                  @update:model-value="val => patchStep({ confidence: val })"
                />
              </div>
            </el-form-item>

            <el-form-item
              v-if="activeStep.kind === 'SMALL' && isActiveSmallSegmentation"
              :label="$tp('最小画面占比（0 - 100%）')"
              required
            >
              <div class="slider-input-row">
                <el-slider
                  :model-value="minAreaPercent"
                  :min="MIN_AREA_PERCENT"
                  :max="MAX_AREA_PERCENT"
                  :step="0.1"
                  :show-tooltip="false"
                  @update:model-value="onMinAreaPercentChange"
                />
                <el-input-number
                  :model-value="minAreaPercent"
                  :min="MIN_AREA_PERCENT"
                  :max="MAX_AREA_PERCENT"
                  :step="0.1"
                  :precision="1"
                  :value-on-clear="DEFAULT_MIN_AREA_PERCENT"
                  controls-position="right"
                  @update:model-value="onMinAreaPercentChange"
                />
              </div>
              <p class="field-help">
                {{ $tp('分割区域占整幅画面的最小比例（默认 1%，0% 表示不限制占比）。') }}
              </p>
            </el-form-item>

            <el-form-item v-if="!isDeviceMode" :label="$tp('告警上报间隔（秒）')" required>
              <el-input-number
                :model-value="activeStep.reportInterval"
                :min="MIN_INTERVAL"
                :max="MAX_INTERVAL"
                :step="5"
                :precision="0"
                :value-on-clear="30"
                controls-position="right"
                @update:model-value="val => patchStep({ reportInterval: val })"
              />
            </el-form-item>
          </div>
        </el-form>
      </CloudMoreSettings>
    </div>
  </aside>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, onMounted, ref, unref, watch } from 'vue'
import {
  Aim,
  ArrowDown,
  ArrowLeft,
  ArrowRight,
  Check,
  CircleCheck,
  Connection,
  Delete,
  Lock,
  MagicStick,
  Refresh,
  Search,
  VideoCamera,
  View
} from '@element-plus/icons-vue'
import { currentLocale, translatePhrase as t, translateUiMessage } from '@/i18n'
import CloudMoreSettings from './CloudMoreSettings.vue'
import { detectionClassLabel } from '@/i18n/detectionClasses'
import {
  DEFAULT_MIN_AREA_PERCENT,
  DEFAULT_MIN_AREA_RATIO,
  DEFAULT_SMALL_ANNOTATION_TYPE,
  MAX_AREA_PERCENT,
  MAX_AREA_RATIO,
  MAX_BATCH_CAMERAS,
  MAX_CONFIDENCE,
  MAX_INTERVAL,
  MAX_POST_SECONDS,
  MAX_PRE_SECONDS,
  MAX_PROMPT_LENGTH,
  MAX_SAMPLE_FPS,
  MAX_SMALL_WEIGHTS,
  MAX_STEPS,
  MEDIA_CAPABILITY_LABELS,
  MIN_AREA_PERCENT,
  MIN_AREA_RATIO,
  MIN_CONFIDENCE,
  MIN_INTERVAL,
  MIN_POST_SECONDS,
  MIN_PRE_SECONDS,
  MIN_SAMPLE_FPS,
  SMALL_ANNOTATION_META,
  SMALL_ANNOTATION_TYPES,
  SMALL_MODEL_SOURCE_META,
  STEP_KIND_META,
  UNIFIED_DEVICE_ALERT_HINT,
  areaRatioToPercent,
  FLOW_DEFAULTS,
  hasSmallSteps,
  sourceSettingErrors,
  stepSettingErrors,
  defaultConfidenceForKind,
  findFlowProvider,
  findSmallModel,
  formatProviderLabel,
  hasModelId,
  isBackgroundClassLabel,
  isSegmentationType,
  isTechnicalBackgroundLabel,
  normalizeAnnotationType,
  normalizeModelId,
  percentToAreaRatio,
  providersByKind,
  resolveStepAnnotationType,
  targetCameraKey,
  targetDisplayName
} from './cloudFlowState.mjs'

const props = defineProps({
  isDeviceMode: { type: Boolean, default: false },
  deviceModel: { type: Object, default: null },
  deviceAlert: { type: Boolean, default: false },
  dispatch: { type: Boolean, default: false },
  selectedKey: { type: String, required: true },
  steps: { type: Array, required: true },
  targets: { type: Array, default: () => [] },
  form: { type: Object, required: true },
  isEdit: { type: Boolean, default: false },
  canReview: { type: Boolean, default: false },
  disabled: { type: Boolean, default: false },
  models: { type: Array, default: () => [] },
  smallModelsLoading: { type: Boolean, default: false },
  smallModelsLoaded: { type: Boolean, default: false },
  smallModelsError: { type: String, default: '' },
  smallLabelsLoading: { type: Boolean, default: false },
  smallLabelsError: { type: String, default: '' },
  smallLabelsTargetId: { type: String, default: '' },
  providers: { type: Array, default: () => [] },
  providerLoading: { type: Boolean, default: false },
  providerError: { type: String, default: '' },
  stepErrors: { type: Object, default: () => ({}) },
  distinctSmallCount: { type: Number, default: 0 }
})

const emit = defineEmits([
  'draw-passage',
  'select',
  'move',
  'remove',
  'update-step',
  'update-device-alert',
  'update-form',
  'update-target-stream',
  'retry-stream',
  'retry-models',
  'retry-labels',
  'retry-providers'
])

const inspectorBodyRef = ref(null)
const catalogOpen = ref(false)
const catalogSearch = ref('')
const catalogTypeFilter = ref('ALL')
const catalogTriggerRef = ref(null)
const catalogPopRef = ref(null)
const catalogSearchInputRef = ref(null)

const catalogPopperOptions = {
  modifiers: [
    {
      name: 'flip',
      options: {
        fallbackPlacements: ['bottom-end', 'bottom-start', 'top-end', 'top-start']
      }
    },
    {
      name: 'preventOverflow',
      options: {
        padding: 12
      }
    }
  ]
}

const isDeviceLockedSelected = computed(() => props.isDeviceMode && props.selectedKey === 'device')
const isSourceSelected = computed(() => !props.isDeviceMode && props.selectedKey === 'source')
const deviceModelTitle = computed(() =>
  String(props.deviceModel?.modelName || props.deviceModel?.modelId || t('设备端小模型'))
)

const availableSmallCount = computed(() => props.models.filter(model => model.available).length)

const activeStepIndex = computed(() => props.steps.findIndex(step => step._key === props.selectedKey))
const activeStep = computed(() => (activeStepIndex.value >= 0 ? props.steps[activeStepIndex.value] : null))
const activeStepErrors = computed(() => (activeStep.value ? (props.stepErrors[activeStep.value._key] || []) : []))
const activeStepWhen = computed(() => (activeStep.value?.when === 'HIT' ? 'HIT' : 'ALWAYS'))
const showStepWhenControl = computed(() => Boolean(activeStep.value) && (props.isDeviceMode || activeStepIndex.value > 0))
// Pure large-model flows use the service's adaptive window.
const hasCaptureSettings = computed(() => !props.steps.length || hasSmallSteps(props.steps))
const invalidSettings = computed(() => {
  if (isSourceSelected.value) return sourceSettingErrors(props.form).length > 0
  if (!activeStep.value) return false
  return stepSettingErrors(activeStep.value, isActiveSmallSegmentation.value, props.isDeviceMode).length > 0
})
const hasMoreSettings = computed(() => isDeviceLockedSelected.value || Boolean(activeStep.value) ||
  (isSourceSelected.value && (hasCaptureSettings.value || invalidSettings.value)))
const hasCustomSettings = computed(() => {
  if (isDeviceLockedSelected.value) return props.deviceAlert
  if (isSourceSelected.value) return Object.keys(FLOW_DEFAULTS).some(key => props.form[key] !== FLOW_DEFAULTS[key])
  const step = activeStep.value
  if (!step) return false
  return step.when === 'HIT' || step.alert !== (activeStepIndex.value === props.steps.length - 1) ||
    step.confidence !== defaultConfidenceForKind(step.kind) ||
    (isActiveSmallSegmentation.value && step.minAreaRatio !== DEFAULT_MIN_AREA_RATIO) ||
    (!props.isDeviceMode && step.reportInterval !== 30)
})

const activeSmallModelId = computed(() => (
  activeStep.value?.kind === 'SMALL' ? normalizeModelId(activeStep.value.modelId) : ''
))
const hasSelectedSmallModelId = computed(() => activeSmallModelId.value !== '')

const selectedSmallModel = computed(() =>
  activeStep.value?.kind === 'SMALL' ? findSmallModel(props.models, activeStep.value.modelId) : null
)

const activeSmallAnnotationType = computed(() => (
  activeStep.value?.kind === 'SMALL' ? resolveStepAnnotationType(activeStep.value, props.models) : ''
))
const canDraw = computed(() => !props.isDeviceMode && props.targets.length === 1 &&
  activeStepIndex.value === 0 && activeSmallAnnotationType.value === 'object_detection' &&
  selectedSmallModel.value?.available && (activeStep.value?.lineCrossing || Object.keys(selectedSmallModel.value.labels || {}).length > 0))
const activeSmallTypeMeta = computed(() => (
  activeSmallAnnotationType.value ? SMALL_ANNOTATION_META[activeSmallAnnotationType.value] || null : null
))
const isActiveSmallSegmentation = computed(() => isSegmentationType(activeSmallAnnotationType.value))

const selectedSmallSourceMeta = computed(() => {
  const source = selectedSmallModel.value?.source
  return source ? SMALL_MODEL_SOURCE_META[source] || null : null
})

const selectedSmallDisplayName = computed(() => (
  selectedSmallModel.value?.name || activeStep.value?.modelName || activeSmallModelId.value
))

const selectedSmallModelIssue = computed(() => {
  if (activeStep.value?.kind !== 'SMALL') return ''
  if (!props.smallModelsLoaded || props.smallModelsLoading || !hasSelectedSmallModelId.value) return ''
  if (!selectedSmallModel.value) {
    return t('当前模型「{name}」不在目录中，请重新选择。', { name: selectedSmallDisplayName.value })
  }
  if (!selectedSmallModel.value.available) {
    if (selectedSmallModel.value.reason) {
      return t('当前模型「{name}」暂不可选：{reason}', {
        name: selectedSmallDisplayName.value,
        reason: translateUiMessage(selectedSmallModel.value.reason)
      })
    }
    return t('当前模型「{name}」暂不可用，请重新选择。', { name: selectedSmallDisplayName.value })
  }
  return ''
})

const searchMatchedModels = computed(() => {
  const keyword = catalogSearch.value.trim().toLowerCase()
  if (!keyword) return props.models
  return props.models.filter(model => {
    const nameMatch = String(model.name || '').toLowerCase().includes(keyword)
    const trainingMatch = String(model.trainingName || '').toLowerCase().includes(keyword)
    return nameMatch || trainingMatch
  })
})

const catalogTypeTabs = computed(() => {
  const counts = { ALL: searchMatchedModels.value.length }
  for (const type of SMALL_ANNOTATION_TYPES) counts[type] = 0
  for (const model of searchMatchedModels.value) {
    const type = normalizeAnnotationType(model.annotationType) || DEFAULT_SMALL_ANNOTATION_TYPE
    counts[type] = (counts[type] || 0) + 1
  }
  return [
    { value: 'ALL', label: '全部', count: counts.ALL },
    ...SMALL_ANNOTATION_TYPES.map(type => ({
      value: type,
      label: SMALL_ANNOTATION_META[type].label,
      count: counts[type] || 0
    }))
  ]
})

const filteredCatalogModels = computed(() => {
  const list = catalogTypeFilter.value === 'ALL'
    ? searchMatchedModels.value
    : searchMatchedModels.value.filter(
      model => (normalizeAnnotationType(model.annotationType) || DEFAULT_SMALL_ANNOTATION_TYPE) === catalogTypeFilter.value
    )
  const available = []
  const unavailable = []
  for (const model of list) {
    if (model.available) available.push(model)
    else unavailable.push(model)
  }
  return [...available, ...unavailable]
})

const isActiveStepLabelsLoading = computed(() =>
  Boolean(props.smallLabelsLoading && activeSmallModelId.value && props.smallLabelsTargetId === activeSmallModelId.value)
)

const isActiveStepLabelsError = computed(() =>
  Boolean(props.smallLabelsError && activeSmallModelId.value && props.smallLabelsTargetId === activeSmallModelId.value)
)

const classOptionItems = computed(() => {
  const rawLabels = selectedSmallModel.value?.labels
  const entries = rawLabels && typeof rawLabels === 'object' && !Array.isArray(rawLabels)
    ? Object.entries(rawLabels)
        .filter(([key]) => String(key).trim() !== '' && Number.isInteger(Number(key)))
        .sort((a, b) => Number(a[0]) - Number(b[0]))
    : []

  const seenValues = new Set()
  const foreground = []
  const background = []

  for (const [key, rawLabel] of entries) {
    const value = Number(key)
    if (seenValues.has(value)) continue
    seenValues.add(value)
    const rawStr = rawLabel == null ? '' : String(rawLabel)
    const rawIsBg = isBackgroundClassLabel(rawStr)
    const localized = rawIsBg && isTechnicalBackgroundLabel(rawStr)
      ? t('背景')
      : (detectionClassLabel(rawStr, unref(currentLocale)) || rawStr || t('类别 #{id}', { id: value }))
    const isBackground = rawIsBg || isBackgroundClassLabel(localized)
    const option = { value, label: localized, isBackground }
    if (isActiveSmallSegmentation.value && isBackground) {
      background.push(option)
    } else {
      foreground.push(option)
    }
  }

  const ordered = isActiveSmallSegmentation.value ? [...foreground, ...background] : foreground

  if (activeStep.value?.kind === 'SMALL' && Array.isArray(activeStep.value.classes)) {
    for (const id of activeStep.value.classes) {
      if (!Number.isInteger(id) || seenValues.has(id)) continue
      seenValues.add(id)
      ordered.push({
        value: id,
        label: t('类别 #{id}', { id }),
        isBackground: false
      })
    }
  }

  return ordered
})

const hasExplicitBackgroundSelected = computed(() => {
  if (!isActiveSmallSegmentation.value || !activeStep.value?.classes?.length) return false
  const bgValues = new Set(classOptionItems.value.filter(item => item.isBackground).map(item => item.value))
  return activeStep.value.classes.some(id => bgValues.has(id))
})

const classFieldLabel = computed(() => {
  if (activeSmallAnnotationType.value === 'image_classification') return '目标分类类别'
  if (isActiveSmallSegmentation.value) return '目标分割类别'
  return '目标检测类别'
})

const classSelectPlaceholder = computed(() => {
  if (!hasSelectedSmallModelId.value) return t('请先选择小模型')
  if (isActiveStepLabelsLoading.value) return t('正在加载类别…')
  if (isActiveStepLabelsError.value) return t('类别加载失败，请重试')
  if (!classOptionItems.value.length) return t('当前模型暂无可选类别')
  if (isActiveSmallSegmentation.value) return t('全部前景类别（默认排除背景）')
  return t('全部类别')
})

const classFieldHelp = computed(() => {
  if (!hasSelectedSmallModelId.value) {
    return t('选择小模型后可勾选关注类别，留空匹配全部。')
  }
  if (isActiveSmallSegmentation.value) {
    if (hasExplicitBackgroundSelected.value) {
      return t('已手动包含背景类别。')
    }
    return t('留空默认匹配全部前景类别（排除背景），也可手动勾选。')
  }
  return t('留空表示匹配全部类别。')
})

const minAreaPercent = computed(() => {
  if (!activeStep.value) return DEFAULT_MIN_AREA_PERCENT
  return areaRatioToPercent(activeStep.value.minAreaRatio)
})

const kindProviders = computed(() => {
  if (!activeStep.value || activeStep.value.kind === 'SMALL') return []
  return providersByKind(props.providers, activeStep.value.kind)
})

const selectedProvider = computed(() => {
  if (!activeStep.value || activeStep.value.kind === 'SMALL') return null
  return findFlowProvider(props.providers, activeStep.value.kind, activeStep.value.providerId)
})

const missingProviderOption = computed(() => {
  if (!activeStep.value || activeStep.value.kind === 'SMALL') return null
  const id = activeStep.value.providerId
  if (id === '' || id == null || selectedProvider.value) return null
  return {
    value: String(id),
    label: `${activeStep.value.modelName || id} · ${t('不可用')}`
  }
})

const alertingItems = computed(() => {
  const list = []
  if (props.isDeviceMode && props.deviceAlert) {
    list.push({
      key: 'device',
      num: '01',
      label: `${t('设备端')} · ${deviceModelTitle.value}`,
      meta: t('设备')
    })
  }
  props.steps.forEach((step, index) => {
    if (!step.alert) return
    const metaLabel = step.kind === 'SMALL' && resolveStepAnnotationType(step, props.models)
      ? t(SMALL_ANNOTATION_META[resolveStepAnnotationType(step, props.models)].label)
      : t(STEP_KIND_META[step.kind]?.shortLabel || step.kind)
    list.push({
      key: step._key,
      num: String(index + (props.isDeviceMode ? 2 : 1)).padStart(2, '0'),
      label: `${metaLabel} · ${step.modelName || metaLabel}`,
      meta: props.isDeviceMode ? t('云端') : `${step.reportInterval}s`
    })
  })
  return list
})

const headerMeta = computed(() => {
  if (isDeviceLockedSelected.value) {
    return {
      tone: 'device',
      icon: Lock,
      title: t('设备端小模型'),
      subtitle: t('步骤 01 · 已锁定（设备端执行）')
    }
  }
  if (isSourceSelected.value) {
    return {
      tone: 'source',
      icon: VideoCamera,
      title: t('摄像机源'),
      subtitle: t('起点 · 视频源配置')
    }
  }
  if (activeStep.value) {
    const meta = STEP_KIND_META[activeStep.value.kind] || STEP_KIND_META.SMALL
    const iconMap = { SMALL: Aim, MULTIMODAL: MagicStick, VISION: View, JEV: Connection }
    const current = String(activeStepIndex.value + (props.isDeviceMode ? 2 : 1)).padStart(2, '0')
    const total = String(props.steps.length + (props.isDeviceMode ? 1 : 0)).padStart(2, '0')
    const smallSuffix = activeStep.value.kind === 'SMALL' && activeSmallTypeMeta.value
      ? ` · ${t(activeSmallTypeMeta.value.label)}`
      : ''
    return {
      tone: meta.tone,
      icon: iconMap[activeStep.value.kind] || Aim,
      title: t(meta.label),
      subtitle: (props.isDeviceMode
        ? t('云端复核 · 步骤 {current} / {total}', { current, total })
        : t('步骤 {current} / {total}', { current, total })) + smallSuffix
    }
  }
  return {
    tone: 'end',
    icon: CircleCheck,
    title: t('结束'),
    subtitle: t(props.isDeviceMode ? '终点 · 复核流程总览' : '终点 · 流程输出总览')
  }
})

const promptPlaceholder = computed(() => {
  if (activeStep.value?.kind === 'JEV') {
    return t('描述 Jev 外部决策接口的判断条件与关注规则（1-400 字）')
  }
  if (activeStep.value?.kind === 'VISION') {
    return t('例如：画面中出现人员攀爬围栏或异常滞留时判定命中（1-400 字）')
  }
  return t('例如：确认画面中是否存在未佩戴安全帽人员，忽略玻璃反光（1-400 字）')
})

function isModelSelected(model) {
  return hasModelId(activeSmallModelId.value) && normalizeModelId(model?.modelId) === activeSmallModelId.value
}

function modelUnavailableReason(model) {
  if (model?.reason) return translateUiMessage(model.reason)
  return t('模型文件尚未归档，暂不可选用')
}

function toggleCatalog() {
  if (props.disabled) return
  catalogOpen.value = !catalogOpen.value
  if (catalogOpen.value) {
    nextTick(() => catalogSearchInputRef.value?.focus?.())
  }
}

function resetCatalogFilters() {
  catalogSearch.value = ''
  catalogTypeFilter.value = 'ALL'
}

function pickCatalogModel(model) {
  if (props.disabled || !model || !model.available) return
  onSmallModelChange(model.modelId)
  catalogOpen.value = false
}

function patchStep(patch, alertTouched = false) {
  if (activeStepIndex.value < 0) return
  emit('update-step', { index: activeStepIndex.value, patch, alertTouched })
}

function onSmallModelChange(modelId) {
  const nextId = normalizeModelId(modelId)
  if (!nextId || !activeStep.value) return
  const prevId = normalizeModelId(activeStep.value.modelId)
  const model = findSmallModel(props.models, nextId)
  const nextAnnotationType = normalizeAnnotationType(model?.annotationType) || DEFAULT_SMALL_ANNOTATION_TYPE
  const nextSegmentation = isSegmentationType(nextAnnotationType)
  const isSameModel = prevId !== '' && prevId === nextId

  let nextMinAreaRatio = null
  if (nextSegmentation) {
    const prevRatio = activeStep.value.minAreaRatio
    const hasValidPrevRatio = prevRatio !== null &&
      prevRatio !== undefined &&
      prevRatio !== '' &&
      Number.isFinite(Number(prevRatio)) &&
      Number(prevRatio) >= MIN_AREA_RATIO &&
      Number(prevRatio) <= MAX_AREA_RATIO
    nextMinAreaRatio = hasValidPrevRatio ? Number(prevRatio) : DEFAULT_MIN_AREA_RATIO
  }

  patchStep({
    modelId: nextId,
    modelName: model?.name || '',
    annotationType: nextAnnotationType,
    classes: isSameModel ? activeStep.value.classes : [],
    minAreaRatio: nextMinAreaRatio
  })
}

function onMinAreaPercentChange(val) {
  const nextPercent = val === null || val === undefined || val === ''
    ? DEFAULT_MIN_AREA_PERCENT
    : Number(val)
  patchStep({ minAreaRatio: percentToAreaRatio(nextPercent) })
}

function onProviderChange(providerId) {
  const provider = findFlowProvider(props.providers, activeStep.value.kind, providerId)
  patchStep({
    providerId: String(providerId),
    modelName: provider?.modelName || provider?.name || ''
  })
}

function onDocumentMouseDown(event) {
  if (!catalogOpen.value) return
  const path = event.composedPath ? event.composedPath() : []
  const inTrigger = catalogTriggerRef.value &&
    (catalogTriggerRef.value.contains(event.target) || path.includes(catalogTriggerRef.value))
  const inPop = catalogPopRef.value &&
    (catalogPopRef.value.contains(event.target) || path.includes(catalogPopRef.value))
  if (!inTrigger && !inPop) {
    catalogOpen.value = false
  }
}

function onDocumentKeyDown(event) {
  if (event.key === 'Escape' && catalogOpen.value) {
    event.stopPropagation()
    catalogOpen.value = false
  }
}

watch([() => props.selectedKey, () => props.isDeviceMode], () => {
  catalogOpen.value = false
  resetCatalogFilters()
  if (inspectorBodyRef.value) inspectorBodyRef.value.scrollTop = 0
}, { flush: 'post' })

watch(() => props.disabled, isDisabled => {
  if (isDisabled) catalogOpen.value = false
})

onMounted(() => {
  document.addEventListener('mousedown', onDocumentMouseDown)
  document.addEventListener('keydown', onDocumentKeyDown, true)
})

onBeforeUnmount(() => {
  document.removeEventListener('mousedown', onDocumentMouseDown)
  document.removeEventListener('keydown', onDocumentKeyDown, true)
})
</script>

<style scoped>
.inspector-pane {
  min-width: 0;
  min-height: 0;
  height: 100%;
  background: #ffffff;
  border-left: 1px solid #e4eaf3;
  display: flex;
  flex-direction: column;
  overflow: hidden;
}

.inspector-head {
  padding: 12px 14px;
  border-bottom: 1px solid #e4eaf3;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex: none;
}

.inspector-head-title {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.inspector-badge {
  width: 28px;
  height: 28px;
  border-radius: 7px;
  display: inline-grid;
  place-items: center;
  font-size: 15px;
  flex: none;
}

.inspector-badge.is-source,
.inspector-badge.is-device     { background: #f1f5fb; color: #345b96; }
.inspector-badge.is-small      { background: #eef5ff; color: #4086f5; }
.inspector-badge.is-multimodal { background: #f1f2fe; color: #5b68eb; }
.inspector-badge.is-vision     { background: #ecfaf8; color: #0d9488; }
.inspector-badge.is-jev        { background: #fff7e6; color: #d97706; }
.inspector-badge.is-end        { background: #f1f5f9; color: #475569; }

.inspector-head-text {
  min-width: 0;
}

.inspector-head-text h3 {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: #1f2329;
  line-height: 1.3;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.inspector-head-text span {
  display: block;
  font-size: 11.5px;
  color: #6b778c;
  margin-top: 1px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.inspector-head-tools {
  display: flex;
  align-items: center;
  gap: 2px;
  flex: none;
}

.icon-tool-btn {
  width: 26px;
  height: 26px;
  border-radius: 6px;
  border: 1px solid transparent;
  background: transparent;
  color: #6b778c;
  display: inline-grid;
  place-items: center;
  cursor: pointer;
  padding: 0;
  transition: background-color 0.14s, color 0.14s;
}

.icon-tool-btn:hover:not(:disabled) {
  background: #f1f4f9;
  color: #1f2329;
}

.icon-tool-btn.is-danger:hover:not(:disabled) {
  background: #fef2f2;
  color: #dc2626;
}

.icon-tool-btn:disabled {
  opacity: 0.34;
  cursor: not-allowed;
}

.inspector-body {
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  overflow-x: hidden;
  overscroll-behavior: contain;
  padding: 12px 14px 24px;
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.inspector-body > * {
  flex-shrink: 0;
}

.inspector-form {
  display: flex;
  flex-direction: column;
  gap: 12px;
}

.inspector-form :deep(.el-form-item) {
  margin-bottom: 0;
}

.inspector-form :deep(.el-form-item__content) {
  flex-direction: column;
  align-items: stretch;
  gap: 5px;
  line-height: normal;
}

.inspector-form :deep(.el-form-item__label) {
  display: flex;
  align-items: center;
  padding-right: 0;
  font-size: 12.5px;
  font-weight: 500;
  color: #1f2329;
  line-height: 1.4;
  margin-bottom: 5px;
  width: 100%;
}

.label-with-action {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  flex: 1;
  min-width: 0;
}

.label-status {
  font-size: 11.5px;
  font-weight: 400;
  color: #4086f5;
  flex: none;
}

.model-picker-trigger {
  width: 100%;
  border: 1px solid #dbe4f0;
  border-radius: 6px;
  background: #ffffff;
  padding: 8px 10px;
  text-align: left;
  cursor: pointer;
  transition: border-color 0.15s, box-shadow 0.15s, background-color 0.15s;
}

.model-picker-trigger:hover:not(:disabled) {
  border-color: #9dc2fa;
  background: #fcfdff;
}

.model-picker-trigger.is-open {
  border-color: #4086f5;
  box-shadow: 0 0 0 2px rgba(64, 134, 245, 0.14);
}

.model-picker-trigger.is-warn:not(.is-open) {
  border-color: #f3c98b;
  background: #fffdf8;
}

.model-picker-trigger:disabled {
  background: #f5f7fa;
  cursor: not-allowed;
  opacity: 0.72;
}

.model-picker-empty-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-height: 20px;
}

.model-picker-placeholder {
  font-size: 13px;
  color: #94a3b8;
}

.model-picker-selected {
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 0;
}

.model-picker-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
}

.model-picker-name {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  font-weight: 600;
  color: #1f2329;
  line-height: 1.4;
  white-space: normal;
  word-break: break-word;
  overflow-wrap: anywhere;
}

.model-picker-arrow {
  color: #8c97a8;
  font-size: 13px;
  flex: none;
  margin-top: 2px;
  transition: transform 0.16s ease, color 0.15s;
}

.model-picker-arrow.is-open {
  transform: rotate(180deg);
  color: #4086f5;
}

.model-picker-badges {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 4px;
}

.model-picker-origin {
  font-size: 11.5px;
  color: #6b778c;
  line-height: 1.4;
  white-space: normal;
  word-break: break-word;
  overflow-wrap: anywhere;
}

.passage-rule-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 8px;
  padding: 8px 10px;
  border-radius: 8px;
  background: #f8fafd;
  border: 1px solid #e4eaf3;
  min-width: 0;
}

.passage-rule-row.is-configured {
  flex-direction: column;
  align-items: stretch;
  gap: 7px;
  background: #f5f9ff;
  border-color: #cfe0fc;
}

.passage-rule-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
}

.passage-rule-title {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12.5px;
  font-weight: 500;
  color: #1f2329;
  line-height: 1.4;
}

.passage-rule-row.is-configured .passage-rule-title {
  font-weight: 600;
  color: #1e3a5f;
}

.passage-rule-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #4086f5;
  flex: none;
}

.passage-rule-stats {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
}

.passage-stat-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 22px;
  padding: 0 8px;
  border-radius: 5px;
  font-size: 11.5px;
  line-height: 1;
  border: 1px solid #e2e8f0;
  background: #ffffff;
  color: #8c97a8;
  white-space: nowrap;
}

.passage-stat-pill em {
  font-style: normal;
  font-weight: 600;
}

.passage-stat-pill.is-active {
  border-color: #c5dcfe;
  background: #eef5ff;
  color: #2563eb;
}

.class-multi-select :deep(.el-select__selection) {
  flex-wrap: wrap;
  gap: 4px;
}

.class-multi-select :deep(.el-select__selected-item) {
  max-width: 100%;
}

.class-multi-select :deep(.el-tag) {
  height: auto;
  min-height: 24px;
  max-width: 100%;
  padding: 2px 6px;
  white-space: normal;
  line-height: 1.35;
}

.class-multi-select :deep(.el-tag__content) {
  min-width: 0;
  max-width: 100%;
  white-space: normal;
  word-break: break-word;
  overflow-wrap: anywhere;
}

.class-multi-select :deep(.el-select__tags-text) {
  white-space: normal;
  overflow: visible;
  text-overflow: clip;
  word-break: break-word;
  overflow-wrap: anywhere;
  display: inline;
}

.inspector-form :deep(.el-select),
.inspector-form :deep(.el-input-number) {
  width: 100%;
}

.inspector-card {
  background: #f8fafd;
  border: 1px solid #e4eaf3;
  border-radius: 8px;
  padding: 10px 12px;
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}

.inspector-card.is-locked {
  background: #f4f8fe;
  border-color: #d2e2fa;
}

.card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.card-title {
  font-size: 12.5px;
  font-weight: 600;
  color: #1f2329;
}

.locked-title {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  color: #345b96;
}

.scope-chip {
  font-size: 11px;
  font-weight: 500;
  color: #345b96;
  background: #ffffff;
  border: 1px solid #cfdcf0;
  border-radius: 999px;
  padding: 1px 7px;
  line-height: 1.4;
}

.card-meta {
  font-size: 11.5px;
  color: #6b778c;
}

.camera-stream-list {
  display: flex;
  flex-direction: column;
  gap: 10px;
  max-height: 220px;
  overflow-y: auto;
  padding-right: 2px;
}

.camera-stream-item {
  display: flex;
  flex-direction: column;
  gap: 5px;
}

.camera-stream-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 6px;
  min-width: 0;
}

.camera-stream-top strong {
  font-size: 12.5px;
  font-weight: 500;
  color: #1f2329;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.proto-tag {
  font-size: 11px;
  color: #6b778c;
  background: #ffffff;
  border: 1px solid #e4eaf3;
  border-radius: 4px;
  padding: 0 5px;
  line-height: 1.5;
  flex: none;
}

.pair-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.full-radio-group {
  display: flex;
  width: 100%;
}

.full-radio-group :deep(.el-radio-button) {
  flex: 1;
}

.full-radio-group :deep(.el-radio-button__inner) {
  width: 100%;
}

.slider-input-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 92px;
  align-items: center;
  gap: 8px;
  width: 100%;
}

.more-settings-form {
  gap: 10px;
}

.more-settings-group {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}

.more-settings-group + .more-settings-group {
  padding-top: 10px;
  border-top: 1px solid #e8eef6;
}

.more-group-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 8px;
}

.more-group-title {
  font-size: 12.5px;
  font-weight: 600;
  color: #1f2329;
}

.when-fixed-chip {
  display: inline-flex;
  align-items: center;
  font-size: 11.5px;
  font-weight: 500;
  color: #2563eb;
  background: #eef5ff;
  border: 1px solid #c5dcfe;
  border-radius: 999px;
  padding: 1px 8px;
  line-height: 1.5;
  flex: none;
}

.provider-option-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
}

.provider-option-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.provider-cap-tag {
  font-size: 11px;
  color: #6b778c;
  background: #f1f4f9;
  border-radius: 4px;
  padding: 0 5px;
  line-height: 1.55;
  flex: none;
}

.field-help,
.field-warn,
.field-note,
.empty-note {
  margin: 0;
  font-size: 12px;
  line-height: 1.5;
}

.field-help,
.empty-note {
  color: #6b778c;
}

.field-warn {
  color: #b45309;
}

.field-note {
  color: #345b96;
  background: #eef5ff;
  border-radius: 6px;
  padding: 6px 8px;
}

.inline-error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
  color: #dc2626;
  line-height: 1.45;
}

.kv-list {
  margin: 0;
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  gap: 6px 12px;
  font-size: 12.5px;
}

.kv-list dt {
  color: #6b778c;
}

.kv-list dd {
  margin: 0;
  color: #1f2329;
  text-align: right;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.kv-list dd.is-wrap {
  white-space: normal;
  overflow-wrap: anywhere;
  text-align: right;
}

.alert-step-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.alert-step-link {
  width: 100%;
  border: 1px solid #e4eaf3;
  background: #ffffff;
  border-radius: 6px;
  padding: 7px 9px;
  display: flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  text-align: left;
  transition: border-color 0.14s, background-color 0.14s;
}

.alert-step-link:hover {
  border-color: #bdd6fc;
  background: #f5f9ff;
}

.alert-step-idx {
  font-size: 11px;
  font-weight: 600;
  color: #4086f5;
  background: #eef5ff;
  border-radius: 4px;
  padding: 1px 5px;
  flex: none;
}

.alert-step-name {
  flex: 1;
  min-width: 0;
  font-size: 12.5px;
  color: #1f2329;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.alert-step-meta {
  font-size: 11.5px;
  color: #6b778c;
  flex: none;
}

.tabular {
  font-variant-numeric: tabular-nums;
}
</style>

<style>
.model-meta-pill {
  display: inline-flex;
  align-items: center;
  height: 19px;
  padding: 0 6px;
  border-radius: 4px;
  font-size: 11px;
  font-weight: 500;
  line-height: 1;
  border: 1px solid #e4eaf3;
  background: #f4f7fc;
  color: #4b5563;
  white-space: nowrap;
}

.model-meta-pill.is-type.is-detection {
  background: #eef5ff;
  border-color: #c5dcfe;
  color: #2563eb;
}

.model-meta-pill.is-type.is-classification {
  background: #f2f5ff;
  border-color: #d4defc;
  color: #3b5ccc;
}

.model-meta-pill.is-type.is-instance-seg {
  background: #edf7ff;
  border-color: #c2e2fc;
  color: #0b69a3;
}

.model-meta-pill.is-type.is-semantic-seg {
  background: #eef8f9;
  border-color: #c3e4e8;
  color: #0f766e;
}

.model-meta-pill.is-version {
  background: #f8fafd;
  border-color: #dbe4f0;
  color: #334155;
}

.model-meta-pill.is-source.is-library {
  background: #f0f6ff;
  border-color: #d4e5fe;
  color: #345b96;
}

.model-meta-pill.is-source.is-training {
  background: #f6f8fb;
  border-color: #dce4f0;
  color: #526075;
}

.model-meta-pill.is-source.is-preset {
  background: #f3f6fa;
  border-color: #d8e1ed;
  color: #475569;
}

.model-meta-pill.is-unavail {
  background: #fff7e6;
  border-color: #f8dca8;
  color: #b45309;
}

.el-popover.el-popper.small-model-catalog-popover {
  padding: 0;
  border-radius: 10px;
  border: 1px solid #dbe4f0;
  background: #ffffff;
  max-width: calc(100vw - 24px);
  box-shadow: 0 12px 30px -6px rgba(15, 23, 42, 0.16), 0 0 0 1px rgba(15, 23, 42, 0.03);
  overflow: hidden;
}

.small-model-catalog-popover .catalog-panel {
  display: flex;
  flex-direction: column;
  max-height: min(520px, calc(100dvh - 36px));
}

.small-model-catalog-popover .catalog-toolbar {
  padding: 10px 10px 8px;
  display: flex;
  align-items: center;
  gap: 8px;
  border-bottom: 1px solid #edf1f7;
  flex: none;
}

.small-model-catalog-popover .catalog-toolbar .el-input {
  flex: 1;
  min-width: 0;
}

.small-model-catalog-popover .catalog-type-tabs {
  padding: 8px 10px;
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
  background: #f8fafd;
  border-bottom: 1px solid #edf1f7;
  flex: none;
}

.small-model-catalog-popover .catalog-type-tab {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 25px;
  padding: 0 8px;
  border-radius: 6px;
  border: 1px solid #e2e9f3;
  background: #ffffff;
  color: #4b5563;
  font-size: 12px;
  cursor: pointer;
  transition: border-color 0.14s, background-color 0.14s, color 0.14s;
}

.small-model-catalog-popover .catalog-type-tab em {
  font-style: normal;
  font-size: 11px;
  color: #8c97a8;
}

.small-model-catalog-popover .catalog-type-tab:hover {
  border-color: #aac7f7;
  color: #2563eb;
}

.small-model-catalog-popover .catalog-type-tab.is-active {
  background: #eef5ff;
  border-color: #4086f5;
  color: #2563eb;
  font-weight: 600;
}

.small-model-catalog-popover .catalog-type-tab.is-active em {
  color: #2563eb;
}

.small-model-catalog-popover .catalog-inline-error {
  padding: 7px 10px;
  background: #fef2f2;
  border-bottom: 1px solid #fecaca;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 12px;
  color: #dc2626;
  flex: none;
}

.small-model-catalog-popover .catalog-list {
  flex: 1;
  min-height: 110px;
  max-height: min(340px, 46dvh);
  overflow-y: auto;
  overflow-x: hidden;
  padding: 8px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.small-model-catalog-popover .catalog-empty {
  padding: 24px 16px;
  text-align: center;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 6px;
}

.small-model-catalog-popover .catalog-empty-title {
  margin: 0;
  font-size: 13px;
  font-weight: 500;
  color: #4b5563;
}

.small-model-catalog-popover .catalog-empty-desc {
  margin: 0 0 4px;
  font-size: 12px;
  color: #6b778c;
  line-height: 1.5;
}

.small-model-catalog-popover .catalog-item {
  width: 100%;
  border: 1px solid #e6ecf5;
  border-radius: 8px;
  background: #ffffff;
  padding: 9px 10px;
  text-align: left;
  cursor: pointer;
  display: flex;
  flex-direction: column;
  gap: 5px;
  transition: border-color 0.14s, background-color 0.14s;
}

.small-model-catalog-popover .catalog-item:hover:not(:disabled) {
  border-color: #aac7f7;
  background: #f6faff;
}

.small-model-catalog-popover .catalog-item.is-selected {
  border-color: #4086f5;
  background: #eef5ff;
}

.small-model-catalog-popover .catalog-item.is-unavailable {
  background: #fafbfd;
  border-color: #eaeff6;
  cursor: not-allowed;
}

.small-model-catalog-popover .catalog-item-top {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
}

.small-model-catalog-popover .catalog-item-name {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  font-weight: 600;
  color: #1f2329;
  line-height: 1.4;
  white-space: normal;
  word-break: break-word;
  overflow-wrap: anywhere;
}

.small-model-catalog-popover .catalog-item.is-unavailable .catalog-item-name {
  color: #6b778c;
  font-weight: 500;
}

.small-model-catalog-popover .catalog-item-check {
  color: #4086f5;
  font-size: 15px;
  flex: none;
  margin-top: 2px;
}

.small-model-catalog-popover .catalog-unavail-pill {
  font-size: 11px;
  font-weight: 500;
  color: #8c97a8;
  background: #f1f4f9;
  border: 1px solid #e2e8f0;
  border-radius: 4px;
  padding: 1px 6px;
  line-height: 1.4;
  flex: none;
}

.small-model-catalog-popover .catalog-item-meta {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 5px;
}

.small-model-catalog-popover .catalog-item-origin {
  font-size: 11.5px;
  color: #6b778c;
  line-height: 1.4;
  white-space: normal;
  word-break: break-word;
  overflow-wrap: anywhere;
}

.small-model-catalog-popover .catalog-item-reason {
  font-size: 11.5px;
  color: #9a5b13;
  background: #fff8eb;
  border: 1px solid #f7dfaf;
  border-radius: 5px;
  padding: 4px 7px;
  line-height: 1.45;
  white-space: normal;
  word-break: break-word;
  overflow-wrap: anywhere;
}

.small-model-catalog-popover .catalog-footer {
  padding: 7px 10px;
  border-top: 1px solid #edf1f7;
  background: #f8fafd;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  font-size: 11.5px;
  color: #6b778c;
  flex: none;
}

.cloud-flow-class-select-popper {
  max-width: min(400px, calc(100vw - 24px));
}

.cloud-flow-class-select-popper .el-select-dropdown__item {
  height: auto;
  min-height: 34px;
  line-height: 1.45;
  padding: 6px 12px;
  white-space: normal;
}

.cloud-flow-class-select-popper .class-option-row {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 8px;
  width: 100%;
}

.cloud-flow-class-select-popper .class-option-text {
  flex: 1;
  min-width: 0;
  white-space: normal;
  word-break: break-word;
  overflow-wrap: anywhere;
}

.cloud-flow-class-select-popper .class-bg-tag {
  font-size: 11px;
  font-weight: 500;
  color: #64748b;
  background: #f1f5f9;
  border: 1px solid #dce3ee;
  border-radius: 4px;
  padding: 0 5px;
  line-height: 1.55;
  flex: none;
  margin-top: 1px;
}

.el-select__collapse-tags .el-tag {
  height: auto;
  min-height: 22px;
  max-width: 300px;
  white-space: normal;
  line-height: 1.35;
  padding: 2px 6px;
}

.el-select__collapse-tags .el-select__tags-text {
  white-space: normal;
  overflow: visible;
  text-overflow: clip;
  word-break: break-word;
  overflow-wrap: anywhere;
}
</style>
