<!-- Responsibility: an answer with one number per day or moment, as a line in order of time. -->
<script setup lang="ts">
import { computed, ref } from 'vue'
import { axisText, cellText } from '../../cells'
import { useElementWidth } from '../../composables/useElementWidth'
import ChartTooltip from '../ChartTooltip.vue'
import { niceTicks } from './scale'

const props = defineProps<{ items: { label: string; value: number | null }[]; valueTitle: string }>()

const wrap = ref<HTMLElement | null>(null)
const width = useElementWidth(wrap)
const HEIGHT = 260
const M = { top: 16, right: 24, bottom: 28, left: 56 }
const plotW = computed(() => Math.max(width.value - M.left - M.right, 50))
const plotH = HEIGHT - M.top - M.bottom

const points = computed(() => props.items.map((it) => ({ ...it, at: Date.parse(it.label) })).sort((a, b) => a.at - b.at))
const values = computed(() => points.value.flatMap((p) => (p.value === null ? [] : [p.value])))
// The axis does not start at 0: a line shows change, and the axis is labeled.
const ticks = computed(() => niceTicks(Math.min(...values.value), Math.max(...values.value)))
const y = (v: number) => M.top + plotH - ((v - ticks.value[0]!) / (ticks.value.at(-1)! - ticks.value[0]!)) * plotH
const x = (at: number) => M.left + ((at - points.value[0]!.at) / (points.value.at(-1)!.at - points.value[0]!.at)) * plotW.value

const coords = computed(() => points.value.flatMap((p, i) => (p.value === null ? [] : [{ p, i, x: x(p.at), y: y(p.value) }])))
const path = computed(() => coords.value.map((c, k) => `${coords.value[k - 1]?.i === c.i - 1 ? 'L' : 'M'}${c.x.toFixed(1)},${c.y.toFixed(1)}`).join(''))
const marks = computed(() => {
  const chosen: { x: number; text: string }[] = []
  for (const p of points.value) {
    const at = x(p.at)
    if (!chosen.length || at - chosen.at(-1)!.x >= 88) chosen.push({ x: at, text: axisText(p.label) })
  }
  return chosen
})

const active = ref<number | null>(null)
const current = computed(() => (active.value === null ? null : (coords.value[active.value] ?? null)))
function onMove(e: PointerEvent) {
  const at = e.clientX - (e.currentTarget as SVGElement).getBoundingClientRect().left
  let best = 0
  coords.value.forEach((c, k) => { if (Math.abs(c.x - at) < Math.abs(coords.value[best]!.x - at)) best = k })
  active.value = best
}
function onKey(e: KeyboardEvent) {
  const step = { ArrowLeft: -1, ArrowRight: 1 }[e.key]
  if (!step) return
  active.value = Math.min(coords.value.length - 1, Math.max(0, (active.value ?? 0) + step))
  e.preventDefault()
}
</script>

<template>
  <div ref="wrap" class="wrap">
    <p class="muted small">{{ valueTitle }}</p>
    <div class="plot">
      <svg
        :width="width" :height="HEIGHT" role="img" tabindex="0"
        :aria-label="`${valueTitle}, ${coords.length} values. Use the arrow keys to read them.`"
        @pointermove="onMove" @pointerleave="active = null" @focus="active ??= coords.length - 1" @blur="active = null" @keydown="onKey"
      >
        <g v-for="t in ticks" :key="t" class="grid">
          <line :x1="M.left" :x2="M.left + plotW" :y1="y(t)" :y2="y(t)" />
          <text :x="M.left - 8" :y="y(t)" text-anchor="end" dominant-baseline="middle">{{ cellText(t) }}</text>
        </g>
        <g class="grid"><text v-for="m in marks" :key="m.x" :x="m.x" :y="HEIGHT - 8" text-anchor="middle">{{ m.text }}</text></g>
        <line v-if="current" class="crosshair" :x1="current.x" :x2="current.x" :y1="M.top" :y2="M.top + plotH" />
        <path class="line" :d="path" />
        <template v-if="plotW / points.length >= 14">
          <circle v-for="c in coords" :key="c.i" class="dot" :cx="c.x" :cy="c.y" r="4" />
        </template>
        <circle v-if="current" class="dot" :cx="current.x" :cy="current.y" r="6" />
      </svg>
      <ChartTooltip v-if="current" :x="current.x" :y="current.y" :container-width="width">
        <div>{{ axisText(current.p.label) }}</div>
        <div><span class="key" style="background: var(--series-1)"></span><strong>{{ cellText(current.p.value) }}</strong></div>
      </ChartTooltip>
    </div>
  </div>
</template>

<style scoped>
.wrap { width: 100%; }
.plot { position: relative; }
svg { display: block; overflow: visible; }
.grid line { stroke: var(--grid); }
.grid text { fill: var(--text-2); font-size: 11px; font-variant-numeric: tabular-nums; }
.crosshair { stroke: var(--axis); }
.line { fill: none; stroke: var(--series-1); stroke-width: 2; stroke-linejoin: round; stroke-linecap: round; }
.dot { fill: var(--series-1); stroke: var(--surface); stroke-width: 2; }
</style>
