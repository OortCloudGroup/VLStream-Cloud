<template>
  <section v-loading="loading">
    <div class="source-heading"><div><h3>{{ $tp('数据来源') }}</h3><p>{{ $tp('配置外部 S3 对象存储或公开文件下载地址，导入的数据统一保存到当前存储中。') }}</p></div><el-button type="primary" @click="edit()">{{ $tp('添加数据来源') }}</el-button></div>
    <div class="source-search"><el-input v-model="query.keyword" clearable :placeholder="$tp('搜索来源名称')" @keyup.enter="search" @clear="search" /><el-button @click="search">{{ $tp('搜索') }}</el-button></div>
    <el-table :data="rows" :empty-text="$tp('暂无数据来源，可添加外部 S3 或公开数据集链接')">
      <el-table-column prop="name" :label="$tp('来源名称')" min-width="150" /><el-table-column :label="$tp('类型')" width="140"><template #default="{ row }">{{ row.sourceType === 's3' ? $tp('S3 对象存储') : $tp('公开文件链接') }}</template></el-table-column>
      <el-table-column prop="endpoint" :label="$tp('地址')" min-width="230" show-overflow-tooltip /><el-table-column prop="bucketName" label="Bucket" width="130" /><el-table-column prop="keyPrefix" label="Prefix" width="140" show-overflow-tooltip />
      <el-table-column :label="$tp('操作')" width="225"><template #default="{ row }"><el-button link type="primary" @click="emit('use-source', row)">{{ $tp('导入') }}</el-button><el-button v-if="row.sourceType === 's3'" link @click="check(row)">{{ $tp('测试连接') }}</el-button><el-button link @click="edit(row)">{{ $tp('编辑') }}</el-button><el-button link type="danger" @click="remove(row)">{{ $tp('删除') }}</el-button></template></el-table-column>
    </el-table>
    <el-pagination v-model:current-page="query.page" :page-size="20" :total="total" layout="total, prev, pager, next" @current-change="load" />
    <DatasetImportHistory />
    <DatasetSourceEditor v-if="editing" :row="editing" @saved="load" @close="editing = null" />
  </section>
</template>
<script setup>
import { translatePhrase as uiText } from '@/i18n'

import { onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { listDatasetSources, deleteDatasetSource, browseDatasetSource } from '@/api/datasetImport'
import DatasetImportHistory from './DatasetImportHistory.vue'
import DatasetSourceEditor from './DatasetSourceEditor.vue'
const emit = defineEmits(['use-source'])
const loading = ref(false), rows = ref([]), total = ref(0), editing = ref(null), query = reactive({ keyword: '', page: 1 })
const load = async () => { loading.value = true; try { const result = await listDatasetSources(query); rows.value = result.records; total.value = result.total } catch (error) { ElMessage.error(error.message) } finally { loading.value = false } }
const search = () => { query.page = 1; load() }
const edit = (row = {}) => { editing.value = row }
const check = async row => { try { const result = await browseDatasetSource(row.id, row.keyPrefix); ElMessage.success(uiText('连接成功，本页读取到 {value0} 个对象', { value0: result.files.length })) } catch (error) { ElMessage.error(error.message) } }
const remove = async row => { try { await ElMessageBox.confirm(uiText('删除来源“{value0}”？已导入的数据保留。', { value0: row.name }), uiText('删除数据来源')); await deleteDatasetSource(row.id); await load() } catch (error) { if (error !== 'cancel' && error !== 'close') ElMessage.error(error.message) } }
onMounted(load)
</script>
<style scoped>
.source-heading { display: flex; justify-content: space-between; align-items: center; gap: 20px; margin-bottom: 18px; } h3 { margin: 8px 0; font-size: 17px; } p { color: #909399; font-size: 13px; line-height: 1.8; } .source-search { display: flex; gap: 10px; margin-bottom: 20px; } .source-search .el-input { width: 260px; } .el-pagination { margin-top: 16px; justify-content: flex-end; }
</style>
