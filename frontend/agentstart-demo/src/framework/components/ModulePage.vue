<script setup lang="ts">
import { useShell } from '../context'

defineProps<{ title: string; description?: string; demo?: boolean }>()
const { storage: { temporary } } = useShell()
</script>

<template>
  <div class="biz-page">
    <header class="biz-heading">
      <div>
        <h1>{{ title }}<small v-if="demo">本地演示</small></h1>
        <p v-if="description">{{ description }}</p>
      </div>
      <div v-if="$slots.actions" class="biz-actions"><slot name="actions" /></div>
    </header>
    <p v-if="temporary" role="status" class="biz-warning">无法写入浏览器存储，刷新页面后可能丢失本次修改。</p>
    <slot />
  </div>
</template>

<!-- Shared business styles also apply to dialogs rendered outside the page. -->
<style>
.biz-page { max-width: 1320px; margin-inline: auto; font-variant-numeric: tabular-nums; }
.biz-heading, .biz-heading h1, .biz-toolbar, .biz-actions {
  display: flex; flex-wrap: wrap; gap: 10px; align-items: center;
}
.biz-heading { justify-content: space-between; margin: 8px 0 24px; gap: 16px; }
.biz-heading h1 { font-size: clamp(21px, 2vw, 26px); font-weight: 600; line-height: 1.4; margin: 0; }
.biz-heading small {
  border: 1px solid var(--border); border-radius: 4px; padding: 2px 6px;
  font-size: 12px; font-weight: 400; color: var(--muted-foreground);
}
.biz-heading p { margin: 7px 0 0; color: var(--muted-foreground); line-height: 1.6; }
.biz-warning { color: var(--foreground); padding: 12px; background: var(--accent); }
.biz-toolbar { margin-bottom: 16px; }
.biz-panel, .biz-button, .biz-input {
  background: var(--card); color: var(--foreground); border: 1px solid var(--border);
  border-radius: var(--radius); box-sizing: border-box;
}
.biz-button, .biz-input { max-width: 100%; min-height: 36px; font: inherit; line-height: 1.45; padding: 7px 12px; }
.biz-input[type=search] { width: min(100%, 300px); }
.biz-button {
  display: inline-flex; justify-content: center; align-items: center; gap: 7px; cursor: pointer;
  text-decoration: none; white-space: nowrap; font-weight: 500;
}
.biz-button:hover:enabled, a.biz-button:hover { background: var(--accent); border-color: var(--as-highlight); }
.biz-button.is-primary { color: var(--primary-foreground); border-color: var(--primary); background: var(--primary); }
.biz-button.is-primary:hover:enabled, a.biz-button.is-primary:hover {
  background: color-mix(in srgb, var(--primary) 87%, var(--foreground)); border-color: transparent;
}
.biz-button:disabled { opacity: .5; cursor: not-allowed; }
.biz-input:focus, .biz-button:focus-visible { outline: 2px solid var(--ring); outline-offset: 2px; }
.biz-table-wrap { overflow-x: auto; border-radius: inherit; }
.biz-table { width: 100%; border-collapse: collapse; white-space: nowrap; text-align: left; }
.biz-table :is(th, td) { padding: 15px 18px; text-align: inherit; }
.biz-table th { font-weight: 500; color: var(--muted-foreground); background: color-mix(in srgb, var(--muted) 55%, transparent); }
.biz-table td { border-top: 1px solid var(--border); }
.biz-table tbody tr:hover { background: color-mix(in srgb, var(--as-highlight) 5%, transparent); }
.biz-table a { color: var(--as-highlight); text-decoration: none; }
.biz-table a:hover { text-decoration: underline; }
.biz-empty { padding: 54px 16px; text-align: center; color: var(--muted-foreground); }
@media (max-width: 600px) {
  .biz-heading { margin: 0 0 18px; }
  .biz-toolbar .biz-input[type=search] { width: 100%; }
  .biz-table :is(th, td) { padding: 12px; }
}
</style>
