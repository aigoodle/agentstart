<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ApiOutlined } from '@ant-design/icons-vue';
import { createAgentStartClient, type McpServerCatalogItem } from '../../client';
import { useAgentStartClient } from '../../client/vue';
import { mergeAgentStartHeaders, useAgentStartConfig } from '../../config';
import SkillSelect from '../../skill-hub/SkillSelect.vue';
import AgentResourceVariable from './AgentResourceVariable.vue';
import CatalogSelection from '../../ui/catalog/CatalogSelection.vue';
import ToolItemCard from './ToolItemCard.vue';
import McpServerChooser from './McpServerChooser.vue';

defineProps<{ nodeId?: string; toolParameters?: boolean }>();
const model = defineModel<any>({ required: true });
watch(() => model.value, value => {
  value.tools ??= [];
  value.skillIds ??= [];
  value.agentParameters ??= {};
  value.agentParameters.mcpServers ??= [];
}, { immediate: true });
const config = useAgentStartConfig();
const client = useAgentStartClient() ?? createAgentStartClient({ baseUrl: config.apiBase ?? '/api', headers: () => mergeAgentStartHeaders(config.headers) });
const chooser = ref<InstanceType<typeof McpServerChooser>>();
const error = ref('');
const mcpItems = computed(() => model.value.agentParameters.mcpServers.map((server: McpServerCatalogItem) => ({ id: server.id, name: server.name, detail: server.transport })));
function chooseMcp() { chooser.value?.showModal(model.value.agentParameters.mcpServers.map((server: McpServerCatalogItem) => server.id)); }
async function selectMcp(servers: McpServerCatalogItem[]) {
  error.value = '';
  const previous = new Map<string, McpServerCatalogItem>(model.value.agentParameters.mcpServers.map((server: McpServerCatalogItem) => [server.id, server]));
  model.value.agentParameters.mcpServers = servers.map(server => previous.has(server.id) && server.status === 'UNAVAILABLE' ? previous.get(server.id) : server);
  const selectedIds = new Set(servers.map(server => server.id));
  try {
    const catalog = await client.tools.list();
    const previousTools = new Map<string, any>(model.value.tools.map((tool: any) => [tool.name, tool]));
    model.value.tools = [
      ...model.value.tools.filter((tool: any) => !tool.mcpServerId),
      ...catalog.filter(tool => tool.mcpServerId && selectedIds.has(tool.mcpServerId))
        .map(tool => ({ ...previousTools.get(tool.name), ...tool, enabled: previousTools.get(tool.name)?.enabled ?? true })),
    ];
  } catch {
    model.value.tools = model.value.tools.filter((tool: any) => !tool.mcpServerId || selectedIds.has(tool.mcpServerId));
    error.value = 'MCP 工具加载失败，请重新选择服务重试。';
  }
}
function removeMcp(id: string) {
  model.value.agentParameters.mcpServers = model.value.agentParameters.mcpServers.filter((server: McpServerCatalogItem) => server.id !== id);
  model.value.tools = model.value.tools.filter((tool: any) => tool.mcpServerId !== id);
}
</script>
<template>
  <div class="agent-capabilities">
    <ToolItemCard v-model="model" :node-id="nodeId" :configurable="toolParameters" />
    <SkillSelect v-model="model.skillIds" title="Skill">
      <template v-if="nodeId" #title-extra><AgentResourceVariable v-model="model.skillIdsVariable" :node-id="nodeId" noun="Skill" /></template>
    </SkillSelect>
    <small v-if="nodeId && model.skillIdsVariable">参数支持 Skill ID 或编码，也可传数组；与已选技能合并使用。</small>
    <CatalogSelection title="MCP Server" noun="服务" :icon="ApiOutlined" :items="mcpItems" @choose="chooseMcp" @remove="removeMcp" />
    <small v-if="error" class="capability-error">{{ error }}</small>
    <McpServerChooser ref="chooser" @submit="selectMcp" />
  </div>
</template>
<style scoped>
.agent-capabilities { display: flex; flex-direction: column; gap: 16px; min-width: 0; }
.capability-error { color: var(--destructive); font-size: 12px; }
</style>
