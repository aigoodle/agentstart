import { restoreTaskCards, settleTaskCards, type TaskCard } from './task-cards';
import { normalizeMessageData } from './submission';
import type { MessageData, SubmissionSnapshot } from './submission';
import type { MessageBlock } from './conversations';
export type OperationStatus = 'running' | 'completed' | 'failed' | 'cancelled' | 'interrupted';
export interface OperationEvent { role: 'user' | 'assistant'; text: string; at: number; taskCards?: TaskCard[]; taskPreview?: Record<string, unknown>; data?: MessageData; submission?: SubmissionSnapshot | MessageData; blocks?: MessageBlock[] }
export interface OperationRecord {
    id: string; moduleId: string; pageId: string; title: string; search: Record<string, string>;
    createdAt: number; updatedAt: number; status: OperationStatus; events: OperationEvent[];
    progress?: string; taskCards?: TaskCard[]; taskPreview?: Record<string, unknown>; snapshot?: Record<string, unknown>; resumable: boolean; conversation?: string;
}
export interface OperationStart { moduleId: string; pageId: string; title: string; input: string; data?: MessageData; submission?: SubmissionSnapshot | MessageData; search?: Record<string, string>; snapshot?: Record<string, unknown>; resumable?: boolean; conversation?: string }
function safeSnapshot(value: unknown): Record<string, unknown> | undefined {
    if (!value || typeof value !== 'object' || Array.isArray(value)) return undefined;
    try { const json = JSON.stringify(value); return json.length <= 100000 ? JSON.parse(json) : undefined; } catch { return undefined; }
}
export function createOperation(input: OperationStart, id: string, now: number): OperationRecord {
    return { conversation: input.conversation, id, moduleId: input.moduleId, pageId: input.pageId, title: input.title.slice(0, 100), search: input.search ?? {}, createdAt: now, updatedAt: now, status: 'running',
        events: [{ role: 'user', text: input.input.slice(0, 12000), at: now, data: normalizeMessageData(input.data ?? input.submission) }], snapshot: safeSnapshot(input.snapshot), resumable: !!input.resumable && !!safeSnapshot(input.snapshot) };
}
export function appendOperation(record: OperationRecord, event: Omit<OperationEvent, 'at'>, now: number, status: OperationStatus, snapshot?: Record<string, unknown>): OperationRecord {
    const taskCards = status === 'running' ? undefined : settleTaskCards(record.taskCards, status);
    const failed = taskCards?.filter(card => card.status === 'FAILED');
    // The terminal workflow frame may contain a more specific diagnostic than the earlier status.
    if (status === 'failed' && taskCards && failed?.length === 1) {
        const detail = event.text.replace(/^Node \S+ failed:\s*/i, '').trim();
        if (detail && detail.length <= 240 && !/https?:\/\//i.test(detail)) {
            const card = failed[0];
            const index = taskCards.indexOf(card);
            taskCards[index] = { ...card, error: { message: detail, retryable: card.error?.retryable ?? false } };
            event = { ...event, text: detail };
        }
    }
    const taskPreview = taskCards && !event.blocks?.length ? record.taskPreview : undefined;
    return { ...record, progress: undefined, taskCards: undefined, taskPreview: undefined, updatedAt: now, status, snapshot: snapshot === undefined ? record.snapshot : safeSnapshot(snapshot), events: [...record.events, { ...event, taskCards, taskPreview, submission: undefined, text: event.text.slice(0, 12000), at: now, data: normalizeMessageData(event.data ?? event.submission) }].slice(-60) };
}
export function restoreOperations(raw: unknown, recoverRunning = false): OperationRecord[] {
    if (!Array.isArray(raw)) return [];
    const seen = new Set<string>();
    return raw.flatMap((item): OperationRecord[] => {
        if (!item || typeof item !== 'object' || typeof item.id !== 'string' || !item.id.startsWith('operation-') || seen.has(item.id)
            || !['moduleId', 'pageId', 'title'].every(key => typeof item[key] === 'string')
            || !Number.isFinite(item.createdAt) || !Number.isFinite(item.updatedAt)
            || !['running', 'completed', 'failed', 'cancelled', 'interrupted'].includes(item.status) || !Array.isArray(item.events)) return [];
        seen.add(item.id);
        const events = item.events.filter((event: OperationEvent) => event && ['user', 'assistant'].includes(event.role) && typeof event.text === 'string' && Number.isFinite(event.at))
            .slice(-60).map((event: OperationEvent) => ({ role: event.role, text: event.text.slice(0, 12000), at: event.at, data: normalizeMessageData(event.data ?? event.submission), taskPreview: safeSnapshot(event.taskPreview), taskCards: settleTaskCards(restoreTaskCards(event.taskCards), 'interrupted'), blocks: normalizeMessageBlocks(event.blocks) }));
        const search = Object.fromEntries(Object.entries(item.search && typeof item.search === 'object' ? item.search : {}).filter(([key, value]) => key !== 'record' && typeof value === 'string')) as Record<string, string>;
        const snapshot = item.snapshot && typeof item.snapshot === 'object' && !Array.isArray(item.snapshot) && JSON.stringify(item.snapshot).length <= 100000 ? item.snapshot : undefined;
        const live = item.status === 'running' ? restoreTaskCards(item.taskCards) : undefined;
        const taskPreview = live ? safeSnapshot(item.taskPreview) : undefined;
        if (recoverRunning && live) {
            events.push({ role: 'assistant', text: '页面已刷新，未继续等待生成结果。', at: item.updatedAt,
                taskPreview, taskCards: settleTaskCards(live, 'interrupted') });
        }
        return [{ ...item, taskPreview: recoverRunning ? undefined : taskPreview, taskCards: recoverRunning ? undefined : live, progress: typeof item.progress === 'string' && item.status === 'running' && !recoverRunning ? item.progress.slice(0, 200) : undefined, conversation: typeof item.conversation === 'string' ? item.conversation : undefined, title: item.title.slice(0, 100), events: events.slice(-60), search, snapshot, resumable: !!item.resumable && !!snapshot, status: recoverRunning && item.status === 'running' ? 'interrupted' : item.status }];
    }).sort((a, b) => b.updatedAt - a.updatedAt).slice(0, 100);
}

export function normalizeMessageBlocks(raw: unknown): MessageBlock[] | undefined {
    if (!Array.isArray(raw)) return undefined;
    return raw.slice(0, 8).flatMap(block => {
        if (!block || typeof block.renderer !== 'string' || block.version !== 1) return [];
        const data = safeSnapshot(block.data);
        return data ? [{ renderer: block.renderer, version: 1 as const, data }] : [];
    });
}
