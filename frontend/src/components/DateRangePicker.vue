<!-- Responsibility: the date filter of a page: presets first, then a custom range of factory days. -->
<script setup lang="ts">
import type { DateRange } from '../api/factory'
import { factoryDay } from '../format'

const range = defineModel<DateRange>({ required: true })
const today = factoryDay()
const presets = [
  { label: 'Yesterday', from: factoryDay(-1), to: factoryDay(-1) },
  { label: '7 days', from: factoryDay(-6), to: today },
  { label: '30 days', from: factoryDay(-29), to: today },
  { label: '90 days', from: factoryDay(-89), to: today },
]
const active = (p: DateRange) => p.from === range.value.from && p.to === range.value.to

function set(part: Partial<DateRange>) {
  const next = { ...range.value, ...part }
  if (next.from && next.to) range.value = next
}
</script>

<template>
  <div class="row">
    <div class="presets" role="group" aria-label="Period">
      <button v-for="p in presets" :key="p.label" :aria-pressed="active(p)" @click="range = { from: p.from, to: p.to }">{{ p.label }}</button>
    </div>
    <label>From<input type="date" :value="range.from" :max="range.to" @change="set({ from: ($event.target as HTMLInputElement).value })" /></label>
    <label>To<input type="date" :value="range.to" :min="range.from" @change="set({ to: ($event.target as HTMLInputElement).value })" /></label>
  </div>
</template>

<style scoped>
.presets { display: flex; }
.presets button { border-radius: 0; margin-left: -1px; }
.presets button:first-child { border-radius: 6px 0 0 6px; margin-left: 0; }
.presets button:last-child { border-radius: 0 6px 6px 0; }
.presets button[aria-pressed='true'] { background: var(--accent); color: var(--on-accent); font-weight: 600; }
</style>
