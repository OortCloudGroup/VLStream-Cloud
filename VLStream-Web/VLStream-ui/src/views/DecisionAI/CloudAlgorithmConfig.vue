<template>
  <main class="cloud-config">
    <el-radio-group v-model="mode" class="config-mode" :aria-label="$tp('运行方式')">
      <el-radio-button value="visual">{{ $tp('视觉检测（GPU）') }}</el-radio-button>
      <el-radio-button value="audio">{{ $tp('音频监听（CPU）') }}</el-radio-button>
    </el-radio-group>
    <AudioMonitorPanel v-if="mode === 'audio'" :protocols="protocols" />
    <div v-show="mode === 'visual'">
    <header><div><h1>{{ $tp('算法配置') }}</h1><p>{{ $tp('批量选择摄像机与算法，由云端 GPU 持续检测。') }}</p></div><el-button type="primary" :disabled="!selection.length || selection.length > 20" @click="openPicker(selection)">{{ $tp('批量配置') }} · {{ selection.length }}/20</el-button></header>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-tabs v-model="tab"><el-tab-pane :label="$tp('摄像机')" name="devices" /><el-tab-pane :label="$tp('已配置算法')" name="bindings" /><el-tab-pane :label="$tp('检测事件')" name="events" /><el-tab-pane :label="$tp('通行日报')" name="passages" /></el-tabs>
    <template v-if="tab === 'devices'">
      <div class="config-toolbar">
        <el-select v-model="protocol" :aria-label="$tp('设备协议')" class="protocol-select" @change="search">
          <el-option v-for="(label,key) in protocols" :key="key" :value="key" :label="$tp(label)" />
        </el-select>
        <el-input v-model="keyword" :placeholder="$tp('设备名称')" clearable class="keyword-input" @keyup.enter="search" @clear="search" />
        <el-button type="primary" @click="search">{{ $tp('搜索') }}</el-button>
        <el-button @click="reset">{{ $tp('重置') }}</el-button>
      </div>
      <el-table :data="devices" v-loading="loading" stripe row-key="id" @selection-change="selection = $event">
        <el-table-column type="selection" width="48" :selectable="selectable" />
        <el-table-column type="index" :index="deviceRowIndex" :label="$tp('序号')" width="65" />
        <el-table-column :label="$tp('设备名称')" min-width="170"><template #default="{row}">{{ row.deviceName || row.name || row.deviceId }}</template></el-table-column>
        <el-table-column :label="$tp('设备ID')" min-width="220"><template #default="{row}">{{ row.deviceId || row.deviceCode || row.id }}</template></el-table-column>
        <el-table-column :label="$tp('状态')" width="120"><template #default="{row}"><el-tag :type="selectable(row) ? 'success' : 'info'">{{ $tp(row.state === 'ONLINE' ? '在线' : row.state === 'OFFLINE' ? '离线' : '待核验取流') }}</el-tag></template></el-table-column>
        <el-table-column :label="$tp('操作')" width="100"><template #default="{row}"><el-button link type="primary" :disabled="!selectable(row)" @click="openPicker([row])">{{ $tp('配置') }}</el-button></template></el-table-column>
      </el-table>
      <footer class="config-footer">
        <span>{{ $tp('翻页或筛选会清空选择') }}</span>
        <el-pagination v-model:current-page="page" background :total="total" :page-size="10" layout="total, prev, pager, next" @current-change="handleDevicePageChange" />
      </footer>
    </template>
    <template v-else-if="tab === 'bindings'">
      <div class="config-toolbar config-toolbar--split">
        <span class="toolbar-note">{{ $tp('同一 GPU 的配置合并运行，变更时短暂重连。') }}</span>
        <div class="config-toolbar-actions">
          <el-button @click="loadBindings">{{ $tp('刷新') }}</el-button>
          <el-button @click="router.push('/event-management')">{{ $tp('前往主动安全') }}</el-button>
        </div>
      </div>
      <el-table :data="bindings" stripe>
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
        <el-table-column prop="nodeName" label="GPU" min-width="140" />
        <el-table-column :label="$tp('运行状态')" min-width="180">
          <template #default="{ row }"><el-tag>{{ $tp(states[row.state] || '等待应用') }}</el-tag><small>{{ translateUiMessage(row.message) }}</small></template>
        </el-table-column>
        <el-table-column :label="$tp('操作')" width="165">
          <template #default="{row}">
            <el-button link type="primary" @click="calibrating = row">{{ $tp('通行规则') }}</el-button>
            <el-button link type="primary" @click="toggle(row)">{{ $tp(row.enabled ? '停用' : '启用') }}</el-button>
          </template>
        </el-table-column>
      </el-table>
      <footer class="config-footer config-footer--end">
        <el-pagination v-model:current-page="bindingPage" background :total="bindingTotal" :page-size="20" layout="total, prev, pager, next" @current-change="handleBindingPageChange" />
      </footer>
    </template>
    <PassageReport v-else-if="tab === 'passages'" />
    <template v-else>
      <div class="config-toolbar config-toolbar--split">
        <el-input v-model="eventSearch" class="keyword-input" clearable :placeholder="$tp('事件、摄像机、区域或车辆类别')" @keyup.enter="searchEvents" @clear="searchEvents" />
        <div class="config-toolbar-actions">
          <el-button type="primary" @click="searchEvents">{{ $tp('搜索') }}</el-button>
          <el-button @click="loadEvents">{{ $tp('刷新事件') }}</el-button>
        </div>
      </div>
      <el-table :data="eventRows" stripe>
        <el-table-column :label="$tp('告警画面')" width="150"><template #default="{row}"><el-image v-if="row.media?.annotated" :src="row.media.annotated" fit="contain" style="width:120px;height:70px" :preview-src-list="[row.media.annotated]" preview-teleported /></template></el-table-column>
        <el-table-column :label="$tp('事件 / 摄像机')" min-width="200">
          <template #default="{ row }">
            {{ detectionClassLabel(row.event_type, currentLocale) }}
            <small>{{ row.detail.cameraName }} · {{ row.detail.modelName }}</small>
            <small v-if="row.alertZones" class="zone-summary" data-i18n-ignore :title="row.alertZones">
              {{ $tp('告警区域') }} · {{ row.alertZones }}
            </small>
          </template>
        </el-table-column>
        <el-table-column :label="$tp('时间')" min-width="170"><template #default="{row}">{{ formatTime(row.detected_at, currentLocale) }}</template></el-table-column>
        <el-table-column :label="$tp('处置状态')" width="120"><template #default="{row}">{{ $tp(({pending:'待处理',processing:'正在处理',completed:'已完成',closed:'已关闭'})[row.event_status] || row.event_status) }}</template></el-table-column>
        <el-table-column :label="$tp('操作')" width="180"><template #default="{row}"><el-button link type="primary" @click="evidenceId=row.eventId">{{ $tp('查看证据') }}</el-button><el-button link type="primary" @click="handleEvent(row)">{{ $tp('前往处置') }}</el-button></template></el-table-column>
        <template #empty><el-empty :description="$tp('暂无检测事件，启用算法后将在此显示真实告警')" /></template>
      </el-table>
      <footer class="config-footer config-footer--end">
        <el-pagination v-model:current-page="eventPage" background :total="eventTotal" :page-size="20" layout="total, prev, pager, next" @current-change="handleEventPageChange" />
      </footer>
    </template>
    <LineCrossingDialog v-if="calibrating" :key="calibrating.id" :binding="calibrating" @close="calibrating = null" @saved="loadBindings" />
    <el-dialog :model-value="!!evidenceId" :title="$tp('云端检测证据')" width="min(900px,96vw)" destroy-on-close @close="evidenceId=null"><CloudDeviceEvidence v-if="evidenceId" :event-id="evidenceId" /></el-dialog>
    <el-drawer v-model="opened" :title="$tp('配置云端算法')" size="min(1100px, 96vw)" :close-on-click-modal="false" :close-on-press-escape="!saving" :show-close="!saving">
      <el-alert v-if="formError" :title="formError" type="error" :closable="false" />
      <div class="config-toolbar">
        <el-select v-model="nodeId" :placeholder="$tp('选择免费 GPU')" :disabled="saving" class="node-select" @change="loadModels">
          <el-option v-for="node in nodes" :key="node.id" :label="node.name" :value="node.id" :disabled="!node.enabled" />
        </el-select>
        <el-button :loading="checking" :disabled="!nodeId || saving" @click="checkNode">{{ $tp('检查运行环境') }}</el-button>
        <span class="config-toolbar-meta">{{ $tp('{count} 台摄像机', { count: targets.length }) }}</span>
      </div>
      <div class="picker" v-loading="preparing">
        <section><h3>{{ $tp('视频源') }}</h3><div v-for="target in targets" :key="target.id" class="source"><span>{{ target.deviceName || target.name || target.deviceId }}</span><el-select v-model="target.stream" :disabled="saving" :placeholder="$tp(target.streams.length ? '选择视频源' : '无可用视频源')"><el-option v-for="stream in target.streams" :key="stream.streamId || 'main'" :label="stream.name || $tp('主码流')" :value="stream.streamId || 'main'" :disabled="!stream.supported" /></el-select></div>
          <h3>{{ $tp('选择 PT 模型') }}</h3><el-input v-model="modelSearch" :placeholder="$tp('搜索模型或算法名称')" clearable /><el-empty v-if="!filteredModels.length" :description="$tp('暂无可用 PT 模型')" />
          <div v-for="model in filteredModels" :key="model.modelId" class="model">
            <el-checkbox :model-value="chosen.some(item => item.modelId === model.modelId)" :disabled="saving || !model.available" @change="choose(model)">{{ model.name }} · v{{ model.version }} · PT</el-checkbox>
            <small v-if="model.systemPreset && !model.available">{{ $tp('{reason}。请点击上方“检查运行环境”。', { reason: translateUiMessage(model.reason || '缺少此 GPU 的模型核验结果') }) }}</small>
          </div>
        </section>
        <aside><h3>{{ $tp('已选算法与告警规则') }}</h3><p v-if="!chosen.length">{{ $tp('每台摄像机运行全部所选算法') }}</p><section v-for="rule in chosen" :key="rule.modelId" class="rule"><strong>{{ rule.name }}</strong><el-button link :disabled="saving" @click="choose(rule)">{{ $tp('移除') }}</el-button><el-form label-position="top" :disabled="saving"><el-form-item :label="$tp('告警类别')"><el-select v-model="rule.classes" multiple clearable :placeholder="$tp('全部类别')"><el-option v-for="(label,key) in rule.labels" :key="key" :label="detectionClassLabel(label, currentLocale)" :value="Number(key)" /></el-select></el-form-item><el-form-item :label="$tp('置信度')"><el-input-number v-model="rule.confidence" :min="0.01" :max="1" :step="0.05" /></el-form-item><el-form-item :label="$tp('上报间隔（秒）')"><el-input-number v-model="rule.reportInterval" :min="1" :max="86400" /></el-form-item></el-form></section>
          <el-form label-position="top" :disabled="saving"><el-form-item :label="$tp('采样频率（帧/秒）')"><el-input-number v-model="sampleFps" :min="0.2" :max="30" :step="0.2" /></el-form-item><el-form-item :label="$tp('告警前 / 后录像（秒）')"><el-input-number v-model="preSeconds" :min="0" :max="60" /><el-input-number v-model="postSeconds" :min="1" :max="120" /></el-form-item></el-form>
          <el-button text type="primary" :disabled="saving" @click="preSeconds = postSeconds = 15">{{ $tp('校园取证 · 前后各 15 秒') }}</el-button>
        </aside>
      </div>
      <template #footer><div class="drawer-footer"><span>{{ $tp('{models} 个模型 × {cameras} 台摄像机 · 启用后持续检测', { models: chosen.length, cameras: targets.length }) }}</span><el-button :disabled="saving" @click="opened=false">{{ $tp('取消') }}</el-button><el-button :loading="saving" :disabled="!canSaveBindings" @click="save(false)">{{ $tp('保存为停用') }}</el-button><el-button type="primary" :loading="saving" :disabled="!canSaveBindings" @click="save(true)">{{ $tp('保存并启用') }}</el-button></div></template>
    </el-drawer>
    </div>
  </main>
