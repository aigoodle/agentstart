<script setup lang="ts">
import CollapsibleSection from '../../ui/components/CollapsibleSection.vue';
import { ShadcnBoolean as AsShadcnBoolean } from '../../ui/components/ShadcnBoolean';

import { Input as AsShadcnInput } from '../../ui/shadcn/input';
import { ShadcnSelect as AsShadcnSelect } from '../../ui/components/ShadcnSelect';

import { computed } from 'vue';
import type { RagCapabilities, RagPolicy, RagRetrievalChannel } from '../types';
const props = defineProps<{ modelValue: RagPolicy; capabilities?: RagCapabilities; rerankModels?: Array<{ id: string; label: string }> }>();
const emit = defineEmits<{ (e: 'update:modelValue', value: RagPolicy): void }>();
const availableChannels = computed<RagRetrievalChannel[]>(() => [...new Set([
  ...(props.capabilities?.retrievalChannels || ['VECTOR']), ...props.modelValue.retrieval.channels,
])] as RagRetrievalChannel[]);
const queryLabels: Record<string, string> = { DIRECT: '直接检索', MULTI_QUERY: '多查询扩展', HYDE: '假设文档', STEP_BACK: '回退提问', DECOMPOSITION: '问题拆解' };
const channelLabels: Record<string, string> = { VECTOR: '向量检索', SPARSE: '全文检索', RAPTOR: '层次摘要', GRAPH: '图谱检索', MULTIMODAL: '多模态检索' };
function update(section: keyof RagPolicy, key: string, value: unknown) {
  if (typeof value === 'number' && (!Number.isFinite(value) || value < 0)) return;
  const next: RagPolicy = JSON.parse(JSON.stringify(props.modelValue));
  (next[section] as unknown as Record<string, unknown>)[key] = value;
  if (section === 'queryPlanning' && key === 'strategy' && value !== 'DIRECT' && next.queryPlanning.maxQueries === 1) {
    next.queryPlanning.maxQueries = 3;
    next.budget.maxQueries = Math.max(3, next.budget.maxQueries);
  }
  if (section === 'rerank' && key === 'enabled' && value && props.capabilities?.rerankers?.length &&
      !props.capabilities.rerankers.includes(next.rerank.provider ?? 'score')) {
    next.rerank.provider = props.capabilities.rerankers[0];
  }
  if (section === 'rerank' && key === 'topN') next.budget.maxEvidenceItems = Math.max(Number(value), next.budget.maxEvidenceItems);
  emit('update:modelValue', next);
}
function toggleChannel(channel: RagRetrievalChannel, checked: boolean) {
  const channels = new Set(props.modelValue.retrieval.channels);
  if (!checked && channels.size === 1) return;
  checked ? channels.add(channel) : channels.delete(channel);
  const next: RagPolicy = JSON.parse(JSON.stringify(props.modelValue));
  next.retrieval.channels = [...channels];
  if (channels.size > 1 && next.fusion.method === 'NONE' && props.capabilities?.fusionMethods.includes('RRF')) next.fusion.method = 'RRF';
  if (channels.size === 1) next.fusion.method = 'NONE';
  emit('update:modelValue', next);
}
const unavailable = (channel: RagRetrievalChannel) => !!props.capabilities && !props.capabilities.retrievalChannels.includes(channel);
</script>

