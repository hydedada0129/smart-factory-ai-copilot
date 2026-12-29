<!-- Responsibility: a machine's status over time as one strip, on the same time axis as SensorChart. -->
<script setup lang="ts">
import { computed, ref } from 'vue'
import type { EquipmentStatus, StatusPeriod } from '../../api/factory'
import { useElementWidth } from '../../composables/useElementWidth'
import { dateTime, duration, words } from '../../format'
import ChartTooltip from '../ChartTooltip.vue'
import { timeMarks, timeWindow } from './scale'

const props = defineProps<{ periods: StatusPeriod[]; from: string; to: string }>()

const wrap = ref<HTMLElement | null>(null)
const width = useElementWidth(wrap)
const M = { right: 78, left: 44 }
const plotW = computed(() => Math.max(width.value - M.left - M.right, 50))
const span = computed(() => timeWindow(props.from, props.to))
const x = (ms: number) => M.left + ((ms - span.value.start) / (span.value.end - span.value.start)) * plotW.value
const marks = computed(() => timeMarks(props.from, props.to, plotW.value))
const LEGEND: EquipmentStatus[] = ['RUNNING', 'IDLE', 'MAINTENANCE', 'DOWN']

const segments = computed(() =>
  props.periods.map((p) => {
    const from = Math.max(span.value.start, Date.parse(p.startedAt))
    const to = Math.min(span.value.end, p.endedAt ? Date.parse(p.endedAt) : Date.now())
    const full = x(to) - x(from)
    // A 2px gap separates neighbors; very short periods stay visible at 2px.
    return { p, x: x(from), w: Math.max(2, full - 2), shown: to > from }
  }).filter((s) => s.shown),
)
const active = ref<number | null>(null)
const current = computed(() => (active.value === null ? null : (segments.value[active.value] ?? null)))
</script>

<template>
  <div ref="wrap" class="wrap">
    <div class="legend" aria-hidden="true"><span v-for="s in LEGEND" :key="s"><i :class="s"></i>{{ words(s) }}</span></div>
    <svg :width="width" height="62" role="group" aria-label="Status over time" @pointerleave="active = null">
      <g v-for="(s, i) in segments" :key="s.p.startedAt">
        <rect :class="[s.p.status, { active: i === active }]" :x="s.x" :width="s.w" y="8" height="24" rx="2" />
        <rect
          class="hit" :x="s.x - 1" :width="Math.max(s.w + 2, 6)" y="0" height="40" tabindex="0" role="img"
          :aria-label="`${words(s.p.status)} from ${dateTime(s.p.startedAt)}, ${duration(s.p.startedAt, s.p.endedAt)}`"
          @pointerenter="active = i" @focus="active = i" @blur="active = null"
        />
      </g>
      <text v-for="m in marks" :key="m.at" :x="x(m.at)" y="56" text-anchor="middle">{{ m.label }}</text>
    </svg>
    <ChartTooltip v-if="current" :x="current.x + current.w / 2" :y="44" :container-width="width">
      <div><strong>{{ words(current.p.status) }}</strong></div>
      <div>{{ dateTime(current.p.startedAt) }} – {{ current.p.endedAt ? dateTime(current.p.endedAt) : 'now' }}</div>
      <div>{{ duration(current.p.startedAt, current.p.endedAt) }}</div>
    </ChartTooltip>
  </div>
</template>

<style scoped>
.wrap { position: relative; width: 100%; }
svg { display: block; overflow: visible; }
.legend { display: flex; gap: 16px; font-size: 12px; color: var(--text-2); flex-wrap: wrap; }
.legend span { display: inline-flex; align-items: center; gap: 6px; }
.legend i { width: 10px; height: 10px; border-radius: 2px; }
i.RUNNING { background: var(--good); } i.IDLE { background: var(--neutral); }
i.MAINTENANCE { background: var(--warning); } i.DOWN { background: var(--critical); }
rect.RUNNING { fill: var(--good); } rect.IDLE { fill: var(--neutral); }
rect.MAINTENANCE { fill: var(--warning); } rect.DOWN { fill: var(--critical); }
.active { opacity: 0.75; }
.hit { fill: transparent; }
.hit:focus-visible { outline: none; stroke: var(--accent); stroke-width: 2; }
text { fill: var(--text-2); font-size: 11px; }
</style>
