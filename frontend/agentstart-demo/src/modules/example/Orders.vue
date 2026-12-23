<script setup lang="ts">
import { useRoute } from 'vue-router'
import { computed } from 'vue'

const route = useRoute()
const orders = [
  { id: 'PO-1028', item: '工业传感器', quantity: 30, status: '待验收' },
  { id: 'PO-1029', item: '电机控制器', quantity: 12, status: '已入库' },
]
const selected = computed(() => orders.find(order => order.id === route.params.id))
</script>

<template>
  <section class="orders">
    <h1>{{ route.meta.title }}</h1>
    <template v-if="route.params.id">
      <p v-if="selected">{{ selected.id }} · {{ selected.item }} × {{ selected.quantity }} · {{ selected.status }}</p>
      <p v-else>未找到该订单</p>
      <RouterLink :to="{ name: 'procurement.orders' }">返回订单列表</RouterLink>
    </template>
    <template v-else>
      <RouterLink v-for="order in orders" :key="order.id" :to="{ name: 'procurement.detail', params: { id: order.id } }">
        <span>{{ order.id }}</span><strong>{{ order.item }}</strong><span>{{ order.status }}</span>
      </RouterLink>
    </template>
  </section>
</template>

<style scoped>
.orders a { display: flex; justify-content: space-between; padding: 18px; color: var(--foreground); border-bottom: 1px solid var(--border); background: var(--card); text-decoration: none; }
.orders a:hover { color: var(--as-highlight); }
</style>
