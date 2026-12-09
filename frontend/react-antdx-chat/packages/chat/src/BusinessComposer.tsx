import { Component, Suspense, useLayoutEffect, useRef, useState } from 'react';
import type { ComponentProps, ReactNode } from 'react';
import { Alert } from 'antd';
import type { ComposerControls, ComposerExtension } from '@agentstart/sdk/composer';
import ConversationInput from './ConversationInput';
import { createComposerSubmitter } from './composer-submission';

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
    const send = (text: string) => submit({
        text, blocked: !!disabled || !!loading, readDraft: () => currentDraft.current,
        validate: () => extension.validate?.(text, values), submit: () => extension.submit(text, values),
        clear: () => onDraftChange(''), clearOnSubmit, onPending: setPending, onError: setError,
    });
    return <>
        <ConversationInput {...inputProps} value={draft} onChange={text => { changeDraft(text); setError(''); }}
            disabled={disabled} loading={busy} placeholder={extension.placeholder} onSubmit={text => void send(text)}
            context={<>{Context && <ControlsBoundary key={`${extension.id}:context`}><Suspense fallback={null}><Context {...controls} /></Suspense></ControlsBoundary>}{context}</>}
            toolbar={<>{Toolbar && <ControlsBoundary key={extension.id}><Suspense fallback={<span>加载选项…</span>}><Toolbar {...controls} /></Suspense></ControlsBoundary>}{typeof toolbar === 'function' ? toolbar({ disabled: !!disabled || busy }) : toolbar}</>} />
        {error && <Alert type="error" title={error} closable onClose={() => setError('')} />}
    </>;
}
