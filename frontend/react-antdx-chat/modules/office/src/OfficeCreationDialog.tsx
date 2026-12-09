import { useOfficeDialogLayout } from './useOfficeDialogLayout';
import { useOfficeTheme } from './theme';
import { useState } from 'react';
import { Button, Input, Modal, Tag, message } from 'antd';
import { ArrowRightOutlined, CheckOutlined, EditOutlined, SaveOutlined } from '@ant-design/icons';
import type { OfficeDraft } from './catalog';
import { kindLabels, officeTemplates } from './catalog';
import { TemplatePreview } from './TemplatePreview';
import { OfficeEditor } from './OfficeEditor';
import { OfficeDialogHeader } from './OfficeDialogHeader';
import { OfficeTemplatePicker } from './OfficeTemplatePicker';
export interface OfficeCreationDialogProps { draft:OfficeDraft; prompt:string; onChange:(draft:OfficeDraft)=>void; onPromptChange:(prompt:string)=>void; onClose:()=>void; onSubmit:()=>void; onSave:(draft:OfficeDraft)=>void; templateOnly?:boolean; continuing?:boolean }
export function OfficeCreationDialog({draft,prompt,onChange,onPromptChange,onClose,onSubmit,onSave,templateOnly=false,continuing=false}:OfficeCreationDialogProps) {

 const currentContent=JSON.stringify([draft.templateId,draft.title,draft.sections,draft.rows]);
 const [baseline]=useState(currentContent);
 const unchanged=templateOnly&&!prompt.trim()&&currentContent===baseline;
 const template=officeTemplates.find(t=>t.id===draft.templateId)!;const [editing,setEditing]=useState(false);const [api,holder]=message.useMessage();
 const layout=useOfficeDialogLayout(template,draft,'create');
 const dialogStyle={...useOfficeTheme(),'--office-window-width':`${layout.width}px`,'--office-form-width':`${layout.formWidth}px`};
 return <Modal open style={dialogStyle} title={null} footer={null} width={layout.width} className={`office-dialog office-create-dialog${layout.stacked?' office-dialog-stacked':''}`} onCancel={onClose} destroyOnHidden closeIcon={null}>
 {holder}<OfficeDialogHeader template={template} title={templateOnly?'更换文件模板':`创建${kindLabels[template.kind]}`} subtitle={templateOnly?draft.title:'选择模板，让内容以更好的方式呈现'} onClose={onClose} closeLabel="关闭创作面板"/>
 {editing?<div className="office-create-advanced"><Button type="text" onClick={()=>setEditing(false)}>返回创作设置</Button><OfficeEditor draft={draft} template={template} onChange={onChange} onSave={onSave}/></div>:<div className="office-create-layout"><div className="office-create-stage"><TemplatePreview template={template} draft={draft} compact/><div className="office-create-stage-note"><Tag bordered={false}>{kindLabels[template.kind]}</Tag><span>{template.style.name} · 可编辑模板</span></div></div><div className="office-create-form"><label>文件名称<Input aria-label="创作文件名称" value={draft.title} maxLength={120} onChange={e=>onChange({...draft,title:e.target.value})}/></label><section className="office-template-picker-section"><div className="office-template-picker-heading"><span>选择模板</span><small>点击卡片预览实际内容</small></div><OfficeTemplatePicker draft={draft} onChange={onChange}/></section><label>创作要求 <span>选填</span><Input.TextArea aria-label="办公创作要求" value={prompt} maxLength={8000} onChange={e=>onPromptChange(e.target.value)} autoSize={{minRows:4,maxRows:7}} placeholder={templateOnly?'只切换模板可留空；也可以补充新的修改要求。':'描述主题、受众与需要包含的内容…'}/></label><button className="office-edit-content-link" onClick={()=>setEditing(true)}><EditOutlined/>调整章节与具体内容</button><p className="office-create-note"><CheckOutlined/>{continuing?'提交后追加到当前会话，保留之前的文件版本。':'提交后进入聊天会话，查看文件并继续调整。'}</p></div></div>}
 <footer className="office-dialog-footer office-create-footer"><span><CheckOutlined/> {continuing?'切换将追加到当前会话，原版本保留':'关闭后保留本次填写，可稍后继续'}</span><div><Button size="small" className="office-save-draft" icon={<SaveOutlined/>} onClick={()=>{try{onSave(draft);api.success('已保存到我的文件');}catch{api.error('保存失败，请导出文件备份。');}}}>保存草稿</Button><Button size="small" className="office-submit-creation" type="primary" icon={<ArrowRightOutlined/>} disabled={unchanged} onClick={onSubmit}>{templateOnly&&!prompt.trim()?'提交模板切换':'提交创作'}</Button></div></footer>
 </Modal>;
}
