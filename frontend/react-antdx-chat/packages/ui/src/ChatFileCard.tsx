import { Children, Component, useContext, useEffect, useMemo, useState, type ReactNode } from 'react';
import { Alert, Button, Modal, Segmented, Select, Spin } from 'antd';
import { AppstoreOutlined, CalendarOutlined, TableOutlined, CodeOutlined, CopyOutlined, DownloadOutlined, EditOutlined, EyeOutlined, FileTextOutlined, LoadingOutlined } from '@ant-design/icons';
import { chatFileVersions, getChatFile, getStoredFile, isChatReference, openArtifact, readArtifactSource,
    type ChatFile, type StoredArtifact } from '@agentstart/client/artifacts';
import { businessCardData, staticPreview, type BusinessCardData } from './filePreview';
import { EditFileContext, FileCardAppearance, FileCardRenderers, type FileCardStyle } from './fileCards';

type Resolved = ChatFile | StoredArtifact;
type Target = { refId: string } | { artifactId: string };
type Tag = { streamStatus?: 'loading' | 'done'; title?: string; 'data-ref-id'?: string;
    'data-version'?: string; 'data-renderer'?: string; 'data-size'?: string; 'data-mime'?: string };
const lookup = (target: Target, signal?: AbortSignal): Promise<Resolved> =>
    'refId' in target ? getChatFile(target.refId, signal) : getStoredFile(target.artifactId, signal);
const download = (file: Resolved) => openArtifact('/agent-start/artifacts/' +
    ('refId' in file ? file.artifactId : file.id) + '/content', true);
function size(bytes?: number) {
    if (bytes === undefined || !Number.isFinite(bytes) || bytes < 0) return '';
    if (bytes < 1024) return bytes + ' B';
    return bytes < 1048576 ? (bytes / 1024).toFixed(1) + ' KB' : (bytes / 1048576).toFixed(1) + ' MB';
}
const icons = { code: CodeOutlined, file: FileTextOutlined, panel: AppstoreOutlined, calendar: CalendarOutlined, table: TableOutlined };
interface FileLabel { title: string; version?: number; bytes?: number; mime?: string; renderer?: string }
function FileIdentity({ title, version, bytes, mime, renderer }: FileLabel) {
    const styles = useContext(FileCardAppearance);
    const business = !!renderer && renderer !== 'file' && renderer !== 'html';
    const html = renderer === 'html' || mime?.startsWith('text/html') || /\.html?$/i.test(title);
    const defaults: FileCardStyle = business ? { label: '业务卡片', icon: 'panel', tone: 'violet' }
        : html ? { label: 'HTML', icon: 'code', tone: 'teal' }
        : { label: /\.([\w]{1,6})$/i.exec(title)?.[1]?.toUpperCase() || '文件', icon: 'file', tone: 'blue' };
    const style = renderer && Object.hasOwn(styles, renderer) ? { ...defaults, ...styles[renderer] } : defaults;
    const Icon = icons[style.icon ?? 'file'];
    return <>
        <span className="file-sheet" data-tone={style.tone} aria-hidden><Icon /></span>
        <span className="file-description">
            <span className="file-name" title={title}>{title}</span>
            <span className="file-info"><span>{style.label}</span>{(version ?? 0) > 0 && <span>版本 {version}</span>}<span>{size(bytes)}</span></span>
        </span>
    </>;
}

function Panel({ attributes, value, text }: BusinessCardData) {
    const fields = value && typeof value === 'object' && !Array.isArray(value) ? value : attributes;
    const entries = Object.entries(fields);
    const details = entries.filter(([key, val]) => key !== 'kind' && key !== 'title' && typeof val !== 'object');
    const title = entries.find(([key]) => key === 'title')?.[1];
    return <div className="file-panel">
        <h3>{attributes.title || (typeof title === 'string' && title) || '业务卡片'}</h3>
        {text && (!value || !(text.startsWith('{') || text.startsWith('['))) && <p>{text}</p>}
        {details.map(([key, val]) => <div className="file-panel-row" key={key}>
            <b>{key === 'summary' ? '摘要' : key}</b><span>{String(val)}</span>
        </div>)}
        {value != null && (!details.length || entries.some(([, val]) => typeof val === 'object')) &&
            <pre>{JSON.stringify(value, null, 2)}</pre>}
    </div>;
}
// Inline cards on regular chat surfaces are read-only. Copilot retains its host-specific action.
export function InlinePanel({ title, value, children, streamStatus }: {
    title?: string; value?: string; children?: ReactNode; streamStatus?: string;
}) {
    if (streamStatus === 'loading') return <span role="status">正在生成卡片…</span>;
    const text = Children.toArray(children).filter(part => typeof part === 'string').join('').trim();
    let data: unknown;
    try { data = JSON.parse(value || text); } catch { /* The body can also be prose. */ }
    return <Panel attributes={{ title: title || '' }} text={text} value={data} />;
}

