import { useEffect, useRef, useState } from 'react';
import { Button } from 'antd';
import { HistoryOutlined, PictureOutlined, VideoCameraOutlined } from '@ant-design/icons';
import { cancelConversation, submitConversation, useCreationConversation } from '@agentstart/sdk/conversation-execution';
import { editorInvocations, useConversations } from '@agentstart/sdk/conversations';
import { createMessageData } from '@agentstart/sdk/submission';
import { useInvocation } from '@agentstart/client/useInvocation';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { useModuleHistory, useOperationHistory } from '@agentstart/sdk/operation-history';
import { buildStudioSnapshot, scenarios, studioGroup, studioGroups, studioTaskType, studioTarget, validateStudioInput, type StudioScenario } from './model';
import {
    addImages, draftsFor, editorDraft, imageReferences, prepareImages, previewFor, promptForUpload,
    resultMedia, sampleFrame, type ImageReference, type StudioDraft,
} from './editor';
import { samplePrompt, type StudioReference } from './references';
import { loadFirstFrame } from './video-generation';
import StudioControls from './StudioControls';
import StudioHistory from './StudioHistory';
import { InspirationGallery, StudioPreview } from './StudioPreview';
import './studio.css';

export default function StudioPage() {
    const { location } = useWorkspaceNavigation();
    const scenario = scenarios.find(item => item.path === location.path) ?? scenarios[0];
    return <Editor key={`${scenario.id}?${location.search}`} scenario={scenario} />;
}

interface Selection {
    draft: StudioDraft;
    active: number;
    showResult: boolean;
}
interface EditState extends Selection {
    previous?: Selection;
    error: string;
}

