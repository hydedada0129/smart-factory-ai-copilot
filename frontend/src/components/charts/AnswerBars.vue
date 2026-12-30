<!-- Responsibility: an answer with one number per name, as labeled bars in the order of the answer. -->
<script setup lang="ts">
import { computed } from 'vue'
import type { Cell } from '../../api/ai'
import { axisText, cellText } from '../../cells'

const props = defineProps<{ items: { label: Cell; value: number | null }[]; valueTitle: string }>()
const max = computed(() => Math.max(...props.items.map((it) => it.value ?? 0)) || 1)
</script>

<template>
  <div>
    <p class="muted small">{{ valueTitle }}</p>
    <ul>
      <li v-for="it in items" :key="String(it.label)" :title="`${cellText(it.label)}: ${cellText(it.value)}`">
        <span class="name">{{ axisText(it.label) }}</span>
        <span class="track"><span v-if="it.value" class="bar" :style="{ width: `${(it.value / max) * 100}%` }"></span><b>{{ cellText(it.value) }}</b></span>
      </li>
    </ul>
  </div>
</template>

<style scoped>
ul { list-style: none; margin: 6px 0 0; padding: 0; display: grid; grid-template-columns: fit-content(40%) 1fr; gap: 4px 10px; }
li { display: grid; grid-template-columns: subgrid; grid-column: 1 / -1; align-items: center; padding: 4px 0; }
.name { overflow-wrap: anywhere; }
.track { display: flex; align-items: center; gap: 8px; padding-right: 56px; min-width: 0; }
.bar { height: 18px; min-width: 4px; background: var(--series-1); border-radius: 0 4px 4px 0; }
li:hover .bar { opacity: 0.75; }
b { font-weight: 600; font-size: 13px; white-space: nowrap; }
</style>
