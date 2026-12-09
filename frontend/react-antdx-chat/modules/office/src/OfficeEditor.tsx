import { useState } from 'react';
import { Button, Input, Popconfirm, message, theme } from 'antd';
import { DownloadOutlined, PlusOutlined, SaveOutlined } from '@ant-design/icons';
import type { OfficeDraft, OfficeTemplate } from './catalog';
import { TemplatePreview } from './TemplatePreview';
import { downloadOfficeFile } from './export';
export interface OfficeEditorProps { draft: OfficeDraft; template: OfficeTemplate; onChange: (draft: OfficeDraft) => void; onSave: (draft: OfficeDraft) => void }
export function OfficeEditor({draft,template,onChange,onSave}:OfficeEditorProps) {
 const {token}=theme.useToken();
 const [page,setPage]=useState(0);const [exporting,setExporting]=useState(false);const [api,holder]=message.useMessage();
 const update=(patch:Partial<OfficeDraft>)=>onChange({...draft,...patch,updatedAt:new Date().toISOString()});
 const section=draft.sections[page];
 const exportFile=async()=>{setExporting(true);try{await downloadOfficeFile(draft,template);api.success('文件已导出');}catch{api.error('导出失败，请重试；草稿内容仍保留在编辑器中。');}finally{setExporting(false);}};
 return <div className="office-editor">{holder}<div className="office-editor-bar"><Input aria-label="文件名称" value={draft.title} maxLength={120} onChange={e=>update({title:e.target.value})}/><Button icon={<SaveOutlined/>} onClick={()=>onSave(draft)}>保存到本机</Button><Button type="primary" loading={exporting} icon={<DownloadOutlined/>} onClick={exportFile}>导出 {template.kind==='document'?'DOCX':template.kind==='presentation'?'PPTX':'XLSX'}</Button></div>
 <div className="office-editor-layout"><aside className="office-edit-panel" style={{background:token.colorFillAlter,color:token.colorText}}>
 {template.kind==='spreadsheet'?<><p>编辑单元格。支持 =SUM(B2:B5) 形式的同列求和，导出后可在 Excel 继续编辑。</p><div className="office-grid-scroll"><table className="office-edit-grid"><tbody>{draft.rows.map((row,i)=><tr key={i}>{row.map((value,j)=><td key={j}><Input aria-label={`第${i+1}行第${j+1}列`} value={value} onChange={e=>update({rows:draft.rows.map((r,ri)=>ri===i?r.map((v,ci)=>ci===j?e.target.value:v):r)})}/></td>)}</tr>)}</tbody></table></div><Button icon={<PlusOutlined/>} onClick={()=>update({rows:[...draft.rows,Array.from({length:draft.rows[0]?.length||4},()=> '')]})}>添加行</Button>{draft.rows.length>1 && <Popconfirm title="删除最后一行？" onConfirm={()=>update({rows:draft.rows.slice(0,-1)})}><Button danger>删除末行</Button></Popconfirm>}</>
 : <><div className="office-section-list">{draft.sections.map((s,i)=><button key={i} aria-pressed={page===i} className={page===i?'selected':''} onClick={()=>setPage(i)}><span>{i+1}</span>{s.title}</button>)}</div>{section && <><label> {template.kind==='presentation'?'幻灯片标题':'章节标题'}<Input value={section.title} maxLength={160} onChange={e=>update({sections:draft.sections.map((s,i)=>i===page?{...s,title:e.target.value}:s)})}/></label><label>正文<Input.TextArea value={section.body} autoSize={{minRows:9,maxRows:20}} onChange={e=>update({sections:draft.sections.map((s,i)=>i===page?{...s,body:e.target.value}:s)})}/></label></>}<div className="office-section-actions"><Button icon={<PlusOutlined/>} onClick={()=>{update({sections:[...draft.sections,{title:'新章节',body:''}]});setPage(draft.sections.length);}}>添加{template.kind==='presentation'?'页面':'章节'}</Button>{draft.sections.length>1 && <Popconfirm title="删除当前章节及内容？" onConfirm={()=>{update({sections:draft.sections.filter((_,i)=>i!==page)});setPage(0);}}><Button danger>删除当前</Button></Popconfirm>}</div></>}
 </aside><div className="office-editor-preview"><span>内容预览 · 导出排版以 Office 文件为准</span><TemplatePreview template={template} draft={draft} page={page}/></div></div></div>;
}
