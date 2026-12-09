export const MAX_PASTED_IMAGES = 4;
export const MAX_IMAGE_BYTES = 10 * 1024 * 1024;
export function validatePastedImages(files: readonly Pick<File, 'type' | 'size'>[], currentCount: number): string | undefined {
    if (currentCount + files.length > MAX_PASTED_IMAGES) return '每条消息最多添加 4 张图片';
    if (files.some(file => !/^image\/(png|jpeg|webp|gif)$/.test(file.type))) return '支持粘贴 PNG、JPEG、WebP 或 GIF 图片';
    if (files.some(file => file.size > MAX_IMAGE_BYTES || file.size <= 0)) return '单张图片需大于 0 且不超过 10 MB';
}
