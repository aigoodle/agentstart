import { useEffect, useState } from 'react';
import { Alert, Button } from 'antd';
import { loadConversation } from '@agentstart/sdk/conversations';
import type { ConversationRuntime, MessageBlock, RegisteredConversation } from '@agentstart/sdk/conversations';
import { cancelConversation, submitConversation } from '@agentstart/sdk/conversation-execution';
import type { OperationRecord } from '@agentstart/sdk/operation-history-model';
import ConversationInput from './ConversationInput';
export default function CreationComposer({ record, extension, reused }: { record: OperationRecord; extension: RegisteredConversation; reused: MessageBlock | null }) {
    const [runtime, setRuntime] = useState<ConversationRuntime | null>(null);
    const [error, setError] = useState('');
    const [attempt, setAttempt] = useState(0);
    const [draft, setDraft] = useState('');
    const [values, setValues] = useState(record.snapshot ?? {});
    const [source, setSource] = useState(record.snapshot);
    const [lastReused, setLastReused] = useState(reused);
    if (source !== record.snapshot) { setSource(record.snapshot); setValues(record.snapshot ?? {}); }
    if (lastReused !== reused) { setLastReused(reused); if (reused) setValues(reused.data); }
    const busy = record.status === 'running';
    useEffect(() => { let active = true; void loadConversation(extension).then(value => { if (active) setRuntime(value); }).catch(() => { if (active) setError('创作组件加载失败，请刷新重试。'); }); return () => { active = false; }; }, [extension, attempt]);
    // Completion/reuse is applied without losing unsent text or changing historical messages.
    const base = values;
    const change = setValues;
    const Toolbar = runtime?.Toolbar;
    return <div className="conversation-composer">
        {error && <Alert type="error" title={error} action={!runtime ? <Button size="small" onClick={() => { setError(''); setAttempt(value => value + 1); }}>重新加载</Button> : undefined} closable onClose={() => setError('')} />}
        <ConversationInput value={draft} onChange={setDraft} loading={busy} disabled={!runtime} onCancel={() => cancelConversation(record.id)} onSubmit={input => {
            try { submitConversation(extension, { pageId: record.pageId, title: record.title, input, snapshot: base ?? {}, existingId: record.id, search: record.search }); setDraft(''); setError(''); }
            catch (failure) { setError(failure instanceof Error ? failure.message : '提交失败，请重试。'); }
        }} placeholder={runtime?.placeholder ?? '正在加载创作组件…'} autoSize={{ minRows: 2, maxRows: 6 }} toolbar={Toolbar ? <Toolbar values={base ?? {}} onChange={change} disabled={busy} /> : undefined} />
    </div>;
}
