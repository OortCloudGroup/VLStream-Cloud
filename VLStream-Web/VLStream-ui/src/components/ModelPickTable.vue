<template>
  <section
    class="model-pick-table"
    :class="{
      'is-compact': compact,
      'is-single': single,
      'is-loading': loading
    }"
  >
    <header class="mpt-toolbar">
      <div class="mpt-title-group">
        <span class="mpt-title">{{ $tp('选择模型') }}</span>
        <span
          v-if="selectedCount > 0"
          class="mpt-selected-badge is-active"
        >
          <span>{{ $tp('已选') }}</span>
          <strong class="mpt-selected-num">{{ selectedCount }}</strong>
        </span>
      </div>

      <div v-if="!paged" class="mpt-search-wrap">
        <el-input
          v-model="keyword"
          class="mpt-search-input"
          size="small"
          clearable
          :placeholder="$tp('搜索模型名称、版本、类别')"
          :aria-label="$tp('搜索模型')"
          @keydown.down.prevent="focusFirstRow"
          @keydown.esc="onSearchEsc"
        >
          <template #prefix>
            <svg
              class="mpt-search-icon"
              viewBox="0 0 16 16"
              fill="none"
              aria-hidden="true"
            >
              <circle
                cx="7.2"
                cy="7.2"
                r="4.7"
                stroke="currentColor"
                stroke-width="1.4"
              />
              <path
                d="M10.8 10.8L13.8 13.8"
                stroke="currentColor"
                stroke-width="1.4"
                stroke-linecap="round"
              />
            </svg>
          </template>
          <template #suffix>
            <span
              v-if="isFiltered && safeRows.length > 0"
              class="mpt-match-count"
            >
              {{ filteredRows.length }}/{{ safeRows.length }}
            </span>
          </template>
        </el-input>
      </div>

      <button
        v-if="!paged && (selectedCount > 0 || onlySelected)"
        type="button"
        class="mpt-filter-btn"
        :class="{ 'is-active': onlySelected }"
        :aria-pressed="onlySelected"
        @click="toggleOnlySelected"
      >
        <span class="mpt-filter-dot" aria-hidden="true" />
        <span>{{ $tp('只看已选') }}</span>
      </button>
    </header>

    <div class="mpt-body-shell">
      <div ref="scrollWrapRef" class="mpt-table-wrap">
        <table
          class="mpt-table"
          role="grid"
          :aria-multiselectable="!single"
          :aria-busy="loading"
          :aria-label="$tp('选择模型')"
        >
          <thead>
            <tr>
              <th
                class="mpt-col-check"
                scope="col"
                :aria-label="single ? $tp('单选') : $tp('选择')"
              />
              <th class="mpt-col-name" scope="col">
                {{ $tp('模型名称') }}
              </th>
              <th v-if="hasVersion" class="mpt-col-version" scope="col">
                {{ $tp('版本') }}
              </th>
              <th v-if="hasCategory" class="mpt-col-category" scope="col">
                {{ $tp('类别') }}
              </th>
              <th
                v-if="hasConfigured"
                class="mpt-col-status"
                :class="{ 'is-last': !$slots.actions }"
                scope="col"
              >
                {{ $tp('状态') }}
              </th>
              <th v-if="$slots.actions" class="mpt-col-actions" scope="col">
                {{ $tp('操作') }}
              </th>
            </tr>
          </thead>

          <tbody v-if="filteredRows.length > 0">
            <tr
              v-for="(row, index) in filteredRows"
              :key="row.id"
              :ref="(el) => setRowRef(index, el)"
              class="mpt-row"
              :class="{
                'is-selected': isSelected(row),
                'is-disabled': Boolean(row.disabled)
              }"
              :tabindex="index === activeIndex ? 0 : -1"
              :aria-selected="isSelected(row)"
              :aria-disabled="Boolean(row.disabled)"
              :title="row.disabled && row.reason ? row.reason : undefined"
              @click="onRowClick($event, row, index)"
              @focus="activeIndex = index"
              @keydown="onRowKeydown($event, row, index)"
            >
              <td class="mpt-col-check">
                <button
                  type="button"
                  class="mpt-check-btn"
                  :class="{
                    'is-radio': single,
                    'is-checked': isSelected(row),
                    'is-disabled': Boolean(row.disabled)
                  }"
                  :role="single ? 'radio' : 'checkbox'"
                  :aria-checked="isSelected(row)"
                  :aria-disabled="Boolean(row.disabled)"
                  :disabled="Boolean(row.disabled)"
                  :aria-label="row.name"
                  tabindex="-1"
                  @click.stop="onToggleRow(row, index)"
                >
                  <svg
                    v-if="!single && isSelected(row)"
                    class="mpt-check-svg"
                    viewBox="0 0 12 12"
                    fill="none"
                    aria-hidden="true"
                  >
                    <path
                      d="M2.5 6.2L4.9 8.6L9.6 3.5"
                      stroke="currentColor"
                      stroke-width="1.8"
                      stroke-linecap="round"
                      stroke-linejoin="round"
                    />
                  </svg>
                  <span
                    v-else-if="single && isSelected(row)"
                    class="mpt-radio-dot"
                    aria-hidden="true"
                  />
                </button>
              </td>

              <td class="mpt-col-name">
                <div class="mpt-name-cell">
                  <div class="mpt-name-main">
                    <span class="mpt-name-text" :title="row.name">
                      {{ row.name }}
                    </span>
                  </div>

                  <div v-if="row.meta || row.reason" class="mpt-name-sub">
                    <span
                      v-if="row.meta"
                      class="mpt-meta-text"
                      :title="row.meta"
                    >
                      {{ row.meta }}
                    </span>
                    <span
                      v-if="row.meta && row.reason"
                      class="mpt-sub-sep"
                      aria-hidden="true"
                    >
                      ·
                    </span>
                    <span
                      v-if="row.reason"
                      class="mpt-reason-text"
                      :class="{ 'is-disabled-reason': Boolean(row.disabled) }"
                      :title="row.reason"
                    >
                      {{ row.reason }}
                    </span>
                  </div>
                </div>
              </td>

              <td v-if="hasVersion" class="mpt-col-version">
                <span
                  v-if="row.version"
                  class="mpt-cell-text mpt-version-text"
                  :title="row.version"
                >
                  {{ row.version }}
                </span>
                <span v-else class="mpt-muted">—</span>
              </td>

              <td v-if="hasCategory" class="mpt-col-category">
                <span
                  v-if="row.category"
                  class="mpt-cell-text mpt-category-text"
                  :title="row.category"
                >
                  {{ row.category }}
                </span>
                <span v-else class="mpt-muted">—</span>
              </td>

              <td
                v-if="hasConfigured"
                class="mpt-col-status"
                :class="{ 'is-last': !$slots.actions }"
              >
                <span
                  v-if="row.configured"
                  class="mpt-status-pill"
                  :class="getStatusToneClass(row.configured)"
                  :title="row.configured"
                >
                  <i class="mpt-status-dot" aria-hidden="true" />
                  <span class="mpt-status-text">{{ row.configured }}</span>
                </span>
                <span v-else class="mpt-muted">—</span>
              </td>

              <td
                v-if="$slots.actions"
                class="mpt-col-actions"
                @click.stop
                @keydown.enter.stop
                @keydown.space.stop
              >
                <div class="mpt-actions-cell">
                  <slot
                    name="actions"
                    :row="row"
                    :selected="isSelected(row)"
                    :disabled="Boolean(row.disabled)"
                  />
                </div>
              </td>
            </tr>
          </tbody>
        </table>

        <div
          v-if="filteredRows.length === 0 && !loading"
          class="mpt-empty"
        >
          <span class="mpt-empty-text">
            <template v-if="safeRows.length === 0">
              {{ $tp('暂无可选模型') }}
            </template>
            <template v-else-if="onlySelected && selectedCount === 0">
              {{ $tp('暂未选择模型') }}
            </template>
            <template v-else-if="onlySelected && normalizedTokens.length > 0">
              {{ $tp('已选模型中无匹配项') }}
            </template>
            <template v-else>
              {{ $tp('未找到匹配的模型') }}
            </template>
          </span>

          <div v-if="safeRows.length > 0 && isFiltered" class="mpt-empty-actions">
            <button
              v-if="normalizedTokens.length > 0"
              type="button"
              class="mpt-link-btn"
              @click="clearKeyword"
            >
              {{ $tp('清空搜索') }}
            </button>
            <button
              v-if="onlySelected"
              type="button"
              class="mpt-link-btn"
              @click="resetFilters"
            >
              {{ $tp('查看全部') }}
            </button>
          </div>
        </div>

        <div
          v-else-if="filteredRows.length === 0 && loading"
          class="mpt-empty-placeholder"
          aria-hidden="true"
        />
      </div>

      <div
        v-if="loading"
        class="mpt-loading-mask"
        role="status"
        aria-live="polite"
      >
        <svg class="mpt-spinner" viewBox="0 0 24 24" aria-hidden="true">
          <circle
            class="mpt-spinner-track"
            cx="12"
            cy="12"
            r="9"
            fill="none"
            stroke-width="2.2"
          />
          <circle
            class="mpt-spinner-arc"
            cx="12"
            cy="12"
            r="9"
            fill="none"
            stroke-width="2.2"
            stroke-linecap="round"
          />
        </svg>
        <span class="mpt-loading-text">{{ $tp('加载中...') }}</span>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, nextTick, onBeforeUpdate, ref, watch } from 'vue'

