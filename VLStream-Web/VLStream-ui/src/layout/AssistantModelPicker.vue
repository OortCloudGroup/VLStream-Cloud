<!--
  SPDX-FileCopyrightText: 2026 OortCloud (https://vls.oortcloudsmart.com/en/)
  SPDX-License-Identifier: MIT
-->

<template>
  <div
    v-click-outside="close"
    class="assistant-model-picker"
    :class="{
      'is-open': open,
      'is-disabled': disabled,
      'is-locked': locked,
      'is-vision': Boolean(modelValue)
    }"
  >
    <button
      ref="triggerRef"
      type="button"
      class="model-picker-trigger"
      :disabled="disabled"
      aria-haspopup="listbox"
      :aria-expanded="String(open)"
      :aria-label="tp('选择模型')"
      :title="locked ? tp('值守中已锁定模型') : tp('选择模型')"
      @click="toggle"
      @keydown="onTriggerKeydown"
    >
      <span class="model-trigger-icon" :class="`is-${activeKind}`" aria-hidden="true">
        <svg v-if="activeKind === 'vision'" viewBox="0 0 16 16" fill="none">
          <path d="M1.8 8C3.1 5.4 5.3 4 8 4C10.7 4 12.9 5.4 14.2 8C12.9 10.6 10.7 12 8 12C5.3 12 3.1 10.6 1.8 8Z" stroke="currentColor" stroke-width="1.45" stroke-linejoin="round" />
          <circle cx="8" cy="8" r="2.2" fill="currentColor" />
        </svg>
        <svg v-else viewBox="0 0 16 16" fill="none">
          <path d="M8 1.9L9.45 6.05L13.6 7.5L9.45 8.95L8 13.1L6.55 8.95L2.4 7.5L6.55 6.05L8 1.9Z" fill="currentColor" />
        </svg>
      </span>

      <span
        class="model-trigger-name"
        :data-i18n-ignore="activeOption?.rawTitle ? '' : undefined"
      >{{ activeTitle }}</span>

      <span
        v-if="activeBadge"
        class="model-trigger-badge"
        :class="`is-${activeKind}`"
        :data-i18n-ignore="activeOption?.rawBadge ? '' : undefined"
      >{{ activeBadge }}</span>

      <span v-if="locked" class="model-trigger-lock" aria-hidden="true">
        <svg viewBox="0 0 14 14" fill="none">
          <rect x="3" y="6.2" width="8" height="5.6" rx="1.5" stroke="currentColor" stroke-width="1.35" />
          <path d="M4.8 6.2V4.7C4.8 3.48 5.78 2.5 7 2.5C8.22 2.5 9.2 3.48 9.2 4.7V6.2" stroke="currentColor" stroke-width="1.35" stroke-linecap="round" />
        </svg>
      </span>
      <el-icon v-else class="model-trigger-chevron" :class="{ 'is-open': open }" aria-hidden="true">
        <ArrowDown />
      </el-icon>
    </button>

    <Transition name="vls-model-pop">
      <div
        v-if="open"
        class="model-picker-popover"
        role="listbox"
        :aria-label="tp('选择模型')"
        @keydown="onPopoverKeydown"
      >
        <div class="model-popover-head">
          <span class="model-popover-title">{{ tp('选择模型') }}</span>
        </div>

        <div class="model-popover-list">
          <button
            v-for="(item, idx) in options"
            :key="item.id"
            :ref="el => setOptionRef(el, idx)"
            type="button"
            role="option"
            class="model-option"
            :class="[
              `is-${item.kind}`,
              {
                'is-selected': item.value === Boolean(modelValue),
                'is-disabled': item.disabled
              }
            ]"
            :disabled="item.disabled"
            :aria-selected="String(item.value === Boolean(modelValue))"
            :aria-disabled="item.disabled ? 'true' : undefined"
            @click="selectOption(item)"
          >
            <span class="model-option-icon" :class="`is-${item.kind}`" aria-hidden="true">
              <svg v-if="item.kind === 'vision'" viewBox="0 0 18 18" fill="none">
                <path d="M2 9C3.5 6.1 6 4.5 9 4.5C12 4.5 14.5 6.1 16 9C14.5 11.9 12 13.5 9 13.5C6 13.5 3.5 11.9 2 9Z" stroke="currentColor" stroke-width="1.5" stroke-linejoin="round" />
                <circle cx="9" cy="9" r="2.4" fill="currentColor" />
              </svg>
              <svg v-else viewBox="0 0 18 18" fill="none">
                <path d="M9 2.2L10.65 6.85L15.3 8.5L10.65 10.15L9 14.8L7.35 10.15L2.7 8.5L7.35 6.85L9 2.2Z" fill="currentColor" />
              </svg>
            </span>

            <span class="model-option-body">
              <span class="model-option-top">
                <span
                  class="model-option-name"
                  :data-i18n-ignore="item.rawTitle ? '' : undefined"
                >{{ item.rawTitle ? item.title : tp(item.titleKey) }}</span>
                <span
                  class="model-option-badge"
                  :class="`is-${item.kind}`"
                  :data-i18n-ignore="item.rawBadge ? '' : undefined"
                >{{ item.rawBadge ? item.badge : tp(item.badgeKey) }}</span>
              </span>
              <span class="model-option-desc">
                <template v-if="item.kind === 'vision' && item.modelName">
                  <span data-i18n-ignore>{{ item.modelName }}</span> · {{ tp(item.descriptionKey) }}
                </template>
                <template v-else>{{ tp(item.descriptionKey) }}</template>
              </span>
            </span>

            <span class="model-option-check" aria-hidden="true">
              <svg v-if="item.value === Boolean(modelValue)" viewBox="0 0 16 16" fill="none">
                <circle cx="8" cy="8" r="7.2" fill="currentColor" fill-opacity="0.14" />
                <path d="M4.8 8.2L7 10.4L11.4 5.8" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" />
              </svg>
            </span>
          </button>
        </div>
      </div>
    </Transition>
  </div>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { ClickOutside as vClickOutside } from 'element-plus'
