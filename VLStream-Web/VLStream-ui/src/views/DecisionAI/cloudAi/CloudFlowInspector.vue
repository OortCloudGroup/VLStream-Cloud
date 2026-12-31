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

      <div v-else-if="activeNode" class="inspector-head-tools">
        <button
          type="button"
          class="icon-tool-btn"
          :disabled="disabled || activeStepIndex <= 0 || (activeStepIndex === 1 && hasPassage(steps[0]))"
          :title="$tp('前移一步')"
          :aria-label="$tp('前移一步')"
          @click="emit('move', { fromIndex: activeStepIndex, toIndex: activeStepIndex - 1 })"
        >
          <el-icon><ArrowLeft /></el-icon>
        </button>
        <button
          type="button"
          class="icon-tool-btn"
          :disabled="disabled || hasPassage(activeNode) || activeStepIndex >= steps.length - 1"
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
      <template v-else-if="activeNode">
        <el-alert
          v-if="activeStepErrors.length"
          type="warning"
          :closable="false"
          show-icon
          :title="activeStepErrors[0]"
        />

        <el-alert
          v-if="activeNode.kind !== 'SMALL' && !canReview"
          type="error"
          :closable="false"
          show-icon
          :title="$tp('当前账号未获得大模型目录授权，无法配置此节点，请删除后改用小模型或联系管理员。')"
        />

        <p v-if="activeNode.kind === 'SMALL' && distinctSmallCount > MAX_SMALL_WEIGHTS" class="field-warn">
          {{ $tp('同一流程最多使用 {max} 种小模型权重，当前已选 {count} 种。', { max: MAX_SMALL_WEIGHTS, count: distinctSmallCount }) }}
        </p>

        <div class="step-tabs" role="tablist" :aria-label="$tp('节点配置页签')" @keydown="onTabKeydown">
          <button
            :id="tabId('models')"
            type="button"
            role="tab"
            class="step-tab"
            :class="{ 'is-active': activeTab === 'models' }"
            :aria-selected="activeTab === 'models'"
            :aria-controls="panelId('models')"
            :tabindex="activeTab === 'models' ? 0 : -1"
            @click="switchTab('models')"
          >
            <span class="step-tab-label">{{ $tp('选择模型') }}</span>
            <span v-if="modelsTabHasError" class="step-tab-dot" aria-hidden="true" />
          </button>

          <button
            :id="tabId('rules')"
            type="button"
            role="tab"
            class="step-tab"
            :class="{ 'is-active': activeTab === 'rules' }"
            :aria-selected="activeTab === 'rules'"
            :aria-controls="panelId('rules')"
            :tabindex="activeTab === 'rules' ? 0 : -1"
            @click="switchTab('rules')"
          >
            <span class="step-tab-label">{{ $tp('检测规则') }}</span>
            <span v-if="selectedIds.length" class="step-tab-count tabular">{{ selectedIds.length }}</span>
            <span v-if="rulesTabHasError" class="step-tab-dot" aria-hidden="true" />
          </button>
        </div>

        <!-- TAB 1: SELECT MODELS -->
        <div
          v-if="activeTab === 'models'"
          :id="panelId('models')"
          role="tabpanel"
          :aria-labelledby="tabId('models')"
          class="models-tab-panel"
        >
          <template v-if="activeNode.kind === 'SMALL'">
            <div v-if="smallModelsError" class="inline-error">
              <span>{{ translateUiMessage(smallModelsError) }}</span>
              <el-button link type="primary" size="small" :disabled="disabled || smallModelsLoading" @click="emit('retry-models')">
                {{ $tp('重试') }}
              </el-button>
            </div>
            <p v-else-if="smallModelsLoaded && !smallModelsLoading && !models.length" class="field-warn">
              {{ $tp('当前暂无已完成的视觉小模型，训练完成后将自动出现在目录中。') }}
            </p>
            <p v-else-if="smallModelsLoaded && !smallModelsLoading && !availableSmallCount" class="field-warn">
              {{ $tp('目录中暂无可直接选用的小模型，可稍候等待自动更新或检查模型状态。') }}
            </p>
          </template>
          <template v-else>
            <div v-if="providerError && canReview" class="inline-error">
              <span>{{ translateUiMessage(providerError) }}</span>
              <el-button link type="primary" size="small" :disabled="disabled || providerLoading" @click="emit('retry-providers')">
                {{ $tp('重试') }}
              </el-button>
            </div>
            <p v-else-if="canReview && !providerLoading && !kindProviders.some(o => o.available)" class="field-warn">
              {{ $tp('当前目录中暂无已授权可用的{name}服务，请在大模型管理中检查配置与授权。', {
                name: $tp(STEP_KIND_META[activeNode.kind].label)
              }) }}
            </p>
          </template>

          <ModelPickTable
            :key="selectedKey"
            compact
            :rows="modelRows"
            :selected-ids="selectedIds"
            :loading="isCatalogLoading"
            @toggle="toggleModel"
          />

          <div class="models-tab-footer">
            <el-button
              type="primary"
              class="next-rules-btn"
              :disabled="!selectedIds.length"
              @click="switchTab('rules')"
            >
              <span>{{ $tp('下一步：检测规则') }}</span>
              <el-icon class="el-icon--right"><ArrowRight /></el-icon>
            </el-button>
          </div>
        </div>

        <!-- TAB 2: DETECTION RULES -->
        <div
          v-else
          :id="panelId('rules')"
          role="tabpanel"
          :aria-labelledby="tabId('rules')"
          class="rules-tab-panel"
        >
          <div v-if="!selectedMembers.length" class="rules-empty">
            <span class="empty-note">{{ $tp('当前节点尚未选择模型') }}</span>
            <el-button type="primary" plain size="small" @click="switchTab('models')">
              {{ $tp('返回选择模型') }}
            </el-button>
          </div>

          <el-form v-else label-position="top" :disabled="disabled" class="inspector-form" @submit.prevent>
            <div v-if="selectedMembers.length > 1" class="match-mode-bar">
              <span class="match-mode-label">{{ $tp('命中条件') }}</span>
              <el-radio-group
                size="small"
                :model-value="activeNode.match || 'ANY'"
                @change="match => patchNode({ match })"
              >
                <el-radio-button value="ANY">{{ $tp('任一命中') }}</el-radio-button>
                <el-radio-button value="ALL">{{ $tp('全部命中') }}</el-radio-button>
              </el-radio-group>
            </div>

            <div class="rules-table-wrap">
              <table class="rules-table">
                <thead>
                  <tr>
                    <th class="col-model" scope="col">{{ $tp('已选模型') }}</th>
                    <th class="col-conf" scope="col">{{ $tp('置信度') }}</th>
                    <th class="col-actions" scope="col">{{ $tp('操作') }}</th>
                  </tr>
                </thead>
                <tbody>
                  <template v-for="(item, index) in selectedMembers" :key="memberId(item)">
                    <tr
                      class="rule-row"
                      :class="{
                        'is-expanded': expandedIndex === index,
                        'has-error': memberHasError(item)
                      }"
                      @click="toggleExpand(index)"
                    >
                      <td class="col-model">
                        <div class="rule-model-cell">
                          <div class="rule-model-head">
                            <span
                              v-if="memberHasError(item)"
                              class="rule-error-dot"
                              :title="memberFirstError(item)"
                              aria-hidden="true"
                            />
                            <span
                              class="rule-model-name"
                              data-i18n-ignore
                              :title="memberDisplayName(item)"
                            >
                              {{ memberDisplayName(item) }}
                            </span>
                          </div>
                          <div
                            class="rule-model-summary"
                            :class="{
                              'is-error': memberHasIssueOrMissingPrompt(item)
                            }"
                            :title="ruleSummaryText(item)"
                          >
                            {{ ruleSummaryText(item) }}
                          </div>
                        </div>
                      </td>

                      <td class="col-conf">
                        <span
                          class="rule-conf-val tabular"
                          :class="{ 'is-invalid': isMemberConfidenceInvalid(item) }"
                        >
                          {{ formatConfidencePercent(item.confidence) }}
                        </span>
                      </td>

                      <td class="col-actions" @click.stop>
                        <div class="rule-row-actions">
                          <button
                            type="button"
                            class="rule-toggle-btn"
                            :class="{ 'is-expanded': expandedIndex === index }"
                            :aria-expanded="expandedIndex === index"
                            @click="toggleExpand(index)"
                          >
                            <span>{{ $tp(expandedIndex === index ? '收起' : '编辑') }}</span>
                            <el-icon class="rule-chevron"><ArrowDown /></el-icon>
                          </button>
                          <button
                            type="button"
                            class="rule-remove-btn"
                            :disabled="disabled"
                            :title="$tp('移除模型')"
                            :aria-label="$tp('移除模型')"
                            @click="removeMember(index)"
                          >
                            <el-icon><Delete /></el-icon>
                          </button>
                        </div>
                      </td>
                    </tr>

                    <tr v-if="expandedIndex === index" class="rule-editor-row">
                      <td colspan="3" class="rule-editor-cell">
                        <div class="rule-inline-editor">
                          <!-- SMALL MODEL INLINE EDITOR -->
                          <template v-if="item.kind === 'SMALL'">
                            <p v-if="memberSmallModelIssue(item)" class="field-warn">
                              {{ memberSmallModelIssue(item) }}
                            </p>

                            <div
                              v-if="canDrawMember(item)"
                              class="passage-rule-row"
                              :class="{ 'is-configured': Boolean(item.lineCrossing) }"
                            >
                              <template v-if="!item.lineCrossing">
                                <span class="passage-rule-title">{{ $tp('过线与区域') }}</span>
                                <el-button
                                  size="small"
                                  plain
                                  :disabled="disabled"
                                  @click="emit('draw-passage', index)"
                                >
                                  {{ $tp('画线 / 画区域') }}
                                </el-button>
                              </template>
                              <template v-else>
                                <div class="passage-rule-head">
                                  <span class="passage-rule-title">
                                    <span class="passage-rule-dot" aria-hidden="true" />
                                    {{ $tp('过线与区域') }}
                                  </span>
                                  <el-button
                                    link
                                    type="primary"
                                    size="small"
                                    :disabled="disabled"
                                    :aria-label="$tp('编辑空间规则')"
                                    @click="emit('draw-passage', index)"
                                  >
                                    {{ $tp('编辑') }}
                                  </el-button>
                                </div>
                                <div class="passage-rule-stats">
                                  <span
                                    class="passage-stat-pill"
                                    :class="{ 'is-active': Boolean(item.lineCrossing.ax != null) }"
                                  >
                                    <span>{{ $tp('过线') }}</span>
                                    <em class="tabular">{{ item.lineCrossing.ax != null ? 1 : 0 }}</em>
                                  </span>
                                  <span
                                    class="passage-stat-pill"
                                    :class="{ 'is-active': Boolean(item.lineCrossing.zones?.length) }"
                                  >
                                    <span>{{ $tp('区域') }}</span>
                                    <em class="tabular">{{ item.lineCrossing.zones?.length || 0 }}</em>
                                  </span>
                                </div>
                              </template>
                            </div>

                            <el-form-item v-if="!item.lineCrossing">
                              <template #label>
                                <div class="label-with-action">
                                  <span>{{ $tp(memberClassFieldLabel(item)) }}</span>
                                  <span v-if="isMemberLabelsLoading(item)" class="label-status">{{ $tp('加载类别中…') }}</span>
                                </div>
                              </template>

                              <el-select
                                class="class-multi-select"
                                popper-class="cloud-flow-class-select-popper"
                                :model-value="item.classes"
                                multiple
                                clearable
                                filterable
                                collapse-tags
                                collapse-tags-tooltip
                                :max-collapse-tags="3"
                                :loading="isMemberLabelsLoading(item)"
                                :disabled="disabled || isMemberLabelsLoading(item) || (!expandedClassOptionItems.length && !(item.classes?.length))"
                                :placeholder="memberClassSelectPlaceholder(item, expandedClassOptionItems)"
                                @update:model-value="val => patchMember(index, { classes: val })"
                              >
                                <el-option
                                  v-for="opt in expandedClassOptionItems"
                                  :key="opt.value"
                                  :value="opt.value"
                                  :label="opt.label"
                                >
                                  <div class="class-option-row" :title="opt.label">
                                    <span class="class-option-text">{{ opt.label }}</span>
                                    <span v-if="opt.isBackground && isMemberSegmentation(item)" class="class-bg-tag">
                                      {{ $tp('默认排除') }}
                                    </span>
                                  </div>
                                </el-option>
                              </el-select>

                              <div v-if="isMemberLabelsError(item)" class="inline-error">
                                <span>{{ translateUiMessage(smallLabelsError) }}</span>
                                <el-button
                                  link
                                  type="primary"
                                  size="small"
                                  :disabled="disabled || isMemberLabelsLoading(item)"
                                  @click="emit('retry-labels', normalizeModelId(item.modelId))"
                                >
                                  {{ $tp('重试') }}
                                </el-button>
                              </div>
                              <p class="field-help">{{ memberClassFieldHelp(item, expandedClassOptionItems) }}</p>
                            </el-form-item>

                            <el-form-item :label="$tp('置信度阈值（0.01 - 1）')" required>
                              <div class="slider-input-row">
                                <el-slider
                                  :model-value="safeConfidenceValue(item)"
                                  :min="MIN_CONFIDENCE"
                                  :max="MAX_CONFIDENCE"
                                  :step="0.01"
                                  :show-tooltip="false"
                                  @update:model-value="val => patchMember(index, { confidence: val })"
                                />
                                <el-input-number
                                  :model-value="item.confidence"
                                  :min="MIN_CONFIDENCE"
                                  :max="MAX_CONFIDENCE"
                                  :step="0.05"
                                  :precision="2"
                                  :value-on-clear="defaultConfidenceForKind(item.kind)"
                                  controls-position="right"
                                  @update:model-value="val => patchMember(index, { confidence: val })"
                                />
                              </div>
                              <p v-if="isMemberConfidenceInvalid(item)" class="inline-error">
                                <span>{{ $tp('置信度须在 {min} 至 {max} 之间', { min: MIN_CONFIDENCE, max: MAX_CONFIDENCE }) }}</span>
                              </p>
                            </el-form-item>

                            <el-form-item
                              v-if="isMemberSegmentation(item)"
                              :label="$tp('最小画面占比（0 - 100%）')"
                              required
                            >
                              <div class="slider-input-row">
                                <el-slider
                                  :model-value="areaRatioToPercent(item.minAreaRatio)"
                                  :min="MIN_AREA_PERCENT"
                                  :max="MAX_AREA_PERCENT"
                                  :step="0.1"
                                  :show-tooltip="false"
                                  @update:model-value="val => onMemberMinAreaPercentChange(index, val)"
                                />
                                <el-input-number
                                  :model-value="areaRatioToPercent(item.minAreaRatio)"
                                  :min="MIN_AREA_PERCENT"
                                  :max="MAX_AREA_PERCENT"
                                  :step="0.1"
                                  :precision="1"
                                  :value-on-clear="DEFAULT_MIN_AREA_PERCENT"
                                  controls-position="right"
                                  @update:model-value="val => onMemberMinAreaPercentChange(index, val)"
                                />
                              </div>
                              <p v-if="isMemberMinAreaInvalid(item)" class="inline-error">
                                <span>{{ $tp('最小画面占比须在 {min}% 至 {max}% 之间', { min: MIN_AREA_PERCENT, max: MAX_AREA_PERCENT }) }}</span>
                              </p>
                              <p class="field-help">
                                {{ $tp('分割区域占整幅画面的最小比例（默认 1%，0% 表示不限制占比）。') }}
                              </p>
                            </el-form-item>
                          </template>

                          <!-- MULTIMODAL / VISION / JEV INLINE EDITOR -->
                          <template v-else>
                            <p v-if="memberProviderIssue(item)" class="field-warn">
                              {{ memberProviderIssue(item) }}
                            </p>

                            <el-form-item :label="$tp('判断条件')" required>
                              <el-input
                                :model-value="item.prompt"
                                type="textarea"
                                :rows="4"
                                :maxlength="MAX_PROMPT_LENGTH"
                                show-word-limit
                                :placeholder="promptPlaceholder"
                                @update:model-value="val => patchMember(index, { prompt: val })"
                              />
                              <p v-if="memberPromptError(item)" class="inline-error">
                                <span>{{ memberPromptError(item) }}</span>
                              </p>
                            </el-form-item>

                            <el-form-item
                              :label="$tp(item.kind === 'JEV' ? '条件成立概率阈值（0.01 - 1）' : '置信度阈值（0.01 - 1）')"
                              required
                            >
                              <div class="slider-input-row">
                                <el-slider
                                  :model-value="safeConfidenceValue(item)"
                                  :min="MIN_CONFIDENCE"
                                  :max="MAX_CONFIDENCE"
                                  :step="0.01"
                                  :show-tooltip="false"
                                  @update:model-value="val => patchMember(index, { confidence: val })"
                                />
                                <el-input-number
                                  :model-value="item.confidence"
                                  :min="MIN_CONFIDENCE"
                                  :max="MAX_CONFIDENCE"
                                  :step="0.05"
                                  :precision="2"
                                  :value-on-clear="defaultConfidenceForKind(item.kind)"
                                  controls-position="right"
                                  @update:model-value="val => patchMember(index, { confidence: val })"
                                />
                              </div>
                              <p v-if="isMemberConfidenceInvalid(item)" class="inline-error">
                                <span>{{ $tp('置信度须在 {min} 至 {max} 之间', { min: MIN_CONFIDENCE, max: MAX_CONFIDENCE }) }}</span>
                              </p>
                            </el-form-item>
                          </template>
                        </div>
                      </td>
                    </tr>
                  </template>
                </tbody>
              </table>
            </div>
          </el-form>
        </div>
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

        <!-- Camera source settings are specific to the active capture engine. -->
        <el-form
          v-else-if="isSourceSelected"
          label-position="top"
          :disabled="disabled"
          class="inspector-form more-settings-form"
          @submit.prevent
        >
          <div v-if="!hasCaptureSettings" class="more-settings-group">
            <div class="more-group-head">
              <span class="more-group-title">{{ $tp('检测模式') }}</span>
            </div>
            <el-radio-group
              :model-value="form.detectionMode"
              :aria-label="$tp('检测模式')"
              size="small"
              class="full-radio-group"
              @update:model-value="val => emit('update-form', { detectionMode: val })"
            >
              <el-radio-button value="REALTIME">{{ $tp('实时优先') }}</el-radio-button>
              <el-radio-button value="COMPLETE">{{ $tp('完整性优先') }}</el-radio-button>
            </el-radio-group>
            <p class="field-help">
              {{ $tp(form.detectionMode === 'COMPLETE'
                ? '按顺序分析片段。繁忙时结果会延迟，队列满后可能漏检。'
                : '优先分析最新片段。繁忙时跳过积压片段，结果仍需等待模型返回。') }}
            </p>
          </div>
          <div v-if="hasCaptureSettings || invalidSettings" class="more-settings-group">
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

          <div v-if="hasCaptureSettings || invalidSettings" class="more-settings-group">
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

        <!-- Node-Level Settings: Entering Condition, Node Alert, Report Interval -->
        <el-form
          v-else-if="activeNode"
          label-position="top"
          :disabled="disabled"
          class="inspector-form more-settings-form"
          @submit.prevent
        >
          <div v-if="showStepWhenControl" class="more-settings-group">
            <div class="more-group-head">
              <span class="more-group-title">{{ $tp('进入条件') }}</span>
              <span v-if="activeStepIndex === 1 && hasPassage(steps[0])" class="when-fixed-chip">
                {{ $tp('规则触发后继续') }}
              </span>
              <span v-else class="card-meta">{{ $tp('连线规则') }}</span>
            </div>
            <p v-if="activeStepIndex === 1 && hasPassage(steps[0])" class="field-help">
              {{ $tp('过线、入区或满足区域条件后，执行本节点。') }}
            </p>
            <template v-else>
              <el-radio-group
                :model-value="activeNodeWhen"
                size="small"
                class="full-radio-group"
                @update:model-value="val => patchNode({ when: val })"
              >
                <el-radio-button value="ALWAYS">{{ $tp('始终继续') }}</el-radio-button>
                <el-radio-button value="HIT">{{ $tp('命中后继续') }}</el-radio-button>
              </el-radio-group>
              <p class="field-help">
                {{ $tp(activeNodeWhen === 'HIT'
                  ? '仅当上一步命中时，才继续执行本节点。'
                  : '无论上一步是否命中，均继续执行本节点。') }}
              </p>
            </template>
          </div>

          <div class="more-settings-group">
            <div class="more-group-head">
              <span class="more-group-title">{{ $tp('本节点告警') }}</span>
              <el-switch
                :model-value="activeNode.alert"
                :aria-label="$tp('开启本节点告警')"
                @update:model-value="val => patchNode({ alert: val }, true)"
              />
            </div>
            <p class="field-help">
              <template v-if="isDeviceMode">{{ $tp(UNIFIED_DEVICE_ALERT_HINT) }}</template>
              <template v-else>
                {{ $tp(activeNode.alert
                  ? '本节点命中时告警。可同时开启多个节点。'
                  : '此步骤只传递判断结果，不告警。') }}
              </template>
            </p>

            <el-form-item v-if="!isDeviceMode" :label="$tp('告警上报间隔（秒）')" required>
              <el-input-number
                :model-value="activeNode.reportInterval"
                :min="MIN_INTERVAL"
                :max="MAX_INTERVAL"
                :step="5"
                :precision="0"
                :value-on-clear="30"
                controls-position="right"
                @update:model-value="val => patchNode({ reportInterval: val })"
              />
            </el-form-item>
          </div>
        </el-form>
      </CloudMoreSettings>
    </div>
  </aside>
