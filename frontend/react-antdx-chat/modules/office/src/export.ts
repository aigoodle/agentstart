import { cellDisplay } from './catalog';
import type { OfficeDraft, OfficeTemplate } from './catalog';
export async function buildOfficeFile(draft: OfficeDraft, template: OfficeTemplate): Promise<{blob:Blob; extension:string}> {
 const color=template.style.color.slice(1),ink=template.style.ink.slice(1),paper=template.style.paper.slice(1);
 if(template.kind==='document') {
  const {Document,Packer,Paragraph,TextRun,HeadingLevel}=await import('docx');
  const doc=new Document({styles:{default:{document:{run:{font:'Microsoft YaHei',size:22,color:ink},paragraph:{spacing:{after:180,line:360}}}}},sections:[{children:[new Paragraph({text:draft.title,heading:HeadingLevel.TITLE}),...draft.sections.flatMap(s=>[new Paragraph({heading:HeadingLevel.HEADING_1,children:[new TextRun({text:s.title,color,bold:true})]}),...s.body.split('\n').map(text=>new Paragraph({text}))])]}]});
  return {blob:await Packer.toBlob(doc),extension:'docx'};
 }
 if(template.kind==='presentation') {
  const {default:PptxGenJS}=await import('pptxgenjs'); const deck=new PptxGenJS();deck.layout='LAYOUT_WIDE';deck.title=draft.title;deck.subject=template.name;deck.author='Office 工作室';deck.theme={headFontFace:'Microsoft YaHei',bodyFontFace:'Microsoft YaHei'};
  draft.sections.forEach((section,i)=>{const slide=deck.addSlide();slide.background={color:paper};
   slide.addShape(deck.ShapeType.rect,{x:0,y:0,w:0.18,h:7.5,fill:{color},line:{color}});
   const shape=template.style.layout==='orbit'||template.style.layout==='botanical'?deck.ShapeType.ellipse:deck.ShapeType.rect;
   slide.addShape(shape,{x:10.2,y:0.5,w:2.4,h:2.4,fill:{color:template.style.accent.slice(1),transparency:35},line:{transparency:100}});
   slide.addText(template.style.name,{x:0.8,y:0.5,w:7,h:0.4,fontSize:13,color});
   slide.addText(i===0?draft.title:section.title,{x:0.8,y:1.6,w:10,h:1.2,fontSize:34,bold:true,color:ink,breakLine:false,fit:'shrink'});
   slide.addText(section.body,{x:0.85,y:3.15,w:10.5,h:2.9,fontSize:20,color:ink,fit:'shrink',valign:'top'});
   slide.addText(`${i+1} / ${draft.sections.length}`,{x:11.5,y:6.7,w:1,h:0.3,fontSize:11,color:ink});
  });
  return {blob:await deck.write({outputType:'blob'}) as Blob,extension:'pptx'};
 }
 const {default:ExcelJS}=await import('exceljs');const workbook=new ExcelJS.Workbook();workbook.creator='Office 工作室';
 const sheet=workbook.addWorksheet('工作表',{views:[{state:'frozen',ySplit:1}]});
 draft.rows.forEach((row,i)=>row.forEach((value,j)=>{const cell=sheet.getCell(i+1,j+1);
  const result=cellDisplay(draft.rows,value);
  cell.value=value.startsWith('=') && !result.startsWith('#') ? {formula:value.slice(1),result:Number(result)} : /^-?\d+(\.\d+)?$/.test(value)?Number(value):value;
  cell.font={name:'Microsoft YaHei',size:11,color:{argb:`FF${i===0?'FFFFFF':ink}`},bold:i===0 || i===draft.rows.length-1};
  cell.fill={type:'pattern',pattern:'solid',fgColor:{argb:`FF${i===0?color:i%2===0?paper:'FFFFFF'}`}};cell.alignment={vertical:'middle',wrapText:true};
 }));
 sheet.columns.forEach(col=>{col.width=26;});sheet.eachRow(row=>{row.height=30;});
 if(draft.rows.length && draft.rows[0].length) sheet.autoFilter={from:{row:1,column:1},to:{row:draft.rows.length,column:draft.rows[0].length}};
 const buffer=await workbook.xlsx.writeBuffer();
 return {blob:new Blob([new Uint8Array(buffer)],{type:'application/vnd.openxmlformats-officedocument.spreadsheetml.sheet'}),extension:'xlsx'};
}
export async function downloadOfficeFile(draft:OfficeDraft,template:OfficeTemplate) {
 const {blob,extension}=await buildOfficeFile(draft,template);const url=URL.createObjectURL(blob);const a=document.createElement('a');a.href=url;a.download=`${draft.title.replace(/[\\/:*?"<>|]/g,'_')||'未命名'}.${extension}`;a.click();setTimeout(()=>URL.revokeObjectURL(url),10000);
}
