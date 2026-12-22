import { applyTaskCardEvent, type TaskCardEvent } from './task-cards';
import { useSyncExternalStore } from 'react';
import { useWorkspaceNavigation } from './navigation';
import { appendOperation, createOperation, restoreOperations } from './operation-history-model';
import type { OperationRecord, OperationStart, OperationStatus } from './operation-history-model';
export type { OperationRecord } from './operation-history-model';
const key = 'agentstart.operations.v1';
const listeners = new Set<() => void>();
function read(recover = false) { try { return restoreOperations(JSON.parse(localStorage.getItem(key) ?? '[]'), recover); } catch { return []; } }
let current = { records: read(true), persistent: true };
function write(records: OperationRecord[]) {
    // Keep text and small parameter snapshots, never uploaded file bytes or object URLs.
    let next = restoreOperations(JSON.parse(JSON.stringify(records)));
    while (next.length > 1 && JSON.stringify(next).length > 2000000) next = next.slice(0, -1);
    let persistent = true;
    try { localStorage.setItem(key, JSON.stringify(next)); } catch { persistent = false; }
    current = { records: next, persistent };
    listeners.forEach(listener => listener());
}
window.addEventListener('storage', event => { if (event.key === key || event.key === null) { current = { records: read(), persistent: true }; listeners.forEach(listener => listener()); } });
const subscribe = (listener: () => void) => { listeners.add(listener); return () => { listeners.delete(listener); }; };
export const useOperationHistory = () => useSyncExternalStore(subscribe, () => current);
export const removeOperation = (id: string) => write(current.records.filter(record => record.id !== id));
export function beginOperation(input: OperationStart, existingId?: string) {
    const existing = getOperation(existingId);
    if (existing && existing.moduleId === input.moduleId && existing.pageId === input.pageId && existing.conversation === input.conversation) {
        if (existing.status === 'running') throw new Error('当前创作仍在执行，请等待或取消后重试。');
        write(current.records.map(record => record.id === existing.id ? appendOperation(record, { role: 'user', text: input.input, data: input.data, submission: input.submission }, Date.now(), 'running', input.snapshot) : record));
        return existing.id;
    }
    const id = `operation-${crypto.randomUUID()}`;
    write([createOperation(input, id, Date.now()), ...current.records]);
    return id;
}
export function restoreOperationSnapshot(id: string, snapshot: Record<string, unknown>) {
    write(current.records.map(record => record.id === id && record.status !== 'running' ? { ...record, snapshot } : record));
}
export function updateOperationTask(id: string, event: TaskCardEvent, preview?: Record<string, unknown>) {
    const record = getOperation(id);
    if (record?.status !== 'running') return;
    const taskCards = applyTaskCardEvent(record.taskCards, event);
    if (taskCards === record.taskCards || !taskCards.length) return;
    write(current.records.map(item => item === record ? { ...item, taskCards, taskPreview: preview ?? item.taskPreview, updatedAt: Date.now() } : item));
}
export function updateOperationProgress(id: string, message: string) {
    const selected = message.slice(0, 200);
    const record = getOperation(id);
    if (record?.status !== 'running' || record.progress === selected) return;
    write(current.records.map(record => record.id === id && record.status === 'running' ? { ...record, progress: selected } : record));
}
export const getOperation = (id: string | null | undefined) => current.records.find(record => record.id === id);
export function finishOperation(id: string, text: string, status: OperationStatus, snapshot?: Record<string, unknown>, blocks?: import('./conversations').MessageBlock[]) {
    write(current.records.map(record => record.id === id && record.status === 'running' ? appendOperation(record, { role: 'assistant', text, blocks }, Date.now(), status, snapshot) : record));
}
export const cancelOperation = (id: string) => finishOperation(id, (getOperation(id)?.taskCards?.length || getOperation(id)?.pageId?.includes('video') || getOperation(id)?.pageId === 'digital-human') ? '已停止等待生成结果。后台任务可能仍在运行，请先检查成果库。' : '本次操作已取消，未继续执行。', 'cancelled');
export const interruptOperation = (id: string) => finishOperation(id, '页面已离开，本地演示流程已中断。已保存执行前的输入。', 'interrupted');
export function useModuleHistory(moduleId: string, pageId: string) {
    const { location } = useWorkspaceNavigation();
    const candidate = getOperation(location.search.get('record'));
    const restored = candidate?.moduleId === moduleId && candidate.pageId === pageId ? candidate : undefined;
    const start = (input: Omit<OperationStart, 'moduleId' | 'pageId' | 'search'>) => {
        const now = Date.now();
        if (restored && restored.status !== 'running') {
            write(current.records.map(record => record.id === restored.id ? appendOperation(record, { role: 'user', text: input.input, data: input.data, submission: input.submission }, now, 'running', input.snapshot) : record));
            return restored.id;
        }
        const id = `operation-${crypto.randomUUID()}`;
        const search = Object.fromEntries([...location.search.entries()].filter(([key]) => key !== 'record'));
        write([createOperation({ ...input, moduleId, pageId, search }, id, now), ...current.records]);
        return id;
    };
    return { restored, start,
        complete: (id: string, text: string, snapshot?: Record<string, unknown>) => finishOperation(id, text, 'completed', snapshot),
        fail: (id: string, text: string) => finishOperation(id, text, 'failed'),
        cancel: cancelOperation,
        record: (title: string, input: string, result: string, snapshot?: Record<string, unknown>, resumable = false) => {
            const id = start({ title, input, snapshot, resumable }); finishOperation(id, result, 'completed', snapshot); return id;
        },
    };
}
