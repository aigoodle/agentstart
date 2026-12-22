import { registerArtifact, getArtifact, getArtifactFile } from '@agentstart/client/artifacts';
import { isReadyArtifactFile, type ArtifactFile } from '@agentstart/sdk/artifacts';

export const frameTypes = ['image/jpeg', 'image/png', 'image/webp', 'image/bmp'];

export function referenceError(file: File, video: boolean) {
    if (video) return !file.type.startsWith('video/') || !file.size || file.size > 100 * 1024 * 1024
        ? '请选择不超过 100 MB 的视频文件。' : '';
    return !frameTypes.includes(file.type) || !file.size || file.size > 20 * 1024 * 1024
        ? '请选择不超过 20 MB 的 JPG、PNG、WebP 或 BMP 图片。' : '';
}

/** Upload in order, with one execution and distinct slots for a group of references. */
export async function uploadReferenceImage(file: File, signal?: AbortSignal,
    executionId = `studio-reference-${crypto.randomUUID()}`, index = 0): Promise<ArtifactFile> {
    const error = referenceError(file, false);
    if (error) throw new Error(error);
    const controller = new AbortController();
    const activeSignal = signal ? AbortSignal.any([signal, controller.signal]) : controller.signal;
    const timer = setTimeout(() => controller.abort(), 90000);
    try {
        const url = await new Promise<string>((resolve, reject) => {
            const reader = new FileReader(); reader.onload = () => resolve(String(reader.result));
            reader.onerror = () => reject(new Error('读取参考图片失败。')); reader.readAsDataURL(file);
        });
        activeSignal.throwIfAborted();
        const stored = await registerArtifact({ executionId, source: 'studio-reference', slot: String(index), filename: file.name, mimeType: file.type, url }, activeSignal);
        while (!activeSignal.aborted) {
            const status = await getArtifact(stored.id, activeSignal);
            if (status.status === 'FAILED') throw new Error('参考图片存储失败，请重新上传。');
            if (status.status === 'READY') {
                const image = await getArtifactFile(stored.id, activeSignal);
                if (!isReadyArtifactFile(image) || image.kind !== 'image' || image.artifactId !== stored.id)
                    throw new Error('参考图片校验失败，请重新上传。');
                return image;
            }
            await new Promise(resolve => setTimeout(resolve, 500));
        }
        throw new Error('参考图片上传超时，请重试。');
    } catch (reason) {
        if (controller.signal.aborted) throw new Error('参考图片上传超时，请重试。', { cause: reason });
        throw reason;
    } finally { clearTimeout(timer); }
}
