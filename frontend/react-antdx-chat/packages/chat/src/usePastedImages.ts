import { useEffect, useRef, useState } from 'react';
import type { ClipboardEvent } from 'react';
import type { ArtifactFile } from '@agentstart/sdk/artifacts';
import { getArtifactFile, registerArtifact, getArtifact } from '@agentstart/client/artifacts';
import { validatePastedImages } from './pasted-images';

type PastedImage = { id: string; file: File; preview: string; stored?: ArtifactFile };
function dataUrl(file: File): Promise<string> {
    return new Promise((resolve, reject) => {
        const reader = new FileReader();
        reader.onload = () => resolve(String(reader.result));
        reader.onerror = () => reject(new Error('读取图片失败，请重新粘贴'));
        reader.readAsDataURL(file);
    });
}
export default function usePastedImages(onError: (error: string) => void) {
    const [images, setImages] = useState<PastedImage[]>([]);
    const current = useRef<PastedImage[]>([]);
    const controller = useRef<AbortController | null>(null);
    useEffect(() => () => { controller.current?.abort(); current.current.forEach(image => URL.revokeObjectURL(image.preview)); }, []);
    const update = (next: PastedImage[]) => { current.current = next; setImages(next); };
    const remove = (id: string) => {
        const item = current.current.find(image => image.id === id);
        if (item) URL.revokeObjectURL(item.preview);
        update(current.current.filter(image => image.id !== id));
    };
    const paste = (event: ClipboardEvent<HTMLElement>, disabled: boolean) => {
        const files = Array.from(event.clipboardData.files).filter(file => file.type.startsWith('image/'));
        if (!files.length) return;
        if (!event.clipboardData.getData('text/plain')) event.preventDefault();
        if (disabled) return;
        const error = validatePastedImages(files, current.current.length);
        if (error) { onError(error); return; }
        onError('');
        update([...current.current, ...files.map(file => ({ id: crypto.randomUUID(), file, preview: URL.createObjectURL(file) }))]);
    };
    const prepare = async (): Promise<{ files: ArtifactFile[]; clear: () => void }> => {
        const selected = [...current.current];
        const abort = new AbortController();
        controller.current = abort;
        const timeout = setTimeout(() => abort.abort(), 90000);
        try {
            const files: ArtifactFile[] = [];
            for (const image of selected) {
                if (abort.signal.aborted) throw new Error('图片上传已取消或超时，请重试');
                if (!image.stored) {
                    const stored = await registerArtifact({ executionId: `paste-${image.id}`, source: 'chat-input', slot: image.id,
                        filename: image.file.name || '粘贴图片.png', mimeType: image.file.type, url: await dataUrl(image.file) }, abort.signal);
                    while (true) {
                        if (abort.signal.aborted) throw new Error('图片上传已取消或超时，请重试');
                        const status = await getArtifact(stored.id, abort.signal);
                        if (status.status === 'FAILED') throw new Error('图片存储失败，请移除后重新粘贴');
                        if (status.status === 'READY') { image.stored = await getArtifactFile(stored.id, abort.signal); break; }
                        await new Promise<void>((resolve, reject) => {
                            const stop = () => { clearTimeout(timer); reject(new Error('图片上传已取消')); };
                            const timer = setTimeout(() => { abort.signal.removeEventListener('abort', stop); resolve(); }, 500);
                            abort.signal.addEventListener('abort', stop, { once: true });
                        });
                    }
                }
                files.push(image.stored);
            }
            return { files, clear: () => selected.forEach(image => remove(image.id)) };
        } finally { clearTimeout(timeout); if (controller.current === abort) controller.current = null; }
    };
    return { images, paste, remove, prepare, cancel: () => controller.current?.abort() };
}
