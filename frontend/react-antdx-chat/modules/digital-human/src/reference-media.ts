import { artifactReferenceId, getArtifact, getArtifactFile, registerArtifact, resolveArtifactId } from '@agentstart/client/artifacts';
import { getHostAuthHeaders } from '@agentstart/client/host-session-storage';
import type { Reference } from './creative-brief';
import { uploadPortrait } from './materials';

export async function linkReference(url: string, signal: AbortSignal): Promise<Reference> {
    const active = AbortSignal.any([signal, AbortSignal.timeout(90000)]);
    const parsed = new URL(url, window.location.origin);
    if (parsed.username || parsed.password || url.length > 4096) throw new Error('请提供不含登录信息的素材链接。');
    let id = artifactReferenceId(url);
    if (!id && /^https?:/.test(url)) id = await resolveArtifactId(url);
    if (!id) {
        const ext = parsed.pathname.toLowerCase().match(/\.(mp4|webm|mov|jpg|jpeg|png|webp)$/)?.[1];
        if (parsed.protocol !== 'https:' || !ext || parsed.origin === window.location.origin)
            throw new Error('无法识别链接，请选择成果库素材、上传文件或使用公开 HTTPS 图片或视频直链。');
        const mimeType = ['mp4','mov','webm'].includes(ext) ? 'video/' + (ext === 'mov' ? 'quicktime' : ext)
            : 'image/' + (ext === 'jpg' ? 'jpeg' : ext);
        const stored = await registerArtifact({ source: 'digital-human-chat', executionId: 'dh-link-' + crypto.randomUUID(),
            slot: '0', filename: '链接素材.' + ext, mimeType, url }, active);
        id = stored.id;
        let state = stored.status;
        while (state !== 'READY') {
            if (state === 'FAILED') throw new Error('素材链接无法下载，请上传原文件。');
            await new Promise(resolve => setTimeout(resolve, 600));
            state = (await getArtifact(id,active)).status;
        }
    }
    const file = await getArtifactFile(id,active);
    if (file.status !== 'READY' || !['image','video'].includes(file.kind))
        throw new Error('该链接不是可用的图片或视频，请重新选择。');
    return { artifactId: id, kind: file.kind as Reference['kind'], name: file.filename, origin: 'link', role: 'auto' };
}

function waitFor(video: HTMLVideoElement, event: 'loadeddata' | 'seeked', signal: AbortSignal) {
    signal.throwIfAborted();
    return new Promise<void>((resolve, reject) => {
        const remove = () => {
            video.removeEventListener(event, ready);
            video.removeEventListener('error', error);
            signal.removeEventListener('abort', error);
        };
        const ready = () => { remove(); resolve(); };
        const error = () => { remove(); reject(signal.reason ?? new Error('无法解码参考视频，请换用浏览器可播放的 MP4 或 WebM。')); };
        video.addEventListener(event, ready);
        video.addEventListener('error', error);
        signal.addEventListener('abort', error, { once:true });
    });
}
async function capture(video: HTMLVideoElement, at: number, signal: AbortSignal) {
    if (Math.abs(at-video.currentTime) > .01) {
        const ready = waitFor(video,'seeked',signal);
        video.currentTime = at;
        await ready;
    }
    const scale = Math.min(1, 1280 / Math.max(video.videoWidth,video.videoHeight));
    const canvas = document.createElement('canvas');
    canvas.width = Math.round(video.videoWidth*scale);
    canvas.height = Math.round(video.videoHeight*scale);
    const ctx = canvas.getContext('2d');
    if (!ctx) throw new Error('浏览器无法读取视频画面。');
    ctx.drawImage(video,0,0,canvas.width,canvas.height);
    const blob = await new Promise<Blob>((resolve,reject) => canvas.toBlob(
        b => b ? resolve(b) : reject(new Error('视频画面提取失败。')), 'image/jpeg', .87));
    return (await uploadPortrait(new File([blob], '参考帧.jpg', {type: 'image/jpeg'}),signal,'digital-human-frame')).artifactId;
}

/** Keep the original asset for composition. Only the vision model uses this reduced copy. */
export async function visionImage(ref: Reference, signal: AbortSignal) {
    if (ref.frames?.length) return ref.frames[0];
    const file = await getArtifactFile(ref.artifactId,signal);
    if (file.kind !== 'image' || file.byteSize > 20 * 1024 * 1024)
        throw new Error('请选择 20 MB 以内的图片成果。');
    if (file.byteSize <= 2 * 1024 * 1024) return ref.artifactId;
    const response = await fetch('/chatapi/agent-start/artifacts/' + ref.artifactId + '/content',
        {headers:getHostAuthHeaders(),signal});
    if (!response.ok) throw new Error('无法读取参考图片。');
    const bitmap = await createImageBitmap(await response.blob());
    const canvas = document.createElement('canvas');
    try {
        const scale = Math.min(1,1280 / Math.max(bitmap.width,bitmap.height));
        canvas.width = Math.round(bitmap.width * scale);
        canvas.height = Math.round(bitmap.height * scale);
        const ctx = canvas.getContext('2d');
        if (!ctx) throw new Error('此浏览器无法缩放参考图。');
        ctx.fillStyle = '#fff';
        ctx.fillRect(0,0,canvas.width,canvas.height);
        ctx.drawImage(bitmap,0,0,canvas.width,canvas.height);
    } finally { bitmap.close(); }
    const jpeg = await new Promise<Blob>((resolve,reject) =>
        canvas.toBlob(blob => blob ? resolve(blob) : reject(new Error('参考图转换失败。')), 'image/jpeg', .88));
    const saved = await uploadPortrait(new File([jpeg], '参考图.jpg', {type:'image/jpeg'}),signal,'digital-human-frame');
    ref.frames = [saved.artifactId];
    return saved.artifactId;
}

/** Use the authenticated content endpoint. Archive only small stills, never embed video bytes in a prompt. */
export async function sampleVideo(ref: Reference, count: number, signal: AbortSignal) {
    if (ref.frames?.length && ref.duration && ref.duration > 0) return;
    const active = AbortSignal.any([signal, AbortSignal.timeout(90000)]);
    const file = await getArtifactFile(ref.artifactId, active);
    if (file.status !== 'READY' || file.kind !== 'video' || file.byteSize > 100 * 1024 * 1024)
        throw new Error('请选择 100 MB 以内的可用视频。');
    const response = await fetch('/chatapi/agent-start/artifacts/' + ref.artifactId + '/content',
        { headers: getHostAuthHeaders(), signal: active });
    if (!response.ok) throw new Error('视频已失效或无权访问，请重新选择原片。');
    const video = document.createElement('video');
    const src = URL.createObjectURL(await response.blob());
    video.muted = true;
    video.preload = 'auto';
    try {
        const loaded = waitFor(video,'loadeddata',active);
        video.src = src;
        await loaded;
        if (!Number.isFinite(video.duration)) {
            const seek = waitFor(video,'seeked',active);
            video.currentTime = 1e6;
            await seek;
        }
        if (!Number.isFinite(video.duration) || video.duration <= 0 || video.duration > 120 || !video.videoWidth)
            throw new Error('请选择 120 秒以内且有画面的视频。');
        ref.duration = Math.round(video.duration * 1000) / 1000;
        const frames: string[] = [];
        for (const part of (count === 1 ? [.25] : count === 2 ? [.15,.75] : [.12,.5,.85])) {
            frames.push(await capture(video, part * video.duration, active));
        }
        ref.frames = frames;
    } finally {
        video.removeAttribute('src');
        video.load();
        URL.revokeObjectURL(src);
    }
}
