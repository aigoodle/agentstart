import { useEffect, useRef, useState } from 'react';
import { CheckOutlined, CloudUploadOutlined, MoreOutlined, PlusOutlined, SearchOutlined } from '@ant-design/icons';
import { Modal } from 'antd';
import { useArtifactUrl } from '@agentstart/client/useArtifactUrl';
import { actors } from './catalog';
import { listMaterials, portraitAccept, portraitName, portraitSource, removeMaterial, saveMaterial, uploadPortrait, type Material } from './materials';

export type MaterialTab = 'system' | 'mine' | 'artifacts';
export interface PortraitSelection { actorId: string; artifactId?: string; name: string }
export interface MaterialLibraryProps {
    actorId: string;
    artifactId?: string;
    initialTab?: MaterialTab;
    onSelect: (selection: PortraitSelection) => void;
}
const tabs = { system: '系统', mine: '我的素材', artifacts: '成果库' };
const describeError = (error: unknown) => error instanceof Error ? error.message : '素材操作失败，请重试。';

function Portrait({ item, selected, owned, busy, onSelect, onEdit }: {
    item: Material; selected: boolean; owned: boolean; busy: boolean; onSelect: () => void; onEdit: () => void;
}) {
    const { url, error } = useArtifactUrl(portraitSource(item.artifactId));
    const [failedUrl, setFailedUrl] = useState('');
    const unavailable = !!error || url === failedUrl;
    const action = owned ? '管理' : '加入我的素材';
    return <div className="dh-portrait">
        <button type="button" aria-pressed={selected} title={item.name} aria-label={`使用 ${item.name}`}
            disabled={busy || !url || unavailable} onClick={onSelect}>
            {unavailable ? <span>图片不可用</span> : url ? <img loading="lazy" src={url} alt="" onError={() => setFailedUrl(url)} /> : '读取中…'}
            {selected && <CheckOutlined className="dh-portrait-check" />}
        </button>
        <div><span title={item.name}>{item.name}</span>
            <button type="button" disabled={busy} title={action} aria-label={`${action} ${item.name}`} onClick={onEdit}>
                {owned ? <MoreOutlined /> : <PlusOutlined />}
            </button>
        </div>
    </div>;
}

