<script setup lang="ts">
import { DesktopOutlined } from '@ant-design/icons-vue'
import { useTheme, type ThemeMode } from '../composables/useTheme'

const { mode, set } = useTheme()
const modes: { value: ThemeMode; label: string }[] = [
  { value: 'light', label: '明亮' }, { value: 'dark', label: '暗黑' }, { value: 'system', label: '跟随系统' },
]
</script>

<template>
  <div role="group" aria-label="颜色模式" class="modes">
    <button v-for="item in modes" :key="item.value" type="button"
      :aria-pressed="mode === item.value" @click="set(item.value)">
      <DesktopOutlined v-if="item.value === 'system'" aria-hidden="true" />
      <svg v-else width="16" height="16" viewBox="0 0 24 24" stroke="currentColor" stroke-width="1.8"
        stroke-linecap="round" fill="none" aria-hidden="true">
        <g v-if="item.value === 'light'">
          <circle cx="12" cy="12" r="4" />
          <path d="M12 2v2m0 16v2M2 12h2m16 0h2M5 5l1.5 1.5m11 11L19 19M5 19l1.5-1.5m11-11L19 5" />
        </g>
        <path v-else stroke-linejoin="round" d="M20.7 13a9 9 0 1 1-9.8-9.7 7 7 0 0 0 9.8 9.7Z" />
      </svg>
      {{ item.label }}
    </button>
  </div>
</template>

<style scoped>
.modes { display: flex; padding: 4px; gap: 3px; border: 1px solid var(--border); border-radius: 10px; background: var(--muted); }
button {
  display: flex; flex: 1; align-items: center; justify-content: center; gap: 7px; padding: 0;
  height: 35px; color: var(--muted-foreground); background: transparent; cursor: pointer;
  border: none; border-radius: 7px; font: inherit; font-size: 13px; white-space: nowrap;
}
button:hover { color: var(--foreground); }
button[aria-pressed=true] {
  color: var(--as-highlight); background: var(--card); font-weight: 600;
  box-shadow: 0 1px 5px #0002, inset 0 0 0 1px color-mix(in srgb, currentColor 18%, transparent);
}
@media (max-width: 390px) { button { font-size: 12px; gap: 4px; } }
</style>
