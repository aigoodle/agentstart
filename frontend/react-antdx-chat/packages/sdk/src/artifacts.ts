/** Stored file reference shared by node outputs, conversations and enterprise apps. URLs are durable addresses returned by the configured object store, without temporary signatures. */
export interface ArtifactFile {
 artifactId: string; filename: string; kind: string; mimeType: string; byteSize: number;
 status: 'READY'; url: string; previewUrl: string; downloadUrl: string;
}

export function isReadyArtifactFile(value: unknown): value is ArtifactFile {
 if (!value || typeof value !== 'object') return false;
 const file = value as Partial<ArtifactFile>;
 if (typeof file.artifactId !== 'string' || !/^(?:[1-9][0-9]{0,18}|[a-f0-9]{64})$/.test(file.artifactId) || file.status !== 'READY' || typeof file.url !== 'string') return false;
 if (/^\/(?:chatapi\/)?[^?#]*\/artifacts\/(?:[1-9][0-9]{0,18}|[a-f0-9]{64})\/content$/.test(file.url)) return file.url.includes('/artifacts/' + file.artifactId + '/content');
 try {
  const url = new URL(file.url);
  return ['https:', 'http:'].includes(url.protocol) && !url.username && !url.password && !url.search && !url.hash;
 } catch { return false; }
}

/** Compact persisted references imply completed storage; verbose legacy files still require READY. */
export function normalizeArtifactFile(value: unknown): ArtifactFile | undefined {
 if (!value || typeof value !== 'object') return undefined;
 const file = value as Record<string, unknown>;
 const compact = Object.keys(file).every(key => ['artifactId', 'kind', 'url'].includes(key)) && typeof file.kind === 'string';
 if (!compact && file.status !== 'READY') return undefined;
 if (!['image','video','audio','pdf','file','document','spreadsheet','html'].includes(String(file.kind))) return undefined;
 const url = typeof file.url === 'string' ? file.url : '';
 const kind = String(file.kind);
 const normalized = { ...file, artifactId: file.artifactId, kind, url, status: 'READY',
  filename: typeof file.filename === 'string' ? file.filename : kind === 'image' ? 'image.png' : kind === 'video' ? 'video.mp4' : 'file',
  mimeType: typeof file.mimeType === 'string' ? file.mimeType : kind === 'image' ? 'image/png' : kind === 'video' ? 'video/mp4' : 'application/octet-stream',
  byteSize: Number(file.byteSize ?? 0), previewUrl: String(file.previewUrl ?? url),
  downloadUrl: String(file.downloadUrl ?? (/^https?:\/\//i.test(url) ? url : url + '?download=true')) };
 return isReadyArtifactFile(normalized) ? normalized : undefined;
}

export interface MediaArtifact {
    artifactId: string;
    kind: 'image' | 'video';
    url: string;
}

export function mediaFiles(value: unknown): MediaArtifact[] {
    if (!Array.isArray(value)) return [];
    const seen = new Set<string>();
    return value.flatMap((item): MediaArtifact[] => {
        const file = normalizeArtifactFile(item);
        if (!file || (file.kind !== 'image' && file.kind !== 'video') || seen.has(file.artifactId)) return [];
        seen.add(file.artifactId);
        return [{ kind: file.kind, artifactId: file.artifactId, url: file.url }];
    });
}
