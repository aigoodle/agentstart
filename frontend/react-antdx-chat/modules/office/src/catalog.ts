import templateCatalog from './templates/catalog.json';
export type OfficeKind = 'document' | 'presentation' | 'spreadsheet';
export interface OfficeStyle { id: string; name: string; color: string; paper: string; ink: string; accent: string; layout: 'orbit' | 'ledger' | 'editorial' | 'landscape' | 'blocks' | 'minimal' | 'botanical' | 'ribbon' }
export interface OfficeTemplate { id: string; name: string; kind: OfficeKind; style: OfficeStyle; description: string; sections: string[]; rows: string[][]; content: {title:string;body:string}[]; htmlFile:string; layoutKey:string; sourceId:string; version:number; schemaVersion:1; subtitle:string; viewport:{width:number;height:number} }
export interface OfficeDraft { templateVersion?: number; conversationId?: string; id: string; templateId: string; title: string; sections: { title: string; body: string }[]; rows: string[][]; updatedAt: string }
export const kindLabels: Record<OfficeKind, string> = { document: '文稿', presentation: 'PPT 演示', spreadsheet: 'Excel 表格' };
export const officeStyles: OfficeStyle[] = [
 { id:'tech',name:'未来科技',color:'#2557eb',paper:'#edf3ff',ink:'#162b64',accent:'#23b8c4',layout:'orbit' },
 { id:'finance',name:'专业金融',color:'#153d36',paper:'#f1f6f1',ink:'#163b35',accent:'#ac822b',layout:'ledger' },
 { id:'humanities',name:'人文书刊',color:'#a33d56',paper:'#fbf0f0',ink:'#592d3a',accent:'#da9678',layout:'editorial' },
 { id:'travel',name:'山海旅行',color:'#007d92',paper:'#e9f8fa',ink:'#124756',accent:'#ffb15b',layout:'landscape' },
 { id:'vibrant',name:'缤纷创意',color:'#7138ce',paper:'#f4edff',ink:'#4b247b',accent:'#f47c39',layout:'blocks' },
 { id:'minimal',name:'极简商务',color:'#394c65',paper:'#f0f3f7',ink:'#26364c',accent:'#7a92ad',layout:'minimal' },
 { id:'nature',name:'自然生态',color:'#438248',paper:'#f0f7e8',ink:'#285134',accent:'#adbd50',layout:'botanical' },
 { id:'festival',name:'活力庆典',color:'#cb394b',paper:'#fff1e9',ink:'#882b3b',accent:'#f2aa32',layout:'ribbon' },
];
export const officeTemplates: OfficeTemplate[] = templateCatalog as OfficeTemplate[];
const legacyDefaults: Record<OfficeKind, string[]> = { document:['executive-report','professional-resume','field-journal'],presentation:['orbit-launch','capital-pitch','culture-salon'],spreadsheet:['budget-ledger','delivery-board','travel-planner'] };
/** Removed color variants are aliases only, never listed as separate templates. */
export function resolveOfficeTemplate(id: string): OfficeTemplate | undefined {
 const exact=officeTemplates.find(t=>t.id===id);if(exact)return exact;
 const match=/^(tech|finance|humanities|travel|vibrant|minimal|nature|festival)-(document|presentation|spreadsheet)-([123])$/.exec(id);
 if(!match)return undefined;
 const kind=match[2] as OfficeKind;
 const target=match[1]==='finance'&&kind==='document'?'studio-invoice':match[1]==='travel'&&kind==='document'?'field-journal':match[1]==='travel'&&kind==='presentation'?'coastal-itinerary':legacyDefaults[kind][Number(match[3])-1];
 return officeTemplates.find(t=>t.id===target);
}
export function createOfficeDraft(template: OfficeTemplate): OfficeDraft {
 return {id:crypto.randomUUID(),templateId:template.id,templateVersion:template.version,title:template.name.split(' · ')[1],sections:structuredClone(template.content),rows:template.rows.map(row=>[...row]),updatedAt:new Date().toISOString()};
}
/** Intentionally limited formula evaluator; arbitrary expressions are never executed. */
export function cellDisplay(rows: string[][], value: string): string {
 if (!value.startsWith('=')) return value;
 const match = /^=SUM\(([A-Z])(\d+):\1(\d+)\)$/i.exec(value);
 if (!match) return '#不支持的公式';
 const col=match[1].toUpperCase().charCodeAt(0)-65,start=Number(match[2]),end=Number(match[3]);
 if(start<1 || end<start || end>rows.length) return '#范围错误';
 const values=rows.slice(start-1,end).map(row=>row[col] ?? '');
 if(values.some(v=>v.startsWith('='))) return '#公式引用';
 return String(values.reduce((sum,v)=>sum+(Number(v)||0),0));
}
export function isOfficeDraft(value: unknown): value is OfficeDraft {
 if(!value || typeof value !== 'object') return false;
 const d=value as OfficeDraft;
 return typeof d.id==='string' && typeof d.title==='string' && typeof d.updatedAt==='string' && !!resolveOfficeTemplate(d.templateId) && Array.isArray(d.sections) && d.sections.every(s=>s && typeof s.title==='string' && typeof s.body==='string') && Array.isArray(d.rows) && d.rows.every(r=>Array.isArray(r) && r.every(c=>typeof c==='string'));
}
