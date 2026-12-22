import { useCallback, useEffect, useMemo, useSyncExternalStore } from 'react';
import type { ModuleRegistry } from '@agentstart/sdk/modules';
import { organizationRedirect, pageHash, readWorkspaceLocation } from '@agentstart/sdk/navigation';
import type { WorkspaceNavigation } from '@agentstart/sdk/navigation';

const eventName = 'agentstart:navigate';
function subscribe(listener: () => void) {
  window.addEventListener('hashchange', listener);
  window.addEventListener('popstate', listener);
  window.addEventListener(eventName, listener);
  return () => {
    window.removeEventListener('hashchange', listener);
    window.removeEventListener('popstate', listener);
    window.removeEventListener(eventName, listener);
  };
}

export function useWorkspaceRouter(registry: ModuleRegistry): WorkspaceNavigation {
  const hash = useSyncExternalStore(subscribe, () => window.location.hash);
  const redirect = registry.findPage('organization') && organizationRedirect(readWorkspaceLocation(hash));
  const location = useMemo(() => readWorkspaceLocation(redirect || hash), [hash, redirect]);
  useEffect(() => {
    if (!redirect || window.location.hash !== hash) return;
    window.history.replaceState(window.history.state, '', redirect);
    window.dispatchEvent(new Event(eventName));
  }, [hash, redirect]);
  const navigate = useCallback<WorkspaceNavigation['navigate']>((id, search, options) => {
    const page = registry.findPage(id);
    if (!page) throw new Error(`Unknown workspace page: ${id}`);
    const target = pageHash(page.path, search);
    if (target === window.location.hash) return;
    // Keep host query parameters and deployment base intact.
    window.history[options?.replace ? 'replaceState' : 'pushState'](null, '', target);
    window.dispatchEvent(new Event(eventName));
  }, [registry]);
  return { location, navigate };
}