</template>

<script setup>
import { computed, ref, unref, watch } from 'vue'
import ModelPickTable from '@/components/ModelPickTable.vue'
import {
  Aim,
  ArrowDown,
  ArrowLeft,
  ArrowRight,
  CircleCheck,
  Connection,
  Delete,
  Lock,
  MagicStick,
  VideoCamera,
  View
} from '@element-plus/icons-vue'
import { currentLocale, translatePhrase as t, translateUiMessage } from '@/i18n'
import CloudMoreSettings from './CloudMoreSettings.vue'
import { detectionClassLabel } from '@/i18n/detectionClasses'
import {
  DEFAULT_MIN_AREA_PERCENT,
  FLOW_DEFAULTS,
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
  SMALL_MODEL_SOURCE_META,
  STEP_KIND_META,
  UNIFIED_DEVICE_ALERT_HINT,
  areaRatioToPercent,
  createDraftStep,
  defaultConfidenceForKind,
  findFlowProvider,
  findSmallModel,
  hasPassage,
  hasSmallSteps,
  isBackgroundClassLabel,
  isSegmentationType,
  isTechnicalBackgroundLabel,
  memberId,
  normalizeModelId,
  percentToAreaRatio,
  providersByKind,
  resolveStepAnnotationType,
  sourceSettingErrors,
  stepMembers,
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
  configuredSteps: { type: Array, default: () => [] },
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
  'focus-model',
  'retry-labels',
  'retry-providers'
])

