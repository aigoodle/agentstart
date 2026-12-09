import { useOfficeTheme } from './theme';
import { useState } from 'react';
import { Button, message } from 'antd';
import { DownloadOutlined, ExpandOutlined, SwapOutlined } from '@ant-design/icons';
import type { ConversationResultProps } from '@agentstart/sdk/conversations';
import { useConversations } from '@agentstart/sdk/conversations';
import { submitConversation } from '@agentstart/sdk/conversation-execution';
import { getOperation } from '@agentstart/sdk/operation-history';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { kindLabels } from './catalog';
import type { OfficeDraft } from './catalog';
import { TemplatePreview } from './TemplatePreview';
import { OfficeFileDialog } from './OfficeFilePreview';
import { OfficeCreationDialog } from './OfficeCreationDialog';
import { buildOfficeSubmission, restoreOfficeSnapshot } from './workflow';
import { saveOfficeDraft } from './files';
import { downloadOfficeFile } from './export';
import './style.css';
export function OfficeConversationResult({data,disabled}:ConversationResultProps) {
 const dialogStyle=useOfficeTheme();
 const restored=(()=>{try{return restoreOfficeSnapshot(data);}catch{return null;}})();
 const [view,setView]=useState<'file'|'switch'|null>(null);const [draft,setDraft]=useState<OfficeDraft|null>(null);const [prompt,setPrompt]=useState('');const [busy,setBusy]=useState(false);const [api,holder]=message.useMessage();
 const extensions=useConversations();const {navigate,location}=useWorkspaceNavigation();
 if(!restored)return <p role="alert">文件内容已失效，请返回 Office 模板中心重新创建。</p>;
 const {draft:original,template}=restored;
 const candidate=getOperation(location.search.get('record'))??getOperation(original.conversationId);
 const activeRecord=candidate?.moduleId==='office'&&candidate.conversation==='office:creation'?candidate:undefined;
 const changeTemplate=()=>{setDraft(structuredClone(original));setPrompt('');setView('switch');};
 const submit=()=>{if(!draft||disabled)return;try{const extension=extensions.find(e=>e.key==='office:creation');if(!extension)throw new Error('Office 创作组件未安装');const request=buildOfficeSubmission(draft,prompt,original,{conversationId:activeRecord?.id});const id=submitConversation(extension,{pageId:activeRecord?.pageId??'office',title:draft.title,...request,existingId:activeRecord?.id,initial:!activeRecord});setView(null);if(location.path!=='/conversation'||location.search.get('record')!==id)navigate('conversation',{record:id});}catch(error){api.error(error instanceof Error?error.message:'提交失败，请重试。');}};
 const download=async()=>{setBusy(true);try{await downloadOfficeFile(original,template);}catch{api.error('导出失败，请重试。');}finally{setBusy(false);}};
 return <section style={dialogStyle} className="office-result" aria-label={`${kindLabels[template.kind]}创作结果`}>{holder}
 <button className="office-result-preview" aria-label={`打开文件${original.title}`} onClick={()=>setView('file')}><TemplatePreview template={template} draft={original} compact/><span><ExpandOutlined/>打开完整内容</span></button>
 <div className="office-result-caption"><div><span>{kindLabels[template.kind]} / {template.style.name}</span><h3>{original.title}</h3><p>{template.kind==='spreadsheet'?`${original.rows.length} 行数据`:template.kind==='presentation'?`${original.sections.length} 页演示`:`${original.sections.length} 个章节`} · 可编辑文件</p></div><div className="office-result-actions"><Button onClick={()=>setView('file')} icon={<ExpandOutlined/>}>查看内容</Button><Button disabled={disabled} onClick={changeTemplate} icon={<SwapOutlined/>}>更换模板</Button><Button type="primary" loading={busy} onClick={download} icon={<DownloadOutlined/>}>导出</Button></div></div>
 {view==='file'&&<OfficeFileDialog draft={original} template={template} disabled={disabled} onClose={()=>setView(null)} onChangeTemplate={changeTemplate}/>}
 {view==='switch'&&draft&&<OfficeCreationDialog draft={draft} prompt={prompt} onChange={setDraft} onPromptChange={setPrompt} onClose={()=>setView(null)} onSubmit={submit} onSave={saveOfficeDraft} templateOnly continuing={!!activeRecord}/>}
 </section>;
}
