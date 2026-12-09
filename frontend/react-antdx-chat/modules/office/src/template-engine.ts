import { cellDisplay } from './catalog';
import type { OfficeDraft, OfficeTemplate } from './catalog';
import { officeTemplateHtml, officeTemplateSources } from './html-templates';
export { officeTemplateSources };
export const escapeOfficeHtml=(value:string)=>value.replace(/[&<>"']/g,char=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;',"'":'&#39;'}[char]!));
const csp="default-src 'none'; style-src 'unsafe-inline'; img-src data:; font-src 'none'; base-uri 'none'; form-action 'none'";
/** Only allowlisted, bundled templates are rendered. All editable values are escaped as text. */
export function renderOfficeHtml(template:OfficeTemplate,draft?:OfficeDraft,page=0):string {
 const html=officeTemplateHtml[template.id];if(!html)throw new Error('HTML 模板未注册');
 const sections=draft?.sections??template.content,rows=draft?.rows??template.rows;
 const title=draft?.title??template.name.split(' · ')[1];
 const body=(text:string)=>escapeOfficeHtml(text).replace(/\n/g,'<br>');
 const sectionHtml=(className='')=>sections.map(s=>`<section${className?` class="${className}"`:''}><h2>${escapeOfficeHtml(s.title)}</h2><p>${body(s.body)}</p></section>`).join('');
 const table=`<table class="table"><thead><tr>${(rows[0]??[]).map(c=>`<th>${escapeOfficeHtml(c)}</th>`).join('')}</tr></thead><tbody>${rows.slice(1).map(r=>`<tr>${r.map(c=>`<td>${body(cellDisplay(rows,c))}</td>`).join('')}</tr>`).join('')}</tbody></table>`;
 const total=(col:number)=>{const last=rows.at(-1)?.[col]??'';return Number(cellDisplay(rows,last))||0;};
 const source=officeTemplateSources.find(s=>s.id===template.sourceId);
 const values:Record<string,string>={TITLE:escapeOfficeHtml(title),SUBTITLE:escapeOfficeHtml(template.subtitle),SECTIONS:sectionHtml(),RESUME_SECTIONS:sectionHtml('resume-section'),TABLE:table,SLIDE_TITLE:escapeOfficeHtml(page===0?title:sections[page]?.title??title),SLIDE_BODY:body(sections[page]?.body??''),PAGE:String(page+1),TOTAL:String(sections.length),SOURCE_NAME:escapeOfficeHtml(source?.name??''),COL_B_TOTAL:total(1).toLocaleString('zh-CN'),COL_C_TOTAL:total(2).toLocaleString('zh-CN'),BALANCE:(total(1)-total(2)).toLocaleString('zh-CN')};
 return html.replace(/\{\{([A-Z_]+)\}\}/g,(_,key:string)=>values[key]??'').replace('<head>',`<head><meta http-equiv="Content-Security-Policy" content="${csp}">`);
}
export function renderOfficeHtmlFile(template:OfficeTemplate,draft:OfficeDraft){
 let html=renderOfficeHtml(template,draft);
 if(template.kind==='presentation'){const pages=draft.sections.map((_,page)=>renderOfficeHtml(template,draft,page).match(/<body>([\s\S]*)<\/body>/)?.[1]??'').join('');html=html.replace(/<body>[\s\S]*<\/body>/,()=>`<body>${pages}</body>`).replace('</head>','<style>.reveal{break-after:page;margin-bottom:20px}.reveal:last-child{margin-bottom:0}@media print{.reveal{margin:0}}</style></head>');}
 return html;
}
export function downloadOfficeHtml(template:OfficeTemplate,draft:OfficeDraft){
 const html=renderOfficeHtmlFile(template,draft);
 const blob=new Blob([html],{type:'text/html;charset=utf-8'});const url=URL.createObjectURL(blob);const link=document.createElement('a');link.href=url;link.download=`${draft.title.replace(/[\\/:*?"<>|]/g,'_')||'办公模板'}.html`;link.click();setTimeout(()=>URL.revokeObjectURL(url),10000);
}
