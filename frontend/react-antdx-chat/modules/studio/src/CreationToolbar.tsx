import { Select } from 'antd';
import type { CreationSlotProps } from '@agentstart/sdk/creation';
export default function CreationToolbar({ values, setValue }: CreationSlotProps) {
    return <>
        <Select aria-label="画面比例" value={values.ratio} onChange={value => setValue('ratio', value)} options={['9:16', '16:9', '3:4', '1:1'].map(value => ({ value, label: value }))} style={{ width: 88 }} />
        <Select aria-label="创作风格" value={values.style} onChange={value => setValue('style', value)} options={['商业摄影', '胶片质感', '冷调产品'].map(value => ({ value, label: value }))} style={{ width: 120 }} />
        {values.duration !== undefined && <Select aria-label="视频时长" value={values.duration} onChange={value => setValue('duration', value)} options={[{ value: '5', label: '5 秒' }, { value: '10', label: '10 秒' }]} style={{ width: 85 }} />}
    </>;
}