const inspectorBodyRef = ref(null)
const activeTab = ref('models')
const expandedIndex = ref(-1)

const isDeviceLockedSelected = computed(() => props.isDeviceMode && props.selectedKey === 'device')
const isSourceSelected = computed(() => !props.isDeviceMode && props.selectedKey === 'source')
const deviceModelTitle = computed(() =>
  String(props.deviceModel?.modelName || props.deviceModel?.modelId || t('设备端小模型'))
)

const availableSmallCount = computed(() => props.models.filter(model => model.available).length)

const activeStepIndex = computed(() => props.steps.findIndex(step => step._key === props.selectedKey))
const activeNode = computed(() => props.steps[activeStepIndex.value] || null)
const selectedMembers = computed(() => stepMembers(activeNode.value).filter(item => memberId(item)))
const selectedIds = computed(() => selectedMembers.value.map(memberId))

const activeStepErrors = computed(() => (activeNode.value ? (props.stepErrors[activeNode.value._key] || []) : []))
const activeNodeWhen = computed(() => (activeNode.value?.when === 'HIT' ? 'HIT' : 'ALWAYS'))
const showStepWhenControl = computed(() => Boolean(activeNode.value) && (props.isDeviceMode || activeStepIndex.value > 0))
const isCatalogLoading = computed(() =>
  activeNode.value?.kind === 'SMALL' ? props.smallModelsLoading : props.providerLoading
)

