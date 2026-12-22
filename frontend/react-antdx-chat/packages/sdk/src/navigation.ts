import { createContext, useContext } from 'react';

export interface WorkspaceLocation {
  path: string;
  search: URLSearchParams;
}

export interface WorkspaceNavigation {
  location: WorkspaceLocation;
  navigate(pageId: string, search?: Record<string, string>, options?: { replace?: boolean }): void;
}

export const WorkspaceNavigationContext = createContext<WorkspaceNavigation | null>(null);

export function useWorkspaceNavigation() {
  const navigation = useContext(WorkspaceNavigationContext);
  if (!navigation) throw new Error('Workspace navigation requires WorkspaceNavigationContext.Provider');
  return navigation;
}

/** Hash routing preserves Vite base, hostBridge/mode queries and static hosting. */
export function readWorkspaceLocation(hash: string): WorkspaceLocation {
  const value = hash.replace(/^#/, '') || '/home';
  const index = value.indexOf('?');
  return {
    path: index === -1 ? value : value.slice(0, index),
    search: new URLSearchParams(index === -1 ? '' : value.slice(index + 1)),
  };
}

export function pageHash(path: string, search: Record<string, string> = {}) {
  const query = new URLSearchParams(Object.entries(search).filter(([, value]) => value !== '')).toString();
  return `#${path}${query ? `?${query}` : ''}`;
}

/** Keep old bookmarks usable after merging the assistant inbox into organization. */
export function organizationRedirect(location: WorkspaceLocation): string | undefined {
  if (location.path !== '/assistant') return;
  return pageHash('/organization', { view: 'inbox', workItem: location.search.get('task') ?? '' });
}
