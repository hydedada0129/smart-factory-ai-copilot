<!-- Responsibility: search alarms of all machines and work through them. -->
<script setup lang="ts">
import { onMounted, reactive, ref, watch } from 'vue'
import { fetchAlarms, fetchEquipment } from '../api/factory'
import AlarmTable from '../components/AlarmTable.vue'
import ChartCard from '../components/ChartCard.vue'
import PagerBar from '../components/PagerBar.vue'
import { useRemote } from '../composables/useRemote'
import { useRoute } from '../composables/useRoute'
import { words } from '../format'

const route = useRoute()
const filter = reactive({ status: route.value.query.get('status') ?? '', severity: '', equipmentId: '', from: '', to: '' })
const page = ref(0)
const equipment = useRemote(fetchEquipment)
const alarms = useRemote(() => fetchAlarms({ ...filter, page: page.value }), (d) => d.total === 0)

async function reload() {
  await alarms.run()
  // Handling the last alarm of the last page leaves that page empty.
  if (page.value > 0 && alarms.data.value?.items.length === 0) page.value--
}
onMounted(() => { equipment.run(); alarms.run() })
watch(page, alarms.run)
watch(filter, () => { if (page.value) page.value = 0; else alarms.run() })
watch(route, (r) => { if (r.page === 'alarms') filter.status = r.query.get('status') ?? '' })
</script>

<template>
  <div class="page">
    <div class="page-head"><h1>Alarms</h1></div>
    <div class="row">
      <label>From<input v-model="filter.from" type="date" /></label>
      <label>To<input v-model="filter.to" type="date" /></label>
      <label>Handling<select v-model="filter.status"><option value="">All</option><option v-for="s in ['RAISED', 'ACKNOWLEDGED', 'CLEARED']" :key="s" :value="s">{{ words(s) }}</option></select></label>
      <label>Severity<select v-model="filter.severity"><option value="">All</option><option v-for="s in ['CRITICAL', 'WARNING']" :key="s" :value="s">{{ words(s) }}</option></select></label>
      <label>Machine<select v-model="filter.equipmentId"><option value="">All</option><option v-for="e in equipment.data.value ?? []" :key="e.id" :value="String(e.id)">{{ e.code }}</option></select></label>
    </div>
    <ChartCard :state="alarms.state.value" :refreshing="alarms.refreshing.value" :error="alarms.error.value" empty-text="No alarm matches this filter.">
      <AlarmTable :alarms="alarms.data.value!.items" @changed="reload" />
      <PagerBar v-bind="alarms.data.value!" @go="page = $event" />
    </ChartCard>
  </div>
</template>
