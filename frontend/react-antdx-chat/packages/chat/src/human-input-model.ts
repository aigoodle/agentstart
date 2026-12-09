export interface InputSchema {
  type?: string;
  title?: string;
  description?: string;
  properties?: Record<string, InputSchema>;
  required?: string[];
  enum?: (string | number | boolean)[];
  items?: InputSchema;
  default?: unknown;
  minimum?: number;
  maximum?: number;
  minLength?: number;
  maxLength?: number;
  minItems?: number;
  maxItems?: number;
  pattern?: string;
  format?: string;
  [key: `x-${string}`]: unknown;
}
export interface HumanInteraction {
  accessToken?: string;
  interactionId?: string;
  conversationId?: string;
  runId?: string;
  title?: string;
  prompt?: string;
  schema: InputSchema;
  status?: string;
  expiresAt?: string;
  expirationTime?: number;
  submitButtonText?: string;
  submittedValues?: Record<string, unknown>;
}
export interface HumanSubmission {
  accepted: boolean;
  duplicate: boolean;
  interaction: HumanInteraction;
  runResult?: {
    status?: string;
    error?: string;
    runId?: string;
    outputs?: Record<string, unknown>;
    steps?: { nodeType?: string; failed?: boolean; outputs?: Record<string, unknown> }[];
    waitRequest?: { type?: string; resumeToken?: string; inputSchema?: InputSchema; expiresAt?: string };
  };
}
export function parseHumanInput(value?: string): HumanInteraction | null {
  try {
    const parsed = JSON.parse(value || '');
    if (!parsed || typeof parsed !== 'object' || !parsed.schema || typeof parsed.schema !== 'object' || Array.isArray(parsed.schema)) return null;
    return { ...parsed, accessToken: parsed.accessToken || parsed.schema['x-access-token'] };
  } catch { return null; }
}
export const isApprovalField = (schema: InputSchema) => schema.enum?.length === 2 && schema.enum.includes('APPROVE') && schema.enum.includes('DENY');
export const decisionLabel = (value: unknown) => value === 'APPROVE' ? '批准' : value === 'DENY' ? '拒绝' : String(value);
export function schemaDefaults(schema: InputSchema): Record<string, unknown> {
  return Object.fromEntries(Object.entries(schema.properties || {}).flatMap(([key, field]) => {
    // Approval must always be an explicit human choice, even if a schema supplies a default.
    if (isApprovalField(field)) return [];
    if (field.default !== undefined) return [[key, field.default]];
    if (field.type === 'object' && field.properties) return [[key, schemaDefaults(field)]];
    return [];
  }));
}
export function fieldValue(schema: InputSchema, raw: unknown): unknown {
  if (typeof raw === 'string' && (schema.type === 'array' || schema.type === 'object')) {
    try { return JSON.parse(raw); } catch { throw new Error('请输入有效的 JSON'); }
  }
  return raw;
}
export function validateField(schema: InputSchema, raw: unknown): void {
  const value = fieldValue(schema, raw);
  if (value === undefined || value === null || value === '') return;
  if (schema.enum && !schema.enum.includes(value as string)) throw new Error('请选择提供的选项');
  if (schema.type === 'string') {
    if (typeof value !== 'string') throw new Error('请输入文本');
    if (schema.minLength !== undefined && value.length < schema.minLength) throw new Error(`至少输入 ${schema.minLength} 个字符`);
    if (schema.maxLength !== undefined && value.length > schema.maxLength) throw new Error(`最多输入 ${schema.maxLength} 个字符`);
    if (schema.pattern && !new RegExp(schema.pattern).test(value)) throw new Error('输入格式不符合要求');
  }
  if (schema.type === 'number' || schema.type === 'integer') {
    if (typeof value !== 'number' || !Number.isFinite(value)) throw new Error('请输入数字');
    if (schema.type === 'integer' && !Number.isInteger(value)) throw new Error('请输入整数');
    if (schema.minimum !== undefined && value < schema.minimum) throw new Error(`不能小于 ${schema.minimum}`);
    if (schema.maximum !== undefined && value > schema.maximum) throw new Error(`不能大于 ${schema.maximum}`);
  }
  if (schema.type === 'boolean' && typeof value !== 'boolean') throw new Error('请选择是或否');
  if (schema.type === 'array') {
    if (!Array.isArray(value)) throw new Error('请输入 JSON 数组');
    if (schema.minItems !== undefined && value.length < schema.minItems) throw new Error(`至少填写 ${schema.minItems} 项`);
    if (schema.maxItems !== undefined && value.length > schema.maxItems) throw new Error(`最多填写 ${schema.maxItems} 项`);
    if (schema.items) value.forEach(item => validateField(schema.items!, item));
  }
  if (schema.type === 'object') {
    if (typeof value !== 'object' || Array.isArray(value)) throw new Error('请输入 JSON 对象');
    for (const [key, child] of Object.entries(schema.properties || {})) {
      const entry = (value as Record<string, unknown>)[key];
      if (schema.required?.includes(key) && (entry === undefined || entry === null || entry === '' || (Array.isArray(entry) && !entry.length))) throw new Error(`请填写${child.title || key}`);
      validateField(child, entry);
    }
  }
}
export function submissionValues(schema: InputSchema, values: Record<string, unknown>): Record<string, unknown> {
  return Object.fromEntries(Object.entries(values).map(([key, raw]) => {
    const field = schema.properties?.[key] || {};
    const value = fieldValue(field, raw);
    return [key, field.type === 'object' && field.properties && value && typeof value === 'object'
      ? submissionValues(field, value as Record<string, unknown>) : value];
  }));
}
export function continuation(result?: HumanSubmission['runResult']): { text: string; next?: HumanInteraction } {
  if (!result) return { text: '' };
  const answers = result.steps?.filter(step => step.nodeType === 'ANSWER' && !step.failed).map(step => step.outputs?.answer).filter(value => value != null).join('');
  const outputs = result.outputs || {};
  const answer = answers || outputs.answer || outputs.text || outputs.output || outputs.result;
  const text = typeof answer === 'string' ? answer : answer == null ? '' : JSON.stringify(answer, null, 2);
  const wait = result.waitRequest;
  const schema = wait?.inputSchema;
  return { text, ...(schema?.['x-access-token'] ? { next: {
    schema, accessToken: String(schema['x-access-token']), interactionId: String(schema['x-interaction-id'] || ''),
    title: schema.title, prompt: schema.description, expiresAt: wait?.expiresAt, runId: result.runId,
  } } : {}) };
}
