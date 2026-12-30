<template>
  <main class="cloud-config">
    <el-radio-group v-model="mode" class="config-mode" :aria-label="$tp('运行方式')">
      <el-radio-button value="visual">{{ $tp('视觉检测（GPU）') }}</el-radio-button>
      <el-radio-button value="audio">{{ $tp('音频监听（CPU）') }}</el-radio-button>
    </el-radio-group>
    <AudioMonitorPanel v-if="mode === 'audio'" :protocols="protocols" />
    <div v-show="mode === 'visual'">
    <header><div><h1>{{ $tp('算法配置') }}</h1><p>{{ $tp('选择 YOLO 检测或大模型检测，同一摄像机可同时启用多条规则。') }}</p></div></header>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-tabs v-model="tab"><el-tab-pane :label="$tp('摄像机')" name="devices" /><el-tab-pane :label="$tp('已配置算法')" name="bindings" /><el-tab-pane :label="$tp('检测事件')" name="events" /><el-tab-pane :label="$tp('通行日报')" name="passages" /></el-tabs>
    <CloudCameraList v-if="tab === 'devices'" :protocols="protocols" @configure="openPicker" />
    <template v-else-if="tab === 'bindings'">
      <div class="bindings-topbar">
        <div v-if="canReview" class="binding-filter-tabs" role="tablist" :aria-label="$tp('检测方式筛选')">
          <button
            type="button"
            role="tab"
            class="binding-filter-tab"
            :class="{ 'is-active': bindingFilter === 'all' }"
            :aria-selected="String(bindingFilter === 'all')"
            @click="bindingFilter = 'all'"
          >
            <span>{{ $tp('全部') }}</span>
            <span class="filter-count">{{ visionSummary.total + bindingTotal }}</span>
          </button>
          <button
            type="button"
            role="tab"
            class="binding-filter-tab"
            :class="{ 'is-active': bindingFilter === 'vision' }"
            :aria-selected="String(bindingFilter === 'vision')"
            @click="bindingFilter = 'vision'"
          >
            <span class="filter-dot filter-dot--vision" aria-hidden="true"></span>
            <span>{{ $tp('大模型检测') }}</span>
            <span class="filter-count">{{ visionSummary.total }}</span>
          </button>
          <button
            type="button"
            role="tab"
            class="binding-filter-tab"
            :class="{ 'is-active': bindingFilter === 'yolo' }"
            :aria-selected="String(bindingFilter === 'yolo')"
            @click="bindingFilter = 'yolo'"
          >
            <span class="filter-dot filter-dot--yolo" aria-hidden="true"></span>
            <span>{{ $tp('YOLO 检测') }}</span>
            <span class="filter-count">{{ bindingTotal }}</span>
          </button>
        </div>
        <span v-else class="toolbar-note">{{ $tp('同一 GPU 的配置合并运行，变更时短暂重连。') }}</span>
        <div class="config-toolbar-actions">
          <el-button :icon="Refresh" @click="loadBindings(); directRules?.load()">{{ $tp('刷新') }}</el-button>
          <el-button @click="router.push('/event-management')">{{ $tp('前往主动安全') }}</el-button>
        </div>
      </div>

      <div class="bindings-sections">
        <CloudVisionRules
          v-if="canReview"
          v-show="bindingFilter !== 'yolo'"
          ref="directRules"
          :show-empty="bindingFilter === 'vision'"
          @summary="visionSummary = $event"
          @evidence="evidenceId = $event"
        />

        <section v-show="bindingFilter !== 'vision'" class="rule-card rule-card--yolo">
          <div class="rule-card-head">
            <div class="rule-card-title-group">
              <span class="rule-card-icon rule-card-icon--yolo" aria-hidden="true">
                <svg viewBox="0 0 18 18" fill="none">
                  <path d="M3 6.2V4.2C3 3.54 3.54 3 4.2 3H6.2M11.8 3H13.8C14.46 3 15 3.54 15 4.2V6.2M15 11.8V13.8C15 14.46 14.46 15 13.8 15H11.8M6.2 15H4.2C3.54 15 3 14.46 3 13.8V11.8" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" />
                  <circle cx="9" cy="9" r="2.3" fill="currentColor" />
                </svg>
              </span>
              <div class="rule-card-heading">
                <div class="rule-card-title-row">
                  <h3>{{ $tp('YOLO 检测') }}</h3>
                  <span class="rule-count-pill">{{ bindingTotal }}</span>
                  <span v-if="yoloRunningCount > 0" class="rule-running-pill">
                    <span class="rule-running-dot" aria-hidden="true"></span>
                    {{ $tp('检测中') }} {{ yoloRunningCount }}
                  </span>
                </div>
                <p class="rule-card-desc">{{ $tp(canReview ? '调整复核设置不会重启 GPU 检测。' : '同一 GPU 的配置合并运行，变更时短暂重连。') }}</p>
              </div>
            </div>
            <div v-if="canReview" class="rule-card-actions">
              <el-button type="primary" plain :icon="View" :disabled="!checked.length" @click="editReview(checked)">
                {{ $tp('批量设置复核') }}{{ checked.length ? ' · ' + checked.length : '' }}
              </el-button>
            </div>
          </div>

          <el-table class="binding-list rule-card-table" :data="bindings" stripe row-key="id" @selection-change="checked = $event">
            <el-table-column v-if="canReview" type="selection" width="44" />
            <el-table-column :label="$tp('摄像机')" min-width="150">
              <template #default="{ row }">{{ row.camera.name }}<small>{{ row.camera.protocol }}</small></template>
            </el-table-column>
            <el-table-column :label="$tp('算法模型')" min-width="200">
              <template #default="{ row }">
                {{ row.rule.name }}<small>PT · v{{ row.rule.version }}</small>
                <small v-if="row.rule.lineCrossing?.ax != null">
                  {{ $tp('双向过线') }} · {{ detectionClassLabel(row.rule.labels[row.rule.lineCrossing.classId], currentLocale) }}
                </small>
                <small v-if="row.rule.lineCrossing?.zones?.length" class="zone-summary" data-i18n-ignore
                       :title="zoneNames(row.rule.lineCrossing.zones)">
                  {{ $tp('检测区域') }} ({{ row.rule.lineCrossing.zones.length }}) · {{ zoneNames(row.rule.lineCrossing.zones) }}
                </small>
              </template>
            </el-table-column>
            <el-table-column prop="nodeName" label="GPU" min-width="130" show-overflow-tooltip>
              <template #default="{ row }"><span class="node-name" data-i18n-ignore :title="row.nodeName">{{ row.nodeName }}</span></template>
            </el-table-column>
            <el-table-column :label="$tp('大模型复核')" min-width="155">
              <template #default="{ row }">
                <div class="review-cell" v-if="canReview">
                  <button type="button" class="review-link" :class="{ enabled: row.reviewEnabled }"
                    :aria-label="[row.camera.name, row.rule.name, $tp('大模型复核')].join(' · ')" @click="editReview([row])">
                    <el-icon><View /></el-icon>{{ $tp(row.reviewEnabled ? '已开启' : '未开启') }}<el-icon><EditPen /></el-icon>
                  </button>
                  <small v-if="row.reviewEnabled" class="model-detail" data-i18n-ignore :title="modelText(row)">{{ modelText(row) }}</small>
                </div>
                <span v-else>{{ $tp(row.reviewEnabled ? '已开启' : '未开启') }}</span>
              </template>
            </el-table-column>
            <el-table-column :label="$tp('运行状态')" min-width="175">
              <template #default="{ row }"><el-tag size="small" :type="stateTagType(row.state)">{{ $tp(states[row.state] || '等待应用') }}</el-tag><small>{{ translateUiMessage(row.message) }}</small></template>
            </el-table-column>
            <el-table-column :label="$tp('操作')" width="274" fixed="right">
              <template #default="{row}">
                <el-button link type="primary" :icon="VideoPlay" @click="preview = row">{{ $tp('播放') }}</el-button>
                <el-button link type="primary" @click="calibrating = row">{{ $tp('通行规则') }}</el-button>
                <el-button link :type="row.enabled ? 'danger' : 'primary'" :disabled="deletingBindingId === row.id" @click="toggle(row)">{{ $tp(row.enabled ? '停用' : '启用') }}</el-button>
                <el-button link type="danger" :disabled="deletingBindingId === row.id" @click="removeBinding(row)">{{ $tp('删除') }}</el-button>
              </template>
            </el-table-column>
            <template #empty><el-empty :image-size="68" :description="$tp('暂无 YOLO 检测配置，可在「摄像机」页签配置')" /></template>
          </el-table>
          <footer v-if="bindingTotal > 0" class="rule-card-footer">
            <el-pagination v-model:current-page="bindingPage" background :total="bindingTotal" :page-size="20" layout="total, prev, pager, next" @current-change="handleBindingPageChange" />
          </footer>
        </section>
      </div>
    </template>
    <PassageReport v-else-if="tab === 'passages'" />
    <template v-else>
      <section class="rule-card event-card">
        <div class="rule-card-head event-card-head">
          <div class="rule-card-title-group">
            <span class="rule-card-icon rule-card-icon--event" aria-hidden="true">
              <svg viewBox="0 0 18 18" fill="none">
                <path d="M9 2.75L15.1 13.4C15.54 14.17 14.98 15.12 14.1 15.12H3.9C3.02 15.12 2.46 14.17 2.9 13.4L9 2.75Z" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round" />
                <path d="M9 6.8V10.1" stroke="currentColor" stroke-width="1.55" stroke-linecap="round" />
                <circle cx="9" cy="12.5" r="0.95" fill="currentColor" />
              </svg>
            </span>
            <div class="rule-card-heading">
              <div class="rule-card-title-row">
                <h3>{{ $tp('检测事件') }}</h3>
                <span class="rule-count-pill">{{ eventTotal }}</span>
              </div>
              <p class="rule-card-desc">{{ $tp('汇总 YOLO 检测与大模型检测告警，点击缩略图可放大预览画面。') }}</p>
            </div>
          </div>
          <div class="event-search-bar">
            <el-input
              v-model="eventSearch"
              class="event-keyword-input"
              clearable
              :prefix-icon="Search"
              :placeholder="$tp('事件、摄像机、区域或车辆类别')"
              @keyup.enter="searchEvents"
              @clear="searchEvents"
            />
            <el-button type="primary" @click="searchEvents">{{ $tp('搜索') }}</el-button>
            <el-button :icon="Refresh" @click="loadEvents">{{ $tp('刷新事件') }}</el-button>
          </div>
        </div>

        <el-table class="rule-card-table event-list-table" :data="eventRows" stripe row-key="eventId">
          <el-table-column :label="$tp('告警画面')" width="152">
            <template #default="{ row }">
              <div class="event-thumb-frame" :class="{ 'is-empty': !row.media?.annotated }">
                <template v-if="row.media?.annotated">
                  <el-image
                    class="event-thumb-image"
                    :src="row.media.annotated"
                    fit="contain"
                    :preview-src-list="[row.media.annotated]"
                    preview-teleported
                  >
                    <template #error>
                      <span class="event-thumb-fallback" aria-hidden="true"><el-icon><Picture /></el-icon></span>
                    </template>
                  </el-image>
                  <span class="event-thumb-zoom" aria-hidden="true"><el-icon><ZoomIn /></el-icon></span>
                </template>
                <span v-else class="event-thumb-fallback" aria-hidden="true"><el-icon><Picture /></el-icon></span>
              </div>
            </template>
          </el-table-column>

          <el-table-column :label="$tp('事件 / 摄像机')" min-width="340">
            <template #default="{ row }">
              <div class="event-info-cell">
                <div class="event-title-row">
                  <span
                    class="event-engine-dot"
                    :class="isCloudVisionEvent(row) ? 'is-vision' : 'is-yolo'"
                    aria-hidden="true"
                  ></span>
                  <strong class="event-title">{{ formatEventTitle(row) }}</strong>
                  <span
                    v-if="isCloudVisionEvent(row) && cloudVisionConfidenceText(row.detail)"
                    class="event-chip event-chip--vision"
                    data-i18n-ignore
                  >
                    {{ cloudVisionConfidenceText(row.detail) }}
                  </span>
                  <span v-else-if="!isCloudVisionEvent(row)" class="event-chip event-chip--yolo" data-i18n-ignore>YOLO</span>
                </div>

                <p
                  v-if="cloudEventConditionSummary(row)"
                  class="event-condition"
                  data-i18n-ignore
                  :title="cloudEventConditionSummary(row)"
                >
                  {{ cloudEventConditionSummary(row) }}
                </p>
                <p
                  v-else-if="row.alertZones"
                  class="event-condition event-condition--zone"
                  data-i18n-ignore
                  :title="row.alertZones"
                >
                  <span class="event-zone-label">{{ $tp('告警区域') }}</span>{{ row.alertZones }}
                </p>

                <div class="event-meta-row">
                  <span class="event-meta-camera" data-i18n-ignore :title="row.detail?.cameraName">
                    <el-icon aria-hidden="true"><VideoCamera /></el-icon>
                    <span>{{ row.detail?.cameraName || '—' }}</span>
                  </span>
                  <span v-if="row.detail?.modelName" class="event-meta-sep" aria-hidden="true">·</span>
                  <span v-if="row.detail?.modelName" class="event-meta-model" data-i18n-ignore :title="row.detail.modelName">
                    {{ row.detail.modelName }}
                  </span>
                </div>
              </div>
            </template>
          </el-table-column>

          <el-table-column :label="$tp('时间')" width="184">
            <template #default="{ row }">
              <span class="event-time">{{ formatTime(row.detected_at, currentLocale) }}</span>
            </template>
          </el-table-column>

          <el-table-column v-if="canReview" :label="$tp('大模型复核')" width="164">
            <template #default="{ row }">
              <button
                v-if="row.reviewTaskId"
                type="button"
                class="event-review-pill"
                :class="'is-' + reviewStatusTone(row.reviewStatus)"
                @click="showReview(row)"
              >
                <span>{{ $tp(reviewStatus(row.reviewStatus)) }}</span>
                <el-icon aria-hidden="true"><ArrowRight /></el-icon>
              </button>
              <span v-else-if="isCloudVisionEvent(row)" class="event-source-pill">
                <span class="event-source-pill-dot" aria-hidden="true"></span>
                {{ $tp('大模型检测') }}
              </span>
              <span v-else class="event-muted-text">{{ $tp('未开启') }}</span>
            </template>
          </el-table-column>

          <el-table-column :label="$tp('处置状态')" width="124">
            <template #default="{ row }">
              <span v-if="row.reviewPending" class="event-muted-text">—</span>
              <span v-else class="event-status-pill" :class="'is-' + eventStatusMeta(row.event_status).tone">
                <span class="event-status-dot" aria-hidden="true"></span>
                {{ $tp(eventStatusMeta(row.event_status).label) }}
              </span>
            </template>
          </el-table-column>

          <el-table-column :label="$tp('操作')" width="176" fixed="right">
            <template #default="{ row }">
              <div class="event-row-actions">
                <el-button link type="primary" @click="evidenceId = row.eventId">{{ $tp('查看证据') }}</el-button>
                <el-button v-if="!row.reviewPending" link type="primary" @click="handleEvent(row)">{{ $tp('前往处置') }}</el-button>
                <el-button v-else-if="canReview" link type="primary" @click="showReview(row)">{{ $tp('复核详情') }}</el-button>
              </div>
            </template>
          </el-table-column>

          <template #empty>
            <el-empty :image-size="68" :description="$tp('暂无检测事件，启用算法后将在此显示真实告警')" />
          </template>
        </el-table>

        <footer v-if="eventTotal > 0" class="rule-card-footer">
          <el-pagination
            v-model:current-page="eventPage"
            background
            :total="eventTotal"
            :page-size="20"
            layout="total, prev, pager, next"
            @current-change="handleEventPageChange"
          />
        </footer>
      </section>
    </template>
    <el-dialog v-if="reviewing.length && canReview" :model-value="true" append-to-body width="min(540px, 94vw)" align-center
      :title="$tp(reviewing.length > 1 ? '批量设置复核' : '大模型复核')" :close-on-click-modal="!reviewSaving"
      :show-close="!reviewSaving" :close-on-press-escape="!reviewSaving" @close="reviewing = []">
      <div class="review-body">
        <div class="review-target" v-if="reviewing.length === 1">
          <strong data-i18n-ignore>{{ reviewing[0].camera.name }}</strong>
          <span data-i18n-ignore>{{ reviewing[0].rule.name }} · v{{ reviewing[0].rule.version }}</span>
        </div>
        <template v-else>
          <el-alert type="warning" :closable="false" show-icon :title="$tp('将统一修改所选 {count} 条配置的复核模型和补充提示词。', { count: reviewing.length })" />
          <details class="target-list">
            <summary>{{ $tp('已配置算法') }} · {{ reviewing.length }}</summary>
            <div v-for="row in reviewing" :key="row.id" data-i18n-ignore>{{ row.camera.name }} · {{ row.rule.name }} · v{{ row.rule.version }}</div>
          </details>
        </template>
        <CloudReviewEditor v-model="draft" :options="reviewOptions" :loading="reviewLoading" :disabled="reviewSaving"
          :error="reviewError" @retry="loadReviewOptions" />
        <el-alert v-if="reviewSaveError" type="error" :title="reviewSaveError" :closable="false" />
      </div>
      <template #footer>
        <div class="review-actions">
          <el-button :disabled="reviewSaving" @click="reviewing = []">{{ $tp('取消') }}</el-button>
          <el-button type="primary" :disabled="!canSaveReview" :loading="reviewSaving" @click="saveReview">
            {{ $tp(reviewAction) }}
          </el-button>
        </div>
      </template>
    </el-dialog>
    <LineCrossingDialog v-if="calibrating" :key="calibrating.id" :binding="calibrating" @close="calibrating = null" @saved="loadBindings" />
    <CloudDetectionPlayback v-if="preview" :key="preview.id" :row="preview" engine="yolo"
      :status="states[preview.state]" :status-error="!!error" @close="preview = null" @evidence="evidenceId = $event" />
    <el-dialog append-to-body :model-value="!!evidenceId" :title="$tp('云端检测证据')" width="min(900px,96vw)" destroy-on-close @close="evidenceId=null"><CloudDeviceEvidence v-if="evidenceId" :event-id="evidenceId" /></el-dialog>
    <el-drawer v-model="opened" :title="$tp('配置云端算法')" size="min(1100px, 96vw)" :close-on-click-modal="!saving" :close-on-press-escape="!saving" :show-close="!saving">
      <el-alert v-if="formError" :title="formError" type="error" :closable="false" />
      <div v-if="canReview" class="engine-choice">
        <strong>{{ $tp('推理方式') }}</strong>
        <el-radio-group v-model="engine" :disabled="saving" :aria-label="$tp('推理方式')">
          <el-radio-button value="yolo">{{ $tp('YOLO 检测') }}</el-radio-button>
          <el-radio-button value="vision">{{ $tp('大模型检测') }}</el-radio-button>
        </el-radio-group>
      </div>
      <div v-if="engine === 'yolo'" class="config-toolbar">
        <el-select v-model="nodeId" :placeholder="$tp('选择免费 GPU')" :disabled="saving" :aria-label="$tp('选择免费 GPU')" class="node-select">
          <el-option v-for="node in nodes" :key="node.id" :label="node.name" :value="node.id" :disabled="!node.enabled" />
        </el-select>
        <span class="config-toolbar-meta">{{ $tp('{count} 台摄像机', { count: targets.length }) }}</span>
      </div>
      <div class="picker" :class="{ direct: engine === 'vision' }" v-loading="preparing">
        <section><h3>{{ $tp('视频源') }}</h3><div v-for="target in targets" :key="target.protocol + ':' + target.id" class="source"><span>{{ target.deviceName || target.name || target.deviceId }}</span><el-select v-model="target.stream" :disabled="saving" :placeholder="$tp(target.streams.length ? '选择视频源' : '无可用视频源')"><el-option v-for="stream in target.streams" :key="stream.streamId || 'main'" :label="stream.name || $tp('主码流')" :value="stream.streamId || 'main'" :disabled="!stream.supported" /></el-select></div>
          <template v-if="engine === 'yolo'">
          <h3>{{ $tp('选择 PT 模型') }}</h3><el-input v-model="modelSearch" :placeholder="$tp('搜索模型或算法名称')" clearable /><el-empty v-if="!filteredModels.length && !checking" :description="$tp('暂无可用 PT 模型')" />
          <div v-for="model in filteredModels" :key="model.modelId" class="model">
            <el-checkbox :model-value="chosen.some(item => item.modelId === model.modelId)" :disabled="saving || !gpuReady || !model.available" @change="choose(model)">{{ model.name }} · v{{ model.version }} · PT</el-checkbox>
          </div>
          </template>
          <p v-else>{{ $tp('大模型直接分析这些视频源，关闭页面后仍会继续检测。') }}</p>
        </section>
        <aside v-if="engine === 'vision'">
          <CloudVisionEditor :targets="targets" @busy="saving = $event" @saved="opened = false; tab = 'bindings'" />
        </aside>
        <aside v-else><h3>{{ $tp('已选算法与告警规则') }}</h3><p v-if="!chosen.length">{{ $tp('每台摄像机运行全部所选算法') }}</p><section v-for="rule in chosen" :key="rule.modelId" class="rule"><strong>{{ rule.name }}</strong><el-button link :disabled="saving" @click="choose(rule)">{{ $tp('移除') }}</el-button><el-form label-position="top" :disabled="saving"><el-form-item :label="$tp('告警类别')"><el-select v-model="rule.classes" multiple clearable :placeholder="$tp('全部类别')"><el-option v-for="(label,key) in rule.labels" :key="key" :label="detectionClassLabel(label, currentLocale)" :value="Number(key)" /></el-select></el-form-item><el-form-item :label="$tp('置信度')"><el-input-number v-model="rule.confidence" :min="0.01" :max="1" :step="0.05" /></el-form-item><el-form-item :label="$tp('上报间隔（秒）')"><el-input-number v-model="rule.reportInterval" :min="1" :max="86400" /></el-form-item></el-form>
            <CloudReviewEditor v-if="canReview" v-model="rule.review" compact :rule="rule" :options="reviewOptions"
              :loading="reviewLoading" :disabled="saving" :error="reviewError" @retry="loadReviewOptions" />
          </section>
          <el-form label-position="top" :disabled="saving"><el-form-item :label="$tp('采样频率（帧/秒）')"><el-input-number v-model="sampleFps" :min="0.2" :max="30" :step="0.2" /></el-form-item><el-form-item :label="$tp('告警前 / 后录像（秒）')"><el-input-number v-model="preSeconds" :min="0" :max="60" /><el-input-number v-model="postSeconds" :min="1" :max="120" /></el-form-item></el-form>
          <el-button text type="primary" :disabled="saving" @click="preSeconds = postSeconds = 15">{{ $tp('校园取证 · 前后各 15 秒') }}</el-button>
        </aside>
      </div>
      <template #footer><div v-if="engine === 'yolo'" class="drawer-footer"><span>{{ $tp('{models} 个模型 × {cameras} 台摄像机 · 启用后持续检测', { models: chosen.length, cameras: targets.length }) }}</span><el-button :disabled="saving" @click="opened=false">{{ $tp('取消') }}</el-button><el-button :loading="saving" :disabled="!canSaveBindings" @click="save(false)">{{ $tp('保存为停用') }}</el-button><el-button type="primary" :loading="saving" :disabled="!canSaveBindings" @click="save(true)">{{ $tp('保存并启用') }}</el-button></div></template>
    </el-drawer>
    </div>
  </main>
