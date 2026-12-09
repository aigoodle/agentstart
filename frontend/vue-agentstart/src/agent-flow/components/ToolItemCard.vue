<script setup lang="ts">
import { computed, ref } from 'vue';
import { ToolOutlined } from '@ant-design/icons-vue';
import { Button } from '../../ui';
import AgentToolParameters from './AgentToolParameters.vue';
import type { ToolCatalogItem, ToolResultPresentation } from '../../client';
import CatalogSelection from '../../ui/catalog/CatalogSelection.vue';
import ToolChooser from './stubs/ToolChooser.vue';

defineProps<{ nodeId?: string; configurable?: boolean }>();
const formState: any = defineModel();
const configuring = ref<ToolCatalogItem>();
function saveParameters(parameters: Record<string, unknown>, presentation?: ToolResultPresentation) {
  const tool = formState.value.tools.find((item: ToolCatalogItem) => item.name === configuring.value?.name);
  if (tool) {
    tool.presetParameters = parameters;
    if (presentation) tool.resultPresentation = presentation;
    else delete tool.resultPresentation;
  }
  configuring.value = undefined;
}
const toolChooserRef = ref<InstanceType<typeof ToolChooser>>();
const items = computed(() => (formState.value.tools || []).map((tool: ToolCatalogItem) => ({
  id: tool.name, name: tool.label || tool.name, enabled: tool.enabled ?? true,
  detail: configurableDetail(tool),
})));
function configurableDetail(tool: ToolCatalogItem) {
  const count = Object.keys(tool.presetParameters ?? {}).length;
  return [count ? `已预设 ${count} 个参数` : '', tool.resultPresentation?.format === 'IMAGE_PREVIEW'
    ? '图片预览' : tool.resultPresentation?.instructions ? '自定义结果提示' : ''].filter(Boolean).join(' · ') || undefined;
}
function toolChooserSubmit(tools: ToolCatalogItem[]) {
  const previous = new Map<string, ToolCatalogItem>((formState.value.tools || []).map((tool: ToolCatalogItem) => [tool.name, tool]));
  formState.value.tools = tools.map(tool => ({ ...previous.get(tool.name), ...tool, enabled: previous.get(tool.name)?.enabled ?? true }));
}
function openChooser() { toolChooserRef.value?.showModal(formState.value.tools || []); }
function removeTool(name: string) { formState.value.tools = formState.value.tools.filter((tool: ToolCatalogItem) => tool.name !== name); }
function setEnabled(name: string, enabled: boolean) {
  const tool = formState.value.tools.find((item: ToolCatalogItem) => item.name === name);
  if (tool) tool.enabled = enabled;
}
</script>
<template>
  <CatalogSelection title="工具" noun="工具" :icon="ToolOutlined" :items="items" @choose="openChooser" @remove="removeTool" @enabled="setEnabled">
    <template #actions="{ item }">
      <Button v-if="configurable" type="text" size="small" :aria-label="`配置${item.name}参数`"
        @click="configuring = formState.tools.find((tool: ToolCatalogItem) => tool.name === item.id)">参数</Button>
    </template>
  </CatalogSelection>
  <AgentToolParameters v-if="configuring" :tool="configuring" :node-id="nodeId"
    @save="saveParameters" @close="configuring = undefined" />
  <ToolChooser ref="toolChooserRef" @form-submit="toolChooserSubmit" />
</template>
