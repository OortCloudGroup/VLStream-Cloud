<template>
  <el-select
    :model-value="currentLocale"
    class="locale-picker"
    popper-class="locale-picker-popper"
    filterable
    :filter-method="handleFilter"
    :placeholder="translatePhrase('搜索语言')"
    :no-match-text="translatePhrase('未找到匹配的语言')"
    :aria-label="translatePhrase('切换语言')"
    @change="handleChange"
    @visible-change="handleVisibleChange"
  >
    <template v-if="$slots.prefix" #prefix>
      <slot name="prefix" />
    </template>
    <el-option-group
      v-for="group in filteredGroups"
      :key="group.key"
      :label="group.label"
    >
      <el-option
        v-for="option in group.options"
        :key="option.code"
        :value="option.code"
        :label="option.name"
      >
        <div class="locale-picker-option">
          <span class="locale-picker-native">{{ option.name }}</span>
          <span v-if="option.english && option.english !== option.name" class="locale-picker-en">{{ option.english }}</span>
        </div>
      </el-option>
    </el-option-group>
  </el-select>
</template>

<script setup>
import { computed, ref } from 'vue'
import { currentLocale, localeOptions, setLocale, translatePhrase } from '@/i18n'

const searchQuery = ref('')

const handleFilter = query => {
  searchQuery.value = String(query || '').trim().toLowerCase()
}

const handleVisibleChange = visible => {
  if (!visible) searchQuery.value = ''
}

const handleChange = value => {
  if (value && value !== currentLocale.value) {
    setLocale(value)
  }
}

const matchesQuery = (option, query) => {
  if (!query) return true
  return (
    option.name?.toLowerCase().includes(query)
    || option.shortName?.toLowerCase().includes(query)
    || option.english?.toLowerCase().includes(query)
    || option.chinese?.toLowerCase().includes(query)
    || option.code?.toLowerCase().includes(query)
  )
}

const filteredGroups = computed(() => {
  const query = searchQuery.value
  const groups = [
    {
      key: 'common',
      label: translatePhrase('常用语言'),
      options: localeOptions.filter(option => option.group === 'common' && matchesQuery(option, query))
    },
    {
      key: 'more',
      label: translatePhrase('更多语言'),
      options: localeOptions.filter(option => option.group !== 'common' && matchesQuery(option, query))
    }
  ]
  return groups.filter(group => group.options.length > 0)
})
</script>

<style scoped>
.locale-picker {
  width: 100%;
}

.locale-picker :deep(.el-select__input:focus) {
  outline: none;
}
</style>

<style>
.locale-picker-popper {
  width: 280px !important;
  max-width: min(280px, 92vw);
}

.locale-picker-popper .el-select-dropdown__item {
  height: auto;
  min-height: 34px;
  padding-block: 5px;
  line-height: 1.35;
}

.locale-picker-option {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  min-width: 0;
}

.locale-picker-native {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.locale-picker-en {
  flex-shrink: 0;
  color: #8c96a6;
  font-size: 12px;
}
</style>
