<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<template>
  <el-dialog v-model="dialogVisible" class="diaOutSet locale-dialog locale-dialog--wide" :title="$tp('事件详情')" top="5vh" :before-close="handleClose" destroy-on-close>
    <div v-if="eventDetailData">
      <div class="basicTitle codeActBox flexRowAC"> {{ $tp('基本属性') }} <div class="line" />
        <div class="lineT flexRowAC" @click="codeAct=!codeAct">
          {{ codeAct === true ? $tp('收起') : $tp('展开') }}
          <oort-svg-icon v-if="codeAct" class="elmenuIconImg" name="shrink" width="14" height="14" color="#999" />
          <oort-svg-icon v-else class="elmenuIconImg" name="open" width="14" height="14" />
        </div>
      </div>
      <template v-if="codeAct">
        <div class="detailsBox">
          <div class="details_row_box">
            <img src="@/assets/img/maintenance/typeIcon.png" :alt="$tp('养护详情')" />
            <div>{{ $tp('事件类型') }}</div>
          </div>
          <div class="d_r_content">
            {{ eventDetailData.name }}
            <el-tag :type="eventDetailData.status === 1 ? 'primary' : 'success'">
              {{ eventDetailData.status === 1 ? $tp('已完成') : $tp('正在处理') }}
            </el-tag>
          </div>
        </div>
        <div class="detailsBox">
          <div class="details_row_box">
            <img src="@/assets/img/maintenance/img.png" :alt="$tp('养护详情')" />
            <div>{{ $tp('抓拍照片') }}</div>
          </div>
          <div class="d_r_content">
            <div v-if="eventDetailData.pics?.length > 0">
              <el-image
                :src="eventDetailData.pics[0]"
                :preview-src-list="eventDetailData.pics"
                :initial-index="0"
                class="d_r_img"
                fit="cover"
                :preview-teleported="true"
              />
              <span class="eventImgText">+{{ eventDetailData.pics.length }}</span>
            </div>
            <span v-else>{{ $tp('暂无图片') }}</span>
          </div>
        </div>
        <div v-if="eventDetailData.audioUrl || eventDetailData.audio?.length" class="detailsBox">
          <div class="details_row_box">{{ $tp('录音证据') }}</div>
          <div class="d_r_content audio-row">
            <audio controls preload="metadata" :src="eventDetailData.audioUrl || eventDetailData.audio[0]" style="width:100%;max-width:460px" />
            <a :href="eventDetailData.audioUrl || eventDetailData.audio[0]" download>{{ $tp('下载音频') }}</a>
          </div>
        </div>
        <div class="detailsBox">
          <div class="details_row_box">
            <img src="@/assets/img/maintenance/vidio.png" :alt="$tp('养护详情')" />
            <div>{{ $tp('录制视频') }}</div>
          </div>
          <div class="d_r_content">
            <EventRecordedVideos :event-id="props.data?.id" :active="dialogVisible" />
          </div>
        </div>
        <!-- <div class="detailsBox">
        <div class="details_row_box">
          <img src="@/assets/img/maintenance/popup.png" alt="养护详情" />
          <div>事件描述</div>
        </div>
        <div class="d_r_content">
          {{ eventDetailData.describe }}
        </div>
      </div> -->
        <div class="detailsBox">
          <div class="details_row_box">
            <img src="@/assets/img/maintenance/address.png" :alt="$tp('养护详情')" />
            <div>{{ $tp('事件位置') }}</div>
          </div>
          <div class="d_r_content">
            {{ !eventDetailData.point?.address || eventDetailData.point.address === 'null' ? '—' : eventDetailData.point.address }}
          </div>
        </div>
        <div class="detailsBox">
          <div class="details_row_box">
            <img src="@/assets/img/maintenance/time.png" :alt="$tp('养护详情')" />
            <div>{{ $tp('设备名称') }}</div>
          </div>
          <div class="d_r_content">
            {{ eventDetailData.device_name }}
            <el-tag type="primary">
              {{ eventDetailData.device_tag }}
            </el-tag>
          </div>
        </div>
        <div class="detailsBox">
          <div class="details_row_box">
            <img src="@/assets/img/maintenance/id.png" alt="" />
            <div>{{ $tp('设备ID') }}</div>
          </div>
          <div class="d_r_content">
            {{ eventDetailData.device_id }}
          </div>
        </div>
        <div class="detailsBox">
          <div class="details_row_box">
            <img src="@/assets/img/maintenance/time.png" alt="" />
            <div>{{ $tp('告警时间') }}</div>
          </div>
          <div class="d_r_content">
            {{ eventDetailData.created_at }}
          </div>
        </div>
      </template>
    </div>
    <el-collapse v-if="eventDetailData.cloudAiEventId || eventDetailData.cloudDeviceEventId || eventDetailData.audioMonitorEventId" v-model="cloudEvidenceOpen" class="cloud-evidence-fold">
      <el-collapse-item :title="$tp('云端检测证据与算法结果')" name="evidence">
        <AudioMonitorEvidence v-if="cloudEvidenceOpen.includes('evidence') && eventDetailData.audioMonitorEventId" :event-id="eventDetailData.audioMonitorEventId" />
        <CloudDeviceEvidence v-else-if="cloudEvidenceOpen.includes('evidence') && eventDetailData.cloudDeviceEventId" :event-id="eventDetailData.cloudDeviceEventId" />
        <CloudEventEvidence v-else-if="cloudEvidenceOpen.includes('evidence') && eventDetailData.cloudAiEventId" :event-id="eventDetailData.cloudAiEventId" />
      </el-collapse-item>
    </el-collapse>
    <div v-if="eventDetailData.status !== 1 && eventDetailData.mod_status === 0">
      <div class="details_container">
        <div class="basicTitle codeActBox flexRowAC"> {{ $tp('事件确认') }} <div class="line" />
          <div class="lineT flexRowAC" @click="codeAct_2=!codeAct_2">
            {{ codeAct_2 === true ? $tp('收起') : $tp('展开') }}
            <oort-svg-icon v-if="codeAct_2" class="elmenuIconImg" name="shrink" width="14" height="14" color="#999" />
            <oort-svg-icon v-else class="elmenuIconImg" name="open" width="14" height="14" />
          </div>
        </div>
        <template v-if="codeAct_2">
          <div class="e_addFeedback">
            <el-form
              ref="formRef"
              v-loading="formLoading"
              :model="formData"
              :rules="formRules"
              label-width="auto"
            >
              <el-form-item :label="$tp('告警确认')" prop="mod_status">
                <el-radio-group v-model="formData.mod_status">
                  <el-radio :value="1" size="large"> {{ $tp('真实告警') }} </el-radio>
                  <!--                <el-radio :value="2" size="large">
                                  维保
                                </el-radio>-->
                  <el-radio :value="3" size="large"> {{ $tp('误报') }} </el-radio>
                </el-radio-group>
              </el-form-item>
              <!-- already work order, whether work order -->
              <el-form-item :label="$tp('是否转工单')">
                <el-switch
                  v-model="formData.work_order_status"
                  :disabled="props.data?.work_order_status===1"
                  size="large"
                  :active-text="$tp('是')"
                  :inactive-text="$tp('否')"
                  :active-value="1"
                  :inactive-value="0"
                />
              </el-form-item>
              <!-- work order -->
              <flow-form
                v-if="formData.work_order_status===1"
                ref="flowFormRef"
                class="eventItem"
                :list-obj="props.data"
              />
              <el-form-item v-if="formData.work_order_status!==1" :label="$tp('图片')" prop="fileUrls">
                <div class="avatarBox">
                  <MultiImageUpload v-model="formData.pics" :size-limit="2" :accept="'image/*'" :tip="$tp('上传图片')" :max-count="5" />
                </div>
              </el-form-item>
              <el-form-item v-if="formData.work_order_status!==1" :label="$tp('描述')">
                <div style="width: 100%;">
                  <el-input
                    v-model="formData.describe"
                    type="textarea"
                    :rows="5"
                    :placeholder="$tp('请输入描述')"
                    maxlength="200"
                    show-word-limit
                  />
                  <aiIconRemark
                    v-model="formData.describe"
                    :number="256"
                    mod="描述"
                    :keyword="formData.describe"
                    :keyword-empty-tips="$tp('请先输入任务名称')"
                  />
                </div>
                <CommonExpressions :content="formData.describe" @selectContent="selectContent" />
              </el-form-item>
              <el-form-item v-if="formData.work_order_status!==1" :label="$tp('是否完成')" prop="status">
                <el-switch
                  v-model="formData.status"
                  size="large"
                  :active-value="1"
                  :inactive-value="2"
                  :active-text="$tp('已完成')"
                  :inactive-text="$tp('未完成')"
                />
              </el-form-item>
            </el-form>
          </div>
        </template>
      </div>
    </div>
    <div class="details_container">
      <div class="basicTitle codeActBox flexRowAC"> {{ $tp('反馈列表') }} <div class="line" />
        <div class="lineT flexRowAC" @click="harvest=!harvest">
          {{ harvest === true ? $tp('收起') : $tp('展开') }}
          <oort-svg-icon v-if="harvest" class="elmenuIconImg" name="shrink" width="14" height="14" color="#999" />
          <oort-svg-icon v-else class="elmenuIconImg" name="open" width="14" height="14" />
        </div>
      </div>
      <div v-if="harvest">
        <el-menu
          :default-active="activeIndex"
          mode="horizontal"
          @select="handleSelect"
        >
          <el-menu-item index="1"> {{ $tp('反馈记录') }} </el-menu-item>
          <el-menu-item index="2"> {{ $tp('工单记录') }} </el-menu-item>
        </el-menu>
        <div class="feedbacklist">
          <FeedbackRecord v-if="activeIndex === '1'" :feedback-list-data="feedbackListData" />
          <WorkOrderRecord v-if="activeIndex === '2'" :item="eventDetailData" />
        </div>
      </div>
    </div>
    <div class="d_h_maintainBtns">
      <el-button @click="handleClose" class="common_btn"> {{ $tp('取消') }} </el-button>
      <el-button v-if="eventDetailData.status !== 1 && eventDetailData.mod_status === 0" v-preReClick type="primary" :disabled="formLoading" @click="addFeedbackForm" class="common_btn"> {{ $tp('确定') }} </el-button>
    </div>

  </el-dialog>
