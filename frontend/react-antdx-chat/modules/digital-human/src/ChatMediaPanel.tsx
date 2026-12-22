import { useEffect, useImperativeHandle, useRef, useState } from 'react';
import { Button, Image, Input, Modal, Select } from 'antd';
import { CloseOutlined, FolderOpenOutlined, PaperClipOutlined, SearchOutlined } from '@ant-design/icons';
import type { AttachmentPanel } from '@agentstart/sdk/composer';
import type { ArtifactFile } from '@agentstart/sdk/artifacts';
import { useArtifactUrl } from '@agentstart/client/useArtifactUrl';
import { portraitSource } from './materials';
import { listChatMedia, mediaAccept, modeLabels, prepareChatMedia, roleLabels, validateLocalMedia, validateSelection } from './chat-media';
import type { CreationMode, MediaDraft, MediaInput } from './chat-media';
import './chat-media.css';

const explain = (error: unknown) => error instanceof Error ? error.message : '素材读取失败，请重试。';
const modes = Object.entries(modeLabels).map(([value, label]) => ({ value, label }));
const roles = Object.entries(roleLabels).map(([value, label]) => ({ value, label }));

function Preview({ item }: { item: MediaDraft }) {
    const { url, error } = useArtifactUrl(item.preview ?? portraitSource(item.artifactId!));
    if (error || !url) return <span>{error ? '不可用' : '读取中…'}</span>;
    return item.kind === 'video'
        ? <video src={url} controls playsInline preload="metadata" aria-label={item.name} />
        : <Image alt={item.name} src={url} preview={{ cover: '预览' }} />;
}

function ArtifactPicker({ selected, disabled, toggle }: { selected: MediaDraft[]; disabled: boolean; toggle: (item: MediaDraft) => void }) {
    const [page, setPage] = useState(0);
    const [items, setItems] = useState<MediaDraft[]>([]);
    const [loading, setLoading] = useState(true);
    const [more, setMore] = useState(false);
    const [error, setError] = useState('');
    const [query, setQuery] = useState('');
    const [limit, setLimit] = useState(12);
    const [attempt, setAttempt] = useState(0);
    useEffect(() => {
        let active = true;
        void listChatMedia(page * 100).then(result => {
            if (!active) return;
            setItems(previous => [...previous, ...result.items.filter(item => !previous.some(old => old.key === item.key))]);
            setMore(result.more);
        }).catch(reason => { if (active) setError(explain(reason)); })
            .finally(() => { if (active) setLoading(false); });
        return () => { active = false; };
    }, [page, attempt]);
    const matches = items.filter(item => item.name.toLowerCase().includes(query.trim().toLowerCase()));
    return <>
        <Input allowClear prefix={<SearchOutlined />} placeholder="搜索已加载的图片和视频" aria-label="搜索成果库"
            value={query} onChange={event => { setQuery(event.target.value); setLimit(12); }} />
        <p>每轮最多选 3 份素材，图片和视频均可作为人物或商品参考。</p>
        <div className="dh-chat-picker">
            {matches.slice(0, limit).map(item => {
                const chosen = selected.some(entry => entry.key === item.key);
                return <article key={item.key}>
                    <Preview item={item} />
                    <span title={item.name}>{item.name}</span>
                    <Button size="small" type={chosen ? 'primary' : 'default'} aria-pressed={chosen} aria-label={(chosen ? '取消选择 ' : '选择 ') + item.name}
                        disabled={disabled || (!chosen && selected.length >= 3)} onClick={() => toggle(item)}>{chosen ? '已选择' : '选择'}</Button>
                </article>;
            })}
        </div>
        {loading ? <p role="status">正在读取成果库…</p> : error ? <p role="alert">{error}
            <Button type="link" onClick={() => { setError(''); setLoading(true); setAttempt(n => n + 1); }}>重试</Button>
        </p> : <>
            {!matches.length && <p>未找到可用的图片或视频。</p>}
            {(more || limit < matches.length) && <Button type="link" onClick={() => {
                if (limit >= matches.length) { setLoading(true); setPage(n => n + 1); }
                setLimit(n => n + 12);
            }}>加载更多</Button>}
        </>}
    </>;
}

