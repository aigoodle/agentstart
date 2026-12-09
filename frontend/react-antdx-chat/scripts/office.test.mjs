import assert from 'node:assert/strict';
import test from 'node:test';
import { loadOfficeModels } from './office-runtime.mjs';
const [office,layout] = await loadOfficeModels(['catalog','dialog-layout']);
test('catalog contains 12 structurally distinct, populated HTML templates',()=>{
 assert.equal(office.officeTemplates.length,12);assert.equal(new Set(office.officeTemplates.map(t=>t.id)).size,12);
 assert.equal(new Set(office.officeTemplates.map(t=>t.layoutKey)).size,12);
 for(const kind of Object.keys(office.kindLabels))assert.equal(office.officeTemplates.filter(t=>t.kind===kind).length,4);
 for(const t of office.officeTemplates){assert.ok(t.htmlFile.endsWith('.html'));assert.ok(t.sourceId);assert.equal(t.schemaVersion,1);const draft=office.createOfficeDraft(t);assert.ok(t.kind==='spreadsheet'?draft.rows.length>=6:draft.sections.every(s=>s.body.length>50));}
});
test('all removed color variants resolve without deleting historical content',()=>{
 for(const style of office.officeStyles)for(const kind of Object.keys(office.kindLabels))for(let i=1;i<=3;i++){
  const old=`${style.id}-${kind}-${i}`;const template=office.resolveOfficeTemplate(old);assert.equal(template.kind,kind);
  const draft={...office.createOfficeDraft(template),templateId:old};assert.ok(office.isOfficeDraft(draft));
 }
 assert.equal(office.resolveOfficeTemplate('unknown-document-1'),undefined);
});
test('new drafts do not share editable data with templates or other drafts',()=>{
 for(const t of office.officeTemplates) {
  const a=office.createOfficeDraft(t), b=office.createOfficeDraft(t);assert.notEqual(a.id,b.id);assert.ok(office.isOfficeDraft(a));
  if(a.rows.length){a.rows[0][0]='changed';assert.notEqual(b.rows[0][0],'changed');assert.notEqual(t.rows[0][0],'changed');}
  if(a.sections.length){a.sections[0].title='changed';assert.notEqual(b.sections[0].title,'changed');}
 }
});
test('SUM handles ranges and rejects recursive, unsupported and unsafe expressions',()=>{
 const rows=[['项目','预算'],['A','12'],['B','8'],['合计','=SUM(B2:B3)']];
 assert.equal(office.cellDisplay(rows,rows[3][1]),'20');assert.equal(office.cellDisplay(rows,'=SUM(B2:B9)'),'#范围错误');assert.equal(office.cellDisplay(rows,'=SUM(B2:B4)'),'#公式引用');assert.equal(office.cellDisplay(rows,'=alert(1)'),'#不支持的公式');assert.equal(office.cellDisplay(rows,'hello'),'hello');
});
test('corrupt saved drafts cannot reach the editor',()=>{
 for(const value of [null,{},[],{id:'x',title:'x',templateId:'missing',updatedAt:'today',sections:[],rows:[]},{...office.createOfficeDraft(office.officeTemplates[0]),rows:[[123]]}])assert.equal(office.isOfficeDraft(value),false);
});

test('dialog adapts to paper, slide ratio, table columns and content while keeping side margins',()=>{
 const find=id=>office.officeTemplates.find(t=>t.id===id),screen={width:1800,height:1000};
 const measure=(template,draft=office.createOfficeDraft(template),view=screen,mode='preview')=>layout.calculateOfficeDialogLayout(template,draft,view,mode);
 const doc=find('executive-report'),slide=find('orbit-launch'),budget=find('budget-ledger'),project=find('delivery-board');
 assert.ok(measure(doc).width<measure(slide).width);
 assert.ok(measure(budget).width<measure(project).width);
 assert.ok(measure(slide).width>measure(slide,undefined,{width:1800,height:720}).width);
 const dense=office.createOfficeDraft(budget);dense.rows=dense.rows.map(row=>row.map(()=> '需要保留完整说明的业务内容'.repeat(8)));
 assert.ok(measure(budget,dense).width>measure(budget).width);
 const long=office.createOfficeDraft(find('studio-invoice'));long.sections.forEach(s=>{s.body='完整内容'.repeat(100);});
 assert.ok(measure(find('studio-invoice'),long).width>measure(find('studio-invoice')).width);
 for(const viewport of [{width:390,height:844},{width:800,height:700},{width:1800,height:1000}]){
  for(const template of office.officeTemplates)for(const mode of ['preview','create']){
   const result=measure(template,undefined,viewport,mode);
   assert.ok(result.width<=viewport.width-(viewport.width<=600?24:80));
   assert.ok(result.width>0);
  }
 }
 assert.equal(measure(doc,undefined,{width:390,height:844},'create').stacked,true);
 assert.equal(measure(doc,undefined,screen,'create').stacked,false);
});
