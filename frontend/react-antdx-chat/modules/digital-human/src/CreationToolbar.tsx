import { Select } from 'antd';
import type { CreationSlotProps } from '@agentstart/sdk/creation';
import { templates } from './catalog';
export default function CreationToolbar({ values, setValue }: CreationSlotProps) {
    return <>
        <Select aria-label="人物模板" value={values.preset} onChange={value => setValue('preset', value)} options={templates.map(template => ({ value: template.id, label: template.name }))} style={{ width: 138 }} />
        <Select aria-label="画面比例" value={values.ratio} onChange={value => setValue('ratio', value)} options={['9:16', '16:9', '1:1'].map(value => ({ value, label: value }))} style={{ width: 88 }} />
    </>;
}
