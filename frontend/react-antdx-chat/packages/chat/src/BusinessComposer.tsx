import { createMessageData } from '@agentstart/sdk/submission';
import type { InvocationForm } from '@agentstart/client/useInvocation';
import { InvocationControls } from '@agentstart/ui/InvocationControls';
import { Component, Suspense, useLayoutEffect, useRef, useState } from 'react';
import type { ComponentProps, ReactNode } from 'react';
import { Alert, Image } from 'antd';
import type { AttachmentController, ComposerControls, ComposerExtension } from '@agentstart/sdk/composer';
import ConversationInput from './ConversationInput';
import { createComposerSubmitter } from './composer-submission';
import usePastedImages from './usePastedImages';
import './submission.css';

class ControlsBoundary extends Component<{ children: ReactNode }, { failed: boolean }> {
    state = { failed: false };
    static getDerivedStateFromError() { return { failed: true }; }
    render() { return this.state.failed ? <span role="alert">选项加载失败，请刷新重试</span> : this.props.children; }
}

type InputProps = Omit<ComponentProps<typeof ConversationInput>, 'value' | 'onChange' | 'onSubmit' | 'placeholder' | 'toolbar' | 'context'>;
export interface BusinessComposerProps<TValues> extends InputProps {
    invocation?: InvocationForm;
    extension: ComposerExtension<TValues>;
    draft: string;
    onDraftChange: (draft: string) => void;
    values: TValues;
    onValuesChange: (values: TValues) => void;
    toolbar?: ReactNode | ((state: { disabled: boolean }) => ReactNode);
    context?: ReactNode;
    /** Launchers can retain their prompt after handing off to another page. */
    clearOnSubmit?: boolean;
}

/** Controlled state stays with its session; only submission/UI policy lives here. */
export default function BusinessComposer<TValues>({ extension, draft, onDraftChange, values, onValuesChange,
    toolbar, context, invocation, clearOnSubmit = true, loading, disabled, ...inputProps }: BusinessComposerProps<TValues>) {
    const [pending, setPending] = useState(false);
    const [error, setError] = useState('');
    const [submit] = useState(createComposerSubmitter);
    const attachments = usePastedImages(setError);
    const panel = useRef<AttachmentController>(null);
    const currentDraft = useRef(draft);
    useLayoutEffect(() => { currentDraft.current = draft; }, [draft]);
    const changeDraft = (text: string) => { currentDraft.current = text; onDraftChange(text); };
    const busy = !!loading || pending;
    const controls: ComposerControls<TValues> = {
        draft, setDraft: changeDraft, values, onChange: onValuesChange,
        setValue: (key, value) => onValuesChange({ ...values, [key]: value }),
        disabled: !!disabled || busy,
    };
    const { Toolbar, Context, AttachmentPanel } = extension;
    const send = (text: string) => {
        const effectiveText = text.trim() || (!AttachmentPanel && attachments.images.length ? '请查看附图。' : text);

        return submit({
            text: effectiveText, blocked: !!disabled || !!loading, readDraft: () => currentDraft.current,
            validate: () => invocation?.validate() || extension.validate?.(effectiveText, values),
            submit: async () => {
                const fields = extension.buildData?.(values) ?? { parameters: values };
                const configured = invocation?.submission();
                const tags = extension.describe?.(values) ?? [];
                const snapshot = createMessageData({ businessId: extension.id, ...fields, ...configured,
                    tags: configured ? [...configured.tags, ...tags.filter(tag => invocation?.retainToolbar || tag.kind === 'skill' || tag.kind === 'tool')] : tags });
                if (AttachmentPanel && !panel.current) throw new Error('素材组件尚未就绪，请稍后重试。');
                const prepared = AttachmentPanel ? await panel.current!.prepare() : { ...await attachments.prepare(), parameters: undefined, tags: [] };
                const data = createMessageData({ businessId: snapshot.businessId, configRevision: snapshot.configRevision, entry: snapshot.entry,
                    parameters: { ...snapshot.parameters, ...prepared.parameters },
                    skills: snapshot.skills, tools: snapshot.tools, tags: [...(snapshot.display?.tags ?? []), ...prepared.tags], attachments: prepared.files });
                const accepted = await extension.submit(effectiveText, values, data, prepared.parameters);
                if (accepted !== false) { invocation?.confirm(); prepared.clear(); }
                return accepted;
            },
            clear: () => onDraftChange(''), clearOnSubmit, onPending: setPending, onError: setError,
        });
    };
    return <>
        <ConversationInput {...inputProps} value={draft} onChange={text => { changeDraft(text); setError(''); }}
            header={AttachmentPanel ? <ControlsBoundary key={extension.id + ':attachments'}><Suspense fallback={<span>加载素材…</span>}>
                <AttachmentPanel ref={panel} disabled={!!disabled || busy} />
            </Suspense></ControlsBoundary> : attachments.images.length ? <div className="composer-images" aria-label="待发送的图片"><Image.PreviewGroup>{attachments.images.map(image => <figure key={image.id} className="composer-image">
                <Image src={image.preview} alt={image.file.name || '粘贴的图片'} width={72} height={54} preview={{ cover: '点击预览' }} /><button className="composer-image-remove" type="button" disabled={busy} aria-label={`移除图片：${image.file.name}`} onClick={() => attachments.remove(image.id)}>×</button><figcaption title={image.file.name}>{image.file.name}</figcaption>
            </figure>)}</Image.PreviewGroup></div> : inputProps.header}
            onPaste={event => {
                inputProps.onPaste?.(event);
                if (event.defaultPrevented) return;
                if (!AttachmentPanel) { attachments.paste(event, !!disabled || busy); return; }
                const files = Array.from(event.clipboardData.files);
                if (files.length && !disabled && !busy) {
                    if (!event.clipboardData.getData('text/plain')) event.preventDefault();
                    if (panel.current) panel.current.paste(files);
                    else setError('请等待素材组件加载完成后重新粘贴。');
                }
            }}
            onCancel={() => { panel.current?.cancel(); attachments.cancel(); inputProps.onCancel?.(); }}
            collapsibleOptions={inputProps.collapsibleOptions && (!invocation || invocation.legacy)}
            blockSend={!!invocation && !invocation.ready}
            allowEmpty={!AttachmentPanel && attachments.images.length > 0} disabled={disabled} loading={busy} placeholder={extension.placeholder} onSubmit={text => void send(text)}
            context={<>{Context && <ControlsBoundary key={`${extension.id}:context`}><Suspense fallback={null}><Context {...controls} /></Suspense></ControlsBoundary>}{context}</>}
            toolbar={<>
                {invocation && <InvocationControls form={invocation} disabled={controls.disabled} />}
                {Toolbar && (!invocation || invocation.legacy || invocation.retainToolbar) && <ControlsBoundary key={extension.id}><Suspense fallback={<span>加载选项…</span>}><Toolbar {...controls} /></Suspense></ControlsBoundary>}
                {typeof toolbar === 'function' ? toolbar({ disabled: !!disabled || busy }) : toolbar}
            </>} />
        {error && <Alert type="error" title={error} closable onClose={() => setError('')} />}
    </>;
}
