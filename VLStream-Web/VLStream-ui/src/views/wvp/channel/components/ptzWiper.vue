<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
  Created by: ChaoQun Lei
  Updated by: ChaoQun Lei
-->

<template>
  <div id="ptzWiper">
    <el-button size="small" @click="() => open('on')">{{ $tp('开启') }}</el-button>
    <el-button size="small" @click="() => open('off')">{{ $tp('关闭') }}</el-button>
  </div>
</template>

<script setup>
import { ref } from 'vue';
import { ElLoading, ElMessage } from 'element-plus';
import {GetPtzWiper} from "@/api/wvp/channel.js";

// props
const props = defineProps({
  channelDeviceId: String,
  deviceId: String,
});

const url = ref({
  deviceId: props.deviceId,
  channelDeviceId: props.channelDeviceId,
});
// method
const open = async (command) => {
  const loading = ElLoading.service({
    lock: true,
    fullscreen: true,
    text: '正在发送指令',
    spinner: 'el-icon-loading',
    background: 'rgba(0, 0, 0, 0.7)',
  });

  await GetPtzWiper(url.value, {command}).then(() => {
    ElMessage({
      showClose: true,
      message: '保存成功',
      type: 'success',
    });
  }).catch((error) => {
    ElMessage({
      showClose: true,
      message: error?.message || '请求失败',
      type: 'error',
    });
  }).finally(() => {
    loading.close();
  })
};
</script>
