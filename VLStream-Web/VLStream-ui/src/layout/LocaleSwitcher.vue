<template>
  <div class="global-locale-switcher">
    <LocalePicker class="locale-switcher-select">
      <template #prefix>
        <img class="locale-switcher-icon" :src="langIcon" alt="">
      </template>
    </LocalePicker>
  </div>
</template>

<script setup>
import langIcon from '@/assets/img/svg/platform-lang.svg'
import LocalePicker from '@/components/LocalePicker.vue'
</script>

<style scoped>
.global-locale-switcher {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
}

.locale-switcher-select {
  width: 156px;
}

.locale-switcher-icon {
  width: 18px;
  height: 18px;
  display: block;
}

.global-locale-switcher :deep(.el-select__wrapper) {
  min-height: 36px;
  padding-inline: 10px;
  border-radius: 6px;
  color: #2856a5;
  background: transparent;
  box-shadow: none;
}

.global-locale-switcher :deep(.el-select__wrapper:hover),
.global-locale-switcher :deep(.el-select__wrapper.is-focused) {
  background: #f3f7fd;
  box-shadow: none;
}

.global-locale-switcher :deep(.el-select__selected-item),
.global-locale-switcher :deep(.el-select__placeholder) {
  color: #2856a5;
  font-size: 14px;
}

@media (max-width: 1500px) {
  .locale-switcher-select {
    width: 118px;
  }

  .global-locale-switcher :deep(.el-select__wrapper) {
    padding-inline: 6px;
  }

  .global-locale-switcher :deep(.el-select__selected-item),
  .global-locale-switcher :deep(.el-select__placeholder) {
    font-size: 13px;
  }
}

@media (max-width: 1180px) {
  .locale-switcher-select {
    width: 54px;
  }

  .global-locale-switcher :deep(.el-select__selected-item) {
    display: none;
  }
}
</style>
