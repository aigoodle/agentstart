<script setup lang="ts">
import { CheckCircleFilled } from '@ant-design/icons-vue'
import { useVisualMode } from '../composables/useVisualMode'

const { mode, set } = useVisualMode()
const styles = [
  { value: 'tech', label: '科技模式' },
  { value: 'normal', label: '普通模式' },
] as const
</script>

<template>
  <div class="visual" role="group" aria-label="视觉风格">
    <button v-for="style in styles" :key="style.value" type="button" :class="style.value"
      :aria-pressed="mode === style.value" @click="set(style.value)">
      <svg class="preview" viewBox="0 0 200 56" fill="none" aria-hidden="true">
        <rect class="surface" x="1" y="1" width="198" height="54" rx="5" />
        <path d="M49 1v54m0-40h150" stroke="var(--border)" />
        <rect x="9" y="8" width="24" height="4" rx="2" fill="currentColor" />
        <rect x="6" y="19" width="37" height="9" rx="2" fill="currentColor" opacity=".18" />
        <path d="M11 23.5h18" stroke="currentColor" stroke-width="2.5" stroke-linecap="round" />
        <path d="M11 35h23M11 45h16M60 8h30" stroke="var(--muted-foreground)" stroke-width="3" stroke-linecap="round" opacity=".45" />
        <g stroke="currentColor" stroke-width="1">
          <path v-if="style.value === 'tech'" d="M59 28l6-6h67v19l-6 6H59zM140 28l6-6h43v19l-6 6h-43z" />
          <g v-else stroke="var(--border)">
            <rect x="59" y="22" width="73" height="25" rx="5" />
            <rect x="140" y="22" width="49" height="25" rx="5" />
          </g>
          <path d="m66 40 15-8 13 4 10-7 8 4 12-6" stroke-width="1.6" stroke-linejoin="round" />
          <path d="M150 30h27m-27 8h17" stroke-width="3" opacity=".6" stroke-linecap="round" />
        </g>
      </svg>
      <span>{{ style.label }}<CheckCircleFilled v-if="mode === style.value" aria-hidden="true" /></span>
    </button>
  </div>
</template>

<style scoped>
.visual { display: flex; gap: 12px; }
button {
  flex: 1; min-width: 0; cursor: pointer; padding: 10px 11px 9px; font: inherit; font-size: 13px;
  color: var(--foreground); background: var(--muted); border: 1px solid var(--border); border-radius: 10px;
}
button:is(:hover, [aria-pressed=true]) { border-color: var(--as-highlight); }
button[aria-pressed=true] { background: color-mix(in srgb, var(--as-highlight) 7%, var(--card)); }
.preview { display: block; width: 100%; color: var(--as-highlight); }
.normal .preview { color: var(--muted-foreground); }
.surface { fill: var(--card); stroke: var(--border); }
.tech .surface { stroke: color-mix(in srgb, currentColor 45%, transparent); }
button > span { display: flex; align-items: center; justify-content: space-between; margin-top: 9px; line-height: 18px; }
.anticon { color: var(--as-highlight); font-size: 15px; }
</style>
