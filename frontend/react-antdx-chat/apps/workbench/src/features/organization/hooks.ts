import { createContext, useContext, useEffect, useEffectEvent, useRef, useState } from 'react';
import { createId } from '@agentstart/sdk/id';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import type { Conversation, Department, Member, Message, WorkItem } from '@agentstart/sdk/organization';

export interface WorkSource { assignee?: string; conversation?: Conversation; message?: Message; parent?: WorkItem }
interface Team {
  me: Member;
  members: Member[];
  departments: Department[];
  conversations: Conversation[];
  tasks: WorkItem[];
  create(source: WorkSource): void;
}
export const TeamContext = createContext<Team | null>(null);
export const useTeam = () => useContext(TeamContext)!;

export function useRoutes() {
  const { location, navigate } = useWorkspaceNavigation();
  const open = (params: Record<string, string>, replace = false) => navigate('organization', params, { replace });
  return {
    search: location.search,
    view: (view: string) => open({ view }, true),
    room: (group: string, message = '') => open({ group, message }),
    contact: (contact: string) => open({ view: 'contacts', contact }),
    work: (workItem: string) => open({ view: 'inbox', workItem }),
  };
}

export function errorText(e: unknown) {
  return e instanceof Error && e.message !== 'Failed to fetch' ? e.message : '连接失败，请检查网络后重试。';
}
export function useResource<T>(key: string, revision: number, fetcher: (signal: AbortSignal) => Promise<T>) {
  const [resource, set] = useState<{ key: string; data?: T; error?: string }>();
  const [retry, again] = useState(0);
  const read = useEffectEvent(fetcher);
  useEffect(() => {
    if (!key) return;
    const controller = new AbortController();
    read(controller.signal).then(data => {
      if (!controller.signal.aborted) set({ key, data });
    }).catch(e => {
      if (!controller.signal.aborted) set({ key, error: errorText(e) });
    });
    return () => controller.abort();
  }, [key, revision, retry]);
  return { ...(resource?.key === key ? resource : {}), reload: () => again(value => value + 1) };
}

/** A network retry reuses the request ID. Editing the payload starts a new command. */
export function useCommand() {
  const previous = useRef<{ input: string; id: string } | null>(null);
  const lock = useRef(false);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState('');
  async function run(input: unknown, execute: (requestId: string) => Promise<void>) {
    if (lock.current) return;
    const signature = JSON.stringify(input);
    if (previous.current?.input !== signature) previous.current = { input: signature, id: createId() };
    lock.current = true;
    setBusy(true);
    setError('');
    try {
      await execute(previous.current.id);
      previous.current = null;
    } catch (failure) {
      if (!(failure instanceof DOMException && failure.name === 'AbortError')) setError(errorText(failure));
    } finally { lock.current = false; setBusy(false); }
  }
  return { run, busy, error, clear: () => setError('') };
}
