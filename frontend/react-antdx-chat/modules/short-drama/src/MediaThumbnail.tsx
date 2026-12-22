import { PictureOutlined } from '@ant-design/icons';
import type { Shot } from './model';
import { useShotUrl } from './media';

export default function MediaThumbnail({ shot }: { shot: Shot }) {
    const { url, error } = useShotUrl(shot);
    if (!url) return <PictureOutlined title={error || '暂无画面'} />;
    return shot.media?.kind === 'video' ? (
        <video muted preload="metadata" src={url} playsInline aria-label={shot.title} />
    ) : (
        <img src={url} alt={shot.title} loading="lazy" draggable={false} />
    );
}
