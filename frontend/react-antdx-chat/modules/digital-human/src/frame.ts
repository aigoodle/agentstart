import { getHostAuthHeaders } from '@agentstart/client/host-session-storage';
import { actors } from './catalog';
import { portraitSource, uploadPortrait } from './materials';
import type { DigitalHumanProject } from './model';

export function frameKey(p: DigitalHumanProject) {
    return JSON.stringify([p.actorId, p.portraitId, p.ratio, p.background, p.actorScale]);
}

/** Mirror the editor's cover crop (25% from the top) and bottom-anchored zoom.
 * Overlay text stays separate so the animation model never tries to redraw glyphs. */
export async function storeFrame(project: DigitalHumanProject, signal: AbortSignal) {
    const controller = AbortSignal.any([signal, AbortSignal.timeout(30000)]);
    const actor = actors.find(item => item.id === project.actorId);
    const response = actor ? await fetch(actor.image, { signal: controller })
        : await fetch('/chatapi' + portraitSource(project.portraitId!), { headers: getHostAuthHeaders(), signal: controller });
    if (!response.ok) throw new Error('无法读取人物照片，请重新选择素材。');
    const blob = await response.blob();
    if (blob.size > 20 * 1024 * 1024 || !['image/jpeg', 'image/png', 'image/webp'].includes(blob.type))
        throw new Error('素材格式不支持，请选择 20 MB 以内的 JPG、PNG 或 WebP 图片。');
    const image = await createImageBitmap(blob).catch(() => { throw new Error('照片解码失败，请重新选择。'); });
    const canvas = document.createElement('canvas');
    try {
        const [w, h] = { '9:16': [720, 1280], '16:9': [1280, 720], '1:1': [960, 960] }[project.ratio];
        canvas.width = w;
        canvas.height = h;
        const ctx = canvas.getContext('2d');
        if (!ctx) throw new Error('当前浏览器无法生成首帧图片。');
        const inset = project.background !== 'original';
        ctx.fillStyle = inset ? project.background : '#edf0f5';
        ctx.fillRect(0, 0, w, h);
        const width = w * (inset ? .86 : 1) * project.actorScale / 100;
        const height = h * (inset ? .90 : 1) * project.actorScale / 100;
        const fit = Math.max(width / image.width, height / image.height);
        ctx.beginPath();
        ctx.roundRect((w - width) / 2, h - height, width, height, inset ? [24,24,0,0] : 0);
        ctx.clip();
        ctx.drawImage(image, (w - image.width * fit) / 2, h - height + (height - image.height * fit) * .25,
            image.width * fit, image.height * fit);
    } finally { image.close(); }
    const jpeg = await new Promise<Blob>((resolve, reject) => canvas.toBlob(
        value => value ? resolve(value) : reject(new Error('无法导出首帧。')), 'image/jpeg', .94));
    signal.throwIfAborted();
    return (await uploadPortrait(new File([jpeg], '人物首帧.jpg', { type: jpeg.type }), signal, 'digital-human-frame')).artifactId;
}