</template>
<script setup>
import { currentLocale, translatePhrase, translateUiMessage } from '@/i18n'
import { detectionClassForSearch, detectionClassLabel } from '@/i18n/detectionClasses'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { cloudAi, cloudError } from '@/api/cloudAi'
import { cloudDevice } from '@/api/cloudDevice'
import { ArrowRight, EditPen, Picture, Refresh, Search, VideoCamera, VideoPlay, View, ZoomIn } from '@element-plus/icons-vue'
import { authManager } from '@/utils/auth'
import { canAccessPage } from '@/utils/menuAccess.mjs'
import { menuPermissions } from '@/utils/menuAccessState'
import { getReviewOptions } from '@/api/llmReview'
import CloudVisionRules from './cloudAi/CloudVisionRules.vue'
import CloudVisionEditor from './cloudAi/CloudVisionEditor.vue'
import CloudCameraList from './cloudAi/CloudCameraList.vue'
import CloudReviewEditor from './cloudAi/CloudReviewEditor.vue'
import { newBindingReviews, reviewDraft, reviewPayload, reviewStatus, validReview } from './cloudAi/cloudReview.mjs'
import { cloudEventConditionSummary, cloudEventSearchClass, cloudEventTitle, cloudVisionConfidenceText, eventStatusMeta, isCloudVisionEvent, reviewStatusTone } from './cloudAi/cloudEventDisplay.mjs'
import AudioMonitorPanel from './cloudAi/AudioMonitorPanel.vue'
import CloudDetectionPlayback from './cloudAi/CloudDetectionPlayback.vue'
import CloudDeviceEvidence from './cloudAi/CloudDeviceEvidence.vue'
import LineCrossingDialog from './cloudAi/LineCrossingDialog.vue'
import PassageReport from './cloudAi/PassageReport.vue'
import { formatTime } from './cloudAi/presentation'
const engine = ref('yolo'), directRules = ref(null)
const bindingFilter = ref('all'), visionSummary = ref({ total: 0, running: 0 })
const mode = ref('visual')
const router=useRouter(), protocols={VLSTREAM:'VLStream',ONVIF:'ONVIF',RTSP:'RTSP',CUSTOM:'自定义',GB28181:'GB28181',ISUP:'ISUP',EHOME:'EHome',DAHUA:'大华'}
const eventRows=ref([]),eventPage=ref(1),eventTotal=ref(0),evidenceId=ref(null)
const calibrating = ref(null), preview = ref(null)
const canReview = computed(() => Array.isArray(menuPermissions.value) && canAccessPage('/llm-review-tasks', menuPermissions.value))
const checked = ref([]), reviewing = ref([]), draft = ref(reviewDraft())
const reviewOptions = ref([]), reviewLoading = ref(false), reviewSaving = ref(false)
const reviewError = ref(''), reviewSaveError = ref('')
let reviewSeq = 0, reviewIdentity
const readyForReview = rule => !rule?.enabled || (canReview.value && !reviewLoading.value && !reviewError.value && validReview(rule, reviewOptions.value))
const reviewAction = computed(() => {
  const wasEnabled = reviewing.value.some(row => row.reviewEnabled)
  if (wasEnabled && !draft.value.enabled) return '关闭复核'
  if (!wasEnabled && draft.value.enabled) return '开启复核'
  return '保存更改'
})
const canSaveReview = computed(() => readyForReview(draft.value) && reviewing.value.some(row =>
  draft.value.enabled !== row.reviewEnabled || (draft.value.enabled &&
    (String(row.reviewProviderId) !== draft.value.providerId || (row.reviewPrompt || '') !== draft.value.promptTemplate.trim()))))
