import type { CSSProperties } from 'react';
import { useState } from 'react';
import { Button, Empty, Popconfirm, Tabs, message, theme } from 'antd';
import { ArrowRightOutlined, FileExcelOutlined, FilePptOutlined, FileWordOutlined, MessageOutlined, PlusOutlined, SwapOutlined } from '@ant-design/icons';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { useConversations } from '@agentstart/sdk/conversations';
import { submitConversation } from '@agentstart/sdk/conversation-execution';
import { getOperation } from '@agentstart/sdk/operation-history';
import { createOfficeDraft, kindLabels, officeTemplates } from './catalog';
import type { OfficeDraft, OfficeKind, OfficeTemplate } from './catalog';
import { TemplateLibrary } from './TemplateLibrary';
import { TemplateGallery } from './TemplateGallery';
import { TemplatePreview } from './TemplatePreview';
import { OfficeCreationDialog } from './OfficeCreationDialog';
import { OfficeFileDialog } from './OfficeFilePreview';
import { buildOfficeSubmission, restoreOfficeSnapshot } from './workflow';
import { removeOfficeDraft, saveOfficeDraft, useOfficeFiles } from './files';
import './style.css';
export interface OfficeWorkspaceProps { kind?:OfficeKind; initialDraft?:OfficeDraft; onSubmit?:(draft:OfficeDraft,prompt:string,source?:OfficeDraft)=>void; onOpenConversation?:(id:string)=>void }
export function OfficeWorkspace({kind,initialDraft,onSubmit,onOpenConversation}:OfficeWorkspaceProps) {
 const {token}=theme.useToken();const {drafts,error}=useOfficeFiles();
 const [draft,setDraft]=useState<OfficeDraft|null>(initialDraft??null);const [source,setSource]=useState<OfficeDraft|undefined>(initialDraft);const [prompt,setPrompt]=useState('');
 const [dialog,setDialog]=useState<'create'|'preview'|null>(initialDraft?'create':null);const [preview,setPreview]=useState<OfficeDraft|null>(null);const [tab,setTab]=useState('templates');const [api,holder]=message.useMessage();
 const create=(t:OfficeTemplate)=>{setDraft(createOfficeDraft(t));setSource(undefined);setPrompt('');setDialog('create');};
 const previewTemplate=(t:OfficeTemplate)=>{setPreview(createOfficeDraft(t));setDialog('preview');};
 const changeTemplate=(file:OfficeDraft)=>{setDraft(structuredClone(file));setSource(structuredClone(file));setPrompt('');setDialog('create');};
 const submit=()=>{if(!draft)return;try{if(!onSubmit)throw new Error('宿主尚未接入 Office 创作提交。');onSubmit(draft,prompt,source);setDialog(null);setDraft(null);}catch(e){api.error(e instanceof Error?e.message:'提交失败，请重试。');}};
 const files=drafts.filter(d=>!kind||officeTemplates.find(t=>t.id===d.templateId)?.kind===kind);
 return <main className="office-workspace" style={{'--office-ui-text':token.colorText,'--office-ui-muted':token.colorTextSecondary,'--office-ui-border':token.colorBorderSecondary,'--office-ui-surface':token.colorBgContainer,'--office-ui-fill':token.colorFillAlter} as CSSProperties}>{holder}
 <header className="office-header"><div className="office-header-copy"><div className="office-title-line"><span className="office-brand-mark">O</span><h1>{kind?kindLabels[kind]:'Office 工作室'}</h1><span className="office-header-badge">灵感，即刻成稿</span></div><p>选好模板提交创作，在聊天中查看文件、调整内容。</p></div>
 <div className="office-quick-create">{([{kind:'document',icon:<FileWordOutlined/>,label:'新建文稿',note:'策划 · 总结 · 纪要'},{kind:'presentation',icon:<FilePptOutlined/>,label:'新建 PPT',note:'提案 · 汇报 · 分享'},{kind:'spreadsheet',icon:<FileExcelOutlined/>,label:'新建 Excel',note:'预算 · 进度 · 行程'}] as const).filter(item=>!kind||item.kind===kind).map(item=><button key={item.kind} onClick={()=>create(officeTemplates.find(t=>t.kind===item.kind)!)}>{item.icon}<span><strong>{item.label}</strong><small>{item.note}</small></span><PlusOutlined/></button>)}</div></header>
 {error&&<p role="alert" className="office-storage-warning">部分本机文件无法读取，请检查浏览器存储设置。</p>}
 {draft&&!dialog&&<div className="office-resume-bar"><span>未提交的创作：{draft.title}</span><Button size="small" type="link" onClick={()=>setDialog('create')}>继续填写 <ArrowRightOutlined/></Button><Button size="small" type="text" onClick={()=>setDraft(null)}>清除</Button></div>}
 <Tabs activeKey={tab} onChange={setTab} items={[{key:'templates',label:'模板中心',children:<TemplateGallery kind={kind} onPreview={previewTemplate} onCreate={create}/>},{key:'drafts',label:`我的文件（${files.length}）`,children:<><div className="office-files-heading"><h2>我的办公文件</h2><span>{files.length} 个文件 · 保存在当前浏览器</span></div><div className="office-drafts">{files.map(file=>{const template=officeTemplates.find(t=>t.id===file.templateId)!;return <article key={file.id} className="office-saved-file"><button className="office-saved-file-preview" aria-label={`打开文件${file.title}`} onClick={()=>{setPreview(file);setDialog('preview');}}><TemplatePreview template={template} draft={file} compact/></button><span className="office-saved-file-kind">{kindLabels[template.kind]}</span><div className="office-saved-file-caption"><div><h3>{file.title}</h3><span>{template.style.name} · {new Date(file.updatedAt).toLocaleDateString('zh-CN')}</span></div><div className="office-saved-file-actions"><Button size="small" onClick={()=>{setPreview(file);setDialog('preview');}}>查看文件</Button><Button size="small" icon={<SwapOutlined/>} onClick={()=>changeTemplate(file)}>换模板</Button>{file.conversationId&&onOpenConversation&&<Button size="small" type="primary" icon={<MessageOutlined/>} onClick={()=>onOpenConversation(file.conversationId!)}>会话</Button>}<Popconfirm title="删除本机文件？" onConfirm={()=>{try{removeOfficeDraft(file.id);}catch{api.error('删除失败，请重试。');}}}><Button size="small" type="text" danger>删除</Button></Popconfirm></div></div></article>;})}</div>{!files.length&&<Empty description="提交创作后，办公文件会保存在这里"><Button onClick={()=>setTab('templates')}>挑选模板</Button></Empty>}</>},{key:'library',label:'模板管理',children:<TemplateLibrary onPreview={previewTemplate}/>}]}/>
 {dialog==='preview'&&preview&&<OfficeFileDialog draft={preview} template={officeTemplates.find(t=>t.id===preview.templateId)!} onClose={()=>setDialog(null)} onChangeTemplate={()=>changeTemplate(preview)}/>}
 {dialog==='create'&&draft&&<OfficeCreationDialog draft={draft} prompt={prompt} onChange={setDraft} onPromptChange={setPrompt} onClose={()=>setDialog(null)} onSubmit={submit} onSave={saveOfficeDraft} templateOnly={!!source} continuing={!!source?.conversationId}/>}
 </main>;
}
export default function OfficePage(){
 const {location,navigate}=useWorkspaceNavigation();const extensions=useConversations();
 const kind=location.path.endsWith('/documents')?'document':location.path.endsWith('/presentations')?'presentation':location.path.endsWith('/spreadsheets')?'spreadsheet':undefined;
 const record=getOperation(location.search.get('record'));let initialDraft:OfficeDraft|undefined;
 if(record?.moduleId==='office'&&record.snapshot)try{initialDraft=restoreOfficeSnapshot(record.snapshot).draft;}catch{/* Show template center for an invalid snapshot. */}
 const submit=(draft:OfficeDraft,prompt:string,source?:OfficeDraft)=>{const extension=extensions.find(e=>e.key==='office:creation');if(!extension)throw new Error('Office 创作组件未安装');const candidate=source?getOperation(source.conversationId)??record:undefined;const existing=candidate?.moduleId==='office'&&candidate.conversation===extension.key?candidate:undefined;const request=buildOfficeSubmission(draft,prompt,source,{conversationId:existing?.id});const id=submitConversation(extension,{pageId:existing?.pageId??'office',title:draft.title,...request,existingId:existing?.id,initial:!existing});navigate('conversation',{record:id});};
 return <OfficeWorkspace key={`${kind??'all'}-${record?.id??''}`} kind={kind} initialDraft={initialDraft} onSubmit={submit} onOpenConversation={id=>navigate('conversation',{record:id})}/>;
}
