import type { ChatDebugVariable } from './chat-iframe-types';
import { configured, fieldOptions, validValue } from '../workflow/utils/invocation';
import { connectorMessageOutputs, connectorTriggerOutputs } from '../workflow/utils/start_trigger_outputs';

/** Trigger outputs are runtime inputs to START, even though they are hidden in its variable editor. */
export function workflowDebugInputs(
  graph: Record<string, unknown>,
  variables: ChatDebugVariable[] = [],
): ChatDebugVariable[] {
  const nodes = Array.isArray(graph.nodes) ? graph.nodes : [];
  const start = nodes.find((node: any) => String(node?.type).toUpperCase() === 'START')?.data;
  // The current START definition takes precedence over a caller's older snapshot.
  const declared: ChatDebugVariable[] = Array.isArray(start?.variables)
    ? start.variables.filter((item: any) => item?.name).map((item: any) => ({
      ...item,
      name: String(item.name),
      type: String(item.type || 'string').toLowerCase(),
      defaultValue: item.defaultValue ?? item.value,
      ...(configured(start) && item.ui?.exposed ? { options: fieldOptions(start, item) } : { ui: undefined }),
    }))
    : variables;
  // Chatflow receives query from its message composer. Workflow runs need an
  // explicit editor for the same runtime input, even without custom variables.
  const inputs: ChatDebugVariable[] = declared.some(item => item.name === 'query') ? declared : [
    { name: 'query', label: '输入内容', type: 'string',
      description: '本次运行的输入内容，可通过 sys.query 或开始节点的 query 引用。' },
    ...declared,
  ];
  if (!start?.triggersEnabled || start.triggers?.type !== 'connector') return inputs;

  const trigger = start.triggers;
  const defaults: Record<string, unknown> = { type: 'connector' };
  for (const field of connectorTriggerOutputs) {
    if (field.name !== 'type' && trigger[field.name]) defaults[field.name] = trigger[field.name];
  }
  return [
    ...inputs.filter((item) => item.name !== 'message' && item.name !== 'triggers'),
    {
      name: 'message', label: 'message · 连接器消息', type: 'object', required: true,
      children: connectorMessageOutputs,
      description: '填写模拟消息；下游节点可引用 message.content、message.senderId 等字段。',
      defaultValue: { type: 'TEXT', content: '', senderId: '', replyTargetId: '', conversationId: '', group: false, attachments: [], payload: {}, metadata: {} },
    },
    {
      name: 'triggers', label: 'triggers · 触发器信息', type: 'object', required: true,
      children: connectorTriggerOutputs,
      description: '已预填开始节点的渠道配置，可补充 connectionId、accountId 等运行参数。',
      defaultValue: defaults,
    },
  ];
}

/** One validation path for field editing, bulk JSON import, and execution. Preserve unknown object keys. */
export function parseDebugValue(item: ChatDebugVariable, raw: unknown, path = item.name): unknown {
  const empty = raw === undefined || raw === null || raw === '';
  if (empty && item.required) throw new Error(`参数「${path}」为必填项`);
  if (empty) return raw;
  const type = (item.type || 'string').toLowerCase();
  let value = raw;
  if ((type === 'object' || type === 'array') && typeof value === 'string') {
    try { value = JSON.parse(value); }
    catch { throw new Error(`参数「${path}」不是有效的 JSON`); }
  }
  if (type === 'object') {
    if (!value || typeof value !== 'object' || Array.isArray(value)) throw new Error(`参数「${path}」必须是 JSON 对象`);
    const result: Record<string, unknown> = { ...value };
    for (const child of item.children ?? []) {
      if (child.name in result || child.required) result[child.name] = parseDebugValue(child, result[child.name], `${path}.${child.name}`);
    }
    return result;
  }
  if (type === 'array' && !Array.isArray(value)) throw new Error(`参数「${path}」必须是 JSON 数组`);
  if (type === 'boolean' && typeof value !== 'boolean') throw new Error(`参数「${path}」必须是布尔值`);
  if (['number', 'integer'].includes(type) && (typeof value !== 'number' || !Number.isFinite(value) || (type === 'integer' && !Number.isInteger(value)))) {
    throw new Error(`参数「${path}」必须是有效的${type === 'integer' ? '整数' : '数字'}`);
  }
  if (type === 'string' && typeof value !== 'string') throw new Error(`参数「${path}」必须是字符串`);
  if (['string', 'number', 'boolean'].includes(type)) {
    const error = validValue({ ...item, type }, value);
    if (error) throw new Error(`参数「${path}」${error}`);
  }
  return value;
}