function modelText(row) {
  const model = reviewOptions.value.find(item => String(item.id) === row.reviewProviderId)
  if (!model) return reviewLoading.value ? '…' : translatePhrase('不可用')
  return model.modelName + (model.available ? '' : ' · ' + translatePhrase('不可用'))
}
function showReview(row) {
  router.push({ path: '/llm-review-tasks', query: { taskId: row.reviewTaskId } })
}
async function loadReviewOptions() {
  if (!canReview.value) return
  const seq = ++reviewSeq
  reviewLoading.value = true
  reviewError.value = ''
  try {
    const result = await getReviewOptions(authManager.getIdentitySnapshot())
    if (seq !== reviewSeq) return
    if (result.code !== 200 || !Array.isArray(result.data)) throw Error(translatePhrase('读取复核设置失败'))
    reviewOptions.value = result.data
  } catch (e) {
    if (seq === reviewSeq) {
      reviewOptions.value = []
      reviewError.value = cloudError(e)
    }
  } finally {
    if (seq === reviewSeq) reviewLoading.value = false
  }
}
function editReview(rows) {
  reviewIdentity = authManager.getIdentitySnapshot()
  reviewSaveError.value = ''
  reviewing.value = [...rows]
  draft.value = reviewDraft(rows)
  loadReviewOptions()
}
async function saveReview() {
  if (!canReview.value || !canSaveReview.value || reviewSaving.value || !reviewing.value.length) return
  reviewSaving.value = true
  reviewSaveError.value = ''
  try {
    if (!draft.value.enabled) await ElMessageBox.confirm(translatePhrase('关闭后会移除此处的设置，其他规则和在途任务不受影响。'),
      translatePhrase('关闭复核'), { type: 'warning' })
    if (!authManager.isIdentityCurrent(reviewIdentity)) throw Error(translatePhrase('登录身份已变化'))
    const revisions = Object.fromEntries(reviewing.value.map(row => [row.id, row.revision]))
    const success = await cloudDevice.setReviews(revisions, reviewPayload(draft.value))
    if (success !== true) throw Error(translatePhrase('保存复核设置失败'))
    reviewing.value = []
    checked.value = []
    ElMessage.success(translatePhrase('复核设置已保存'))
    await loadBindings()
  } catch (e) {
    if (!['cancel','close'].includes(e)) reviewSaveError.value = cloudError(e)
  } finally { reviewSaving.value = false }
}
watch(canReview, allowed => {
  if (allowed) loadReviewOptions()
  else { reviewSeq++; reviewing.value = []; checked.value = []; reviewOptions.value = [] }
}, { immediate: true })
const states={DISABLED:'已停用',QUEUED:'排队中',PREPARING:'准备中',RUNNING:'检测中',DEGRADED:'部分异常',UNKNOWN:'状态待确认',STOPPING:'停止中',CANCELLED:'已停止',FAILED:'异常，等待重试'}
const stateTagType = state => ({ RUNNING: 'success', FAILED: 'danger', DEGRADED: 'warning', DISABLED: 'info', CANCELLED: 'info' })[state] || 'primary'
const tab=ref('devices'),error=ref(''),bindings=ref([]),bindingPage=ref(1),bindingTotal=ref(0),deletingBindingId=ref(null)
watch([tab, mode], () => { preview.value = null })
const yoloRunningCount = computed(() => bindings.value.filter(row => row.state === 'RUNNING').length)
const opened=ref(false),targets=ref([]),nodes=ref([]),nodeId=ref(null),models=ref([]),chosen=ref([]),modelSearch=ref(''),formError=ref(''),saving=ref(false),preparing=ref(false),checking=ref(false),sampleFps=ref(2),preSeconds=ref(5),postSeconds=ref(10)
const filteredModels=computed(()=>models.value.filter(m=>(m.available || m.systemPreset) && String(m.name).toLowerCase().includes(modelSearch.value.toLowerCase())))
const gpuReady = ref(false)
const canSaveBindings = computed(() => !preparing.value && !!nodeId.value && gpuReady.value && chosen.value.length > 0 &&
  chosen.value.every(row => models.value.some(model => model.modelId === row.modelId && model.available) && readyForReview(row.review)) &&
  targets.value.every(target => target.stream))
