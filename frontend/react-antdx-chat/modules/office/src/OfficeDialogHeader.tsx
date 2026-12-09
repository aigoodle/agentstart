import { Button, Tooltip } from 'antd';
import { CloseOutlined, FileExcelOutlined, FilePptOutlined, FileWordOutlined, InfoCircleOutlined } from '@ant-design/icons';
import type { CSSProperties } from 'react';
import type { OfficeTemplate } from './catalog';
import { kindLabels } from './catalog';
import { officeTemplateSources } from './template-engine';
export function OfficeDialogHeader({template,title,subtitle,onClose,closeLabel}: {template:OfficeTemplate;title:string;subtitle:string;onClose:()=>void;closeLabel:string}) {
 const Icon=template.kind==='document'?FileWordOutlined:template.kind==='presentation'?FilePptOutlined:FileExcelOutlined;
 const source=officeTemplateSources.find(s=>s.id===template.sourceId);
 return <header className="office-dialog-heading office-immersive-heading">
  <div className="office-dialog-identity"><div className="office-dialog-file-icon" style={{'--office-file-color':template.style.color} as CSSProperties}><Icon/></div><div className="office-dialog-title"><h2 title={title}>{title}</h2><div className="office-dialog-meta"><span className="office-dialog-kind">{kindLabels[template.kind]}</span><span>{subtitle}</span><Tooltip title={`${source?.name??''} 改编 · MIT 许可 · 模板 v${template.version}.0`}><button className="office-dialog-source" aria-label="查看模板来源与许可"><InfoCircleOutlined/></button></Tooltip></div></div></div>
  <Tooltip title="关闭"><Button size="small" className="office-dialog-exit" type="text" icon={<CloseOutlined/>} aria-label={closeLabel} onClick={onClose}/></Tooltip>
 </header>;
}