<template>
  <div class="rag-policy">
    <fieldset class="rag-channels"><legend>召回方式</legend>
      <div class="rag-channel-options">
      <label v-for="channel in availableChannels" :key="channel" class="rag-channel" :class="{ selected: modelValue.retrieval.channels.includes(channel) }">
        <AsShadcnBoolean type="checkbox" :checked="modelValue.retrieval.channels.includes(channel)" :disabled="unavailable(channel) && !modelValue.retrieval.channels.includes(channel)" @change="toggleChannel(channel, ($event.target as HTMLInputElement).checked)" />
        {{ channelLabels[channel] || channel }}<small v-if="unavailable(channel)">未启用</small>
      </label>
      </div>
    </fieldset>
    <div class="rag-fields">
      <label><span class="rag-field-label">返回片段数 · Top K</span><AsShadcnInput type="number" min="1" max="100" :value="modelValue.rerank.topN" @change="update('rerank', 'topN', Math.min(100, Math.max(1, Number(($event.target as HTMLInputElement).value))))" /></label>
      <label><span class="rag-field-label">每路候选数量</span><AsShadcnInput type="number" min="1" max="500" :value="modelValue.retrieval.candidateLimitPerQuery" @change="update('retrieval', 'candidateLimitPerQuery', Math.min(500, Math.max(1, Number(($event.target as HTMLInputElement).value))))" /></label>
      <label v-if="modelValue.retrieval.channels.includes('VECTOR')"><span class="rag-field-label">向量相似度阈值</span><AsShadcnInput type="number" min="0" max="1" step="0.05" :value="modelValue.retrieval.scoreThreshold ?? 0" @change="update('retrieval', 'scoreThreshold', Math.min(1, Math.max(0, Number(($event.target as HTMLInputElement).value))))" /><small>0 表示不限制</small></label>
      <label><span class="rag-field-label">单文档片段上限</span><AsShadcnInput type="number" min="0" max="100" :value="modelValue.retrieval.maxChunksPerDocument ?? 0" @change="update('retrieval', 'maxChunksPerDocument', Math.max(0, Number(($event.target as HTMLInputElement).value)))" /><small>0 表示不限制</small></label>
    </div>
    <div class="rag-rerank">
      <label class="rag-toggle"><AsShadcnBoolean type="checkbox" :checked="modelValue.rerank.enabled" :disabled="!modelValue.rerank.enabled && capabilities?.rerankers?.length === 0" @change="update('rerank', 'enabled', ($event.target as HTMLInputElement).checked)" />启用重排序</label>
      <div v-if="modelValue.rerank.enabled" class="rag-fields">
        <label><span class="rag-field-label">重排方式</span><AsShadcnSelect :value="modelValue.rerank.provider || 'score'" @change="update('rerank', 'provider', ($event.target as HTMLSelectElement).value)"><option v-for="name in (capabilities?.rerankers || ['score'])" :key="name" :value="name">{{ name === 'score' ? '按检索得分排序' : name === 'model' ? '对话模型重排' : name === 'weighted' ? '按得分与文本长度加权' : name }}</option></AsShadcnSelect></label>
        <label v-if="modelValue.rerank.provider === 'model'"><span class="rag-field-label">重排模型（LLM）</span><AsShadcnSelect v-if="rerankModels?.length" :value="modelValue.rerank.model || ''" @change="update('rerank', 'model', ($event.target as HTMLSelectElement).value)"><option value="" disabled>选择模型</option><option v-for="model in rerankModels" :key="model.id" :value="model.id">{{ model.label }}</option></AsShadcnSelect><AsShadcnInput v-else :value="modelValue.rerank.model" placeholder="填写模型 ID" @input="update('rerank', 'model', ($event.target as HTMLInputElement).value)" /></label>
        <label><span class="rag-field-label">重排候选池</span><AsShadcnInput type="number" min="1" max="500" :value="modelValue.rerank.candidateLimit" @change="update('rerank', 'candidateLimit', Math.max(1, Number(($event.target as HTMLInputElement).value)))" /></label>
      </div>
    </div>
    <CollapsibleSection class="rag-advanced">
      <template #trigger>查询规划、融合与上下文</template>

      <div class="rag-advanced-body">
      <div class="rag-fields">
        <label><span class="rag-field-label">查询规划</span><AsShadcnSelect :value="modelValue.queryPlanning.strategy" @change="update('queryPlanning', 'strategy', ($event.target as HTMLSelectElement).value)"><option v-for="strategy in (capabilities?.queryStrategies || ['DIRECT'])" :key="strategy" :value="strategy">{{ queryLabels[strategy] || strategy }}</option></AsShadcnSelect></label>
        <label v-if="modelValue.queryPlanning.strategy !== 'DIRECT'"><span class="rag-field-label">规划模型 ID</span><AsShadcnInput :value="modelValue.queryPlanning.modelId" placeholder="填写模型 ID" @input="update('queryPlanning', 'modelId', ($event.target as HTMLInputElement).value)" /></label>
        <label v-if="modelValue.queryPlanning.strategy !== 'DIRECT'"><span class="rag-field-label">最多查询数</span><AsShadcnInput type="number" min="1" max="10" :value="modelValue.queryPlanning.maxQueries" @change="update('queryPlanning', 'maxQueries', Math.min(10, Math.max(1, Number(($event.target as HTMLInputElement).value))))" /></label>
        <label><span class="rag-field-label">结果融合</span><AsShadcnSelect :value="modelValue.fusion.method" @change="update('fusion', 'method', ($event.target as HTMLSelectElement).value)"><option v-for="method in (capabilities?.fusionMethods || ['NONE', 'RRF'])" :key="method" :value="method">{{ method === 'NONE' ? '按得分合并' : method === 'RRF' ? 'RRF 排名融合' : method }}</option></AsShadcnSelect></label>
        <label v-if="modelValue.fusion.method === 'RRF'"><span class="rag-field-label">RRF K</span><AsShadcnInput type="number" min="1" :value="modelValue.fusion.rrfK" @change="update('fusion', 'rrfK', Math.max(1, Number(($event.target as HTMLInputElement).value)))" /></label>
        <label><span class="rag-field-label">相邻上下文窗口</span><AsShadcnInput type="number" min="0" max="5" :value="modelValue.context.neighborWindow" @change="update('context', 'neighborWindow', Math.min(5, Math.max(0, Number(($event.target as HTMLInputElement).value))))" /></label>
        <label><span class="rag-field-label">上下文预算 · 估算 Token</span><AsShadcnInput type="number" min="256" max="100000" :value="modelValue.context.maxTokens" @change="update('context', 'maxTokens', Math.max(256, Number(($event.target as HTMLInputElement).value)))" /></label>
      </div>
      <label class="rag-toggle"><AsShadcnBoolean type="checkbox" :checked="modelValue.context.parentExpansion" @change="update('context', 'parentExpansion', ($event.target as HTMLInputElement).checked)" />扩展父片段上下文</label>
      </div>

    </CollapsibleSection>
    <CollapsibleSection class="rag-advanced">
      <template #trigger>运行预算</template>
      <div class="rag-advanced-body"><div class="rag-fields">
      <label><span class="rag-field-label">检索查询数上限</span><AsShadcnInput type="number" min="1" max="10" :value="modelValue.budget.maxQueries" @change="update('budget', 'maxQueries', Math.min(10, Math.max(1, Number(($event.target as HTMLInputElement).value))))" /></label>
      <label><span class="rag-field-label">候选总数上限</span><AsShadcnInput type="number" min="1" max="1000" :value="modelValue.budget.maxCandidates" @change="update('budget', 'maxCandidates', Math.max(1, Number(($event.target as HTMLInputElement).value)))" /></label>
      <label><span class="rag-field-label">证据总数上限</span><AsShadcnInput type="number" min="1" max="100" :value="modelValue.budget.maxEvidenceItems" @change="update('budget', 'maxEvidenceItems', Math.max(1, Number(($event.target as HTMLInputElement).value)))" /></label>
    </div></div>
    </CollapsibleSection>
  </div>
