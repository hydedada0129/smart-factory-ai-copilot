<!--
  Responsibility: one answer: big values for a single row, otherwise chart and table, and always the SQL behind it.
  Everything here may come from the AI, so it is only ever shown as text.
-->
<script setup lang="ts">
import { computed } from 'vue'
import type { AiAnswer } from '../api/ai'
import { cellText, columnTitle } from '../cells'
import { int } from '../format'
import AnswerBars from './charts/AnswerBars.vue'
import AnswerLine from './charts/AnswerLine.vue'

const props = defineProps<{ question: string; answer: AiAnswer & { status: 'ANSWERED' } }>()
const result = computed(() => props.answer.result)
const numeric = computed(() => result.value.columns.map((_, i) => result.value.rows.some((r) => typeof r[i] === 'number')))
const chart = computed(() => {
  const c = props.answer.chart
  return c && {
    type: c.type,
    title: columnTitle(result.value.columns[c.value]!),
    items: result.value.rows.map((r) => ({ label: r[c.label] as string, value: r[c.value] as number | null })),
  }
})
</script>

<template>
  <section class="card" aria-label="Answer">
    <header>
      <p class="muted small question">{{ question }}</p>
      <h2>{{ answer.title }}</h2>
    </header>
    <p v-if="!result.rows.length">Nothing in the factory data matches this question.</p>
    <dl v-else-if="result.rows.length === 1">
      <div v-for="(c, i) in result.columns" :key="i"><dt>{{ columnTitle(c) }}</dt><dd>{{ cellText(result.rows[0]![i]) }}</dd></div>
    </dl>
    <template v-else>
      <AnswerLine v-if="chart?.type === 'LINE'" :items="chart.items" :value-title="chart.title" />
      <AnswerBars v-else-if="chart" :items="chart.items" :value-title="chart.title" />
      <div class="scroll rows" tabindex="0" role="region" aria-label="Result table">
        <table>
          <thead><tr><th v-for="(c, i) in result.columns" :key="i" :class="{ num: numeric[i] }">{{ columnTitle(c) }}</th></tr></thead>
          <tbody>
            <tr v-for="(r, n) in result.rows" :key="n"><td v-for="(v, i) in r" :key="i" :class="{ num: numeric[i] }">{{ cellText(v) }}</td></tr>
          </tbody>
        </table>
      </div>
      <p class="muted small">{{ result.truncated ? `Only the first ${int(result.rows.length)} rows are shown; there are more` : `${int(result.rows.length)} rows` }}</p>
    </template>
    <details open>
      <summary>How this was answered</summary>
      <p class="small muted">The AI turned your question into this database query. It can misunderstand a question, so check that the query asks what you meant.</p>
      <pre><code>{{ answer.sql }}</code></pre>
    </details>
  </section>
</template>

<style scoped>
.card { background: var(--surface); border: 1px solid var(--border); border-radius: 10px; padding: 16px 18px; display: flex; flex-direction: column; gap: 14px; min-width: 0; }
h2 { font-size: 17px; overflow-wrap: anywhere; }
.question { overflow-wrap: anywhere; margin-bottom: 2px; }
dl { display: flex; flex-wrap: wrap; gap: 12px 40px; margin: 0; }
dt { color: var(--text-2); font-size: 13px; }
dd { margin: 0; font-size: 26px; font-weight: 650; line-height: 1.25; overflow-wrap: anywhere; }
.rows { max-height: 380px; overflow: auto; }
.rows th { position: sticky; top: 0; background: var(--surface); }
summary { cursor: pointer; font-size: 13px; color: var(--text-2); }
pre { margin: 8px 0 0; padding: 10px 12px; background: var(--page); border: 1px solid var(--border); border-radius: 6px; white-space: pre-wrap; overflow-wrap: anywhere; }
</style>
