import { isReadyArtifactFile, normalizeArtifactFile, type ArtifactFile } from './artifacts';

export type SubmissionTagKind = 'parameter' | 'skill' | 'tool' | 'mode';
export interface SubmissionTag { label: string; value: string; kind: SubmissionTagKind; videoArtifactId?: string }
/** Immutable display snapshot for one user turn; never infer it from current controls. */
export interface SubmissionSnapshot { version: 1; tags: SubmissionTag[]; images: ArtifactFile[] }
export function normalizeSubmission(raw: unknown): SubmissionSnapshot | undefined {
    if (typeof raw === 'string') {
        if (raw.length > 32000) return undefined;
        try { raw = JSON.parse(raw); } catch { return undefined; }
    }
    if (!raw || typeof raw !== 'object' || (raw as SubmissionSnapshot).version !== 1) return undefined;
    const value = raw as SubmissionSnapshot;
    const tags = (Array.isArray(value.tags) ? value.tags : []).slice(0, 40).flatMap(tag =>
        tag && typeof tag.label === 'string' && typeof tag.value === 'string' && ['parameter', 'skill', 'tool', 'mode'].includes(tag.kind)
            ? [{ label: tag.label.slice(0, 80), value: tag.value.slice(0, 160), kind: tag.kind,
                ...(typeof tag.videoArtifactId === 'string' && /^(?:[1-9][0-9]{0,18}|[a-f0-9]{64})$/.test(tag.videoArtifactId)
                    ? { videoArtifactId: tag.videoArtifactId } : {}) }] : []);
    const images = (Array.isArray(value.images) ? value.images : []).slice(0, 4).flatMap(rawFile => {
        const file = normalizeArtifactFile(rawFile);
        if (!file || !/^(?:[1-9][0-9]{0,18}|[a-f0-9]{64})$/.test(file.artifactId) || file.kind !== 'image' || file.status !== 'READY'
            || typeof file.filename !== 'string' || typeof file.mimeType !== 'string' || !file.mimeType.startsWith('image/')
            || !Number.isFinite(file.byteSize) || file.byteSize < 0) return [];
        // The server rechecks artifact ownership; never persist temporary signatures or model source URLs.
        if (!isReadyArtifactFile(file)) return [];
        const path = file.url.replace(/^\/chatapi(?=\/)/, '');
        const relative = path.startsWith('/');
        return [{ artifactId: file.artifactId, filename: file.filename.slice(0, 512), kind: 'image', mimeType: file.mimeType,
            byteSize: file.byteSize, status: 'READY' as const, url: path, previewUrl: path, downloadUrl: relative ? `${path}?download=true` : path }];
    });
    return { version: 1, tags, images };
}

export type JsonValue = string | number | boolean | null | JsonValue[] | { [key: string]: JsonValue };
export interface SelectionSnapshot { id: string; label: string; moduleId?: string; parameters?: Record<string, JsonValue> }
export interface FileEditReference { refId: string; purpose: 'edit' }
export type MessageAttachment = ArtifactFile | FileEditReference;

/** The persisted data JSON for one turn. Labels are optional presentation metadata. */
export interface MessageData {
    version: 1;
    businessId: string;
    configRevision?: string;
    entry?: string;
    parameters: Record<string, JsonValue>;
    skills: SelectionSnapshot[];
    tools: SelectionSnapshot[];
    attachments: MessageAttachment[];
    display?: { tags: SubmissionTag[] };
}

