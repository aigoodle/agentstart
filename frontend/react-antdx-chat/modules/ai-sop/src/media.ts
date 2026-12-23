import { atTime, example, boundaries, type Frame, type Project } from './model';

function wait(video: HTMLVideoElement, event: string, signal: AbortSignal) {
    return new Promise<void>((resolve, reject) => {
        const stop = () => {
            clearTimeout(timer);
            video.removeEventListener(event, ok);
            video.removeEventListener('error', fail);
            signal.removeEventListener('abort', fail);
        };
        const ok = () => {
            stop();
            resolve();
        };
        const fail = () => {
            stop();
            reject(new Error('无法读取视频，请换用浏览器可播放的 MP4 或 WebM 文件。'));
        };
        const timer = setTimeout(fail, 12000);
        video.addEventListener(event, ok);
        video.addEventListener('error', fail);
        signal.addEventListener('abort', fail);
        if (signal.aborted) fail();
    });
}

export async function readVideo<T>(
    file: File,
    signal: AbortSignal,
    process: (
        duration: number,
        seek: (t: number, preview?: boolean) => Promise<HTMLCanvasElement>,
    ) => Promise<T>,
) {
    const video = document.createElement('video');
    const url = URL.createObjectURL(file);
    try {
        video.muted = true;
        video.playsInline = true;
        video.preload = 'auto';
        video.src = url;
        await wait(video, 'loadeddata', signal);
        const duration = video.duration;
        if (!Number.isFinite(duration) || duration < 0.5 || !video.videoWidth)
            throw new Error('请使用时长至少 0.5 秒、有画面和时长信息的视频。');
        const canvas = document.createElement('canvas');
        return await process(duration, async (time, preview = false) => {
            signal.throwIfAborted();
            if (video.currentTime !== time) {
                const pending = wait(video, 'seeked', signal);
                video.currentTime = time;
                await pending;
            }
            const ratio = Math.min((preview ? 32 : 1280) / Math.max(video.videoWidth, video.videoHeight), 1);
            canvas.width = Math.max(1, Math.round(video.videoWidth * ratio));
            canvas.height = Math.max(1, Math.round(video.videoHeight * ratio));
            canvas
                .getContext('2d', { willReadFrequently: true })!
                .drawImage(video, 0, 0, canvas.width, canvas.height);
            return canvas;
        });
    } finally {
        video.removeAttribute('src');
        video.load();
        URL.revokeObjectURL(url);
    }
}

export function analyze(file: File, signal: AbortSignal, progress: (n: number) => void) {
    return readVideo<Project>(file, signal, async (duration, seek) => {
        const count = Math.min(90, Math.ceil(duration * 3));
        let previous: Uint8ClampedArray | undefined;
        const samples = [];
        for (let i = 0; i < count; i++) {
            const time = (i * duration) / count;
            const canvas = await seek(time, true);
            const data = canvas.getContext('2d')!.getImageData(0, 0, canvas.width, canvas.height).data;
            if (previous) {
                let sum = 0;
                for (let j = 0; j < data.length; j++) sum += Math.abs(data[j] - previous[j]);
                samples.push({ time, change: sum / (data.length * 0.75) });
            }
            previous = data;
            progress(Math.round((80 * (i + 1)) / count));
        }
        const starts = boundaries(samples, duration);
        const steps = [];
        for (const [i, start] of starts.entries()) {
            const end = starts[i + 1] ?? duration;
            const time = (start + end) / 2;
            const canvas = await seek(time);
            const src = canvas.toDataURL('image/jpeg', 0.92);
            steps.push({
                start,
                name: '步骤 ' + (i + 1),
                target: '',
                rule: '',
                limit: Math.ceil((end - start) * 1.5),
                frame: { time, src, ratio: canvas.width / canvas.height },
            });
            progress(80 + Math.round((20 * (i + 1)) / starts.length));
        }
        return { file, name: file.name.replace(/\.[^.]+$/, '') || file.name, duration, steps };
    });
}

export async function capture(p: Project, times: number[], signal: AbortSignal): Promise<Frame[]> {
    if (!p.file) return times.map((time) => ({ time, shot: atTime(example, time) }));
    return readVideo(p.file, signal, async (_, seek) => {
        const frames = [];
        for (const time of times) {
            const canvas = await seek(time);
            frames.push({
                time,
                src: canvas.toDataURL('image/jpeg', 0.92),
                ratio: canvas.width / canvas.height,
            });
        }
        return frames;
    });
}
