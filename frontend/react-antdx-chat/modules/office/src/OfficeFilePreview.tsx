import { useOfficeDialogLayout } from './useOfficeDialogLayout';
import { useOfficeTheme } from './theme';
import { useEffect, useState } from 'react';
import { Button, Dropdown, Modal, Space, Tooltip, message } from 'antd';
import { CodeOutlined, DownOutlined, DownloadOutlined, LeftOutlined, MinusOutlined, PlusOutlined, RightOutlined, SwapOutlined } from '@ant-design/icons';
import type { OfficeDraft, OfficeTemplate } from './catalog';
import { downloadOfficeHtml } from './template-engine';
import { TemplatePreview } from './TemplatePreview';
import { OfficeDialogHeader } from './OfficeDialogHeader';
import { downloadOfficeFile } from './export';
export interface OfficeFilePreviewProps { draft:OfficeDraft; template:OfficeTemplate; page?:number }
export function OfficeDocumentPreview(props:OfficeFilePreviewProps){return <TemplatePreview {...props}/>;}
export function OfficePresentationPreview(props:OfficeFilePreviewProps){return <TemplatePreview {...props}/>;}
export function OfficeSpreadsheetPreview(props:OfficeFilePreviewProps){return <TemplatePreview {...props}/>;}
export function OfficeFilePreview({draft,template,page=0}:OfficeFilePreviewProps){const View=template.kind==='document'?OfficeDocumentPreview:template.kind==='presentation'?OfficePresentationPreview:OfficeSpreadsheetPreview;return <View draft={draft} template={template} page={page}/>;}
export function OfficeFileDialog({draft,template,onClose,onChangeTemplate,disabled=false}:{draft:OfficeDraft;template:OfficeTemplate;onClose:()=>void;onChangeTemplate?:()=>void;disabled?:boolean}) {
 const layout=useOfficeDialogLayout(template,draft,'preview');
 const dialogStyle={...useOfficeTheme(),'--office-window-width':`${layout.width}px`};const [stage,setStage]=useState<HTMLDivElement|null>(null);
 const [page,setPage]=useState(0);const [zoom,setZoom]=useState(100);const [size,setSize]=useState({width:1280,height:760});
 const [busy,setBusy]=useState(false);const [api,holder]=message.useMessage();
 useEffect(()=>{const el=stage;if(!el)return;const observer=new ResizeObserver(()=>setSize({width:el.clientWidth,height:el.clientHeight}));observer.observe(el);return()=>observer.disconnect();},[stage]);
 const download=async()=>{setBusy(true);try{await downloadOfficeFile(draft,template);}catch{api.error('文件导出失败，请重试。');}finally{setBusy(false);}};
 const extension=template.kind==='document'?'DOCX':template.kind==='presentation'?'PPTX':'XLSX';
 const count=template.kind==='presentation'?`${draft.sections.length} 页演示`:template.kind==='document'?`${draft.sections.length} 个章节`:`${draft.rows.length} 行数据`;
 const fitWidth=template.kind==='document'?Math.min(layout.canvasWidth,Math.max(240,size.width-64)):Math.min(Math.max(240,size.width-64),Math.max(160,size.height-64)*template.viewport.width/template.viewport.height);
 return <Modal open style={dialogStyle} title={null} footer={null} width={layout.width} className="office-dialog office-file-dialog" onCancel={onClose} destroyOnHidden closeIcon={null}>
 {holder}<OfficeDialogHeader template={template} title={draft.title} subtitle={template.style.name} onClose={onClose} closeLabel="关闭文件预览"/>
 <div className="office-file-stage" ref={setStage}><div className="office-file-canvas" style={{width:fitWidth*zoom/100}}><OfficeFilePreview draft={draft} template={template} page={page}/></div></div>
 <footer className="office-dialog-footer office-preview-footer">
  <div className="office-preview-summary"><span className="office-preview-format">{extension}</span><span>{count}</span></div>
  <div className="office-preview-controls">
   {template.kind==='presentation'&&<div className="office-preview-pages"><Button type="text" shape="circle" aria-label="上一页" icon={<LeftOutlined/>} disabled={page===0} onClick={()=>setPage(v=>v-1)}/><span>{page+1}<i>/ {draft.sections.length}</i></span><Button type="text" shape="circle" aria-label="下一页" icon={<RightOutlined/>} disabled={page>=draft.sections.length-1} onClick={()=>setPage(v=>v+1)}/></div>}
   <div className="office-preview-zoom"><Button type="text" shape="circle" aria-label="缩小预览" icon={<MinusOutlined/>} disabled={zoom<=50} onClick={()=>setZoom(v=>Math.max(50,v-25))}/><Tooltip title={template.kind==='document'?'点击适应宽度':'点击适应页面'}><Button type="text" className="office-preview-zoom-value" aria-label="重置预览缩放" onClick={()=>setZoom(100)}>{zoom}%</Button></Tooltip><Button type="text" shape="circle" aria-label="放大预览" icon={<PlusOutlined/>} disabled={zoom>=175} onClick={()=>setZoom(v=>Math.min(175,v+25))}/></div>
  </div>
  <div className="office-preview-actions">{onChangeTemplate&&<Button size="small" className="office-change-template" icon={<SwapOutlined/>} disabled={disabled} onClick={onChangeTemplate}>更换模板</Button>}
   <Space.Compact className="office-export-group"><Button size="small" type="primary" loading={busy} icon={<DownloadOutlined/>} onClick={download}>导出 {extension}</Button><Dropdown trigger={['click']} menu={{items:[{key:'html',label:'下载 HTML',icon:<CodeOutlined/>}],onClick:()=>downloadOfficeHtml(template,draft)}}><Button size="small" type="primary" icon={<DownOutlined/>} aria-label="更多导出格式"/></Dropdown></Space.Compact>
  </div>
 </footer>
 </Modal>;
}
