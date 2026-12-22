import { useEffect, useState, useSyncExternalStore } from 'react';
import {
    invocationError, invocationSubmission, invocationValues, parseInvocationConfig,
    type InvocationConfig, type InvocationTarget, type InvocationValue, type InvocationValues,
} from '@agentstart/sdk/invocation';
import { applicationEndpoint } from './application-chat';
import { onInvocationChanged } from './chat-response';
import { subscribeContext } from './host-bridge';
import { getHostAuthHeaders, readHostSession } from './host-session-storage';

type Target = InvocationTarget | { endpoint: string; workflowId?: string };
const legacy = { mode: 'legacy' } as const;

function subscribeSession(refresh: () => void) {
    const stop = subscribeContext(refresh);
    window.addEventListener('storage', refresh);
    return () => { stop(); window.removeEventListener('storage', refresh); };
}
function identity() {
    const session = readHostSession();
    return JSON.stringify([session?.user_id, session?.token]);
}

export function invocationUrl(endpoint: string, entry?: string, workflowId?: string) {
    const params = new URLSearchParams();
    if (entry) params.set('entry', entry);
    if (workflowId) params.set('workflow_id', workflowId);
    return endpoint.replace(/\/chat\/completions$/, '/invocation-config') + (params.size ? '?' + params : '');
}

export async function loadInvocation(url: string, signal: AbortSignal): Promise<InvocationConfig> {
    const response = await fetch(url, {
        cache: 'no-store', headers: { Accept: 'application/json', ...getHostAuthHeaders() },
        signal: AbortSignal.any([signal, AbortSignal.timeout(15000)]),
    });
    const body = await response.json().catch(() => null);
    if (!response.ok || body?.code !== 'ok') throw new Error(body?.message || '应用参数加载失败，请重试。');
    return parseInvocationConfig(body.data);
}

type Load = { url: string; owner: string; attempt: number; config?: InvocationConfig; error?: string };
type Drafts = { owner: string; byScope: Record<string, InvocationValues> };

/** No cross-session config cache. Cancel on target, entry or login changes. Keep unsent edits scoped to one conversation. */
export function useInvocation(target: Target | undefined, scope: string, previous?: unknown) {
    const endpoint = !target ? '' : 'appCode' in target ? applicationEndpoint(target.appCode) : target.endpoint;
    const entry = target && 'entry' in target ? target.entry : undefined;
    const url = invocationUrl(endpoint, entry, target && 'workflowId' in target ? target.workflowId : undefined);
    const owner = useSyncExternalStore(subscribeSession, identity, () => '');
    const key = JSON.stringify([url, scope]);
    const [attempt, setAttempt] = useState(0);
    const [loaded, setLoaded] = useState<Load>();
    const [alert, setAlert] = useState<{ url: string; message: string }>();
    const [drafts, setDrafts] = useState<Drafts>({ owner, byScope: {} });
    if (drafts.owner !== owner) setDrafts({ owner, byScope: {} });
    if (loaded && (loaded.url !== url || loaded.owner !== owner)) setLoaded(undefined);

    useEffect(() => {
        if (!url) return;
        const controller = new AbortController();
        const { signal } = controller;
        const stop = onInvocationChanged((changed, message) => {
            if (endpoint === changed) {
                setAlert({ url, message });
                setAttempt(current => current + 1);
            }
        });
        void loadInvocation(url, signal).then(config => {
            if (!signal.aborted) setLoaded({ url, owner, attempt, config });
        }).catch(error => {
            if (!signal.aborted) setLoaded({ url, owner, attempt,
                error: error instanceof TypeError || error?.name === 'TimeoutError' ? '无法读取应用参数，请检查网络后重试。' : error.message });
        });
        return () => { controller.abort(); stop(); };
    }, [url, owner, endpoint, attempt]);

    const current = loaded?.url === url && loaded.owner === owner && loaded.attempt === attempt ? loaded : undefined;
    const config = url ? current?.config : legacy;
    const fields = config?.mode === 'configured' ? config.fields : [];
    const values = invocationValues(fields, drafts.byScope[key] ?? previous);
    const change = (next: InvocationValues) => {
        setAlert(undefined);
        setDrafts(current => ({ owner, byScope: { ...current.byScope, [key]: next } }));
    };
    const validate = () => !config ? current?.error ?? '正在读取应用参数，请稍候。' : invocationError(fields, values);
    const submission = () => {
        if (!config) throw new Error(validate());
        return config.mode === 'configured' ? invocationSubmission(config, values, entry) : undefined;
    };
    return {
        config, fields, values, validate, submission, notice: alert?.url === url ? alert.message : undefined,
        retainToolbar: !!(target && 'retainToolbar' in target && target.retainToolbar),
        confirm: () => setAlert(undefined),
        error: current?.error, ready: !!config, legacy: config?.mode === 'legacy',
        refresh: () => setAttempt(current => current + 1),
        reset: (prior?: unknown) => change(invocationValues(fields, prior)),
        set: (field: string, value: InvocationValue | undefined) => {
            const next = { ...values };
            next[field] = value ?? '';
            change(next);
        },
    };
}
export type InvocationForm = ReturnType<typeof useInvocation>;