</template>

<style scoped>
.rag-policy { display: grid; gap: 16px; }
.rag-policy * { box-sizing: border-box; }
.rag-fields { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 14px 24px; }
.rag-policy .rag-fields > label { display: grid; grid-template-columns: 126px minmax(0, 1fr); column-gap: 10px; align-items: center; }
.rag-fields > label > small { grid-column: 2; }
.rag-field-label { line-height: 1.5; }
.rag-policy label { display: flex; flex-direction: column; gap: 6px; font-size: 12px; color: var(--kh-color-text-secondary); min-width: 0; }
.rag-policy input, .rag-policy select { width: 100%; min-width: 0; border: 1px solid var(--kh-input-border); border-radius: 7px; padding: 8px; background: var(--kh-input-bg); color: var(--kh-color-text-primary); font-family: inherit; font-size: 12px; }
.rag-policy small { font-size: 10px; color: var(--kh-color-text-tertiary); line-height: 1.4; }
.rag-channels { padding: 0; margin: 0; border: 0; min-width: 0; }
.rag-channel-options { display: flex; flex-wrap: wrap; gap: 8px; min-width: 0; }
.rag-channels legend { float: left; width: 126px; margin-right: 10px; padding: 9px 0; font-size: 12px; color: var(--kh-color-text-secondary); }
.rag-policy .rag-channel { display: flex; flex-direction: row; align-items: center; gap: 7px; padding: 9px 10px; border: 1px solid var(--kh-color-border); border-radius: 8px; cursor: pointer; background: var(--kh-color-surface-sunken); }
.rag-channel.selected { border-color: var(--kh-color-primary); background: var(--kh-color-primary-soft); }
.rag-policy .rag-toggle { flex-direction: row; align-items: center; gap: 8px; cursor: pointer; }
.rag-policy input[type=checkbox] { width: 14px; height: 14px; accent-color: var(--kh-color-primary); margin: 0; }
.rag-rerank { display: grid; gap: 12px; padding-top: 14px; border-top: 1px solid var(--kh-color-divider); }
.rag-advanced { min-width: 0; }
.rag-advanced .rag-fields { margin-top: 0; }
.rag-advanced .rag-toggle { margin-top: 12px; }
.rag-policy input:focus-visible, .rag-policy select:focus-visible { outline: 2px solid var(--kh-color-primary); outline-offset: 2px; }
@media (max-width: 640px) {
  .rag-fields { grid-template-columns: minmax(0, 1fr); }
  .rag-policy .rag-fields > label { grid-template-columns: 112px minmax(0, 1fr); column-gap: 10px; }
  .rag-channels legend { width: 112px; margin-right: 10px; }
}
</style>
