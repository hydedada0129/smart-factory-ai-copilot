<!-- Responsibility: who did what, for administrators. Read only; nobody can change these entries. -->
<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { fetchAuditLog, type AuditEntry } from '../api/admin'
import ChartCard from '../components/ChartCard.vue'
import PagerBar from '../components/PagerBar.vue'
import StateChip from '../components/StateChip.vue'
import { useRemote } from '../composables/useRemote'
import { dateTime, words } from '../format'

const page = ref(0)
const log = useRemote(() => fetchAuditLog(page.value), (d) => d.total === 0)
onMounted(log.run)
watch(page, log.run)
const details = (e: AuditEntry) => Object.entries(e.details).map(([k, v]) => `${k}: ${v}`).join(', ')
</script>

<template>
  <div class="page">
    <div class="page-head"><h1>Audit log</h1></div>
    <ChartCard :state="log.state.value" :refreshing="log.refreshing.value" :error="log.error.value" empty-text="Nothing has been recorded yet.">
      <div class="scroll">
        <table>
          <thead><tr><th>When</th><th>Who</th><th>Action</th><th>Outcome</th><th>On</th><th>Details</th><th>Address</th></tr></thead>
          <tbody>
            <tr v-for="e in log.data.value!.items" :key="e.id">
              <td class="nowrap">{{ dateTime(e.occurredAt) }}</td><td>{{ e.username ?? 'Unknown' }}</td><td>{{ words(e.action) }}</td><td><StateChip :value="e.outcome" /></td>
              <td>{{ e.targetType ? `${words(e.targetType)} ${e.targetId}` : '–' }}</td><td class="small muted">{{ details(e) }}</td><td class="small muted">{{ e.sourceIp }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <PagerBar v-bind="log.data.value!" @go="page = $event" />
    </ChartCard>
  </div>
</template>
