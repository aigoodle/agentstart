import assert from 'node:assert/strict';
import test from 'node:test';
import { createRequire } from 'node:module';
import { fileURLToPath } from 'node:url';
import path from 'node:path';
import { loadOfficeModels } from './office-runtime.mjs';
const root=fileURLToPath(new URL('../modules/office/',import.meta.url));
const require=createRequire(path.join(root,'package.json'));
const JSZip=require(require.resolve('jszip',{paths:[path.dirname(require.resolve('docx'))]}));
const ExcelJS=require('exceljs');
const [catalog,workflow,files,html] = await loadOfficeModels(['catalog','workflow','export','template-engine']);
const {officeTemplates,createOfficeDraft}=catalog;
const {buildOfficeFile}=files;
 await test('template-only submissions fork a new file, preserve content and use a short message',()=>{
  const source=createOfficeDraft(officeTemplates.find(t=>t.id==='executive-report'));
  source.title='季度策划';source.sections[0].body='保留这段手写正文';
  const frozen=JSON.stringify(source);
  const switched=workflow.switchOfficeTemplate(source,officeTemplates.find(t=>t.id==='professional-resume'));
  const request=workflow.buildOfficeSubmission(switched,'',source);
  assert.equal(request.input,'切换为「缤纷创意 · 产品设计师履历」模板');
  assert.equal(request.snapshot.action,'template-switch');assert.notEqual(request.snapshot.draft.id,source.id);
  const result=workflow.executeOfficeRequest(request.input,request.snapshot,true);
  assert.deepEqual(result.draft.sections,source.sections);assert.equal(result.draft.title,source.title);
  assert.equal(JSON.stringify(source),frozen);
  assert.throws(()=>workflow.switchOfficeTemplate(source,officeTemplates.find(t=>t.kind==='spreadsheet')),/相同文件类型/);
 });
 await test('template switching in an existing conversation keeps file identity and does not add content',()=>{
  for(const kind of ['document','presentation','spreadsheet']){
   const templates=officeTemplates.filter(t=>t.kind===kind),source=createOfficeDraft(templates[0]);
   source.conversationId='operation-current';const original=JSON.stringify(source);
   const changed=workflow.switchOfficeTemplate(source,templates[1]);
   const request=workflow.buildOfficeSubmission(changed,'',source,{conversationId:source.conversationId});
   assert.equal(request.snapshot.draft.id,source.id);assert.equal(request.snapshot.draft.conversationId,source.conversationId);
   const result=workflow.executeOfficeRequest(request.input,request.snapshot,false);
   assert.equal(result.draft.templateId,templates[1].id);assert.deepEqual(result.draft.sections,source.sections);assert.deepEqual(result.draft.rows,source.rows);
   assert.equal(result.draft.id,source.id);assert.equal(JSON.stringify(source),original);
  }
 });
 await test('edited file metadata in a continuation does not inject a synthetic request into the document',()=>{
  const source=createOfficeDraft(officeTemplates[0]);const edited={...source,title:'新的文件名称'};
  const request=workflow.buildOfficeSubmission(edited,'',source,{conversationId:'operation-existing'});
  const result=workflow.executeOfficeRequest(request.input,request.snapshot,false);
  assert.equal(result.draft.title,'新的文件名称');assert.deepEqual(result.draft.sections,source.sections);
 });
 await test('new requirements remain visible, follow-up results do not mutate historical cards',()=>{
  const source=createOfficeDraft(officeTemplates[0]);
  const switched=workflow.switchOfficeTemplate(source,officeTemplates.find(t=>t.id==='field-journal'));
  const request=workflow.buildOfficeSubmission(switched,'增加市场分析',source);
  assert.equal(request.input,'增加市场分析');assert.equal(request.snapshot.action,'revise');
  const result=workflow.executeOfficeRequest(request.input,request.snapshot,true);
  assert.equal(result.draft.sections[0].body,source.sections[0].body);assert.equal(result.draft.sections.at(-1).body,'增加市场分析');
  const before=JSON.stringify(result);
  const next=workflow.executeOfficeRequest('补充截止日期',result,false);
  assert.equal(next.draft.sections.at(-1).body,'补充截止日期');assert.equal(JSON.stringify(result),before);
 });

 for(const kind of ['document','presentation','spreadsheet']) await test(`exports editable ${kind} file with content and styles`,async()=>{
  const template=officeTemplates.find(t=>t.kind===kind),draft=createOfficeDraft(template);draft.title='导出验证';
  const {blob,extension}=await buildOfficeFile(draft,template);assert.ok(blob.size>1000);
  const bytes=new Uint8Array(await blob.arrayBuffer());const zip=await JSZip.loadAsync(bytes);
  if(kind==='document'){assert.equal(extension,'docx');const xml=await zip.file('word/document.xml').async('string');assert.ok(xml.includes('导出验证'));assert.ok(xml.includes(draft.sections[1].title));}
  if(kind==='presentation'){assert.equal(extension,'pptx');const slides=Object.keys(zip.files).filter(p=>/^ppt\/slides\/slide\d+\.xml$/.test(p));assert.equal(slides.length,draft.sections.length);assert.ok((await zip.file('ppt/slides/slide1.xml').async('string')).includes('导出验证'));}
  if(kind==='spreadsheet'){assert.equal(extension,'xlsx');const workbook=new ExcelJS.Workbook();await workbook.xlsx.load(bytes);assert.equal(workbook.worksheets[0].getCell('B6').formula,'SUM(B2:B5)');assert.equal(workbook.worksheets[0].getCell('B6').result,55000);assert.equal(workbook.worksheets[0].getCell('A1').value,'费用项目');}
 });


