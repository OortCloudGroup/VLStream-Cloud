<template>
  <section v-if="inline && modelValue" class="inline-playback" :aria-label="$tp('视频回放')">
    <header>
      <slot name="header" />
      <el-button @click="close">{{ $tp('返回设备列表') }}</el-button>
    </header>
    <slot />
  </section>
  <el-dialog v-else-if="!inline" :model-value="modelValue" width="min(1360px, 94vw)" top="5vh"
    class="playback-dialog" append-to-body @update:model-value="emit('update:modelValue', $event)" @close="emit('close')">
    <template #header><slot name="header" /></template>
    <slot />
  </el-dialog>
</template>

<script setup>
defineProps({ modelValue: Boolean, inline: Boolean })
const emit = defineEmits(['update:modelValue', 'close'])
function close() {
  emit('update:modelValue', false)
  emit('close')
}
</script>

<style scoped>
.inline-playback { grid-column: 1 / -1; min-width: 0; padding: 24px; overflow: auto; }
.inline-playback > header { display: flex; align-items: center; gap: 16px; margin-bottom: 18px; }
</style>
