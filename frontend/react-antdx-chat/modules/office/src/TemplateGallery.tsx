import { useState } from 'react';
import { Button, Empty, Input, Segmented } from 'antd';
import { ArrowRightOutlined, SearchOutlined } from '@ant-design/icons';
import { kindLabels, officeStyles, officeTemplates } from './catalog';
import type { OfficeKind, OfficeTemplate } from './catalog';
import { TemplatePreview } from './TemplatePreview';
export interface TemplateGalleryProps { kind?: OfficeKind; onPreview: (template: OfficeTemplate) => void; onCreate: (template: OfficeTemplate) => void }
const kinds: OfficeKind[] = ['document', 'presentation', 'spreadsheet'];
const subtitles = { document: '把内容写得有条理', presentation: '让每一页都有表现力', spreadsheet: '让计划与数据一目了然' };
export function TemplateGallery({kind,onPreview,onCreate}:TemplateGalleryProps) {
 const [query,setQuery]=useState(''); const [style,setStyle]=useState('all'); const [filter,setFilter]=useState('all');
 const items=officeTemplates.filter(t=>(!kind || t.kind===kind) && (filter==='all' || t.kind===filter) && (style==='all' || t.style.id===style) && `${t.name}${t.description}${kindLabels[t.kind]}`.toLowerCase().includes(query.toLowerCase()));
 const grouped = !kind && filter==='all' && !query && style==='all';
 return <section className="office-gallery">
 <div className="office-gallery-toolbar"><div className="office-type-control">{!kind ? <Segmented aria-label="文件类型" value={filter} onChange={v=>setFilter(String(v))} options={[{label:'全部模板',value:'all'},...Object.entries(kindLabels).map(([value,label])=>({value,label}))]}/> : <h2>{kindLabels[kind]}模板</h2>}<span className="office-template-count">{items.length} 套</span></div><Input aria-label="搜索模板" placeholder="搜索模板、场景或风格" prefix={<SearchOutlined/>} value={query} onChange={e=>setQuery(e.target.value)} allowClear/></div>
 <div className="office-style-filters" aria-label="模板风格">{[{id:'all',name:'全部风格',color:'#68768a'},...officeStyles.filter(s=>officeTemplates.some(t=>t.style.id===s.id))].map(s=><button key={s.id} aria-pressed={style===s.id} className={style===s.id?'selected':''} onClick={()=>setStyle(s.id)}><i style={{background:s.color}}/>{s.name}</button>)}</div>
 {kinds.map(type=>{
  const matches=items.filter(t=>t.kind===type);
  if(!matches.length) return null;
  const ordered=matches;
  const visible=grouped ? ordered.slice(0,6) : ordered;
  return <section key={type} className={`office-template-section office-section-${type}`}>
   <div className="office-section-heading"><div><h2>{kindLabels[type]}</h2><span>{subtitles[type]}</span></div>{grouped && <Button type="text" size="small" onClick={()=>setFilter(type)}>查看全部 {matches.length} 套 <ArrowRightOutlined/></Button>}</div>
   <div className="office-template-grid">{visible.map(t=><article key={t.id} className={`office-template-card office-card-${type}`}>
    <button className="office-preview-trigger" aria-label={`预览${t.name}`} onClick={()=>onPreview(t)}><TemplatePreview template={t} compact/></button>
    <div className="office-template-info"><span className="office-template-style"><i style={{background:t.style.color}}/>{t.style.name}</span><h3>{t.name.split(' · ')[1]}</h3><p>{t.description}</p><div className="office-template-actions"><Button size="small" onClick={()=>onPreview(t)}>预览</Button><Button size="small" type="primary" onClick={()=>onCreate(t)}>使用模板</Button></div></div>
   </article>)}</div>
  </section>;
 })}
 {!items.length && <Empty description="没有匹配模板，请尝试其他关键词或风格"/>}</section>;
}
