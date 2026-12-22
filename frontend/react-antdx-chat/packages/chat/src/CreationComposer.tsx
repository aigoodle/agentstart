import { useEffect, useState } from 'react';
import { Alert, Button } from 'antd';
import { useInvocation } from '@agentstart/client/useInvocation';
import { loadConversation } from '@agentstart/sdk/conversations';
import type { ConversationRuntime, MessageBlock, RegisteredConversation } from '@agentstart/sdk/conversations';
import { cancelConversation, submitConversation } from '@agentstart/sdk/conversation-execution';
import type { OperationRecord } from '@agentstart/sdk/operation-history-model';
import BusinessComposer from './BusinessComposer';
export default function CreationComposer({ record, extension, reused }: { record: OperationRecord; extension: RegisteredConversation; reused: MessageBlock | null }) {
    const [runtime, setRuntime] = useState<ConversationRuntime | null>(null);
    const [error, setError] = useState('');
    const [attempt, setAttempt] = useState(0);
    const [draft, setDraft] = useState('');
    const [values, setValues] = useState(record.snapshot ?? {});
    const [source, setSource] = useState(record.snapshot);
    const [lastReused, setLastReused] = useState(reused);
    const invocation = useInvocation(extension.invocationTarget?.(record.pageId), record.id, values.invocation);
    if (source !== record.snapshot) { setSource(record.snapshot); setValues(record.snapshot ?? {}); }
    if (lastReused !== reused) {
        setLastReused(reused);
        if (reused) { setValues(reused.data); invocation.reset(reused.data.invocation); }
    }
    const busy = record.status === 'running';
    useEffect(() => { let active = true; void loadConversation(extension).then(value => { if (active) setRuntime(value); }).catch(() => { if (active) setError('创作组件加载失败，请刷新重试。'); }); return () => { active = false; }; }, [extension, attempt]);
    // Completion/reuse is applied without losing unsent text or changing historical messages.
    const base = values;
    const change = setValues;
    return <div className="conversation-composer">
        {error && <Alert type="error" title={error} action={!runtime ? <Button size="small" onClick={() => { setError(''); setAttempt(value => value + 1); }}>重新加载</Button> : undefined} closable onClose={() => setError('')} />}
        <BusinessComposer key={record.id} invocation={invocation} draft={draft} onDraftChange={setDraft} values={base} onValuesChange={change}
            collapsibleOptions loading={busy} disabled={!runtime} onCancel={() => cancelConversation(record.id)}
            extension={{ id: extension.key, placeholder: runtime?.placeholder ?? '正在加载创作组件…', Toolbar: runtime?.Toolbar, AttachmentPanel: extension.AttachmentPanel, describe: runtime?.describe, buildData: runtime?.buildData,
                submit: (input, _values, submission, turnParameters) => { submitConversation(extension, { pageId: record.pageId, title: record.title, input, data: submission, snapshot: { ...base, ...turnParameters }, existingId: record.id, search: record.search }); },
            }} autoSize={{ minRows: 1, maxRows: 6 }} />
    </div>;
}
