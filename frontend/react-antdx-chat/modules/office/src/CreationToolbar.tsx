import { Select } from 'antd';
import type { CreationSlotProps } from '@agentstart/sdk/creation';
import { officeTemplates } from './catalog';
export default function OfficeCreationToolbar({values,setValue,disabled}:CreationSlotProps){return <Select aria-label="Office 模板" disabled={disabled} value={values.templateId??officeTemplates[0].id} onChange={id=>setValue('templateId',id)} options={officeTemplates.map(t=>({value:t.id,label:t.name}))} style={{width:230,maxWidth:'100%'}} showSearch optionFilterProp="label"/>;}
