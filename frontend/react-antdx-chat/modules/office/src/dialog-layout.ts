import type { OfficeDraft, OfficeTemplate } from './catalog';
export interface OfficeDialogLayout { width:number; canvasWidth:number; formWidth:number; stacked:boolean }
/** Size the reading surface before adding controls; keep a real margin on every screen. */
export function calculateOfficeDialogLayout(template:OfficeTemplate,draft:OfficeDraft,viewport:{width:number;height:number},mode:'preview'|'create'):OfficeDialogLayout {
 const available=Math.max(1,viewport.width-(viewport.width<=600?24:80));
 const ratio=template.viewport.width/template.viewport.height;
 const height=Math.max(240,viewport.height-210);
 let canvasWidth:number;
 if(template.kind==='document'){
  const average=draft.sections.reduce((sum,s)=>sum+s.body.length,0)/Math.max(1,draft.sections.length);
  const columns=['report','journal'].includes(template.layoutKey);
  canvasWidth=Math.max(template.viewport.width,columns?860:template.layoutKey==='resume'?840:0,average>300?900:0);
 }else if(template.kind==='presentation'){
  canvasWidth=Math.max(720,Math.min(1500,height*ratio));
 }else{
  const columns=Math.max(0,...draft.rows.map(row=>row.length));
  const textWidth=(value:string)=>Array.from(value).reduce((sum,char)=>sum+((char.codePointAt(0)??0)>127?12:7),0);
  const estimated=Array.from({length:columns},(_,col)=>Math.max(96,Math.min(340,Math.max(0,...draft.rows.map(row=>textWidth(row[col]??'')))+32))).reduce((sum,n)=>sum+n,0);
  canvasWidth=Math.max(template.viewport.width+Math.max(0,columns-4)*120,estimated+80);
 }
 const formWidth=available>=1250?440:400;
 const target=mode==='preview'?canvasWidth+96:Math.min(canvasWidth,template.kind==='document'?height*ratio:Math.max(900,available-formWidth-80))+formWidth+80;
 const width=Math.round(Math.min(available,Math.max(mode==='preview'?760:920,target)));
 return {width,canvasWidth:Math.round(canvasWidth),formWidth,stacked:mode==='create'&&width<900};
}