</template>
<script setup>
import { currentLocale, translatePhrase, translateUiMessage } from '@/i18n'
import { detectionClassLabel } from '@/i18n/detectionClasses'
import { computed, onMounted, onUnmounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage, ElMessageBox } from 'element-plus'
import { cloudAi, cloudError } from '@/api/cloudAi'
import { cloudDevice } from '@/api/cloudDevice'
import AudioMonitorPanel from './cloudAi/AudioMonitorPanel.vue'
import CloudDeviceEvidence from './cloudAi/CloudDeviceEvidence.vue'
import LineCrossingDialog from './cloudAi/LineCrossingDialog.vue'
import PassageReport from './cloudAi/PassageReport.vue'
import { formatTime } from './cloudAi/presentation'
const mode = ref('visual')
const router=useRouter(), protocols={VLSTREAM:'VLStream',ONVIF:'ONVIF',RTSP:'RTSP',CUSTOM:'自定义',GB28181:'GB28181',ISUP:'ISUP',EHOME:'EHome',DAHUA:'大华'}
const eventRows=ref([]),eventPage=ref(1),eventTotal=ref(0),evidenceId=ref(null)
const calibrating = ref(null)
const states={DISABLED:'已停用',QUEUED:'排队中',PREPARING:'准备中',RUNNING:'检测中',DEGRADED:'部分异常',UNKNOWN:'状态待确认',STOPPING:'停止中',CANCELLED:'已停止',FAILED:'异常，等待重试'}
const tab=ref('devices'),protocol=ref('VLSTREAM'),keyword=ref(''),devices=ref([]),selection=ref([]),page=ref(1),total=ref(0),loading=ref(false),error=ref(''),bindings=ref([]),bindingPage=ref(1),bindingTotal=ref(0)
const opened=ref(false),targets=ref([]),nodes=ref([]),nodeId=ref(null),models=ref([]),chosen=ref([]),modelSearch=ref(''),formError=ref(''),saving=ref(false),preparing=ref(false),checking=ref(false),sampleFps=ref(2),preSeconds=ref(5),postSeconds=ref(10)
const filteredModels=computed(()=>models.value.filter(m=>(m.available || m.systemPreset) && String(m.name).toLowerCase().includes(modelSearch.value.toLowerCase())))
const canSaveBindings = computed(() => !preparing.value && !!nodeId.value && chosen.value.length > 0 && targets.value.every(target => target.stream))
let generation=0,modelGeneration=0,bindingGeneration=0,timer,pendingSubmission=null,pendingSignature=null
const selectable=row=>protocol.value!=='VLSTREAM' || row.state==='ONLINE'
const deviceRowIndex = index => (page.value - 1) * 10 + index + 1
async function loadDevices({ clearRows = false } = {}) {
  const seq = ++generation
  selection.value = []
  if (clearRows) devices.value = []
  loading.value = true
  error.value = ''
  try {
    const result = await cloudAi.devices(protocol.value, { pageNum: page.value, pageSize: 10, name: keyword.value })
    if (seq === generation) {
      devices.value = result.rows || result.records || result.list || []
      total.value = Number(result.total || 0)
    }
  } catch (e) {
    if (seq === generation) {
      devices.value = []
      total.value = 0
      error.value = cloudError(e)
    }
  } finally {
    if (seq === generation) loading.value = false
  }
}
function handleDevicePageChange(nextPage) {
  if (typeof nextPage === 'number' && nextPage > 0) page.value = nextPage
  loadDevices()
}
function search() {
  page.value = 1
  loadDevices({ clearRows: true })
}
function reset() {
  keyword.value = ''
  search()
}
async function loadBindings() {
  const seq = ++bindingGeneration
  try {
    error.value = ''
    const result = await cloudDevice.list({ page: bindingPage.value, size: 20 })
    if (seq === bindingGeneration) {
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
async function loadEvents() {
  const seq = ++eventGeneration
  try {
    const data = await cloudDevice.events({ page: eventPage.value, size: 20, search: appliedSearch || undefined })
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
watch(tab,value=>{if(value==='events')loadEvents();else if(value==='bindings')loadBindings()})
async function openPicker(rows){opened.value=true;preparing.value=true;formError.value='';chosen.value=[];models.value=[];nodeId.value=null;targets.value=rows.map(row=>({...row,protocol:protocol.value,streams:[],stream:null}));try{nodes.value=await cloudDevice.nodes();await Promise.all(targets.value.map(async target=>{target.streams=await cloudAi.streams(target.protocol,target.id);const first=target.streams.find(s=>s.supported);target.stream=first?(first.streamId||'main'):null}))}catch(e){formError.value=cloudError(e)}finally{preparing.value=false}}
async function loadModels(){const seq=++modelGeneration;chosen.value=[];models.value=[];try{const data=await cloudDevice.models(nodeId.value);if(seq===modelGeneration)models.value=data}catch(e){if(seq===modelGeneration)formError.value=cloudError(e)}}
async function checkNode(){checking.value=true;formError.value='';try{await cloudAi.checkNode(nodes.value.find(n=>n.id===nodeId.value));nodes.value=await cloudDevice.nodes();if(nodes.value.find(n=>n.id===nodeId.value)?.state!=='READY')throw new Error(translatePhrase('GPU运行环境检查未通过'));ElMessage.success(translatePhrase('GPU运行环境检查通过'));await loadModels()}catch(e){formError.value=cloudError(e)}finally{checking.value=false}}
function choose(model){const index=chosen.value.findIndex(m=>m.modelId===model.modelId);if(index>=0)chosen.value.splice(index,1);else chosen.value.push({...model,classes:[],confidence:0.5,reportInterval:30})}
async function save(enabled){
  saving.value=true;formError.value=''
  try{
    const desired={enabled,nodeId:nodeId.value,targets:targets.value.map(t=>({protocol:t.protocol,id:t.id,stream:t.stream})),models:chosen.value.map(({modelId,classes,confidence,reportInterval})=>({modelId,classes,confidence,reportInterval})),sampleFps:sampleFps.value,preSeconds:preSeconds.value,postSeconds:postSeconds.value}
    const signature=JSON.stringify(desired)
    if(!pendingSubmission || pendingSignature!==signature){
      const cameras=await Promise.all(desired.targets.map(t=>cloudDevice.bind({protocol:t.protocol,deviceRowId:String(t.id),streamId:t.stream==='main'?null:t.stream})))
      pendingSubmission={operationId:crypto.randomUUID(),updates:{},config:{nodeId:desired.nodeId,enabled:desired.enabled,cameras:cameras.map(c=>c.grantId),models:desired.models,sampleFps:desired.sampleFps,preSeconds:desired.preSeconds,postSeconds:desired.postSeconds}}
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
function pollVisual() {
  if (tab.value === 'bindings') loadBindings()
  else if (tab.value === 'events' && !evidenceId.value) loadEvents()
}
watch(mode, value => {
  clearInterval(timer)
  if (value === 'visual') {
    pollVisual()
    timer = setInterval(pollVisual, 10000)
  }
})
onMounted(() => { loadDevices(); loadBindings(); timer = setInterval(pollVisual, 10000) })
onUnmounted(()=>{generation++;modelGeneration++;bindingGeneration++;eventGeneration++;clearInterval(timer)})
</script>
<style scoped>
.config-mode { margin-bottom: 16px; }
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
.protocol-select{width:180px}
.keyword-input{width:240px;max-width:100%}
.node-select{width:260px;max-width:100%}
.config-footer{display:flex;align-items:center;justify-content:space-between;flex-wrap:wrap;gap:12px;margin-top:20px}
.config-footer--end{justify-content:flex-end}
.cloud-config :deep(.el-table .el-button.is-link){height:28px;margin:0 !important;padding:0 7px !important;border:0 !important;border-radius:6px;background:transparent !important;box-shadow:none !important;transform:none !important}
.cloud-config :deep(.el-table .el-button.is-link:not(.is-disabled):hover),
.cloud-config :deep(.el-table .el-button.is-link:not(.is-disabled):focus-visible){border:0 !important;background-color:var(--el-color-primary-hb) !important;color:var(--el-color-primary) !important}
.cloud-config :deep(.el-table .el-button.is-link.is-disabled){background:transparent !important;color:var(--el-text-color-placeholder) !important}
.picker{display:grid;grid-template-columns:1fr 340px;gap:28px}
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
