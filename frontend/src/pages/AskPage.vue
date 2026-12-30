<!-- Responsibility: ask a question in plain language, see the answer, and find earlier questions again. -->
<script setup lang="ts">
import { onMounted, ref, watch } from 'vue'
import { askQuestion, fetchQuestions, type AiAnswer } from '../api/ai'
import { toApiError } from '../api/http'
import AnswerCard from '../components/AnswerCard.vue'
import ChartCard from '../components/ChartCard.vue'
import PagerBar from '../components/PagerBar.vue'
import StateChip from '../components/StateChip.vue'
import { useRemote } from '../composables/useRemote'
import { useSession } from '../composables/useSession'
import { dateTime, int } from '../format'

const EXAMPLES = [
  'Which machine had the most anomalies yesterday?',
  'Show the daily yield for the last 7 days',
  'Show the number of alarms per cause',
  '哪一台機台昨天的警報最多？',
]
const { isAdmin } = useSession()
const input = ref<HTMLInputElement | null>(null)
const text = ref('')
const asking = ref('')
const asked = ref('')
const answer = ref<AiAnswer | null>(null)
const error = ref('')

const page = ref(0)
const history = useRemote(() => fetchQuestions(page.value), (d) => d.total === 0)
onMounted(history.run)
watch(page, history.run)

async function ask(question = text.value) {
  question = question.trim()
  if (!question || asking.value) return
  text.value = question
  asking.value = question
  answer.value = null
  error.value = ''
  try {
    answer.value = await askQuestion(question)
    asked.value = question
  } catch (e) {
    error.value = toApiError(e).message
  } finally {
    asking.value = ''
    if (page.value) page.value = 0
    else history.run()
  }
}
function reuse(question: string) {
  text.value = question
  input.value?.focus()
}
</script>

<template>
  <div class="page">
    <div class="page-head"><h1>Ask</h1><span class="muted">Ask about machines, readings, alarms, lots and yield, in English or Chinese</span></div>

    <form class="ask" @submit.prevent="ask()">
      <input ref="input" v-model="text" type="text" maxlength="300" aria-label="Your question" aria-describedby="privacy" placeholder="e.g. Which machine had the most anomalies yesterday?" autocomplete="off" />
      <button type="submit" class="primary" :disabled="!!asking || !text.trim()">Ask</button>
    </form>
    <div class="examples" role="group" aria-label="Examples">
      <button v-for="e in EXAMPLES" :key="e" class="compact" :disabled="!!asking" @click="ask(e)">{{ e }}</button>
    </div>
    <p id="privacy" class="muted small">Your question goes to an outside AI service, so leave out anything confidential. Factory data is not sent there.</p>

    <div aria-live="polite">
      <p v-if="asking" class="notice waiting"><span class="spinner" aria-hidden="true"></span>Finding the answer. This usually takes a few seconds.</p>
      <p v-else-if="error" class="notice error" role="alert">{{ error }}</p>
      <div v-else-if="answer?.status === 'CANNOT_ANSWER'" class="notice warn"><strong>No answer to “{{ asked }}”</strong><p>{{ answer.message }}</p></div>
      <AnswerCard v-else-if="answer" :key="answer.id" :question="asked" :answer="answer" />
    </div>

    <ChartCard
      :title="isAdmin ? 'Questions from everybody' : 'Your earlier questions'" :state="history.state.value" :refreshing="history.refreshing.value"
      :error="history.error.value" empty-text="Nobody has asked anything yet."
    >
      <div class="scroll">
        <table>
          <thead><tr><th>When</th><th v-if="isAdmin">Who</th><th>Question</th><th>Outcome</th><th class="num">Rows</th><th class="num">Time</th><th><span class="muted">Action</span></th></tr></thead>
          <tbody>
            <tr v-for="q in history.data.value!.items" :key="q.id">
              <td class="nowrap">{{ dateTime(q.askedAt) }}</td><td v-if="isAdmin">{{ q.askedBy }}</td>
              <td class="text">{{ q.question }}<details v-if="q.sql"><summary class="small muted">Query</summary><code>{{ q.sql }}</code></details></td>
              <td><StateChip :value="q.outcome" /></td><td class="num">{{ q.rowCount === null ? '–' : int(q.rowCount) }}</td>
              <td class="num nowrap">{{ (q.durationMs / 1000).toFixed(1) }} s</td>
              <td><button class="compact nowrap" @click="reuse(q.question)">Use again</button></td>
            </tr>
          </tbody>
        </table>
      </div>
      <PagerBar v-bind="history.data.value!" @go="page = $event" />
    </ChartCard>
  </div>
</template>

<style scoped>
.ask { display: flex; gap: 8px; }
.ask input { flex: 1; min-width: 0; font-size: 16px; min-height: 44px; }
.ask button { min-width: 84px; }
.examples { display: flex; flex-wrap: wrap; gap: 8px; }
.examples button { text-align: left; }
.waiting { display: flex; align-items: center; gap: 10px; }
.spinner { width: 16px; height: 16px; border: 2px solid var(--grid); border-top-color: var(--text-2); border-radius: 50%; animation: spin 0.8s linear infinite; flex: none; }
.notice { overflow-wrap: anywhere; }
.text { min-width: 220px; overflow-wrap: anywhere; }
summary { cursor: pointer; }
@keyframes spin { to { transform: rotate(360deg); } }
@media (prefers-reduced-motion: reduce) { .spinner { animation: none; } }
</style>
