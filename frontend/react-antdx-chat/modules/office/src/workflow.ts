import { createOfficeDraft, isOfficeDraft, officeTemplates, resolveOfficeTemplate } from './catalog';
import type { OfficeDraft, OfficeTemplate } from './catalog';
export function restoreOfficeSnapshot(snapshot: Record<string, unknown>) {
 if(!isOfficeDraft(snapshot.draft)) throw new Error('办公文件内容无效，请重新选择模板。');
 const draft=structuredClone(snapshot.draft);
 const template=resolveOfficeTemplate(draft.templateId)!;
 draft.templateId=template.id;
 draft.templateVersion??=template.version;
 return {draft,template};
}
export function switchOfficeTemplate(draft:OfficeDraft,template:OfficeTemplate):OfficeDraft {
 const previous=resolveOfficeTemplate(draft.templateId);
 if(!previous || previous.kind!==template.kind) throw new Error('请选择相同文件类型的模板。');
 return {...structuredClone(draft),templateId:template.id,templateVersion:template.version};
}
function contentKey(draft:OfficeDraft){return JSON.stringify({title:draft.title,sections:draft.sections,rows:draft.rows});}
export function buildOfficeSubmission(draft:OfficeDraft,prompt:string,source?:OfficeDraft, options: {conversationId?:string} = {}) {
 const {template}=restoreOfficeSnapshot({draft});
 if(!draft.title.trim())throw new Error('请填写文件名称。');
 const templateOnly=!!source && source.templateId!==draft.templateId && contentKey(source)===contentKey(draft) && !prompt.trim();
 const input=templateOnly?`切换为「${template.name}」模板`:prompt.trim() || `使用「${template.name}」模板创建《${draft.title}》`;
 return {input,snapshot:{draft:{...structuredClone(draft),id:options.conversationId?(source?.id??draft.id):crypto.randomUUID(),conversationId:options.conversationId,updatedAt:new Date().toISOString()},prompt:prompt.trim(),action:templateOnly?'template-switch':source?'revise':'create'}};
}
export function executeOfficeRequest(input:string,snapshot:Record<string,unknown>,initial:boolean) {
 const {draft}=restoreOfficeSnapshot(snapshot);
 if(initial && snapshot.action==='create' && typeof snapshot.prompt==='string' && snapshot.prompt.trim() && draft.sections.length) {
  draft.sections[0].body=snapshot.prompt.trim();
 } else if(snapshot.action!=='template-switch' && (snapshot.action==='revise' ? typeof snapshot.prompt==='string' && snapshot.prompt.trim() : !initial)) {
  // Follow-up requirements remain explicit notes rather than a claim of model-generated prose.
  const note={title:'本轮修改要求',body:input};
  if(draft.sections.length)draft.sections.push(note);
  else draft.rows.push(['修改要求',input,...Array(Math.max(0,(draft.rows[0]?.length??2)-2)).fill('')]);
 }
 draft.updatedAt=new Date().toISOString();
 return {draft,pageId:typeof snapshot.pageId==='string'?snapshot.pageId:'office',prompt:'',action:'create'};
}
export function officeCreationSnapshot(templateId:string,prompt:string) {
 const template=officeTemplates.find(t=>t.id===templateId)??officeTemplates[0];
 return buildOfficeSubmission(createOfficeDraft(template),prompt).snapshot;
}
