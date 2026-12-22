import { useRef, type ComponentRef } from 'react';
import {
    CheckOutlined, ClearOutlined, CloseOutlined, CopyOutlined, DownOutlined, LoadingOutlined,
    ReloadOutlined, RetweetOutlined, UndoOutlined, UploadOutlined,
} from '@ant-design/icons';
import { Alert, Button, Dropdown, Input, message, Segmented, Tooltip, Upload } from 'antd';
import { scenarios, studioDurations, studioGroup, studioRatios, studioTaskType, visualStyles, type StudioScenario } from './model';
import { referenceError } from './reference-upload';
import { styleCovers, studioReferences, visualFilter, type StudioReference } from './references';
import { editorDraft, imageReferences, sampleFrame, type StudioDraft, type ImageReference } from './editor';
import ReferenceTray from './ReferenceTray';
import type { InvocationForm } from '@agentstart/client/useInvocation';
import { InvocationControls } from '@agentstart/ui/InvocationControls';

interface ControlsProps {
    invocation: InvocationForm;
    firstFrame: InvocationForm;
    scenario: StudioScenario;
    draft: StudioDraft;
    onChange: (next: Partial<StudioDraft>) => void;
    onScene: (id: string) => void;
    onSelect: (sample: StudioReference) => void;
    onUndo?: () => void;
    onReset: () => void;
    onGenerate: () => void;
    onCancel: () => void;
    busy: string;
    active: number;
    onPreview: (index: number) => void;
    onAdd: (files: File[], replaceAt?: number) => void;
    onImages: (images: ImageReference[], index: number) => void;
    composed: boolean;
    onRecompose: () => void;
    error: string;
    onError: (message: string) => void;
}

