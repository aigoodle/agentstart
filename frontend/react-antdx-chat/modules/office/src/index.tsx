import { AppstoreOutlined, FileExcelOutlined, FilePptOutlined, FileWordOutlined } from '@ant-design/icons';
import type { WorkspaceModule } from '@agentstart/sdk/modules';
import { defineHomeContent } from '@agentstart/sdk/home-content';
import metadata from '../package.json';
import { officeTemplates } from './catalog';
import { officeCreationSnapshot } from './workflow';
import cover from './assets/office.svg';
const pages=[
 {id:'office',path:'/office' as const,label:'Office 办公',description:`${officeTemplates.length} 套精选 HTML 模板，创建、预览和导出办公文件`,icon:<AppstoreOutlined/>},
 {id:'office-documents',path:'/office/documents' as const,label:'文稿创作',description:'经营报告、报价单、设计师履历与山野手记',icon:<FileWordOutlined/>},
 {id:'office-presentations',path:'/office/presentations' as const,label:'PPT 演示',description:'产品发布、投资提案、人文沙龙与海岸旅行',icon:<FilePptOutlined/>},
 {id:'office-spreadsheets',path:'/office/spreadsheets' as const,label:'Excel 表格',description:'预算台账、项目追踪、活动复盘与旅行账本',icon:<FileExcelOutlined/>},
];
export default {
 id:metadata.agentstart.id,applicationGroup:{label:'Office 办公'},
 conversations:[{id:'creation',pageIds:pages.map(p=>p.id),load:()=>import('./conversation').then(m=>m.default)}],
 creationModes:[{id:'office',label:'Office 办公',title:'从一份模板，开始今天的办公创作',placeholder:'描述文稿、PPT 或表格的主题与内容…',icon:<FileWordOutlined/>,order:45,tone:'blue',pageId:'office',actionLabel:'提交办公创作',defaults:{templateId:'executive-report'},conversation:{id:'creation',buildSnapshot:({draft,values})=>officeCreationSnapshot(values.templateId,draft)},buildSearch:()=>({}),toolbar:()=>import('./CreationToolbar')}],
 homeContent: defineHomeContent({
   categories: [{id: 'office', label: '办公模板', order: 25}],
   recommendations: pages.map((p,i)=>({id:p.id,pageId:p.id,order:45+i,taskOrder:70+i,badge:i===0?'新应用':undefined})),
   items: pages.map((p,i)=>({
     id: p.id, pageId: p.id, title: p.label, description: p.description, image: 'cover',
     position: ['center', 'left', '56% center', 'right'][i],
     category: 'office', recommended: p.id === 'office' || p.id === 'office-spreadsheets',
     order: 80+i, label: i===0 ? '模板中心' : '办公工具',
   })),
 }, {cover}),
 pages:pages.map(p=>({...p,menu:false,home:{order:65},application:{cover,category:'日常办公',summary:p.description,tags:['模板','预览',p.id==='office'?'Office':p.id==='office-documents'?'Word':p.id==='office-presentations'?'PowerPoint':'Excel']},load:()=>import('./Page')})),
} satisfies WorkspaceModule;
