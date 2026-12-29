<!-- Responsibility: every machine with its current status and alarm limits. -->
<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { fetchEquipment } from '../api/factory'
import ChartCard from '../components/ChartCard.vue'
import StateChip from '../components/StateChip.vue'
import { useRemote } from '../composables/useRemote'
import { dateTime, words } from '../format'

const equipment = useRemote(fetchEquipment, (d) => d.length === 0)
onMounted(equipment.run)

const search = ref('')
const status = ref('')
const shown = computed(() => (equipment.data.value ?? []).filter((e) =>
  (!status.value || e.status === status.value) && `${e.code} ${e.name} ${e.location}`.toLowerCase().includes(search.value.trim().toLowerCase())))
</script>

<template>
  <div class="page">
    <div class="page-head"><h1>Equipment</h1></div>
    <div class="row">
      <label>Search<input v-model="search" type="search" placeholder="Code, name or bay" /></label>
      <label>Status
        <select v-model="status"><option value="">All</option><option v-for="s in ['RUNNING', 'IDLE', 'MAINTENANCE', 'DOWN']" :key="s" :value="s">{{ words(s) }}</option></select>
      </label>
    </div>
    <ChartCard :state="equipment.state.value" :error="equipment.error.value" empty-text="No machines are set up.">
      <div class="scroll">
        <table>
          <thead><tr><th>Machine</th><th>Name</th><th>Location</th><th>Status</th><th>Since</th><th class="num">Max. temperature</th><th class="num">Max. vibration</th></tr></thead>
          <tbody>
            <tr v-for="e in shown" :key="e.id">
              <td class="nowrap"><a :href="`#/equipment/${e.id}`">{{ e.code }}</a></td><td>{{ e.name }}</td><td>{{ e.location }}</td>
              <td><StateChip :value="e.status" /></td><td class="nowrap">{{ dateTime(e.statusSince) }}</td>
              <td class="num">{{ e.temperatureMax }} °C</td><td class="num">{{ e.vibrationMax }} mm/s</td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-if="shown.length === 0" class="muted">No machine matches this filter.</p>
    </ChartCard>
  </div>
</template>