import { ArrowDown } from '@element-plus/icons-vue'
import { translatePhrase as tp } from '@/i18n'
import { buildAssistantModelOptions, resolveActiveAssistantModel } from '@/utils/assistantModelPicker.mjs'

const props = defineProps({
  modelValue: {
    type: Boolean,
    default: false
  },
  models: {
    type: Object,
    default: () => ({})
  },
  disabled: {
    type: Boolean,
    default: false
  },
  locked: {
    type: Boolean,
    default: false
  }
})

const emit = defineEmits(['update:modelValue'])

const open = ref(false)
const triggerRef = ref(null)
const optionRefs = ref([])

const options = computed(() => buildAssistantModelOptions(props.models))
const activeOption = computed(() => resolveActiveAssistantModel(options.value, props.modelValue))
const activeKind = computed(() => activeOption.value?.kind || 'llm')

const activeTitle = computed(() => {
  const opt = activeOption.value
  if (!opt) return tp('选择模型')
  return opt.rawTitle ? opt.title : tp(opt.titleKey)
})

const activeBadge = computed(() => {
  const opt = activeOption.value
  if (!opt) return ''
  return opt.rawBadge ? opt.badge : tp(opt.badgeKey)
})

const setOptionRef = (el, idx) => {
  if (el) optionRefs.value[idx] = el
}

const close = (restoreFocus = false) => {
  if (!open.value) return
  open.value = false
  if (restoreFocus) {
    nextTick(() => triggerRef.value?.focus({ preventScroll: true }))
  }
}

const toggle = () => {
  if (props.disabled) return
  open.value = !open.value
  if (open.value) {
    nextTick(() => {
      const idx = options.value.findIndex(item => item.value === Boolean(props.modelValue) && !item.disabled)
      const target = optionRefs.value[idx >= 0 ? idx : 0]
      target?.focus?.({ preventScroll: true })
    })
  }
}

const selectOption = (item) => {
  if (!item || item.disabled || props.disabled) return
  emit('update:modelValue', item.value)
  close(true)
}

const onTriggerKeydown = (event) => {
  if (props.disabled) return
  if (event.key === 'ArrowUp' || event.key === 'ArrowDown') {
    event.preventDefault()
    if (!open.value) toggle()
  } else if (event.key === 'Escape' && open.value) {
    event.preventDefault()
    event.stopPropagation()
    close(true)
  }
}