class FileBoundary extends Component<{children: ReactNode}, {failed: boolean}> {
    state = { failed: false };
    static getDerivedStateFromError() { return { failed: true }; }
    render() { return this.state.failed ? <Alert type="warning" title="无法显示此卡片，请切换到源码查看。" /> : this.props.children; }
}

function FileView({ source, file }: {source: string; file: Resolved}) {
    const registry = useContext(FileCardRenderers);
    const renderer = 'renderer' in file ? file.renderer : 'file';
    // Only custom tags are extensible. A host registration can never override HTML isolation.
    const Viewer = renderer.includes('-') ? (Object.hasOwn(registry, renderer) ? registry[renderer] : Panel) : undefined;
    const data = useMemo(() => Viewer ? businessCardData(source, renderer) : undefined, [source, renderer, Viewer]);
    const html = useMemo(() => !data && (renderer === 'html' || file.mimeType?.startsWith('text/html'))
        ? staticPreview(source) : undefined, [data, source, renderer, file.mimeType]);
    if (Viewer && data) return <Viewer {...data} />;
    if (html) return <iframe className="file-html" title={file.filename} sandbox="" referrerPolicy="no-referrer" srcDoc={html} />;
    return <pre className="file-source">{source}</pre>;
}

const isText = (file: Resolved) => /^(text\/|application\/(json|xml|javascript)\b)/i.test(file.mimeType);

function FileContent({ file }: {file: Resolved}) {
    const [source, setSource] = useState<string>();
    const [error, setError] = useState('');
    const [copied, setCopied] = useState('');
    const [tab, setTab] = useState('预览');
    const text = isText(file);
    useEffect(() => {
        if (!text) return;
        const controller = new AbortController();
        readArtifactSource(file, controller.signal).then(result => {
            if (!controller.signal.aborted) setSource(result);
        }).catch(err => { if (!controller.signal.aborted) setError(err.message); });
        return () => controller.abort();
    }, [file, text]);
    if (!text) return <div className="file-message"><FileTextOutlined />该格式暂不支持在线预览，请下载后查看。</div>;
    if (error) return <Alert type="warning" title={error} />;
    if (source === undefined) return <div className="file-message"><Spin />正在读取文件…</div>;
    const copy = async () => {
        try { await navigator.clipboard.writeText(source); setCopied('已复制'); }
        catch { setTab('源码'); setCopied('请手动复制'); }
    };
    return <>
        <div className="file-toolbar">
            <Segmented options={['预览', '源码']} value={tab} onChange={setTab} />
            <Button type="text" icon={<CopyOutlined />} onClick={copy}>{copied || '复制源码'}</Button>
        </div>
        {tab === '源码' ? <pre className="file-source">{source}</pre> :
            <FileBoundary><FileView source={source} file={file} /></FileBoundary>}
    </>;
}

