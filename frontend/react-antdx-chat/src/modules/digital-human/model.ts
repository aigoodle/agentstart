export type FrameRatio = '9:16' | '16:9' | '1:1';
export interface SubtitleStyle {
    enabled: boolean; color: string; background: string; stroke: boolean;
    fontSize: number; bottom: number;
}
export interface DigitalHumanProject {
    version: 1; title: string; actorId: string; customPhoto: string | null;
    script: string; ratio: FrameRatio; background: string; actorScale: number;
    subtitle: SubtitleStyle; headline: string; rate: number; volume: number; voice: string;
}
export const subtitleStyles = [
    { id: 'classic', label: '经典白字', color: '#ffffff', background: 'transparent', stroke: true },
    { id: 'dark', label: '深色底条', color: '#ffffff', background: '#111827dd', stroke: false },
    { id: 'yellow', label: '醒目黄字', color: '#ffe543', background: 'transparent', stroke: true },
    { id: 'light', label: '简洁黑字', color: '#172334', background: '#fffffff0', stroke: false },
    { id: 'coral', label: '珊瑚强调', color: '#ff8e82', background: '#231d2bc9', stroke: false },
    { id: 'blue', label: '清新蓝字', color: '#8bdcff', background: 'transparent', stroke: true },
];
export function createProject(): DigitalHumanProject {
    return { version: 1, title: '我的数字人作品', actorId: 'presenter', customPhoto: null,
        script: '大家好，欢迎来到我们的品牌工作室。今天，和我一起了解产品背后的故事，让每一个好想法，都被更多人看见。',
        ratio: '9:16', background: 'original', actorScale: 100,
        subtitle: { enabled: true, ...subtitleStyles[0], fontSize: 48, bottom: 16 },
        headline: '', rate: 1, volume: .8, voice: '' };
}
export function validateProject(project: DigitalHumanProject) {
    if (!project.title.trim()) return '请先填写作品名称。';
    if (!project.script.trim()) return '请先填写口播文案。';
    if (project.script.length > 2000) return '口播文案请控制在 2000 字以内。';
    return '';
}
/** Keep local, unused photo data out of persisted conversation snapshots. */
export function prepareCreation(project: DigitalHumanProject) {
    const error = validateProject(project);
    if (error) throw new Error(error);
    if (project.actorId === 'custom') throw new Error('自定义人物图片尚未接入素材存储，请选择内置数字人后创建，或导出方案保留照片。');
    const snapshot = restoreProject({ ...project, title: project.title.trim(), script: project.script.trim(), customPhoto: null });
    return { title: `${snapshot.title} · 数字人创作`, input: snapshot.script, snapshot: { project: snapshot } };
}
export function buildCaptions(script: string, rate = 1) {
    const parts = (script.match(/[^。！？；\n]+[。！？；]?/g) ?? []).flatMap(sentence => sentence.trim().match(/.{1,18}/gu) ?? []);
    let start = 0;
    return parts.map(text => {
        const duration = Math.max(1.2, [...text].length / (4.3 * Math.min(1.5, Math.max(.5, rate))));
        const caption = { text, start, end: start + duration };
        start += duration;
        return caption;
    });
}
export function projectDuration(project: Pick<DigitalHumanProject, 'script' | 'rate'>) {
    const captions = buildCaptions(project.script, project.rate);
    return captions.at(-1)?.end ?? 0;
}
export function srtTime(seconds: number) {
    const ms = Math.round(Math.max(0, seconds) * 1000);
    return `${String(Math.floor(ms / 3600000)).padStart(2, '0')}:${String(Math.floor(ms / 60000) % 60).padStart(2, '0')}:${String(Math.floor(ms / 1000) % 60).padStart(2, '0')},${String(ms % 1000).padStart(3, '0')}`;
}
export function exportSrt(project: DigitalHumanProject) {
    return buildCaptions(project.script, project.rate).map((caption, index) => `${index + 1}\n${srtTime(caption.start)} --> ${srtTime(caption.end)}\n${caption.text}\n`).join('\n');
}
/** Strictly restore the editable fields; unknown schema versions are never silently interpreted. */
export function restoreProject(raw: unknown): DigitalHumanProject {
    if (!raw || typeof raw !== 'object') throw new Error('无法读取数字人草稿。');
    const p = raw as DigitalHumanProject;
    const color = (value: unknown) => typeof value === 'string' && /^(#[0-9a-f]{6}([0-9a-f]{2})?|transparent)$/i.test(value);
    const within = (value: unknown, min: number, max: number) => typeof value === 'number' && Number.isFinite(value) && value >= min && value <= max;
    if (p.version !== 1 || typeof p.title !== 'string' || p.title.length > 80 || !['presenter', 'travel', 'custom'].includes(p.actorId)
        || typeof p.script !== 'string' || p.script.length > 2000 || !['9:16', '16:9', '1:1'].includes(p.ratio)
        || (p.background !== 'original' && !color(p.background)) || !within(p.actorScale, 70, 140)
        || typeof p.headline !== 'string' || p.headline.length > 80 || !within(p.rate, .5, 1.5) || !within(p.volume, 0, 1)
        || typeof p.voice !== 'string' || !p.subtitle || !within(p.subtitle.fontSize, 24, 80) || !within(p.subtitle.bottom, 5, 45)
        || typeof p.subtitle.enabled !== 'boolean' || typeof p.subtitle.stroke !== 'boolean' || !color(p.subtitle.color) || !color(p.subtitle.background)
        || (p.customPhoto !== null && (typeof p.customPhoto !== 'string' || !/^data:image\/(png|jpeg|webp);base64,/.test(p.customPhoto)))) {
        throw new Error('数字人草稿格式不正确。');
    }
    if (p.actorId === 'custom' && !p.customPhoto) throw new Error('草稿缺少自定义人物图片。');
    return { ...createProject(), ...p, subtitle: { ...p.subtitle } };
}
export interface ProjectHistory { past: DigitalHumanProject[]; present: DigitalHumanProject; future: DigitalHumanProject[] }
export function editProject(history: ProjectHistory, next: DigitalHumanProject): ProjectHistory {
    return { past: [...history.past, history.present].slice(-40), present: next, future: [] };
}
export function undoProject(history: ProjectHistory): ProjectHistory {
    const previous = history.past.at(-1);
    return previous ? { past: history.past.slice(0, -1), present: previous, future: [history.present, ...history.future] } : history;
}
export function redoProject(history: ProjectHistory): ProjectHistory {
    const next = history.future[0];
    return next ? { past: [...history.past, history.present], present: next, future: history.future.slice(1) } : history;
}
/** A server adapter will implement video generation; local preview never claims lip-sync output. */
export interface DigitalHumanRenderer {
    render(project: DigitalHumanProject, signal: AbortSignal): Promise<{ videoUrl: string; subtitleUrl?: string }>;
}
