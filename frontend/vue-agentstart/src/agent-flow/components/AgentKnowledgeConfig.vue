<script setup lang="ts">
import { computed, onMounted, ref } from 'vue';
import { DatabaseOutlined } from '@ant-design/icons-vue';
import { createAgentStartClient } from '../../client';
import type { DatasetWire } from '../../client/knowledge';
import { useAgentStartClient } from '../../client/vue';
import { mergeAgentStartHeaders, useAgentStartConfig } from '../../config';
import { InputNumber, Textarea } from '../../ui';
import CatalogChooser from '../../ui/catalog/CatalogChooser.vue';
import CatalogSelection from '../../ui/catalog/CatalogSelection.vue';
import WfField from '../workflow/WfField.vue';
import AgentResourceVariable from './AgentResourceVariable.vue';

defineProps<{ nodeId?: string }>();

const model = defineModel<any>({ required: true });
model.value.datasetIds ??= [];
model.value.ragConfig = { promptSupplement: '', maxQueries: 6, maxRounds: 3, topK: 6, ...model.value.ragConfig };
const config = useAgentStartConfig();
const client = useAgentStartClient() ?? createAgentStartClient({ baseUrl: config.apiBase ?? '/api', headers: () => mergeAgentStartHeaders(config.headers) });
const datasets = ref<DatasetWire[]>([]);
const open = ref(false);
const loading = ref(false);
const error = ref('');
const items = computed(() => datasets.value.map(dataset => ({ id: dataset.id, name: dataset.name, description: dataset.description })));
const selected = computed(() => model.value.datasetIds.map((id: string) => items.value.find(item => item.id === id) ?? { id, name: id }));
async function load() {
  loading.value = true;
  error.value = '';
  try { datasets.value = await client.knowledge.listDatasets(); }
  catch (reason: any) { error.value = reason?.message ?? '知识库目录加载失败'; }
  finally { loading.value = false; }
}
function choose() { open.value = true; void load(); }
function remove(id: string) { model.value.datasetIds = model.value.datasetIds.filter((value: string) => value !== id); }
onMounted(load);
</script>
<template>
  <div class="agent-knowledge-config">
    <CatalogSelection title="知识库" noun="知识库" :icon="DatabaseOutlined" :items="selected" @choose="choose" @remove="remove">
      <template v-if="nodeId" #title-extra><AgentResourceVariable v-model="model.datasetIdsVariable" :node-id="nodeId" noun="知识库" /></template>
    </CatalogSelection>
    <small v-if="nodeId && model.datasetIdsVariable">参数支持知识库 ID 或 ID 数组；与已选知识库合并检索。</small>
    <small v-if="error" class="knowledge-error">{{ error }}</small>
    <div v-if="model.datasetIds.length || model.datasetIdsVariable" class="knowledge-settings">
      <p>Agent 会将用户问题拆解为一个或多个检索问题，查询所选知识库；结果不足时继续改写补查。</p>
      <WfField title="检索提示词补充">
        <Textarea v-model:value="model.ragConfig.promptSupplement" :rows="4" placeholder="例如：优先检索现行制度；涉及多个产品时分别查询，保留产品型号和日期条件。" />
        <template #hint>补充到内置检索提示词后，指导问题生成与补查。留空使用内置规则。</template>
      </WfField>
      <div class="knowledge-limits">
        <WfField title="最多检索问题"><InputNumber v-model:value="model.ragConfig.maxQueries" :min="1" :max="12" :precision="0" /></WfField>
        <WfField title="最多检索轮次"><InputNumber v-model:value="model.ragConfig.maxRounds" :min="1" :max="6" :precision="0" /></WfField>
        <WfField title="每次召回条数"><InputNumber v-model:value="model.ragConfig.topK" :min="1" :max="20" :precision="0" /></WfField>
      </div>
    </div>
    <CatalogChooser v-model:open="open" title="选择知识库" noun="知识库" :icon="DatabaseOutlined" :items="items" :selected="model.datasetIds" :loading="loading" :error="error" @submit="model.datasetIds = $event" />
  </div>
</template>
<style scoped>
.agent-knowledge-config { min-width: 0; }
.knowledge-settings { display: flex; flex-direction: column; gap: 12px; margin-top: 12px; }
.knowledge-settings p { margin: 0; font-size: 12px; line-height: 1.6; color: var(--muted-foreground); }
.knowledge-settings :deep(.wf-field + .wf-field) { margin-top: 0; }
.knowledge-limits { display: grid; grid-template-columns: repeat(auto-fit, minmax(110px, 1fr)); gap: 12px; }
.knowledge-error { display: block; margin-top: 8px; color: var(--destructive); }
</style>