</template>
<script setup lang="ts">
import CloudEventEvidence from '@/views/DecisionAI/cloudAi/CloudEventEvidence.vue'
import AudioMonitorEvidence from '@/views/DecisionAI/cloudAi/AudioMonitorEvidence.vue'
import CloudDeviceEvidence from '@/views/DecisionAI/cloudAi/CloudDeviceEvidence.vue'
import { translatePhrase as uiText } from '@/i18n'

import { ref, computed, watch } from 'vue'
import EventRecordedVideos from '../EventRecordedVideos.vue'
import MultiImageUpload from '../multiImageUpload.vue'
import CommonExpressions from '@/components/commonExpressions.vue'
import FeedbackRecord from '../eventDetailsDialog/feedbackRecord.vue'
import WorkOrderRecord from '../eventDetailsDialog/workOrderRecord.vue'
import { eventDetail, addFeedback, feedbackList } from '@/api/smartCity/events'
import { useUserStore } from '@/store/modules/useraPaas'
// const eventImg = new URL('@/assets/img/temporaryImg.jpg', import.meta.url).href
import { ElMessage } from 'element-plus'
import FlowForm from '@/pages/events/views/page/eventManagement/components/flowForm.vue'
const store = useUserStore()
const activeIndex = ref('1')
const flowFormRef = ref()
interface Props {
  data?: any
  visible?: boolean
}