// Pure large-model flows use the service's adaptive window.
const hasCaptureSettings = computed(() => !props.steps.length || hasSmallSteps(props.steps))

const isNodeReportIntervalInvalid = computed(() => {
  if (props.isDeviceMode || !activeNode.value) return false
  const interval = Number(activeNode.value.reportInterval)
  return !Number.isInteger(interval) || interval < MIN_INTERVAL || interval > MAX_INTERVAL
})

const invalidSettings = computed(() => {
  if (isSourceSelected.value) return sourceSettingErrors(props.form).length > 0
  if (!activeNode.value) return false
  return isNodeReportIntervalInvalid.value
})

const hasMoreSettings = computed(() => isDeviceLockedSelected.value || Boolean(activeNode.value) || isSourceSelected.value)

const hasCustomSettings = computed(() => {
  if (isDeviceLockedSelected.value) return props.deviceAlert
  if (isSourceSelected.value) {
    if (!hasCaptureSettings.value) return props.form.detectionMode !== FLOW_DEFAULTS.detectionMode
    return ['sampleFps', 'preSeconds', 'postSeconds'].some(key => props.form[key] !== FLOW_DEFAULTS[key])
  }
  const node = activeNode.value
  if (!node) return false
  return node.when === 'HIT' ||
    node.alert !== (activeStepIndex.value === props.steps.length - 1) ||
    (!props.isDeviceMode && node.reportInterval !== 30)
})

const kindProviders = computed(() => {
  if (!activeNode.value || activeNode.value.kind === 'SMALL') return []
  return providersByKind(props.providers, activeNode.value.kind)
})

function tabId(tab) {
  return `cfi-tab-${props.selectedKey}-${tab}`
}

function panelId(tab) {
  return `cfi-panel-${props.selectedKey}-${tab}`
}

function memberSmallModel(item) {
  return item?.kind === 'SMALL' ? findSmallModel(props.models, item.modelId) : null
}

function memberProvider(item) {
  if (!item || item.kind === 'SMALL') return null
  return findFlowProvider(props.providers, item.kind, item.providerId)
}

function memberAnnotationType(item) {
  return item?.kind === 'SMALL' ? resolveStepAnnotationType(item, props.models) : ''
}

function isMemberSegmentation(item) {
  return isSegmentationType(memberAnnotationType(item))
}

function memberDisplayName(item) {
  if (!item) return ''
  if (item.kind === 'SMALL') {
    return memberSmallModel(item)?.name || item.modelName || normalizeModelId(item.modelId)
  }
  const provider = memberProvider(item)
  return provider?.modelName || provider?.name || item.modelName || memberId(item)
}

function canDrawMember(item) {
  if (props.isDeviceMode || props.targets.length !== 1 || activeStepIndex.value !== 0) return false
  if (!item || item.kind !== 'SMALL') return false
  if (memberAnnotationType(item) !== 'object_detection') return false
  const model = memberSmallModel(item)
  if (!model?.available) return false
  return Boolean(item.lineCrossing) || Object.keys(model.labels || {}).length > 0
}

