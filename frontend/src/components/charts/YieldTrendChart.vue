<!-- Responsibility: daily yield as a line. Days without production are gaps, not zeros. -->
<script setup lang="ts">
import { computed, ref } from 'vue'
import type { YieldPoint } from '../../api/factory'
import { useElementWidth } from '../../composables/useElementWidth'
import { int, pct, shortDate } from '../../format'
import ChartTooltip from '../ChartTooltip.vue'
import { niceTicks } from './scale'

const props = defineProps<{ points: YieldPoint[] }>()

const wrap = ref<HTMLElement | null>(null)
const width = useElementWidth(wrap)
const HEIGHT = 260
const M = { top: 16, right: 64, bottom: 28, left: 48 }
const plotW = computed(() => Math.max(width.value - M.left - M.right, 50))
const plotH = HEIGHT - M.top - M.bottom

const values = computed(() => props.points.flatMap((p) => (p.yieldPercent === null ? [] : [p.yieldPercent])))
// The axis does not start at 0: a line shows change, and yields sit close together near 100 %.
const ticks = computed(() => niceTicks(Math.min(...values.value, 99), 100).filter((t) => t <= 100))
const y = (v: number) => M.top + plotH - ((v - ticks.value[0]!) / (100 - ticks.value[0]!)) * plotH
const x = (i: number) => M.left + (props.points.length === 1 ? plotW.value / 2 : (i / (props.points.length - 1)) * plotW.value)

const coords = computed(() =>
  props.points.flatMap((p, i) => (p.yieldPercent === null ? [] : [{ p, i, x: x(i), y: y(p.yieldPercent) }])),
)
const path = computed(() => coords.value.map((c, k) => `${coords.value[k - 1]?.i === c.i - 1 ? 'L' : 'M'}${c.x},${c.y}`).join(''))
const labelEvery = computed(() => Math.max(1, Math.ceil(props.points.length / Math.max(1, Math.floor(plotW.value / 64)))))

// Only the lowest and the latest day are labeled; every value is in the tooltip and the table.
const lowest = computed(() => coords.value.reduce((a, b) => (b.p.yieldPercent! < a.p.yieldPercent! ? b : a)))
const latest = computed(() => coords.value.at(-1)!)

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
    <svg
      :width="width" :height="HEIGHT" role="img" tabindex="0"
      :aria-label="`Yield on ${coords.length} days. Use the arrow keys to read values.`"
      @pointermove="onMove" @pointerleave="active = null" @focus="active ??= coords.length - 1" @blur="active = null" @keydown="onKey"
    >
      <g v-for="t in ticks" :key="t" class="grid">
        <line :x1="M.left" :x2="M.left + plotW" :y1="y(t)" :y2="y(t)" />
        <text :x="M.left - 8" :y="y(t)" text-anchor="end" dominant-baseline="middle">{{ t }}%</text>
      </g>
      <g class="grid">
        <template v-for="(p, i) in points" :key="p.date">
          <text v-if="i % labelEvery === 0" :x="x(i)" :y="HEIGHT - 8" text-anchor="middle">{{ shortDate(p.date) }}</text>
        </template>
      </g>
      <line v-if="current" class="crosshair" :x1="current.x" :x2="current.x" :y1="M.top" :y2="M.top + plotH" />
      <path class="line" :d="path" />
      <template v-if="plotW / points.length >= 14">
        <circle v-for="c in coords" :key="c.p.date" class="dot" :cx="c.x" :cy="c.y" r="4" />
      </template>
      <circle v-if="current" class="dot" :cx="current.x" :cy="current.y" r="6" />
      <text class="label" :x="latest.x + 9" :y="latest.y" dominant-baseline="middle">{{ pct(latest.p.yieldPercent) }}</text>
      <text v-if="lowest !== latest" class="label" :x="lowest.x" :y="lowest.y + 18" text-anchor="middle">{{ pct(lowest.p.yieldPercent) }}</text>
    </svg>
    <ChartTooltip v-if="current" :x="current.x" :y="current.y" :container-width="width">
      <div>{{ shortDate(current.p.date) }}</div>
      <div><span class="key" style="background: var(--series-1)"></span><strong>{{ pct(current.p.yieldPercent) }}</strong> yield</div>
      <div>{{ int(current.p.unitsPassed) }} of {{ int(current.p.unitsTotal) }} units passed</div>
      <div>{{ current.p.runs }} runs</div>
    </ChartTooltip>
  </div>
</template>

<style scoped>
.wrap { position: relative; width: 100%; }
svg { display: block; overflow: visible; }
.grid line { stroke: var(--grid); }
.grid text { fill: var(--text-2); font-size: 11px; font-variant-numeric: tabular-nums; }
.crosshair { stroke: var(--axis); }
.line { fill: none; stroke: var(--series-1); stroke-width: 2; stroke-linejoin: round; stroke-linecap: round; }
.dot { fill: var(--series-1); stroke: var(--surface); stroke-width: 2; }
.label { fill: var(--text); font-size: 12px; font-weight: 600; paint-order: stroke; stroke: var(--surface); stroke-width: 3px; }
</style>