interface EventDetailData {
  cloudAiEventId?: string
  cloudDeviceEventId?: string
  audioMonitorEventId?: string
  audioUrl?: string
  audio?: string[]
  client?: string
  created_at?: string
  describe?: string
  id?: string
  item?: string
  name?: string
  pics?: string[]
  point?: {
    address?: string
    lat?: number
    lat_initial?: number
    lng?: number
    lng_initial?: number
  }
  send_pics?: string[]
  status?: number
  updated_at?: string
  uuid?: string
  uuids?: string[]
}

interface FeedbackItem {
  created_at?: string
  updated_at?: string
  describe?: string
  id?: string
  pics?: string[]
  point?: {
    address?: string
    lat?: number
    lat_initial?: number
    lng?: number
    lng_initial?: number
  }
  status?: number
  task_event_id?: string
  uuid?: string
}
let codeAct_2 = ref(false) //
let codeAct = ref(true) //
const props = defineProps<Props>()
const emit = defineEmits(['update:visible', 'refresh'])
const harvest = ref(false)
const formLoading = ref(false)
const dialogVisible = computed({
  get: () => props.visible,
  set: (value: boolean) => emit('update:visible', value)
})

//
const handleClose = () => {
  dialogVisible.value = false
  emit('refresh')
}
const _submitForm = () => {
  //
}
const selectContent = (content) => {
  formData.value.describe = content
}

