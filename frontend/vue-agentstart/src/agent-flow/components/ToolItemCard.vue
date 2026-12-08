<script setup lang="ts">
import { computed, ref } from 'vue';
import { ToolOutlined } from '@ant-design/icons-vue';
import type { ToolCatalogItem } from '../../client';
import CatalogSelection from '../../ui/catalog/CatalogSelection.vue';
import ToolChooser from './stubs/ToolChooser.vue';

const formState: any = defineModel();
const toolChooserRef = ref<InstanceType<typeof ToolChooser>>();
const items = computed(() => (formState.value.tools || []).map((tool: ToolCatalogItem) => ({
  id: tool.name, name: tool.label || tool.name, enabled: tool.enabled ?? true,
})));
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
  <CatalogSelection title="工具" noun="工具" :icon="ToolOutlined" :items="items" @choose="openChooser" @remove="removeTool" @enabled="setEnabled" />
  <ToolChooser ref="toolChooserRef" @form-submit="toolChooserSubmit" />
</template>
