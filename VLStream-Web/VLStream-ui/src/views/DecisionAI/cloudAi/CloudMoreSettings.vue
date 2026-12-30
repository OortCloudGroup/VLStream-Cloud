<template>
  <section
    ref="moreSectionRef"
    class="more-settings"
    :class="{ 'is-open': moreSettingsOpen }"
  >
    <button
      type="button"
      class="more-settings-toggle"
      :aria-expanded="moreSettingsOpen"
      :aria-disabled="invalid"
      :aria-label="$tp('更多设置')"
      :aria-controls="morePanelId"
      @click="toggleMoreSettings"
    >
      <span class="more-settings-title">{{ $tp('更多设置') }}</span>
      <span class="more-settings-action">
        <span v-if="invalid" class="more-settings-error">{{ $tp('请检查参数') }}</span>
        <span v-else-if="!moreSettingsOpen && customized" class="more-settings-custom">{{ $tp('已调整') }}</span>
        <span v-else>{{ $tp(moreSettingsOpen ? '收起' : '展开') }}</span>
        <el-icon class="more-settings-chevron" :class="{ 'is-open': moreSettingsOpen }">
          <ArrowDown />
        </el-icon>
      </span>
    </button>

    <div
      v-show="moreSettingsOpen"
      :id="morePanelId"
      class="more-settings-panel"
      role="region"
      :aria-label="$tp('更多设置')"
    >
      <slot />
    </div>
  </section>
</template>

<script setup>
import { nextTick, ref, useId, watch } from 'vue'
import { ArrowDown } from '@element-plus/icons-vue'

const props = defineProps({ customized: Boolean, invalid: Boolean })
const morePanelId = useId()
const moreSectionRef = ref(null)
const moreSettingsOpen = ref(props.invalid)

watch(() => props.invalid, invalid => {
  if (invalid) moreSettingsOpen.value = true
})

async function toggleMoreSettings() {
  if (moreSettingsOpen.value && props.invalid) return
  moreSettingsOpen.value = !moreSettingsOpen.value
  if (moreSettingsOpen.value) {
    await nextTick()
    moreSectionRef.value?.scrollIntoView({ block: 'nearest' })
  }
}
</script>

<style scoped>
.more-settings {
  margin-top: 2px;
  border: 1px solid #e4eaf3;
  border-radius: 8px;
  background: #f8fafd;
  overflow: hidden;
  transition: border-color 0.15s ease, background-color 0.15s ease;
}

.more-settings.is-open {
  border-color: #d4e3f8;
  background: #fbfdff;
}

.more-settings-toggle {
  width: 100%;
  min-height: 36px;
  padding: 8px 11px;
  border: 0;
  background: transparent;
  color: #334155;
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  cursor: pointer;
  text-align: start;
  transition: background-color 0.14s ease, color 0.14s ease;
}

.more-settings-toggle:hover {
  background: #f1f6fe;
  color: #2563eb;
}

.more-settings-toggle:focus-visible {
  outline: 2px solid #4086f5;
  outline-offset: -2px;
  border-radius: 7px;
}

.more-settings.is-open .more-settings-toggle {
  background: #f4f8ff;
  border-bottom: 1px solid #e6edf7;
}

.more-settings-title {
  font-size: 12.5px;
  font-weight: 600;
  line-height: 1.35;
}

.more-settings-action {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  font-size: 11.5px;
  font-weight: 500;
  color: #6b778c;
  flex: none;
}

.more-settings-toggle:hover .more-settings-action,
.more-settings.is-open .more-settings-action {
  color: #4086f5;
}

.more-settings-chevron {
  font-size: 12px;
  transition: transform 0.18s ease, color 0.15s ease;
}

.more-settings-chevron.is-open {
  transform: rotate(180deg);
}

.more-settings-panel {
  padding: 11px 11px 12px;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.more-settings-error { color: var(--el-color-danger); }
.more-settings-toggle[aria-disabled="true"] { cursor: default; }
.more-settings-custom {
  color: var(--el-color-primary);
}
</style>
