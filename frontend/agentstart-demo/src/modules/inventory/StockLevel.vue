<script setup lang="ts">
import { isLow, type Material } from './model'

defineProps<{ item: Material }>()
</script>

<template>
  <div class="level" :class="{ low: isLow(item) }" aria-hidden="true">
    <span :style="{ width: Math.min(100, item.quantity / item.safety * 50) + '%' }" />
  </div>
</template>

<style scoped>
.level { position: relative; height: 7px; border-radius: 4px; background: var(--muted); color: var(--as-highlight); }
.level.low { color: #e38d26; }
.level span { display: block; height: 100%; border-radius: inherit; background: currentColor; }
.level::after {
  content: '';
  position: absolute;
  left: 50%;
  top: -3px;
  bottom: -3px;
  width: 2px;
  background: var(--foreground);
  box-shadow: 0 0 0 1px var(--card);
}
</style>
