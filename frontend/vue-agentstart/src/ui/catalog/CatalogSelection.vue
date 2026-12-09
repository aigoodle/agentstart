<script setup lang="ts">
import { h, type Component } from 'vue';
import { PlusOutlined, DeleteOutlined } from '@ant-design/icons-vue';
import { Button, Switch } from '..';

defineProps<{
  noun: string;
  title?: string;
  icon: Component;
  items: { id: string; name: string; detail?: string; enabled?: boolean }[];
  disabled?: boolean;
}>();
const emit = defineEmits<{
  choose: [];
  remove: [id: string];
  enabled: [id: string, value: boolean];
}>();
</script>
<template>
  <div class="catalog-selection">
    <div class="selection-header">
      <div class="selection-heading"><b v-if="title" class="selection-title">{{ title }}</b><slot name="title-extra" /><span>已选择 {{ items.length }} 个{{ noun }}</span></div>
      <Button size="small" type="primary" :icon="h(PlusOutlined)" :disabled="disabled" :title="`添加${noun}`" :aria-label="`添加${noun}`" @click="emit('choose')" />
    </div>
    <div v-if="!items.length" class="selection-empty">尚未添加{{ noun }}</div>
    <div v-else class="selection-list">
      <div v-for="item in items" :key="item.id" class="selection-row">
        <span class="selection-icon"><component :is="icon" /></span>
        <span class="selection-copy"><b :title="item.name">{{ item.name }}</b><small v-if="item.detail">{{ item.detail }}</small></span>
        <slot name="actions" :item="item" />
        <Switch v-if="item.enabled !== undefined" :checked="item.enabled" :disabled="disabled" :aria-label="`启用${item.name}`" @update:checked="emit('enabled', item.id, $event)" />
        <Button :icon="h(DeleteOutlined)" type="text" size="small" danger :disabled="disabled" :aria-label="`移除${item.name}`" @click="emit('remove', item.id)" />
      </div>
    </div>
  </div>
</template>
<style scoped>
.catalog-selection { display: flex; flex-direction: column; gap: 8px; }
.selection-header { display: flex; align-items: center; justify-content: space-between; gap: 8px; }
.selection-heading { display: flex; align-items: baseline; gap: 8px; min-width: 0; white-space: nowrap; }
.selection-title { font-size: 12px; font-weight: 600; color: var(--foreground); }
.selection-heading > span { font-size: 12px; color: var(--muted-foreground); }
.selection-empty { padding: 20px 16px; text-align: center; font-size: 12px; color: var(--muted-foreground); background: var(--muted); border: 1px dashed var(--border); border-radius: 6px; }
.selection-list { display: flex; flex-direction: column; gap: 4px; }
.selection-row { display: flex; align-items: center; gap: 8px; padding: 6px 10px; background: var(--background); border: 1px solid var(--border); border-radius: 6px; }
.selection-icon { display: grid; place-items: center; flex-shrink: 0; width: 24px; height: 24px; color: var(--primary); background: color-mix(in srgb, var(--primary) 10%, var(--background)); border-radius: 6px; }
.selection-copy { display: flex; flex: 1; min-width: 0; flex-direction: column; gap: 2px; }
.selection-copy b { overflow: hidden; text-overflow: ellipsis; white-space: nowrap; font-size: 12px; font-weight: 500; }
.selection-copy small { font-size: 11px; color: var(--muted-foreground); }
</style>
