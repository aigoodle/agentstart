import { useId } from 'react';
import { Alert, Button, Input, InputNumber, Popover, Select, Switch } from 'antd';
import { ControlOutlined, ReloadOutlined } from '@ant-design/icons';
import type { InvocationForm } from '@agentstart/client/useInvocation';
import { fieldError, type InvocationField } from '@agentstart/sdk/invocation';
import './invocation.css';

function Field({ field, form, disabled }: { field: InvocationField; form: InvocationForm; disabled?: boolean }) {
    const id = useId();
    const value = form.values[field.name];
    const issue = fieldError(field, value);
    const control = { id, disabled, 'aria-label': field.label, 'aria-required': !!field.required, 'aria-invalid': !!issue };
    const options = field.options ?? [];
    const selected = options.findIndex(option => option.value === value);
    const choice = field.control === 'select' || field.control === 'model';
    return <div className="invocation-field" data-kind={field.control} title={field.description}>
        <label htmlFor={id}>{field.label}{field.required && <span aria-hidden="true"> *</span>}</label>
        {choice ? <Select {...control} value={selected < 0 ? undefined : selected}
            placeholder={value != null && issue ? '请重新选择' : '请选择'}
            status={issue && value != null ? 'error' : undefined}
            options={options.map((option, index) => ({ label: option.label, value: index }))}
            popupMatchSelectWidth={false} allowClear={!field.required && field.defaultValue == null}
            onChange={index => form.set(field.name, options[index]?.value)} />
        : field.control === 'switch' ? <Switch {...control} checked={value === true} onChange={next => form.set(field.name, next)} />
        : field.control === 'number' ? <InputNumber {...control} min={field.min} max={field.max}
            value={typeof value === 'number' ? value : null} onChange={next => form.set(field.name, next ?? undefined)} />
        : <Input {...control} count={{ max: field.maxLength }}
            status={issue && value != null ? 'error' : undefined} value={String(value ?? '')}
            onChange={event => form.set(field.name, event.target.value)} />}
    </div>;
}

/** Toolbar and editor render the same values. The popover only changes where fields appear. */
export function InvocationControls({ form, disabled, editor }: { form: InvocationForm; disabled?: boolean; editor?: boolean }) {
    if (form.legacy) return null;
    if (form.error) return <Alert role="alert" type="error" title={form.error}
        action={<Button size="small" icon={<ReloadOutlined />} onClick={form.refresh}>重试</Button>} />;
    if (!form.ready) return <span className="invocation-pending" role="status">正在读取应用参数…</span>;
    const main = form.fields.filter(field => editor || field.placement !== 'more');
    const more = form.fields.filter(field => !editor && field.placement === 'more');
    const render = (field: InvocationField) => <Field key={field.name} field={field} form={form} disabled={disabled} />;
    return <>
        {form.notice && <span role="status" className="invocation-notice">{form.notice}</span>}
        {main.length > 0 && (editor ? <div className="invocation-list">{main.map(render)}</div> : main.map(render))}
        {!!more.length && <Popover trigger="click" placement="topLeft" title="更多参数"
            content={<div className="invocation-list" role="group" aria-label="更多参数">{more.map(render)}</div>}>
            <Button htmlType="button" type="text" icon={<ControlOutlined />} disabled={disabled}>更多参数</Button>
        </Popover>}
    </>;
}
