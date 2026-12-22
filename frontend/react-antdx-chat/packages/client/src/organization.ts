import { useMemo, useSyncExternalStore } from 'react';
import { createId } from '@agentstart/sdk/id';
import type { OrganizationService, OrganizationSnapshot } from '@agentstart/sdk/organization';
import { getHostAuthHeaders, readHostSession } from './host-session-storage';
import { subscribeContext } from './host-bridge';
import { createWorkflowFrames } from './application-stream';

const api = '/chatapi/agent-start/organization';
const encode = encodeURIComponent;

function identity() {
  const session = readHostSession();
  return JSON.stringify([session?.user_id, session?.token]);
}

function watchIdentity(change: () => void) {
  const detach = subscribeContext(change);
  window.addEventListener('storage', change);
  window.addEventListener('focus', change);
  return () => {
    detach();
    window.removeEventListener('storage', change);
    window.removeEventListener('focus', change);
  };
}

export function useOrganizationClient(enabled: boolean) {
  const scope = useSyncExternalStore(watchIdentity, identity);
  return useMemo(() => enabled ? createOrganizationClient(scope) : null, [enabled, scope]);
}

/** Each workspace owns its snapshot, reconnect cursor and in-flight requests. */
export function createOrganizationClient(scope = identity()): OrganizationService {
  const listeners = new Set<() => void>();
  let state: OrganizationSnapshot = { unread: 0, pending: 0, revision: 0, status: 'connecting' };
  let lifetime = new AbortController();
  let cursor = 0;
  let reconnect: number | undefined;
  let refreshTimer: number | undefined;
  let fallback: number | undefined;
  let latest = 0;
  let streaming = false;
  let failures = 0;

  function update(next: Partial<OrganizationSnapshot>) {
    state = { ...state, ...next };
    listeners.forEach(listener => listener());
  }

  function check(signal: AbortSignal) {
    signal.throwIfAborted();
    if (identity() !== scope) throw new DOMException('登录身份已切换', 'AbortError');
  }

  async function request<T>(path: string, method = 'GET', body?: unknown, signal?: AbortSignal): Promise<T> {
    const active = signal ? AbortSignal.any([signal, lifetime.signal]) : lifetime.signal;
    check(active);
    const response = await fetch(api + path, {
      method, cache: 'no-store', signal: active,
      headers: { ...getHostAuthHeaders(), Accept: 'application/json', ...(body ? { 'Content-Type': 'application/json' } : {}) },
      ...(body ? { body: JSON.stringify(body) } : {}),
    });
    const result = await response.json().catch(() => null);
    check(active);
    if (!response.ok || !result || result.code !== 'ok' || !('data' in result)) {
      const fallback = response.status === 401 ? '请先登录，再打开智能组织。'
        : response.status === 403 ? '当前账号没有操作权限。'
        : response.status === 409 ? '内容已更新，请刷新并检查最新版本。'
        : '无法读取智能组织服务，请检查连接后重试。';
      throw new Error(result?.message || fallback);
    }
    return result.data;
  }

  async function sync() {
    const ticket = ++latest;
    try {
      const counts = await request<{ unread: number; pending: number }>('/summary');
      if (ticket !== latest) return;
      update({ ...counts, status: streaming ? 'live' : 'polling', error: undefined, revision: state.revision + 1 });
    } catch (error) {
      if (ticket !== latest || lifetime.signal.aborted) return;
      update({ status: 'unavailable', error: error instanceof Error ? error.message : '组织服务暂不可用', unread: 0, pending: 0 });
    }
  }
  function refresh() {
    if (!listeners.size || refreshTimer !== undefined) return;
    refreshTimer = window.setTimeout(() => { refreshTimer = undefined; void sync(); }, 100);
  }

  async function subscribeEvents(signal: AbortSignal) {
    try {
      check(signal);
      const response = await fetch(api + '/events?after=' + cursor, {
        cache: 'no-store', signal, headers: { ...getHostAuthHeaders(), Accept: 'text/event-stream' },
      });
      if (response.status === 410 || response.status === 409) cursor = 0;
      if (!response.ok || !response.body || !response.headers.get('content-type')?.includes('text/event-stream')) {
        throw new Error('暂时使用定时同步');
      }
      check(signal);
      streaming = true;
      if (state.status !== 'unavailable') update({ status: 'live' });
      refresh(); // Reconcile changes that occurred before the stream opened.
      const reader = response.body.pipeThrough(new TextDecoderStream()).pipeThrough(createWorkflowFrames()).getReader();
      try {
        while (true) {
          const { value, done } = await reader.read();
          if (done) break;
          check(signal);
          const event = JSON.parse(value.data);
          failures = 0;
          if (event.type === 'RESET') cursor = 0;
          else if (!Number.isSafeInteger(event.cursor) || event.cursor <= cursor) continue;
          else cursor = event.cursor;
          refresh(); // Never install message or work content from a notification.
        }
      } finally {
        await reader.cancel().catch(() => {});
      }
    } catch {
      // Offline or a host proxy without streaming. Refresh through ordinary GETs.
    } finally {
      if (!signal.aborted && identity() === scope) {
        streaming = false;
        if (state.status === 'live') update({ status: 'polling' });
        refresh();
        reconnect = window.setTimeout(() => void subscribeEvents(signal), Math.min(30000, 1500 * 2 ** failures++));
      }
    }
  }

  function subscribe(listener: () => void) {
    listeners.add(listener);
    if (listeners.size === 1) {
      lifetime = new AbortController();
      void sync();
      void subscribeEvents(lifetime.signal);
      window.addEventListener('online', refresh);
      window.addEventListener('focus', refresh);
      fallback = window.setInterval(() => {
        if (!streaming || state.status === 'unavailable') refresh();
      }, 10000);
    }
    return () => {
      listeners.delete(listener);
      if (listeners.size) return;
      ++latest;
      lifetime.abort();
      streaming = false;
      window.removeEventListener('online', refresh);
      window.removeEventListener('focus', refresh);
      window.clearTimeout(reconnect);
      window.clearTimeout(refreshTimer);
      window.clearInterval(fallback);
      refreshTimer = undefined;
    };
  }

  async function change<T>(path: string, method: string, body: unknown): Promise<T> {
    try { return await request<T>(path, method, body); }
    finally { refresh(); } // A lost response can still mean a committed mutation.
  }
  const conversation = (id: string) => '/conversations/' + encode(id);
  const work = (id: string) => '/work-items/' + encode(id);
  return {
    sessionKey: createId(), subscribe, snapshot: () => state, refresh,
    flows: signal => request('/flows', 'GET', undefined, signal),
    launch: (appId, input, clientRequestId) => change('/flows/' + encode(appId) + '/launch', 'POST', { ...input, clientRequestId }),
    me: signal => request('/me', 'GET', undefined, signal),
    members: (query, page, signal) => request(`/members?keyword=${encode(query)}&page=${page}&size=100`, 'GET', undefined, signal),
    departments: (parentId, signal) => request('/departments?parentId=' + encode(parentId), 'GET', undefined, signal),
    agent: signal => request('/me/agent', 'GET', undefined, signal),
    updateAgent: input => change('/me/agent', 'PATCH', input),
    suggestions: () => request('/me/agent/suggestions', 'POST', {}),
    preview: input => request('/assignments/preview', 'POST', input),
    conversations: signal => request('/conversations', 'GET', undefined, signal),
    open: (input, clientRequestId) => change('/conversations', 'POST', { ...input, clientRequestId }),
    setMembers: (id, memberIds) => change(conversation(id) + '/members', 'PUT', { memberIds }),
    leave: id => change(conversation(id) + '/leave', 'POST', {}),
    messages: (id, query, signal) => {
      const page = query.after != null ? '&after=' + query.after : query.before != null ? '&before=' + query.before : '';
      return request(conversation(id) + '/messages?limit=50' + page, 'GET', undefined, signal);
    },
    send: (id, input, clientMessageId) => change(conversation(id) + '/messages', 'POST', { ...input, clientMessageId }),
    markRead: (id, seq) => change(conversation(id) + '/read', 'PUT', { seq }),
    listWork: (view, signal) => request('/work-items?view=' + view, 'GET', undefined, signal),
    work: (id, signal) => request(work(id), 'GET', undefined, signal),
    createWork: (input, clientRequestId) => change('/work-items', 'POST', { ...input, clientRequestId }),
    draft: (id, input) => request(work(id) + '/draft', 'PUT', input),
    decide: (id, input, clientRequestId) => change(work(id) + '/actions', 'POST', { ...input, clientRequestId }),
  };
}
