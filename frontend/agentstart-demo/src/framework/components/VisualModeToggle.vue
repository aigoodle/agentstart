<script setup lang="ts">
import { AppstoreOutlined, RadarChartOutlined } from '@ant-design/icons-vue'
import { UiButton } from 'vue-agent-start/shell'
import { useVisualMode } from '../composables/useVisualMode'

const { isTech, set } = useVisualMode()
</script>

<template>
  <div class="as-management-segments visual-toggle" role="group" aria-label="视觉风格">
    <UiButton variant="ghost" title="科技模式" aria-label="科技模式" :aria-pressed="isTech" @click="set('tech')">
      <RadarChartOutlined />科技
    </UiButton>
    <UiButton variant="ghost" title="普通模式" aria-label="普通模式" :aria-pressed="!isTech" @click="set('normal')">
      <AppstoreOutlined />普通
    </UiButton>
  </div>
</template>

<style scoped>
.visual-toggle { flex-wrap: nowrap; flex: none; gap: 2px; background: var(--muted); }
.visual-toggle button { height: 28px; padding: 0 10px; gap: 6px; }
.visual-toggle button[aria-pressed='true'] {
  background: var(--card);
  box-shadow: 0 1px 4px rgb(10 25 50 / 14%);
}
[data-visual='tech'] .visual-toggle button[aria-pressed='true'] {
  background: color-mix(in srgb, var(--as-highlight) 13%, var(--card));
}
@media (max-width: 470px) {
  .visual-toggle button { padding: 0 8px; }
  .visual-toggle .anticon { display: none; }
}
</style>
