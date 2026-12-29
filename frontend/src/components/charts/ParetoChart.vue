<!--
  Responsibility: Pareto of alarm causes on one 0-100 % axis: bars are each cause's share, the line is the
  running total. Counts are printed under the names, so no second axis is needed.
-->
<script setup lang="ts">
import { computed, ref } from 'vue'
import type { ParetoItem } from '../../api/factory'
import { useElementWidth } from '../../composables/useElementWidth'
import { int } from '../../format'
import ChartTooltip from '../ChartTooltip.vue'

const props = defineProps<{ items: ParetoItem[]; total: number }>()

const wrap = ref<HTMLElement | null>(null)
const width = useElementWidth(wrap)
const HEIGHT = 260
const M = { top: 12, right: 40, bottom: 58, left: 48 }
const REFERENCE = 80 // the usual Pareto cut-off for the "vital few"
const plotW = computed(() => Math.max(width.value - M.left - M.right, 50))
const plotH = HEIGHT - M.top - M.bottom
const y = (v: number) => M.top + plotH - (v / 100) * plotH
const share = (it: ParetoItem) => (it.count / props.total) * 100

const band = computed(() => plotW.value / props.items.length)
const cx = (i: number) => M.left + band.value * (i + 0.5)
function bar(i: number, value: number) {
  const w = Math.min(24, band.value * 0.6)
  const left = cx(i) - w / 2
  const top = y(value)
  const r = Math.min(4, (y(0) - top) / 2)
  return `M${left},${y(0)}V${top + r}q0,${-r} ${r},${-r}h${w - 2 * r}q${r},0 ${r},${r}V${y(0)}Z`
}
const line = computed(() => props.items.map((it, i) => `${i ? 'L' : 'M'}${cx(i)},${y(it.cumulativePercent)}`).join(''))

/** Name parts that are wider than their column are shortened; the tooltip and the table have the full name. */
const nameParts = (it: ParetoItem) => {
  const fits = Math.max(3, Math.floor((band.value - 4) / 7.4))
  return it.key.split('_').map((w) => (w.length > fits ? `${w.slice(0, fits - 1)}…` : w))
}

const active = ref<number | null>(null)
const current = computed(() => (active.value === null ? null : (props.items[active.value] ?? null)))
</script>

<template>
  <div ref="wrap" class="wrap">
    <div class="legend" aria-hidden="true"><span><i class="swatch"></i>Share of alarms</span><span><i class="line-key"></i>Running total</span></div>
    <svg :width="width" :height="HEIGHT" role="group" aria-label="Alarm causes, most frequent first" @pointerleave="active = null">
      <g v-for="t in [0, 20, 40, 60, 80, 100]" :key="t" class="grid">
        <line :x1="M.left" :x2="M.left + plotW" :y1="y(t)" :y2="y(t)" />
        <text :x="M.left - 8" :y="y(t)" text-anchor="end" dominant-baseline="middle">{{ t }}%</text>
      </g>
      <path v-for="(it, i) in items" :key="it.key" class="bar" :class="{ active: i === active }" :d="bar(i, share(it))" />
      <line class="reference" :x1="M.left" :x2="M.left + plotW" :y1="y(REFERENCE)" :y2="y(REFERENCE)" />
      <text class="name" :x="M.left + plotW + 6" :y="y(REFERENCE)" dominant-baseline="middle">{{ REFERENCE }}%</text>
      <path class="line" :d="line" />
      <circle v-for="(it, i) in items" :key="it.key" class="dot" :cx="cx(i)" :cy="y(it.cumulativePercent)" r="4" />
      <g v-for="(it, i) in items" :key="it.key">
        <text class="name" text-anchor="middle" :y="y(0) + 16"><tspan v-for="(w, k) in nameParts(it)" :key="k" :x="cx(i)" :dy="k ? 12 : 0">{{ w }}</tspan></text>
        <text class="count" text-anchor="middle" :x="cx(i)" :y="HEIGHT - 6">{{ int(it.count) }}</text>
        <rect
          class="hit" tabindex="0" role="img" :x="M.left + band * i" :y="M.top" :width="band" :height="plotH"
          :aria-label="`${it.label}: ${it.count} alarms, ${share(it).toFixed(1)} percent, running total ${it.cumulativePercent} percent`"
          @pointerenter="active = i" @focus="active = i" @blur="active = null"
        />
      </g>
    </svg>
    <ChartTooltip v-if="current && active !== null" :x="cx(active)" :y="y(share(current))" :container-width="width">
      <div>{{ current.label }}</div>
      <div><strong>{{ int(current.count) }}</strong> alarms</div>
      <div><span class="key" style="background: var(--series-1)"></span>{{ share(current).toFixed(1) }}% of all</div>
      <div><span class="key" style="background: var(--series-2)"></span>{{ current.cumulativePercent.toFixed(1) }}% running total</div>
    </ChartTooltip>
  </div>
</template>

<style scoped>
.wrap { position: relative; width: 100%; }
svg { display: block; overflow: visible; }
.legend { display: flex; gap: 16px; font-size: 12px; color: var(--text-2); margin-bottom: 4px; }
.legend span { display: inline-flex; align-items: center; gap: 6px; }
.swatch { width: 10px; height: 10px; border-radius: 2px; background: var(--series-1); }
.line-key { width: 14px; height: 2px; background: var(--series-2); }
.grid line { stroke: var(--grid); }
.grid text, .name { fill: var(--text-2); font-size: 11px; font-variant-numeric: tabular-nums; }
.count { fill: var(--text); font-size: 12px; font-weight: 600; }
.bar { fill: var(--series-1); }
.bar.active { opacity: 0.75; }
.reference { stroke: var(--text-2); stroke-width: 1.5; stroke-dasharray: 6 4; }
.line { fill: none; stroke: var(--series-2); stroke-width: 2; stroke-linejoin: round; stroke-linecap: round; }
.dot { fill: var(--series-2); stroke: var(--surface); stroke-width: 2; }
.hit { fill: transparent; }
.hit:focus-visible { outline: none; stroke: var(--accent); stroke-width: 2; }
</style>
