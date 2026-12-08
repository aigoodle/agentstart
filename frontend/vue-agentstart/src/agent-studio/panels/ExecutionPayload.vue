<script setup lang="ts">
import { computed, ref } from 'vue';
import { CheckOutlined, CopyOutlined } from '@ant-design/icons-vue';
const props = defineProps<{ title: string; value?: unknown; emptyText?: string }>();
const copied = ref(false);
const content = computed(() => {
  if (props.value == null || props.value === '') return '';
  if (typeof props.value === 'string') {
    try { return JSON.stringify(JSON.parse(props.value), null, 2); } catch { return props.value; }
  }
  return JSON.stringify(props.value, null, 2) ?? '';
});
async function copy() {
  try { await navigator.clipboard.writeText(content.value); copied.value = true; }
  catch { copied.value = false; }
}
</script>
<template>
  <section class="payload">
    <header class="payload-head"><span>{{ title }}</span><button v-if="content" type="button" class="payload-copy" :aria-label="`复制${title}`" @click="copy"><CheckOutlined v-if="copied" /><CopyOutlined v-else />{{ copied ? '已复制' : '复制' }}</button></header>
    <pre v-if="content" class="payload-code">{{ content }}</pre>
    <div v-else class="payload-empty">{{ emptyText || '未记录内容' }}</div>
  </section>
</template>
<style scoped>
.payload { min-width: 0; border: 1px solid var(--as-border, var(--border)); border-radius: 8px; overflow: hidden; background: var(--as-bg, var(--background)); }
.payload-head { min-height: 36px; padding: 0 12px; display: flex; align-items: center; justify-content: space-between; gap: 8px; background: var(--as-bg-layout, var(--muted)); border-bottom: 1px solid var(--as-border, var(--border)); font-size: 12px; font-weight: 600; color: var(--as-text-secondary, var(--muted-foreground)); }
.payload-copy { display: inline-flex; align-items: center; gap: 5px; border: 0; background: transparent; color: inherit; font-size: 11px; font-weight: 400; cursor: pointer; padding: 5px 0 5px 8px; }
.payload-copy:hover { color: var(--as-primary, var(--primary)); }
.payload-copy:focus-visible { outline: 2px solid var(--as-primary, var(--primary)); outline-offset: 2px; }
.payload-code { margin: 0; padding: 14px; max-height: 320px; overflow: auto; white-space: pre-wrap; overflow-wrap: anywhere; font: 12px/1.8 ui-monospace, SFMono-Regular, Consolas, monospace; color: var(--as-text, var(--foreground)); tab-size: 2; }
.payload-empty { padding: 24px 14px; color: var(--as-text-secondary, var(--muted-foreground)); font-size: 12px; }
</style>
