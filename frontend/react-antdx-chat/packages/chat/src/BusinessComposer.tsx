import { createMessageData } from '@agentstart/sdk/submission';
import { Component, Suspense, useLayoutEffect, useRef, useState } from 'react';
import type { ComponentProps, ReactNode } from 'react';
import { Alert, Image } from 'antd';
import type { ComposerControls, ComposerExtension } from '@agentstart/sdk/composer';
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
    toolbar, context, clearOnSubmit = true, loading, disabled, ...inputProps }: BusinessComposerProps<TValues>) {
    const [pending, setPending] = useState(false);
    const [error, setError] = useState('');
    const [submit] = useState(createComposerSubmitter);
    const attachments = usePastedImages(setError);
    const currentDraft = useRef(draft);
    useLayoutEffect(() => { currentDraft.current = draft; }, [draft]);
    const changeDraft = (text: string) => { currentDraft.current = text; onDraftChange(text); };
    const busy = !!loading || pending;
    const controls: ComposerControls<TValues> = {
        draft, setDraft: changeDraft, values, onChange: onValuesChange,
        setValue: (key, value) => onValuesChange({ ...values, [key]: value }),
        disabled: !!disabled || busy,
    };
    const { Toolbar, Context } = extension;
    const send = (text: string) => {
        const effectiveText = text.trim() || (attachments.images.length ? '请查看附图。' : text);

        return submit({
            text: effectiveText, blocked: !!disabled || !!loading, readDraft: () => currentDraft.current,
            validate: () => extension.validate?.(effectiveText, values),
            submit: async () => {
                const fields = extension.buildData?.(values) ?? { parameters: values };
                const snapshot = createMessageData({ businessId: extension.id, ...fields, tags: extension.describe?.(values) });
                const prepared = await attachments.prepare();
                const data = createMessageData({ businessId: snapshot.businessId, parameters: snapshot.parameters,
                    skills: snapshot.skills, tools: snapshot.tools, tags: snapshot.display?.tags, attachments: prepared.files });
                const accepted = await extension.submit(effectiveText, values, data);
                if (accepted !== false) prepared.clear();
                return accepted;
            },
            clear: () => onDraftChange(''), clearOnSubmit, onPending: setPending, onError: setError,
        });
    };
    return <>
        {!!attachments.images.length && <div className="composer-images" aria-label="待发送的图片"><Image.PreviewGroup>{attachments.images.map(image => <figure key={image.id} className="composer-image">
            <Image src={image.preview} alt={image.file.name || '粘贴的图片'} width={88} height={66} preview={{ cover: '点击预览' }} /><button className="composer-image-remove" type="button" disabled={busy} aria-label={`移除图片：${image.file.name}`} onClick={() => attachments.remove(image.id)}>×</button><figcaption>{image.file.name}</figcaption>
        </figure>)}</Image.PreviewGroup></div>}
        <ConversationInput {...inputProps} value={draft} onChange={text => { changeDraft(text); setError(''); }}
            onPaste={event => { inputProps.onPaste?.(event); if (!event.defaultPrevented) attachments.paste(event, !!disabled || busy); }}
            onCancel={() => { attachments.cancel(); inputProps.onCancel?.(); }}
            allowEmpty={attachments.images.length > 0} disabled={disabled} loading={busy} placeholder={extension.placeholder} onSubmit={text => void send(text)}
            context={<>{Context && <ControlsBoundary key={`${extension.id}:context`}><Suspense fallback={null}><Context {...controls} /></Suspense></ControlsBoundary>}{context}</>}
            toolbar={<>{Toolbar && <ControlsBoundary key={extension.id}><Suspense fallback={<span>加载选项…</span>}><Toolbar {...controls} /></Suspense></ControlsBoundary>}{typeof toolbar === 'function' ? toolbar({ disabled: !!disabled || busy }) : toolbar}</>} />
        {error && <Alert type="error" title={error} closable onClose={() => setError('')} />}
    </>;
}
