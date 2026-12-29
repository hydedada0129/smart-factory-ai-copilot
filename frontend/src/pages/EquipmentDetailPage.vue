<!-- Responsibility: one machine: status over time, both sensors against their limits, and its alarms. -->
<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { fetchAlarms, fetchEquipment, fetchMeasurements, fetchStatusHistory, type DateRange } from '../api/factory'
import AlarmTable from '../components/AlarmTable.vue'
import ChartCard from '../components/ChartCard.vue'
import SensorChart from '../components/charts/SensorChart.vue'
import StatusStrip from '../components/charts/StatusStrip.vue'
import DateRangePicker from '../components/DateRangePicker.vue'
import StateChip from '../components/StateChip.vue'
import { useRemote } from '../composables/useRemote'
import { dateTime, duration, factoryDay, words } from '../format'

const props = defineProps<{ id: number }>()
const range = ref<DateRange>({ from: factoryDay(-6), to: factoryDay() })

const equipment = useRemote(fetchEquipment)
const history = useRemote(() => fetchStatusHistory(props.id, range.value), (d) => d.periods.length === 0)
const trend = useRemote(() => fetchMeasurements(props.id, range.value), (d) => d.points.length === 0)
const alarms = useRemote(() => fetchAlarms({ equipmentId: props.id, ...range.value, size: 200 }), (d) => d.total === 0)
const machine = computed(() => equipment.data.value?.find((e) => e.id === props.id))

function load() {
  history.run()
  trend.run()
  alarms.run()
}
onMounted(() => { equipment.run(); load() })
watch(range, load)

const sensors = computed(() => trend.data.value && [
  { name: 'Temperature', unit: '°C', digits: 1, limit: trend.data.value.temperatureMax, points: trend.data.value.points.map((p) => ({ at: p.at, value: p.temperatureC })) },
  { name: 'Vibration', unit: 'mm/s', digits: 2, limit: trend.data.value.vibrationMax, points: trend.data.value.points.map((p) => ({ at: p.at, value: p.vibrationMmS })) },
])
</script>

<template>
  <div class="page">
    <p><a href="#/equipment">← Equipment</a></p>
    <p v-if="equipment.data.value && !machine" class="notice error">There is no such machine.</p>
    <template v-else>
      <div class="page-head">
        <h1>{{ machine?.code ?? '…' }}</h1>
        <span v-if="machine" class="muted">{{ machine.name }} · {{ machine.location }}</span>
        <StateChip v-if="machine" :value="machine.status" />
        <span v-if="machine?.statusSince" class="muted small">since {{ dateTime(machine.statusSince) }}</span>
      </div>
      <DateRangePicker v-model="range" />

      <ChartCard title="Status" :state="history.state.value" :refreshing="history.refreshing.value" :error="history.error.value" empty-text="No status was recorded in this period.">
        <StatusStrip :periods="history.data.value!.periods" :from="history.data.value!.from" :to="history.data.value!.to" />
        <template #table>
          <table>
            <thead><tr><th>Status</th><th>From</th><th>Until</th><th>Duration</th></tr></thead>
            <tbody><tr v-for="p in history.data.value!.periods" :key="p.startedAt"><td>{{ words(p.status) }}</td><td>{{ dateTime(p.startedAt) }}</td><td>{{ p.endedAt ? dateTime(p.endedAt) : 'now' }}</td><td>{{ duration(p.startedAt, p.endedAt) }}</td></tr></tbody>
          </table>
        </template>
      </ChartCard>

      <ChartCard title="Sensors" :state="trend.state.value" :refreshing="trend.refreshing.value" :error="trend.error.value" empty-text="No measurements were recorded in this period.">
        <div class="sensors">
          <SensorChart v-for="s in sensors" :key="s.name" v-bind="s" :from="trend.data.value!.from" :to="trend.data.value!.to" :alarms="alarms.data.value?.items ?? []" />
        </div>
        <template #table>
          <table>
            <thead><tr><th>Time</th><th class="num">Temperature (limit {{ trend.data.value!.temperatureMax }} °C)</th><th class="num">Vibration (limit {{ trend.data.value!.vibrationMax }} mm/s)</th></tr></thead>
            <tbody><tr v-for="p in trend.data.value!.points" :key="p.at"><td>{{ dateTime(p.at) }}</td><td class="num">{{ p.temperatureC }}</td><td class="num">{{ p.vibrationMmS }}</td></tr></tbody>
          </table>
        </template>
      </ChartCard>

      <ChartCard title="Alarms" :state="alarms.state.value" :refreshing="alarms.refreshing.value" :error="alarms.error.value" empty-text="No alarms were raised in this period.">
        <AlarmTable :alarms="alarms.data.value!.items" hide-equipment @changed="alarms.run" />
      </ChartCard>
    </template>
  </div>
</template>

<style scoped>
.sensors { display: grid; grid-template-columns: minmax(0, 1fr); gap: 24px; }
</style>