export function MaterialLibrary({ actorId, artifactId, initialTab = 'system', onSelect }: MaterialLibraryProps) {
    const [tab, setTab] = useState(initialTab);
    const [query, setQuery] = useState('');
    const [items, setItems] = useState<Material[]>([]);
    const [offset, setOffset] = useState(0);
    const [next, setNext] = useState<number | null>(null);
    const [revision, setRevision] = useState(0);
    const [loading, setLoading] = useState(initialTab !== 'system');
    const [loadError, setLoadError] = useState('');
    const [error, setError] = useState('');
    const [edit, setEdit] = useState<Material | null>(null);
    const [removing, setRemoving] = useState(false);
    const [busy, setBusy] = useState(false);
    const [visible, setVisible] = useState(12);
    const input = useRef<HTMLInputElement>(null);
    const operation = useRef<AbortController | null>(null);
    const search = tab === 'mine' ? query : '';
    useEffect(() => () => { operation.current?.abort(); operation.current = null; }, []);
    useEffect(() => {
        if (tab === 'system') return;
        const controller = new AbortController();
        const { signal } = controller;
        const timer = setTimeout(() => {
            listMaterials(tab, offset, search, signal).then(page => {
                if (signal.aborted) return;
                setItems(old => offset ? [...old, ...page.items.filter(item => !old.some(prev => prev.artifactId === item.artifactId))] : page.items);
                setNext(page.next);
            }).catch(reason => { if (!signal.aborted) setLoadError(describeError(reason)); })
                .finally(() => { if (!signal.aborted) setLoading(false); });
        }, search && !offset ? 250 : 0);
        return () => { controller.abort(); clearTimeout(timer); };
    }, [tab, offset, search, revision]);

    function startLoading(append = false) {
        setLoading(true); setLoadError(''); setNext(null);
        if (!append) { setItems([]); setOffset(0); }
    }
    function switchTab(value: MaterialTab) {
        if (value !== 'system') startLoading();
        setRevision(value => value + 1);
        setTab(value); setQuery(''); setOffset(0); setVisible(12); setError('');
    }
    function close() { setEdit(null); setRemoving(false); setError(''); }
    function select(item: Material) { onSelect({ actorId: 'custom', artifactId: item.artifactId, name: item.name }); }
    async function mutate(file?: File) {
        if (operation.current || (!file && !edit)) return;
        const controller = new AbortController();
        operation.current = controller;
        const { signal } = controller;
        setBusy(true); setError('');
        let uploaded: Material | undefined;
        try {
            if (file) {
                const stored = await uploadPortrait(file, signal);
                uploaded = { artifactId: stored.artifactId, name: portraitName(file.name) };
                const saved = await saveMaterial(uploaded, signal);
                if (!signal.aborted) select(saved);
            } else if (edit) {
                if (removing) await removeMaterial(edit.artifactId, signal);
                else {
                    const saved = await saveMaterial(edit, signal);
                    if (!signal.aborted && actorId === 'custom' && artifactId === saved.artifactId) select(saved);
                }
            }
            if (!signal.aborted) { close(); switchTab('mine'); }
        } catch (reason) {
            if (!signal.aborted) {
                if (uploaded) select(uploaded);
                setError((uploaded ? '照片已保存至成果库，但未加入我的素材。' : '') + describeError(reason));
            }
        } finally {
            if (operation.current === controller) {
                operation.current = null;
                setBusy(false);
                if (signal.aborted) setError('已停止等待。照片可能已上传，请先查看成果库。');
            }
        }
    }
    const filtered = tab === 'artifacts' ? items.filter(item => item.name.toLowerCase().includes(query.trim().toLowerCase())) : items;
    return <section className="dh-materials" aria-label="人物素材库">
        <div className="dh-material-tabs" role="group" aria-label="素材来源">
            {(Object.keys(tabs) as MaterialTab[]).map(key => <button key={key} type="button" aria-pressed={tab === key}
                disabled={busy} onClick={() => switchTab(key)}>{tabs[key]}</button>)}
        </div>
        <input ref={input} type="file" hidden accept={portraitAccept} aria-label="上传人物图片" onChange={event => {
            const file = event.currentTarget.files?.[0]; event.currentTarget.value = ''; if (file) void mutate(file);
        }} />
        <button type="button" className="dh-upload" disabled={busy} onClick={() => input.current?.click()}>
            <CloudUploadOutlined />{busy && !edit ? '上传中…' : '上传人物照片'}
        </button>
        <p className="dh-help">请使用已获授权的单人正面照。JPG、PNG、WebP，最大 5 MB。上传后存入个人成果库。</p>
        {!edit && error && <p role="alert">{error}</p>}
        {tab === 'system' ? <div className="dh-template-grid">{actors.map(actor => <button type="button" key={actor.id}
            aria-pressed={actorId === actor.id} disabled={busy} title={actor.description} onClick={() => onSelect({actorId: actor.id, name: actor.name})}>
            <img src={actor.image} alt="" /><strong>{actor.name}</strong></button>)}</div> : <>
            <label className="dh-material-search"><SearchOutlined /><input type="search" aria-label="搜索素材" maxLength={80} disabled={busy}
                value={query} placeholder={tab === 'mine' ? '搜索我的素材' : '搜索已加载图片'}
                onChange={event => { setQuery(event.target.value); if (tab === 'mine') startLoading(); setVisible(12); }} /></label>
            <div className="dh-portraits">{filtered.slice(0, visible).map(item => <Portrait key={item.artifactId} item={item}
                owned={tab === 'mine'} selected={actorId === 'custom' && item.artifactId === artifactId} busy={busy}
                onSelect={() => select(item)} onEdit={() => { setError(''); setEdit(item); }} />)}</div>
            {loading ? <p className="dh-help" role="status">加载中…</p> : loadError ? <><p role="alert">{loadError}</p>
                <button className="dh-secondary" type="button" onClick={() => { startLoading(!!offset); setRevision(value => value + 1); }}>重新加载</button></> : <>
                {!filtered.length && <p className="dh-help">{query ? '没有匹配的图片。' : tab === 'mine' ? '上传照片，或从成果库选择图片加入这里。' : '当前未找到可用的人物图片。'}</p>}
                {(filtered.length > visible || next !== null) && <button className="dh-layer" type="button" disabled={busy}
                    onClick={() => { setVisible(n => n + 12); if (filtered.length <= visible && next !== null) { startLoading(true); setOffset(next); } }}>加载更多</button>}
            </>}
        </>}
        <Modal open={busy && !edit} title="正在上传人物照片" width={340} mask={{ closable: false }} closable={false} keyboard={false}
            footer={<button type="button" className="dh-secondary" onClick={() => operation.current?.abort()}>停止等待</button>}>
            <p role="status">保存成功后将自动切换到新人物。</p>
        </Modal>
        <Modal open={!!edit} title={removing ? '移出我的素材' : tab === 'mine' ? '管理素材' : '加入我的素材'} width={370}
            onCancel={() => { if (!busy) close(); }} onOk={() => void mutate()} confirmLoading={busy}
            okText={removing ? '确认移出' : '保存'} cancelText="取消" cancelButtonProps={{ disabled: busy }}
            okButtonProps={{ danger: removing, disabled: !removing && !edit?.name.trim() }}>
            {edit && (removing ? <p>将「{edit.name}」移出我的素材？成果库原图及已使用这张图片的作品会保留。</p> : <>
                <label className="dh-field">素材名称<input maxLength={80} disabled={busy} value={edit.name}
                    onChange={event => setEdit({ ...edit, name: event.target.value })} /></label>
                {tab === 'mine' ? <button type="button" disabled={busy} className="dh-secondary" onClick={() => setRemoving(true)}>移出我的素材</button>
                    : <p>若已加入，保存会更新该图片的素材名称。</p>}
            </>)}
            {error && <p role="alert">{error}</p>}
        </Modal>
    </section>;
}
