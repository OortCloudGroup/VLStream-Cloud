<template>
  <section :aria-label="$tp('通行日报')">
    <div class="report-tools">
      <label for="passage-report-day">{{ $tp('统计日期') }}</label>
      <el-date-picker
        id="passage-report-day"
        v-model="day"
        type="date"
        :clearable="false"
        value-format="YYYY-MM-DD"
        format="YYYY-MM-DD"
      />
      <span class="timezone">{{ $tp('北京时间') }}</span>
      <el-button :loading="loading" @click="load">{{ $tp('刷新') }}</el-button>
    </div>
    <el-alert v-if="error" :title="error" type="error" :closable="false" show-icon />
    <el-table v-else v-loading="loading" :data="records" stripe>
      <el-table-column prop="cameraName" :label="$tp('摄像机')" min-width="155" />
      <el-table-column :label="$tp('通行规则')" min-width="165" show-overflow-tooltip>
        <template #default="{ row }">
          <template v-if="row.zoneId || row.zoneName">
            <span class="rule-type">{{ $tp('区域') }} · </span><span data-i18n-ignore>{{ row.zoneName || '—' }}</span>
          </template>
          <template v-else>{{ $tp('双向过线') }}</template>
        </template>
      </el-table-column>
      <el-table-column prop="className" :label="$tp('统计对象')" min-width="120">
        <template #default="{ row }">{{ detectionClassLabel(row.className, currentLocale) }}</template>
      </el-table-column>
      <el-table-column :label="$tp('进入次数')" min-width="105" align="right">
        <template #default="{ row }">{{ row.observed ? row.inCount : '—' }}</template>
      </el-table-column>
      <el-table-column :label="$tp('离开次数')" min-width="105" align="right">
        <template #default="{ row }">{{ row.observed ? row.outCount : '—' }}</template>
      </el-table-column>
      <el-table-column :label="$tp('观测情况')" min-width="165">
        <template #default="{ row }">
          {{ row.observed ? $tp('已观测 {minutes} 分钟', { minutes: row.observedMinutes }) : $tp('未观测') }}
        </template>
      </el-table-column>
      <template #empty>
        <el-empty v-if="!loading" :description="$tp('当天暂无通行统计规则或观测记录')" />
      </template>
    </el-table>
  </section>
</template>

<script setup>
import { currentLocale, translatePhrase } from '@/i18n'
import { detectionClassLabel } from '@/i18n/detectionClasses'
import { onBeforeUnmount, ref, watch } from 'vue'
import { cloudDevice } from '@/api/cloudDevice'
import { cloudError } from '@/api/cloudAi'

const day = ref(new Intl.DateTimeFormat('sv-SE', { timeZone: 'Asia/Shanghai' }).format(new Date()))
const records = ref([])
const error = ref('')
const loading = ref(false)
let requestId = 0

async function load() {
  const request = ++requestId
  const requestedDay = day.value
  records.value = []
  error.value = ''
  loading.value = true
  try {
    const result = await cloudDevice.passageReport(requestedDay)
    if (request !== requestId) return
    if (result?.day !== requestedDay || !Array.isArray(result.records)) throw new Error(translatePhrase('通行日报返回数据异常'))
    records.value = result.records
  } catch (cause) {
    if (request === requestId) error.value = cloudError(cause)
  } finally {
    if (request === requestId) loading.value = false
  }
}

watch(day, load, { immediate: true })
onBeforeUnmount(() => { requestId++ })
</script>

<style scoped>
.report-tools {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 12px;
  margin: 18px 0;
}
.timezone { color: var(--el-text-color-secondary); font-size: 13px; }
.rule-type { color: var(--el-text-color-regular); }
</style>
