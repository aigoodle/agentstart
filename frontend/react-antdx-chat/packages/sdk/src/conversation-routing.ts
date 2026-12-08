import type { WorkspaceLocation } from './navigation';
/** Only old conversation links redirect. /chat without a selection remains the launcher. */
export function legacyConversationSearch(location: WorkspaceLocation): Record<string, string> | null {
    if (location.path !== '/chat' && location.path !== '/tasks/record') return null;
    const record = location.search.get('record') ?? (location.path === '/tasks/record' ? location.search.get('id') : null);
    if (record) return { record };
    const task = location.search.get('task');
    return task ? { task } : null;
}
/** A live temporary SDK key may already resolve to the canonical server ID. */
export function agentConversationRoute(task: string | null, current: string, resolved: string) {
    return {
        switchTo: task && task !== current && task !== resolved ? task : undefined,
        canonical: task === current && resolved !== current ? resolved : undefined,
    };
}
