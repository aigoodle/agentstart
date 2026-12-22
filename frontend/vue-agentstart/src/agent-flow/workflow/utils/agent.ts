export const agentModes = [
  { key: 'INLINE', label: '当前配置' }, { key: 'PUBLISHED', label: '已发布 Agent' },
  { key: 'AUTO', label: '自动选择' }, { key: 'A2A', label: '远程 A2A' },
] as const;
export type AgentMode = typeof agentModes[number]['key'];
export type AppendAgent = { source: string; mode: AgentMode };

export function schemaFields(schema: any, depth = 0): any[] {
  if (depth > 8) return [];
  return Object.entries(schema?.properties ?? {}).map(([name, value]: [string, any]) => ({
    name, type: value?.type ?? 'string', label: value?.description || name,
    children: schemaFields(value, depth + 1),
  }));
}
export function agentOutputs(data: any = {}) {
  const schema = data.structOutputEnabled ? data.structOutput : undefined;
  const type = schema?.type === 'array' ? 'array' : 'object';
  return [
    { name: 'text', type: 'string', label: '生成内容' },
    { name: 'files', type: 'array', label: '生成文件列表' },
    { name: 'file', type: 'file', label: '首个文件' },
    { name: 'struct', type, label: '结构化结果', children: schemaFields(schema) },
    { name: 'json', type, label: 'JSON 结果', children: schemaFields(schema) },
    { name: 'usage', type: 'object', label: '本地用量', children: [
      'modelCalls', 'totalTokens', 'inputTokens', 'outputTokens', 'cachedTokens', 'reasoningTokens',
      'cacheCreationTokens', 'toolUsePromptTokens',
    ].map(name => ({ name, type: 'number', label: name })) },
    { name: 'steps', type: 'array', label: '执行步骤' },
    ...Object.entries({ agentRunId: '执行 ID', conversationId: '会话 ID', selectedAgent: '实际执行目标',
      routeRunId: '路由执行 ID', taskId: '远程任务 ID', contextId: '远程上下文 ID' })
      .map(([name, label]) => ({ name, type: 'string', label })),
  ];
}

export function agentIssue(data: any): string {
  const mode = data.agentSource ?? 'INLINE';
  const text = (s: unknown) => typeof s === 'string' && !!s.trim();
  if (!agentModes.some(item => item.key === mode)) return '请选择有效的执行方式';
  const strategy = String(data.strategy ?? data.agentStrategy ?? 'REACT').trim().toUpperCase()
    .replaceAll('-', '_').replace(/^AGENT_/, '').replace(/^MCP_FUNCTION_CALLING$/, 'FUNCTION_CALLING');
  if (!['REACT', 'FUNCTION_CALLING', 'PLAN_EXECUTE'].includes(strategy)) return '请选择有效的 Agent 策略';
  if (mode === 'PUBLISHED' && (!text(data.appId) || !text(data.versionId))) return '请选择已发布的 Agent 和版本';
  if (mode === 'A2A' && !text(data.peerId)) return '请选择已授权的 A2A 服务';
  if (mode === 'AUTO') {
    const items = data.candidates;
    if (!Array.isArray(items) || !items.length || items.length > 16) return '自动选择需要 1 至 16 个候选 Agent';
    const ids = new Set<string>();
    for (const item of items) {
      if (!item || !(text(item.peerId) || (text(item.appId) && text(item.versionId)))) return '请补全候选 Agent 和版本';
      if (text(item.peerId) && (text(item.appId) || text(item.versionId))) return '同一候选只能选择一个目标';
      if (!text(item.description) || item.description.length > 1000) return '请填写 1 至 1000 字的适用场景';
      const id = item.peerId ? 'peer:' + item.peerId : 'app:' + item.appId;
      if (ids.has(id)) return '候选 Agent 不能重复';
      ids.add(id);
    }
  }
  if (data.structOutputEnabled && !['object', 'array'].includes(data.structOutput?.type)) return '请填写有效的对象或数组 JSON Schema';
  if (data.tools != null && !Array.isArray(data.tools)) return '工具列表格式有误';
  for (const key of ['maxIterations', 'memoryWindow', 'maxTotalTokens', 'maxToolCalls', 'maxModelCalls', 'timeoutSeconds', 'approvalTimeoutSeconds']) {
    if (data[key] != null && (!Number.isSafeInteger(Number(data[key])) || Number(data[key]) < (['memoryWindow','maxIterations'].includes(key) ? 1 : 0))) return '请检查执行限制中的整数范围';
  }
  return '';
}

// Forward a direct text binding only. Preserve composed templates.
export function forwardAgentText(data: any, previous: string, next: string) {
  const from = '{{#' + previous + '.text#}}';
  const to = '{{#' + next + '.text#}}';
  if (data.answer === from) data.answer = to;
  if (data.answer?.text === from) data.answer.text = to;
  if (data.outputs?.answer === from) data.outputs.answer = to;
  for (const field of Array.isArray(data.output) ? data.output : []) {
    if (field.variableSelector?.length === 2 && field.variableSelector[0] === previous && field.variableSelector[1] === 'text') field.variableSelector = [next, 'text'];
  }
}
