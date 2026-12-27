<script setup lang="ts">
import { computed } from 'vue'
import { useShell } from '@shell'
import { useOrders } from './useOrders'

const orders = useOrders()
const canViewDetails = useShell().canOpen('procurement.detail')
const pending = computed(() => orders.value.filter(order => order.status === '待验收'))
</script>

<template>
  <div class="receipts">
    <p>{{ pending.length ? pending.length + ' 笔订单待验收' : '暂无待验收订单' }}</p>
    <RouterLink v-for="order in pending.slice(0, 2)" :key="order.id"
      :to="canViewDetails ? { name: 'procurement.detail', params: { id: order.id } }
        : { name: 'procurement.orders', query: { q: order.id } }">
      <span>{{ order.id }}</span><strong>{{ order.item }}</strong><span>{{ order.quantity }} 件</span>
    </RouterLink>
  </div>
</template>

<style scoped>
.receipts { font-size: 13px; font-variant-numeric: tabular-nums; }
p { margin: 0 0 5px; color: var(--muted-foreground); }
a { display: grid; grid-template-columns: auto minmax(0, 1fr) auto; gap: 10px; padding: 7px 0; color: inherit; text-decoration: none; }
a + a { border-top: 1px solid var(--border); }
a:hover, a span:first-child { color: var(--as-highlight); }
a:focus-visible { outline: 2px solid var(--ring); }
strong { font-weight: 500; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
</style>
