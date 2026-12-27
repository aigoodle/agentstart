import type { InjectionKey } from 'vue';

export type ModelType = 'LLM' | 'IMAGE' | 'VIDEO' | 'TTS' | 'SPEECH2TEXT';
export type Control = 'text' | 'number' | 'switch' | 'select' | 'model';
export interface ModelChoice {
  key: string;
  label: string;
  ref: { providerName?: string; modelName?: string; modelId?: string };
}
export interface InvocationField {
  id?: string | number;
  name: string;
  label?: string;
  description?: string;
  type: string;
  required?: boolean;
  defaultValue?: any;
  min?: number;
  max?: number;
  maxLength?: number;
  options?: { label: string; value: string | number }[];
  modelType?: ModelType;
  ui?: { exposed?: boolean; control?: Control; placement?: 'toolbar' | 'more'; order?: number };
}
export interface InvocationConfig {
  version: number;
  modelPolicies?: Record<string, ModelChoice[]>;
}
export interface StartInputs {
  variables?: InvocationField[];
  invocation?: InvocationConfig;
}
export type InvocationAction = 'add' | 'edit' | 'remove';
export const openInvocationKey: InjectionKey<(action?: InvocationAction, index?: number) => void> =
  Symbol('openInvocation');

export function startOf(graph: any) {
  return graph?.nodes?.find((n: any) => n.type?.toUpperCase() === 'START');
}

export function fieldOptions(data: StartInputs, field: InvocationField) {
  if (field.ui?.control !== 'model') return field.options;
  return data.invocation?.modelPolicies?.[String(field.id)]?.map(({ key, label }) => ({ value: key, label })) ?? [];
}

export function configured(data?: StartInputs) {
  return data?.invocation?.version === 1;
}

export function modelFields(data: StartInputs | undefined, type: ModelType) {
  return configured(data) ? data?.variables?.filter(field =>
    field.ui?.exposed && field.ui.control === 'model' && field.modelType === type) ?? [] : [];
}

export function validValue(field: Pick<InvocationField, 'type' | 'min' | 'max' | 'maxLength' | 'options'>, value: unknown, options = field.options) {
  if (value === undefined || value === null || value === '') return;
  if (typeof value !== field.type) return '值与变量类型不符';
  if (typeof value === 'number' && (!Number.isFinite(value)
    || (field.min != null && value < field.min) || (field.max != null && value > field.max))) return '数值超出范围';
  if (typeof value === 'string' && field.maxLength != null && value.length > field.maxLength) return '文本超过长度限制';
  if (options?.length && !options.some(item => item.value === value)) return '请选择候选项中的值';
}

const reserved = new Set(('query user_id tenant_id conversation_id app_id workflow_id workflow_run_id run_id trigger trigger_type ' +
  'triggers message sys var data parameters version businessId skills tools attachments display entry configRevision ' +
  'constructor prototype files dialogue_count toString toLocaleString valueOf hasOwnProperty isPrototypeOf propertyIsEnumerable').split(' '));

export function fieldIssue(data: StartInputs, field: InvocationField): string | undefined {
  if (!field.name?.trim()) return '请填写变量名';
  if (data.variables?.filter(v => v.name === field.name).length !== 1) return '变量名重复';
  if (field.id != null && data.variables?.filter(v => String(v.id) === String(field.id)).length !== 1) return '变量标识重复';
  if (!field.ui?.exposed) return;
  if (reserved.has(field.name) || !/^[A-Za-z][A-Za-z0-9_]*$/.test(field.name)) return '请以字母开头，仅使用字母、数字和下划线，避开系统字段';
  if (!['string', 'number', 'boolean'].includes(field.type)) return '该类型只能作为内部变量';
  const allowedControls: Record<string, Control[]> = {
    string: ['text', 'select', 'model'], number: ['number', 'select'], boolean: ['switch'],
  };
  if (!field.ui.control || !allowedControls[field.type].includes(field.ui.control)) return '控件与变量类型不匹配';
  if (field.min != null && field.max != null && field.min > field.max) return '最小值不能大于最大值';
  if (field.maxLength != null && (!Number.isInteger(field.maxLength) || field.maxLength < 1)) return '最大长度应为正整数';
  const options = fieldOptions(data, field);
  if (field.ui.control === 'model') {
    if (!field.id || !field.modelType || field.type !== 'string') return '请设置模型类别和变量标识';
    const models = data.invocation?.modelPolicies?.[String(field.id)] ?? [];
    if (models.some(m => !m.ref?.modelId && !(m.ref?.providerName && m.ref?.modelName))) return '请为每个候选项选择模型';
    if (models.some(m => !/^[A-Za-z0-9_-][A-Za-z0-9_.-]*$/.test(m.key))) return '选项键仅支持字母、数字、下划线、短横线和非开头的点';
    if (!field.required && !field.defaultValue) return '可选模型需要一个默认项';
  }
  if (['select', 'model'].includes(field.ui.control ?? '')) {
    if (!options?.length) return '至少添加一个候选项';
    if (options.some(o => !o.label?.trim() || o.value == null || String(o.value).trim() === '')) return '请填写每个选项的名称与值';
    if (new Set(options.map(o => o.value)).size !== options.length) return '选项值不能重复';
    if (options.some(o => validValue(field, o.value, []))) return '选项值类型或范围不正确';
  }
  return validValue(field, field.defaultValue, options);
}

