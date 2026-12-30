<!-- Responsibility: page frame: login first, then navigation and the page named in the address. -->
<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import { useRoute } from './composables/useRoute'
import { useSession } from './composables/useSession'
import { toApiError } from './api/http'
import { factoryTimeZone, words } from './format'
import AlarmsPage from './pages/AlarmsPage.vue'
import AskPage from './pages/AskPage.vue'
import AuditPage from './pages/AuditPage.vue'
import DashboardPage from './pages/DashboardPage.vue'
import EquipmentDetailPage from './pages/EquipmentDetailPage.vue'
import EquipmentPage from './pages/EquipmentPage.vue'
import ImportDetailPage from './pages/ImportDetailPage.vue'
import ImportsPage from './pages/ImportsPage.vue'
import LoginPage from './pages/LoginPage.vue'
import LotsPage from './pages/LotsPage.vue'
import LotTracePage from './pages/LotTracePage.vue'

const { user, ready, canAct, isAdmin, restore, logout } = useSession()
const route = useRoute()
const main = ref<HTMLElement | null>(null)
const logoutError = ref('')
onMounted(restore)

const links = computed(() => [
  { page: 'dashboard', label: 'Dashboard' },
  { page: 'ask', label: 'Ask' },
  { page: 'equipment', label: 'Equipment' },
  { page: 'alarms', label: 'Alarms' },
  { page: 'lots', label: 'Lots' },
  ...(canAct.value ? [{ page: 'imports', label: 'Import' }] : []),
  ...(isAdmin.value ? [{ page: 'audit', label: 'Audit log' }] : []),
])
// Hidden pages are also unreachable by address; the backend would refuse their data in any case.
const allowed = computed(() => links.value.some((l) => l.page === route.value.page))
const id = computed(() => Number(route.value.param))

watch(() => [route.value.page, route.value.param], ([page]) => {
  document.title = `${links.value.find((l) => l.page === page)?.label ?? 'Not found'} · Smart Factory`
  window.scrollTo(0, 0)
  main.value?.focus({ preventScroll: true })
})
async function leave() {
  logoutError.value = ''
  try {
    await logout()
  } catch (e) {
    logoutError.value = `Logging out failed, you are still logged in: ${toApiError(e).message}`
  }
}
</script>

<template>
  <template v-if="ready">
    <LoginPage v-if="!user" />
    <template v-else>
      <header>
        <div class="bar">
          <a class="brand" href="#/dashboard">Smart Factory</a>
          <nav aria-label="Main">
            <a v-for="l in links" :key="l.page" :href="`#/${l.page}`" :aria-current="route.page === l.page ? 'page' : undefined">{{ l.label }}</a>
          </nav>
          <div class="user"><span>{{ user.displayName }} <span class="muted small">{{ words(user.role) }}</span></span><button class="compact" @click="leave">Log out</button></div>
        </div>
      </header>
      <main ref="main" tabindex="-1">
        <p v-if="logoutError" class="notice error" role="alert">{{ logoutError }}</p>
        <p v-if="!allowed" class="notice">This page does not exist or is not available to you. <a href="#/dashboard">Go to the dashboard</a></p>
        <DashboardPage v-else-if="route.page === 'dashboard'" />
        <AskPage v-else-if="route.page === 'ask'" />
        <EquipmentDetailPage v-else-if="route.page === 'equipment' && route.param" :id="id" :key="id" />
        <EquipmentPage v-else-if="route.page === 'equipment'" />
        <AlarmsPage v-else-if="route.page === 'alarms'" />
        <LotTracePage v-else-if="route.page === 'lots' && route.param" :key="route.param" :code="route.param" />
        <LotsPage v-else-if="route.page === 'lots'" />
        <ImportDetailPage v-else-if="route.page === 'imports' && route.param" :id="id" :key="id" />
        <ImportsPage v-else-if="route.page === 'imports'" />
        <AuditPage v-else-if="route.page === 'audit'" />
        <footer class="muted small">Simulated data. All times are {{ factoryTimeZone() }}.</footer>
      </main>
    </template>
  </template>
</template>

<style scoped>
header { background: var(--surface); border-bottom: 1px solid var(--border); position: sticky; top: 0; z-index: 5; }
.bar { max-width: 1240px; margin: 0 auto; padding: 0 20px; display: flex; flex-wrap: wrap; align-items: center; gap: 0 24px; }
.brand { font-weight: 700; color: var(--text); padding: 14px 0; }
nav { display: flex; gap: 2px; overflow-x: auto; flex: 1; }
nav a { color: var(--text-2); padding: 14px 12px; white-space: nowrap; border-bottom: 2px solid transparent; }
nav a:hover { color: var(--text); text-decoration: none; }
nav a[aria-current] { color: var(--text); font-weight: 600; border-bottom-color: var(--accent); }
.user { display: flex; gap: 12px; align-items: center; padding: 8px 0; }
main { max-width: 1240px; margin: 0 auto; padding: 24px 20px 40px; }
main:focus { outline: none; }
footer { margin-top: 28px; }
@media (max-width: 760px) { nav { order: 3; flex-basis: 100%; } .user { margin-left: auto; } header { position: static; } }
</style>
