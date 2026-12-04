<template>
  <div class="global-locale-switcher">
    <LocalePicker variant="header" />
  </div>
</template>

<script setup>
import LocalePicker from '@/components/LocalePicker.vue'
</script>

<style scoped>
.global-locale-switcher {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
}

@media (max-width: 1500px) {
  .global-locale-switcher :deep(.locale-picker-label) {
    max-width: 84px;
    font-size: 13px;
  }

  .global-locale-switcher :deep(.locale-picker-trigger) {
    padding-inline: 6px;
  }
}

@media (max-width: 1180px) {
  .global-locale-switcher :deep(.locale-picker-label) {
    display: none;
  }
}
</style>
