import { useCreationConversation } from '@agentstart/sdk/conversation-execution';
import { useModuleHistory } from '@agentstart/sdk/operation-history';
import { useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import type { CSSProperties, ChangeEvent } from 'react';
import { AppstoreOutlined, UserOutlined, CustomerServiceOutlined, PictureOutlined, FontSizeOutlined, BuildOutlined, FolderOpenOutlined,
    UndoOutlined, RedoOutlined, DownloadOutlined, PlayCircleOutlined, PauseCircleOutlined, ExpandOutlined, CompressOutlined, SoundOutlined, UploadOutlined, SendOutlined } from '@ant-design/icons';
import { Button, Modal, message } from 'antd';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { downloadText } from '@agentstart/sdk/download';
import { actors, templates, templateCategories } from './catalog';
import { buildCaptions, exportSrt, subtitleStyles, validateProject, prepareCreation } from './model';
import type { FrameRatio } from './model';
import { templateProject, useEditor } from './useEditor';
import './editor.css';

const tools = [
    { id: 'templates', name: '模板', icon: <AppstoreOutlined /> }, { id: 'actors', name: '数字人', icon: <UserOutlined /> },
    { id: 'audio', name: '音频', icon: <CustomerServiceOutlined /> }, { id: 'background', name: '背景', icon: <PictureOutlined /> },
    { id: 'text', name: '文本', icon: <FontSizeOutlined /> }, { id: 'elements', name: '元素', icon: <BuildOutlined /> },
    { id: 'assets', name: '素材', icon: <FolderOpenOutlined /> },
];
const formatTime = (seconds: number) => `${String(Math.floor(seconds / 60)).padStart(2, '0')}:${String(Math.floor(seconds % 60)).padStart(2, '0')}`;

export default function DigitalHumanPage() {
    const { location } = useWorkspaceNavigation();
    const history = useModuleHistory('digital-human', 'digital-human');
    const submitCreation = useCreationConversation('digital-human', 'digital-human');
    const editor = useEditor(location.search.get('preset'), location.search);
    const { project, update, replace, duration, position, playing } = editor;
    const [tool, setTool] = useState('templates');
    const [category, setCategory] = useState('全部');
    const [inspector, setInspector] = useState('text');
    const [fullScreen, setFullScreen] = useState(false);
    const [exportOpen, setExportOpen] = useState(false);
    const [submitting, setSubmitting] = useState(false);
    const submittingRef = useRef(false);
    const [notice, holder] = message.useMessage();
    const [voices, setVoices] = useState<SpeechSynthesisVoice[]>(() => window.speechSynthesis?.getVoices() ?? []);
    const [box, setBox] = useState({ width: 420, height: 400 });
    const [zoom, setZoom] = useState(100);
    const stageRef = useRef<HTMLDivElement>(null);
    const uploadRef = useRef<HTMLInputElement>(null);
    const fileReadRef = useRef<FileReader | null>(null);
    const [selectedLayer, setSelectedLayer] = useState('subtitle');
    const recordExport = (format: string) => history.record(`${project.title} · ${format}`, project.script, `已导出 ${format}。\n比例：${project.ratio}\n时长约 ${Math.ceil(duration)} 秒\n此为创作方案或字幕，不包含口型驱动视频。`, { project: { ...project, customPhoto: null } }, !project.customPhoto);
    const captions = buildCaptions(project.script, project.rate);
    const caption = captions.find(item => position >= item.start && position < item.end) ?? captions.at(-1);
    const actor = actors.find(item => item.id === project.actorId) ?? actors[0];
    const photo = project.actorId === 'custom' ? project.customPhoto ?? actor.image : actor.image;
    const [rw, rh] = project.ratio.split(':').map(Number);
    const frameWidth = Math.max(80, Math.min(box.width - 40, (box.height - 32) * rw / rh)) * zoom / 100;
    useEffect(() => {
        const observer = new ResizeObserver(entries => {
            const rect = entries[0].contentRect; setBox({ width: rect.width, height: rect.height });
        });
        if (stageRef.current) observer.observe(stageRef.current);
        return () => observer.disconnect();
    }, [fullScreen]);
    useEffect(() => {
        const read = () => setVoices(window.speechSynthesis?.getVoices() ?? []);
        window.speechSynthesis?.addEventListener('voiceschanged', read);
        return () => { window.speechSynthesis?.removeEventListener('voiceschanged', read); window.speechSynthesis?.cancel(); fileReadRef.current?.abort(); };
    }, []);
    useEffect(() => {
        const escape = (event: KeyboardEvent) => { if (event.key === 'Escape') setFullScreen(false); };
        window.addEventListener('keydown', escape);
        return () => window.removeEventListener('keydown', escape);
    }, []);
    const setSubtitle = (patch: Partial<typeof project.subtitle>) => update({ subtitle: { ...project.subtitle, ...patch } });
    const readPhoto = (event: ChangeEvent<HTMLInputElement>) => {
        const file = event.target.files?.[0]; event.target.value = '';
        if (!file) return;
        if (!['image/png', 'image/jpeg', 'image/webp'].includes(file.type) || file.size > 5 * 1024 * 1024) { void notice.warning('请选择不超过 5MB 的 PNG、JPG 或 WebP 图片。'); return; }
        fileReadRef.current?.abort();
        const reader = new FileReader(); fileReadRef.current = reader;
        reader.onload = () => update({ customPhoto: String(reader.result), actorId: 'custom' });
        reader.onerror = () => void notice.error('图片读取失败，请重新选择。');
        reader.readAsDataURL(file);
    };
    const previewVoice = () => {
        if (!project.script.trim()) { void notice.warning('请先填写口播文案。'); return; }
        if (!window.speechSynthesis) { void notice.info('当前浏览器不支持系统语音，可以继续预览画面与字幕。'); return; }
        window.speechSynthesis.cancel();
        const speech = new SpeechSynthesisUtterance(project.script);
        speech.lang = 'zh-CN'; speech.rate = project.rate; speech.volume = project.volume;
        speech.voice = voices.find(voice => voice.voiceURI === project.voice) ?? voices.find(voice => voice.lang.startsWith('zh')) ?? null;
        speech.onerror = event => { if (!['interrupted', 'canceled'].includes(event.error)) void notice.warning('系统语音暂时不可用，请检查浏览器语音服务。'); };
        window.speechSynthesis.speak(speech);
    };
    const exportPlan = () => {
        const error = validateProject(project);
        if (error) { void notice.warning(error); return; }
        setExportOpen(true);
    };
    const create = () => {
        if (submittingRef.current) return;
        try {
            const request = prepareCreation(project);
            submittingRef.current = true;
            setSubmitting(true);
            editor.stop();
            submitCreation(request.title, request.input, request.snapshot);
        } catch (error) {
            submittingRef.current = false;
            setSubmitting(false);
            void notice.warning(error instanceof Error ? error.message : '无法创建会话，请重试。');
        }
    };
    const selectTool = (id: string) => { setTool(id); if (id === 'text') setInspector('text'); if (id === 'audio') setInspector('audio'); };
    const content = <div className={`dh-editor ${fullScreen ? 'is-fullscreen' : ''}`}>
        {holder}
        <header className="dh-topbar">
            <div className="dh-project-name"><input aria-label="作品名称" maxLength={80} value={project.title} onChange={e => update({ title: e.target.value })} /><span>{editor.saveStatus}</span></div>
            <div className="dh-top-actions"><span className="dh-local-label">本地编辑</span><Button className="dh-create-button" type="primary" icon={<SendOutlined />} loading={submitting} onClick={create}>创建数字人</Button><button onClick={() => setFullScreen(value => !value)} aria-label={fullScreen ? '退出专注模式' : '进入专注模式'}>{fullScreen ? <CompressOutlined /> : <ExpandOutlined />}</button><button className="dh-primary" onClick={exportPlan}><DownloadOutlined />导出方案</button></div>
        </header>
        <div className="dh-workspace">
            <nav className="dh-tool-rail" aria-label="创作工具">{tools.map(item => <button key={item.id} aria-pressed={tool === item.id} onClick={() => selectTool(item.id)}>{item.icon}<span>{item.name}</span></button>)}</nav>
            <aside className="dh-library" aria-label="创作素材">
                <h2>{tools.find(item => item.id === tool)?.name}</h2>
                {tool === 'templates' && <><div className="dh-template-categories">{templateCategories.map(item => <button key={item} aria-pressed={category === item} onClick={() => setCategory(item)}>{item}</button>)}</div><div className="dh-template-grid">{templates.filter(item => category === '全部' || item.category === category).map(item => <button key={item.id} onClick={() => replace(templateProject(item.id))} title={`使用模板：${item.name}`}><img src={(actors.find(actor => actor.id === item.actorId) ?? actors[0]).image} alt="" /><span className="dh-template-category">{item.category}</span><strong>{item.name}</strong></button>)}</div><p className="dh-help">选择模板会替换当前画面与文案，可撤销恢复。</p></>}
                {tool === 'actors' && <><p className="dh-help">选择出镜角色，或上传自己的照片。</p><div className="dh-template-grid">{actors.map(item => <button key={item.id} aria-pressed={project.actorId === item.id} onClick={() => update({ actorId: item.id })}><img src={item.image} alt="" /><strong>{item.name}</strong></button>)}</div><button className="dh-upload" onClick={() => uploadRef.current?.click()}><UploadOutlined />上传人物照片</button><label className="dh-field">人物缩放 <span>{project.actorScale}%</span><input type="range" aria-label="人物缩放" min={70} max={140} value={project.actorScale} onChange={e => update({ actorScale: Number(e.target.value) })} /></label></>}
                {tool === 'background' && <><p className="dh-help">保留原场景，或添加纯色画布衬底。照片仍保留原始背景。</p><div className="dh-backgrounds">{['original', '#f5f2ec', '#e7edf7', '#173349', '#e8eee6', '#2d2438'].map(color => <button key={color} aria-label={color === 'original' ? '原始场景' : `背景 ${color}`} aria-pressed={project.background === color} style={{ background: color === 'original' ? undefined : color }} onClick={() => update({ background: color })}>{color === 'original' ? '原图' : ''}</button>)}</div></>}
                {tool === 'text' && <><p className="dh-help">口播文案与字幕在右侧编辑。可添加一个画面标题。</p><label className="dh-field">画面标题<input maxLength={80} placeholder="例如：一分钟了解我们的产品" value={project.headline} onChange={e => update({ headline: e.target.value })} /></label><button className="dh-secondary" onClick={() => { setInspector('subtitle'); setSelectedLayer('subtitle'); }}>调整字幕样式</button></>}
                {tool === 'elements' && <><p className="dh-help">为画面添加标题与字幕图层，点击画面上的文字可选择对应图层。</p><button className="dh-layer" onClick={() => { setSelectedLayer('headline'); update({ headline: project.headline || '把好故事，讲给更多人听' }); setTool('text'); }}>添加画面标题</button><button className="dh-layer" onClick={() => { setSelectedLayer('subtitle'); setSubtitle({ enabled: !project.subtitle.enabled }); }}>{project.subtitle.enabled ? '隐藏字幕图层' : '显示字幕图层'}</button></>}
                {tool === 'assets' && <><p className="dh-help">本地照片用于画面编排，支持 PNG、JPG、WebP，最大 5MB。</p><button className="dh-upload" onClick={() => uploadRef.current?.click()}><UploadOutlined />上传图片素材</button>{project.customPhoto && <button className="dh-template-card" onClick={() => update({ actorId: 'custom' })}><img src={project.customPhoto} alt="已上传的人物素材" /><span>使用已上传照片</span></button>}</>}
                {tool === 'audio' && <><p className="dh-help">使用当前设备的语音服务试听口播。语速、音量和系统语音可在右侧调整。</p><button className="dh-secondary" onClick={previewVoice}><SoundOutlined />试听口播</button><button className="dh-secondary" onClick={() => window.speechSynthesis?.cancel()}>停止试听</button></>}
                <input ref={uploadRef} type="file" accept="image/png,image/jpeg,image/webp" aria-label="上传人物图片" className="dh-hidden" onChange={readPhoto} />
            </aside>
            <main className="dh-stage">
                <div className="dh-stage-toolbar"><label><span className="sr-only">画面比例</span><select aria-label="画面比例" value={project.ratio} onChange={e => update({ ratio: e.target.value as FrameRatio })}><option>9:16</option><option>16:9</option><option>1:1</option></select></label><button aria-label="撤销编辑" disabled={!editor.history.past.length} onClick={editor.undo}><UndoOutlined /></button><button aria-label="重做编辑" disabled={!editor.history.future.length} onClick={editor.redo}><RedoOutlined /></button></div>
                <div ref={stageRef} className="dh-stage-content"><div className="dh-canvas" aria-label="数字人画面预览" style={{ width: frameWidth, height: frameWidth * rh / rw, background: project.background === 'original' ? '#edf0f5' : project.background } as CSSProperties}>
                    <img className={`dh-actor ${project.background !== 'original' ? 'is-inset' : ''}`} src={photo} alt={project.actorId === 'custom' ? '自定义人物' : actor.name} style={{ transform: `scale(${project.actorScale / 100})` }} />
                    {project.headline && <button className={`dh-headline ${selectedLayer === 'headline' ? 'is-selected' : ''}`} onClick={() => { setSelectedLayer('headline'); setTool('text'); }}>{project.headline}</button>}
                    {project.subtitle.enabled && caption && <button className={`dh-subtitle ${selectedLayer === 'subtitle' ? 'is-selected' : ''}`} onClick={() => { setSelectedLayer('subtitle'); setInspector('subtitle'); }} style={{ color: project.subtitle.color, background: project.subtitle.background, fontSize: `${project.subtitle.fontSize / 7.2}cqw`, bottom: `${project.subtitle.bottom}%`, textShadow: project.subtitle.stroke ? '1px 1px 0 #111,-1px -1px 0 #111,1px -1px 0 #111,-1px 1px 0 #111' : 'none' }}>{caption.text}</button>}
                </div></div>
                <div className="dh-stage-status"><span>画面与字幕预览 · 不含口型驱动</span><label>缩放<input aria-label="画布缩放" type="range" min={50} max={100} value={zoom} onChange={e => setZoom(Number(e.target.value))} /><span>{zoom}%</span></label></div>
            </main>
            <aside className="dh-inspector" aria-label="属性设置">
                <div className="dh-inspector-content">
                <div className="dh-inspector-tabs">{[{ id: 'text', label: '口播文案' }, { id: 'subtitle', label: '字幕样式' }, { id: 'audio', label: '音频' }].map(item => <button key={item.id} aria-pressed={inspector === item.id} onClick={() => setInspector(item.id)}>{item.label}</button>)}</div>
                {inspector === 'text' && <><label className="dh-field">口播文案<textarea aria-label="口播文案" maxLength={2000} rows={11} value={project.script} onChange={e => update({ script: e.target.value })} /></label><div className="dh-text-meta"><span>{project.script.length} / 2000</span><span>预计 {Math.ceil(duration)} 秒</span></div><p className="dh-help">字幕会按文案自动分段。时间轴为估算时长，实际配音时长由语音服务决定。</p><button className="dh-secondary" onClick={previewVoice}><SoundOutlined />试听口播</button></>}
                {inspector === 'subtitle' && <><label className="dh-toggle"><span>显示字幕</span><input type="checkbox" checked={project.subtitle.enabled} onChange={e => setSubtitle({ enabled: e.target.checked })} /></label><h3>预设样式</h3><div className="dh-style-grid">{subtitleStyles.map(style => <button key={style.id} aria-label={style.label} title={style.label} aria-pressed={project.subtitle.color === style.color && project.subtitle.background === style.background} style={{ color: style.color, background: style.background === 'transparent' ? '#e4e7eb' : style.background, textShadow: style.stroke ? '1px 1px #222,-1px -1px #222' : 'none' }} onClick={() => setSubtitle(style)}>字</button>)}</div><h3>自定义调整</h3><label className="dh-field">文字颜色<input aria-label="字幕颜色" type="color" value={project.subtitle.color} onChange={e => setSubtitle({ color: e.target.value })} /></label><label className="dh-field">字号 <span>{project.subtitle.fontSize}px</span><input aria-label="字幕字号" type="range" min={24} max={80} value={project.subtitle.fontSize} onChange={e => setSubtitle({ fontSize: Number(e.target.value) })} /></label><label className="dh-field">距底部 <span>{project.subtitle.bottom}%</span><input aria-label="字幕位置" type="range" min={5} max={45} value={project.subtitle.bottom} onChange={e => setSubtitle({ bottom: Number(e.target.value) })} /></label><label className="dh-toggle"><span>文字描边</span><input type="checkbox" checked={project.subtitle.stroke} onChange={e => setSubtitle({ stroke: e.target.checked })} /></label></>}
                {inspector === 'audio' && <><h3>口播配音</h3><label className="dh-field">系统语音<select aria-label="系统语音" value={project.voice} onChange={e => update({ voice: e.target.value })}><option value="">自动选择中文语音</option>{voices.map(voice => <option key={voice.voiceURI} value={voice.voiceURI}>{voice.name} · {voice.lang}</option>)}</select></label><label className="dh-field">语速 <span>{project.rate.toFixed(1)}×</span><input aria-label="口播语速" type="range" min={.5} max={1.5} step={.1} value={project.rate} onChange={e => update({ rate: Number(e.target.value) })} /></label><label className="dh-field">音量 <span>{Math.round(project.volume * 100)}%</span><input aria-label="口播音量" type="range" min={0} max={1} step={.05} value={project.volume} onChange={e => update({ volume: Number(e.target.value) })} /></label><button className="dh-secondary" onClick={previewVoice}><SoundOutlined />试听口播</button><button className="dh-secondary" onClick={() => window.speechSynthesis?.cancel()}>停止试听</button><p className="dh-help">试听使用设备内置语音，不生成可下载的配音文件。</p></>}
                </div>
                <div className="dh-creation-submit">
                    <div className="dh-creation-summary"><strong>提交创作</strong><span>{project.ratio} · 约 {Math.ceil(duration)} 秒</span></div>
                    <p>将当前人物、口播和画面提交到创作会话，查看方案并继续调整。</p>
                    <Button className="dh-create-button" type="primary" block icon={<SendOutlined />} loading={submitting} onClick={create}>创建数字人</Button>
                    <span className="dh-creation-note">当前生成创作方案，暂不输出口型视频</span>
                </div>
            </aside>
        </div>
        <section className="dh-timeline" aria-label="预览时间轴"><div className="dh-timeline-toolbar"><span>时间轴</span><button onClick={editor.togglePlay} disabled={!duration}>{playing ? <PauseCircleOutlined /> : <PlayCircleOutlined />}{playing ? '暂停预览' : '播放画面'}</button><span>{formatTime(position)} / {formatTime(Math.ceil(duration))}</span></div><input type="range" className="dh-seek" aria-label="播放进度" min={0} max={duration || 1} step={.1} value={position} onChange={e => editor.seek(Number(e.target.value))} /><div className="dh-tracks"><div className="dh-video-track"><UserOutlined /><div className="dh-track-thumbs">{Array.from({ length: 7 }, (_, i) => <img key={i} src={photo} alt="" />)}</div><span>{Math.ceil(duration)}s</span></div><div className="dh-caption-track"><FontSizeOutlined /><span>{project.subtitle.enabled ? `${captions.length} 段字幕 · ${project.script.slice(0, 50) || '请添加文案'}` : '字幕已隐藏'}</span></div></div></section>
        <Modal title="导出数字人创作方案" open={exportOpen} onCancel={() => setExportOpen(false)} footer={null} width={520}>
            <p className="dh-export-description">包含角色、画幅、口播稿、字幕样式和音频设置。可将方案交给后端渲染服务生成数字人视频；当前未接入视频生成服务。</p>
            <div className="dh-export-actions"><button className="dh-primary" onClick={() => { downloadText(`${project.title}.json`, JSON.stringify(project, null, 2), 'application/json'); recordExport('创作方案'); }}><DownloadOutlined />下载创作方案</button><button className="dh-secondary" onClick={() => { downloadText(`${project.title}.srt`, exportSrt(project)); recordExport('SRT 字幕'); }}>下载 SRT 字幕</button></div>
        </Modal>
    </div>;
    return fullScreen ? createPortal(content, document.body) : content;
}
