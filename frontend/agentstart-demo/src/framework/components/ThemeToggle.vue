<script setup lang="ts">
import { UiButton } from 'vue-agent-start/shell'
import { useTheme } from '../composables/useTheme'
const { isDark, toggle } = useTheme()
</script>

<template>
  <UiButton variant="ghost" size="icon" type="button"
    :title="isDark ? '切换到明亮模式' : '切换到暗黑模式'"
    :aria-label="isDark ? '切换到明亮模式' : '切换到暗黑模式'" @click="toggle">
    <svg viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" fill="none" aria-hidden="true">
      <g v-if="isDark">
        <circle cx="12" cy="12" r="4" />
        <path d="M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.5 1.5m11 11L19 19M5 19l1.5-1.5m11-11L19 5" />
      </g>
      <path v-else stroke-linejoin="round" d="M20.7 13a9 9 0 1 1-9.8-9.7 7 7 0 0 0 9.8 9.7Z" />
    </svg>
  </UiButton>
</template>
