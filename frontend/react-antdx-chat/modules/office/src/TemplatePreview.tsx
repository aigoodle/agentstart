import { useEffect, useRef, useState } from 'react';
import type { CSSProperties } from 'react';
import type { OfficeDraft, OfficeTemplate } from './catalog';
import { renderOfficeHtml } from './template-engine';
import './style.css';
export interface TemplatePreviewProps { template: OfficeTemplate; draft?: OfficeDraft; page?: number; compact?: boolean }
export function TemplatePreview({template,draft,page=0,compact=false}:TemplatePreviewProps) {
 const frame=useRef<HTMLDivElement>(null);const [width,setWidth]=useState(template.viewport.width);
 useEffect(()=>{const el=frame.current;if(!el)return;const observer=new ResizeObserver(()=>setWidth(el.clientWidth));observer.observe(el);setWidth(el.clientWidth);return()=>observer.disconnect();},[]);
 const html=renderOfficeHtml(template,draft,page);
 const style={'--office-color':template.style.color,'--office-paper':template.style.paper,'--office-ink':template.style.ink,'--office-accent':template.style.accent,aspectRatio:`${template.viewport.width}/${template.viewport.height}`} as CSSProperties;
 return <div ref={frame} className={`office-preview office-html-preview office-preview-${template.kind} ${compact?'office-compact':''}`} style={style}>
  <iframe title={`${draft?.title??template.name} · HTML 预览`} sandbox="" referrerPolicy="no-referrer" loading={compact?'lazy':'eager'} tabIndex={compact?-1:0} srcDoc={html} style={{width:template.viewport.width,height:template.viewport.height,transform:`scale(${width/template.viewport.width})`,pointerEvents:compact?'none':'auto'}}/>
 </div>;
}
