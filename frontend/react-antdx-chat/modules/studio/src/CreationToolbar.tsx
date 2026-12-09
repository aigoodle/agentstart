import { studioRatios, visualStyles, studioDurations } from './model';
import { Select } from 'antd';
import type { CreationSlotProps } from '@agentstart/sdk/creation';
import type { ConversationToolbarProps } from '@agentstart/sdk/conversations';

function StudioControls({ ratio, style, duration, disabled, onChange }: {
    ratio: string; style: string; duration?: string; disabled: boolean;
    onChange: (key: 'ratio' | 'style' | 'duration', value: string) => void;
}) {
    return <>
        <Select aria-label="画面比例" disabled={disabled} value={ratio} onChange={value => onChange('ratio', value)} options={studioRatios.map(value => ({ value, label: value }))} style={{ width: 88 }} />
        <Select aria-label="创作风格" disabled={disabled} value={style} onChange={value => onChange('style', value)} options={visualStyles.map(value => ({ value, label: value }))} style={{ width: 120 }} />
        {duration !== undefined && <Select aria-label="视频时长" disabled={disabled} value={duration} onChange={value => onChange('duration', value)} options={studioDurations.map(value => ({ value: String(value), label: `${value} 秒` }))} style={{ width: 85 }} />}
    </>;
}
export default function CreationToolbar({ values, setValue, disabled }: CreationSlotProps) {
    return <StudioControls ratio={values.ratio} style={values.style} duration={values.duration} onChange={setValue} disabled={disabled} />;
}
/** Snapshot representation stays inside this module, outside the common composer. */
export function ConversationToolbar({ values, onChange, disabled }: ConversationToolbarProps) {
    return <StudioControls ratio={String(values.ratio ?? '9:16')} style={String(values.style ?? '商业摄影')}
        duration={values.mode === 'image' ? undefined : String(Number(values.duration) === 10 ? 10 : 5)} disabled={disabled}
        onChange={(key, value) => onChange({ ...values, [key]: key === 'duration' ? Number(value) : value })} />;
}
