import { getArtifactFile, listArtifacts } from '@agentstart/client/artifacts';
import type { StoredArtifact } from '@agentstart/client/artifacts';
import { getHostAuthHeaders } from '@agentstart/client/host-session-storage';
import { isReadyArtifactFile, type ArtifactFile } from '@agentstart/sdk/artifacts';
import type { SubmissionTag } from '@agentstart/sdk/submission';
import { portraitAccept, uploadPortrait } from './materials';

export type CreationMode = 'auto' | 'literal' | 'fresh';
export type MediaInput = { artifactId: string; kind: 'image' | 'video'; name: string; role: 'auto' | 'portrait' | 'product' | 'source' };
export type MediaDraft = Omit<MediaInput, 'artifactId'> & {
    key: string; origin: '本地上传' | '粘贴' | '成果库';
} & ({ file: File; preview: string; artifactId?: never } | { artifactId: string; file?: never; preview?: never });
export const roleLabels = { auto: '自动识别', portrait: '人物', product: '商品', source: '原片' };
export const modeLabels = { auto: '自动理解', literal: '逐字口播', fresh: '从头创作' };
export const mediaAccept = portraitAccept + ',video/mp4,video/webm';
const formats = mediaAccept.split(',');
const mb = 1024 * 1024;

export function validateLocalMedia(file: File) {
    if (!formats.includes(file.type)) throw new Error('请选择 JPG、PNG、WebP 图片或 MP4、WebM 视频。');
    if (file.type.startsWith('image/') && (!file.size || file.size > 5 * mb)) throw new Error('请选择 5 MB 以内的非空图片。');
    if (file.type.startsWith('video/') && (file.size < 12 || file.size > 25 * mb)) throw new Error('请选择 25 MB 以内的有效视频。');
}
export function validateSelection(items: Pick<MediaDraft, 'kind' | 'role' | 'key'>[]) {
    if (items.length > 3) throw new Error('每轮最多添加 3 份素材。');
    if (new Set(items.map(item => item.key)).size !== items.length) throw new Error('该素材已添加。');
    if (items.some(item => item.kind === 'image' && item.role === 'source')) throw new Error('请使用视频作为原片。');
    const roles = items.map(item => item.role).filter(role => role !== 'auto');
    if (new Set(roles).size !== roles.length) throw new Error('人物、商品和原片各可指定一份，请调整素材用途。');
}

function usableArtifact(item: StoredArtifact) {
    if (item.source === 'digital-human-frame' || item.status !== 'READY' || !formats.includes(item.mimeType)) return false;
    return item.kind === 'image' && item.byteSize <= 20 * mb || item.kind === 'video' && item.byteSize <= 100 * mb;
}
export async function listChatMedia(offset: number) {
    const page = await listArtifacts(offset);
    const items = page.filter(usableArtifact).map((item): MediaDraft => ({
        key: item.id, artifactId: item.id, kind: item.kind === 'video' ? 'video' : 'image',
        name: (item.title || item.filename || '参考素材').slice(0, 160), role: 'auto', origin: '成果库',
    }));
    return { items, more: page.length === 100 };
}

async function storeMedia(item: MediaDraft, signal: AbortSignal): Promise<ArtifactFile> {
    if (item.artifactId) return getArtifactFile(item.artifactId, signal);
    if (!item.file) throw new Error('素材已失效，请重新添加。');
    const file = item.file;
    validateLocalMedia(file);
    if (item.kind === 'image') return uploadPortrait(file, signal, 'digital-human-chat');
    const url = '/chatapi/agent-start/digital-human/video?filename=' + encodeURIComponent(file.name || '参考视频');
    const response = await fetch(url, {
        method: 'POST', body: file, signal, headers: { ...getHostAuthHeaders(), 'Content-Type': file.type },
    });
    if (!response.ok) throw new Error('视频上传失败（' + response.status + '），请检查格式和大小。');
    const body = await response.json();
    if (body.code !== 'ok') throw new Error(body.message || '视频上传失败，请重新选择。');
    return body.data;
}

/** Upload each file once per draft. Only stable references enter the operation and model context. */
export async function prepareChatMedia(items: MediaDraft[], creationMode: CreationMode, saved: Map<string, ArtifactFile>, signal: AbortSignal) {
    validateSelection(items);
    const files: ArtifactFile[] = [];
    const mediaInputs: MediaInput[] = [];
    const tags: SubmissionTag[] = [{ kind: 'mode', label: '创作方式', value: modeLabels[creationMode] }];
    for (const item of items) {
        signal.throwIfAborted();
        const file = saved.get(item.key) ?? await storeMedia(item, signal);
        signal.throwIfAborted();
        if (!isReadyArtifactFile(file) || file.kind !== item.kind || !formats.includes(file.mimeType)
            || item.artifactId && item.artifactId !== file.artifactId) {
            throw new Error('素材尚未就绪或不可用，请重新选择。');
        }
        if (item.file) saved.set(item.key, file);
        if (item.kind === 'image') files.push(file);
        mediaInputs.push({ artifactId: file.artifactId, kind: item.kind, name: item.name, role: item.role });
        tags.push({ kind: 'parameter', label: roleLabels[item.role], value: item.origin + ' · ' + item.name,
            ...(file.kind === 'video' ? { videoArtifactId: file.artifactId } : {}) });
    }
    return { files, tags, parameters: { mediaInputs, creationMode, fromChat: true } };
}
