import { useEffect, useState } from 'react';
import { artifactReferenceId, artifactUrl, resolveArtifactId } from './artifacts';
/** Resolve owned object URLs to fresh access links; external HTTP(S) URLs remain unchanged. */
export function useArtifactUrl(source?: string) {
 const id = artifactReferenceId(source);
 const http = !!source && /^https?:\/\//i.test(source);
 const [value, setValue] = useState<{source?: string; url?: string; error?: string}>({});
 useEffect(() => {
  if (!id && !http) return;
  let active = true;
  let timer: ReturnType<typeof setInterval> | undefined;
  const start = async () => {
   let ownedId = id;
   if (!ownedId && source) {
    try { ownedId = await resolveArtifactId(source); } catch { /* External images do not require artifact access. */ }
   }
   if (!active) return;
   if (!ownedId) { setValue({source, url: source}); return; }
   const load = () => { void artifactUrl(ownedId).then(result => { if (active) { setValue({source, url: result.url}); if (!new URL(result.url, window.location.origin).search && timer) { clearInterval(timer); timer = undefined; } } }).catch(error => { if (active) setValue({source, error: error instanceof Error ? error.message : '文件不可用'}); }); };
   load(); timer = setInterval(load, 240000);
  };
  void start();
  return () => { active = false; if (timer) clearInterval(timer); };
 }, [id, source, http]);
 if (!id && !http) return {url: source, error: undefined};
 return value.source === source ? value : {url: undefined, error: undefined};
}
