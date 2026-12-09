import { useEffect, useState } from 'react';
import { artifactReferenceId, artifactUrl } from './artifacts';
/** Resolve durable references on display/reload. Expiring tickets never enter saved conversations. */
export function useArtifactUrl(source?: string) {
 const id = artifactReferenceId(source);
 const [value, setValue] = useState<{source?: string; url?: string; error?: string}>({});
 useEffect(() => {
  if (!id) return;
  let active = true;
  const load = () => { void artifactUrl(id).then(result => { if (active) setValue({source, url: result.url}); }).catch(error => { if (active) setValue({source, error: error instanceof Error ? error.message : '文件不可用'}); }); };
  load(); const timer = setInterval(load, 240000);
  return () => {active = false; clearInterval(timer);};
 }, [id, source]);
 if (!id) return {url: source, error: undefined};
 return value.source === source ? value : {url: undefined, error: undefined};
}