function FileDialog({ target, close }: {target: Target; close: () => void}) {
    const edit = useContext(EditFileContext);
    const [file, setFile] = useState<Resolved>();
    const [versions, setVersions] = useState<ChatFile[]>([]);
    const [error, setError] = useState('');
    const [failedVersions, setFailedVersions] = useState(false);
    const [loading, setLoading] = useState(true);
    const [current, setCurrent] = useState(target);
    useEffect(() => {
        const controller = new AbortController();
        const signal = controller.signal;
        lookup(current, signal).then(result => {
            if (signal.aborted) return;
            setFile(result);
            setLoading(false);
            if ('refId' in result) chatFileVersions(result, signal).then(list => {
                if (!signal.aborted) setVersions(list);
            }).catch(() => { if (!signal.aborted) setFailedVersions(true); });
        }).catch(() => { if (!signal.aborted) { setError('暂时无法读取文件，请确认访问权限后重试。'); setLoading(false); } });
        return () => controller.abort();
    }, [current]);
    const change = (to: Target) => {
        setFile(undefined); setLoading(true); setError(''); setFailedVersions(false); setCurrent(to);
    };
    const versioned = file && 'refId' in file ? file : null;
    const editable = versioned && edit && isText(versioned) && versioned.byteSize <= 2 * 1024 * 1024;
    const latest = versions[0]?.refId === versioned?.refId;
    return <Modal open width="min(1000px, 96vw)" centered onCancel={close}
        title={<span className="file-dialog-title">{file?.filename || '文件预览'}</span>}
        footer={<div className="file-footer">
            {versioned && <Select aria-label="文件版本" value={versioned.refId} disabled={!versions.length}
                options={(versions.length ? versions : [versioned]).map(v => ({ label: '版本 ' + v.version, value: v.refId }))}
                onChange={refId => change({ refId })} />}
            {failedVersions && <span role="status">版本列表加载失败</span>}
            {file && <Button icon={<DownloadOutlined />} onClick={() => download(file).catch(() => setError('下载失败，请重试。'))}>下载</Button>}
            {editable && !latest && versions.length > 0 && <span>请选择最新版本进行编辑</span>}
            {editable && latest && <Button type="primary" icon={<EditOutlined />} onClick={() => { edit(versioned); close(); }}>继续编辑</Button>}
        </div>}>
        {error && <Alert type="error" title={error} action={<Button onClick={() => change({ ...current })}>重试</Button>} />}
        {loading && <div className="file-message"><Spin />正在确认文件…</div>}
        {file && <FileContent key={versioned?.refId ?? file.filename} file={file} />}
    </Modal>;
}

function Card({ target, ...identity }: {target: Target} & FileLabel) {
    const [visible, setVisible] = useState(false);
    const [downloading, setDownloading] = useState(false);
    const [failed, setFailed] = useState(false);
    async function save() {
        setDownloading(true); setFailed(false);
        try { await download(await lookup(target)); }
        catch { setFailed(true); }
        finally { setDownloading(false); }
    }
    return <span className="chat-file">
        <span className="file-row">
            <FileIdentity {...identity} />
            <span className="file-actions">
                <Button size="small" type="text" icon={<EyeOutlined />} onClick={() => setVisible(true)}>预览</Button>
                <Button size="small" type="text" aria-label={'下载 ' + identity.title} title="下载文件" loading={downloading}
                    icon={<DownloadOutlined />} onClick={save} />
            </span>
        </span>
        {failed && <span role="alert">下载失败，请检查文件权限后重试。</span>}
        {visible && <FileDialog target={target} close={() => setVisible(false)} />}
    </span>;
}

export function FileGenerating() {
    return <span className="chat-file file-generating" role="status"><LoadingOutlined />正在生成文件…</span>;
}
export function ChatFileCard(props: Tag) {
    if (props.streamStatus === 'loading') return <FileGenerating />;
    const refId = props['data-ref-id'];
    if (!isChatReference(refId)) return <span role="alert">文件引用无效</span>;
    return <Card key={refId} target={{ refId }} title={props.title || '生成文件'} version={Number(props['data-version'])}
        bytes={Number(props['data-size'])} mime={props['data-mime']} renderer={props['data-renderer']} />;
}
export function StoredFileCard({ file }: {file: { artifactId: string; filename?: string; mimeType?: string; byteSize?: number; kind?: string }}) {
    return <Card target={{ artifactId: file.artifactId }} title={file.filename && file.filename !== 'file' ? file.filename :
        (file.kind === 'pdf' ? '生成文档.pdf' : '生成文件')} mime={file.mimeType} bytes={file.byteSize || undefined} />;
}

export function FileEditNotice({ file, clear }: {file?: ChatFile; clear: () => void}) {
    return file ? <span className="file-edit" role="status">
        <EditOutlined /><span>编辑 {file.filename}（版本 {file.version}）</span>
        <Button type="text" size="small" onClick={clear}>取消引用</Button>
    </span> : null;
}
