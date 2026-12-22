import { isReadyArtifactFile, normalizeArtifactFile, type ArtifactFile } from '@agentstart/sdk/artifacts';
import { artifactReferenceId, getArtifactFile } from '@agentstart/client/artifacts';

export const frameSource = (id: string) => `/agent-start/artifacts/${id}/content`;

/** Live cards retain an ID only. Older completed cards may have the original attachment instead. */
export function firstFrameId(data?: { attachments?: unknown; firstFrameId?: unknown }) {
    const file = normalizeArtifactFile(Array.isArray(data?.attachments) ? data.attachments[0] : undefined);
    if (file?.kind === 'image') return file.artifactId;
    return typeof data?.firstFrameId === 'string' ? artifactReferenceId(frameSource(data.firstFrameId)) : undefined;
}

export async function loadFirstFrame(id: string, signal: AbortSignal) {
    const file = await getArtifactFile(id, signal);
    if (!isReadyArtifactFile(file) || file.kind !== 'image' || file.artifactId !== id)
        throw new Error('参考首帧不匹配，请重新选择图片。');
    return file;
}

/** Only archived files can become a successful generated-video conversation result. */
export function parseGeneratedVideo(response: unknown): ArtifactFile {
    const visited = new Set<object>();
    let result: ArtifactFile | undefined;
    function visit(value: unknown, depth = 0): void {
        if (result || depth > 12 || value == null) return;
        if (typeof value === 'string') {
            try { const parsed: unknown = JSON.parse(value); if (parsed !== value) visit(parsed, depth + 1); } catch { /* Plain answers have no file contract. */ }
            return;
        }
        if (typeof value !== 'object' || visited.has(value)) return;
        visited.add(value);
        if (Array.isArray(value)) { value.forEach(item => visit(item, depth + 1)); return; }
        const item = value as Record<string, unknown>;
        if (item.success === false || item.error) throw new Error('视频生成失败，请检查应用配置或稍后重试。');
        const normalized = normalizeArtifactFile(item);
        if (normalized
            && (item.kind === 'video' || (typeof item.mimeType === 'string' && item.mimeType.startsWith('video/')))) {
            result = normalized;
            return;
        }
        for (const key of ['video', 'videos', 'files', 'answer', 'outputs', 'data', 'choices', 'message', 'content']) visit(item[key], depth + 1);
    }
    visit(response);
    if (!result) throw new Error('视频尚未完成成果存储，请检查生成应用的文件输出。');
    return result;
}
