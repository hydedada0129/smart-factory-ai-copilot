<!-- Responsibility: the machines with the most alarms, as labeled bars linking to each machine. -->
<script setup lang="ts">
import { computed } from 'vue'
import type { ParetoItem } from '../../api/factory'

const props = defineProps<{ items: ParetoItem[]; links: Record<string, string> }>()
const SHOWN = 8
const top = computed(() => props.items.slice(0, SHOWN))
const rest = computed(() => props.items.slice(SHOWN))
const max = computed(() => props.items[0]?.count ?? 1)
</script>

<template>
  <div>
    <ul>
      <li v-for="it in top" :key="it.key" :title="`${it.label}: ${it.count} alarms`">
        <a :href="links[it.key]">{{ it.key }}</a>
        <span class="track"><span class="bar" :style="{ width: `${(it.count / max) * 100}%` }"></span><b>{{ it.count }}</b></span>
      </li>
    </ul>
    <p v-if="rest.length" class="muted small">{{ rest.length }} more machines with {{ rest.reduce((n, it) => n + it.count, 0) }} alarms in total</p>
  </div>
</template>

<style scoped>
ul { list-style: none; margin: 0 0 8px; padding: 0; display: grid; gap: 4px; }
li { display: grid; grid-template-columns: 76px 1fr; align-items: center; gap: 8px; padding: 4px 0; }
.track { display: flex; align-items: center; gap: 8px; padding-right: 32px; }
.bar { height: 18px; min-width: 4px; background: var(--series-1); border-radius: 0 4px 4px 0; }
li:hover .bar { opacity: 0.75; }
b { font-weight: 600; font-size: 13px; }
</style>
