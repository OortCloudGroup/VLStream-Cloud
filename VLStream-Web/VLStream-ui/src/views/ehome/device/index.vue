<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
-->
<template>
  <DeviceClassificationLayout
    :key="classificationKey"
    protocol-type="EHOME"
    :selected-device-keys="selectedKeys"
    @filter-change="filterClassification"
    @assigned="loadDevices"
  >
    <section class="ehome-page">
      <header class="page-heading">
        <div class="heading-copy">
          <div class="protocol-icon"><img :src="ehomeIcon" alt="" /></div>
          <h1>{{ $tp('EHome 设备') }}</h1>
          <span class="protocol-badge">EHome 2.x / 3.x / 4.x</span>
          <span class="count-pill">{{ total }}</span>
          <p>{{ $tp('海康旧版主动接入设备 · 与 ISUP 5.0 分开管理') }}</p>
        </div>
        <div class="heading-actions">
          <el-button type="primary" :icon="Plus" @click="guide = true">{{ $tp('接入设备') }}</el-button>
        </div>
      </header>

      <div class="connection-strip">
        <div class="strip-status">
          <span class="status-dot" :class="{ online: service.registrationReady }" />
          <strong>{{ service.registrationReady ? $tp('注册服务就绪') : $tp('注册服务未就绪') }}</strong>
          <span
            class="service-address"
            :title="shownAddress + (service.registrationPort ? ':' + service.registrationPort : '')"
          >{{ shownAddress }}<span v-if="service.registrationPort">:{{ service.registrationPort }}</span></span>
        </div>
        <el-button link type="primary" @click="guide = true">{{ $tp('接入指南') }} <el-icon><ArrowRight /></el-icon></el-button>
      </div>
      <el-alert v-if="serviceLoaded && !service.registrationReady" :title="service.message || $tp('接入服务未启动')" type="warning" :closable="false" show-icon />

      <el-form class="filters" @submit.prevent="search">
        <el-input v-model="query.keyword" :placeholder="$tp('搜索名称、设备 ID、序列号或 IP')" clearable :prefix-icon="Search" @clear="search" />
        <el-select v-model="query.status" :placeholder="$tp('全部状态')" clearable @change="search"><el-option :label="$tp('在线')" value="ON" /><el-option :label="$tp('离线')" value="OFFLINE" /></el-select>
        <el-select v-model="query.devProtocolVersion" :placeholder="$tp('全部版本')" clearable @change="search"><el-option v-for="version in ['2', '3', '4']" :key="version" :label="`EHome ${version}.x`" :value="version" /></el-select>
        <el-button native-type="submit" type="primary" plain>{{ $tp('搜索') }}</el-button>
        <el-button :icon="Refresh" :loading="loading" :aria-label="$tp('刷新设备列表')" @click="refresh" />
      </el-form>
      <el-alert v-if="loadError" :title="loadError" type="error" :closable="false" show-icon />

      <div class="ehome-table-wrap">
        <el-table v-loading="loading" :data="rows" class="device-table" height="100%" stripe row-key="id" @selection-change="selection => selectedKeys = selection.map(row => String(row.id))">
          <el-table-column type="selection" width="40" />
          <el-table-column :label="$tp('设备')" min-width="124" show-overflow-tooltip>
            <template #default="{ row }">
              <div class="device-cell">
                <div class="device-name">{{ row.name || row.deviceId }}</div>
                <div v-if="row.deviceId && row.name && row.name !== row.deviceId" class="device-id">{{ row.deviceId }}</div>
              </div>
            </template>
          </el-table-column>
          <el-table-column :label="$tp('状态')" width="78">
            <template #default="{ row }">
              <span class="device-status" :class="{ online: row.status === 'ON' }"><i />{{ row.status === 'ON' ? $tp('在线') : $tp('离线') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="$tp('协议版本')" width="94">
            <template #default="{ row }">
              <span class="version-label">{{ row.devProtocolVersion ? `EHome ${row.devProtocolVersion}` : $tp('未识别') }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="$tp('设备 IP')" prop="ipAddress" width="122" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="mono-cell">{{ row.ipAddress || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="$tp('最近更新')" prop="updateTime" width="150" show-overflow-tooltip>
            <template #default="{ row }">
              <span class="mono-cell">{{ row.updateTime || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column :label="$tp('操作')" fixed="right" width="132">
            <template #default="{ row }">
              <div class="device-actions">
                <el-button link type="primary" @click="openPreview(row)">{{ $tp('通道 / 预览') }}</el-button>
                <el-button link type="primary" @click="openEdit(row)">{{ $tp('编辑') }}</el-button>
              </div>
            </template>
          </el-table-column>
          <template #empty><span /></template>
        </el-table>

        <div v-if="!loading && !rows.length" class="empty-state">
          <el-icon><VideoCamera /></el-icon>
          <h3>{{ loadError ? $tp('设备列表加载失败') : filtered ? $tp('没有找到匹配的设备') : $tp('等待第一台 EHome 设备接入') }}</h3>
          <p>{{ loadError ? $tp('请确认 WVP 服务可用后重试。') : filtered ? $tp('试试其他关键词或筛选条件。') : $tp('在设备端启用 EHome，并填写上方服务器地址和注册端口。') }}</p>
          <el-button v-if="!filtered && !loadError" type="primary" plain @click="guide = true">{{ $tp('查看接入步骤') }}</el-button>
          <el-button v-else @click="loadError ? refresh() : resetFilters()">{{ loadError ? $tp('重试') : $tp('清空筛选') }}</el-button>
        </div>
      </div>

      <footer class="ehome-footer">
        <span class="footnote"><el-icon><InfoFilled /></el-icon>{{ $tp('ISUP 5.0 设备继续使用左侧 ISUP 协议入口。') }}</span>
        <pagination v-show="total > 0" :total="total" v-model:page="query.pageNum" v-model:limit="query.pageSize" @pagination="loadDevices" />
      </footer>
    </section>
  </DeviceClassificationLayout>

  <el-drawer v-model="guide" :title="$tp('接入 EHome 设备')" size="min(480px, 94vw)" append-to-body>
    <div class="guide-intro"><b>EHome</b><h2>{{ $tp('让设备主动连接平台') }}</h2><p>{{ $tp('适用于海康 EHome 2.x / 3.x / 4.x，ISUP 5.0 使用独立入口。') }}</p></div>
    <ol class="guide-steps">
      <li><h3>{{ $tp('开启平台接入') }}</h3><p>{{ $tp('进入设备的网络高级配置，选择 ISUP（原 EHome）并启用。') }}</p></li>
      <li><h3>{{ $tp('填写服务器参数') }}</h3><div class="guide-values"><div><span>{{ $tp('服务器地址') }}</span><strong>{{ shownAddress }}</strong></div><div><span>{{ $tp('注册端口') }}</span><strong>{{ service.registrationPort || '—' }}</strong></div><div><span>{{ $tp('取流端口') }}</span><strong>{{ service.streamPort || '—' }}</strong></div></div></li>
      <li><h3>{{ $tp('保存并等待上线') }}</h3><p>{{ $tp('设备注册后会自动进入列表。选择通道和主 / 子码流即可预览。') }}</p></li>
    </ol>
    <template #footer><el-button type="primary" @click="guide = false">{{ $tp('我知道了') }}</el-button></template>
  </el-drawer>

  <el-dialog v-model="preview.visible" :title="$tp('{value0} · 通道预览', { value0: preview.device?.name || preview.device?.deviceId || $tp('设备') })" width="min(1080px, 94vw)" append-to-body destroy-on-close @close="closePreview">
    <div class="preview-layout">
      <aside class="channel-panel" v-loading="preview.loading">
        <div class="channel-title">{{ $tp('设备通道') }} <span>{{ preview.channels.length }}</span></div>
        <el-alert v-if="preview.channelError" :title="preview.channelError" type="warning" :closable="false" />
        <button v-for="channel in preview.channels" :key="channel.id" class="channel-item" :class="{ active: preview.channel === channel.id }" @click="selectChannel(channel.id)"><el-icon><VideoCamera /></el-icon>{{ channel.name }}</button>
      </aside>
      <main class="preview-main">
        <div class="preview-controls"><el-radio-group v-model="preview.streamType" @change="stopCurrent"><el-radio-button :value="0">{{ $tp('主码流') }}</el-radio-button><el-radio-button :value="1">{{ $tp('子码流') }}</el-radio-button></el-radio-group><el-button type="primary" :icon="VideoPlay" :loading="preview.busy" :disabled="!preview.channel || preview.device?.status !== 'ON' || !service.streamReady" @click="play">{{ preview.url ? $tp('重新播放') : $tp('开始预览') }}</el-button></div>
        <div class="preview-video"><EhomePlayer v-if="preview.url" :key="preview.sessionId" :url="preview.url" /><div v-else class="preview-placeholder"><el-icon><VideoCamera /></el-icon><p>{{ preview.message || $tp('选择通道，开始预览') }}</p></div></div>
        <p class="preview-caption">{{ preview.channel ? $tp('通道 {value0}', { value0: preview.channel }) : $tp('尚未选择通道') }} · {{ preview.streamType === 0 ? $tp('主码流') : $tp('子码流') }}<span>{{ preview.device?.devProtocolVersion ? `EHome ${preview.device.devProtocolVersion}` : '' }}</span></p>
      </main>
    </div>
  </el-dialog>

  <el-dialog v-model="edit.visible" :title="$tp('编辑设备')" width="min(460px, 94vw)" append-to-body>
    <el-form label-position="top" @submit.prevent="saveEdit"><el-form-item :label="$tp('设备 ID')"><el-input :model-value="edit.deviceId" disabled /></el-form-item><el-form-item :label="$tp('设备名称')" required><el-input v-model="edit.name" maxlength="64" show-word-limit /></el-form-item><el-form-item :label="$tp('备注')"><el-input v-model="edit.remark" type="textarea" :rows="3" maxlength="500" show-word-limit /></el-form-item></el-form>
    <template #footer><el-button @click="edit.visible = false">{{ $tp('取消') }}</el-button><el-button type="primary" :loading="edit.saving" @click="saveEdit">{{ $tp('保存') }}</el-button></template>
  </el-dialog>
</template>

<script setup name="EhomeDevice">
import { translatePhrase as uiText } from '@/i18n'

import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { ArrowRight, InfoFilled, Plus, Refresh, Search, VideoCamera, VideoPlay } from '@element-plus/icons-vue'
import DeviceClassificationLayout from '@/components/DeviceClassificationLayout/index.vue'
import EhomePlayer from './EhomePlayer.vue'
import ehomeIcon from '@/assets/img/svg/ehome.svg'
import { getChannels, getStatus, keepPreview, listDevices, startPreview, stopPreview, updateDevice } from '@/api/ehome/device'

const rows = ref([]), total = ref(0), loading = ref(false), loadError = ref(''), selectedKeys = ref([]), classificationKey = ref(0)
const guide = ref(false), serviceLoaded = ref(false)
const service = reactive({ registrationReady: false, streamReady: false, host: '', serverAddresses: [], message: '' })
const shownAddress = computed(() => service.host || service.serverAddresses?.join(' / ') || uiText('暂无可用地址'))
const query = reactive({ pageNum: 1, pageSize: 10, keyword: '', status: '', devProtocolVersion: '' })
const filtered = computed(() => !!(query.keyword || query.status || query.devProtocolVersion || query.categoryId))
const preview = reactive({ visible: false, device: null, channels: [], channel: null, streamType: 0, loading: false, busy: false, message: '', channelError: '', sessionId: '', url: '' })
const edit = reactive({ visible: false, saving: false, id: null, deviceId: '', name: '', remark: '' })
let listSequence = 0, channelSequence = 0, playSequence = 0, refreshTimer, heartbeatTimer, destroyed = false

async function loadDevices(silent = false) {
  const sequence = ++listSequence
  if (silent !== true) loading.value = true
  try { const result = await listDevices({ ...query }); if (sequence !== listSequence) return; rows.value = result.rows || []; total.value = result.total || 0; loadError.value = '' }
  catch { if (sequence === listSequence) { rows.value = []; total.value = 0; loadError.value = '设备列表加载失败，请检查 WVP 服务' } }
  finally { if (sequence === listSequence) loading.value = false }
}
async function loadStatus() {
  try { const result = await getStatus(); Object.assign(service, result.data); serviceLoaded.value = true }
  catch { Object.assign(service, { registrationReady: false, streamReady: false, message: '无法获取接入服务状态' }); serviceLoaded.value = true }
}
function refresh(silent = false) { return Promise.all([loadDevices(silent === true), loadStatus()]) }
function search() { query.pageNum = 1; selectedKeys.value = []; loadDevices() }
function resetFilters() { Object.assign(query, { keyword: '', status: '', devProtocolVersion: '', categoryType: undefined, categoryId: undefined, unclassified: undefined }); classificationKey.value++; search() }
function filterClassification(filter) { Object.assign(query, filter); search() }
function openEdit(row) { Object.assign(edit, { ...row, visible: true, saving: false, name: row.name || '', remark: row.remark || '' }) }
async function saveEdit() { if (!edit.name.trim()) return ElMessage.warning(uiText('请输入设备名称')); edit.saving = true; try { await updateDevice(edit.id, { name: edit.name.trim(), remark: edit.remark }); edit.visible = false; ElMessage.success(uiText('已保存')); loadDevices() } finally { edit.saving = false } }
async function openPreview(row) { await stopCurrent(); Object.assign(preview, { visible: true, device: row, channels: [], channel: null, streamType: 0, message: '', channelError: '' }); await loadChannels() }
async function loadChannels() {
  const sequence = ++channelSequence; preview.loading = true; preview.channelError = ''
  try { if (preview.device.status !== 'ON') { preview.channelError = '设备离线，上线后可查询通道'; preview.message = '设备当前离线'; return }; const result = await getChannels(preview.device.id); if (sequence !== channelSequence || !preview.visible) return; preview.channels = result.data || []; preview.channel = preview.channels[0]?.id || null; if (!preview.channels.length) preview.channelError = '设备未返回可用通道' }
  catch (error) { if (sequence === channelSequence) preview.channelError = error.message || '通道查询失败' }
  finally { if (sequence === channelSequence) preview.loading = false }
}
async function stopCurrent() { ++playSequence; clearInterval(heartbeatTimer); const id = preview.sessionId; preview.sessionId = ''; preview.url = ''; preview.busy = false; if (id) { try { await stopPreview(id) } catch { /* server lease expires if unavailable */ } } }
async function selectChannel(id) { await stopCurrent(); preview.channel = id; preview.message = '' }
async function play() {
  await stopCurrent(); const sequence = ++playSequence; preview.busy = true; preview.message = '正在请求设备视频流…'
  try { const result = await startPreview(preview.device.id, { channel: preview.channel, streamType: preview.streamType }); if (sequence !== playSequence || !preview.visible || destroyed) { await stopPreview(result.data.sessionId); return }; preview.sessionId = result.data.sessionId; preview.url = result.data.url; heartbeatTimer = setInterval(async () => { const id = preview.sessionId; if (!id) return; try { await keepPreview(id) } catch { if (preview.sessionId === id) { await stopCurrent(); preview.message = '视频会话已断开，请重新播放' } } }, 20000) }
  catch (error) { if (sequence === playSequence) preview.message = error.message || '取流失败，请重试' }
  finally { if (sequence === playSequence) preview.busy = false }
}
function closePreview() { ++channelSequence; stopCurrent() }
onMounted(() => { refresh(); refreshTimer = setInterval(() => { if (!document.hidden && !preview.visible && !loading.value) refresh(true) }, 15000) })
onBeforeUnmount(() => { destroyed = true; ++listSequence; ++channelSequence; clearInterval(refreshTimer); stopCurrent() })
</script>

<style scoped lang="scss">
.ehome-page {
  height: 100%;
  min-height: 0;
  box-sizing: border-box;
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 14px 16px 56px;
  color: #1F2329;
  background: #fff;
}

.page-heading,
.heading-copy,
.heading-actions,
.connection-strip,
.strip-status,
.filters,
.preview-controls,
.ehome-footer {
  display: flex;
  align-items: center;
}

.page-heading {
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  min-height: 36px;
}

.heading-copy {
  flex: 1 1 auto;
  flex-wrap: wrap;
  gap: 6px 10px;
  min-width: 0;
}

.heading-copy h1 {
  margin: 0;
  color: #1F2329;
  font-size: 17px;
  font-weight: 600;
  line-height: 24px;
  white-space: nowrap;
}

.heading-copy p {
  margin: 0;
  color: #8A8F99;
  font-size: 12.5px;
  line-height: 20px;
}

.protocol-icon {
  display: grid;
  place-items: center;
  width: 28px;
  height: 28px;
  flex-shrink: 0;
  color: var(--el-color-primary, #4086F5);
  background: #ECF3FE;
  border-radius: 8px;
}

.protocol-icon img {
  width: 16px;
  height: 16px;
}

.protocol-badge {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 8px;
  border-radius: 6px;
  background: #F4F6FA;
  color: #606266;
  font-size: 11.5px;
  font-weight: 500;
  white-space: nowrap;
}

.count-pill {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 22px;
  height: 22px;
  padding: 0 7px;
  border-radius: 999px;
  background: #ECF3FE;
  color: var(--el-color-primary, #4086F5);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.heading-actions {
  flex-shrink: 0;
  gap: 8px;
}

.connection-strip {
  justify-content: space-between;
  gap: 12px;
  padding: 7px 12px;
  background: #F6F9FD;
  border: 1px solid #E8EEF6;
  border-radius: 8px;
  font-size: 12px;
}

.strip-status {
  flex: 1 1 auto;
  min-width: 0;
  gap: 8px;
}

.strip-status strong {
  flex-shrink: 0;
  font-weight: 500;
  color: #1F2329;
}

.service-address {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: #67768B;
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
}

.status-dot {
  flex-shrink: 0;
  width: 7px;
  height: 7px;
  border-radius: 50%;
  background: #E6A23C;
}

.status-dot.online {
  background: #22A06B;
  box-shadow: 0 0 0 3px rgba(34, 160, 107, 0.16);
}

.filters {
  gap: 8px;
  flex-wrap: wrap;
}

.filters > .el-input {
  flex: 0 1 260px;
  min-width: 190px;
}

.filters > .el-select {
  width: 116px;
}

.filters > .el-button {
  margin: 0;
}

.ehome-table-wrap {
  position: relative;
  flex: 1 1 auto;
  min-height: 220px;
}

.device-table {
  --el-table-header-bg-color: #F7F8FB;
  --el-table-border-color: #EEF2F7;
  font-size: 13px;
}

.device-table :deep(.el-table__empty-block) {
  display: none;
}

.device-table :deep(.cell) {
  padding: 0 8px;
}

.device-table :deep(.el-table__body .el-table__cell) {
  padding: 8px 0 !important;
}

.device-table :deep(.el-table__body .cell) {
  min-height: 28px;
}

.device-cell {
  display: flex;
  flex-direction: column;
  min-width: 0;
  line-height: 19px;
}

.device-name {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-weight: 500;
  color: #1F2329;
}

.device-id {
  margin-top: 2px;
  color: #8A93A6;
  font-size: 11.5px;
  font-family: ui-monospace, SFMono-Regular, Consolas, monospace;
}

.mono-cell {
  white-space: nowrap;
  color: #303133;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.device-status {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  height: 22px;
  padding: 0 8px;
  border-radius: 999px;
  background: #F2F4F8;
  color: #7A8399;
  font-size: 12px;
  font-weight: 500;
  white-space: nowrap;
}

.device-status i {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: currentColor;
}

.device-status.online {
  background: #EAF7F0;
  color: #1F7A4D;
}

.version-label {
  display: inline-flex;
  align-items: center;
  height: 22px;
  padding: 0 7px;
  border-radius: 5px;
  background: #F1F5FC;
  color: #5576A3;
  font-size: 11.5px;
  font-weight: 500;
  white-space: nowrap;
}

.device-actions {
  display: flex;
  align-items: center;
  gap: 2px;
}

.device-actions :deep(.el-button.is-link) {
  height: 26px;
  margin: 0 !important;
  padding: 0 5px !important;
  border: 0 !important;
  border-radius: 6px;
  background: transparent !important;
  box-shadow: none !important;
  font-size: 12.5px;
  font-weight: 500;
  transform: none !important;
}

.device-actions :deep(.el-button.is-link:not(.is-disabled):hover),
.device-actions :deep(.el-button.is-link:not(.is-disabled):focus-visible) {
  background: #EEF3FF !important;
  color: var(--el-color-primary, #4086F5) !important;
}

.empty-state {
  text-align: center;
  padding: 48px 15px;
}

.empty-state > .el-icon {
  font-size: 42px;
  color: #8BB5EA;
}

.empty-state h3 {
  font-size: 15px;
  font-weight: 500;
  color: #536781;
}

.empty-state p {
  font-size: 12px;
  color: #97A4B5;
}

.ehome-footer {
  flex-shrink: 0;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px 16px;
  padding-top: 2px;
}

.ehome-footer :deep(.pagination-container) {
  margin-top: 0;
  margin-inline-start: auto;
  background: transparent;
}

.footnote {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 12px;
  color: #8A93A6;
}

.guide-intro{padding:24px;margin-bottom:25px;border-radius:12px;background:#f2f7ff}.guide-intro b{color:#418ff5}.guide-intro h2{margin:12px 0;font-size:22px}.guide-intro p,.guide-steps p{color:#8593a5;line-height:1.8}.guide-steps li{margin-bottom:22px}.guide-values{padding:5px 13px;border:1px solid #e7edf6;border-radius:8px}.guide-values>div{display:flex;gap:10px;padding:9px 0}.guide-values span{width:78px;color:#8a98a9}.guide-values strong{overflow-wrap:anywhere}
.preview-layout{display:flex;min-height:430px;gap:18px}.channel-panel{width:190px;flex-shrink:0;padding:14px;background:#f6f8fc;border-radius:9px;overflow-y:auto}.channel-title{margin-bottom:18px;color:#6f8198}.channel-title span{float:right}.channel-item{display:flex;align-items:center;gap:9px;width:100%;padding:12px;border:0;border-radius:6px;background:transparent;color:#6f8198;cursor:pointer}.channel-item.active{color:#398ef4;background:#e7f0ff}.preview-main{flex:1;min-width:0}.preview-controls{justify-content:space-between;margin-bottom:14px}.preview-video{aspect-ratio:16/9;min-height:340px;overflow:hidden;border-radius:9px;background:#101c2d}.preview-placeholder{display:flex;min-height:340px;flex-direction:column;align-items:center;justify-content:center;color:#9dacc0}.preview-placeholder>.el-icon{font-size:39px}.preview-caption{font-size:12px;color:#8896a8}.preview-caption span{float:right}
@media(max-width:800px){.protocol-icon{display:none}.preview-layout{flex-direction:column}.channel-panel{width:auto;max-height:150px}}
</style>
