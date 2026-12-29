<!-- Responsibility: one lot's path through the factory, with the alarms that were active during each run. -->
<script setup lang="ts">
import { onMounted } from 'vue'
import { fetchLotTrace } from '../api/factory'
import ChartCard from '../components/ChartCard.vue'
import StateChip from '../components/StateChip.vue'
import { useRemote } from '../composables/useRemote'
import { dateTime, duration, int, pct } from '../format'

const props = defineProps<{ code: string }>()
const trace = useRemote(() => fetchLotTrace(props.code))
onMounted(trace.run)
</script>

<template>
  <div class="page">
    <p><a href="#/lots">← Lots</a></p>
    <div class="page-head">
      <h1>{{ code }}</h1>
      <span v-if="trace.data.value" class="muted">
        {{ trace.data.value.lot.productName }} · {{ int(trace.data.value.lot.quantity) }} units · {{ pct(trace.data.value.lot.yieldPercent) }} yield
      </span>
    </div>
    <ChartCard title="Machines in order" :state="trace.state.value" :error="trace.error.value">
      <p v-if="trace.data.value!.runs.length === 0" class="muted">This lot has not run on any machine yet.</p>
      <ol>
        <li v-for="r in trace.data.value!.runs" :key="r.stepNo" :class="{ alarmed: r.alarms.length }">
          <span class="step" aria-hidden="true">{{ r.stepNo }}</span>
          <div class="where">
            <a :href="`#/equipment/${r.equipmentId}`">{{ r.equipmentCode }}</a> <span class="muted">{{ r.equipmentName }}</span>
            <div class="muted small">{{ dateTime(r.startedAt) }} – {{ dateTime(r.endedAt) }} ({{ duration(r.startedAt, r.endedAt) }})</div>
            <div v-for="a in r.alarms" :key="a.id" class="alarm small">
              <StateChip :value="a.severity" /> {{ a.name }}, {{ dateTime(a.raisedAt) }} – {{ a.conditionEndedAt ? dateTime(a.conditionEndedAt) : 'still active' }}
            </div>
          </div>
          <div class="yield">
            <b>{{ pct(r.yieldPercent) }}</b>
            <div class="muted small">{{ int(r.unitsPassed) }} of {{ int(r.unitsTotal) }} passed</div>
          </div>
        </li>
      </ol>
    </ChartCard>
  </div>
</template>

<style scoped>
ol { list-style: none; margin: 0; padding: 0; }
li { position: relative; display: flex; gap: 14px; padding: 0 0 22px; }
li:not(:last-child)::before { content: ''; position: absolute; left: 13px; top: 28px; bottom: 0; width: 2px; background: var(--grid); }
.step { width: 28px; height: 28px; border-radius: 50%; display: grid; place-items: center; font-weight: 600; font-size: 13px; background: var(--surface); border: 2px solid var(--axis); flex: none; }
.alarmed .step { border-color: var(--critical); }
.where { flex: 1; min-width: 0; }
.alarm { display: flex; flex-wrap: wrap; gap: 4px 6px; align-items: center; margin-top: 6px; }
.yield { text-align: right; white-space: nowrap; }
.yield b { font-size: 17px; font-weight: 650; }
</style>
