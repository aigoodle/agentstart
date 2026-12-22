import { useEffect, useState } from 'react';
import { Alert, Button, Empty, Input, Modal, Spin } from 'antd';
import { DownloadOutlined, PlayCircleOutlined } from '@ant-design/icons';
import { listArtifacts, openArtifact, type StoredArtifact } from '@agentstart/client/artifacts';
import { useArtifactUrl } from '@agentstart/client/useArtifactUrl';
import type { Episode, MediaRef } from './model';
import { artifactPath } from './media';
import { clock } from './production';

function Choice({ item, choose }: { item: StoredArtifact; choose: (media: MediaRef) => void }) {
    const { url, error } = useArtifactUrl(artifactPath(item.id));
    const kind = item.kind === 'video' ? 'video' : 'image';
    return (
        <button title={item.filename} disabled={!url} onClick={() => choose({ kind, artifactId: item.id })}>
            {url ? (
                kind === 'video' ? (
                    <video src={url} playsInline muted preload="metadata" />
                ) : (
                    <img src={url} loading="lazy" alt="" />
                )
            ) : (
                <span>{error || '加载中…'}</span>
            )}
            <strong>
                {kind === 'video' && <PlayCircleOutlined />} {item.title || item.filename}
            </strong>
        </button>
    );
}

export function Library({ choose, close }: { choose: (media: MediaRef) => void; close: () => void }) {
    const [items, setItems] = useState<StoredArtifact[]>([]);
    const [offset, setOffset] = useState(0);
    const [more, setMore] = useState(false);
    const [error, setError] = useState('');
    const [loading, setLoading] = useState(true);
    const [query, setQuery] = useState('');
    const [retry, setRetry] = useState(0);
    useEffect(() => {
        let active = true;
        listArtifacts(offset)
            .then((page) => {
                if (!active) return;
                const ready = page.filter(
                    (item) =>
                        item.status === 'READY' &&
                        [
                            'image/jpeg',
                            'image/png',
                            'image/webp',
                            'video/mp4',
                            'video/webm',
                            'video/quicktime',
                        ].includes(item.mimeType),
                );
                setItems((prev) => [...prev, ...ready.filter((i) => !prev.some((p) => p.id === i.id))]);
                setMore(page.length === 100);
            })
            .catch((err) => {
                if (active) setError(err.message);
            })
            .finally(() => {
                if (active) setLoading(false);
            });
        return () => {
            active = false;
        };
    }, [offset, retry]);
    const visible = items.filter((i) =>
        (i.title + ' ' + i.filename).toLowerCase().includes(query.trim().toLowerCase()),
    );
    return (
        <Modal title="从成果库选择画面" width={760} open onCancel={close} footer={null}>
            <Input.Search
                placeholder="搜索已加载的图片或视频"
                allowClear
                onChange={(ev) => setQuery(ev.target.value)}
            />
            <div className="sd-library">
                {visible.map((item) => (
                    <Choice key={item.id} item={item} choose={choose} />
                ))}
            </div>
            {loading && <Spin />}
            {error && (
                <Alert
                    type="error"
                    title={error}
                    action={
                        <Button
                            onClick={() => {
                                setError('');
                                setLoading(true);
                                setRetry((n) => n + 1);
                            }}
                        >
                            重试
                        </Button>
                    }
                />
            )}
            {!loading && !error && !visible.length && <Empty description="暂无匹配的已入库素材" />}
            {more && !loading && !error && (
                <Button
                    block
                    onClick={() => {
                        setLoading(true);
                        setOffset(offset + 100);
                    }}
                >
                    加载更多
                </Button>
            )}
        </Modal>
    );
}

export function Renders({ episode, close }: { episode: Episode; close: () => void }) {
    const versions = episode.renders!;
    const [index, setIndex] = useState(0);
    const item = versions[index];
    const path = artifactPath(item.artifactId);
    const { url, error } = useArtifactUrl(path);
    const [failure, setFailure] = useState('');
    return (
        <Modal title={episode.title + ' · 成片记录'} open onCancel={close} width={780} footer={null}>
            <div className="sd-archive">
                {url ? (
                    <video
                        src={url}
                        controls
                        playsInline
                        onError={() => setFailure('视频加载失败，请检查成果库访问权限。')}
                    />
                ) : (
                    !error && <Spin />
                )}
                {(error || failure) && <Alert type="error" title={error || failure} />}
                <div>
                    <span>
                        {item.ratio} · {clock(item.duration)} · MP4
                    </span>
                    <Button
                        type="primary"
                        disabled={!url}
                        icon={<DownloadOutlined />}
                        onClick={() => void openArtifact(path, true).catch((err) => setFailure(err.message))}
                    >
                        下载成片
                    </Button>
                </div>
                <p>本集最近 20 个版本，按合成时的画面和字幕保存。</p>
                {versions.map((v, i) => (
                    <Button
                        key={v.artifactId}
                        type={i === index ? 'primary' : 'default'}
                        onClick={() => {
                            setIndex(i);
                            setFailure('');
                        }}
                    >
                        {new Date(v.createdAt).toLocaleString('zh-CN')} · {clock(v.duration)}
                    </Button>
                ))}
            </div>
        </Modal>
    );
}
