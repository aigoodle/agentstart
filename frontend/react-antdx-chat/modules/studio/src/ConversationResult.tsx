import { ArtifactImage, ArtifactDownload } from '@agentstart/ui/ArtifactMedia';
import type { CSSProperties } from 'react';
import { Button, Image, Space } from 'antd';
import { DownloadOutlined, EditOutlined, ReloadOutlined } from '@ant-design/icons';
import type { ConversationResultProps } from '@agentstart/sdk/conversations';
import { studioReferences, visualFilter } from './references';
import { videoAsset, imageAsset } from './assets';
import '@agentstart/ui/style.css';
import './conversation-result.css';

function Result({ data, onEdit, onReuse, disabled }: ConversationResultProps) {
    const sample = studioReferences.find(item => item.id === data.sampleId) ?? studioReferences[0];
    const image = data.mode === 'image';
    const generated = image && data.generated === true;
    const generatedImages = generated && Array.isArray(data.images) ? data.images as Array<{ url: string; size?: string }> : [];
    const imageUrl = generated ? String(data.imageUrl ?? generatedImages[0]?.url ?? '') : sample.image;
    const ratio = String(data.ratio ?? '9:16');
    const imageSize = generatedImages[0]?.size;
    const displayRatio = generated && imageSize && /^\d+x\d+$/.test(imageSize) ? imageSize.replace('x', '/') : ratio.replace(':', '/');
    const style = String(data.style ?? '商业摄影');
    return <section className={`studio-conversation-result${generated ? ' is-generated' : ''}`} aria-label={image ? '图片创作结果' : '视频创作结果'}>
        <div className="studio-result-layout">
            <div className="studio-result-stage">
                <div className="studio-result-media" style={{ aspectRatio: generated ? undefined : displayRatio, '--studio-result-ratio': Number(ratio.split(':')[0]) / Number(ratio.split(':')[1]) } as CSSProperties}>
                    {image ? <ArtifactImage src={imageUrl} alt={generated ? String(data.prompt ?? '生成图片') : sample.title} style={generated ? { objectFit: 'contain' } : { filter: visualFilter(style) }} /> : <video src={videoAsset(Number(data.duration))} poster={imageAsset} controls playsInline preload="metadata" aria-label="视频创作样片" />}
                </div>
                {generatedImages.length > 1 && <Image.PreviewGroup><Space wrap>{generatedImages.slice(1).map(item => <ArtifactImage key={item.url} width={96} src={item.url} alt="其他生成图片" />)}</Space></Image.PreviewGroup>}
            </div>
            <div className="studio-result-caption">
                <div className="studio-result-heading">
                    <strong>{generated ? '图片创作结果' : image ? '图片样片' : '视频样片'}</strong>
                    <span className="studio-result-demo">{generated ? '已生成' : '内置样片演示'}</span>
                </div>
                <dl className="studio-result-parameters">
                    <div><dt>{generated ? '要求画幅' : '画幅'}</dt><dd>{ratio}</dd></div>
                    {imageSize && <div><dt>分辨率</dt><dd>{imageSize}</dd></div>}
                    <div><dt>风格</dt><dd>{style}</dd></div>
                    {!image && <div><dt>时长</dt><dd>{Number(data.duration) === 10 ? 10 : 5} 秒</dd></div>}
                </dl>
                <div className="studio-result-prompt">
                    <span>创作描述</span>
                    <p>{String(data.prompt ?? '')}</p>
                </div>
                <div className="studio-result-actions">
                    <Button size="small" type="primary" icon={<EditOutlined />} disabled={disabled} onClick={onEdit}>编辑</Button>
                    <Button size="small" icon={<ReloadOutlined />} disabled={disabled} onClick={onReuse}>沿用参数</Button>
                    <ArtifactDownload size="small" type="text" className="studio-result-download" icon={<DownloadOutlined />} reference={image ? imageUrl : videoAsset(Number(data.duration))}>{generated ? '下载原图' : '下载样片'}</ArtifactDownload>
                </div>
            </div>
        </div>
    </section>;
}
export { Result };
