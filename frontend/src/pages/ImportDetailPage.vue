<!-- Responsibility: the report of one earlier import. -->
<script setup lang="ts">
import { onMounted } from 'vue'
import { fetchImport } from '../api/admin'
import ChartCard from '../components/ChartCard.vue'
import ImportReport from '../components/ImportReport.vue'
import { useRemote } from '../composables/useRemote'

const props = defineProps<{ id: number }>()
const detail = useRemote(() => fetchImport(props.id))
onMounted(detail.run)
</script>

<template>
  <div class="page">
    <p><a href="#/imports">← Import</a></p>
    <div class="page-head"><h1>Import {{ id }}</h1></div>
    <ChartCard :state="detail.state.value" :error="detail.error.value"><ImportReport :detail="detail.data.value!" /></ChartCard>
  </div>
</template>
