/*
 * Responsibility: a minimal router. The page is the part of the address after "#", e.g. #/alarms?status=RAISED,
 * so links, reload and the back button work without a routing library.
 */
import { computed, ref } from 'vue'

const hash = ref(window.location.hash)
window.addEventListener('hashchange', () => (hash.value = window.location.hash))

const route = computed(() => {
  const [path = '', query = ''] = hash.value.replace(/^#\/?/, '').split('?')
  const [page = '', id = ''] = path.split('/')
  let param = ''
  try {
    param = decodeURIComponent(id)
  } catch {
    // A broken address simply has no parameter.
  }
  return { page: page || 'dashboard', param, query: new URLSearchParams(query) }
})

export const useRoute = () => route
export const go = (path: string) => { window.location.hash = path }