function Editor({ scenario }: { scenario: StudioScenario }) {
    const { location, navigate } = useWorkspaceNavigation();
    const { restored } = useModuleHistory('studio', scenario.id);
    const { records } = useOperationHistory();
    const workspace = useConversations();
    const extension = workspace.find(item => item.moduleId === 'studio' && item.pageIds.includes(scenario.id));
    const [incomingOptions] = useState(() => extension && editorInvocations.get(extension));
    useEffect(() => { if (extension) editorInvocations.delete(extension); }, [extension]);
    const [drafts] = useState(() => draftsFor(workspace));
    const [edit, setEdit] = useState<EditState>(() => {
        const saved = drafts.scenes.get(scenario.id);
        const incoming = drafts.incoming.get(scenario.id);
        const draft = restored?.snapshot ? editorDraft(scenario, restored.snapshot)
            : location.search.size ? editorDraft(scenario, Object.fromEntries(location.search))
            : incoming ?? saved ?? editorDraft(scenario);
        const previous = !restored && saved && saved !== draft ? { draft: saved, active: 0, showResult: true } : undefined;
        return { draft, previous, active: 0, showResult: true, error: '' };
    });
    const { draft, showResult, active, previous, error } = edit;
    const [historyOpen, setHistoryOpen] = useState(false);
    const [upload, setUpload] = useState('');
    const [dragging, setDragging] = useState(false);
    const controller = useRef<AbortController | null>(null);
    const top = useRef<HTMLDivElement>(null);
    useEffect(() => () => controller.current?.abort(), []);

    const group = studioGroup(scenario.mode);
    useEffect(() => {
        if (restored) return;
        drafts.incoming.delete(scenario.id);
        drafts.last.set(group, scenario.id);
        drafts.scenes.set(scenario.id, draft);
    }, [drafts, draft, group, restored, scenario.id]);

    const images = imageReferences(draft, scenario);
    const imageVideo = studioTaskType(scenario.mode) === 'video' && images.length > 0;
    const pageId = imageVideo ? 'studio-image-video' : scenario.id;
    const invocation = useInvocation(studioTarget(pageId), pageId, restored?.snapshot?.invocation
        ?? (incomingOptions?.pageId === pageId ? incomingOptions.values : undefined));
    const firstFrame = useInvocation(imageVideo && images.length > 1 ? studioTarget('studio') : undefined, 'compose-frame');
    const submit = useCreationConversation('studio', pageId);
    const composition = records.find(record => record.id === draft.compositionId && record.pageId === 'studio');
    const composing = composition?.status === 'running';
    const busy = composing ? '正在合成首帧' : upload;
    const composed = composition?.status === 'completed' ? resultMedia(composition) : undefined;
    const frameId = composed?.artifactId;
    const compositionError = composition && !composing && !frameId && composition.status !== 'cancelled'
        ? composition.events.at(-1)?.text || '未能合成首帧，请调整描述后重试。' : '';
    const result = composed ?? resultMedia(restored);
    const showingResult = !!result && showResult;
    const media = showingResult && composed
        ? { name: '合成首帧', kind: '视频首帧', url: composed.url, frameId }
        : previewFor(scenario, draft, showingResult ? result : undefined, active);
    const canUseFrame = group === 'image' && (!showingResult || !!media.frameId);

    function setError(error: string) {
        setEdit(current => ({ ...current, error }));
    }

    function change(patch: Partial<StudioDraft>, view: Partial<Pick<Selection, 'active' | 'showResult'>> = {}) {
        setEdit(current => ({ ...current, ...view, draft: { ...current.draft, ...patch }, error: '', previous: undefined }));
    }

    function replace(next: StudioDraft) {
        if (busy) return;
        setEdit({ draft: { ...next, compositionId: undefined }, previous: { draft, showResult, active },
            active: 0, showResult: false, error: '' });
    }

    function chooseSample(sample: StudioReference) {
        replace({
            ...draft, sample, style: sample.style, ratio: sample.ratio, prompt: samplePrompt(sample, scenario.mode),
            reference: scenario.mode === 'image-video' && !draft.images.length ? sampleFrame(sample) : draft.reference,
        });
    }

    function updateImages(next: ImageReference[], index: number) {
        change({ images: next, reference: undefined, compositionId: undefined }, { active: index, showResult: false });
    }

    function addFiles(files: File[], replaceAt?: number) {
        if (busy || !files.length) return;
        // A drop and a paste can arrive before React has rendered the preceding selection.
        setEdit(current => {
            const { draft } = current;
            try {
                const existing = draft.reference && !draft.reference.artifactId ? [] : imageReferences(draft, scenario);
                const images = addImages(existing, files, replaceAt);
                const defaults = !existing.length && !draft.stylePicked && draft.style === '奇幻插画';
                return {
                    draft: { ...draft, images, reference: undefined, compositionId: undefined,
                        prompt: promptForUpload(scenario, draft), style: defaults ? '商业摄影' : draft.style },
                    active: replaceAt ?? existing.length, showResult: false, error: '',
                };
            } catch (reason) {
                return { ...current, error: reason instanceof Error ? reason.message : '添加图片失败。' };
            }
        });
    }

    function startVideo(all = false) {
        const selected = draft.images[active] ?? draft.images[0];
        if (selected && !showingResult) {
            const target = scenarios.find(item => item.mode === 'image-video');
            if (!target) return;
            const video = editorDraft(target, { ratio: draft.ratio, style: draft.style });
            drafts.incoming.set(target.id, {
                ...video, prompt: promptForUpload(target, video),
                reference: undefined, images: all ? draft.images : [selected],
            });
            navigate(target.id);
            return;
        }
        navigate('studio-image-video', {
            ...(media.frameId ? { firstFrameId: media.frameId } : { sampleId: draft.sample.id }),
            ratio: draft.ratio, style: draft.style,
        });
    }

    async function generate(recompose = false) {
        if (busy || controller.current) return;
        if (frameId && !showingResult && !recompose) {
            setEdit(current => ({ ...current, showResult: true }));
            return;
        }
        const { prompt, ratio, style, duration, sample, reference } = draft;
        const warning = validateStudioInput(scenario.mode, prompt, !!reference || !!images.length);
        if (warning) { setError(warning); return; }
        const useComposite = imageVideo && !!frameId && !recompose;
        const composingFrame = imageVideo && images.length > 1 && !useComposite;
        const selectedForm = composingFrame ? firstFrame : invocation;
        const issue = selectedForm.validate();
        if (issue) { setError(issue); return; }
        const task = new AbortController();
        controller.current = task;
        setError('');
        try {
            const configured = selectedForm.submission();
            const settings = { ratio, style, duration, sampleId: sample.id, invocation: configured?.parameters };
            if (useComposite) setUpload('正在读取首帧');
            const attachments = useComposite
                ? [await loadFirstFrame(frameId, task.signal)]
                : await prepareImages(images, task.signal, index => setUpload(`正在准备图片 ${index}/${images.length}`));
            task.signal.throwIfAborted();
            const referenceRoles = images.map(image => image.role);
            const data = configured ? createMessageData({ businessId: 'studio:creation', ...configured, attachments }) : undefined;
            if (composingFrame) {
                // The video workflow accepts one opening frame. Make the still a separate,
                // cancellable image task and wait for the user to approve it in this editor.
                const extension = workspace.find(item => item.moduleId === 'studio' && item.pageIds.includes('studio'));
                if (!extension) throw new Error('未找到首帧生成应用。');
                const input = `请只生成一张静态开场画面，作为以下短片的首帧。将参考图融入同一场景，避免拼贴和分镜排版。\n${prompt.trim()}`;
                const id = submitConversation(extension, {
                    pageId: 'studio', title: `合成首帧 · ${prompt.trim().slice(0, 24)}`, input, data,
                    snapshot: buildStudioSnapshot('studio', input, { ...settings, attachments, referenceRoles, imageSettingsExplicit: true }),
                });
                change({
                    compositionId: id,
                    images: images.map((image, index) => ({ ...image, artifactId: attachments[index].artifactId })),
                }, { showResult: true });
                return;
            }
            const label = imageVideo ? '图生视频' : scenario.label;
            submit(`${label} · ${prompt.trim().slice(0, 24)}`, prompt.trim(), buildStudioSnapshot(pageId, prompt, {
                ...settings, attachments, referenceRoles, imageSettingsExplicit: group === 'image',
            }), data);
            if (!restored) drafts.scenes.delete(scenario.id);
        } catch (reason) {
            if (!task.signal.aborted) setError(reason instanceof Error ? reason.message : '无法创建会话。');
        } finally {
            controller.current = null;
            setUpload('');
        }
    }

    const acceptsImages = !!studioTaskType(scenario.mode);
    return <div className="studio-workspace" ref={top}
        onDragOver={event => {
            if (!acceptsImages || !event.dataTransfer.types.includes('Files')) return;
            event.preventDefault();
            if (!busy) setDragging(true);
        }}
        onDragLeave={event => {
            if (!(event.relatedTarget instanceof Node) || !event.currentTarget.contains(event.relatedTarget)) setDragging(false);
        }}
        onDrop={event => {
            if (!acceptsImages) return;
            event.preventDefault();
            setDragging(false);
            addFiles(Array.from(event.dataTransfer.files));
        }}>
        <header className="studio-header">
            <h1>创作工作室</h1>
            <nav aria-label="创作类型">
                {studioGroups.map(item => <button key={item.id} type="button" aria-current={group === item.id ? 'page' : undefined}
                    disabled={!!busy} onClick={() => { if (group !== item.id) navigate(drafts.last.get(item.id) ?? item.pageId); }}>
                    {item.id === 'image' ? <PictureOutlined aria-hidden /> : <VideoCameraOutlined aria-hidden />}{item.label}
                </button>)}
            </nav>
            <Button icon={<HistoryOutlined aria-hidden />} onClick={() => setHistoryOpen(true)}>创作记录</Button>
        </header>
        <div className={`studio-desk${dragging ? ' is-dragging' : ''}`}>
            <StudioPreview draft={draft} media={media} showingResult={showingResult}
                onToggleResult={result ? () => setEdit(current => ({ ...current, showResult: !current.showResult })) : undefined}
                onUseFrame={canUseFrame && !busy ? startVideo : undefined} />
            <StudioControls draft={draft} scenario={scenario} invocation={invocation} firstFrame={firstFrame} error={error || compositionError} onChange={patch => {
                if ('reference' in patch || 'ratio' in patch || 'style' in patch) {
                    change({ ...patch, ...('style' in patch ? { stylePicked: true } : {}), compositionId: undefined }, { showResult: false });
                } else change(patch);
            }} onSelect={chooseSample} onError={setError} onReset={() => {
                invocation.reset();
                firstFrame.reset();
                replace(editorDraft(scenario));
            }}
                onUndo={previous ? () => setEdit({ ...previous, error: '' }) : undefined}
                onScene={id => { if (id !== scenario.id) navigate(id); }}
                active={showingResult ? -1 : active} onPreview={index => setEdit(current => ({ ...current, active: index, showResult: false }))}
                onAdd={addFiles} onImages={updateImages} composed={!!frameId} onRecompose={() => generate(true)}
                busy={busy} onGenerate={() => generate()} onCancel={() => composing ? cancelConversation(composition.id) : controller.current?.abort()} />
            <InspirationGallery disabled={!!busy}
                selected={showingResult || draft.images.length || draft.reference?.file || draft.reference?.artifactId || !media.url ? undefined : draft.sample.id}
                onSelect={item => { chooseSample(item); top.current?.scrollIntoView({ block: 'start' }); }} />
        </div>
        {historyOpen && <StudioHistory onClose={() => setHistoryOpen(false)} />}
    </div>;
}