const eventDetailData = ref<EventDetailData>({})
const cloudEvidenceOpen = ref<string[]>([])

let detailGeneration = 0
const currentDetailIdentity = () => `${store.token || ''}:${store.tenantId || store.userInfo?.tenantId || store.userInfo?.tenant_id || ''}:${store.userInfo?.user_id || store.userInfo?.userId || store.userInfo?.id || ''}`
const isCurrentDetail = (generation, id, identity) => generation === detailGeneration && props.visible && String(props.data?.id) === String(id) && identity === currentDetailIdentity()
const getEventDetail = async(id = props.data?.id, generation = detailGeneration, identity = currentDetailIdentity()) => {
  try {
    const res: any = await eventDetail({ id })
    if (!isCurrentDetail(generation, id, identity)) return
    if (res.code === 200 && String(res.data?.id) === String(id)) eventDetailData.value = res.data
    else ElMessage.error(uiText('加载事件详情失败'))
  } catch {
    if (isCurrentDetail(generation, id, identity)) ElMessage.error(uiText('加载事件详情失败'))
  }
}

const initFormData = () => ({
  id: eventDetailData.value?.id,
  mod_status: null,
  // whether work order 1: is 0: ( ) work order is event, eventonly can 1 work order already
  work_order_status: 0,
  work_order_data: undefined,
  describe: '',
  workOrderId: '',
  pics: [] as string[],
  status: 1
})
const formData = ref(initFormData())
const formRef = ref()

// form
const formRules = ref({
  describe: [
    { required: true, message: '请输入反馈描述', trigger: 'blur' }
  ],
  mod_status: [
    { required: true, message: '请选择告警确认', trigger: 'blur' }
  ]
})

// event
const addFeedbackForm = async() => {
  // form
  if (!formRef.value) return
  try {
    await formRef.value.validate()
  } catch (error) {
    return // failed,
  }
  const params = {
    accessToken: store.token,
    ...formData.value,
    id: eventDetailData.value?.id
  }
  // whether work order 1: is 0: ( ) work order is event, eventonly can 1 work order already
  if (formData.value.work_order_status === 1) {
    await flowFormRef.value?.addWorkorderFn()
    params.work_order_data = flowFormRef.value?.form.work_order_data
  }
  const res: any = await addFeedback(params)
  if (res.code === 200) {
    ElMessage.success(uiText('反馈成功'))
    const currentId = formData.value.id
    const currentPoint = formData.value.point
    formData.value = initFormData()
    formData.value.id = currentId
    formData.value.point = currentPoint
    getFeedbackList()
    handleClose()
  }
}
const feedbackListData = ref<FeedbackItem[]>([])
//
const getFeedbackList = async(id = props.data?.id, generation = detailGeneration, identity = currentDetailIdentity()) => {
  try {
    const res: any = await feedbackList({ page: 1, pagesize: 9999, task_event_id: id })
    if (isCurrentDetail(generation, id, identity) && res.code === 200) feedbackListData.value = res.data.list
  } catch {
    if (isCurrentDetail(generation, id, identity)) ElMessage.error(uiText('加载反馈记录失败'))
  }
}
const handleSelect = (_key: string) => {
  activeIndex.value = _key
}
watch([() => props.visible, () => props.data?.id, currentDetailIdentity], ([visible, id]) => {
  const generation = ++detailGeneration
  cloudEvidenceOpen.value = []
  eventDetailData.value = {}
  feedbackListData.value = []
  if (!visible || !id) return
  formData.value = initFormData()
  formData.value.id = id
  formData.value.point = props.data?.point
  activeIndex.value = '1'
  harvest.value = false
  codeAct.value = true
  const identity = currentDetailIdentity()
  getEventDetail(id, generation, identity)
  getFeedbackList(id, generation, identity)
}, { immediate: true, flush: 'sync' })
</script>

