export async function readImage(file: File): Promise<string> {
    if (!['image/png', 'image/jpeg', 'image/webp'].includes(file.type) || file.size > 2 * 1024 * 1024)
        throw Error('请选择不超过 2MB 的 PNG、JPEG 或 WebP 图片。');
    const data = await new Promise<string>((resolve, reject) => {
        const reader = new FileReader();
        reader.onload = () => resolve(String(reader.result));
        reader.onerror = () => reject(Error('图片读取失败'));
        reader.readAsDataURL(file);
    });
    await new Promise<void>((resolve, reject) => {
        const image = new Image();
        image.onload = () => resolve();
        image.onerror = () => reject(Error('图片内容无法识别，请更换图片'));
        image.src = data;
    });
    return data;
}