function memberSmallModelIssue(item) {
  if (item?.kind !== 'SMALL') return ''
  const id = normalizeModelId(item.modelId)
  if (!props.smallModelsLoaded || props.smallModelsLoading || props.smallModelsError || !id) return ''
  const model = memberSmallModel(item)
  const name = memberDisplayName(item)
  if (!model) {
    return t('当前模型「{name}」不在目录中，请重新选择。', { name })
  }
  if (!model.available) {
    if (model.reason) {
      return t('当前模型「{name}」暂不可选：{reason}', {
        name,
        reason: translateUiMessage(model.reason)
      })
    }
    return t('当前模型「{name}」暂不可用，请重新选择。', { name })
  }
  if (!memberAnnotationType(item)) {
    return t('所选小模型缺少有效的任务类型')
  }
  return ''
}

function memberProviderIssue(item) {
  if (!item || item.kind === 'SMALL') return ''
  if (!props.canReview || props.providerLoading || props.providerError || !item.providerId) return ''
  const provider = memberProvider(item)
  if (!provider || !provider.available) {
    return t('原配置模型「{name}」当前未授权或不可用，请重新选择。', {
      name: item.modelName || item.providerId
    })
  }
  return ''
}

function memberPromptError(item) {
  if (!item || item.kind === 'SMALL') return ''
  const raw = String(item.prompt || '')
  const len = raw.trim().length
  if (raw.length > 0 && len < 1) {
    return t('请填写判断条件')
  }
  if (len > MAX_PROMPT_LENGTH) {
    return t('判断条件不能超过 {max} 字', { max: MAX_PROMPT_LENGTH })
  }
  return ''
}

function isMemberConfidenceInvalid(item) {
  const conf = Number(item?.confidence)
  return !Number.isFinite(conf) || conf < MIN_CONFIDENCE || conf > MAX_CONFIDENCE
}

function isMemberMinAreaInvalid(item) {
  if (!isMemberSegmentation(item)) return false
  const ratio = item.minAreaRatio == null || item.minAreaRatio === '' ? NaN : Number(item.minAreaRatio)
  return !Number.isFinite(ratio) || ratio < MIN_AREA_RATIO || ratio > MAX_AREA_RATIO
}

function memberErrors(item) {
  const errors = []
  if (!item) return errors
  if (item.kind === 'SMALL') {
    const issue = memberSmallModelIssue(item)
    if (issue) errors.push(issue)
    if (isMemberMinAreaInvalid(item)) {
      errors.push(t('最小画面占比须在 {min}% 至 {max}% 之间', {
        min: MIN_AREA_PERCENT,
        max: MAX_AREA_PERCENT
      }))
    }
  } else {
    const issue = memberProviderIssue(item)
    if (issue) errors.push(issue)
    const promptLen = String(item.prompt || '').trim().length
    if (promptLen < 1) {
      errors.push(t('请填写判断条件'))
    } else if (promptLen > MAX_PROMPT_LENGTH) {
      errors.push(t('判断条件不能超过 {max} 字', { max: MAX_PROMPT_LENGTH }))
    }
  }
  if (isMemberConfidenceInvalid(item)) {
    errors.push(t('置信度须在 {min} 至 {max} 之间', { min: MIN_CONFIDENCE, max: MAX_CONFIDENCE }))
  }
  return errors
}

function memberHasError(item) {
  return memberErrors(item).length > 0
}

function memberFirstError(item) {
  return memberErrors(item)[0] || ''
}

function memberHasIssueOrMissingPrompt(item) {
  if (!item) return false
  if (item.kind === 'SMALL') return Boolean(memberSmallModelIssue(item))
  return Boolean(memberProviderIssue(item)) || String(item.prompt || '').trim().length < 1 ||
    String(item.prompt || '').trim().length > MAX_PROMPT_LENGTH
}

const firstInvalidMemberIndex = computed(() =>
  selectedMembers.value.findIndex(item => memberHasError(item))
)

const rulesTabHasError = computed(() =>
  selectedMembers.value.length > 0 && firstInvalidMemberIndex.value >= 0
)

const modelsTabHasError = computed(() => {
  const node = activeNode.value
  if (!node) return false
  if (node.kind === 'SMALL') {
    if (props.smallModelsError || props.distinctSmallCount > MAX_SMALL_WEIGHTS) return true
    if (props.smallModelsLoaded && !props.smallModelsLoading && (!props.models.length || !availableSmallCount.value)) {
      return true
    }
  } else if (props.canReview) {
    if (props.providerError) return true
    if (!props.providerLoading && !kindProviders.value.some(o => o.available)) return true
  }
  return selectedMembers.value.length === 0 && activeStepErrors.value.length > 0
})

function isMemberLabelsLoading(item) {
  const id = item?.kind === 'SMALL' ? normalizeModelId(item.modelId) : ''
  return Boolean(props.smallLabelsLoading && id && props.smallLabelsTargetId === id)
}

function isMemberLabelsError(item) {
  const id = item?.kind === 'SMALL' ? normalizeModelId(item.modelId) : ''
  return Boolean(props.smallLabelsError && id && props.smallLabelsTargetId === id)
}

