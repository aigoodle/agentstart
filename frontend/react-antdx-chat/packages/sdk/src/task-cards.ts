import { normalizeArtifactFile } from './artifacts';

type TaskType = 'image' | 'video' | 'digital-human';
type TaskStatus = 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED';
type TaskFile = { artifactId: string; kind: string; url: string };
export interface TaskCardEvent {
    event: 'task_card' | 'task_status';
    cardId: string;
    seq: number;
    status: TaskStatus;
    type?: TaskType;
    title?: string;
    stage?: string;
    parameters?: Record<string, string>;
    showOnSuccess?: boolean;
    result?: { files: TaskFile[] };
    error?: { message: string; retryable: boolean };
}
export interface TaskCard extends Omit<TaskCardEvent, 'event' | 'type' | 'status'> {
    type: TaskType;
    status: TaskStatus | 'INTERRUPTED';
    startedAt: number;
}

const types = ['image', 'video', 'digital-human'];
const statuses = ['RUNNING', 'SUCCEEDED', 'FAILED', 'CANCELLED'];
const fields = ['size', 'count', 'duration', 'resolution', 'ratio'];
const plain = (value: unknown): value is Record<string, unknown> =>
    !!value && typeof value === 'object' && !Array.isArray(value);
const line = (value: unknown, max: number) => typeof value === 'string' ? value.trim().slice(0, max) : '';

/** Typed events only. Never parse model text as a card or retain arbitrary node inputs. */
export function parseTaskCardEvent(name: string, payload: unknown): TaskCardEvent | undefined {
    if ((name !== 'task_card' && name !== 'task_status') || !plain(payload)) return;
    const { cardId, seq, type, status, parameters, result, error } = payload;
    if (typeof cardId !== 'string' || !cardId.trim() || cardId.length > 512 ||
        typeof seq !== 'number' || !Number.isSafeInteger(seq) || seq < 0 ||
        typeof status !== 'string' || !statuses.includes(status)) return;
    const item: TaskCardEvent = { event: name, cardId, seq, status: status as TaskStatus };
    if (typeof type === 'string' && types.includes(type)) item.type = type as TaskType;
    if (name === 'task_card' && !item.type) return;
    if (line(payload.title, 120)) item.title = line(payload.title, 120);
    if (line(payload.stage, 160)) item.stage = line(payload.stage, 160);
    if (typeof payload.showOnSuccess === 'boolean') item.showOnSuccess = payload.showOnSuccess;
    if (plain(parameters)) {
        item.parameters = {};
        for (const key of fields) {
            const value = parameters[key];
            if ((typeof value === 'string' || typeof value === 'number') && /^[0-9xX*×:.pPkK ]{1,24}$/.test(String(value))) {
                item.parameters[key] = String(value);
            }
        }
    }
    if (status === 'SUCCEEDED' && plain(result) && Array.isArray(result.files)) {
        const files = result.files.slice(0, 12).flatMap(file => {
            if (!plain(file) || file.status !== undefined && file.status !== 'READY' ||
                typeof file.url !== 'string' || !/^(?:https?:\/\/|\/(?:chatapi\/)?agent-start\/artifacts\/)/i.test(file.url)) return [];
            const ref = normalizeArtifactFile({ artifactId: file.artifactId, kind: file.kind ?? file.type, url: file.url });
            return ref && ['image', 'video'].includes(ref.kind) && ref.url.length <= 2048
                ? [{ artifactId: ref.artifactId, kind: ref.kind, url: ref.url }] : [];
        });
        if (files.length) item.result = { files };
    }
    if (status === 'FAILED' && plain(error) && line(error.message, 240)) {
        item.error = { message: line(error.message, 240), retryable: error.retryable === true };
    }
    return item;
}

/** Scope by assistant turn. An update cannot create a ghost card or reopen a terminal one. */
export function applyTaskCardEvent(cards: TaskCard[] = [], event: TaskCardEvent): TaskCard[] {
    const index = cards.findIndex(item => item.cardId === event.cardId);
    const previous = cards[index];
    if (previous && (previous.status !== 'RUNNING' || previous.seq >= event.seq)) return cards;
    if (!previous && (event.event !== 'task_card' || cards.length >= 48)) return cards;
    const type = previous?.type ?? event.type;
    if (!type) return cards;
    const { event: name, ...patch } = event;
    const card: TaskCard = { ...previous, ...patch, type, startedAt: previous?.startedAt ?? Date.now() };
    if (name === 'task_status' && !event.stage && card.status !== 'RUNNING') delete card.stage;
    return previous ? cards.map((value, i) => index === i ? card : value) : [...cards, card];
}

export function settleTaskCards(cards: TaskCard[] | undefined, status: 'completed' | 'failed' | 'interrupted' | 'cancelled') {
    if (!cards?.length) return;
    return cards.map((card): TaskCard => {
        if (card.status !== 'RUNNING') return card;
        // A broken stream or local abort does not prove the remote job failed or stopped.
        if (status === 'completed') return { ...card, status: 'SUCCEEDED', stage: undefined };
        return { ...card, status: 'INTERRUPTED', stage: status === 'cancelled' ? '已停止等待，后台任务可能仍在运行' : '未收到任务结果，请先查看成果库再决定是否重试' };
    });
}

export function visibleTasks(cards?: TaskCard[]) {
    return cards?.filter(card => card.status !== 'SUCCEEDED' || card.showOnSuccess !== false);
}

export function restoreTaskCards(raw: unknown): TaskCard[] | undefined {
    if (!Array.isArray(raw)) return;
    const cards: TaskCard[] = [];
    for (const value of raw.slice(0, 48)) {
        if (!plain(value) || typeof value.startedAt !== 'number' || !Number.isFinite(value.startedAt)) continue;
        const interrupted = value.status === 'INTERRUPTED';
        const parsed = parseTaskCardEvent('task_card', interrupted ? { ...value, status: 'RUNNING' } : value);
        if (!parsed?.type || cards.some(item => item.cardId === parsed.cardId)) continue;
        const [card] = applyTaskCardEvent([], parsed);
        cards.push({ ...card, startedAt: value.startedAt, status: interrupted ? 'INTERRUPTED' : card.status });
    }
    return cards.length ? cards : undefined;
}
