import { Button, Table, Tag } from 'antd';
import { DownloadOutlined } from '@ant-design/icons';
import { createOfficeDraft, kindLabels, officeTemplates } from './catalog';
import type { OfficeTemplate } from './catalog';
import { downloadOfficeHtml, officeTemplateSources } from './template-engine';
export function TemplateLibrary({onPreview}:{onPreview:(template:OfficeTemplate)=>void}) {
 return <section className="office-template-library"><div className="office-files-heading"><h2>精选 HTML 模板</h2><span>12 套独立版式 · 版本、来源与许可可追溯</span></div><p className="office-local-note">每套模板都保存在本地，包含完整 HTML、内联样式和可编辑示例内容。预览无需外部字体或脚本。</p><Table rowKey="id" dataSource={officeTemplates} size="small" pagination={false} scroll={{x:900}} columns={[
 {title:'模板',dataIndex:'name',render:(name:string,t:OfficeTemplate)=><div><strong>{name.split(' · ')[1]}</strong><small className="office-library-path">{t.htmlFile}</small></div>},
 {title:'类型',dataIndex:'kind',render:(kind:OfficeTemplate['kind'])=><Tag>{kindLabels[kind]}</Tag>},
 {title:'开源来源',dataIndex:'sourceId',render:(id:string)=>{const source=officeTemplateSources.find(s=>s.id===id)!;return <a href={`${source.repository}/tree/${source.commit}`} target="_blank" rel="noreferrer">{source.name}</a>;}},
 {title:'许可',render:()=> <Tag color="green">MIT</Tag>},
 {title:'版本',dataIndex:'version',render:(v:number)=>`v${v}.0`},
 {title:'操作',render:(_:unknown,t:OfficeTemplate)=><div className="office-library-actions"><Button size="small" onClick={()=>onPreview(t)}>预览</Button><Button size="small" icon={<DownloadOutlined/>} onClick={()=>downloadOfficeHtml(t,createOfficeDraft(t))}>HTML</Button></div>},
 ]}/></section>;
}
