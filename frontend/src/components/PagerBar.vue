<!-- Responsibility: previous / next for paged tables. -->
<script setup lang="ts">
import { computed } from 'vue'
import { int } from '../format'

// Pages are passed whole (v-bind); their rows must not end up as an HTML attribute.
defineOptions({ inheritAttrs: false })

const props = defineProps<{ page: number; size: number; total: number }>()
defineEmits<{ go: [page: number] }>()
const first = computed(() => props.page * props.size + 1)
const last = computed(() => Math.min(props.total, (props.page + 1) * props.size))
</script>

<template>
  <nav class="pager" aria-label="Pages">
    <span class="muted small">{{ int(first) }}–{{ int(last) }} of {{ int(total) }}</span>
    <button class="compact" :disabled="page === 0" @click="$emit('go', page - 1)">Previous</button>
    <button class="compact" :disabled="last >= total" @click="$emit('go', page + 1)">Next</button>
  </nav>
</template>

<style scoped>
.pager { display: flex; gap: 8px; align-items: center; justify-content: flex-end; margin-top: 12px; }
</style>
