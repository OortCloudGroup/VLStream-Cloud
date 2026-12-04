<template>
    <span class="vls-assistant-pearl" :data-state="state" aria-hidden="true">
        <span class="vls-pearl-field">
            <span class="vls-pearl-layer vls-pearl-layer--a" />
            <span class="vls-pearl-layer vls-pearl-layer--b" />
            <span class="vls-pearl-layer vls-pearl-layer--c" />
        </span>
        <span class="vls-pearl-sheen" />
    </span>
</template>

<script setup>
defineProps({
    state: { type: String, default: 'idle' },
})
</script>