const props = defineProps({
  paged: Boolean,
  rows: {
    type: Array,
    default: () => []
  },
  selectedIds: {
    type: Array,
    default: () => []
  },
  loading: {
    type: Boolean,
    default: false
  },
  single: {
    type: Boolean,
    default: false
  },
  compact: {
    type: Boolean,
    default: false
  }
})

const emit = defineEmits(['toggle'])

const keyword = ref('')
const onlySelected = ref(false)
const activeIndex = ref(0)
const scrollWrapRef = ref(null)
const rowRefs = ref([])

onBeforeUpdate(() => {
  rowRefs.value = []
})

function setRowRef(index, el) {
  if (el) {
    rowRefs.value[index] = el
  }
}

function normalizeId(value) {
  return value === null || value === undefined ? '' : String(value)
}

const safeRows = computed(() => (Array.isArray(props.rows) ? props.rows : []))

const selectedIdSet = computed(() => {
  const set = new Set()
  if (!Array.isArray(props.selectedIds)) return set
  for (const id of props.selectedIds) {
    const normalized = normalizeId(id)
    if (normalized) {
      set.add(normalized)
    }
  }
  return set
})

const selectedCount = computed(() => selectedIdSet.value.size)

const hasVersion = computed(() =>
  safeRows.value.some(
    (row) => Boolean(row && typeof row.version === 'string' && row.version.trim())
  )
)

