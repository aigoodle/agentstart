import { isReadyArtifactFile, normalizeArtifactFile, type ArtifactFile } from '@agentstart/sdk/artifacts';
import { artifactReferenceId } from '@agentstart/client/artifacts';
import { buildStudioSnapshot, buildStudioQuery } from './model';
export interface GeneratedImage extends Partial<ArtifactFile> { url: string; size?: string }
export function buildImageQuery(prompt: string, ratio: string, style: string): string {
    return buildStudioQuery(buildStudioSnapshot('studio', prompt, { ratio, style, imageSettingsExplicit: true }));
}

/** Accept structured outputs and legacy Java Map.toString answers without eval or URL decoding. */
export function parseGeneratedImages(response: unknown): GeneratedImage[] {
    const images = new Map<string, GeneratedImage>();
    const visited = new Set<object>();
    function add(value: unknown, size?: unknown, file?: Record<string, unknown>) {
        if (typeof value !== 'string' || (file?.kind && file.kind !== 'image')) return;
        const normalized = normalizeArtifactFile(file);
        if (normalized) file = normalized as unknown as Record<string, unknown>;
        try {
            const managed = artifactReferenceId(value);
            const url = new URL(value, managed ? 'http://artifact.invalid' : undefined);
            if (!['https:', 'http:'].includes(url.protocol)) return;
            images.set(value, { ...images.get(value), ...(typeof file?.artifactId === 'string' ? {artifactId: file.artifactId, previewUrl: String(file.previewUrl ?? value), downloadUrl: String(file.downloadUrl ?? (/^https?:\/\//i.test(value) ? value : value + '?download=true')), filename: String(file.filename ?? 'image.png'), byteSize: Number(file.byteSize ?? 0), kind: String(file.kind ?? 'image'), mimeType: String(file.mimeType ?? 'image/png'), status: file.status === 'READY' ? 'READY' : undefined} : {}), url: value, ...(typeof size === 'string' ? { size } : {}) });
        } catch { /* Only usable image URLs become media. */ }
    }
    function visit(value: unknown, depth = 0) {
        if (depth > 12 || value == null) return;
        if (typeof value === 'string') {
            try { const parsed: unknown = JSON.parse(value); if (parsed !== value) { visit(parsed, depth + 1); return; } } catch { /* Legacy map text follows. */ }
            if (/(?:^|[{,]\s*)success\s*=\s*false\b/.test(value)) throw new Error('图片生成失败，请调整描述后重试。');
            // Older answer nodes used Java Map text. Recover complete managed file entries,
            // so previously generated images still satisfy the durable artifact contract.
            for (const entry of value.matchAll(/\{([^{}]*\bartifactId=(?:[1-9][0-9]{0,18}|[a-f0-9]{64})[^{}]*)\}/g)) {
                const file: Record<string, unknown> = {};
                for (const field of entry[1].matchAll(/(?:^|,\s*)(artifactId|filename|kind|mimeType|byteSize|status|url|previewUrl|downloadUrl|size)=([^,}]+)/g)) {
                    file[field[1]] = field[2].trim();
                }
                if (isReadyArtifactFile(file)) add(file.url, file.size, file);
            }
            for (const match of value.matchAll(/(?:imageUrl|url)\s*=\s*((?:https?:\/\/|\/(?:[^\s,}\]]*artifacts\/))[^\s,}\]]+)(?:,\s*size=([0-9]+x[0-9]+))?/g)) add(match[1], match[2]);
            return;
        }
        if (typeof value !== 'object' || visited.has(value)) return;
        visited.add(value);
        if (Array.isArray(value)) { value.forEach(item => visit(item, depth + 1)); return; }
        const item = value as Record<string, unknown>;
        if (item.success === false || item.error) throw new Error('图片生成失败，请检查应用配置或稍后重试。');
        // Prefer the images array, which carries resolution, then deduplicate imageUrl.
        if (item.images) visit(item.images, depth + 1);
        add(item.imageUrl);
        add(item.url, item.size, item);
        for (const key of ['files', 'answer', 'outputs', 'data', 'choices', 'message', 'content']) visit(item[key], depth + 1);
    }
    visit(response);
    if (!images.size) throw new Error('工作流已返回，但未找到有效的图片地址，请检查应用的 answer 输出。');
    return [...images.values()];
}