const ChatMediaPanel: AttachmentPanel = ({ disabled, ref }) => {
    const [items, setItems] = useState<MediaDraft[]>([]);
    const [mode, setMode] = useState<CreationMode>('auto');
    const [library, setLibrary] = useState(false);
    const [error, setError] = useState('');
    const [preparing, setPreparing] = useState(false);
    const input = useRef<HTMLInputElement>(null);
    const controller = useRef<AbortController | null>(null);
    const saved = useRef(new Map<string, ArtifactFile>());
    const urls = useRef(new Set<string>());
    useEffect(() => {
        const previews = urls.current;
        return () => { controller.current?.abort(); controller.current = null; previews.forEach(url => URL.revokeObjectURL(url)); };
    }, []);

    function remove(item: MediaDraft) {
        if (item.preview) { URL.revokeObjectURL(item.preview); urls.current.delete(item.preview); }
        saved.current.delete(item.key);
        setItems(previous => previous.filter(entry => entry.key !== item.key));
        setError('');
    }
    function add(files: File[], origin: '本地上传' | '粘贴') {
        if (disabled || !files.length) return;
        try {
            files.forEach(validateLocalMedia);
            const next = files.map(file => ({
                file, key: [file.name, file.size, file.lastModified].join('/'), origin, name: file.name.slice(0, 160) || '参考素材',
                kind: file.type.startsWith('video/') ? 'video' as const : 'image' as const, role: 'auto' as const,
            }));
            validateSelection([...items, ...next]);
            setItems([...items, ...next.map(entry => {
                const preview = URL.createObjectURL(entry.file);
                urls.current.add(preview);
                return { ...entry, preview };
            })]);
            setError('');
        } catch (reason) { setError(explain(reason)); }
    }
    useImperativeHandle(ref, () => ({
        paste: files => add(files, '粘贴'),
        cancel: () => controller.current?.abort(),
        async prepare() {
            if (controller.current) throw new Error('正在准备素材，请稍候。');
            const task = new AbortController();
            controller.current = task;
            setPreparing(true);
            try {
                const prepared = await prepareChatMedia(items, mode, saved.current, AbortSignal.any([task.signal, AbortSignal.timeout(180000)]));
                task.signal.throwIfAborted();
                return { ...prepared, clear() { items.forEach(remove); setMode('auto'); setError(''); } };
            } catch (reason) {
                if (task.signal.aborted) throw new Error('已取消本轮发送。已上传的素材可在成果库查看。', { cause: reason });
                if (reason instanceof DOMException && reason.name === 'TimeoutError') throw new Error('素材上传超时，请先检查成果库。', { cause: reason });
                throw reason;
            } finally {
                if (controller.current === task) { setPreparing(false); controller.current = null; }
            }
        },
    }));

    function changeRole(item: MediaDraft, role: MediaInput['role']) {
        const next = items.map(entry => entry.key === item.key ? { ...entry, role } : entry);
        try { validateSelection(next); setItems(next); setError(''); }
        catch (reason) { setError(explain(reason)); }
    }

    return <section className="dh-chat-media" aria-label="数字人创作素材">
        <div className="dh-chat-media-actions">
            <input hidden type="file" multiple accept={mediaAccept} ref={input} aria-label="选择数字人素材" onChange={event => {
                add(Array.from(event.currentTarget.files ?? []), '本地上传'); event.currentTarget.value = '';
            }} />
            <Button size="small" type="text" icon={<PaperClipOutlined />} disabled={disabled || items.length >= 3}
                title="JPG、PNG、WebP 最大 5 MB，MP4、WebM 最大 25 MB" onClick={() => input.current?.click()}>上传素材</Button>
            <Button size="small" type="text" icon={<FolderOpenOutlined />} onClick={() => setLibrary(true)}>成果库</Button>
            <Select aria-label="创作方式" size="small" disabled={disabled} value={mode} options={modes} onChange={setMode} />
            {items.length > 0 && <Button size="small" type="text" disabled={disabled} onClick={() => items.forEach(remove)}>清空</Button>}
            <span role="status">{preparing && items.length ? '正在准备素材…' : mode === 'fresh' ? '本轮忽略历史素材与对话' :
                mode === 'literal' ? '按原稿提交，AI 配音请核对成片' : items.length ? '请为每份素材指定用途，或保持自动识别' : '图片 ≤ 5 MB · 视频 ≤ 25 MB / 120 秒'}</span>
        </div>
        {items.length > 0 && <div className="dh-chat-media-strip" aria-label="本轮素材">
            {items.map(item => <div className="dh-chat-media-row" key={item.key}>
                <Preview item={item} />
                <div><span title={item.name}>{item.origin} · {item.name}</span>
                    <Select aria-label={item.name + ' 用途'} size="small" disabled={disabled} value={item.role}
                        options={roles.map(role => ({ ...role, disabled: role.value === 'source' && item.kind !== 'video' }))}
                        onChange={role => changeRole(item, role)} />
                </div>
                <Button type="text" size="small" icon={<CloseOutlined />} aria-label={'移除 ' + item.name}
                    disabled={disabled} onClick={() => remove(item)} />
            </div>)}
        </div>}
        {error && <span role="alert">{error}</span>}
        <Modal open={library} title={'图片与视频成果库 · 已选 ' + items.length + '/3'} width={680} destroyOnHidden
            onCancel={() => setLibrary(false)} footer={<Button type="primary" onClick={() => setLibrary(false)}>完成</Button>}>
            <ArtifactPicker selected={items} disabled={disabled} toggle={item => {
                if (items.some(entry => entry.key === item.key)) remove(item);
                else { setItems([...items, item]); setError(''); }
            }} />
        </Modal>
    </section>;
};
export default ChatMediaPanel;
