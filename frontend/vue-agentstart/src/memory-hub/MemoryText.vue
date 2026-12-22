<script setup lang="ts">
import { computed } from 'vue';

const props = defineProps<{ content: string; keyword: string; preview?: boolean }>();
const parts = computed(() => {
  let text = props.content || '（内容为空）';
  const index = text.toLowerCase().indexOf(props.keyword.toLowerCase());
  if (props.preview) {
    const start = Math.max(0, index - 25);
    text = (start ? '…' : '') + text.slice(start, start + 340) + (text.length > start + 340 ? '…' : '');
    text = text.replace(/\s+/g, ' ');
  }
  if (!props.keyword || index < 0) return [text];
  const escaped = props.keyword.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
  // Keep the entire document readable even when a common character matches thousands of times.
  const fragments: string[] = [];
  let offset = 0;
  for (const hit of text.matchAll(new RegExp(escaped, 'ig'))) {
    fragments.push(text.slice(offset, hit.index), hit[0]);
    offset = hit.index! + hit[0].length;
    if (fragments.length >= 400) break;
  }
  fragments.push(text.slice(offset));
  return fragments;
});
</script>
<template>
  <span class="memory-text" :class="{ preview }">
    <template v-for="(part, i) in parts" :key="i"><mark v-if="i % 2">{{ part }}</mark><template v-else>{{ part }}</template></template>
  </span>
</template>
<style scoped>
.memory-text { display: block; white-space: pre-wrap; overflow-wrap: anywhere; font-size: 14px; line-height: 1.75; }
.preview { display: -webkit-box; -webkit-line-clamp: 2; -webkit-box-orient: vertical; overflow: hidden; white-space: normal; line-height: 1.65; }
mark { background: color-mix(in srgb, var(--as-warning) 32%, transparent); color: inherit; border-radius: 2px; }
</style>
