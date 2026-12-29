<!-- Responsibility: the factory at a glance: machines now, open alarms, yield, and where alarms come from. -->
<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { fetchAlarmPareto, fetchAlarms, fetchEquipment, fetchYieldTrend, type DateRange } from '../api/factory'
import ChartCard from '../components/ChartCard.vue'
import MachineBars from '../components/charts/MachineBars.vue'
import ParetoChart from '../components/charts/ParetoChart.vue'
import YieldTrendChart from '../components/charts/YieldTrendChart.vue'
import DateRangePicker from '../components/DateRangePicker.vue'
import StateChip from '../components/StateChip.vue'
import { useRemote } from '../composables/useRemote'
import { factoryDay, int, pct, shortDate } from '../format'

const range = ref<DateRange>({ from: factoryDay(-29), to: factoryDay() })
const equipment = useRemote(fetchEquipment)
const open = useRemote(() => fetchAlarms({ status: 'RAISED', size: 1 }))
const trend = useRemote(() => fetchYieldTrend(range.value), (d) => d.unitsTotal === 0)
const causes = useRemote(() => fetchAlarmPareto('CODE', range.value), (d) => d.total === 0)
const machines = useRemote(() => fetchAlarmPareto('EQUIPMENT', range.value), (d) => d.total === 0)

function load() {
  trend.run()
  causes.run()
  machines.run()
}
onMounted(() => { equipment.run(); open.run(); load() })
watch(range, load)

const statusCounts = computed(() => (['RUNNING', 'IDLE', 'MAINTENANCE', 'DOWN'] as const).map((status) => ({
  status, count: equipment.data.value?.filter((e) => e.status === status).length,
})))
const links = computed(() => Object.fromEntries((equipment.data.value ?? []).map((e) => [e.code, `#/equipment/${e.id}`])))
const period = computed(() => (range.value.from === range.value.to ? shortDate(range.value.from) : `${shortDate(range.value.from)} – ${shortDate(range.value.to)}`))
</script>

<template>
  <div class="page">
    <div class="page-head"><h1>Dashboard</h1></div>

    <section class="tiles" aria-label="Right now">
      <a class="tile" href="#/equipment">
        <span class="muted small">Machines right now</span>
        <span class="states"><span v-for="s in statusCounts" :key="s.status"><b>{{ s.count ?? '–' }}</b><StateChip :value="s.status" /></span></span>
      </a>
      <a class="tile" href="#/alarms?status=RAISED">
        <span class="muted small">Alarms nobody has acknowledged</span>
        <b class="big">{{ open.data.value ? int(open.data.value.total) : '–' }}</b>
      </a>
    </section>

    <DateRangePicker v-model="range" />

    <ChartCard
      title="Yield" :subtitle="`${trend.data.value ? pct(trend.data.value.yieldPercent) : '–'} over ${period}`" :state="trend.state.value"
      :refreshing="trend.refreshing.value" :error="trend.error.value" empty-text="No production runs finished in this period."
    >
      <YieldTrendChart :points="trend.data.value!.points" />
      <template #table>
        <table>
          <thead><tr><th>Day</th><th class="num">Yield</th><th class="num">Passed</th><th class="num">Total</th><th class="num">Runs</th></tr></thead>
          <tbody>
            <tr v-for="p in trend.data.value!.points" :key="p.date">
              <td>{{ p.date }}</td><td class="num">{{ pct(p.yieldPercent) }}</td><td class="num">{{ int(p.unitsPassed) }}</td><td class="num">{{ int(p.unitsTotal) }}</td><td class="num">{{ p.runs }}</td>
            </tr>
          </tbody>
        </table>
      </template>
    </ChartCard>

    <div class="grid-2">
      <ChartCard
        title="Alarm causes" :subtitle="`${causes.data.value ? int(causes.data.value.total) : '–'} alarms, ${period}`" :state="causes.state.value"
        :refreshing="causes.refreshing.value" :error="causes.error.value" empty-text="No alarms were raised in this period."
      >
        <ParetoChart :items="causes.data.value!.items" :total="causes.data.value!.total" />
        <template #table>
          <table>
            <thead><tr><th>Cause</th><th class="num">Alarms</th><th class="num">Running total</th></tr></thead>
            <tbody><tr v-for="it in causes.data.value!.items" :key="it.key"><td>{{ it.label }}</td><td class="num">{{ it.count }}</td><td class="num">{{ it.cumulativePercent.toFixed(1) }}%</td></tr></tbody>
          </table>
        </template>
      </ChartCard>
      <ChartCard
        title="Machines with the most alarms" :subtitle="period" :state="machines.state.value"
        :refreshing="machines.refreshing.value" :error="machines.error.value" empty-text="No alarms were raised in this period."
      >
        <MachineBars :items="machines.data.value!.items" :links="links" />
        <template #table>
          <table>
            <thead><tr><th>Machine</th><th>Name</th><th class="num">Alarms</th></tr></thead>
            <tbody><tr v-for="it in machines.data.value!.items" :key="it.key"><td>{{ it.key }}</td><td>{{ it.label }}</td><td class="num">{{ it.count }}</td></tr></tbody>
          </table>
        </template>
      </ChartCard>
    </div>
  </div>
</template>

<style scoped>
.tiles { display: flex; flex-wrap: wrap; gap: 16px; }
.tile { flex: 1 1 260px; background: var(--surface); border: 1px solid var(--border); border-radius: 10px; padding: 14px 18px; display: grid; gap: 6px; align-content: start; color: var(--text); }
.tile:first-child { flex-grow: 3; }
.tile:hover { text-decoration: none; background: var(--hover); }
.states { display: flex; flex-wrap: wrap; gap: 8px 28px; }
.states > span { display: inline-flex; align-items: center; gap: 10px; }
.states b, .big { font-size: 26px; font-weight: 650; line-height: 1.2; }
</style>
