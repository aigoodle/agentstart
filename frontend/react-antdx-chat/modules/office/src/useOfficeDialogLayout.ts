import { useSyncExternalStore } from 'react';
import type { OfficeDraft, OfficeTemplate } from './catalog';
import { calculateOfficeDialogLayout } from './dialog-layout';
const subscribe=(notify:()=>void)=>{window.addEventListener('resize',notify);return()=>window.removeEventListener('resize',notify);};
const viewportSnapshot=()=>`${window.innerWidth},${window.innerHeight}`;
export function useOfficeDialogLayout(template:OfficeTemplate,draft:OfficeDraft,mode:'preview'|'create'){
 const snapshot=useSyncExternalStore(subscribe,viewportSnapshot,()=> '1280,800');
 const [width,height]=snapshot.split(',').map(Number);
 return calculateOfficeDialogLayout(template,draft,{width,height},mode);
}
