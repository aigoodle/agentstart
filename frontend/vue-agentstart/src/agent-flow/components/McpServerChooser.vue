<script setup lang="ts">
import { computed, ref } from 'vue';
import { ApiOutlined } from '@ant-design/icons-vue';
import { createAgentStartClient, type McpServerCatalogItem } from '../../client';
import { useAgentStartClient } from '../../client/vue';
import { mergeAgentStartHeaders, useAgentStartConfig } from '../../config';
import CatalogChooser from '../../ui/catalog/CatalogChooser.vue';

const emit = defineEmits<{ submit: [servers: McpServerCatalogItem[]] }>();
const config = useAgentStartConfig();
const client = useAgentStartClient() ?? createAgentStartClient({ baseUrl: config.apiBase ?? '/api', headers: () => mergeAgentStartHeaders(config.headers) });
const open = ref(false);
const loading = ref(false);
const error = ref('');
const servers = ref<McpServerCatalogItem[]>([]);
const selectedIds = ref<string[]>([]);
const items = computed(() => servers.value.map(server => ({
  id: server.id, name: server.name, description: `${server.transport} · ${server.toolCount ?? '待发现'} 个工具`,
  detail: server.enabled ? server.status || '已启用' : '已停用', disabled: !server.enabled,
})));
async function load() {
  loading.value = true;
  error.value = '';
  try { servers.value = await client.tools.listMcpServers(); }
  catch (reason: any) { error.value = reason?.message || 'MCP 服务加载失败'; }
  finally { loading.value = false; }
}
function showModal(selected: string[] = []) { selectedIds.value = [...selected]; open.value = true; void load(); }
function submit(ids: string[]) {
  emit('submit', ids.map(id => servers.value.find(server => server.id === id) ?? { id, name: id, transport: 'HTTP' as const, enabled: false, status: 'UNAVAILABLE' }));
}
defineExpose({ showModal });
</script>
<template>
  <CatalogChooser v-model:open="open" title="选择 MCP 服务" noun="服务" :icon="ApiOutlined" :items="items" :selected="selectedIds" :loading="loading" :error="error" @submit="submit" />
</template>
