import { useSyncExternalStore } from "react";

import { openApplicationMenu, closeApplicationMenu } from './application-menu';
import type { ApplicationMenuEntry } from './application-menu';

interface ApplicationState {
    opened: readonly ApplicationMenuEntry[];
    favorites: string[];
    recent: string[];
}
const key = "agentstart.applications.v1";
const listeners = new Set<() => void>();
function read(): ApplicationState {
    try {
        const value = JSON.parse(localStorage.getItem(key) || "{}");
        const clean = (items: unknown) =>
            Array.isArray(items)
                ? [
                      ...new Set(
                          items.filter(
                              (id): id is string => typeof id === "string",
                          ),
                      ),
                  ].slice(0, 100)
                : [];
        return {
            opened: Array.isArray(value.opened) ? value.opened.filter((item: ApplicationMenuEntry) =>
                item && typeof item.id === 'string' && item.search && typeof item.search === 'object' && !Array.isArray(item.search)
                && Object.values(item.search).every(value => typeof value === 'string'))
                .filter((item: ApplicationMenuEntry, index: number, items: ApplicationMenuEntry[]) => items.findIndex(other => other.id === item.id) === index).slice(0, 100) : [],
            favorites: clean(value.favorites),
            recent: clean(value.recent).slice(0, 6),
        };
    } catch {
        return { opened: [], favorites: [], recent: [] };
    }
}
let current = read();
function update(next: ApplicationState) {
    current = next;
    try {
        localStorage.setItem(key, JSON.stringify(next));
    } catch {
        /* Session preferences still work. */
    }
    listeners.forEach((listener) => listener());
}
window.addEventListener("storage", (event) => {
    if (event.key === key || event.key === null) {
        current = read();
        listeners.forEach((listener) => listener());
    }
});
export function recordApplicationVisit(id: string) {
    if (current.recent[0] !== id)
        update({
            ...current,
            recent: [id, ...current.recent.filter((item) => item !== id)].slice(
                0,
                6,
            ),
        });
}
export function toggleFavoriteApplication(id: string) {
    update({
        ...current,
        favorites: current.favorites.includes(id)
            ? current.favorites.filter((item) => item !== id)
            : [...current.favorites, id],
    });
}
const subscribe = (listener: () => void) => {
    listeners.add(listener);
    return () => listeners.delete(listener);
};
export function useApplicationState() {
    return useSyncExternalStore(subscribe, () => current);
}

export function openApplication(id: string, search: Record<string, string>) {
    const opened = openApplicationMenu(current.opened, id, search);
    if (opened !== current.opened) update({ ...current, opened });
}
export function closeApplications(ids: readonly string[]) {
    const remove = new Set(ids);
    update({ ...current, opened: current.opened.filter(item => !remove.has(item.id)) });
}
export function closeApplication(id: string) {
    update({ ...current, opened: closeApplicationMenu(current.opened, id).remaining });
}