const onPopoverKeydown = (event) => {
  if (event.key === 'Escape') {
    event.preventDefault()
    event.stopPropagation()
    close(true)
    return
  }
  if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
    event.preventDefault()
    const enabled = options.value
      .map((item, idx) => ({ item, idx }))
      .filter(({ item }) => !item.disabled)
    if (!enabled.length) return
    const currentIdx = enabled.findIndex(({ idx }) => optionRefs.value[idx] === document.activeElement)
    const step = event.key === 'ArrowDown' ? 1 : -1
    const nextPos = currentIdx < 0 ? 0 : (currentIdx + step + enabled.length) % enabled.length
    optionRefs.value[enabled[nextPos].idx]?.focus?.({ preventScroll: true })
  }
}

watch(() => props.disabled, (isDisabled) => {
  if (isDisabled) open.value = false
})

defineExpose({
  isOpen: open,
  close
})
</script>

<style scoped>
.assistant-model-picker {
  position: relative;
  display: inline-flex;
  align-items: center;
  max-width: 100%;
}

.model-picker-trigger {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  max-width: 100%;
  height: 30px;
  padding: 0 9px 0 5px;
  border-radius: 999px;
  border: 1px solid rgba(100, 116, 139, 0.2);
  background: linear-gradient(180deg, rgba(255, 255, 255, 0.96) 0%, rgba(246, 248, 252, 0.92) 100%);
  color: var(--text, #20232b);
  font-size: 12px;
  font-weight: 500;
  line-height: 1;
  cursor: pointer;
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.92), 0 1px 3px rgba(24, 39, 75, 0.06);
  transition:
    background-color 0.18s ease,
    border-color 0.18s ease,
    box-shadow 0.18s ease,
    transform 0.18s cubic-bezier(0.22, 1, 0.36, 1);
}

.model-picker-trigger:hover:not(:disabled),
.assistant-model-picker.is-open .model-picker-trigger:not(:disabled) {
  border-color: rgba(56, 116, 236, 0.38);
  background: #ffffff;
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 1),
    0 4px 12px -3px rgba(56, 116, 236, 0.2),
    0 0 0 3px rgba(56, 116, 236, 0.08);
  transform: translateY(-0.5px);
}

.assistant-model-picker.is-vision .model-picker-trigger:hover:not(:disabled),
.assistant-model-picker.is-vision.is-open .model-picker-trigger:not(:disabled) {
  border-color: rgba(16, 185, 129, 0.42);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 1),
    0 4px 12px -3px rgba(16, 185, 129, 0.22),
    0 0 0 3px rgba(16, 185, 129, 0.09);
}

.model-picker-trigger:focus-visible {
  outline: 2px solid #3874ec;
  outline-offset: 2px;
}

.model-picker-trigger:disabled {
  opacity: 0.66;
  cursor: default;
  transform: none;
  box-shadow: none;
}

.model-trigger-icon {
  display: inline-grid;
  place-items: center;
  flex: none;
  width: 20px;
  height: 20px;
  border-radius: 50%;
  color: #ffffff;
}

.model-trigger-icon svg {
  width: 12px;
  height: 12px;
  display: block;
}