let modelGeneration=0,bindingGeneration=0,timer,pendingSubmission=null,pendingSignature=null
async function loadBindings(previewOnly = false) {
  const seq = ++bindingGeneration
  try {
    error.value = ''
    const result = await cloudDevice.list({ page: bindingPage.value, size: 20 })
    if (seq === bindingGeneration) {
      if (preview.value) preview.value = result.records?.find(row => row.id === preview.value.id) || null
      // Preserve the user's batch selection while the preview follows its rule.
      if (previewOnly === true) return
      bindings.value = result.records || []
      bindingTotal.value = Number(result.total || 0)
    }
  } catch (e) {
    if (seq === bindingGeneration) error.value = cloudError(e)
  }
}
function handleBindingPageChange(nextPage) {
  if (typeof nextPage === 'number' && nextPage > 0) bindingPage.value = nextPage
  loadBindings()
}
let eventGeneration=0
const eventSearch = ref('')
let appliedSearch = ''
function searchEvents() {
  appliedSearch = eventSearch.value.trim()
  handleEventPageChange(1)
}
function zoneNames(zones) {
  return zones.map(zone => zone.name).join(' · ')
}
const formatEventTitle = row => cloudEventTitle(row, currentLocale.value, detectionClassLabel, translatePhrase)
async function loadEvents() {
  const seq = ++eventGeneration
  try {
    const data = await cloudDevice.events({
      page: eventPage.value, size: 20, search: appliedSearch || undefined,
      detectionClass: cloudEventSearchClass(appliedSearch, currentLocale.value, detectionClassForSearch)
    })
    if (seq !== eventGeneration) return
    eventRows.value = data.records.map(row => {
      const zones = (row.detail.detections || []).map(item => item.zoneName).filter(Boolean)
      if (row.detail.observation) zones.push(row.detail.observation.zoneName)
      return { ...row, alertZones: [...new Set(zones)].join(' · ') }
    })
    eventTotal.value = Number(data.total)
    error.value = ''
  } catch (e) {
    if (seq === eventGeneration) error.value = cloudError(e)
  }
}
function handleEventPageChange(nextPage) {
  if (typeof nextPage === 'number' && nextPage > 0) eventPage.value = nextPage
  loadEvents()
}
const handleEvent=row=>router.push({path:'/event-management',query:{eventId:row.eventId,from:'cloud-device'}})
watch(tab,value=>{checked.value=[];if(value==='events')loadEvents();else if(value==='bindings')loadBindings()})
watch(bindingFilter, value => { if (value === 'vision') checked.value = [] })
watch(canReview, allowed => { if (!allowed) { bindingFilter.value = 'all'; visionSummary.value = { total: 0, running: 0 } } })
async function openPicker(rows) {
  loadReviewOptions()
  nodeId.value = null
  engine.value = 'yolo'
  opened.value = preparing.value = true
  formError.value = ''
  chosen.value = []
  models.value = []
  modelSearch.value = ''
  nodes.value = []
  targets.value = rows.map(row => ({ ...row, streams: [], stream: null }))
  const current = targets.value
  cloudDevice.nodes().then(data => {
    if (targets.value !== current || !opened.value) return
    nodes.value = data
    const preferred = data.find(node => node.enabled && node.state === 'READY') || data.find(node => node.enabled)
    nodeId.value = preferred?.id ?? null
  }).catch(e => {
    if (targets.value === current && engine.value === 'yolo') formError.value = cloudError(e)
  })
  try {
    await Promise.all(current.map(async target => {
      target.streams = await cloudAi.streams(target.protocol, target.id)
      const first = target.streams.find(s => s.supported)
      target.stream = first ? (first.streamId || 'main') : null
    }))
  } catch (e) {
    if (targets.value === current) formError.value = cloudError(e)
  } finally {
    if (targets.value === current) preparing.value = false
  }
}
// Only the selected GPU in an open YOLO drawer may update model availability.
const activeGpu = computed(() => opened.value && mode.value === 'visual' && engine.value === 'yolo' ? nodeId.value : null)
const pendingChecks = new Map()
let checkedAt = 0
watch(nodeId, () => {
  chosen.value = []
  models.value = []
}, { flush: 'sync' })
watch(activeGpu, id => {
  modelGeneration++
  gpuReady.value = false
  checking.value = false
  if (id) refreshGpu()
}, { flush: 'sync' })

