<!-- Responsibility: upload a CSV file, see its result, and look through earlier imports. -->
<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { fetchImport, fetchImports, uploadCsv, type ImportDetail, type ImportType } from '../api/admin'
import { ApiError, toApiError } from '../api/http'
import ChartCard from '../components/ChartCard.vue'
import ImportReport from '../components/ImportReport.vue'
import PagerBar from '../components/PagerBar.vue'
import StateChip from '../components/StateChip.vue'
import { useRemote } from '../composables/useRemote'
import { useSession } from '../composables/useSession'
import { dateTime, int, words } from '../format'

const COLUMNS: Record<ImportType, string> = {
  EQUIPMENT_EVENTS: 'event_id, equipment_code, event_type, occurred_at, status, alarm_code',
  MEASUREMENTS: 'equipment_code, recorded_at, temperature_c, vibration_mm_s',
  LOT_RUNS: 'lot_code, product_code, quantity, step_no, equipment_code, started_at, ended_at, units_total, units_passed',
}
const { isAdmin } = useSession()
const type = ref<ImportType>('EQUIPMENT_EVENTS')
const file = ref<File | null>(null)
const input = ref<HTMLInputElement | null>(null)
const busy = ref(false)
const error = ref<ApiError | null>(null)
const result = ref<ImportDetail | null>(null)

const page = ref(0)
const imports = useRemote(() => fetchImports(page.value), (d) => d.total === 0)
onMounted(imports.run)
watch(page, imports.run)

async function upload() {
  if (!file.value) return
  busy.value = true
  error.value = null
  result.value = null
  try {
    result.value = await uploadCsv(type.value, file.value)
  } catch (e) {
    error.value = toApiError(e)
    const id = error.value.body?.importId
    if (id) {
      // The import started and failed: its report says more than the error alone.
      result.value = await fetchImport(id).catch(() => null)
      if (result.value) error.value = null
    }
  } finally {
    busy.value = false
    file.value = null
    if (input.value) input.value.value = ''
    imports.run()
  }
}
</script>

<template>
  <div class="page">
    <div class="page-head"><h1>Import</h1></div>
    <section class="panel">
      <form class="row" @submit.prevent="upload">
        <label>What the file contains<select v-model="type" :disabled="busy"><option v-for="(_, t) in COLUMNS" :key="t" :value="t">{{ words(t) }}</option></select></label>
        <label>CSV file<input ref="input" type="file" accept=".csv,text/csv" :disabled="busy" @change="file = ($event.target as HTMLInputElement).files?.[0] ?? null" /></label>
        <button class="primary" type="submit" :disabled="!file || busy">{{ busy ? 'Importing…' : 'Import' }}</button>
      </form>
      <p class="muted small">Columns: <code>{{ COLUMNS[type] }}</code></p>
      <p class="muted small">Up to 5 MB and 20,000 rows. Times need an offset, for example 2026-01-05T08:00:00+08:00.</p>
      <p v-if="error" class="notice error" role="alert">{{ error.message }}</p>
      <div v-if="result" role="status"><ImportReport :detail="result" /></div>
    </section>

    <ChartCard :title="isAdmin ? 'All imports' : 'Your imports'" :state="imports.state.value" :refreshing="imports.refreshing.value" :error="imports.error.value" empty-text="Nothing has been imported yet.">
      <div class="scroll">
        <table>
          <thead><tr><th>File</th><th>Content</th><th>Result</th><th class="num">Stored</th><th class="num">Known</th><th class="num">Rejected</th><th v-if="isAdmin">By</th><th>When</th></tr></thead>
          <tbody>
            <tr v-for="b in imports.data.value!.items" :key="b.id">
              <td class="file"><a :href="`#/imports/${b.id}`">{{ b.fileName }}</a></td><td>{{ words(b.type) }}</td><td><StateChip :value="b.status" /></td>
              <td class="num">{{ int(b.acceptedRows) }}</td><td class="num">{{ int(b.duplicateRows) }}</td><td class="num">{{ int(b.rejectedRows) }}</td><td v-if="isAdmin">{{ b.submittedBy }}</td><td class="nowrap">{{ dateTime(b.createdAt) }}</td>
            </tr>
          </tbody>
        </table>
      </div>
      <PagerBar v-bind="imports.data.value!" @go="page = $event" />
    </ChartCard>
  </div>
</template>

<style scoped>
.panel { background: var(--surface); border: 1px solid var(--border); border-radius: 10px; padding: 16px 18px; display: grid; gap: 10px; }
.panel code { overflow-wrap: anywhere; }
.file { overflow-wrap: anywhere; }
</style>
