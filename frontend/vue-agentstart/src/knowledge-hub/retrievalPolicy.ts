import { defaultRagPolicy, type RagCapabilities, type RagPolicy, type RetrievalConfig } from './types';

export function restorePolicy(config: RetrievalConfig): RagPolicy {
  const defaults = defaultRagPolicy();
  defaults.retrieval.scoreThreshold = config.scoreThreshold ?? 0;
  defaults.retrieval.maxChunksPerDocument = config.maxChunksPerDocument ?? 0;
  defaults.context.neighborWindow = config.neighborWindow ?? 0;
  if (config.ragPolicy) {
    // Older saved policies may lack newly introduced recall fields.
    return Object.fromEntries(Object.entries(defaults).map(([section, values]) => [section, {
      ...values, ...(config.ragPolicy as unknown as Record<string, object>)[section],
    }])) as unknown as RagPolicy;
  }
  const topK = config.topK || defaults.rerank.topN;
  defaults.retrieval.channels = config.method === 'FULL_TEXT' ? ['SPARSE'] : config.method === 'HYBRID' ? ['VECTOR', 'SPARSE'] : ['VECTOR'];
  const pool = Math.max(topK, config.rerankPoolSize || 20);
  defaults.retrieval.candidateLimitPerQuery = config.rerankEnabled ? pool : topK * Math.max(1, config.recallMultiplier ?? 6);
  defaults.fusion.method = defaults.retrieval.channels.length > 1 ? 'RRF' : 'NONE';
  defaults.rerank.enabled = !!config.rerankEnabled;
  defaults.rerank.provider = config.rerankerName === 'noop' ? 'score'
    : config.rerankerName || (config.rerankModelId ? 'model' : 'score');
  defaults.rerank.model = config.rerankModelId;
  defaults.rerank.candidateLimit = pool;
  defaults.rerank.topN = topK;
  defaults.budget.maxEvidenceItems = Math.max(topK, defaults.budget.maxEvidenceItems);
  defaults.budget.maxCandidates = Math.max(defaults.retrieval.candidateLimitPerQuery, defaults.budget.maxCandidates);
  return defaults;
}

export function policyErrorMessage(value: RagPolicy, capabilities?: RagCapabilities): string {
  if (capabilities && !capabilities.retrievalChannels.length) return '后端没有注册可用的 RAG 召回通道，请检查后端检索器配置后重新加载。';
  if (!value.retrieval.channels.length) return '请至少选择一个召回通道。';
  if (capabilities && value.retrieval.channels.some(c => !capabilities.retrievalChannels.includes(c))) return '当前策略包含后端未启用的召回通道，请调整检索设置。';
  if (capabilities && !capabilities.queryStrategies.includes(value.queryPlanning.strategy)) return '当前查询规划策略未启用，请选择可用策略。';
  if (capabilities && !capabilities.fusionMethods.includes(value.fusion.method)) return '当前融合方式未启用。';
  if (value.rerank.enabled && capabilities?.rerankers && !capabilities.rerankers.includes(value.rerank.provider || 'score')) return '当前重排器未启用。';
  if (value.queryPlanning.strategy !== 'DIRECT' && !value.queryPlanning.modelId?.trim()) return '请填写查询规划模型 ID。';
  if (value.rerank.enabled && value.rerank.provider === 'model' && !value.rerank.model) return '请选择重排模型。';
  return '';
}

// The traditional API accepts VECTOR only. Multi-channel recall lives in ragPolicy.
export function retrievalConfigFromPolicy(policy: RagPolicy, current: RetrievalConfig = {}): RetrievalConfig {
  return {
    ...current, ragPolicy: policy, method: 'VECTOR', topK: policy.rerank.topN,
    scoreThreshold: policy.retrieval.scoreThreshold ?? 0,
    maxChunksPerDocument: policy.retrieval.maxChunksPerDocument ?? 0,
    rerankEnabled: policy.rerank.enabled,
    rerankModelId: policy.rerank.provider === 'model' ? policy.rerank.model : undefined,
    rerankerName: policy.rerank.provider || 'score',
    rerankPoolSize: policy.rerank.candidateLimit,
    neighborWindow: policy.context.neighborWindow,
  };
}
