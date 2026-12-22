import type { SubmissionTag } from './submission';

export type InvocationValue = string | number | boolean;
export type InvocationValues = Record<string, InvocationValue>;
export interface InvocationTarget {
    appCode: string;
    entry?: string;
    /** Module controls own non-generic interactions such as character and voice selection. */
    retainToolbar?: boolean;
}
export interface InvocationField {
    name: string;
    label: string;
    description?: string;
    type: 'string' | 'number' | 'boolean';
    control: 'text' | 'number' | 'switch' | 'select' | 'model';
    placement: 'toolbar' | 'more';
    order?: number;
    required?: boolean;
    defaultValue?: InvocationValue;
    min?: number;
    max?: number;
    maxLength?: number;
    modelType?: string;
    options?: Array<{ value: InvocationValue; label: string }>;
}
export type InvocationConfig = { mode: 'legacy' } | {
    mode: 'configured';
    schemaVersion: 1;
    revision: string;
    fields: InvocationField[];
};

const isEmpty = (value: unknown) => value == null || (typeof value === 'string' && !value.trim());
export function fieldError(field: InvocationField, value: unknown): string | undefined {
    const label = field.label;
    if (isEmpty(value)) return field.required ? '请填写' + label : undefined;
    if (typeof value !== field.type) return label + '的类型不正确';
    if (typeof value === 'number') {
        if (!Number.isFinite(value)) return label + '必须是有效数字';
        if (field.min != null && value < field.min) return label + '不能小于 ' + field.min;
        if (field.max != null && value > field.max) return label + '不能大于 ' + field.max;
    }
    if (typeof value === 'string' && field.maxLength != null && value.length > field.maxLength)
        return label + '最多填写 ' + field.maxLength + ' 个字符';
    if ((field.control === 'model' || field.control === 'select') && !field.options?.some(item => item.value === value))
        return label + '当前不可用，请重新选择';
}

/** A missing or malformed configuration never enables the legacy controls. */
export function parseInvocationConfig(raw: unknown): InvocationConfig {
    const config = raw as InvocationConfig;
    if (config?.mode === 'legacy') return { mode: 'legacy' };
    if (config?.mode !== 'configured' || config.schemaVersion !== 1 || typeof config.revision !== 'string'
        || !config.revision || !Array.isArray(config.fields)) throw new Error('应用参数格式无效，请刷新重试。');
    const names = new Set<string>();
    for (const field of config.fields) {
        if (!field || typeof field.name !== 'string' || !field.name || field.name in Object.prototype || names.has(field.name)
            || typeof field.label !== 'string' || !['string', 'boolean', 'number'].includes(field.type)
            || !['text', 'number', 'switch', 'select', 'model'].includes(field.control))
            throw new Error('应用参数定义无效，请联系管理员检查。');
        names.add(field.name);
        if (field.control === 'select' || field.control === 'model') {
            if (!Array.isArray(field.options) || !field.options.length
                || field.options.some(item => !item || typeof item.label !== 'string' || typeof item.value !== field.type))
                throw new Error(field.label + '暂无可用选项，请联系管理员检查。');
        }
        if (field.defaultValue != null && fieldError(field, field.defaultValue)) throw new Error(field.label + '的默认值不可用。');
    }
    return { ...config, fields: [...config.fields].sort((a, b) => (a.order ?? 0) - (b.order ?? 0)) };
}

/** Restore only public fields. An unavailable explicit choice needs confirmation, especially for paid models. */
export function invocationValues(fields: InvocationField[], prior: unknown = {}): InvocationValues {
    const source = prior && typeof prior === 'object' ? prior as Record<string, unknown> : {};
    const values: InvocationValues = {};
    for (const field of fields) {
        const value = source[field.name];
        if (typeof value === field.type || value === '') values[field.name] = value as InvocationValue;
        else if (field.defaultValue != null) values[field.name] = field.defaultValue;
        else if (field.control === 'switch') values[field.name] = false;
    }
    return values;
}

export function invocationError(fields: InvocationField[], values: InvocationValues) {
    for (const field of fields) {
        const issue = fieldError(field, values[field.name]);
        if (issue) return issue;
    }
}

export function invocationSubmission(config: Extract<InvocationConfig, { mode: 'configured' }>, values: InvocationValues, entry?: string) {
    const error = invocationError(config.fields, values);
    if (error) throw new Error(error);
    const parameters: InvocationValues = {};
    const tags: SubmissionTag[] = [];
    for (const field of config.fields) {
        const value = isEmpty(values[field.name]) ? field.defaultValue : values[field.name];
        if (value == null || isEmpty(value)) continue;
        parameters[field.name] = value;
        const label = field.options?.find(item => item.value === value)?.label
            ?? (typeof value === 'boolean' ? value ? '开启' : '关闭' : String(value));
        tags.push({ kind: 'parameter', label: field.label, value: label });
    }
    return { parameters, tags, configRevision: config.revision, ...(entry ? { entry } : {}) };
}