function memberClassOptionItems(item) {
  if (!item || item.kind !== 'SMALL') return []
  const segmentation = isMemberSegmentation(item)
  const rawLabels = memberSmallModel(item)?.labels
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
    if (segmentation && isBackground) {
      background.push(option)
    } else {
      foreground.push(option)
    }
  }

  const ordered = segmentation ? [...foreground, ...background] : foreground

  if (Array.isArray(item.classes)) {
    for (const id of item.classes) {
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
}

const expandedMember = computed(() =>
  expandedIndex.value >= 0 ? (selectedMembers.value[expandedIndex.value] || null) : null
)

const expandedClassOptionItems = computed(() => memberClassOptionItems(expandedMember.value))

function memberClassFieldLabel(item) {
  const type = memberAnnotationType(item)
  if (type === 'image_classification') return '目标分类类别'
  if (isSegmentationType(type)) return '目标分割类别'
  return '目标检测类别'
}

function memberClassSelectPlaceholder(item, options = memberClassOptionItems(item)) {
  if (isMemberLabelsLoading(item)) return t('正在加载类别…')
  if (isMemberLabelsError(item)) return t('类别加载失败，请重试')
  if (!options.length) return t('当前模型暂无可选类别')
  if (isMemberSegmentation(item)) return t('全部前景类别（默认排除背景）')
  return t('全部类别')
}

function memberClassFieldHelp(item, options = memberClassOptionItems(item)) {
  if (isMemberSegmentation(item)) {
    const bgValues = new Set(options.filter(opt => opt.isBackground).map(opt => opt.value))
    if (Array.isArray(item.classes) && item.classes.some(id => bgValues.has(id))) {
      return t('已手动包含背景类别。')
    }
    return t('留空默认匹配全部前景类别（排除背景），也可手动勾选。')
  }
  return t('留空表示匹配全部类别。')
}

function safeConfidenceValue(item) {
  const num = Number(item?.confidence)
  if (!Number.isFinite(num)) return defaultConfidenceForKind(item?.kind)
  return Math.max(MIN_CONFIDENCE, Math.min(MAX_CONFIDENCE, num))
}

function formatConfidencePercent(confidence) {
  const num = Number(confidence)
  if (!Number.isFinite(num)) return '—'
  return `${Math.round(num * 100)}%`
}

function ruleSummaryText(item) {
  if (!item) return ''
  if (item.kind === 'SMALL') {
    const issue = memberSmallModelIssue(item)
    if (issue) return issue
    if (item.lineCrossing) {
      const lines = item.lineCrossing.ax != null ? 1 : 0
      const zones = item.lineCrossing.zones?.length || 0
      return lines || zones
        ? t('过线 {lines} · 区域 {zones}', { lines, zones })
        : t('过线与区域')
    }
    const base = item.classes?.length
      ? t('{count} 个类别', { count: item.classes.length })
      : (isMemberSegmentation(item) ? t('全部前景类别') : t('全部类别'))
    if (isMemberSegmentation(item)) {
      return `${base} · ${t('占比')} ≥ ${areaRatioToPercent(item.minAreaRatio)}%`
    }
    return base
  }
  const issue = memberProviderIssue(item)
  if (issue) return issue
  const trimmed = String(item.prompt || '').trim()
  return trimmed || t('请填写判断条件')
}

const modelRows = computed(() => {
  const node = activeNode.value
  if (!node) return []
  const small = node.kind === 'SMALL'
  const configured = new Set(
    props.configuredSteps
      .concat(props.steps)
      .filter(item => item.kind === node.kind)
      .flatMap(item => item.models || stepMembers(item))
      .map(memberId)
  )
  const catalogItems = small ? props.models : kindProviders.value
  const catalogIds = new Set()
  const rows = catalogItems.map(item => {
    const id = String(small ? item.modelId : item.id)
    catalogIds.add(id)
    const type = SMALL_ANNOTATION_META[item.annotationType]
    return {
      id,
      name: small ? item.name : (item.modelName || item.name),
      version: item.version != null ? `v${item.version}` : '',
      annotationType: item.annotationType,
      category: small
        ? t(type?.shortLabel || '目标检测')
        : t(MEDIA_CAPABILITY_LABELS[item.mediaCapability] || '画面分析'),
      meta: small
        ? [t(SMALL_MODEL_SOURCE_META[item.source]?.label || '模型库'), item.trainingName].filter(Boolean).join(' · ')
        : item.name,
      configured: configured.has(id) ? t('已配置') : '',
      reason: !item.available ? translateUiMessage(item.reason || t('暂不可用')) : '',
      disabled: props.disabled || (!item.available && !selectedIds.value.includes(id))
    }
  })

  const catalogReady = small
    ? (props.smallModelsLoaded && !props.smallModelsLoading && !props.smallModelsError)
    : (!props.providerLoading && !props.providerError && props.canReview)

  if (catalogReady) {
    for (const member of selectedMembers.value) {
      const id = memberId(member)
      if (!id || catalogIds.has(id)) continue
      const type = SMALL_ANNOTATION_META[member.annotationType]
      rows.unshift({
        id,
        name: member.modelName || id,
        version: '',
        annotationType: member.annotationType,
        category: small ? t(type?.shortLabel || '目标检测') : t(STEP_KIND_META[node.kind]?.shortLabel || ''),
        meta: '',
        configured: configured.has(id) ? t('已配置') : '',
        reason: t('不在当前目录中，请重新选择'),
        disabled: props.disabled
      })
    }
  }

  return rows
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
    const members = stepMembers(step).filter(item => memberId(item))
    const metaLabel = step.kind === 'SMALL' && resolveStepAnnotationType(step, props.models)
      ? t(SMALL_ANNOTATION_META[resolveStepAnnotationType(step, props.models)].label)
      : t(STEP_KIND_META[step.kind]?.shortLabel || step.kind)
    const baseName = step.modelName || metaLabel
    const nameLabel = members.length > 1 ? `${baseName} +${members.length - 1}` : baseName
    list.push({
      key: step._key,
      num: String(index + (props.isDeviceMode ? 2 : 1)).padStart(2, '0'),
      label: `${metaLabel} · ${nameLabel}`,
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
  if (activeNode.value) {
    const meta = STEP_KIND_META[activeNode.value.kind] || STEP_KIND_META.SMALL
    const iconMap = { SMALL: Aim, MULTIMODAL: MagicStick, VISION: View, JEV: Connection }
    const current = String(activeStepIndex.value + (props.isDeviceMode ? 2 : 1)).padStart(2, '0')
    const total = String(props.steps.length + (props.isDeviceMode ? 1 : 0)).padStart(2, '0')
    let suffix = ''
    if (selectedMembers.value.length > 1) {
      suffix = ` · ${t('{count} 个模型', { count: selectedMembers.value.length })}`
    } else if (activeNode.value.kind === 'SMALL' && selectedMembers.value.length === 1) {
      const typeMeta = SMALL_ANNOTATION_META[memberAnnotationType(selectedMembers.value[0])]
      if (typeMeta) suffix = ` · ${t(typeMeta.label)}`
    }
    return {
      tone: meta.tone,
      icon: iconMap[activeNode.value.kind] || Aim,
      title: t(meta.label),
      subtitle: (props.isDeviceMode
        ? t('云端复核 · 步骤 {current} / {total}', { current, total })
        : t('步骤 {current} / {total}', { current, total })) + suffix
    }
  }
  return {
    tone: 'end',
    icon: CircleCheck,
    title: t('告警输出'),
    subtitle: t(props.isDeviceMode ? '终点 · 复核流程总览' : '终点 · 流程输出总览')
  }
})

const promptPlaceholder = computed(() => {
  if (activeNode.value?.kind === 'JEV') {
    return t('描述 Jev 外部决策接口的判断条件与关注规则')
  }
  if (activeNode.value?.kind === 'VISION') {
    return t('例如：画面中出现人员攀爬围栏或异常滞留时判定命中')
  }
  return t('例如：确认画面中是否存在未佩戴安全帽人员，忽略玻璃反光')
})

function pickDefaultExpandedIndex() {
  if (!selectedMembers.value.length) return -1
  return firstInvalidMemberIndex.value >= 0 ? firstInvalidMemberIndex.value : 0
}

function switchTab(tab) {
  if (tab === 'rules') {
    if (!selectedMembers.value.length) {
      expandedIndex.value = -1
    } else if (
      expandedIndex.value < 0 ||
      expandedIndex.value >= selectedMembers.value.length ||
      (activeTab.value !== 'rules' && firstInvalidMemberIndex.value >= 0 && !memberHasError(selectedMembers.value[expandedIndex.value]))
    ) {
      expandedIndex.value = pickDefaultExpandedIndex()
    }
  }
  activeTab.value = tab
}

function onTabKeydown(event) {
  if (event.key === 'ArrowLeft' || event.key === 'ArrowRight') {
    event.preventDefault()
    switchTab(activeTab.value === 'models' ? 'rules' : 'models')
  }
}

function toggleExpand(index) {
  if (index < 0 || index >= selectedMembers.value.length) return
  expandedIndex.value = expandedIndex.value === index ? -1 : index
}

function patchNode(patch, alertTouched = false) {
  if (activeStepIndex.value < 0) return
  emit('update-step', { index: activeStepIndex.value, patch, alertTouched })
}

function patchMember(index, patch) {
  if (activeStepIndex.value < 0 || !activeNode.value) return
  if (index <= 0) {
    emit('update-step', { index: activeStepIndex.value, patch, alertTouched: false })
    return
  }
  const others = (activeNode.value.others || []).map((item, i) =>
    i + 1 === index ? { ...item, ...patch } : item
  )
  emit('update-step', { index: activeStepIndex.value, patch: { others }, alertTouched: false })
}

function onMemberMinAreaPercentChange(index, val) {
  const nextPercent = val === null || val === undefined || val === ''
    ? DEFAULT_MIN_AREA_PERCENT
    : Number(val)
  patchMember(index, { minAreaRatio: percentToAreaRatio(nextPercent) })
}

function nextExpandedAfterRemove(removedIndex, remainingLength) {
  if (remainingLength <= 0) return -1
  if (expandedIndex.value < 0) return -1
  if (removedIndex < expandedIndex.value) return expandedIndex.value - 1
  if (removedIndex === expandedIndex.value) return Math.min(removedIndex, remainingLength - 1)
  return expandedIndex.value
}

function applyMembers(nextMembers, nextExpandedIndex) {
  const node = activeNode.value
  if (!node || activeStepIndex.value < 0) return
  const [first = createDraftStep(node.kind), ...others] = nextMembers
  const patch = {
    ...first,
    others,
    _key: node._key,
    _alertTouched: node._alertTouched,
    lineCrossing: first.lineCrossing || null,
    when: node.when,
    alert: node.alert,
    reportInterval: node.reportInterval,
    match: others.length && node.match === 'ALL' ? 'ALL' : 'ANY'
  }
  expandedIndex.value = nextExpandedIndex
  emit('update-step', { index: activeStepIndex.value, patch })
}

function removeMember(index) {
  if (props.disabled) return
  if (index < 0 || index >= selectedMembers.value.length) return
  const list = [...selectedMembers.value]
  list.splice(index, 1)
  applyMembers(list, nextExpandedAfterRemove(index, list.length))
}

function toggleModel(row) {
  if (props.disabled || row?.disabled) return
  const node = activeNode.value
  if (!node) return
  const list = [...selectedMembers.value]
  const index = selectedIds.value.indexOf(row.id)
  if (index >= 0) {
    list.splice(index, 1)
    applyMembers(list, nextExpandedAfterRemove(index, list.length))
    return
  }
  list.push(createDraftStep(node.kind, {
    modelId: row.id,
    providerId: row.id,
    modelName: row.name,
    annotationType: row.annotationType,
    prompt: list.length ? '' : node.prompt
  }))
  const nextExpanded = expandedIndex.value >= 0 ? expandedIndex.value : 0
  applyMembers(list, nextExpanded)
}

const focusedSmallModelId = computed(() => {
  if (activeNode.value?.kind !== 'SMALL' || !selectedMembers.value.length) return ''
  const target = expandedIndex.value >= 0 && selectedMembers.value[expandedIndex.value]
    ? selectedMembers.value[expandedIndex.value]
    : selectedMembers.value[0]
  return normalizeModelId(target?.modelId)
})

watch(() => activeNode.value?._key, key => {
  if (key) {
    const hasModels = selectedMembers.value.length > 0
    activeTab.value = hasModels ? 'rules' : 'models'
    expandedIndex.value = hasModels ? pickDefaultExpandedIndex() : -1
  } else {
    activeTab.value = 'models'
    expandedIndex.value = -1
  }
  if (inspectorBodyRef.value) inspectorBodyRef.value.scrollTop = 0
}, { immediate: true })

watch(() => selectedMembers.value.length, len => {
  if (len === 0) {
    expandedIndex.value = -1
  } else if (expandedIndex.value >= len) {
    expandedIndex.value = len - 1
  }
})

watch(focusedSmallModelId, id => emit('focus-model', id), { immediate: true })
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
  font-size: 16px;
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
  font-size: 12px;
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
  padding: 12px 14px 20px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.inspector-body > * {
  flex-shrink: 0;
}

/* Two Independent Tabs */
.step-tabs {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  border-bottom: 1px solid #e4eaf3;
}

.step-tab {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  height: 36px;
  padding: 0 8px;
  border: 0;
  background: transparent;
  color: #6b778c;
  font-size: 14px;
  font-weight: 500;
  cursor: pointer;
  transition: color 0.15s ease, background-color 0.15s ease;
}

.step-tab:hover {
  color: #1f2329;
  background: #f8fafd;
}

.step-tab:focus-visible {
  outline: 2px solid var(--el-color-primary, #409eff);
  outline-offset: -2px;
  border-radius: 4px;
}

.step-tab.is-active {
  color: #2563eb;
  font-weight: 600;
}

.step-tab.is-active::after {
  content: '';
  position: absolute;
  left: 0;
  right: 0;
  bottom: -1px;
  height: 2px;
  background: #4086f5;
  border-radius: 2px 2px 0 0;
}

.step-tab-label {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.step-tab-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  line-height: 1;
  background: #f1f5f9;
  color: #64748b;
}

.step-tab.is-active .step-tab-count {
  background: #eef5ff;
  color: #2563eb;
}

.step-tab-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #dc2626;
  flex: none;
}

/* Tab 1: Select Models */
.models-tab-panel {
  display: flex;
  flex-direction: column;
  gap: 8px;
  min-width: 0;
}

.models-tab-panel .model-pick-table {
  --model-list-height: clamp(220px, 44vh, 420px);
}

.models-tab-footer {
  display: flex;
  align-items: center;
  justify-content: center;
  padding-top: 6px;
}

.models-tab-footer .next-rules-btn {
  width: 100%;
  height: 36px;
  border-radius: 8px;
  font-size: 13px;
  font-weight: 500;
}

/* Tab 2: Detection Rules */
.rules-tab-panel {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
}

.rules-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 10px;
  padding: 22px 14px;
  background: #f8fafd;
  border: 1px dashed #d5dfee;
  border-radius: 6px;
  text-align: center;
}

.match-mode-bar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.match-mode-label {
  font-size: 12px;
  font-weight: 500;
  color: #6b778c;
}

.rules-table-wrap {
  width: 100%;
  min-width: 0;
  border: 1px solid #e4eaf3;
  border-radius: 6px;
  background: #ffffff;
  overflow: hidden;
}

.rules-table {
  width: 100%;
  table-layout: fixed;
  border-collapse: collapse;
  font-size: 12px;
}

.rules-table thead th {
  height: 30px;
  padding: 0 8px;
  background: #f8fafc;
  border-bottom: 1px solid #e4eaf3;
  color: #6b778c;
  font-size: 12px;
  font-weight: 500;
  text-align: left;
  white-space: nowrap;
  user-select: none;
}

.rules-table .col-model {
  width: auto;
}

.rules-table .col-conf {
  width: 68px;
  text-align: right;
  padding-left: 4px;
  padding-right: 6px;
}

.rules-table .col-actions {
  width: 108px;
  text-align: right;
  padding-left: 4px;
  padding-right: 6px;
}

.rule-row {
  cursor: pointer;
  background: #ffffff;
  transition: background-color 0.14s ease;
}

.rule-row:hover {
  background: #f5f9ff;
}

.rule-row.is-expanded {
  background: #eef5ff;
}

.rule-row.is-expanded td:first-child {
  box-shadow: inset 3px 0 0 #4086f5;
}

.rule-row td {
  padding: 7px 8px;
  border-bottom: 1px solid #ebeef5;
  vertical-align: middle;
}

.rule-row.is-expanded td {
  border-bottom-color: #d9e8fe;
}

.rules-table tbody tr:last-child td {
  border-bottom: none;
}

.rule-model-cell {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
}

.rule-model-head {
  display: flex;
  align-items: center;
  gap: 5px;
  min-width: 0;
}

.rule-error-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #dc2626;
  flex: none;
}

.rule-model-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  font-weight: 600;
  color: #1f2329;
  line-height: 1.35;
}