.model-trigger-icon.is-llm {
  background: linear-gradient(135deg, #3b7bff 0%, #6366f1 100%);
  box-shadow: 0 2px 6px rgba(59, 123, 255, 0.34);
}

.model-trigger-icon.is-vision {
  background: linear-gradient(135deg, #10b981 0%, #06b6d4 100%);
  box-shadow: 0 2px 6px rgba(16, 185, 129, 0.34);
}

.model-trigger-name {
  max-width: 170px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  padding-block: 1px;
  font-size: 12.5px;
  font-weight: 600;
  line-height: 1.4;
  letter-spacing: -0.01em;
}

.model-trigger-badge {
  flex: none;
  padding: 2px 6px;
  border-radius: 999px;
  font-size: 10.5px;
  font-weight: 600;
  line-height: 1.1;
  white-space: nowrap;
}

.model-trigger-badge.is-llm {
  color: #3464dc;
  background: rgba(56, 116, 236, 0.1);
}

.model-trigger-badge.is-vision {
  color: #059669;
  background: rgba(16, 185, 129, 0.12);
}

.model-trigger-chevron {
  flex: none;
  font-size: 11px;
  color: var(--quiet, #747c89);
  transition: transform 0.2s cubic-bezier(0.22, 1, 0.36, 1), color 0.18s ease;
}

.model-trigger-chevron.is-open {
  transform: rotate(180deg);
  color: var(--text, #20232b);
}

.model-trigger-lock {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  flex: none;
  width: 13px;
  height: 13px;
  color: var(--quiet, #747c89);
}

.model-trigger-lock svg {
  width: 13px;
  height: 13px;
  display: block;
}

/* Upward frosted-glass model picker popover */
.model-picker-popover {
  position: absolute;
  inset-block-end: calc(100% + 10px);
  inset-inline-start: 0;
  z-index: 40;
  box-sizing: border-box;
  width: min(308px, calc(100vw - 44px));
  padding: 6px;
  border-radius: 16px;
  border: 1px solid rgba(203, 213, 225, 0.72);
  background: rgba(255, 255, 255, 0.96);
  -webkit-backdrop-filter: blur(22px) saturate(140%);
  backdrop-filter: blur(22px) saturate(140%);
  box-shadow:
    0 18px 44px -10px rgba(24, 36, 66, 0.22),
    0 4px 14px rgba(24, 36, 66, 0.08),
    inset 0 1px 0 rgba(255, 255, 255, 0.95);
  transform-origin: bottom left;
}

.model-popover-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  padding: 4px 10px 7px;
}

.model-popover-title {
  font-size: 11px;
  font-weight: 600;
  letter-spacing: 0.02em;
  color: var(--quiet, #747c89);
}

.model-popover-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
}

.model-option {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  box-sizing: border-box;
  padding: 9px 10px;
  border: 1px solid transparent;
  border-radius: 12px;
  background: transparent;
  color: var(--text, #20232b);
  text-align: start;
  cursor: pointer;
  transition:
    background-color 0.16s ease,
    border-color 0.16s ease,
    box-shadow 0.16s ease,
    transform 0.16s ease;
}

.model-option:hover:not(:disabled) {
  background: rgba(241, 245, 252, 0.92);
}

.model-option:focus-visible {
  outline: 2px solid #3874ec;
  outline-offset: -1px;
}

.model-option.is-selected.is-llm {
  background: linear-gradient(135deg, rgba(238, 244, 255, 0.95) 0%, rgba(244, 243, 255, 0.9) 100%);
  border-color: rgba(59, 123, 255, 0.26);
  box-shadow: 0 2px 8px -2px rgba(59, 123, 255, 0.16);
}

.model-option.is-selected.is-vision {
  background: linear-gradient(135deg, rgba(236, 253, 245, 0.96) 0%, rgba(236, 254, 255, 0.9) 100%);
  border-color: rgba(16, 185, 129, 0.28);
  box-shadow: 0 2px 8px -2px rgba(16, 185, 129, 0.16);
}

.model-option.is-disabled {
  opacity: 0.48;
  cursor: not-allowed;
}

.model-option-icon {
  display: inline-grid;
  place-items: center;
  flex: none;
  width: 32px;
  height: 32px;
  border-radius: 10px;
  color: #ffffff;
}

.model-option-icon svg {
  width: 17px;
  height: 17px;
  display: block;
}

.model-option-icon.is-llm {
  background: linear-gradient(135deg, #3b7bff 0%, #6366f1 100%);
  box-shadow: 0 4px 10px -2px rgba(59, 123, 255, 0.38);
}

.model-option-icon.is-vision {
  background: linear-gradient(135deg, #10b981 0%, #06b6d4 100%);
  box-shadow: 0 4px 10px -2px rgba(16, 185, 129, 0.38);
}

.model-option-body {
  display: flex;
  flex-direction: column;
  gap: 3px;
  min-width: 0;
  flex: 1;
}

.model-option-top {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.model-option-name {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  font-weight: 600;
  line-height: 1.38;
  color: var(--text, #20232b);
}

.model-option-badge {
  flex: none;
  padding: 2px 7px;
  border-radius: 999px;
  font-size: 10.5px;
  font-weight: 600;
  line-height: 1.15;
}

.model-option-badge.is-llm {
  color: #2f5fd6;
  background: rgba(56, 116, 236, 0.12);
}

.model-option-badge.is-vision {
  color: #047857;
  background: rgba(16, 185, 129, 0.14);
}

.model-option-desc {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 11.5px;
  line-height: 1.35;
  color: var(--muted, #626978);
}

.model-option-check {
  display: inline-grid;
  place-items: center;
  flex: none;
  width: 18px;
  height: 18px;
  color: #3464dc;
}

.model-option.is-vision .model-option-check {
  color: #059669;
}

.model-option-check svg {
  width: 17px;
  height: 17px;
  display: block;
}

/* Popover transition */
.vls-model-pop-enter-active,
.vls-model-pop-leave-active {
  transition: opacity 0.16s ease, transform 0.2s cubic-bezier(0.22, 1, 0.36, 1);
}

.vls-model-pop-enter-from,
.vls-model-pop-leave-to {
  opacity: 0;
  transform: translateY(6px) scale(0.96);
}

/* Dark theme harmonization */
:global(html.dark) .model-picker-trigger {
  border-color: rgba(148, 163, 184, 0.24);
  background: linear-gradient(180deg, rgba(44, 51, 68, 0.92) 0%, rgba(35, 41, 55, 0.9) 100%);
  color: var(--text, #f1f3fa);
  box-shadow: inset 0 1px 0 rgba(255, 255, 255, 0.08), 0 2px 8px rgba(0, 0, 0, 0.24);
}

:global(html.dark) .model-picker-trigger:hover:not(:disabled),
:global(html.dark) .assistant-model-picker.is-open .model-picker-trigger:not(:disabled) {
  border-color: rgba(111, 157, 255, 0.48);
  background: rgba(50, 59, 79, 0.96);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.12),
    0 6px 16px rgba(0, 0, 0, 0.34),
    0 0 0 3px rgba(99, 145, 255, 0.14);
}

:global(html.dark) .assistant-model-picker.is-vision .model-picker-trigger:hover:not(:disabled),
:global(html.dark) .assistant-model-picker.is-vision.is-open .model-picker-trigger:not(:disabled) {
  border-color: rgba(52, 211, 153, 0.5);
  box-shadow:
    inset 0 1px 0 rgba(255, 255, 255, 0.12),
    0 6px 16px rgba(0, 0, 0, 0.34),
    0 0 0 3px rgba(16, 185, 129, 0.16);
}

:global(html.dark) .model-trigger-badge.is-llm,
:global(html.dark) .model-option-badge.is-llm {
  color: #93b7ff;
  background: rgba(77, 141, 255, 0.18);
}

:global(html.dark) .model-trigger-badge.is-vision,
:global(html.dark) .model-option-badge.is-vision {
  color: #6ee7b7;
  background: rgba(16, 185, 129, 0.18);
}

:global(html.dark) .model-picker-popover {
  border-color: rgba(100, 116, 139, 0.35);
  background: rgba(31, 35, 46, 0.97);
  box-shadow:
    0 20px 48px -8px rgba(0, 0, 0, 0.56),
    0 4px 16px rgba(0, 0, 0, 0.32),
    inset 0 1px 0 rgba(255, 255, 255, 0.08);
}

:global(html.dark) .model-option:hover:not(:disabled) {
  background: rgba(54, 62, 82, 0.72);
}

:global(html.dark) .model-option.is-selected.is-llm {
  background: linear-gradient(135deg, rgba(45, 62, 102, 0.78) 0%, rgba(49, 53, 94, 0.72) 100%);
  border-color: rgba(111, 157, 255, 0.38);
}

:global(html.dark) .model-option.is-selected.is-vision {
  background: linear-gradient(135deg, rgba(20, 66, 56, 0.78) 0%, rgba(20, 62, 74, 0.72) 100%);
  border-color: rgba(52, 211, 153, 0.4);
}

:global(html.dark) .model-option-check {
  color: #8cb4ff;
}

:global(html.dark) .model-option.is-vision .model-option-check {
  color: #34d399;
}

@media (prefers-reduced-motion: reduce) {
  .model-picker-trigger,
  .model-trigger-chevron,
  .model-option,
  .vls-model-pop-enter-active,
  .vls-model-pop-leave-active {
    transition: none !important;
  }
}
</style>
