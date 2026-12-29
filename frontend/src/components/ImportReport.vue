<!-- Responsibility: the outcome of one import: counts, reasons, rejected rows and timeline. -->
<script setup lang="ts">
import type { ImportDetail } from '../api/admin'
import { dateTime, int, words } from '../format'
import StateChip from './StateChip.vue'

defineProps<{ detail: ImportDetail }>()

/** Column names are needed: the stored row does not keep the file's column order. */
const rawText = (raw: Record<string, string>) =>
  Object.entries(raw).filter(([, v]) => v).map(([k, v]) => `${k}=${v}`).join(', ')
</script>

<template>
  <div class="report">
    <div class="row head">
      <StateChip :value="detail.batch.status" />
      <span>{{ detail.batch.fileName }}</span>
      <span class="muted">{{ words(detail.batch.type) }} · {{ detail.batch.submittedBy }} · {{ dateTime(detail.batch.createdAt) }}</span>
    </div>
    <p v-if="detail.batch.errorMessage" class="notice error">{{ detail.batch.errorMessage }} <code>{{ detail.batch.errorCode }}</code></p>
    <dl>
      <div><dt>Rows</dt><dd>{{ int(detail.batch.totalRows) }}</dd></div>
      <div><dt>Stored</dt><dd>{{ int(detail.batch.acceptedRows) }}</dd></div>
      <div><dt>Already known</dt><dd>{{ int(detail.batch.duplicateRows) }}</dd></div>
      <div><dt>Rejected</dt><dd>{{ int(detail.batch.rejectedRows) }}</dd></div>
    </dl>
    <template v-if="detail.rejections.length">
      <h2>Rejected rows</h2>
      <p class="reasons"><span v-for="r in detail.rejectionSummary" :key="r.reason">{{ words(r.reason) }} <b>{{ int(r.count) }}</b></span></p>
      <div class="scroll limited">
        <table>
          <thead><tr><th class="num">Line</th><th>Reason</th><th>Explanation</th><th>In the file</th></tr></thead>
          <tbody>
            <tr v-for="r in detail.rejections" :key="r.rowNumber">
              <td class="num">{{ r.rowNumber }}</td><td class="nowrap">{{ words(r.reason) }}</td><td>{{ r.message }}</td><td class="raw"><code>{{ rawText(r.raw) }}</code></td>
            </tr>
          </tbody>
        </table>
      </div>
      <p v-if="detail.batch.rejectedRows > detail.rejections.length" class="muted small">The first {{ detail.rejections.length }} of {{ int(detail.batch.rejectedRows) }} are shown.</p>
    </template>
    <details v-if="detail.timeline.length">
      <summary class="muted small">Timeline</summary>
      <ul class="small"><li v-for="(e, i) in detail.timeline" :key="i">{{ dateTime(e.at) }} · {{ words(e.stage) }}: {{ e.message }}</li></ul>
    </details>
  </div>
</template>

<style scoped>
.report { display: grid; gap: 14px; min-width: 0; }
.head { align-items: center; overflow-wrap: anywhere; }
dl { display: flex; flex-wrap: wrap; gap: 8px 36px; margin: 0; }
dt { color: var(--text-2); font-size: 13px; }
dd { margin: 0; font-size: 22px; font-weight: 650; }
.reasons { display: flex; flex-wrap: wrap; gap: 6px; }
.reasons span { border: 1px solid var(--border); border-radius: 999px; padding: 2px 10px; font-size: 13px; }
.limited { max-height: 360px; overflow: auto; }
.raw { overflow-wrap: anywhere; min-width: 220px; }
ul { margin: 8px 0 0; padding-left: 18px; }
</style>
