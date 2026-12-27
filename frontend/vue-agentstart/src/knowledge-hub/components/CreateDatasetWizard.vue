<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ShadcnSelect as Select } from '../../ui/components/ShadcnSelect';
import { Button } from '../../ui/shadcn/button';
import type { ChunkPreview, DatasetCardItem, DocumentRow, EmbeddingModelOption, KnowledgeHubApi, ProcessRule, RagCapabilities, RetrievalConfig } from '../types';
import { policyErrorMessage, restorePolicy, retrievalConfigFromPolicy } from '../retrievalPolicy';
import AddDocumentsWizard from './AddDocumentsWizard.vue';
import RagPolicyEditor from './RagPolicyEditor.vue';

const props = defineProps<{
  open: boolean;
  embeddingModels?: EmbeddingModelOption[];
  rerankModels?: Array<{ id: string; label: string }>;
  previewChunks?: (file: File, rule: ProcessRule, limit?: number) => Promise<ChunkPreview>;
  getRagCapabilities?: () => Promise<RagCapabilities>;
  createDataset?: (request: Parameters<KnowledgeHubApi['createDataset']>[0]) => Promise<DatasetCardItem>;
  uploadDocument?: (id: string, file: File, rule?: ProcessRule) => Promise<DocumentRow | void>;
  reparseDocument?: (id: string, documentId: string) => Promise<DocumentRow>;
  replayIngestionJob?: (id: string, documentId: string) => Promise<boolean>;
}>();
const emit = defineEmits<{
  (e: 'update:open', value: boolean): void;
  (e: 'create', payload: {
    name: string;
    description: string;
    files: File[];
    indexingTechnique: 'HIGH_QUALITY';
    embeddingModelId: string;
    processRule: ProcessRule;
    retrievalConfig: RetrievalConfig;
  }): void;
  (e: 'finished', datasetId: string): void;
  (e: 'skip-to-empty'): void;
}>();

const embedding = ref('');
const capabilities = ref<RagCapabilities>();
const loading = ref(false);
const loadError = ref('');
const initialPolicy = () => restorePolicy({ method: 'VECTOR', topK: 3, maxChunksPerDocument: 3 });
const policy = ref(initialPolicy());
let generation = 0;
async function loadCapabilities() {
  const current = ++generation;
  loadError.value = '';
  loading.value = true;
  try {
    const caps = await props.getRagCapabilities?.();
    if (generation !== current) return;
    capabilities.value = caps;
    if (caps && !caps.retrievalChannels.includes('VECTOR')) {
      policy.value.retrieval.channels = caps.retrievalChannels.slice(0, 1);
    }
  } catch (e) {
    if (generation === current) loadError.value = e instanceof Error ? e.message : String(e);
  } finally {
    if (generation === current) loading.value = false;
  }
}
watch(() => props.open, open => {
  embedding.value = '';
  if (!open) { generation++; return; }
  policy.value = initialPolicy();
  capabilities.value = undefined;
  void loadCapabilities();
}, { immediate: true });
watch([() => props.open, () => props.embeddingModels], ([open, models]) => {
  if (!open || models?.some(item => item.id === embedding.value)) return;
  embedding.value = models?.find(item => item.isDefault)?.id ?? models?.[0]?.id ?? '';
}, { immediate: true });
const settingsError = computed(() => loadError.value || (!embedding.value
  ? '请先配置并选择 Embedding 模型。' : policyErrorMessage(policy.value, capabilities.value)));

async function create(processRule: ProcessRule, _makeDefault: boolean, files: File[], name: string) {
  const request = {
    name, description: '', indexingTechnique: 'HIGH_QUALITY' as const,
    embeddingModelId: embedding.value, processRule,
    retrievalConfig: retrievalConfigFromPolicy(policy.value),
  };
  if (!props.createDataset) {
    // Standalone event-based hosts own their upload lifecycle and close on success.
    emit('create', { ...request, files });
    return;
  }
  const created = await props.createDataset(request);
  if (!created?.id) throw new Error('创建响应中缺少知识库 ID，请刷新列表确认。');
  return created.id;
}
</script>

<template>
  <AddDocumentsWizard :open="open" creating :prepare="create" :preview-chunks="previewChunks"
    :upload-document="uploadDocument" :reparse-document="reparseDocument" :replay-ingestion-job="replayIngestionJob"
    :busy="loading" :settings-error="settingsError" @finished="emit('finished', $event)"
    @update:open="emit('update:open', $event)" @skip-to-empty="emit('skip-to-empty')">
    <template #settings>
      <label class="kh-embedding">Embedding 模型
        <Select v-model="embedding" placeholder="选择模型" aria-label="Embedding 模型">
          <option v-for="model in embeddingModels" :key="model.id" :value="model.id">{{ model.label }}</option>
        </Select>
      </label>
      <p v-if="loading" role="status">加载检索能力…</p>
      <Button v-else-if="loadError || capabilities?.retrievalChannels.length === 0" variant="outline" @click="loadCapabilities">重新加载检索能力</Button>
      <RagPolicyEditor v-else v-model="policy" :capabilities="capabilities" :rerank-models="rerankModels" />
    </template>
  </AddDocumentsWizard>
</template>

<style scoped>
.kh-embedding { display: grid; gap: 8px; border-top: 1px solid var(--kh-color-divider); padding-top: 16px; }
</style>
