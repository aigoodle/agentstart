import { useContext } from 'react';
import { Button } from 'antd';
import { VideoCameraOutlined } from '@ant-design/icons';
import { WorkspaceNavigationContext } from '@agentstart/sdk/navigation';
import type { ConversationResultProps } from '@agentstart/sdk/conversations';
import { MediaResult, type MediaFile } from '@agentstart/ui/ArtifactMedia';
import { findSample, studioReferences } from './references';
import { videoAsset } from './assets';
import { firstFrameId } from './video-generation';
import '@agentstart/ui/style.css';

function studioFiles(data: Record<string, unknown>, image: boolean): MediaFile[] {
    const kind = image ? 'image' : 'video';
    if (!data.generated) {
        const sample = findSample(data.sampleId) ?? studioReferences[0];
        return [{ kind, url: image ? sample.image : videoAsset(Number(data.duration)), alt: image ? sample.title : '视频样片' }];
    }
    const files = image && Array.isArray(data.images) ? data.images : Array.isArray(data.files) ? data.files : [];
    const urls = new Set([image ? data.imageUrl : data.videoUrl, ...files.filter(file => !file?.kind || file.kind === kind).map(file => file?.url)]);
    return [...urls].flatMap(url => typeof url === 'string' && /^(?:https?:\/\/|\/(?!\/))/i.test(url)
        ? [{ kind, url, alt: image ? String(data.prompt || '生成的图片') : '生成的视频' }] : []);
}

export function Result({ data, task, onEdit, onReuse, disabled }: ConversationResultProps) {
    const navigation = useContext(WorkspaceNavigationContext);
    if (data.replyOnly || task) return null;
    const image = data.mode === 'image';
    const files = studioFiles(data, image);
    if (!files.length) return <span className="media-warning" role="alert">请在成果库查看生成结果。</span>;
    const frameId = image && data.generated && Array.isArray(data.files)
        ? firstFrameId({ attachments: data.files.filter(file => file?.url === files[0].url) }) : undefined;
    const useFrame = frameId && navigation && <Button size="small" type="text" icon={<VideoCameraOutlined />} disabled={disabled}
        onClick={() => navigation.navigate('studio-image-video', { firstFrameId: frameId, ratio: String(data.ratio ?? '9:16'), style: String(data.style ?? '商业摄影') })}>
        用作首帧
    </Button>;
    return <>
        {!data.generated && <span className="media-progress">{image ? '图片样片' : '视频样片'}</span>}
        <MediaResult files={files} downloadLabel={!data.generated ? '下载样片' : image ? '下载原图' : '下载视频'}
            disabled={disabled} onEdit={onEdit} onReuse={onReuse} actions={useFrame} />
    </>;
}
