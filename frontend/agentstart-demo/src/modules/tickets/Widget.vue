<script setup lang="ts">
import { computed } from 'vue'
import { ticketColumns } from './model'
import { useTickets } from './store'

const tickets = useTickets()
const columns = computed(() => ticketColumns(tickets.value))
</script>

<template>
  <div class="summary">
    <div class="strip" aria-hidden="true">
      <i v-for="column in columns" :key="column.stage" :style="{ flexGrow: column.items.length }" />
    </div>
    <dl>
      <div v-for="column in columns" :key="column.stage">
        <dt>{{ column.stage }}</dt><dd>{{ column.items.length }}</dd>
      </div>
    </dl>
  </div>
</template>

<style scoped>
.summary { padding-block: 8px; }
.strip, dl { display: flex; gap: 4px; }
.strip { height: 7px; overflow: hidden; border-radius: 4px; background: var(--muted); }
.strip > i, dt::before { background: #d69937; }
.strip > i:nth-child(2), dl > div:nth-child(2) dt::before { background: var(--as-highlight); }
.strip > i:nth-child(3), dl > div:nth-child(3) dt::before { background: #20a37a; }
dl { margin: 16px 0 0; }
dl > div { flex: 1; }
dt { font-size: 12px; color: var(--muted-foreground); }
dt::before { content: ''; display: inline-block; width: 7px; height: 7px; border-radius: 50%; margin: 0 6px 1px 0; }
dd { margin: 5px 0 0; font-size: 20px; font-weight: 600; line-height: 1.3; }
</style>
