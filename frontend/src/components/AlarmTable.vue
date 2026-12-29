<!--
  Responsibility: lists alarms and lets engineers and admins acknowledge or clear them. The backend has the final
  say: if someone else was faster, its explanation is shown and the list is reloaded.
-->
<script setup lang="ts">
import { nextTick, ref } from 'vue'
import { acknowledgeAlarm, clearAlarm, type Alarm } from '../api/factory'
import { toApiError } from '../api/http'
import { useSession } from '../composables/useSession'
import { dateTime, duration } from '../format'
import StateChip from './StateChip.vue'

defineProps<{ alarms: Alarm[]; hideEquipment?: boolean }>()
const emit = defineEmits<{ changed: [] }>()

const { canAct } = useSession()
const busy = ref<number | null>(null)
const message = ref<{ tone: 'good' | 'error'; text: string } | null>(null)
const dialog = ref<HTMLDialogElement | null>(null)
const clearing = ref<Alarm | null>(null)
const note = ref('')

async function act(alarm: Alarm, done: string, action: () => Promise<unknown>) {
  busy.value = alarm.id
  message.value = null
  try {
    await action()
    message.value = { tone: 'good', text: `${alarm.equipmentCode} ${alarm.name}: ${done}` }
  } catch (e) {
    message.value = { tone: 'error', text: `${alarm.equipmentCode} ${alarm.name}: ${toApiError(e).message}` }
  } finally {
    busy.value = null
    emit('changed')
  }
}

async function openClear(alarm: Alarm) {
  clearing.value = alarm
  note.value = ''
  await nextTick()
  dialog.value?.showModal()
}
function confirmClear() {
  const alarm = clearing.value!
  dialog.value?.close()
  act(alarm, 'cleared', () => clearAlarm(alarm.id, note.value))
}
</script>

<template>
  <div>
    <p v-if="message" class="notice message" :class="message.tone" role="status">{{ message.text }}</p>
    <div class="scroll">
      <table>
        <thead>
          <tr>
            <th v-if="!hideEquipment">Machine</th><th>Alarm</th><th>Severity</th><th>Raised</th><th>Machine reported it for</th><th>Handling</th><th>Who and why</th>
            <th v-if="canAct"><span class="muted">Action</span></th>
          </tr>
        </thead>
        <tbody>
          <tr v-for="a in alarms" :key="a.id">
            <td v-if="!hideEquipment" class="nowrap"><a :href="`#/equipment/${a.equipmentId}`">{{ a.equipmentCode }}</a></td>
            <td>{{ a.name }}</td>
            <td><StateChip :value="a.severity" /></td>
            <td class="nowrap">{{ dateTime(a.raisedAt) }}</td>
            <td class="nowrap">{{ duration(a.raisedAt, a.conditionEndedAt) }}<strong v-if="!a.conditionEndedAt"> · still active</strong></td>
            <td><StateChip :value="a.status" /></td>
            <td class="small muted who">
              <div v-if="a.acknowledgedBy">Acknowledged by {{ a.acknowledgedBy }}, {{ dateTime(a.acknowledgedAt) }}</div>
              <div v-if="a.clearedBy">Cleared by {{ a.clearedBy }}, {{ dateTime(a.clearedAt) }}</div>
              <div v-if="a.note" class="note">“{{ a.note }}”</div>
            </td>
            <td v-if="canAct" class="nowrap">
              <button v-if="a.status === 'RAISED'" class="compact" :disabled="busy !== null" @click="act(a, 'acknowledged', () => acknowledgeAlarm(a.id))">Acknowledge</button>
              <template v-else-if="a.status === 'ACKNOWLEDGED'">
                <button v-if="a.conditionEndedAt" class="compact" :disabled="busy !== null" @click="openClear(a)">Clear…</button>
                <span v-else class="small muted">Waiting for the machine</span>
              </template>
            </td>
          </tr>
        </tbody>
      </table>
    </div>

    <dialog ref="dialog" aria-labelledby="clear-title">
      <form v-if="clearing" method="dialog" @submit.prevent="confirmClear">
        <h2 id="clear-title">Clear {{ clearing.name }} on {{ clearing.equipmentCode }}</h2>
        <label>What was done? (optional)<textarea v-model="note" rows="3" maxlength="500"></textarea></label>
        <div class="actions">
          <button type="button" @click="dialog?.close()">Cancel</button>
          <button type="submit" class="primary">Clear alarm</button>
        </div>
      </form>
    </dialog>
  </div>
</template>

<style scoped>
.message { margin-bottom: 12px; }
.who { min-width: 220px; }
.note { overflow-wrap: anywhere; }
dialog { border: 1px solid var(--border); border-radius: 10px; background: var(--surface); color: var(--text); padding: 20px; width: min(440px, calc(100vw - 32px)); }
dialog::backdrop { background: rgba(0, 0, 0, 0.4); }
form { display: grid; gap: 14px; }
.actions { display: flex; gap: 8px; justify-content: flex-end; }
</style>
