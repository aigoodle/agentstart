import type { ChatDebugVariable } from './chat-iframe-types';
import { connectorMessageOutputs, connectorTriggerOutputs } from '../workflow/utils/start_trigger_outputs';

/** Trigger outputs are runtime inputs to START, even though they are hidden in its variable editor. */
export function workflowDebugInputs(
  graph: Record<string, unknown>,
  variables: ChatDebugVariable[],
): ChatDebugVariable[] {
  const nodes = Array.isArray(graph.nodes) ? graph.nodes : [];
  const start = nodes.find((node: any) => String(node?.type).toUpperCase() === 'START')?.data;
  if (!start?.triggersEnabled || start.triggers?.type !== 'connector') return variables;

  const trigger = start.triggers;
  const defaults: Record<string, unknown> = { type: 'connector' };
  for (const field of connectorTriggerOutputs) {
    if (field.name !== 'type' && trigger[field.name]) defaults[field.name] = trigger[field.name];
  }
  return [
    ...variables.filter((item) => item.name !== 'message' && item.name !== 'triggers'),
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
  return value;
}
