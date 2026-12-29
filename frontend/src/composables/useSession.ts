/*
 * Responsibility: who is logged in. Roles here only decide what to show; the backend decides what is allowed.
 */
import { computed, readonly, ref, shallowRef } from 'vue'
import * as auth from '../api/auth'
import { whenSessionLost } from '../api/http'
import { setTimeZone } from '../format'

const user = shallowRef<auth.User | null>(null)
const ready = ref(false)
const expired = ref(false)

whenSessionLost(() => {
  if (user.value) expired.value = true
  user.value = null
})

function enter(u: auth.User) {
  setTimeZone(u.timeZone)
  user.value = u
  expired.value = false
}

export function useSession() {
  return {
    user: readonly(user),
    ready: readonly(ready),
    /** True after a session ended on its own, so the login page can say why it is shown. */
    expired: readonly(expired),
    canAct: computed(() => user.value?.role === 'ENGINEER' || user.value?.role === 'ADMIN'),
    isAdmin: computed(() => user.value?.role === 'ADMIN'),
    /** Picks up an existing session after a page reload. */
    async restore() {
      try {
        enter(await auth.fetchMe())
      } catch {
        user.value = null
      } finally {
        ready.value = true
      }
    },
    async login(username: string, password: string) {
      enter(await auth.login(username, password))
    },
    async logout() {
      await auth.logout()
      user.value = null
    },
  }
}
