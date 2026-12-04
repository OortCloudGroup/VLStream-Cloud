<template>
    <div class="reply-text">
        <p v-for="(part,index) in parts" :key="index">{{ part.text }}</p>
        <details v-if="parts.some(part=>part.original)" class="reply-details">
            <summary>{{ tp('查看原始回复与编号') }}</summary>
            <p v-for="(part,index) in parts.filter(item=>item.original)" :key="index">{{ part.original }}</p>
        </details>
    </div>
</template>
<script setup>
import {computed} from 'vue'
import {readableReply,wantsIdentifiers} from '@/utils/assistantReplyPresentation.mjs'
const props=defineProps({lines:{type:Array,required:true},question:String,confirmation:Boolean,tp:{type:Function,required:true}})
const parts=computed(()=>props.lines.map(line=>readableReply(line,{question:props.question,explicit:wantsIdentifiers(props.question),showDigests:/sha[- ]?256|摘要|哈希|散列|校验值/i.test(props.question || ''),confirmation:props.confirmation})))
</script>
<style scoped>
.reply-text p {white-space:pre-wrap;overflow-wrap:anywhere;margin:0}
.reply-text p + p {margin-top:8px}
.reply-details {margin-top:6px;color:var(--el-text-color-secondary,#536277);font-size:12px}
.reply-details summary {cursor:pointer;width:fit-content}
.reply-details[open] p {margin-top:6px;user-select:text}
</style>
