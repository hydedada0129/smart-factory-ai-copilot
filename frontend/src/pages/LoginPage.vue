<!-- Responsibility: the login form. -->
<script setup lang="ts">
import { ref } from 'vue'
import { toApiError } from '../api/http'
import { useSession } from '../composables/useSession'

const { login, expired } = useSession()
const username = ref('')
const password = ref('')
const error = ref('')
const busy = ref(false)

async function submit() {
  busy.value = true
  error.value = ''
  try {
    await login(username.value.trim(), password.value)
  } catch (e) {
    error.value = toApiError(e).message
    password.value = ''
  } finally {
    busy.value = false
  }
}
</script>

<template>
  <main>
    <form @submit.prevent="submit">
      <div>
        <h1>Smart Factory</h1>
        <p class="muted">Equipment, alarms and lot traceability. All data is simulated.</p>
      </div>
      <p v-if="error" class="notice error" role="alert">{{ error }}</p>
      <p v-else-if="expired" class="notice warn" role="status">Your session has ended. Please log in again.</p>
      <label>Username<input v-model="username" name="username" autocomplete="username" required maxlength="64" autofocus /></label>
      <label>Password<input v-model="password" name="password" type="password" autocomplete="current-password" required /></label>
      <button class="primary" type="submit" :disabled="busy">{{ busy ? 'Logging in…' : 'Log in' }}</button>
    </form>
  </main>
</template>

<style scoped>
main { min-height: 100vh; display: grid; place-items: center; padding: 16px; }
form { width: min(360px, 100%); display: grid; gap: 16px; background: var(--surface); border: 1px solid var(--border); border-radius: 12px; padding: 28px; }
</style>
