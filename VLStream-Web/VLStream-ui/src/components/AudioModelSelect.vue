<template>
  <el-form-item :label="$tp('算法模型')" required>
    <el-select v-model="modelId" filterable :loading="loading" :disabled="!models.length" :placeholder="$tp('请选择模型')">
      <el-option v-for="model in models" :key="model.id" :value="String(model.id)" :disabled="!model.ready"
        :label="[model.modelName, model.version, model.modelFormat].filter(Boolean).join(' · ')" />
    </el-select>
    <span v-if="!loading && !models.length" class="model-hint">{{ $tp('请在「算法模型」中导入对应的音频模型。') }}</span>
    <span v-else-if="!loading && !models.some(model => model.ready)" class="model-hint">{{ $tp('模型未就绪') }}</span>
  </el-form-item>
</template>

<script setup>
const modelId = defineModel(String)
defineProps({ models: { type: Array, required: true }, loading: Boolean })
</script>

<style scoped>
.model-hint { color: var(--el-text-color-secondary); font-size: 13px; line-height: 1.6; margin-top: 5px; }
</style>