async function refreshGpu() {
  const id = activeGpu.value
  if (!id || checking.value || saving.value || globalThis.document?.hidden) return
  const generation = modelGeneration
  checking.value = true
  try {
    // Switching A → B → A should share A's running probe. The API also checks the login identity.
    if (!pendingChecks.has(id)) {
      pendingChecks.set(id, cloudDevice.environment(id).finally(() => pendingChecks.delete(id)))
    }
    const catalog = models.value.length ? models.value : cloudDevice.models(id).then(list => {
      if (generation === modelGeneration) models.value = list
      return list
    })
    const [status, list] = await Promise.all([pendingChecks.get(id), catalog])
    if (generation !== modelGeneration) return
    gpuReady.value = status?.ready === true
    if (gpuReady.value) {
      models.value = list.map(model => model.systemPreset ? (status.preset || { ...model, available: false }) : model)
      for (const rule of chosen.value) {
        const model = models.value.find(item => item.modelId === rule.modelId)
        if (model?.available && model.systemPreset) rule.labels = model.labels
      }
    }
  } catch {
    if (generation === modelGeneration) gpuReady.value = false
  } finally {
    if (generation === modelGeneration) {
      checking.value = false
      checkedAt = Date.now()
    }
  }
}
function choose(model){const index=chosen.value.findIndex(m=>m.modelId===model.modelId);if(index>=0)chosen.value.splice(index,1);else chosen.value.push({...model,classes:[],confidence:0.5,reportInterval:30,review:reviewDraft()})}
async function save(enabled){
  if (!canSaveBindings.value || saving.value) return
  saving.value=true;formError.value=''
  try{
    const desired={enabled,reviews:newBindingReviews(chosen.value),nodeId:nodeId.value,targets:targets.value.map(t=>({protocol:t.protocol,id:t.id,stream:t.stream})),models:chosen.value.map(({modelId,classes,confidence,reportInterval})=>({modelId,classes,confidence,reportInterval})),sampleFps:sampleFps.value,preSeconds:preSeconds.value,postSeconds:postSeconds.value}
    const signature=JSON.stringify(desired)
    if(!pendingSubmission || pendingSignature!==signature){
      const cameras=await Promise.all(desired.targets.map(t=>cloudDevice.bind({protocol:t.protocol,deviceRowId:String(t.id),streamId:t.stream==='main'?null:t.stream})))
      pendingSubmission={operationId:crypto.randomUUID(),updates:{},reviews:desired.reviews,config:{nodeId:desired.nodeId,enabled:desired.enabled,cameras:cameras.map(c=>c.grantId),models:desired.models,sampleFps:desired.sampleFps,preSeconds:desired.preSeconds,postSeconds:desired.postSeconds}}
      pendingSignature=signature
    }
    let result=await cloudDevice.save(pendingSubmission)
    if(result.conflicts?.length){
      await ElMessageBox.confirm(translatePhrase('{items} 已配置。是否明确更新这些项？其他算法保留。', { items: result.conflicts.map(c=>`${c.camera} · ${c.model}`).join('；') }),translatePhrase('配置冲突'),{confirmButtonText:translatePhrase('更新冲突项'),cancelButtonText:translatePhrase('取消'),type:'warning'})
      pendingSubmission.updates=Object.fromEntries(result.conflicts.map(c=>[c.id,c.revision]))
      result=await cloudDevice.save(pendingSubmission)
    }
    if(!result.accepted)throw new Error(translatePhrase('配置已被其他操作更新，请重新加载'))
    pendingSubmission=null;pendingSignature=null;opened.value=false;tab.value='bindings';await loadBindings();ElMessage.success(translatePhrase(enabled ? '配置已保存，正在应用' : '配置已保存为停用，可继续设置通行规则'))
  }catch(e){if(!['cancel','close'].includes(e))formError.value=cloudError(e)}finally{saving.value=false}
}
async function toggle(row){try{await ElMessageBox.confirm(translatePhrase(row.enabled?'停用此算法？同一GPU的其他配置将有序重连继续检测。':'启用此算法并合并到GPU检测？'),translatePhrase('确认配置'),{confirmButtonText:translatePhrase('确认'),cancelButtonText:translatePhrase('取消')});await cloudDevice.toggle(row);await loadBindings()}catch(e){if(!['cancel','close'].includes(e))error.value=cloudError(e)}}
async function removeBinding(row) {
  if (deletingBindingId.value) return
  const identity = authManager.getIdentitySnapshot()
  deletingBindingId.value = row.id
  try {
    const notice = row.enabled
      ? '删除后将自动停用此算法，同一 GPU 的其他配置将有序重连继续检测，历史告警与通行日报仍会保留，是否继续？'
      : '删除此算法配置？历史告警与通行日报仍会保留。'
    await ElMessageBox.confirm(translatePhrase(notice), translatePhrase('删除规则'), {
      confirmButtonText: translatePhrase('删除'),
      cancelButtonText: translatePhrase('取消'),
      type: 'warning',
      confirmButtonClass: 'el-button--danger'
    })
    if (!authManager.isIdentityCurrent(identity)) return
    await cloudDevice.deleteBinding(row)
    checked.value = checked.value.filter(item => item.id !== row.id)
    if (preview.value?.id === row.id) preview.value = null
    if (calibrating.value?.id === row.id) calibrating.value = null
    if (bindings.value.length === 1 && bindingPage.value > 1) bindingPage.value--
    ElMessage.success(translatePhrase('规则已删除'))
    await loadBindings()
  } catch (e) {
    if (!['cancel', 'close'].includes(e)) error.value = cloudError(e)
  } finally {
    deletingBindingId.value = null
  }
}
function pollVisual() {
  if (activeGpu.value && Date.now() - checkedAt >= (gpuReady.value ? 30000 : 10000)) refreshGpu()
  if (tab.value === 'bindings' && !reviewing.value.length && (!checked.value.length || preview.value)) {
    loadBindings(checked.value.length > 0)
  }
  else if (tab.value === 'events' && !evidenceId.value) loadEvents()
}
watch(mode, value => {
  clearInterval(timer)
  if (value === 'visual') {
    pollVisual()
    timer = setInterval(pollVisual, 10000)
  }
})
onMounted(() => {
  timer = setInterval(pollVisual, 10000)
  document.addEventListener('visibilitychange', refreshGpu)
})
onUnmounted(() => {
  reviewSeq++; modelGeneration++; bindingGeneration++; eventGeneration++
  clearInterval(timer)
  document.removeEventListener('visibilitychange', refreshGpu)
})
</script>
<style scoped>
.config-mode { margin-bottom: 16px; }
.bindings-topbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 14px;
  margin: 4px 0 16px;
}
.binding-filter-tabs {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  padding: 4px;
  border-radius: 11px;
  background: #f1f4f9;
  border: 1px solid #e6ebf4;
}
.binding-filter-tab {
  display: inline-flex;
  align-items: center;
  gap: 7px;
  height: 30px;
  padding: 0 12px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: #5b677a;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: background-color 0.16s ease, color 0.16s ease, box-shadow 0.16s ease;
}
.binding-filter-tab:hover:not(.is-active) {
  color: #1f2329;
  background: rgba(255, 255, 255, 0.55);
}
.binding-filter-tab.is-active {
  background: #ffffff;
  color: #1f2329;
  font-weight: 600;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.08), 0 0 0 1px rgba(15, 23, 42, 0.04);
}
.filter-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex: none;
}
.filter-dot--vision { background: #10b981; }
.filter-dot--yolo { background: #4086f5; }
.filter-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 19px;
  height: 18px;
  padding: 0 6px;
  border-radius: 999px;
  background: rgba(100, 116, 139, 0.12);
  color: #526075;
  font-size: 11px;
  font-weight: 600;
  line-height: 1;
}
.binding-filter-tab.is-active .filter-count {
  background: #eaf2ff;
  color: #2f65d8;
}
.bindings-sections {
  display: flex;
  flex-direction: column;
  gap: 18px;
}
.rule-card {
  border: 1px solid #e4eaf3;
  border-radius: 14px;
  background: #ffffff;
  overflow: hidden;
  box-shadow: 0 1px 3px rgba(15, 23, 42, 0.03);
}
.rule-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  padding: 13px 18px;
  background: linear-gradient(180deg, #fafcfe 0%, #f5f9fc 100%);
  border-bottom: 1px solid #eaeff6;
}
.rule-card-title-group {
  display: flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
}
.rule-card-icon {
  display: inline-grid;
  place-items: center;
  flex: none;
  width: 32px;
  height: 32px;
  border-radius: 9px;
  color: #ffffff;
}
.rule-card-icon svg {
  width: 17px;
  height: 17px;
  display: block;
}
.rule-card-icon--yolo {
  background: linear-gradient(135deg, #4086f5 0%, #2563eb 100%);
  box-shadow: 0 4px 10px -2px rgba(64, 134, 245, 0.34);
}
.rule-card-icon--event {
  background: linear-gradient(135deg, #3b82f6 0%, #4f46e5 100%);
  box-shadow: 0 4px 10px -2px rgba(59, 130, 246, 0.32);
}
.event-card {
  margin-top: 4px;
}
.event-card-head {
  gap: 12px 18px;
}
.event-search-bar {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.event-search-bar :deep(.el-button + .el-button) {
  margin-left: 0;
}
.event-keyword-input {
  width: 280px;
  max-width: 100%;
}
.rule-card-table.event-list-table :deep(td.el-table__cell) {
  padding: 13px 0;
  vertical-align: middle;
}
.rule-card-table.event-list-table :deep(th.el-table__cell:first-child .cell),
.rule-card-table.event-list-table :deep(td.el-table__cell:first-child .cell) {
  padding-left: 18px;
}
.rule-card-table.event-list-table :deep(th.el-table__cell:last-child .cell),
.rule-card-table.event-list-table :deep(td.el-table__cell:last-child .cell) {
  padding-right: 18px;
}
.rule-card-table.event-list-table :deep(.el-table__body .cell) {
  display: block;
}
.event-thumb-frame {
  position: relative;
  display: flex;
  align-items: center;
  justify-content: center;
  width: 124px;
  height: 70px;
  border-radius: 9px;
  overflow: hidden;
  background: #0f172a;
  border: 1px solid #dbe3ef;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
  transition: border-color 0.16s ease, box-shadow 0.16s ease, transform 0.16s ease;
}
.event-thumb-frame:not(.is-empty):hover {
  border-color: #93c5fd;
  box-shadow: 0 6px 14px -6px rgba(37, 99, 235, 0.35);
  transform: translateY(-1px);
}
.event-thumb-frame.is-empty {
  background: #f1f5f9;
  border-style: dashed;
}
.event-thumb-image {
  width: 100%;
  height: 100%;
  display: block;
}
.event-thumb-fallback {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 100%;
  color: #94a3b8;
  font-size: 20px;
}
.event-thumb-zoom {
  position: absolute;
  right: 5px;
  bottom: 5px;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 22px;
  height: 22px;
  border-radius: 6px;
  background: rgba(15, 23, 42, 0.68);
  color: #f8fafc;
  font-size: 12px;
  opacity: 0;
  pointer-events: none;
  transition: opacity 0.16s ease;
}
.event-thumb-frame:hover .event-thumb-zoom {
  opacity: 1;
}
.event-info-cell {
  display: flex;
  flex-direction: column;
  gap: 5px;
  min-width: 0;
}
.event-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 7px;
  min-width: 0;
}
.event-engine-dot {
  width: 7px;
  height: 7px;
  border-radius: 50%;
  flex: none;
}
.event-engine-dot.is-vision {
  background: #10b981;
  box-shadow: 0 0 0 3px rgba(16, 185, 129, 0.14);
}
.event-engine-dot.is-yolo {
  background: #3b82f6;
  box-shadow: 0 0 0 3px rgba(59, 130, 246, 0.14);
}
.event-title {
  font-size: 14px;
  font-weight: 600;
  line-height: 1.35;
  color: #1f2329;
  letter-spacing: -0.01em;
}
.event-chip {
  display: inline-flex;
  align-items: center;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  line-height: 1;
  letter-spacing: 0.01em;
}
.event-chip--vision {
  background: #ecfdf5;
  color: #059669;
  border: 1px solid rgba(16, 185, 129, 0.22);
}
.event-chip--yolo {
  background: #eff6ff;
  color: #2563eb;
  border: 1px solid rgba(59, 130, 246, 0.2);
}
.event-condition {
  margin: 0;
  font-size: 12.5px;
  line-height: 1.45;
  color: #334155;
  display: -webkit-box;
  -webkit-line-clamp: 2;
  -webkit-box-orient: vertical;
  overflow: hidden;
}
.event-condition--zone {
  color: #475569;
}
.event-zone-label {
  display: inline-flex;
  align-items: center;
  margin-right: 6px;
  padding: 1px 6px;
  border-radius: 4px;
  background: #f1f5f9;
  color: #475569;
  font-size: 11px;
  font-weight: 500;
}
.event-meta-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 6px;
  min-width: 0;
  font-size: 12px;
  line-height: 1.4;
  color: #64748b;
}
.event-meta-camera {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
  max-width: 100%;
  color: #475569;
  font-weight: 500;
}
.event-meta-camera .el-icon {
  flex: none;
  font-size: 13px;
  color: #94a3b8;
}
.event-meta-camera span,
.event-meta-model {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}
.event-meta-sep {
  color: #cbd5e1;
  flex: none;
}
.event-time {
  font-size: 12.5px;
  color: #475569;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}
.event-review-pill {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  height: 26px;
  padding: 0 9px;
  border-radius: 999px;
  border: 1px solid transparent;
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;
  transition: filter 0.14s ease, box-shadow 0.14s ease;
}
.event-review-pill .el-icon {
  font-size: 12px;
}
.event-review-pill:hover {
  filter: brightness(0.96);
  box-shadow: 0 0 0 1px currentColor;
}
.event-review-pill.is-success {
  background: #ecfdf5;
  color: #059669;
  border-color: rgba(16, 185, 129, 0.22);
}
.event-review-pill.is-warning {
  background: #fffbeb;
  color: #b45309;
  border-color: rgba(245, 158, 11, 0.28);
}
.event-review-pill.is-danger {
  background: #fef2f2;
  color: #dc2626;
  border-color: rgba(239, 68, 68, 0.24);
}
.event-review-pill.is-muted {
  background: #f1f5f9;
  color: #475569;
  border-color: #e2e8f0;
}
.event-review-pill.is-primary {
  background: #eff6ff;
  color: #2563eb;
  border-color: rgba(59, 130, 246, 0.22);
}
.event-source-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 24px;
  padding: 0 9px;
  border-radius: 999px;
  background: #f0fdf4;
  border: 1px solid rgba(16, 185, 129, 0.2);
  color: #047857;
  font-size: 12px;
  font-weight: 500;
  white-space: nowrap;
}
.event-source-pill-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #10b981;
}
.event-status-pill {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 24px;
  padding: 0 9px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 500;
  white-space: nowrap;
}
.event-status-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
}
.event-status-pill.is-primary {
  background: #eff6ff;
  color: #2563eb;
}
.event-status-pill.is-warning {
  background: #fffbeb;
  color: #b45309;
}
.event-status-pill.is-success {
  background: #ecfdf5;
  color: #059669;
}
.event-status-pill.is-muted {
  background: #f1f5f9;
  color: #64748b;
}
.event-muted-text {
  color: #94a3b8;
  font-size: 12.5px;
}
.event-row-actions {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  white-space: nowrap;
}
.rule-card-heading { min-width: 0; }
.rule-card-title-row {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}
.rule-card-title-row h3 {
  margin: 0;
  font-size: 14.5px;
  font-weight: 600;
  line-height: 1.3;
  color: #1f2329;
}
.rule-count-pill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 22px;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  background: #eaf1fb;
  color: #36527a;
  font-size: 11.5px;
  font-weight: 600;
  line-height: 1;
}
.rule-running-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 20px;
  padding: 0 8px;
  border-radius: 999px;
  background: rgba(16, 185, 129, 0.12);
  color: #059669;
  font-size: 11.5px;
  font-weight: 500;
  line-height: 1;
}
.rule-running-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #10b981;
}
.rule-card-desc {
  margin: 3px 0 0;
  font-size: 12px;
  line-height: 1.45;
  color: #6b778c;
}
.rule-card-actions {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}
.rule-card-table { width: 100%; }
.rule-card-table :deep(.el-table__inner-wrapper::before) { display: none; }
.rule-card-table :deep(th.el-table__cell) {
  background: #f8fafd;
  color: #5b677a;
  font-size: 12.5px;
  font-weight: 600;
  padding: 10px 0;
}
.rule-card-table :deep(td.el-table__cell) {
  padding: 12px 0;
  vertical-align: top;
}
.rule-card-footer {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  padding: 12px 18px;
  border-top: 1px solid #eef2f7;
  background: #fafcfe;
}
.binding-list :deep(.el-table__body .cell:has(>small)) { display:block; }
.review-cell { display:flex; flex-direction:column; align-items:flex-start; width:100%; min-width:0; }
.review-link { display:inline-flex; white-space:nowrap; align-items:center; gap:6px; border:0; border-radius:6px; padding:6px 9px; cursor:pointer; font:inherit; color:var(--el-color-primary); background:var(--el-color-primary-light-9) }
.review-link.enabled { color:#128155; background:#e8f7f0 }
.review-link:hover { box-shadow:inset 0 0 0 1px currentColor }
.model-detail { font-size:12px; }
.node-name, .model-detail { max-width:100%; white-space:nowrap; text-overflow:ellipsis; overflow:hidden; }
.review-body { max-height:calc(100dvh - 206px); overflow:auto; padding:0 3px; }
.review-target { display:flex; align-items:baseline; flex-wrap:wrap; gap:5px 12px; margin-bottom:14px; overflow-wrap:anywhere; }
.review-target strong { font-size:16px; color:var(--el-text-color-primary); }
.target-list { margin:12px 0; line-height:1.8; max-height:110px; overflow:auto; }
.target-list summary { cursor:pointer; color:var(--el-color-primary); }
.review-actions { display:flex; justify-content:flex-end; gap:10px; }
.review-actions .el-button { margin:0; }
.review-actions .el-button--primary:disabled,.drawer-footer .el-button--primary:disabled { opacity:.5; cursor:not-allowed; }
main.cloud-config{min-width:0;flex:1 0 auto;height:auto;padding:16px 22px 84px;background:#fff;border-radius:16px;color:#152540}
header{display:flex;align-items:center;justify-content:space-between;gap:12px 16px;margin-bottom:10px}
header>div{display:flex;align-items:baseline;flex-wrap:wrap;gap:4px 12px;min-width:0}
h1{font-size:17px;font-weight:600;line-height:24px;margin:0;color:#1F2329;white-space:nowrap}
header p{margin:0;color:#8A8F99;font-size:12.5px;line-height:20px}
.cloud-config :deep(.el-tabs__header){margin-bottom:12px}
p,small,.config-footer{color:#7b8ba5;font-size:13px}
small{display:block;margin-top:5px}
.zone-summary{overflow:hidden;text-overflow:ellipsis;white-space:nowrap}
.config-toolbar{display:flex;align-items:center;justify-content:flex-start;flex-wrap:wrap;gap:10px 12px;margin:16px 0}
.config-toolbar :deep(.el-button + .el-button){margin-left:0}
.config-toolbar--split{justify-content:space-between}
.config-toolbar-actions{display:inline-flex;align-items:center;flex-wrap:wrap;gap:10px}
.config-toolbar-actions :deep(.el-button + .el-button){margin-left:0}
.config-toolbar-meta{margin-inline-start:auto;color:#7b8ba5;font-size:13px;white-space:nowrap}
.toolbar-note{color:#7b8ba5;font-size:13px}
.keyword-input{width:240px;max-width:100%}
.node-select{width:260px;max-width:100%}
.config-footer{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:12px;margin-top:20px}
.config-footer--end{justify-content:flex-end}
.cloud-config :deep(.el-table .el-button.is-link){height:28px;margin:0 !important;padding:0 7px !important;border:0 !important;border-radius:6px;background:transparent !important;box-shadow:none !important;transform:none !important}
.cloud-config :deep(.el-table .el-button.is-link:not(.is-disabled):hover),
.cloud-config :deep(.el-table .el-button.is-link:not(.is-disabled):focus-visible){border:0 !important;background-color:var(--el-color-primary-hb) !important;color:var(--el-color-primary) !important}
.cloud-config :deep(.el-table .el-button.is-link.is-disabled){background:transparent !important;color:var(--el-text-color-placeholder) !important}
.picker{display:grid;grid-template-columns:1fr 340px;gap:28px}
.engine-choice{display:flex;align-items:center;gap:16px;margin-bottom:18px}
.picker.direct{grid-template-columns:minmax(260px,1fr) minmax(370px,1.2fr);align-items:start}
.picker.direct p{line-height:1.7}
@media(max-width:850px){.picker.direct{grid-template-columns:1fr}}
.picker aside{background:#f7f9fd;padding:20px;border-radius:10px}
.source{display:flex;gap:16px;align-items:center;padding:10px 0;border-bottom:1px solid #eef1f6}
.source>span{flex:1}
.source>.el-select{width:190px}
.model{padding:14px 4px;border-bottom:1px solid #edf0f7}
.rule{padding-bottom:16px;margin-bottom:18px;border-bottom:1px solid #e3e8f1}
.rule>.el-button{float:right}
.drawer-footer{display:flex;align-items:center;justify-content:flex-end;gap:12px}
.drawer-footer>span{margin-right:auto;font-size:13px;color:#7485a0}
@media(max-width:1440px){main.cloud-config{padding:16px 20px 84px}}
@media(max-width:900px){.picker{grid-template-columns:1fr}main.cloud-config{padding:16px 16px 92px}header{align-items:flex-start;gap:10px}.config-toolbar-meta{margin-inline-start:0}.drawer-footer{flex-wrap:wrap}}
</style>
