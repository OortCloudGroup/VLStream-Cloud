<template>
    <div v-loading="loading" class="cloud-ai-evidence-detail">
        <el-alert v-if="error" :title="error" type="error" :closable="false"><el-button link type="primary" @click="load">{{ $tp("重新加载") }}</el-button></el-alert>
        <template v-if="event"><div class="cloud-ai-inline" style="margin-bottom:20px"><el-tag>{{ cloudEventTitle(event, currentLocale, detectionClassLabel, translatePhrase) }}</el-tag><span>{{ event.detail.cameraName }} · {{ event.detail.modelName }}</span><span class="cloud-ai-secondary">{{ formatTime(event.detected_at, currentLocale) }}</span></div>
            <div class="cloud-ai-evidence" :class="{ 'cloud-ai-evidence--single': event.detail.source === 'CLOUD_VISION' }"><figure v-for="(label, role) in (event.detail.source === 'CLOUD_VISION' ? { original: '原始画面' } : { annotated: '算法标框', original: '原始画面' })" :key="role"><el-image v-if="event.media[role]" :src="event.media[role]" :preview-src-list="[event.media[role]]" fit="contain" style="width:100%;aspect-ratio:16/9;background:#152033;border-radius:6px"><template #error><span class="cloud-ai-help">{{ $tp("图片暂不可用，请刷新") }}</span></template></el-image><el-empty v-else :description="$tp('{label}暂不可用', { label: $tp(label) })" :image-size="55" /><figcaption>{{ $tp(label) }}</figcaption></figure></div>
            <section class="cloud-ai-section"><h3>{{ $tp("告警录像") }} <el-tag size="small" :type="event.media_state === 'READY' ? 'success' : event.media_state === 'FAILED' ? 'danger' : 'warning'">{{ $tp(mediaLabels[event.media_state] || event.media_state) }}</el-tag></h3><video v-if="event.media.video" :key="event.media.video" class="cloud-ai-video" :src="event.media.video" controls preload="metadata" playsinline @error="videoError = true" /><p v-if="videoError" class="cloud-ai-error">{{ $tp("视频暂无法播放，请刷新证据或检查存储服务。") }}</p><p v-if="event.media_state === 'PENDING'" class="cloud-ai-note">{{ $tp("正在生成告警后的视频，完成后会补齐到这条事件。") }}<el-button link type="primary" @click="load">{{ $tp("刷新证据") }}</el-button></p><p v-else-if="event.media_state === 'FAILED'" class="cloud-ai-error">{{ translateUiMessage(event.detail.mediaError || '录像生成失败，截图与检测结果已保留。') }}</p><p v-else-if="event.detail.source !== 'CLOUD_VISION'" class="cloud-ai-help">{{ $tp("请求前") }} {{ event.detail.requestedPreSeconds }} {{ $tp("秒 / 后") }} {{ event.detail.requestedPostSeconds }} {{ $tp("秒；实际前") }} {{ Number(event.detail.actualPreSeconds || 0).toFixed(1) }} {{ $tp("秒 / 后") }} {{ Number(event.detail.actualPostSeconds || 0).toFixed(1) }} {{ $tp("秒。") }}{{ event.media_state === 'PARTIAL' ? $tp('启动时间或视频中断导致片段不完整。') : '' }}</p></section>
            <section v-if="event.detail.source === 'CLOUD_VISION'" class="cloud-ai-section">
                <h3>{{ $tp('告警条件') }}</h3>
                <p data-i18n-ignore>{{ event.detail.condition }}</p>
                <p data-i18n-ignore>{{ event.detail.reason }} · {{ (event.detail.confidence * 100).toFixed(1) }}%</p>
            </section>
            <section v-else class="cloud-ai-section">
                <p v-if="event.detail.observation" class="cloud-ai-help">
                  {{ event.detail.observation.zoneName }} · {{ $tp(event.detail.observation.mode === 'absence' ? '连续无人' : '画面持续变化') }}
                  {{ (event.detail.observation.durationMs / 1000).toFixed(1) }} {{ $tp('秒') }}
                </p>
                <h3 v-else>{{ $tp('检测目标') }}</h3>
                <el-table v-if="!event.detail.observation" :data="event.detail.detections || []" max-height="250">
                    <el-table-column :label="$tp('类别')">
                        <template #default="{ row }">{{ detectionClassLabel(event.detail.labels?.[row.classId], currentLocale) ?? row.classId }}</template>
                    </el-table-column>
                    <el-table-column v-if="event.detail.detections?.some(item => item.zoneName)" :label="$tp('告警区域')" min-width="140">
                        <template #default="{ row }"><span data-i18n-ignore>{{ row.zoneName || '—' }}</span></template>
                    </el-table-column>
                    <el-table-column :label="$tp('置信度')">
                        <template #default="{ row }">{{ (row.confidence * 100).toFixed(1) }}%</template>
                    </el-table-column>
                    <el-table-column :label="$tp('目标位置')" min-width="175">
                        <template #default="{ row }">{{ row.box?.join(', ') }}</template>
                    </el-table-column>
                </el-table>
            </section>
            <p class="cloud-ai-help">{{ $tp("事件编号：") }}{{ event.eventId }}
              <template v-if="event.reviewPending"> · {{ $tp('大模型复核') }} · {{ $tp(reviewStatus(event.reviewStatus)) }}</template>
              <template v-else>{{ $tp("· 与主动安全共用事件及处置状态。") }}</template>
            </p>
        </template>
    </div>
</template>
<script setup>
import { currentLocale, translatePhrase, translateUiMessage } from '@/i18n'
import { detectionClassLabel } from '@/i18n/detectionClasses'
import { ref, watch, onUnmounted } from 'vue'
import { cloudError } from '@/api/cloudAi'
import { cloudDevice } from '@/api/cloudDevice'
import { cloudEventTitle } from './cloudEventDisplay.mjs'
import { formatTime } from './presentation'
import { reviewStatus } from './cloudReview.mjs'
import './cloud-ai.css'
const props = defineProps({ eventId: { type: [String, Number], required: true } })
const event = ref(null), error = ref(''), loading = ref(false), videoError = ref(false)
const mediaLabels = { PENDING: '生成中', READY: '完整片段', PARTIAL: '部分片段', FAILED: '录像失败' }
let generation = 0
async function load() { const request = ++generation; loading.value = true; error.value = ''; videoError.value = false; try { const data = await cloudDevice.event(props.eventId); if (request === generation) event.value = data } catch (failure) { if (request === generation) error.value = cloudError(failure) } finally { if (request === generation) loading.value = false } }
watch(() => props.eventId, () => { event.value = null; load() }, { immediate: true })
onUnmounted(() => generation++)
</script>
