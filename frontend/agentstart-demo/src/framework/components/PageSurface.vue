<script setup lang="ts">
withDefaults(
  defineProps<{
    fill?: boolean
  }>(),
  {
    fill: false,
  },
)
</script>

<template>
  <div :class="[fill ? 'view-fill' : 'view-embed', 'demo-page-surface']">
    <slot />
  </div>
</template>

<style scoped>
.demo-page-surface {
  min-width: 0;
}
</style>
