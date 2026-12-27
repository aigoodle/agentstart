<script setup lang="ts">
import { computed } from 'vue'
import { isLow } from './model'
import { useInventory } from './stock'
import StockLevel from './StockLevel.vue'

const stock = useInventory()
const low = computed(() => stock.value.items.filter(isLow)
  .sort((a, b) => a.quantity / a.safety - b.quantity / b.safety))
</script>

<template>
  <div class="summary">
    <div class="caption">
      <span>{{ low.length }} 种物料待补货</span>
      <span v-if="low.length">现有 / 安全量</span>
    </div>
    <div v-for="item in low.slice(0, 3)" :key="item.sku" class="material">
      <span>{{ item.name }}</span><StockLevel :item="item" />
      <span>{{ item.quantity }} / {{ item.safety }}</span>
    </div>
    <div v-if="!low.length">全部物料均达到安全库存。</div>
  </div>
</template>

<style scoped>
.summary { display: grid; gap: 9px; font-size: 13px; line-height: 20px; font-variant-numeric: tabular-nums; }
.caption { display: flex; justify-content: space-between; color: var(--muted-foreground); font-size: 12px; }
.material { display: grid; grid-template-columns: 6em minmax(20px, 1fr) minmax(5em, auto); align-items: center; gap: 10px; }
.material span:first-child { overflow: hidden; white-space: nowrap; text-overflow: ellipsis; }
.material span:last-child { text-align: right; }
</style>
