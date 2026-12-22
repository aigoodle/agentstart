import { getArtifact, getArtifactFile, listArtifacts, registerArtifact } from '@agentstart/client/artifacts';
import { getHostAuthHeaders } from '@agentstart/client/host-session-storage';
import { isReadyArtifactFile, type ArtifactFile } from '@agentstart/sdk/artifacts';

export interface Material { artifactId: string; name: string }
export const portraitSource = (artifactId: string) => `/agent-start/artifacts/${encodeURIComponent(artifactId)}/content`;
const formats = ['image/jpeg', 'image/png', 'image/webp'];
export const portraitAccept = formats.join(',');

export async function uploadPortrait(file: File, signal?: AbortSignal, source: 'digital-human-portrait' | 'digital-human-frame' | 'digital-human-chat' = 'digital-human-portrait'): Promise<ArtifactFile> {
    if (!formats.includes(file.type) || !file.size || file.size > 5 * 1024 * 1024) {
        throw new Error('请选择 5 MB 以内的 JPG、PNG 或 WebP 人物照片。');
    }
    const timeout = AbortSignal.timeout(90000);
    const active = signal ? AbortSignal.any([signal, timeout]) : timeout;
    active.throwIfAborted();
    try {
        const url = await new Promise<string>((resolve, reject) => {
            const reader = new FileReader();
            reader.onerror = () => reject(new Error('无法读取图片，请重新选择。'));
            reader.onload = () => resolve(String(reader.result));
            reader.readAsDataURL(file);
        });
        const image = new Image();
        image.src = url;
        await image.decode().catch(() => { throw new Error('图片已损坏或格式无法识别，请更换照片。'); });
        active.throwIfAborted();
        const stored = await registerArtifact({ executionId: `digital-human-${crypto.randomUUID()}`, source,
            slot: '0', filename: file.name, mimeType: file.type, url }, active);
        let status = stored.status;
        while (status !== 'READY') {
            if (status === 'FAILED') throw new Error('照片存储失败，请重新上传。');
            await new Promise(resolve => setTimeout(resolve, 500));
            active.throwIfAborted();
            status = (await getArtifact(stored.id, active)).status;
        }
        const result = await getArtifactFile(stored.id, active);
        if (!isReadyArtifactFile(result) || result.artifactId !== stored.id || result.kind !== 'image' || !formats.includes(result.mimeType)) {
            throw new Error('未取得有效的人物图片，请到成果库中检查。');
        }
        return result;
    } catch (error) {
        if (timeout.aborted) throw new Error('上传超时，请先在成果库查看照片是否已保存。', { cause: error });
        throw error;
    }
}

const libraryUrl = '/chatapi/agent-start/digital-human/materials';
async function request<T>(path: string, init: RequestInit): Promise<T> {
    const timeout = AbortSignal.timeout(30000);
    const signal = init.signal ? AbortSignal.any([init.signal, timeout]) : timeout;
    const response = await fetch(libraryUrl + path, { ...init, signal, headers: { ...getHostAuthHeaders(), ...init.headers } });
    if (!response.ok) throw new Error(response.status === 401 ? '请登录后再访问我的素材。' : `素材库请求失败（${response.status}），请重试。`);
    const body = await response.json();
    if (body.code !== 'ok') throw new Error(body.message || '素材库请求失败，请重试。');
    return body.data;
}
export function saveMaterial(item: Material, signal?: AbortSignal) {
    const name = item.name.trim();
    if (!name || name.length > 80 || /\p{Cc}/u.test(name)) throw new Error('素材名称请填写 1 至 80 个字符，不包含控制字符。');
    return request<Material>(`/${encodeURIComponent(item.artifactId)}`, {
        method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ name }), signal,
    });
}
export function removeMaterial(artifactId: string, signal?: AbortSignal) {
    return request<void>(`/${encodeURIComponent(artifactId)}`, { method: 'DELETE', signal });
}
export function portraitName(fileName: string) {
    return fileName.replace(/\.(png|jpe?g|webp)$/i, '').replace(/\p{Cc}/gu, ' ').trim().slice(0, 80) || '人物照片';
}
export async function listMaterials(tab: 'mine' | 'artifacts', offset: number, query: string, signal: AbortSignal) {
    if (tab === 'mine') {
        const params = new URLSearchParams({ limit: '12', offset: String(offset), q: query.trim() });
        const items = await request<Material[]>(`?${params}`, { signal });
        return { items, next: items.length === 12 ? offset + items.length : null };
    }
    // The shared artifact endpoint paginates every kind together, including failed jobs.
    const page = await listArtifacts(offset);
    signal.throwIfAborted();
    const items = page.filter(item => item.source !== 'digital-human-frame' && item.status === 'READY' && item.kind === 'image' && formats.includes(item.mimeType))
        .map(item => ({ artifactId: item.id, name: portraitName(item.title || item.filename) }));
    return { items, next: page.length === 100 ? offset + page.length : null };
}
