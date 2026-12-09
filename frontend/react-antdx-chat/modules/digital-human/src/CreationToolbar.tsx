import { Select } from 'antd';
import type { CreationSlotProps } from '@agentstart/sdk/creation';
import type { ConversationToolbarProps } from '@agentstart/sdk/conversations';
import { actors, templates } from './catalog';
import { restoreProject } from './model';

function DigitalHumanControls({ identity, label, options, ratio, disabled, onIdentityChange, onRatioChange }: {
    identity: string; label: string; options: Array<{ value: string; label: string }>; ratio: string; disabled: boolean;
    onIdentityChange: (value: string) => void; onRatioChange: (value: string) => void;
}) {
    return <>
        <Select aria-label={label} disabled={disabled} value={identity} onChange={onIdentityChange} options={options} style={{ width: 138 }} />
        <Select aria-label="画面比例" disabled={disabled} value={ratio} onChange={onRatioChange} options={['9:16', '16:9', '1:1'].map(value => ({ value, label: value }))} style={{ width: 88 }} />
    </>;
}
export default function CreationToolbar({ values, setValue, disabled }: CreationSlotProps) {
    return <DigitalHumanControls identity={values.preset} label="人物模板" options={templates.map(template => ({ value: template.id, label: template.name }))}
        ratio={values.ratio} disabled={disabled} onIdentityChange={value => setValue('preset', value)} onRatioChange={value => setValue('ratio', value)} />;
}
export function ConversationToolbar({ values, onChange, disabled }: ConversationToolbarProps) {
    const project = restoreProject(values.project);
    return <DigitalHumanControls identity={project.actorId} label="数字人角色" options={actors.map(actor => ({ value: actor.id, label: actor.name }))}
        ratio={project.ratio} disabled={disabled} onIdentityChange={actorId => onChange({ ...values, project: { ...project, actorId } })}
        onRatioChange={ratio => onChange({ ...values, project: { ...project, ratio } })} />;
}
