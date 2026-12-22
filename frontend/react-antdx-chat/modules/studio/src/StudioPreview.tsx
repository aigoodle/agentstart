import { useRef, useState } from 'react';
import { useLocalMedia } from './useLocalMedia';
import { AppstoreOutlined, CheckOutlined, DownOutlined, DownloadOutlined, ExpandOutlined, PictureOutlined, VideoCameraOutlined } from '@ant-design/icons';
import { Button, Dropdown, Modal, Tooltip } from 'antd';
import { ArtifactDownload, ArtifactImage, ArtifactVideo } from '@agentstart/ui/ArtifactMedia';
import { imageAsset } from './assets';
import { studioReferences, visualFilter, type StudioReference } from './references';
import type { PreviewMedia, StudioDraft } from './editor';

function PreviewContent({ media, draft, grid, expanded }: {
    media: PreviewMedia; draft: StudioDraft; grid: boolean; expanded?: boolean;
}) {
    const { url, file, name, video, crop } = media;
    const localSource = useLocalMedia(file);
    if (!url && !file) return <div className="studio-missing">
        {video ? <VideoCameraOutlined /> : <PictureOutlined />}{name}
    </div>;

    const [w, h] = draft.ratio.split(':').map(Number);
    // Restrict the composition guide to the requested crop. Uploaded and generated
    // media must retain their native dimensions, including in the enlarged view.
    return <div className={`studio-frame${crop ? ' is-cropped' : ''}`}
        style={crop ? { aspectRatio: `${w} / ${h}`, width: `min(100cqw, ${100 * w / h}cqh)` } : undefined}>
        {file ? video
            ? <video ref={localSource} controls playsInline aria-label={name} />
            : <img ref={localSource} alt={name} />
        : video
            ? <ArtifactVideo src={url} controls playsInline poster={crop ? imageAsset : undefined}
                style={crop ? { objectPosition: draft.sample.position, filter: visualFilter(draft.style) } : undefined}
                aria-label={name} preload={expanded ? 'auto' : 'metadata'} />
        : crop
            ? <img src={url} alt={name} style={{ objectPosition: draft.sample.position, filter: visualFilter(draft.style) }} />
            : <ArtifactImage src={url} alt={name} preview={false} />}
        {grid && crop && <span className="studio-thirds" aria-hidden="true" />}
    </div>;
}

export function StudioPreview({ media, draft, onUseFrame, onToggleResult, showingResult }: {
    media: PreviewMedia; draft: StudioDraft; onUseFrame?: (all?: boolean) => void; onToggleResult?: () => void; showingResult: boolean;
}) {
    const [expanded, setExpanded] = useState(false);
    const [grid, setGrid] = useState(false);
    const stage = useRef<HTMLDivElement>(null);
    const available = !!(media.url || media.file);
    const download = media.video ? (media.crop ? '下载原始样片' : '下载视频') : media.crop ? '下载参考原图' : '下载原图';
    return <section className="studio-preview" aria-label="作品预览">
        <div className="studio-stage" ref={stage}>
            <PreviewContent media={media} draft={draft} grid={grid} />
        </div>
        <div className="studio-caption">
            <div className="studio-caption-title" aria-live="polite">
                <h2 title={media.name}>{media.name}</h2>
                <span>{media.kind}</span>
            </div>
            <div className="studio-preview-tools">
                {onToggleResult && <Button type="text" className="studio-result-toggle" onClick={onToggleResult}>{showingResult ? '查看参考' : '查看成果'}</Button>}
                {onUseFrame && (draft.images.length > 1 && !showingResult
                    ? <Dropdown trigger={['click']} menu={{
                        items: [{ key: 'one', label: '用当前图片作首帧' }, { key: 'all', label: `带入全部 ${draft.images.length} 张参考图` }],
                        onClick: ({ key }) => onUseFrame(key === 'all'),
                    }}><Button type="text" icon={<VideoCameraOutlined aria-hidden />}>制作视频<DownOutlined aria-hidden /></Button></Dropdown>
                    : <Tooltip title="使用完整原图制作视频"><Button type="text" icon={<VideoCameraOutlined aria-hidden />} onClick={() => onUseFrame()}>用作首帧</Button></Tooltip>)}
                {media.crop && <Tooltip title="三分构图线">
                    <Button type="text" aria-label="三分构图线" aria-pressed={grid} icon={<AppstoreOutlined />} onClick={() => setGrid(!grid)} />
                </Tooltip>}
                {media.url && <ArtifactDownload type="text" aria-label={download} title={download} icon={<DownloadOutlined />} reference={media.url}>{null}</ArtifactDownload>}
                {available && <Tooltip title="放大预览">
                    <Button type="text" icon={<ExpandOutlined />} aria-label="放大作品预览" onClick={() => {
                        stage.current?.querySelector('video')?.pause();
                        setExpanded(true);
                    }} />
                </Tooltip>}
            </div>
        </div>
        <Modal open={expanded} onCancel={() => setExpanded(false)} title={media.name} centered footer={null} width="min(1280px, 96vw)" destroyOnHidden>
            <div className="studio-stage studio-enlarged">
                <PreviewContent media={media} draft={draft} grid={grid} expanded />
            </div>
        </Modal>
    </section>;
}

const categories = ['全部题材', ...new Set(studioReferences.map(item => item.category))];

export function InspirationGallery({ selected, onSelect, disabled }: {
    selected?: string; onSelect: (item: StudioReference) => void; disabled: boolean;
}) {
    const [category, setCategory] = useState(categories[0]);
    const items = studioReferences.filter(item => category === categories[0] || item.category === category);
    return <section className="studio-gallery" aria-label="灵感画廊">
        <div className="studio-gallery-heading">
            <h2>灵感画廊</h2>
            <Dropdown trigger={['click']} menu={{
                selectable: true, selectedKeys: [category],
                items: categories.map(key => ({ key, label: key })), onClick: ({ key }) => setCategory(key),
            }}>
                <Button type="text" aria-label={`参考图分类：${category}`}>{category}<DownOutlined /></Button>
            </Dropdown>
        </div>
        <div className="studio-filmstrip">
            {items.map(item => <button key={item.id} type="button" aria-label={`使用效果参考：${item.title}`}
                disabled={disabled} aria-pressed={selected === item.id} onClick={() => onSelect(item)}>
                <span className="studio-thumbnail">
                    <img src={item.image} style={{ objectPosition: item.position }} alt="" loading="lazy" />
                    {selected === item.id && <CheckOutlined />}
                </span>
                <span>{item.title}</span>
            </button>)}
        </div>
    </section>;
}
