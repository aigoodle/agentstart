import { CheckOutlined } from '@ant-design/icons';
import { officeTemplates } from './catalog';
import type { OfficeDraft } from './catalog';
import { TemplatePreview } from './TemplatePreview';
import { switchOfficeTemplate } from './workflow';
export interface OfficeTemplatePickerProps { draft:OfficeDraft; onChange:(draft:OfficeDraft)=>void }
/** Preview the user's existing content in each layout before applying a template. */
export function OfficeTemplatePicker({draft,onChange}:OfficeTemplatePickerProps) {
 const current=officeTemplates.find(t=>t.id===draft.templateId)!;
 const available=officeTemplates.filter(t=>t.kind===current.kind);
 return <div className="office-template-picker" role="radiogroup" aria-label="选择办公模板">{available.map((template,index)=>{
  const selected=template.id===current.id;
  return <button type="button" key={template.id} role="radio" aria-checked={selected} aria-label={template.name} tabIndex={selected?0:-1} onKeyDown={event=>{const delta=event.key==='ArrowRight'?1:event.key==='ArrowLeft'?-1:event.key==='ArrowDown'?2:event.key==='ArrowUp'?-2:0;const next=event.key==='Home'?0:event.key==='End'?available.length-1:delta?(index+delta+available.length)%available.length:-1;if(next<0)return;event.preventDefault();onChange(switchOfficeTemplate(draft,available[next]));event.currentTarget.parentElement?.querySelectorAll<HTMLButtonElement>('[role="radio"]')[next]?.focus();}} className={`office-template-choice office-template-choice-${template.kind}`} onClick={()=>onChange(switchOfficeTemplate(draft,template))}>
   <div className="office-template-choice-preview"><TemplatePreview template={template} draft={{...draft,templateId:template.id}} compact/></div>
   <div className="office-template-choice-caption"><strong>{template.name.split(' · ')[1]}</strong><span>{template.style.name}</span></div>
   <span className="office-template-choice-check" aria-hidden="true">{selected&&<CheckOutlined/>}</span>
  </button>;
 })}</div>;
}
