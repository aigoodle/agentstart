import type { ArtifactFile } from '@agentstart/sdk/artifacts';
export type { ArtifactFile } from '@agentstart/sdk/artifacts';
import { getHostAuthHeaders } from './host-session-storage';
export interface StoredArtifact {
 id: string; conversationId: string; executionId: string; runId?: string; nodeId?: string;
 source: string; title: string; filename: string; kind: string; mimeType: string; byteSize: number;
 status: 'PENDING' | 'TRANSFERRING' | 'READY' | 'FAILED'; attempts: number; createdAt: number; errorCode?: string;
}
async function request<T>(path = '', init?: RequestInit): Promise<T> {
 const response = await fetch(`/chatapi/agent-start/artifacts${path}`, { ...init, headers: { ...getHostAuthHeaders(), ...init?.headers } });
 if (!response.ok) throw new Error(`成果库请求失败（${response.status}）`);
 const body = await response.json();
 if (body.code !== 'ok') throw new Error(body.message || '成果库请求失败');
 return body.data as T;
}
export const listArtifacts = (offset = 0) => request<StoredArtifact[]>(`?limit=100&offset=${offset}`);
export const getArtifactFile = (id: string, signal?: AbortSignal) => request<ArtifactFile>(`/${encodeURIComponent(id)}/file`, { signal });
export const getArtifact = (id: string, signal?: AbortSignal) => request<StoredArtifact>(`/${encodeURIComponent(id)}`, { signal });
export const resolveArtifactId = async (url: string): Promise<string | undefined> => {
 const result = await request<{artifactId?: string}>(`/resolve?url=${encodeURIComponent(url)}`);
 return result.artifactId;
};
export function artifactReferenceId(value?: string, origin = typeof window === 'undefined' ? undefined : window.location.origin): string | undefined {
 if (!value) return undefined;
 let path = value;
 if (/^https?:\/\//i.test(value) || value.startsWith('//')) {
  if (!origin) return undefined;
  try {
   const url = new URL(value, origin);
   if (url.origin !== new URL(origin).origin) return undefined;
   path = url.pathname + url.search;
  } catch { return undefined; }
 }
 return path.match(/^\/(?:chatapi\/)?agent-start\/artifacts\/((?:[1-9][0-9]{0,18}|[a-f0-9]{64}))\/content(?:\?download=true)?$/)?.[1];
}
export function artifactBrowserUrl(value: string, origin = typeof window === 'undefined' ? undefined : window.location.origin): string {
 // Signed absolute URLs must remain byte-for-byte intact, including query strings.
 if (/^https?:\/\//i.test(value)) return value;
 if (value.startsWith('//')) return origin ? new URL(value, origin).href : value;
 const path = value.startsWith('/chatapi/') ? value : value.startsWith('/') ? `/chatapi${value}` : value;
 return origin ? new URL(path, origin).href : path;
}
export const artifactUrl = async (id: string, download = false) => {
 const result = await request<{ url: string }>(`/${encodeURIComponent(id)}/url?download=${download}`);
 return { url: artifactBrowserUrl(result.url) };
};
export async function openArtifact(reference: string, download = false): Promise<void> {
 const id = artifactReferenceId(reference) ?? (/^https?:\/\//i.test(reference) ? await resolveArtifactId(reference) : undefined);
 const url = id ? (await artifactUrl(id, download)).url : reference;
 const link = document.createElement('a'); link.href = url; link.target = '_blank'; link.rel = 'noopener noreferrer';
 if (download) link.download = ''; link.click();
}
export const retryArtifact = (id: string) => request<void>(`/${encodeURIComponent(id)}/retry`, { method: 'POST' });
/** Shared upload contract for enterprise apps: HTTPS URL or bounded base64 data URL. */
export const registerArtifact = (file: { conversationId?: string; executionId: string; runId?: string; nodeId?: string; source: string; slot: string; title?: string; filename: string; mimeType: string; url: string }, signal?: AbortSignal) => request<StoredArtifact>('', { method: 'POST', signal, headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(file) });

/** Render compact or legacy archived media results without exposing connector JSON to the chat UI. */
export function artifactMessageMarkdown(text: string): string {
 try {
  let value = JSON.parse(text);
  if (value?.success === false) return text;
  if (value?.data && typeof value.data === 'object') value = value.data;
  const files = Array.isArray(value?.files) ? value.files : Array.isArray(value?.images) ? value.images : [];
  const seen = new Set<string>();
  const media: string[] = [];
  for (const file of files) {
   if (!file || !/^(?:[1-9][0-9]{0,18}|[a-f0-9]{64})$/.test(file.artifactId) || typeof file.url !== 'string' || seen.has(file.artifactId)) continue;
   if (file.status && file.status !== 'READY') continue;
   const url = new URL(file.url, typeof window === 'undefined' ? 'https://artifact.invalid' : window.location.origin);
   if (!['https:', 'http:'].includes(url.protocol) || url.username || url.password) continue;
   seen.add(file.artifactId);
   const target = file.url.replaceAll('>', '%3E').replaceAll('\n', '');
   if (file.kind === 'video') {
    const src = target.replaceAll('&', '&amp;').replaceAll('"', '&quot;').replaceAll('<', '&lt;');
    media.push(`<agent-video src="${src}"></agent-video>`);
   } else media.push(file.kind === 'image' ? `![生成的图片](<${target}>)` : `[查看文件](<${target}>)`);
  }
  return media.length ? [typeof value.text === 'string' ? value.text : `已生成 ${media.length} 个文件。`, ...media].join('\n\n') : text;
 } catch { return text; }
}
