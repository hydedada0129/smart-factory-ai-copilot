<!-- Responsibility: shows a status or severity as symbol plus word, so color is never the only signal. -->
<script setup lang="ts">
import { computed } from 'vue'
import { words } from '../format'

const props = defineProps<{ value: string | null }>()

const LOOKS: Record<string, [tone: string, symbol: string]> = {
  RUNNING: ['good', '▶'], IDLE: ['neutral', '⏸'], DOWN: ['critical', '✕'], MAINTENANCE: ['warning', '⚒'],
  RAISED: ['critical', '!'], ACKNOWLEDGED: ['warning', '◐'], CLEARED: ['good', '✓'],
  CRITICAL: ['critical', '▲'], WARNING: ['warning', '△'],
  COMPLETED: ['good', '✓'], COMPLETED_WITH_REJECTIONS: ['warning', '!'], FAILED: ['critical', '✕'], PROCESSING: ['neutral', '…'],
  ANSWERED: ['good', '✓'], NOT_ANSWERABLE: ['neutral', '?'], REFUSED: ['warning', '⊘'],
  SUCCESS: ['good', '✓'], DENIED: ['warning', '⊘'],
}
const look = computed(() => LOOKS[props.value ?? ''] ?? ['neutral', '?'])
</script>

<template>
  <span class="chip"><i :class="look[0]" aria-hidden="true">{{ look[1] }}</i>{{ value ? words(value) : 'Unknown' }}</span>
</template>

<style scoped>
.chip { display: inline-flex; align-items: center; gap: 6px; white-space: nowrap; }
i { width: 18px; height: 18px; border-radius: 50%; display: grid; place-items: center; font-style: normal; font-size: 10px; line-height: 1; font-weight: 700; flex: none; }
.good { background: color-mix(in srgb, var(--good) 22%, var(--surface)); box-shadow: inset 0 0 0 1.5px var(--good); }
.warning { background: color-mix(in srgb, var(--warning) 25%, var(--surface)); box-shadow: inset 0 0 0 1.5px var(--warning); }
.critical { background: color-mix(in srgb, var(--critical) 22%, var(--surface)); box-shadow: inset 0 0 0 1.5px var(--critical); }
.neutral { background: color-mix(in srgb, var(--neutral) 25%, var(--surface)); box-shadow: inset 0 0 0 1.5px var(--neutral); }
</style>