const hasCategory = computed(() =>
  safeRows.value.some(
    (row) => Boolean(row && typeof row.category === 'string' && row.category.trim())
  )
)

const hasConfigured = computed(() =>
  safeRows.value.some(
    (row) => Boolean(row && typeof row.configured === 'string' && row.configured.trim())
  )
)

const normalizedTokens = computed(() =>
  keyword.value
    .trim()
    .toLowerCase()
    .split(/\s+/)
    .filter(Boolean)
)

const isFiltered = computed(
  () => onlySelected.value || normalizedTokens.value.length > 0
)

function isSelected(row) {
  if (!row) return false
  return selectedIdSet.value.has(normalizeId(row.id))
}

function matchesKeyword(row, tokens) {
  if (!tokens.length) return true
  const haystack = [
    row.name,
    row.version,
    row.category,
    row.meta,
    row.configured,
    row.reason
  ]
    .filter((item) => item !== null && item !== undefined && item !== '')
    .join(' ')
    .toLowerCase()

  return tokens.every((token) => haystack.includes(token))
}

const filteredRows = computed(() => {
  const tokens = normalizedTokens.value
  const filterSelected = onlySelected.value

  return safeRows.value.filter((row) => {
    if (!row) return false
    if (filterSelected && !isSelected(row)) return false
    return matchesKeyword(row, tokens)
  })
})

watch(
  () => filteredRows.value.length,
  (len) => {
    if (len <= 0) {
      activeIndex.value = 0
      return
    }
    if (activeIndex.value >= len) {
      activeIndex.value = len - 1
    } else if (activeIndex.value < 0) {
      activeIndex.value = 0
    }
  }
)

