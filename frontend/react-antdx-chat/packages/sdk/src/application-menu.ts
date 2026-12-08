/** Persist menu membership separately from recently visited applications. */
export interface ApplicationMenuEntry {
    id: string;
    search: Record<string, string>;
}
export function openApplicationMenu(items: readonly ApplicationMenuEntry[], id: string, search: Record<string, string>) {
    const existing = items.find(item => item.id === id);
    if (!existing) return [...items, { id, search }];
    const keys = Object.keys(search);
    if (keys.length === Object.keys(existing.search).length && keys.every(key => existing.search[key] === search[key])) return items;
    return items.map(item => item.id === id ? { id, search } : item);
}
export function closeApplicationMenu(items: readonly ApplicationMenuEntry[], id: string) {
    const index = items.findIndex(item => item.id === id);
    const remaining = items.filter(item => item.id !== id);
    return { remaining, next: index < 0 ? undefined : remaining[index] ?? remaining[index - 1] };
}