export default function StudioControls({
    scenario, draft, onChange, onScene, onSelect, onUndo, onReset, onGenerate, onCancel, busy, error, onError,
    active, onPreview, onAdd, onImages, composed, onRecompose, invocation, firstFrame,
}: ControlsProps) {
    const [notice, holder] = message.useMessage();
    const promptRef = useRef<ComponentRef<typeof Input.TextArea>>(null);
    const { mode } = scenario;
    const { prompt, ratio, duration, style, reference } = draft;
    const image = mode === 'image';
    const remix = mode === 'remix';
    const images = imageReferences(draft, scenario);
    const frame = !image && images.length === 1;
    const multi = !image && images.length > 1;
    const uploading = !!busy;
    const demo = !studioTaskType(mode);
    const modes = scenarios.filter(item => studioGroup(item.mode) === studioGroup(mode));
    const label = demo ? '查看演示样片' : image ? '生成图片' : multi && !composed ? '合成首帧'
        : composed && active !== -1 ? '查看合成首帧' : '生成视频';
    const sceneLabel = multi ? '多图生成视频' : frame ? '图生视频'
        : images.length && scenario.id === 'studio' ? '参考图创作' : scenario.label;

    async function copyPrompt() {
        try {
            await navigator.clipboard.writeText(prompt);
            notice.success('已复制描述');
        } catch {
            promptRef.current?.focus({ cursor: 'all' });
            notice.info('已选中描述，请手动复制。');
        }
    }

    function chooseClip(file: File) {
        const warning = referenceError(file, true);
        if (warning) onError(warning);
        else onChange({ reference: { name: file.name, file } });
    }

    return <form className="studio-controls" onPaste={event => {
        const files = Array.from(event.clipboardData.files);
        if (uploading || !files.length || mode === 'storyboard') return;
        event.preventDefault();
        if (remix) chooseClip(files[0]);
        else onAdd(files);
    }} onSubmit={event => {
        event.preventDefault();
        if (!prompt.trim()) promptRef.current?.focus();
        onGenerate();
    }}>
        {holder}
        <fieldset disabled={uploading}>
            <div className="studio-mode">
                <Dropdown trigger={['click']} disabled={uploading} menu={{
                    selectable: true, selectedKeys: [scenario.id], onClick: ({ key }) => onScene(key),
                    items: modes.map(item => ({
                        key: item.id,
                        label: <div className="studio-mode-option">
                            <strong>{item.label}{!studioTaskType(item.mode) && '（演示）'}</strong>
                            <span>{item.description}</span>
                        </div>,
                    })),
                }}>
                    <button type="button" aria-label={`切换创作场景：${sceneLabel}`} aria-haspopup="menu">
                        {sceneLabel}<DownOutlined />
                    </button>
                </Dropdown>
                <Tooltip title="恢复场景默认设置"><Button type="text" aria-label="重置创作设置" icon={<ReloadOutlined />} onClick={onReset} /></Tooltip>
            </div>
            {!demo && <ReferenceTray images={images} active={active} video={!image} disabled={uploading}
                replaceSample={!!draft.reference && !draft.reference.artifactId} onAdd={onAdd} onUpdate={onImages} onPreview={onPreview}
                onRestore={mode === 'image-video' && !images.length ? () => onChange({ reference: sampleFrame(draft.sample) }) : undefined} />}
            {remix && <div className="studio-field">
                <div className="studio-field-heading">
                    <span>参考原片</span>
                    {reference
                        ? <Button type="text" size="small" aria-label="移除参考素材" icon={<CloseOutlined />} onClick={() => onChange({ reference: undefined })} />
                        : <Button type="text" size="small" onClick={() => onChange({
                            reference: editorDraft(scenario).reference,
                        })}>使用内置素材</Button>}
                </div>
                <Upload accept="video/*" showUploadList={false} disabled={uploading}
                    beforeUpload={file => { chooseClip(file); return Upload.LIST_IGNORE; }}>
                    <button type="button" className="studio-source" aria-label={`${reference ? '更换' : '上传'}参考视频`}>
                        <UploadOutlined /><span>{reference?.name ?? '上传视频，最大 100 MB'}</span>
                        {reference && <b>更换</b>}
                    </button>
                </Upload>
            </div>}
            <div className="studio-field">
                <div className="studio-field-heading">
                    <label htmlFor="studio-prompt">{image ? '画面描述' : '镜头描述'}</label>
                    <Button type="text" size="small" icon={<RetweetOutlined aria-hidden />} onClick={() =>
                        onSelect(studioReferences[(studioReferences.indexOf(draft.sample) + 1) % studioReferences.length])}>换个灵感</Button>
                </div>
                <div className="studio-prompt">
                    <Input.TextArea ref={promptRef} id="studio-prompt" aria-label="创作提示词" variant="borderless"
                        placeholder={image ? '描述主体、环境、构图和光线…' : '描述主体动作、镜头运动和节奏…'}
                        value={prompt} rows={4} maxLength={2000} disabled={uploading}
                        onChange={event => onChange({ prompt: event.target.value })}
                        onKeyDown={event => {
                            if ((event.ctrlKey || event.metaKey) && event.key === 'Enter' && !event.nativeEvent.isComposing) {
                                event.preventDefault();
                                event.currentTarget.form?.requestSubmit();
                            }
                        }} />
                    <div className="studio-prompt-tools">
                        <Tooltip title="复制描述"><Button size="small" type="text" disabled={!prompt} aria-label="复制描述" icon={<CopyOutlined />} onClick={copyPrompt} /></Tooltip>
                        <Tooltip title="清空描述"><Button size="small" type="text" disabled={!prompt} aria-label="清空描述" icon={<ClearOutlined />}
                            onClick={() => { onChange({ prompt: '' }); promptRef.current?.focus(); }} /></Tooltip>
                        {onUndo && <Button type="text" size="small" icon={<UndoOutlined aria-hidden />} onClick={onUndo}>撤销替换</Button>}
                        <span>{prompt.length} / 2000</span>
                    </div>
                </div>
            </div>
            {multi && !firstFrame.legacy && <div className="studio-field">
                <div className="studio-field-heading">首帧合成参数</div>
                <InvocationControls form={firstFrame} editor disabled={uploading} />
            </div>}
            {!invocation.legacy ? <InvocationControls form={invocation} editor disabled={uploading} /> : <>
            {!frame && <div className="studio-field studio-setting">
                <div className="studio-field-heading">画面比例</div>
                <div className="studio-ratios" role="group" aria-label="创作画幅">
                    {studioRatios.map(value => {
                        const [w, h] = value.split(':').map(Number);
                        return <button key={value} type="button" aria-pressed={ratio === value} onClick={() => onChange({ ratio: value })}>
                            <span style={{ width: 20 * w / Math.max(w, h), height: 20 * h / Math.max(w, h) }} />{value}
                        </button>;
                    })}
                </div>
            </div>}
            <div className="studio-field studio-setting">
                <div className="studio-field-heading">视觉风格</div>
                <div className="studio-styles" role="group" aria-label="视觉风格">
                    {visualStyles.map(value => <button key={value} type="button" aria-label={`选择风格：${value}`}
                        aria-pressed={style === value} onClick={() => onChange({ style: value })}>
                        <span className="studio-thumbnail">
                            <img src={styleCovers[value]} alt="" style={{ filter: visualFilter(value) }} />
                            {style === value && <CheckOutlined />}
                        </span>
                        <span>{value}</span>
                    </button>)}
                </div>
            </div>
            {!image && <div className="studio-duration">
                <span>片段时长</span>
                <Segmented aria-label="片段时长" value={duration} disabled={uploading} onChange={value => onChange({ duration: Number(value) })}
                    options={studioDurations.map(value => ({ label: `${value} 秒`, value }))} />
            </div>}
            <div className="studio-settings-compact">
                {!frame && <CompactSetting name="画面比例" value={ratio} options={studioRatios} disabled={uploading}
                    onChange={value => onChange({ ratio: value })} />}
                <CompactSetting name="视觉风格" value={style} options={visualStyles} disabled={uploading}
                    onChange={value => onChange({ style: value })} />
                {!image && <CompactSetting name="片段时长" value={`${duration} 秒`} options={studioDurations.map(value => `${value} 秒`)}
                    disabled={uploading} onChange={value => onChange({ duration: parseInt(value, 10) })} />}
            </div>
            </>}
        </fieldset>
        {error && <Alert role="alert" type="error" showIcon title={error} />}
        <div className="studio-submit">
            {composed && !uploading && <Button type="text" disabled={!firstFrame.ready} onClick={onRecompose} icon={<ReloadOutlined aria-hidden />}>重新合成</Button>}
            {uploading ? <Button block icon={<LoadingOutlined />} onClick={onCancel}>{busy}，取消</Button>
                : <Button type="primary" htmlType="submit" disabled={multi && !composed ? !firstFrame.ready : !invocation.ready}
                    aria-keyshortcuts="Control+Enter Meta+Enter" title="Ctrl / ⌘ + Enter"
                    icon={<svg width="19" height="19" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">
                        <path d="M10 2C11.5 9 13 10.5 20 12c-7 1.5-8.5 3-10 10C8.5 15 7 13.5 0 12 7 10.5 8.5 9 10 2M20 0c.55 3 1 3.45 4 4-3 .55-3.45 1-4 4-.55-3-1-3.45-4-4 3-.55 3.45-1 4-4M19 16q.5 2.5 3 3-2.5.5-3 3-.5-2.5-3-3 2.5-.5 3-3" />
                    </svg>}>{label}</Button>}
            {(demo || multi || frame) && <p>{demo ? '仅演示内置样片，暂未接入生成模型。' : frame ? '视频画幅跟随首帧原图。'
                : composed ? '已合成首帧，确认画面后再生成视频。' : '先用多张参考图生成一张首帧，再生成视频。'}</p>}
        </div>
    </form>;
}

function CompactSetting<T extends string>({ name, value, options, disabled, onChange }: {
    name: string; value: T; options: readonly T[]; disabled: boolean; onChange: (value: T) => void;
}) {
    return <Dropdown trigger={['click']} disabled={disabled} menu={{
        selectable: true, selectedKeys: [value], items: options.map(item => ({ key: item, label: item })),
        onClick: ({ key }) => onChange(options.find(item => item === key) ?? value),
    }}>
        <button type="button" aria-label={`${name}：${value}`}>{value}<DownOutlined /></button>
    </Dropdown>;
}