function getStatusToneClass(configured) {
  const text = String(configured || '').trim().toLowerCase()
  if (!text) return ''
  if (
    text.startsWith('未') ||
    text.startsWith('待') ||
    text.startsWith('无') ||
    text.includes('unconfigured') ||
    text.includes('pending') ||
    text.includes('not ')
  ) {
    return 'is-neutral'
  }
  return 'is-ready'
}

function hasTextSelectionInside(containerEl) {
  if (typeof window === 'undefined' || !window.getSelection) return false
  const selection = window.getSelection()
  if (!selection || selection.isCollapsed || !selection.toString().trim()) {
    return false
  }
  return Boolean(
    containerEl && selection.anchorNode && containerEl.contains(selection.anchorNode)
  )
}

function onToggleRow(row, index) {
  activeIndex.value = index
  if (!row || row.disabled) return
  emit('toggle', row)
}

function onRowClick(event, row, index) {
  if (event.target?.closest?.('.mpt-col-actions')) return
  if (hasTextSelectionInside(event.currentTarget)) return
  onToggleRow(row, index)
}

function focusRowAt(index) {
  const total = filteredRows.value.length
  if (total <= 0) return
  const clamped = Math.max(0, Math.min(index, total - 1))
  activeIndex.value = clamped
  nextTick(() => {
    const el = rowRefs.value[clamped]
    if (el && typeof el.focus === 'function') {
      el.focus({ preventScroll: true })
      el.scrollIntoView({ block: 'nearest' })
    }
  })
}

function focusFirstRow() {
  if (filteredRows.value.length > 0) {
    focusRowAt(0)
  }
}

function onRowKeydown(event, row, index) {
  if (event.target !== event.currentTarget) return

  switch (event.key) {
    case 'ArrowDown':
      event.preventDefault()
      focusRowAt(index + 1)
      break
    case 'ArrowUp':
      event.preventDefault()
      focusRowAt(index - 1)
      break
    case 'Home':
      event.preventDefault()
      focusRowAt(0)
      break
    case 'End':
      event.preventDefault()
      focusRowAt(filteredRows.value.length - 1)
      break
    case ' ':
    case 'Enter':
      event.preventDefault()
      onToggleRow(row, index)
      break
    default:
      break
  }
}

function onSearchEsc(event) {
  if (keyword.value) {
    event.stopPropagation()
    keyword.value = ''
  }
}

function toggleOnlySelected() {
  onlySelected.value = !onlySelected.value
}

function clearKeyword() {
  keyword.value = ''
}

function resetFilters() {
  keyword.value = ''
  onlySelected.value = false
}
</script>

