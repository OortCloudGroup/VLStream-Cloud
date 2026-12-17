<template>
  <div class="locale-picker" :class="`locale-picker--${variant}`">
    <el-popover
      v-model:visible="open"
      trigger="click"
      :placement="placement"
      :width="340"
      :show-arrow="false"
      :offset="8"
      popper-class="locale-picker-popper"
      :persistent="false"
      @show="onShow"
      @hide="onHide"
    >
      <template #reference>
        <button
          type="button"
          class="locale-picker-trigger"
          :class="{ 'is-open': open }"
          aria-haspopup="listbox"
          :aria-expanded="String(open)"
          :aria-label="translatePhrase('切换语言')"
        >
          <img class="locale-picker-icon" :src="langIcon" alt="">
          <span class="locale-picker-label" dir="auto" data-i18n-ignore translate="no">{{ currentLocaleOption.name }}</span>
          <el-icon v-if="switching" class="locale-picker-chevron is-loading">
            <Loading />
          </el-icon>
          <el-icon v-else class="locale-picker-chevron">
            <ArrowDown />
          </el-icon>
        </button>
      </template>

      <div class="locale-picker-panel">
        <div class="locale-picker-search">
          <el-input
            ref="searchRef"
            v-model="query"
            :prefix-icon="Search"
            clearable
            :placeholder="translatePhrase('搜索语言')"
            @keydown="onKeydown"
          />
        </div>

        <div ref="listRef" class="locale-picker-list" role="listbox">
          <template v-if="groups.length">
            <div
              v-for="group in groups"
              :key="group.key"
              class="locale-picker-section"
              role="group"
              :aria-label="group.label"
            >
              <div class="locale-picker-group">
                <span>{{ group.label }}</span>
                <span class="locale-picker-count">{{ group.options.length }}</span>
              </div>
              <button
                v-for="opt in group.options"
                :key="opt.code"
                type="button"
                role="option"
                class="locale-picker-item"
                :class="{
                  'is-active': indexByCode.get(opt.code) === activeIndex,
                  'is-selected': opt.code === currentLocale
                }"
                :aria-selected="String(opt.code === currentLocale)"
                :data-index="indexByCode.get(opt.code)"
                @mouseenter="activeIndex = indexByCode.get(opt.code) ?? -1"
                @click="select(opt.code)"
              >
                <span class="locale-picker-native" dir="auto" data-i18n-ignore translate="no">{{ opt.name }}</span>
                <span class="locale-picker-sub" data-i18n-ignore>{{ secondary(opt) }}</span>
                <el-icon v-if="opt.code === currentLocale" class="locale-picker-check">
                  <Check />
                </el-icon>
              </button>
            </div>
          </template>
          <div v-else class="locale-picker-empty">
            {{ translatePhrase('未找到匹配的语言') }}
          </div>
        </div>
      </div>
    </el-popover>
  </div>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { ArrowDown, Check, Loading, Search } from '@element-plus/icons-vue'
import langIcon from '@/assets/img/svg/platform-lang.svg'
import { currentLocale, currentLocaleOption, localeOptions, setLocale, translatePhrase } from '@/i18n'
import { groupLocaleOptions } from '@/i18n/localeSearch'

defineProps({
  variant: {
    type: String,
    default: 'header',
    validator: value => ['header', 'login'].includes(value)
  }
})

const open = ref(false)
const switching = ref(false)
const query = ref('')
const activeIndex = ref(-1)
const searchRef = ref(null)
const listRef = ref(null)

const placement = computed(() => (currentLocaleOption.value?.dir === 'rtl' ? 'bottom-start' : 'bottom-end'))

const groups = computed(() =>
  groupLocaleOptions(localeOptions, query.value, {
    common: translatePhrase('常用语言'),
    more: translatePhrase('更多语言')
  })
)

const flat = computed(() => groups.value.flatMap(group => group.options))

const indexByCode = computed(() => new Map(flat.value.map((opt, idx) => [opt.code, idx])))

const isChineseUi = computed(() => String(currentLocale.value || '').toLowerCase().startsWith('zh'))

const secondary = opt => {
  const label = isChineseUi.value ? opt.chinese : opt.english
  return label && label !== opt.name ? label : opt.code
}

const scrollToIndex = index => {
  if (index < 0) return
  listRef.value?.querySelector(`[data-index="${index}"]`)?.scrollIntoView({ block: 'nearest' })
}

const onShow = async () => {
  query.value = ''
  activeIndex.value = indexByCode.value.get(currentLocale.value) ?? (flat.value.length ? 0 : -1)
  await nextTick()
  searchRef.value?.focus()
  scrollToIndex(activeIndex.value)
}

const onHide = () => {
  query.value = ''
}