function jsonObject(raw: unknown): Record<string, JsonValue> {
    const check = (value: unknown, depth: number): boolean => {
        if (depth > 12) return false;
        if (value === null || typeof value === 'string' || typeof value === 'boolean') return true;
        if (typeof value === 'number') return Number.isFinite(value);
        if (Array.isArray(value)) return value.length <= 1000 && value.every(item => check(item, depth + 1));
        return !!value && typeof value === 'object' && Object.getPrototypeOf(value) === Object.prototype
            && Object.entries(value).length <= 1000 && Object.values(value).every(item => check(item, depth + 1));
    };
    if (!raw || typeof raw !== 'object' || Array.isArray(raw) || !check(raw, 0)) throw new Error('消息参数必须是有效的 JSON 对象');
    const text = JSON.stringify(raw);
    if (text.length > 90000) throw new Error('消息参数过大，请使用文件引用');
    return JSON.parse(text);
}
function selections(raw: unknown): SelectionSnapshot[] {
    return (Array.isArray(raw) ? raw : []).slice(0, 40).flatMap(item => {
        if (!item || typeof item.id !== 'string' || !item.id || typeof item.label !== 'string') return [];
        return [{ id: item.id.slice(0, 160), label: item.label.slice(0, 160),
            ...(typeof item.moduleId === 'string' ? { moduleId: item.moduleId.slice(0, 160) } : {}),
            ...(item.parameters ? { parameters: jsonObject(item.parameters) } : {}) }];
    });
}
export function createMessageData(input: { businessId: string; configRevision?: string; entry?: string; parameters: unknown; skills?: SelectionSnapshot[]; tools?: SelectionSnapshot[]; attachments?: MessageAttachment[]; tags?: SubmissionTag[] }): MessageData {
    if (!input.businessId || input.businessId.length > 160) throw new Error('业务标识无效');
    const display = normalizeSubmission({ version: 1, tags: input.tags ?? [], images: input.attachments ?? [] })!;
    const attachments: MessageAttachment[] = [...display.images];
    const edit = Array.isArray(input.attachments) && input.attachments.find(item => item && typeof item === 'object' && 'purpose' in item && item.purpose === 'edit'
        && typeof item.refId === 'string' && /^[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}$/i.test(item.refId));
    if (edit && 'refId' in edit) attachments.push({ refId: edit.refId, purpose: 'edit' });
    const data: MessageData = { version: 1, businessId: input.businessId, parameters: jsonObject(input.parameters),
        ...(typeof input.configRevision === 'string' && input.configRevision ? { configRevision: input.configRevision } : {}),
        ...(typeof input.entry === 'string' && input.entry ? { entry: input.entry } : {}),
        skills: selections(input.skills), tools: selections(input.tools), attachments,
        ...(display.tags.length ? { display: { tags: display.tags } } : {}) };
    if (JSON.stringify(data).length > 100000) throw new Error('消息参数过大，请使用文件引用');
    return data;
}
/** Read new records and the earlier tags/images-only format. Never recover typed values from labels. */
export function normalizeMessageData(raw: unknown): MessageData | undefined {
    if (typeof raw === 'string') {
        if (raw.length > 100000) return undefined;
        try { raw = JSON.parse(raw); } catch { return undefined; }
    }
    if (!raw || typeof raw !== 'object') return undefined;
    const value = raw as Partial<MessageData & SubmissionSnapshot>;
    if (value.version !== 1) return undefined;
    try {
        if (typeof value.businessId === 'string' && value.businessId && value.businessId.length <= 160) {
            return createMessageData({ businessId: value.businessId, configRevision: value.configRevision, entry: value.entry, parameters: value.parameters ?? {},
                skills: value.skills, tools: value.tools, attachments: value.attachments, tags: value.display?.tags });
        }
        if (!Array.isArray(value.tags) && !Array.isArray(value.images)) return undefined;
        const legacy = normalizeSubmission(value);
        return legacy ? createMessageData({ businessId: 'legacy', parameters: {}, tags: legacy.tags, attachments: legacy.images }) : undefined;
    } catch { return undefined; }
}
export function messageDataTags(data: MessageData): SubmissionTag[] {
    if (data.display?.tags.length) return data.display.tags;
    return [
        ...Object.entries(data.parameters).map(([label, value]) => ({ label, value: typeof value === 'string' ? value : JSON.stringify(value), kind: 'parameter' as const })),
        ...data.skills.map(skill => ({ label: '技能', value: skill.label, kind: 'skill' as const })),
        ...data.tools.map(tool => ({ label: '工具', value: tool.label, kind: 'tool' as const })),
    ];
}