export function modelTypeOf(node: any): ModelType | undefined {
  const data = node.data ?? {};
  if (node.type === 'LLM' || (node.type === 'AGENT' && (data.agentSource ?? 'INLINE') === 'INLINE')) return 'LLM';
  if (node.type === 'VIDEO_GENERATION') return 'VIDEO';
  if (node.type === 'CONNECTOR' && data.connectorMode !== 'CHANNEL_MESSAGE' && data.provider === 'plugin') {
    if (data.connectorId === 'media.audio') {
      if (data.actionId === 'synthesize') return 'TTS';
      if (data.actionId === 'transcribe') return 'SPEECH2TEXT';
    }
    if (data.actionId !== 'generate') return;
    if (data.connectorId === 'media.video') return 'VIDEO';
    if (data.connectorId === 'media.image') return 'IMAGE';
  }
}

export function invocationIssues(graph: any) {
  const start = startOf(graph);
  const data: StartInputs = start?.data ?? {};
  const issues: { code: string; nodeId: string; message: string }[] = [];
  const bound = new Set<string>();
  for (const node of graph?.nodes ?? []) {
    const selector = node.data?.modelSelector;
    if (selector == null) continue;
    const type = modelTypeOf(node);
    const fixed = node.data?.model ?? node.data?.inputs?.model;
    if (!Array.isArray(selector) || selector.length !== 2 || selector[0] !== start?.id || !type ||
        !modelFields(data, type).some(v => v.name === selector[1])) {
      issues.push({ code: 'invalid_model_selector', nodeId: node.id, message: '「' + (node.data.label || node.id) + '」请重新选择类型匹配的开始节点模型变量' });
    } else if (node.data.modelId || node.data.modelName || node.data.modelProvider || node.data.providerName
      || fixed?.modelId || fixed?.modelName || typeof fixed === 'string'
      || (type === 'VIDEO' && (node.data.inputs?.parameters ?? node.data.parameters)?.videoModelId != null)) {
      issues.push({ code: 'conflicting_model', nodeId: node.id, message: '「' + (node.data.label || node.id) + '」只能选择一种模型来源' });
    } else bound.add(selector[1]);
  }
  if (configured(data)) {
    for (const field of data.variables ?? []) {
      if (!field.ui?.exposed) continue;
      const error = fieldIssue(data, field) ?? (field.ui.control === 'model' && !bound.has(field.name)
        ? '请先在对应的模型节点中引用此参数' : '');
      if (error) issues.push({ code: 'invalid_invocation_field', nodeId: start.id, message: '「' + (field.label || field.name) + '」' + error });
    }
  }
  return issues;
}

// Only structured selector paths and exact interpolation tokens can be safely rewritten.
// Code and free-form references are reported for review, never rewritten as plain substrings.
export function inputReferences(graph: any, renames: Map<string, string>) {
  const start = startOf(graph);
  const result: Array<{ node: any; data: any; manual: boolean }> = [];
  if (!start || !renames.size) return result;
  const aliases = new Set([String(start.id), 'sys', 'var']);
  for (const node of graph.nodes) {
    if (node === start) continue;
    let used = false, manual = false;
    function visit(value: any, key = ''): any {
      if (Array.isArray(value)) {
        if (/selector$/i.test(key) && aliases.has(value[0]) && renames.has(value[1])) {
          used = true;
          return [value[0], renames.get(value[1]), ...value.slice(2)];
        }
        return value.map(item => visit(item, key));
      }
      if (value && typeof value === 'object') {
        return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, visit(v, k)]));
      }
      if (typeof value !== 'string') return value;
      const rewrite = (path: string) => {
        const parts = path.split('.');
        if (!aliases.has(parts[0]) || !renames.has(parts[1])) return path;
        used = true;
        parts[1] = renames.get(parts[1])!;
        return parts.join('.');
      };
      if (key === 'variable') return rewrite(value);
      if (key === 'code') {
        if ([...renames.keys()].some(name => value.includes(name))) manual = used = true;
        return value;
      }
      return value.replace(/\{\{#([^#}]+)#\}\}/g, (_, path) => '{{#' + rewrite(path) + '#}}');
    }
    const data = visit(node.data);
    if (used) result.push({ node, data, manual });
  }
  return result;
}
