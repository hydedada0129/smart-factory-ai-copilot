<!--
  Responsibility: one sensor of one machine over time, with its alarm limit and the periods in which an
  alarm was active.
-->
<script setup lang="ts">
import { computed, ref } from 'vue'
import type { AlarmPeriod } from '../../api/factory'
import { useElementWidth } from '../../composables/useElementWidth'
import { dateTime } from '../../format'
import ChartTooltip from '../ChartTooltip.vue'
import { niceTicks, timeMarks, timeWindow } from './scale'

const props = defineProps<{
  name: string
  unit: string
  digits: number
  limit: number
  from: string
  to: string
  points: { at: string; value: number }[]
  alarms: AlarmPeriod[]
}>()

const wrap = ref<HTMLElement | null>(null)
const width = useElementWidth(wrap)
const HEIGHT = 220
const M = { top: 14, right: 78, bottom: 26, left: 44 }
const plotW = computed(() => Math.max(width.value - M.left - M.right, 50))
const plotH = HEIGHT - M.top - M.bottom

const span = computed(() => timeWindow(props.from, props.to))
const x = (ms: number) => M.left + ((ms - span.value.start) / (span.value.end - span.value.start)) * plotW.value
const ticks = computed(() => {
  const values = props.points.map((p) => p.value)
  return niceTicks(Math.min(props.limit, ...values), Math.max(props.limit, ...values))
})
const y = (v: number) => {
  const lo = ticks.value[0]!
  const hi = ticks.value.at(-1)!
  return M.top + plotH - ((v - lo) / (hi - lo)) * plotH
}
const marks = computed(() => timeMarks(props.from, props.to, plotW.value))
const coords = computed(() => props.points.map((p) => ({ p, x: x(Date.parse(p.at)), y: y(p.value) })))

/** A pause of more than 3 hours is left open instead of being bridged by a line. */
const path = computed(() =>
  coords.value.map((c, i) => {
    const before = props.points[i - 1]
    const gap = !before || Date.parse(c.p.at) - Date.parse(before.at) > 3 * 3_600_000
    return `${gap ? 'M' : 'L'}${c.x.toFixed(1)},${c.y.toFixed(1)}`
  }).join(''),
)
const bands = computed(() =>
  props.alarms.map((a) => {
    const from = Math.max(span.value.start, Date.parse(a.raisedAt))
    const to = Math.min(span.value.end, a.conditionEndedAt ? Date.parse(a.conditionEndedAt) : Date.now())
    return { a, x: x(from), w: Math.max(2, x(to) - x(from)), visible: to >= from }
  }).filter((b) => b.visible),
)

const active = ref<number | null>(null)
const current = computed(() => (active.value === null ? null : (coords.value[active.value] ?? null)))
const currentAlarms = computed(() => {
  const at = current.value && Date.parse(current.value.p.at)
  return at ? props.alarms.filter((a) => Date.parse(a.raisedAt) <= at && (!a.conditionEndedAt || Date.parse(a.conditionEndedAt) > at)) : []
})
function onMove(e: PointerEvent) {
  const at = e.clientX - (e.currentTarget as SVGElement).getBoundingClientRect().left
  let best = 0
  coords.value.forEach((c, i) => { if (Math.abs(c.x - at) < Math.abs(coords.value[best]!.x - at)) best = i })
  active.value = best
}
function onKey(e: KeyboardEvent) {
  const step = { ArrowLeft: -1, ArrowRight: 1, PageUp: -24, PageDown: 24 }[e.key]
  if (!step) return
  active.value = Math.min(props.points.length - 1, Math.max(0, (active.value ?? 0) + step))
  e.preventDefault()
}
</script>

<template>
  <div ref="wrap" class="wrap">
    <div class="legend" aria-hidden="true">
      <span><i class="line-key"></i>{{ name }}</span>
      <span v-if="bands.length"><i class="band-key"></i>Alarm active</span>
    </div>
    <svg
      :width="width" :height="HEIGHT" role="img" tabindex="0"
      :aria-label="`${name}, ${points.length} readings, limit ${limit} ${unit}. Use the arrow keys to read values.`"
      @pointermove="onMove" @pointerleave="active = null" @focus="active ??= points.length - 1" @blur="active = null" @keydown="onKey"
    >
      <rect v-for="b in bands" :key="b.a.id" class="band" :x="b.x" :width="b.w" :y="M.top" :height="plotH" />
      <g v-for="t in ticks" :key="t" class="grid">
        <line :x1="M.left" :x2="M.left + plotW" :y1="y(t)" :y2="y(t)" />
        <text :x="M.left - 8" :y="y(t)" text-anchor="end" dominant-baseline="middle">{{ t }}</text>
      </g>
      <g class="grid"><text v-for="m in marks" :key="m.at" :x="x(m.at)" :y="HEIGHT - 6" text-anchor="middle">{{ m.label }}</text></g>
      <line class="limit" :x1="M.left" :x2="M.left + plotW" :y1="y(limit)" :y2="y(limit)" />
      <text class="limit-label" :x="M.left + plotW + 6" :y="y(limit)" dominant-baseline="middle">Limit {{ limit }}</text>
      <line v-if="current" class="crosshair" :x1="current.x" :x2="current.x" :y1="M.top" :y2="M.top + plotH" />
      <path class="line" :d="path" />
      <circle v-if="current" class="dot" :cx="current.x" :cy="current.y" r="5" />
    </svg>
    <ChartTooltip v-if="current" :x="current.x" :y="current.y" :container-width="width">
      <div>{{ dateTime(current.p.at) }}</div>
      <div><span class="key" style="background: var(--series-1)"></span><strong>{{ current.p.value.toFixed(digits) }}</strong> {{ unit }}</div>
      <div>Limit {{ limit }} {{ unit }}</div>
      <div v-for="a in currentAlarms" :key="a.id">Alarm: {{ a.name }}</div>
    </ChartTooltip>
  </div>
</template>

<style scoped>
.wrap { position: relative; width: 100%; }
svg { display: block; overflow: visible; }
.legend { display: flex; gap: 16px; font-size: 12px; color: var(--text-2); }
.legend span { display: inline-flex; align-items: center; gap: 6px; }
.line-key { width: 14px; height: 2px; background: var(--series-1); }
.band-key { width: 12px; height: 12px; border-radius: 2px; background: var(--critical); opacity: 0.25; }
.band { fill: var(--critical); opacity: 0.16; }
.grid line { stroke: var(--grid); }
.grid text, .limit-label { fill: var(--text-2); font-size: 11px; font-variant-numeric: tabular-nums; }
.limit { stroke: var(--text-2); stroke-width: 1.5; stroke-dasharray: 6 4; }
.crosshair { stroke: var(--axis); }
.line { fill: none; stroke: var(--series-1); stroke-width: 2; stroke-linejoin: round; stroke-linecap: round; }
.dot { fill: var(--series-1); stroke: var(--surface); stroke-width: 2; }
</style>