.rule-row.is-expanded .rule-model-name {
  color: #1e3a5f;
}

.rule-model-summary {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  color: #6b778c;
  line-height: 1.35;
}

.rule-model-summary.is-error {
  color: #b45309;
}

.rule-conf-val {
  display: inline-block;
  font-size: 12px;
  font-weight: 500;
  color: #1f2329;
  white-space: nowrap;
}

.rule-conf-val.is-invalid {
  color: #dc2626;
  font-weight: 600;
}

.rule-row-actions {
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  gap: 2px;
}

.rule-toggle-btn {
  display: inline-flex;
  align-items: center;
  gap: 2px;
  height: 24px;
  padding: 0 4px;
  border: 0;
  border-radius: 4px;
  background: transparent;
  color: #4086f5;
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;
  transition: background-color 0.14s ease, color 0.14s ease;
}

.rule-toggle-btn:hover {
  background: #e6f0ff;
  color: #2563eb;
}

.rule-toggle-btn.is-expanded {
  color: #2563eb;
}

.rule-toggle-btn:focus-visible {
  outline: 2px solid var(--el-color-primary, #409eff);
  outline-offset: 1px;
}

.rule-chevron {
  font-size: 12px;
  transition: transform 0.16s ease;
}

.rule-toggle-btn.is-expanded .rule-chevron {
  transform: rotate(180deg);
}

.rule-remove-btn {
  width: 24px;
  height: 24px;
  padding: 0;
  border: 0;
  border-radius: 4px;
  background: transparent;
  color: #8c97a8;
  display: inline-grid;
  place-items: center;
  cursor: pointer;
  flex: none;
  transition: background-color 0.14s ease, color 0.14s ease;
}

.rule-remove-btn:hover:not(:disabled) {
  background: #fef2f2;
  color: #dc2626;
}

.rule-remove-btn:disabled {
  opacity: 0.35;
  cursor: not-allowed;
}

.rule-editor-cell {
  padding: 10px 12px 12px;
  background: #f8fafd;
  border-bottom: 1px solid #e4eaf3;
  box-shadow: inset 3px 0 0 #4086f5;
}

.rule-inline-editor {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
}

.inspector-form {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
}

.inspector-form :deep(.el-form-item) {
  margin-bottom: 0;
  min-width: 0;
}

.inspector-form :deep(.el-form-item__content) {
  flex-direction: column;
  align-items: stretch;
  gap: 5px;
  line-height: normal;
  min-width: 0;
}

.inspector-form :deep(.el-form-item__label) {
  display: flex;
  align-items: center;
  padding-right: 0;
  font-size: 12px;
  font-weight: 500;
  color: #1f2329;
  line-height: 1.4;
  margin-bottom: 4px;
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
  font-size: 12px;
  font-weight: 400;
  color: #4086f5;
  flex: none;
}

.passage-rule-row {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 6px 8px;
  padding: 7px 9px;
  border-radius: 6px;
  background: #ffffff;
  border: 1px solid #e4eaf3;
  min-width: 0;
}

.passage-rule-row.is-configured {
  flex-direction: column;
  align-items: stretch;
  gap: 6px;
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
  font-size: 12px;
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
  font-size: 12px;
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
.inspector-form :deep(.el-input-number),
.inspector-form :deep(.el-textarea) {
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
  font-size: 14px;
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
  font-size: 12px;
  font-weight: 500;
  color: #345b96;
  background: #ffffff;
  border: 1px solid #cfdcf0;
  border-radius: 999px;
  padding: 1px 7px;
  line-height: 1.4;
}

.card-meta {
  font-size: 12px;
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
  font-size: 12px;
  font-weight: 500;
  color: #1f2329;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.proto-tag {
  font-size: 12px;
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
  grid-template-columns: minmax(0, 1fr) 88px;
  align-items: center;
  gap: 8px;
  width: 100%;
  padding-left: 4px;
  box-sizing: border-box;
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
  font-size: 12px;
  font-weight: 600;
  color: #1f2329;
}

.when-fixed-chip {
  display: inline-flex;
  align-items: center;
  font-size: 12px;
  font-weight: 500;
  color: #2563eb;
  background: #eef5ff;
  border: 1px solid #c5dcfe;
  border-radius: 999px;
  padding: 1px 8px;
  line-height: 1.5;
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
  margin: 0;
}

.kv-list {
  margin: 0;
  display: grid;
  grid-template-columns: auto minmax(0, 1fr);
  gap: 6px 12px;
  font-size: 12px;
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
  font-size: 12px;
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
  font-size: 12px;
  color: #1f2329;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.alert-step-meta {
  font-size: 12px;
  color: #6b778c;
  flex: none;
}

.tabular {
  font-variant-numeric: tabular-nums;
}

@media (max-height: 800px) {
  .inspector-head {
    padding: 10px 14px;
  }

  .inspector-body {
    padding: 10px 14px 16px;
    gap: 8px;
  }

  .models-tab-panel .model-pick-table {
    --model-list-height: clamp(185px, 38vh, 290px);
  }

  .rule-row td {
    padding: 6px 8px;
  }

  .rule-editor-cell {
    padding: 9px 10px 10px;
  }
}
</style>

<style>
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
  font-size: 12px;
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
