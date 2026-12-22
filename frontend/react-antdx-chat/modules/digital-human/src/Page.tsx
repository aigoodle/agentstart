import { originalVideo } from './video-export';
import { useCreationConversation } from '@agentstart/sdk/conversation-execution';
import { editorInvocations, useConversations } from '@agentstart/sdk/conversations';
import { createMessageData } from '@agentstart/sdk/submission';
import { useInvocation } from '@agentstart/client/useInvocation';
import { InvocationControls } from '@agentstart/ui/InvocationControls';
import { useModuleHistory, useOperationHistory } from '@agentstart/sdk/operation-history';
import { useEffect, useId, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import ProjectFrame from './ProjectFrame';
import { AppstoreOutlined, UserOutlined, CustomerServiceOutlined, PictureOutlined, FontSizeOutlined, BuildOutlined, FolderOpenOutlined,
    HistoryOutlined, UndoOutlined, RedoOutlined, DownloadOutlined, PlayCircleOutlined, PauseCircleOutlined, ExpandOutlined, CompressOutlined, SoundOutlined, SendOutlined } from '@ant-design/icons';
import { Button, Modal, message } from 'antd';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { downloadText } from '@agentstart/sdk/download';
import { actors, templates, templateCategories } from './catalog';
import { timedCaptions, aiStyle, directionLimit, exportSrt, subtitleStyles, validateProject, prepareCreation, restoreProject, scriptTakes, speakers, speakerGroups, speakerName, generationSeconds } from './model';
import type { FrameRatio } from './model';
import { templateProject, useEditor } from './useEditor';
import { useArtifactUrl } from '@agentstart/client/useArtifactUrl';
import { MaterialLibrary } from './MaterialLibrary';
import SpeakerPicker from './SpeakerPicker';
import { portraitSource, saveMaterial, uploadPortrait } from './materials';
import './editor.css';
import './materials.css';

const tools = [
    { id: 'templates', name: '模板', icon: <AppstoreOutlined /> }, { id: 'actors', name: '数字人', icon: <UserOutlined /> },
    { id: 'audio', name: '音频', icon: <CustomerServiceOutlined /> }, { id: 'background', name: '背景', icon: <PictureOutlined /> },
    { id: 'text', name: '文本', icon: <FontSizeOutlined /> }, { id: 'elements', name: '元素', icon: <BuildOutlined /> },
    { id: 'assets', name: '素材', icon: <FolderOpenOutlined /> },
];
const formatTime = (seconds: number) => `${String(Math.floor(seconds / 60)).padStart(2, '0')}:${String(Math.floor(seconds % 60)).padStart(2, '0')}`;

export default function DigitalHumanPage() {
    const { location, navigate } = useWorkspaceNavigation();
    const [historyOpen, setHistoryOpen] = useState(false);
    const sessions = useOperationHistory().records.filter(item => item.moduleId === 'digital-human' && item.conversation);
    const labels = { running: '生成中', failed: '生成失败', completed: '已完成', cancelled: '停止等待', interrupted: '连接已中断' };
    const history = useModuleHistory('digital-human', 'digital-human');
    const extension = useConversations().find(item => item.key === 'digital-human:creation');
    const [incoming] = useState(() => extension && editorInvocations.get(extension));
    useEffect(() => { if (extension) editorInvocations.delete(extension); }, [extension]);
    const invocation = useInvocation(extension?.invocationTarget?.('digital-human'), history.restored?.id ?? 'editor',
        history.restored?.snapshot?.invocation ?? incoming?.values);
    const submitCreation = useCreationConversation('digital-human', 'digital-human');
    const prior = history.restored?.snapshot;
    const editor = useEditor(location.search.get('preset'), location.search);
    const { project, update, replace, duration, position, playing } = editor;
    const [tool, setTool] = useState('templates');
    const [category, setCategory] = useState('全部');
    const [inspector, setInspector] = useState('text');
    const { voiceGroup, setVoiceGroup, setPendingModel, video } = editor;
    const [fullScreen, setFullScreen] = useState(false);
    const [exportOpen, setExportOpen] = useState(false);
    const [submitting, setSubmitting] = useState(false);
    const submittingRef = useRef(false);
    const [notice, holder] = message.useMessage();
    const [voices, setVoices] = useState<SpeechSynthesisVoice[]>(() => window.speechSynthesis?.getVoices() ?? []);
    const [box, setBox] = useState({ width: 420, height: 400 });
    const [zoom, setZoom] = useState(100);
    const stageRef = useRef<HTMLDivElement>(null);
    const [takeIndex, setTakeIndex] = useState(editor.initialTake);
    const { minSeconds, maxSeconds } = video.limits;
    const takes = useMemo(() => duration > maxSeconds || project.script.length > 200
        ? scriptTakes(project.script, project.speaker, maxSeconds, minSeconds) : [project.script],
    [duration, project.script, project.speaker, maxSeconds, minSeconds]);
    const selected = Math.min(takeIndex, takes.length - 1);
    const take = takes[selected] || '';
    const seconds = generationSeconds({ script: take, speaker: project.speaker }, minSeconds);
    const smart = aiStyle(project.speaker);
    const directionHelpId = useId();
    const localAvatar = video.model?.provider === 'local-avatar';
    const flash = localAvatar && video.model?.name === 'echomimic-v3-flash';
    const directionHelp = flash ? '可描述眼神、表情和动作。EchoMimic 按音轨生成口型，提示词不会被朗读。'
        : !localAvatar ? '可描述表情、动作和镜头。提示词不会写入台词或字幕。'
        : smart ? '本机 AI 配音仅识别部分声音提示，无法指定动作或运镜。'
        : '本机指定音色模式下，提示词随方案保存，不影响成片。';
    const speechHelp = smart ? 'AI 根据语意调整语气、语速和停顿。' : '指定音色按常速配音。';
    const [selectedLayer, setSelectedLayer] = useState('subtitle');
    const recordExport = (format: string) => history.record(`${project.title} · ${format}`, project.script, `已导出 ${format}。\n比例：${project.ratio}\n时长约 ${Math.ceil(duration)} 秒\n此为创作方案或字幕，不包含口型驱动视频。`, { project: { ...project, customPhoto: null } }, !project.customPhoto);
    const captions = timedCaptions(project, duration);
    const caption = captions.find(item => position >= item.start && position < item.end) ?? captions.at(-1);
    const actor = actors.find(item => item.id === project.actorId) ?? actors[0];
    const custom = project.actorId === 'custom';
    const portrait = useArtifactUrl(custom && project.portraitId ? portraitSource(project.portraitId) : undefined);
    const photo = custom ? portrait.url ?? project.customPhoto ?? undefined : actor.image;
    const actorName = custom ? project.portraitName || '自定义人物' : actor.name;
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
        return () => { window.speechSynthesis?.removeEventListener('voiceschanged', read); window.speechSynthesis?.cancel(); };
    }, []);
    useEffect(() => {
        const escape = (event: KeyboardEvent) => { if (event.key === 'Escape' && voiceGroup === null) setFullScreen(false); };
        window.addEventListener('keydown', escape);
        return () => window.removeEventListener('keydown', escape);
    }, [voiceGroup]);
    const setSubtitle = (patch: Partial<typeof project.subtitle>) => update({ subtitle: { ...project.subtitle, ...patch } });
    const openVoices = (group = '') => { editor.stop(); setVoiceGroup(group); };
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
    const create = async () => {
        if (submittingRef.current) return;
        try {
            const error = invocation.validate() || validateProject(project);
            if (error) throw new Error(error);
            if (video.issue) { openVoices(); throw new Error(video.issue); }
            submittingRef.current = true;
            setSubmitting(true);
            editor.stop();
            let current = project;
            if (custom && project.customPhoto && !project.portraitId) {
                const blob = await (await fetch(project.customPhoto)).blob();
                const file = await uploadPortrait(new File([blob], '我的人物.' + blob.type.split('/')[1], { type: blob.type }));
                await saveMaterial({ artifactId: file.artifactId, name: '我的人物' });
                current = { ...project, customPhoto: null, portraitId: file.artifactId, portraitName: '我的人物' };
                replace(current);
            }
            const request = prepareCreation({ ...current, script: take });
            const configured = invocation.submission();
            editor.save(current);
            submitCreation(request.title, request.input, takes.length > 1
                ? { ...request.snapshot, fullScript: current.script, takeIndex: selected }
                : request.snapshot, configured ? createMessageData({ businessId: 'digital-human:creation', ...configured }) : undefined);
        } catch (error) {
            submittingRef.current = false;
            setSubmitting(false);
            void notice.warning(error instanceof Error ? error.message : '无法创建会话，请重试。');
        }
    };
    const updateCaptions = () => {
        if (!prior) return;
        try {
            const source = restoreProject(prior.project);
            submitCreation(project.title, '仅更新原片的标题和字幕', { ...prior, captionOnly: true,
                project: { ...source, subtitle: project.subtitle, headline: project.headline } });
        } catch (error) {
            void notice.warning(error instanceof Error ? error.message : '无法更新字幕。');
        }
    };
    const selectTool = (id: string) => { setTool(id); if (id === 'text') setInspector('text'); if (id === 'audio') setInspector('audio'); };
    const content = <div className={`dh-editor ${fullScreen ? 'is-fullscreen' : ''}`}>
        {holder}
        <header className="dh-topbar">
            <div className="dh-project-name"><input aria-label="作品名称" maxLength={80} value={project.title} onChange={e => update({ title: e.target.value })} /><span>{editor.saveStatus}</span></div>
            <div className="dh-top-actions"><button className="dh-jobs" aria-label="生成记录" onClick={() => setHistoryOpen(true)}><HistoryOutlined /><span>生成记录</span></button><Button className="dh-create-button" type="primary" icon={<SendOutlined />} loading={submitting} onClick={create}>{takes.length > 1 ? `生成第 ${selected + 1} 段` : '生成视频'}</Button><button onClick={() => setFullScreen(value => !value)} aria-label={fullScreen ? '退出专注模式' : '进入专注模式'}>{fullScreen ? <CompressOutlined /> : <ExpandOutlined />}</button><button className="dh-primary" onClick={exportPlan}><DownloadOutlined />导出方案</button></div>
        </header>
        <div className="dh-workspace">
            <nav className="dh-tool-rail" aria-label="创作工具">{tools.map(item => <button key={item.id} aria-label={item.name} aria-pressed={tool === item.id} onClick={() => selectTool(item.id)}>{item.icon}<span>{item.name}</span></button>)}</nav>
            <aside className="dh-library" aria-label="创作素材">
                <h2>{tools.find(item => item.id === tool)?.name}</h2>
                {tool === 'templates' && <><div className="dh-template-categories">{templateCategories.map(item => <button key={item} aria-pressed={category === item} onClick={() => setCategory(item)}>{item}</button>)}</div><div className="dh-template-grid">{templates.filter(item => category === '全部' || item.category === category).map(item => <button key={item.id} onClick={() => { setTakeIndex(0); replace({ ...templateProject(item.id), direction: project.direction, speaker: project.speaker, videoModelId: project.videoModelId }); }} title={`使用模板：${item.name}`}><img src={(actors.find(actor => actor.id === item.actorId) ?? actors[0]).image} alt="" /><span className="dh-template-category">{item.category}</span><strong>{item.name}</strong></button>)}</div><p className="dh-help">选择模板会替换当前画面与文案，可撤销恢复。</p></>}
                {(tool === 'actors' || tool === 'assets') && <>
                    <MaterialLibrary key={tool} actorId={project.actorId} artifactId={project.portraitId}
                        initialTab={tool === 'actors' ? 'system' : 'mine'}
                        onSelect={({ actorId, artifactId, name }) => update({ actorId, customPhoto: null,
                            portraitId: artifactId, portraitName: artifactId ? name : undefined })} />
                    <label className="dh-field">人物缩放 <span>{project.actorScale}%</span><input type="range" aria-label="人物缩放" min={70} max={140} value={project.actorScale} onChange={e => update({ actorScale: Number(e.target.value) })} /></label>
                </>}
                {tool === 'background' && <><p className="dh-help">保留原场景，或添加纯色画布衬底。照片仍保留原始背景。</p><div className="dh-backgrounds">{['original', '#f5f2ec', '#e7edf7', '#173349', '#e8eee6', '#2d2438'].map(color => <button key={color} aria-label={color === 'original' ? '原始场景' : `背景 ${color}`} aria-pressed={project.background === color} style={{ background: color === 'original' ? undefined : color }} onClick={() => update({ background: color })}>{color === 'original' ? '原图' : ''}</button>)}</div></>}
                {tool === 'text' && <><p className="dh-help">口播文案与字幕在右侧编辑。可添加一个画面标题。</p><label className="dh-field">画面标题<input maxLength={80} placeholder="例如：一分钟了解我们的产品" value={project.headline} onChange={e => update({ headline: e.target.value })} /></label><button className="dh-secondary" onClick={() => { setInspector('subtitle'); setSelectedLayer('subtitle'); }}>调整字幕样式</button></>}
                {tool === 'elements' && <><p className="dh-help">为画面添加标题与字幕图层，点击画面上的文字可选择对应图层。</p><button className="dh-layer" onClick={() => { setSelectedLayer('headline'); update({ headline: project.headline || '把好故事，讲给更多人听' }); setTool('text'); }}>添加画面标题</button><button className="dh-layer" onClick={() => { setSelectedLayer('subtitle'); setSubtitle({ enabled: !project.subtitle.enabled }); }}>{project.subtitle.enabled ? '隐藏字幕图层' : '显示字幕图层'}</button></>}
                {tool === 'audio' && <>
                    <div className="dh-voice-menu">
                        <button onClick={() => openVoices()} aria-haspopup="dialog">全部音色<span>{speakers.length}</span></button>
                        {speakerGroups.map(group => <button key={group} onClick={() => openVoices(group)} aria-haspopup="dialog">
                            {group}<span>{speakers.filter(item => item.group === group).length}</span>
                        </button>)}
                    </div>
                    <p className="dh-help">可选择 AI 表达风格，或试听并指定固定音色。</p>
                </>}
            </aside>
            <main className="dh-stage">
                <div className="dh-stage-toolbar"><label><span className="sr-only">画面比例</span><select aria-label="画面比例" value={project.ratio} onChange={e => update({ ratio: e.target.value as FrameRatio })}><option>9:16</option><option>16:9</option><option>1:1</option></select></label><button aria-label="撤销编辑" disabled={!editor.history.past.length} onClick={editor.undo}><UndoOutlined /></button><button aria-label="重做编辑" disabled={!editor.history.future.length} onClick={editor.redo}><RedoOutlined /></button></div>
                <div ref={stageRef} className="dh-stage-content">
                    <ProjectFrame project={project} width={frameWidth} photo={photo} actorName={actorName} error={portrait.error}
                        caption={caption?.text} selected={selectedLayer} onSelect={layer => {
                            setSelectedLayer(layer);
                            if (layer === 'headline') setTool('text');
                            else setInspector('subtitle');
                        }} />
                </div>
                <div className="dh-stage-status"><span>画面预览 · {actorName}</span><label>缩放<input aria-label="画布缩放" type="range" min={50} max={100} value={zoom} onChange={e => setZoom(Number(e.target.value))} /><span>{zoom}%</span></label></div>
            </main>
            <aside className="dh-inspector" aria-label="属性设置">
                <div className="dh-inspector-content">
                <InvocationControls form={invocation} editor disabled={submitting} />
                <div className="dh-inspector-tabs">{[{ id: 'text', label: '文案与提示词' }, { id: 'subtitle', label: '字幕样式' }, { id: 'audio', label: '音频' }].map(item => <button key={item.id} aria-pressed={inspector === item.id} onClick={() => setInspector(item.id)}>{item.label}</button>)}</div>
                {inspector === 'text' && <div className="dh-writing">
                    <label className="dh-field">口播文案<span>{project.script.length} / 2000</span>
                        <textarea className="dh-script" aria-label="口播文案" maxLength={2000} rows={4} value={project.script}
                            placeholder="输入数字人要说的话"
                            onChange={e => { setTakeIndex(0); update({ script: e.target.value }); }} />
                    </label>
                    <div className="dh-text-meta">
                        <span>预计 {duration} 秒 · 每段 {minSeconds}–{maxSeconds} 秒</span>
                        <button type="button" onClick={previewVoice}><SoundOutlined />本机试读</button>
                    </div>
                    <label className="dh-field">表演提示词（选填）<span>{project.direction.length} / {directionLimit}</span>
                        <textarea aria-label="表演提示词" aria-describedby={directionHelpId} maxLength={directionLimit} rows={2}
                            placeholder={localAvatar && !flash && smart ? '柔和有温度，关键词放慢。' : '开场看向镜头微笑，讲到重点时轻轻点头。'}
                            value={project.direction} onChange={e => update({ direction: e.target.value })} />
                    </label>
                    <p className="dh-help" id={directionHelpId}>{directionHelp}</p>
                </div>}
                {inspector === 'subtitle' && <><label className="dh-toggle"><span>显示字幕</span><input type="checkbox" checked={project.subtitle.enabled} onChange={e => setSubtitle({ enabled: e.target.checked })} /></label><h3>预设样式</h3><div className="dh-style-grid">{subtitleStyles.map(style => <button key={style.id} aria-label={style.label} title={style.label} aria-pressed={project.subtitle.color === style.color && project.subtitle.background === style.background} style={{ color: style.color, background: style.background === 'transparent' ? '#e4e7eb' : style.background, textShadow: style.stroke ? '1px 1px #222,-1px -1px #222' : 'none' }} onClick={() => setSubtitle(style)}>字</button>)}</div><h3>自定义调整</h3><label className="dh-field">文字颜色<input aria-label="字幕颜色" type="color" value={project.subtitle.color} onChange={e => setSubtitle({ color: e.target.value })} /></label><label className="dh-field">字号 <span>{project.subtitle.fontSize}px</span><input aria-label="字幕字号" type="range" min={24} max={80} value={project.subtitle.fontSize} onChange={e => setSubtitle({ fontSize: Number(e.target.value) })} /></label><label className="dh-field">距底部 <span>{project.subtitle.bottom}%</span><input aria-label="字幕位置" type="range" min={5} max={45} value={project.subtitle.bottom} onChange={e => setSubtitle({ bottom: Number(e.target.value) })} /></label><label className="dh-toggle"><span>文字描边</span><input type="checkbox" checked={project.subtitle.stroke} onChange={e => setSubtitle({ stroke: e.target.checked })} /></label></>}
                {inspector === 'subtitle' && originalVideo(prior) && <>
                    <Button block onClick={updateCaptions} disabled={submitting}>仅更新原片的标题和字幕</Button>
                    <p className="dh-help">保留原口播和画面，不重新生成视频。</p>
                </>}
                {inspector === 'audio' && <><div className="dh-field">视频配音
                    <button className="dh-voice-trigger" aria-label="视频配音" aria-haspopup="dialog" onClick={() => openVoices()}>
                        <SoundOutlined />{speakerName(project.speaker)}<span>模型与配音</span>
                    </button></div>
                    <p className="dh-help">{speechHelp}</p>
                    <details className="dh-local-speech"><summary>本机试读设置 · 仅供校稿</summary>
                    <label className="dh-field">本机试听音色<select aria-label="系统语音" value={project.voice} onChange={e => update({ voice: e.target.value })}><option value="">自动选择中文语音</option>{voices.map(voice => <option key={voice.voiceURI} value={voice.voiceURI}>{voice.name} · {voice.lang}</option>)}</select></label><label className="dh-field">试听语速 <span>{project.rate.toFixed(1)}×</span><input aria-label="本机试听语速" type="range" min={.5} max={1.5} step={.1} value={project.rate} onChange={e => update({ rate: Number(e.target.value) })} /></label><label className="dh-field">试听音量 <span>{Math.round(project.volume * 100)}%</span><input aria-label="本机试听音量" type="range" min={0} max={1} step={.05} value={project.volume} onChange={e => update({ volume: Number(e.target.value) })} /></label><button className="dh-secondary" onClick={previewVoice}><SoundOutlined />本机试读</button><button className="dh-secondary" onClick={() => window.speechSynthesis?.cancel()}>停止试听</button><p className="dh-help">本机语音、语速和音量仅用于试读，不影响成片。</p></details></>}
                </div>
                <div className="dh-creation-submit">
                    <div className="dh-creation-summary"><strong>视频配音</strong><span>{project.ratio} · 约 {seconds} 秒</span></div>
                    <button className="dh-speaker" aria-haspopup="dialog" onClick={() => openVoices()}>
                        <SoundOutlined />{speakerName(project.speaker)}<span>模型与配音</span>
                    </button>
                    <p role="status">{video.issue || video.model?.name || '跟随流程配置'}</p>
                    {takes.length > 1 && <label className="dh-take">选择本次生成的片段
                        <select value={selected} onChange={e => setTakeIndex(Number(e.target.value))}>
                            {takes.map((part, index) => <option key={index} value={index}>{index + 1}/{takes.length} {part}</option>)}
                        </select><span>{take}</span>
                    </label>}
                    <p>{custom ? '请确认拥有肖像使用授权。' : ''}{smart ? 'AI 配音请核对成片。' : '按所选音色合成口播。'}生成按用量计费。{seconds < minSeconds && '配音过短，建议增加文案。'}</p>
                    <Button className="dh-create-button" type="primary" block icon={<SendOutlined />} loading={submitting} onClick={create}>{takes.length > 1 ? `生成第 ${selected + 1} 段` : '生成视频'}</Button>
                    <span className="dh-creation-note">标题和字幕自动合成，时间按原片时长估算，请核对。</span>
                </div>
            </aside>
        </div>
        <section className="dh-timeline" aria-label="预览时间轴"><div className="dh-timeline-toolbar"><span>时间轴</span><button onClick={editor.togglePlay} disabled={!duration}>{playing ? <PauseCircleOutlined /> : <PlayCircleOutlined />}{playing ? '暂停预览' : '播放画面'}</button><span>{formatTime(position)} / {formatTime(Math.ceil(duration))}</span></div><input type="range" className="dh-seek" aria-label="播放进度" min={0} max={duration || 1} step={.1} value={position} onChange={e => editor.seek(Number(e.target.value))} /><div className="dh-tracks"><div className="dh-video-track"><UserOutlined /><div className="dh-track-thumbs">{Array.from({ length: 7 }, (_, i) => <img key={i} src={photo} alt="" />)}</div><span>{Math.ceil(duration)}s</span></div><div className="dh-caption-track"><FontSizeOutlined /><span>{project.subtitle.enabled ? `${captions.length} 段字幕 · ${project.script.slice(0, 50) || '请添加文案'}` : '字幕已隐藏'}</span></div></div></section>
        <SpeakerPicker value={project.speaker} group={voiceGroup} video={video} originalId={project.videoModelId}
            onModel={setPendingModel} onClose={() => { setVoiceGroup(null); setPendingModel(undefined); }}
            onSelect={speaker => { setTakeIndex(0); update({ speaker, videoModelId: video.id || undefined }); }} />
        <Modal title="数字人生成记录" open={historyOpen} onCancel={() => setHistoryOpen(false)} footer={null}>
            <p className="dh-help">仅显示此浏览器的创作会话。停止等待或断开连接后，后台可能仍在生成，请先到成果库确认。</p>
            <div className="dh-session-list">
                {sessions.map(item => <button key={item.id} onClick={() => { editor.save(project); navigate('conversation', { record: item.id }); }}>
                    <strong>{item.title}</strong><span>{item.progress || labels[item.status]}</span>
                    <small>{new Date(item.updatedAt).toLocaleString('zh-CN')}</small>
                </button>)}
                {!sessions.length && <p>提交第一段口播后，可在这里查看进度和成片。</p>}
            </div>
            <Button onClick={() => { editor.save(project); navigate('artifacts'); }}>查看成果库</Button>
        </Modal>
        <Modal title="导出数字人创作方案"  open={exportOpen} onCancel={() => setExportOpen(false)} footer={null} width={520}>
            <p className="dh-export-description">包含角色、画幅、口播稿、表演提示词、字幕样式和音频设置。素材以资源编号引用，SRT 时间按文案长度估算。</p>
            <div className="dh-export-actions"><button className="dh-primary" onClick={() => { downloadText(`${project.title}.json`, JSON.stringify(project, null, 2), 'application/json'); recordExport('创作方案'); }}><DownloadOutlined />下载创作方案</button><button className="dh-secondary" onClick={() => { downloadText(`${project.title}.srt`, exportSrt(project, duration)); recordExport('SRT 字幕'); }}>下载 SRT 字幕</button></div>
        </Modal>
    </div>;
    return fullScreen ? createPortal(content, document.body) : content;
}