<style scoped lang="scss">
.audio-row { display: flex; flex-wrap: wrap; align-items: center; gap: 8px; flex: 1; min-width: 0; }
.audio-row a { color: var(--el-color-primary); }
.detailsBox {
  display: flex;
  align-items: flex-start;
  flex-wrap: nowrap;
  font-family: SourceHanSansSC-Regular;
  font-size: 14px;
  font-weight: 400;
  color: #333333;
  margin-bottom: 15px;

  .details_row_box {
    display: flex;
    align-items: center;
    color: #515A6E;
    margin-right: 10px;
    width: 100px;
    flex-shrink: 0;
    line-height: 30px;

  }

  .details_row_box img {
    width: 20px;
    margin-right: 5px;
  }
}

.d_r_content {
  flex: 1;
  word-wrap: break-word;
  word-break: break-all;
  line-height: 30px;
}

.title_box {
  display: flex;
  align-items: center;
  font-family: MicrosoftYaHei;
  font-size: 16px;
  color: #333333;
  line-height: 22px;
  font-weight: 400;
  margin-bottom: 15px;

  .title_line {
    width: 8px;
    height: 16px;
    border-left: 3px solid #0378FF;

  }
}

.title_top_margin {
  margin-top: 30px;
}

.d_r_img {
  width: 80px;
  height: 80px;
  margin-right: 10px;
}

.details_container {
  //margin-top: 30px;
}

:deep(.el-form-item__label) {
  min-width: auto !important;
  margin-right: 35px;
}

.e_addFeedback {
  width: 70%;
}

.ai-icon-container {
  position: absolute;
  top: 380px;
  right: 100px;
  z-index: 10;
}

.d_r_car_icon {
  width: 4.2rem;
  height: 4.2rem;
  margin-right: 5px;
}

.details_row_content {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin-right: 15px;
  font-family: MicrosoftYaHei;
  font-size: 12px;
  color: #999999;
  font-weight: 400;

  .name_box {
    font-family: MicrosoftYaHei;
    font-size: 14px;
    color: #333333;
    line-height: 19px;
    font-weight: 400;
  }

  .phone_box {
    display: flex;
    align-items: center;
  }

  .phone_icon {
    width: 20px;
    margin-left: 5px;
  }
}

.d_h_maintainBtns {
  display: flex !important;
  justify-content: flex-end !important;
  //margin-top: 10px !important;
}

.title_box_container {
  display: flex;
  align-items: center;
  margin: 20px 0;

  .title_line2 {
    flex: 1;
    height: 5px;
    border-bottom: 1px dashed #8a8a8a;
    margin: 0 5px;
  }

  .down_up_icon {
    width: 25px;
    height: 25px;
  }
}
.feedbacklist{
  margin-top: 25px;
}

:deep(.el-menu .el-menu-item) {
  transition: none !important;
  border-left: 3px solid transparent !important;
}

:deep(.el-menu .el-menu-item.is-active) {
  border-left: none !important;
}

:deep(.el-menu .el-menu-item:hover) {
  border-left: 3px solid transparent !important;
}

// -
.codeActBox {
  gap: 10px;
  color: var(--el-color-primary);
  padding-bottom: 10px;

  .line {
    flex: 1;
    border-bottom: 2px dashed #ccc;
  }

  .lineT {
    cursor: pointer;
  }
}

</style>