<style scoped>
.model-pick-table {
  display: flex;
  flex-direction: column;
  width: 100%;
  min-width: 0;
  min-height: 0;
  background-color: var(--el-bg-color, #ffffff);
  border: 1px solid var(--el-border-color-light, #e4e7ed);
  border-radius: var(--el-border-radius-base, 6px);
  color: var(--el-text-color-primary, #303133);
  font-family: var(--el-font-family, inherit);
  font-size: 13px;
  line-height: 1.4;
  overflow: hidden;
  box-sizing: border-box;
  container-type: inline-size;
  container-name: mpt;
}

.model-pick-table *,
.model-pick-table *::before,
.model-pick-table *::after {
  box-sizing: border-box;
}

/* Toolbar */
.mpt-toolbar {
  flex: 0 0 auto;
  display: grid;
  grid-template-columns: auto minmax(140px, 1fr) auto;
  grid-template-areas: 'title search filter';
  align-items: center;
  gap: 8px;
  padding: 8px 10px;
  background-color: var(--el-bg-color, #ffffff);
  border-bottom: 1px solid var(--el-border-color-lighter, #ebeef5);
}

.model-pick-table.is-compact .mpt-toolbar {
  padding: 6px 8px;
  gap: 6px;
}

.mpt-title-group {
  grid-area: title;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.mpt-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--el-text-color-primary, #303133);
  white-space: nowrap;
  letter-spacing: -0.01em;
}

.model-pick-table.is-compact .mpt-title {
  font-size: 12px;
}

.mpt-selected-badge {
  display: inline-flex;
  align-items: center;
  gap: 3px;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  background-color: var(--el-fill-color-light, #f5f7fa);
  border: 1px solid var(--el-border-color-lighter, #ebeef5);
  color: var(--el-text-color-secondary, #909399);
  font-size: 11px;
  line-height: 1;
  white-space: nowrap;
  transition: background-color 0.15s ease, border-color 0.15s ease, color 0.15s ease;
}

.mpt-selected-badge.is-active {
  background-color: var(--el-color-primary-light-9, #ecf5ff);
  border-color: var(--el-color-primary-light-7, #c6e2ff);
  color: var(--el-color-primary, #409eff);
}

.mpt-selected-num {
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.mpt-search-wrap {
  grid-area: search;
  justify-self: end;
  width: 100%;
  max-width: 248px;
  min-width: 0;
}

.mpt-search-input {
  width: 100%;
}

.mpt-search-input :deep(.el-input__wrapper) {
  min-height: 26px;
  padding: 0 8px;
  border-radius: var(--el-border-radius-base, 4px);
  background-color: var(--el-fill-color-lighter, #fafafa);
  box-shadow: 0 0 0 1px var(--el-border-color-light, #e4e7ed) inset;
  transition: background-color 0.15s ease, box-shadow 0.15s ease;
}

.mpt-search-input :deep(.el-input__wrapper:hover) {
  background-color: var(--el-bg-color, #ffffff);
  box-shadow: 0 0 0 1px var(--el-border-color, #dcdfe6) inset;
}

.mpt-search-input :deep(.el-input__wrapper.is-focus) {
  background-color: var(--el-bg-color, #ffffff);
  box-shadow: 0 0 0 1px var(--el-color-primary, #409eff) inset;
}

.mpt-search-input :deep(.el-input__inner) {
  height: 24px;
  line-height: 24px;
  font-size: 12px;
  color: var(--el-text-color-primary, #303133);
}

.mpt-search-input :deep(.el-input__inner::placeholder) {
  color: var(--el-text-color-placeholder, #a8abb2);
}

.model-pick-table.is-compact .mpt-search-input :deep(.el-input__wrapper) {
  min-height: 24px;
  padding: 0 7px;
}

.model-pick-table.is-compact .mpt-search-input :deep(.el-input__inner) {
  height: 22px;
  line-height: 22px;
}

.mpt-search-icon {
  width: 13px;
  height: 13px;
  color: var(--el-text-color-placeholder, #a8abb2);
  flex-shrink: 0;
}

.mpt-match-count {
  font-size: 11px;
  color: var(--el-text-color-secondary, #909399);
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
  padding-left: 2px;
}

.mpt-filter-btn {
  grid-area: filter;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 5px;
  height: 26px;
  padding: 0 9px;
  border-radius: var(--el-border-radius-base, 4px);
  border: 1px solid var(--el-border-color, #dcdfe6);
  background-color: var(--el-bg-color, #ffffff);
  color: var(--el-text-color-regular, #606266);
  font-size: 12px;
  line-height: 1;
  white-space: nowrap;
  cursor: pointer;
  transition: background-color 0.15s ease, border-color 0.15s ease, color 0.15s ease;
}

.model-pick-table.is-compact .mpt-filter-btn {
  height: 24px;
  padding: 0 8px;
  font-size: 11px;
}

.mpt-filter-btn:hover {
  border-color: var(--el-color-primary-light-5, #a0cfff);
  color: var(--el-color-primary, #409eff);
  background-color: var(--el-color-primary-light-9, #ecf5ff);
}

.mpt-filter-btn:focus-visible {
  outline: 2px solid var(--el-color-primary, #409eff);
  outline-offset: 1px;
}

.mpt-filter-btn.is-active {
  background-color: var(--el-color-primary-light-9, #ecf5ff);
  border-color: var(--el-color-primary-light-5, #a0cfff);
  color: var(--el-color-primary, #409eff);
  font-weight: 500;
}

.mpt-filter-dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background-color: var(--el-border-color-darker, #cdd0d6);
  flex-shrink: 0;
  transition: background-color 0.15s ease;
}

.mpt-filter-btn.is-active .mpt-filter-dot {
  background-color: var(--el-color-primary, #409eff);
}

/* Body & Scroll Container */
.mpt-body-shell {
  position: relative;
  flex: 1 1 auto;
  min-height: 0;
  display: flex;
  flex-direction: column;
}

.mpt-table-wrap {
  flex: 1 1 auto;
  min-height: 0;
  max-height: var(--model-list-height, 260px);
  overflow: auto;
  overscroll-behavior: contain;
  background-color: var(--el-bg-color, #ffffff);
  scrollbar-width: thin;
  scrollbar-color: var(--el-border-color-darker, #cdd0d6) transparent;
}

.model-pick-table.is-compact .mpt-table-wrap {
  max-height: var(--model-list-height, 200px);
}

.mpt-table-wrap::-webkit-scrollbar {
  width: 6px;
  height: 6px;
}

.mpt-table-wrap::-webkit-scrollbar-track {
  background: transparent;
}

.mpt-table-wrap::-webkit-scrollbar-thumb {
  background-color: var(--el-border-color, #dcdfe6);
  border-radius: 999px;
}

.mpt-table-wrap::-webkit-scrollbar-thumb:hover {
  background-color: var(--el-text-color-placeholder, #a8abb2);
}

/* Real Data Table */
.mpt-table {
  width: 100%;
  border-collapse: separate;
  border-spacing: 0;
  table-layout: fixed;
}

.mpt-table thead th {
  position: sticky;
  top: 0;
  z-index: 2;
  height: 30px;
  padding: 0 8px;
  background-color: var(--el-fill-color-lighter, #f8fafc);
  border-bottom: 1px solid var(--el-border-color-light, #e4e7ed);
  color: var(--el-text-color-secondary, #909399);
  font-size: 11px;
  font-weight: 500;
  text-align: left;
  white-space: nowrap;
  user-select: none;
}

.model-pick-table.is-compact .mpt-table thead th {
  height: 26px;
  padding: 0 6px;
}

.mpt-table tbody td {
  padding: 7px 8px;
  border-bottom: 1px solid var(--el-border-color-lighter, #ebeef5);
  vertical-align: middle;
  transition: background-color 0.12s ease, border-color 0.12s ease;
}

.model-pick-table.is-compact .mpt-table tbody td {
  padding: 5px 6px;
}

.mpt-table tbody tr:last-child td {
  border-bottom: none;
}

/* Column Widths (full-width model name absorbs all remaining space) */
.mpt-col-check {
  width: 36px;
  text-align: center !important;
  padding-left: 8px !important;
  padding-right: 4px !important;
}

.model-pick-table.is-compact .mpt-col-check {
  width: 32px;
  padding-left: 6px !important;
  padding-right: 2px !important;
}

.mpt-col-name {
  width: auto;
}

.mpt-col-version {
  width: 76px;
}

.mpt-col-category {
  width: 96px;
}

.mpt-col-status {
  width: 92px;
}

.mpt-col-status.is-last {
  text-align: right !important;
  padding-right: 10px !important;
}

.mpt-col-actions {
  width: var(--model-actions-width, 76px);
  text-align: right !important;
}

/* Row States */
.mpt-row {
  cursor: pointer;
  scroll-margin-top: 32px;
  background-color: var(--el-bg-color, #ffffff);
  outline: none;
}

.model-pick-table.is-compact .mpt-row {
  scroll-margin-top: 28px;
}

.mpt-row:hover:not(.is-disabled) td {
  background-color: var(--el-fill-color-light, #f5f7fa);
}

.mpt-row.is-selected td {
  background-color: var(--el-color-primary-light-9, #ecf5ff);
  border-bottom-color: var(--el-color-primary-light-8, #d9ecff);
}

.mpt-row.is-selected td:first-child {
  box-shadow: inset 2px 0 0 var(--el-color-primary, #409eff);
}

.mpt-row.is-selected:hover:not(.is-disabled) td {
  background-color: var(--el-color-primary-light-8, #d9ecff);
}

.mpt-row:focus-visible td {
  background-color: var(--el-color-primary-light-9, #ecf5ff);
}

.mpt-row:focus-visible {
  outline: 2px solid var(--el-color-primary, #409eff);
  outline-offset: -2px;
}

.mpt-row.is-disabled {
  cursor: not-allowed;
}

.mpt-row.is-disabled td {
  color: var(--el-text-color-disabled, #c0c4cc);
  background-color: var(--el-fill-color-blank, #ffffff);
}

.mpt-row.is-disabled.is-selected td {
  background-color: var(--el-fill-color-lighter, #f5f7fa);
  box-shadow: none;
}

/* Selection Indicator */
.mpt-check-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 15px;
  height: 15px;
  padding: 0;
  border-radius: 4px;
  border: 1.5px solid var(--el-border-color-darker, #cdd0d6);
  background-color: var(--el-bg-color, #ffffff);
  color: #ffffff;
  vertical-align: middle;
  cursor: pointer;
  transition: background-color 0.14s ease, border-color 0.14s ease;
}

.mpt-check-btn.is-radio {
  border-radius: 50%;
}

.mpt-row:hover:not(.is-disabled) .mpt-check-btn:not(.is-checked) {
  border-color: var(--el-color-primary, #409eff);
}

.mpt-check-btn.is-checked {
  background-color: var(--el-color-primary, #409eff);
  border-color: var(--el-color-primary, #409eff);
}

.mpt-check-btn.is-disabled {
  cursor: not-allowed;
  background-color: var(--el-fill-color-light, #f5f7fa);
  border-color: var(--el-border-color-light, #e4e7ed);
}

.mpt-check-btn.is-disabled.is-checked {
  background-color: var(--el-color-primary-light-5, #a0cfff);
  border-color: var(--el-color-primary-light-5, #a0cfff);
}

.mpt-check-svg {
  width: 10px;
  height: 10px;
  display: block;
}

.mpt-radio-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  background-color: #ffffff;
  display: block;
}

/* Model Name Cell */
.mpt-name-cell {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.mpt-name-main {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.mpt-name-text {
  flex: 1 1 auto;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  font-weight: 500;
  color: var(--el-text-color-primary, #303133);
}

.model-pick-table.is-compact .mpt-name-text {
  font-size: 12px;
}

.mpt-row.is-selected:not(.is-disabled) .mpt-name-text {
  color: var(--el-color-primary-dark-2, #337ecc);
}

.mpt-row.is-disabled .mpt-name-text {
  color: var(--el-text-color-disabled, #c0c4cc);
  font-weight: 400;
}

.mpt-name-sub {
  display: flex;
  align-items: center;
  gap: 4px;
  min-width: 0;
  margin-top: 2px;
  font-size: 11px;
  line-height: 1.3;
}

.mpt-meta-text,
.mpt-reason-text {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.mpt-meta-text {
  color: var(--el-text-color-secondary, #909399);
}

.mpt-sub-sep {
  flex: 0 0 auto;
  color: var(--el-text-color-placeholder, #a8abb2);
}

.mpt-reason-text {
  color: var(--el-text-color-secondary, #909399);
}

.mpt-reason-text.is-disabled-reason {
  color: var(--el-color-warning-dark-2, #b88230);
}

/* Secondary Cells */
.mpt-cell-text {
  display: block;
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 12px;
  color: var(--el-text-color-regular, #606266);
}

.mpt-version-text {
  font-variant-numeric: tabular-nums;
  color: var(--el-text-color-secondary, #909399);
}

.mpt-row.is-disabled .mpt-cell-text,
.mpt-row.is-disabled .mpt-meta-text {
  color: var(--el-text-color-disabled, #c0c4cc);
}

.mpt-muted {
  color: var(--el-text-color-placeholder, #c0c4cc);
  font-size: 12px;
}

/* Soft Status Badge */
.mpt-status-pill {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  max-width: 100%;
  height: 20px;
  padding: 0 7px;
  border-radius: 999px;
  border: none;
  background-color: #f1f5f9;
  color: #64748b;
  font-size: 11px;
  font-weight: 500;
  line-height: 1;
  vertical-align: middle;
}

.mpt-status-pill.is-ready {
  background-color: #ecfdf5;
  color: #059669;
}

.mpt-status-pill.is-neutral {
  background-color: #f1f5f9;
  color: #64748b;
}

.mpt-row.is-disabled .mpt-status-pill {
  opacity: 0.65;
}

.mpt-status-dot {
  width: 5px;
  height: 5px;
  border-radius: 50%;
  flex-shrink: 0;
  background-color: currentColor;
}

.mpt-status-text {
  min-width: 0;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

/* Optional Actions Slot */
.mpt-actions-cell {
  display: inline-flex;
  align-items: center;
  justify-content: flex-end;
  gap: 4px;
  max-width: 100%;
}

/* Empty & Loading States */
.mpt-empty {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 6px;
  padding: 24px 12px;
  text-align: center;
}

.model-pick-table.is-compact .mpt-empty {
  padding: 18px 10px;
}

.mpt-empty-text {
  font-size: 12px;
  color: var(--el-text-color-secondary, #909399);
}

.mpt-empty-actions {
  display: inline-flex;
  align-items: center;
  gap: 10px;
}

.mpt-link-btn {
  padding: 0;
  border: none;
  background: transparent;
  color: var(--el-color-primary, #409eff);
  font-size: 12px;
  line-height: 1.4;
  cursor: pointer;
}

.mpt-link-btn:hover {
  color: var(--el-color-primary-dark-2, #337ecc);
  text-decoration: underline;
}

.mpt-link-btn:focus-visible {
  outline: 2px solid var(--el-color-primary, #409eff);
  outline-offset: 2px;
  border-radius: 2px;
}

.mpt-empty-placeholder {
  height: 84px;
}

.mpt-loading-mask {
  position: absolute;
  inset: 0;
  z-index: 4;
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 7px;
  background-color: rgba(255, 255, 255, 0.78);
  backdrop-filter: blur(1px);
}

.mpt-spinner {
  width: 16px;
  height: 16px;
  animation: mpt-spin 0.85s linear infinite;
}

.mpt-spinner-track {
  stroke: var(--el-color-primary-light-8, #d9ecff);
}

.mpt-spinner-arc {
  stroke: var(--el-color-primary, #409eff);
  stroke-dasharray: 28 56;
}

.mpt-loading-text {
  font-size: 12px;
  color: var(--el-text-color-secondary, #909399);
}

@keyframes mpt-spin {
  to {
    transform: rotate(360deg);
  }
}

/* Container Responsive: 410-539px inline right panel */
@container mpt (max-width: 539px) {
  .mpt-toolbar {
    grid-template-columns: minmax(0, 1fr) auto;
    grid-template-areas:
      'title filter'
      'search search';
    row-gap: 6px;
    column-gap: 8px;
    padding: 7px 9px;
  }

  .model-pick-table.is-compact .mpt-toolbar {
    padding: 6px 8px;
    row-gap: 5px;
  }

  .mpt-search-wrap {
    max-width: none;
    justify-self: stretch;
  }

  .mpt-col-version {
    width: 48px;
  }

  .mpt-col-category {
    width: 72px;
  }

  .mpt-col-status {
    width: 86px;
  }

  .mpt-col-actions {
    width: var(--model-actions-width, 64px);
  }
}

/* Ultra-tight 410-449px safeguard */
@container mpt (max-width: 449px) {
  .mpt-table thead th,
  .mpt-table tbody td {
    padding-left: 6px;
    padding-right: 6px;
  }

  .mpt-col-check {
    width: 30px;
    padding-left: 5px !important;
    padding-right: 2px !important;
  }

  .mpt-col-version {
    width: 44px;
  }

  .mpt-col-category {
    width: 66px;
  }

  .mpt-col-status {
    width: 82px;
  }

  .mpt-col-actions {
    width: var(--model-actions-width, 58px);
  }
}

/* Short viewport height (e.g., 1366x768) */
@media (max-height: 800px) {
  .mpt-table-wrap {
    max-height: var(--model-list-height, 208px);
  }

  .model-pick-table.is-compact .mpt-table-wrap {
    max-height: var(--model-list-height, 176px);
  }

  .mpt-table tbody td {
    padding-top: 5px;
    padding-bottom: 5px;
  }
}
</style>
