import { getHostAuthHeaders } from '@agentstart/client/host-session-storage';
import { normalizeArtifactFile, type ArtifactFile } from '@agentstart/sdk/artifacts';
import { timedCaptions, type DigitalHumanProject } from './model';

type VideoFile = Pick<ArtifactFile, 'artifactId' | 'kind' | 'url'>;

export function originalVideo(data?: Record<string, unknown>) {
    if (!data || data.captionMode === 'burned' && !data.original) return;
    if (data.detail && (data.detail as { action?: string }).action !== 'GENERATE') return;
    const original = normalizeArtifactFile(data.original ?? (Array.isArray(data.files) ? data.files[0] : undefined));
    return original?.kind === 'video' ? original : undefined;
}

export async function finishVideo(file: VideoFile, project: DigitalHumanProject, signal: AbortSignal, progress?: (value: string) => void) {
    const original = { artifactId: file.artifactId, kind: file.kind, url: file.url };
    const { color, background, stroke, fontSize, bottom, enabled } = project.subtitle;
    const cues = enabled ? timedCaptions(project, 1).map(({ text, start, end }, index, lines) => ({
        text, startFraction: start, endFraction: index === lines.length - 1 ? 1 : end,
    })) : [];
    const headline = project.headline.trim();
    if (!cues.length && !headline) return { files: [original], captionMode: 'none' };
    progress?.(cues.length ? '正在添加字幕…' : '正在添加标题…');
    try {
        const response = await fetch('/chatapi/agent-start/digital-human/video/' + encodeURIComponent(file.artifactId) + '/captions', {
            method: 'POST', headers: { ...getHostAuthHeaders(), 'Content-Type': 'application/json' },
            signal: AbortSignal.any([signal, AbortSignal.timeout(195000)]),
            body: JSON.stringify({ headline, style: { color, background, stroke, fontSize, bottom }, cues }),
        });
        const body = response.ok ? await response.json() : undefined;
        const result = body?.code === 'ok' ? normalizeArtifactFile(body.data) : undefined;
        if (result?.kind !== 'video' || result.artifactId === original.artifactId) throw new Error('未获得带文字成片。');
        return { files: [{ artifactId: result.artifactId, kind: result.kind, url: result.url }], original, captionMode: 'burned' };
    } catch {
        signal.throwIfAborted();
        return { files: [original], captionMode: 'fallback' };
    }
}
