import { useState, type ReactNode } from 'react';
import { Button, Dropdown, Image } from 'antd';
import { CopyOutlined, DownloadOutlined, EditOutlined, LoadingOutlined } from '@ant-design/icons';
import { useArtifactUrl } from '@agentstart/client/useArtifactUrl';
import { openArtifact } from '@agentstart/client/artifacts';

export type MediaFile = { url: string; kind: 'image' | 'video'; artifactId?: string; alt?: string; title?: string };
type MediaProps = {
    files: MediaFile[];
    disabled?: boolean;
    onEdit?: () => void;
    onReuse?: () => void;
    actions?: ReactNode;
    downloadLabel?: string;
    onDuration?: (seconds: number) => void;
    onTime?: (seconds: number) => void;
    overlay?: ReactNode;
};

export function ProgressLine({ children }: { children: ReactNode }) {
    return <span className="media-progress" role="status"><LoadingOutlined aria-hidden />{children}</span>;
}

function Preview({ file, overlay, onDuration, onTime }: Pick<MediaProps, 'overlay' | 'onDuration' | 'onTime'> & { file: MediaFile }) {
    const { url, error } = useArtifactUrl(file.url);
    const [state, setState] = useState<'loading' | 'ready' | 'failed'>('loading');
    const [portrait, setPortrait] = useState(false);
    const video = file.kind === 'video';
    const name = video ? '视频' : '图片';
    const failure = error || (state === 'failed' && name + '加载失败，请尝试下载。');
    const ready = (width: number, height: number) => {
        setPortrait(width < height);
        setState('ready');
    };
    if (failure) return <span className="media-warning" role="alert">{failure}</span>;
    return <span className="media-preview" data-portrait={portrait} data-kind={file.kind} aria-busy={state === 'loading'}>
        {state === 'loading' && <ProgressLine>正在载入{name}…</ProgressLine>}
        {url && (video ? <video src={url} controls playsInline preload="metadata" aria-label={file.alt || '生成的视频'}
            onLoadedMetadata={({ currentTarget }) => ready(currentTarget.videoWidth, currentTarget.videoHeight)}
            onDurationChange={({ currentTarget }) => { if (Number.isFinite(currentTarget.duration)) onDuration?.(currentTarget.duration); }}
            onTimeUpdate={onTime && (({ currentTarget }) => onTime(currentTarget.currentTime))}
            onError={() => setState('failed')} />
            : <Image src={url} alt={file.alt || '生成的图片'} title={file.title}
                onLoad={({ currentTarget }) => ready(currentTarget.naturalWidth, currentTarget.naturalHeight)}
                onError={() => setState('failed')} />)}
        {state === 'ready' && overlay && <span className="media-overlay">{overlay}</span>}
    </span>;
}

export function MediaResult({ files, disabled, onEdit, onReuse, actions, downloadLabel, ...preview }: MediaProps) {
    const [error, setError] = useState('');
    const download = async (file: MediaFile) => {
        setError('');
        try { await openArtifact(file.url, true); }
        catch { setError('下载失败，请稍后再试。'); }
    };
    const [first] = files;
    if (!first) return null;
    const label = downloadLabel || (first.kind === 'image' ? '下载图片' : '下载视频');
    const multiple = files.length > 1;
    const previews = files.map(file => <Preview key={file.artifactId || file.url} file={file} {...preview} />);
    return <span className="media-result">
        {multiple ? <span className="media-gallery"><Image.PreviewGroup>{previews}</Image.PreviewGroup></span> : previews}
        <span className="media-actions" role="group" aria-label="媒体操作">
            {multiple ? <Dropdown trigger={['click']} menu={{
                items: files.map((file, index) => ({ key: index, label: '下载' + (file.kind === 'image' ? '图片' : '视频') + ' ' + (index + 1) })),
                onClick: ({ key }) => void download(files[Number(key)]),
            }}><Button size="small" type="text" icon={<DownloadOutlined />}>下载</Button></Dropdown>
                : <Button size="small" type="text" icon={<DownloadOutlined />} onClick={() => void download(first)}>{label}</Button>}
            {onEdit && <Button type="text" size="small" icon={<EditOutlined />} disabled={disabled} onClick={onEdit}>编辑</Button>}
            {onReuse && <Button type="text" size="small" icon={<CopyOutlined />} disabled={disabled} onClick={onReuse}>沿用参数</Button>}
            {actions}
        </span>
        {error && <span role="alert" className="media-warning">{error}</span>}
    </span>;
}