await test('all HTML templates are complete, local, licensed and escape editable content',()=>{
 for(const template of officeTemplates){
  const draft=createOfficeDraft(template);draft.title='<script>alert(1)</script>';
  if(draft.sections.length)draft.sections[0].body='<img src=x onerror=alert(1)>';
  const document=html.renderOfficeHtml(template,draft);
  assert.match(document,/^<!doctype html>/i);assert.match(document,/<html lang="zh-CN">/);assert.match(document,/Content-Security-Policy/);
  assert.ok(document.includes('Permission is hereby granted'));assert.ok(document.includes('&lt;script&gt;'));
  assert.ok(!document.includes('<script'));assert.ok(!document.includes('<img src=x'));assert.ok(!document.includes('{{TITLE}}'));
  assert.ok(!/url\(|@import|<script|<link|<iframe|onerror=/i.test(document.replace(/&lt;.*?&gt;/gs,'')));
  assert.ok(html.officeTemplateSources.some(s=>s.id===template.sourceId && s.license==='MIT' && /^[a-f0-9]{40}$/.test(s.commit)));
 }
});

await test('HTML deck download includes every populated slide',()=>{
 const template=officeTemplates.find(t=>t.kind==='presentation'),draft=createOfficeDraft(template);
 const document=html.renderOfficeHtmlFile(template,draft);
 for(const section of draft.sections.slice(1))assert.ok(document.includes(section.title));
 assert.equal((document.match(/class="reveal launch"/g)??[]).length,draft.sections.length);
 assert.ok(document.includes(draft.sections.at(-1).body));
});

await test('layouts differ in HTML structure rather than only colors or sample headings',()=>{
 const structures=officeTemplates.map(template=>{
  const htmlText=html.renderOfficeHtml(template);
  const body=htmlText.match(/<body>([\s\S]*?)<\/body>/)[1];
  return (body.match(/<\/?[a-z][^>]*>/gi)??[]).map(tag=>tag.replace(/\s[^>]*>/,'>')).join('');
 });
 assert.equal(new Set(structures).size,officeTemplates.length);
});
