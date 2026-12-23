import { strToU8, zipSync } from 'fflate';
import { classes, manifest, yoloLabel, type Project } from './model';
import sheet from './assets/assembly.png';

async function imageData(src: string) {
    const image = new Image();
    image.src = src;
    await image.decode();
    return image;
}

export async function downloadDataset(p: Project) {
    const names = classes(p);
    const files: Record<string, Uint8Array> = {
        'sop.json': strToU8(JSON.stringify(manifest(p), null, 2)),
        'classes.txt': strToU8(names.join('\n')),
    };
    const sample = p.file ? undefined : await imageData(sheet);
    for (const [i, { frame, box, target }] of p.steps.entries()) {
        if (!box || !target) throw new Error('请先完成目标标注');
        const id = String(i + 1).padStart(3, '0');
        const image = sample ?? (await imageData(frame.src!));
        const canvas = document.createElement('canvas');
        const w = (canvas.width = Math.floor(image.width / (sample ? 2 : 1)));
        const h = (canvas.height = Math.floor(image.height / (sample ? 2 : 1)));
        const shot = frame.shot ?? 0;
        canvas.getContext('2d')!.drawImage(image, (shot % 2) * w, Math.floor(shot / 2) * h, w, h, 0, 0, w, h);
        const jpeg = await new Promise<Blob | null>((resolve) => canvas.toBlob(resolve, 'image/jpeg', 0.92));
        if (!jpeg) throw new Error('无法生成关键帧');
        files['images/' + id + '.jpg'] = new Uint8Array(await jpeg.arrayBuffer());
        files['labels/' + id + '.txt'] = strToU8(yoloLabel(box, names.indexOf(target)));
    }
    const blob = new Blob([zipSync(files, { level: 0 }) as Uint8Array<ArrayBuffer>], {
        type: 'application/zip',
    });
    const link = document.createElement('a');
    link.href = URL.createObjectURL(blob);
    link.download = p.name + '-YOLO.zip';
    link.click();
    setTimeout(() => URL.revokeObjectURL(link.href), 1000);
}