watch(query, () => {
  activeIndex.value = flat.value.length ? 0 : -1
})

const onKeydown = event => {
  const count = flat.value.length
  if (event.key === 'ArrowDown') {
    event.preventDefault()
    if (!count) return
    activeIndex.value = (activeIndex.value + 1 + count) % count
    scrollToIndex(activeIndex.value)
  } else if (event.key === 'ArrowUp') {
    event.preventDefault()
    if (!count) return
    activeIndex.value = (activeIndex.value - 1 + count) % count
    scrollToIndex(activeIndex.value)
  } else if (event.key === 'Enter') {
    const target = flat.value[activeIndex.value]
    if (target) {
      event.preventDefault()
      select(target.code)
    }
  } else if (event.key === 'Escape') {
    event.preventDefault()
    open.value = false
  }
}

const select = async code => {
  open.value = false
  if (!code || code === currentLocale.value) return
  switching.value = true
  try {
    await setLocale(code)
  } finally {
    switching.value = false
  }
}
</script>

<style scoped>
.locale-picker {
  display: inline-flex;
  align-items: center;
}

.locale-picker--login {
  width: 100%;
}

.locale-picker-trigger {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  height: 36px;
  padding: 0 10px;
  border: 0;
  border-radius: 8px;
  background: transparent;
  color: var(--el-text-color-regular, #303133);
  font-size: 14px;
  line-height: 1;
  cursor: pointer;
  transition: background 0.15s ease, color 0.15s ease;
}

.locale-picker-trigger:hover,
.locale-picker-trigger.is-open {
  color: var(--el-color-primary, #4086F5);
  background: var(--vls-shell-hover-bg, rgba(23, 34, 64, 0.06));
}

.locale-picker-trigger:focus-visible {
  outline: 2px solid var(--el-color-primary, #4086F5);
  outline-offset: 2px;
}

.locale-picker-icon {
  width: 18px;
  height: 18px;
  flex-shrink: 0;
  display: block;
}

.locale-picker-label {
  max-width: 120px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.locale-picker-chevron {
  flex-shrink: 0;
  font-size: 12px;
  transition: transform 0.15s ease;
}

.locale-picker-trigger.is-open .locale-picker-chevron {
  transform: rotate(180deg);
}

.locale-picker--login .locale-picker-trigger {
  width: 100%;
  height: 40px;
  justify-content: space-between;
  padding: 0 12px;
  border-radius: 10px;
  color: #50647a;
  background: #ffffff59;
  box-shadow: inset 0 0 0 1px #ffffffad;
}

.locale-picker--login .locale-picker-trigger:hover,
.locale-picker--login .locale-picker-trigger.is-open {
  background: #ffffffa6;
  box-shadow: inset 0 0 0 1px #8aa7c380;
}

.locale-picker--login .locale-picker-label {
  flex: 1;
  text-align: start;
  max-width: none;
}
</style>

<style>
.locale-picker-popper.el-popover {
  padding: 0;
  border-radius: 12px;
  border: 1px solid #e6ebf2;
  box-shadow: 0 12px 32px rgb(15 35 70 / 14%);
  max-width: 92vw;
}

.locale-picker-search {
  padding: 12px;
  border-bottom: 1px solid #eef1f6;
}

.locale-picker-list {
  max-height: min(420px, 60vh);
  overflow-y: auto;
  padding: 6px;
}

.locale-picker-group {
  position: sticky;
  top: 0;
  z-index: 1;
  display: flex;
  align-items: center;
  justify-content: space-between;
  background: #fff;
  padding: 8px 10px 4px;
  font-size: 12px;
  color: #8c96a6;
}

.locale-picker-count {
  font-variant-numeric: tabular-nums;
}

.locale-picker-item {
  display: flex;
  align-items: center;
  gap: 10px;
  width: 100%;
  min-height: 40px;
  padding: 6px 10px;
  border: 0;
  border-radius: 8px;
  background: none;
  text-align: start;
  cursor: pointer;
  color: #1f2a3d;
  font-size: 14px;
  line-height: 1.35;
}

.locale-picker-item.is-active {
  background: #f3f7fd;
}

.locale-picker-item.is-selected {
  color: var(--el-color-primary, #4086F5);
  font-weight: 600;
}

.locale-picker-native {
  flex: 1;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.locale-picker-sub {
  font-size: 12px;
  color: #8c96a6;
  font-weight: 400;
  flex-shrink: 0;
}

.locale-picker-check {
  color: var(--el-color-primary, #4086F5);
  flex-shrink: 0;
}

.locale-picker-empty {
  padding: 24px;
  text-align: center;
  color: #8c96a6;
  font-size: 13px;
}
</style>
