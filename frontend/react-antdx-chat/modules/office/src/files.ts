import { useSyncExternalStore } from 'react';
import { isOfficeDraft, resolveOfficeTemplate } from './catalog';
import type { OfficeDraft } from './catalog';
const key='agentstart.office.drafts.v1';
function read(){try{const raw:unknown=JSON.parse(localStorage.getItem(key)??'[]');return {drafts:Array.isArray(raw)?raw.filter(isOfficeDraft).map(d=>({...d,templateId:resolveOfficeTemplate(d.templateId)!.id})):[],error:!Array.isArray(raw)||raw.some(d=>!isOfficeDraft(d))};}catch{return {drafts:[] as OfficeDraft[],error:true};}}
let state=read();const listeners=new Set<()=>void>();
const subscribe=(fn:()=>void)=>{listeners.add(fn);return()=>{listeners.delete(fn);};};
function emit(){listeners.forEach(fn=>fn());}
window.addEventListener('storage',event=>{if(event.key===key||event.key===null){state=read();emit();}});
export const useOfficeFiles=()=>useSyncExternalStore(subscribe,()=>state);
function write(drafts:OfficeDraft[]){localStorage.setItem(key,JSON.stringify(drafts));state={drafts,error:false};emit();}
export function saveOfficeDraft(draft:OfficeDraft){write([structuredClone(draft),...state.drafts.filter(d=>d.id!==draft.id)]);}
export function removeOfficeDraft(id:string){write(state.drafts.filter(d=>d.id!==id));}
