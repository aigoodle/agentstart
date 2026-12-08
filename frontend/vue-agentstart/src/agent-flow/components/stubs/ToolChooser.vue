<script setup lang="ts">
import CatalogChooser from '../../../ui/catalog/CatalogChooser.vue';

import { computed, ref } from 'vue';
import { ToolOutlined } from '@ant-design/icons-vue';
import { createAgentStartClient, type ToolCatalogItem } from '../../../client';
import { useAgentStartClient } from '../../../client/vue';
import { mergeAgentStartHeaders, useAgentStartConfig } from '../../../config';

const emit = defineEmits<{ (e: 'formSubmit', value: ToolCatalogItem[]): void }>();
const config = useAgentStartConfig();
const client = useAgentStartClient() ?? createAgentStartClient({
  baseUrl: config.apiBase ?? '/api',
  headers: () => mergeAgentStartHeaders(config.headers),
});
const open = ref(false);
const loading = ref(false);
const error = ref('');
const tools = ref<ToolCatalogItem[]>([]);
const selectedNames = ref<string[]>([]);
const items = computed(() => tools.value.map(tool => ({
  id: tool.name, name: tool.label || tool.name, description: tool.description,
  category: tool.category || tool.source || '内置', detail: tool.provider, keywords: tool.name,
})));

async function load() {
  loading.value = true;
  error.value = '';
  try { tools.value = await client.tools.list(); }
  catch (reason: any) { error.value = reason?.message || '工具目录加载失败'; }
  finally { loading.value = false; }
}
function showModal(selected: Array<string | { name?: string }> = []) {
  selectedNames.value = selected.map(item => typeof item === 'string' ? item : item.name)
    .filter((name): name is string => Boolean(name));
  open.value = true;
  void load();
}
function hideModal() { open.value = false; }
function submit(ids: string[]) {
  const byName = new Map(tools.value.map(tool => [tool.name, tool]));
  emit('formSubmit', ids.map(name => byName.get(name) ?? { name }));
  open.value = false;
}

defineExpose({ showModal, hideModal });
</script>

<template>
  <CatalogChooser v-model:open="open" title="选择工具" noun="工具" :icon="ToolOutlined" :items="items" :selected="selectedNames" :loading="loading" :error="error" @submit="submit" />
</template>
