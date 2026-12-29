<!-- Responsibility: find a production lot. -->
<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { fetchLots } from '../api/factory'
import ChartCard from '../components/ChartCard.vue'
import PagerBar from '../components/PagerBar.vue'
import { useRemote } from '../composables/useRemote'
import { dateTime, int, pct } from '../format'

const search = ref('')
const page = ref(0)
const lots = useRemote(() => fetchLots(search.value.trim(), page.value), (d) => d.total === 0)
onMounted(lots.run)
watch(page, lots.run)
function submit() {
  if (page.value) page.value = 0
  else lots.run()
}
</script>

<template>
  <div class="page">
    <div class="page-head"><h1>Lots</h1><span class="muted">Open a lot to see every machine it ran on</span></div>
    <form class="row" role="search" @submit.prevent="submit">
      <label>Lot code<input v-model="search" type="search" maxlength="32" placeholder="e.g. LOT-0061" /></label>
      <button type="submit">Search</button>
    </form>
    <ChartCard :state="lots.state.value" :refreshing="lots.refreshing.value" :error="lots.error.value" empty-text="No lot matches this code.">
      <div class="scroll">
        <table>
          <thead><tr><th>Lot</th><th>Product</th><th class="num">Quantity</th><th class="num">Machines</th><th>Started</th><th>Finished</th><th class="num">Yield</th></tr></thead>
          <tbody>
            <tr v-for="l in lots.data.value!.items" :key="l.id">
              <td class="nowrap"><a :href="`#/lots/${encodeURIComponent(l.code)}`">{{ l.code }}</a></td><td>{{ l.productName }}</td><td class="num">{{ int(l.quantity) }}</td>
              <td class="num">{{ l.runs }}</td><td class="nowrap">{{ dateTime(l.startedAt) }}</td><td class="nowrap">{{ dateTime(l.endedAt) }}</td><td class="num">{{ pct(l.yieldPercent) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <PagerBar v-bind="lots.data.value!" @go="page = $event" />
    </ChartCard>
  </div>
</template>
