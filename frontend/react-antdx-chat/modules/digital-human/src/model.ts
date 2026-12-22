import voiceCatalog from './speakers.json';

export type FrameRatio = '9:16' | '16:9' | '1:1';
export const directionLimit = 500;
export interface SubtitleStyle {
    enabled: boolean; color: string; background: string; stroke: boolean;
    fontSize: number; bottom: number;
}
export interface DigitalHumanProject {
    version: 1; title: string; actorId: string; customPhoto: string | null;
    portraitId?: string; portraitName?: string; speaker: string;
    videoModelId?: string;
    script: string; direction: string; ratio: FrameRatio; background: string; actorScale: number;
    subtitle: SubtitleStyle; headline: string;
    /** Device speech preview only. Retain the v1 field names for existing drafts. */
    rate: number; volume: number; voice: string;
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
        speaker: defaultSpeaker, script: '大家好，欢迎来到我们的品牌工作室。今天，和我一起了解产品背后的故事，让每一个好想法，都被更多人看见。',
        direction: '', ratio: '9:16', background: 'original', actorScale: 100,
        subtitle: { enabled: true, ...subtitleStyles[0], fontSize: 48, bottom: 16 },
        headline: '', rate: 1, volume: .8, voice: '' };
}
export function freshProject(draft: DigitalHumanProject): DigitalHumanProject {
    const defaults = createProject();
    return { ...defaults, speaker: draft.speaker, ...(draft.videoModelId ? { videoModelId: draft.videoModelId } : {}), ratio: draft.ratio,
        actorId: draft.actorId === 'custom' ? defaults.actorId : draft.actorId, script: '' };
}
export function validateProject(project: DigitalHumanProject) {
    if (!project.title.trim()) return '请先填写作品名称。';
    if (!project.script.trim()) return '请先填写口播文案。';
    if (project.script.length > 2000) return '口播文案请控制在 2000 字以内。';
    if (project.direction?.length > directionLimit) return `表演提示词请控制在 ${directionLimit} 字以内。`;
    return '';
}
/** Keep local, unused photo data out of persisted conversation snapshots. */
export function prepareCreation(project: DigitalHumanProject) {
    const error = validateProject(project);
    if (error) throw new Error(error);
    if (project.actorId === 'custom' && !project.portraitId) throw new Error('请先将本地照片上传至素材库，完成素材存储后再生成。');
    const snapshot = submittedProject({ ...project, title: project.title.trim(), script: project.script.trim() });
    return { title: `${snapshot.title} · 数字人创作`, input: snapshot.script, snapshot: { project: snapshot } };
}
export function submittedProject(project: DigitalHumanProject) {
    const snapshot = restoreProject({ ...project, customPhoto: null });
    snapshot.direction = snapshot.direction.trim();
    if (snapshot.actorId !== 'custom') {
        delete snapshot.portraitId;
        delete snapshot.portraitName;
    }
    if (!snapshot.videoModelId) delete snapshot.videoModelId;
    return snapshot;
}
export function buildCaptions(script: string) {
    const parts = (script.match(/[^。！？；\n]+[。！？；]?/g) ?? []).flatMap(sentence => sentence.trim().match(/.{1,18}/gu) ?? []);
    let start = 0;
    return parts.map(text => {
        const duration = Math.max(1.2, [...text].length / 4.3);
        const caption = { text, start, end: start + duration };
        start += duration;
        return caption;
    });
}
export function projectDuration(project: Pick<DigitalHumanProject, 'script'>) {
    const captions = buildCaptions(project.script);
    return captions.at(-1)?.end ?? 0;
}
export function srtTime(seconds: number) {
    const ms = Math.round(Math.max(0, seconds) * 1000);
    return `${String(Math.floor(ms / 3600000)).padStart(2, '0')}:${String(Math.floor(ms / 60000) % 60).padStart(2, '0')}:${String(Math.floor(ms / 1000) % 60).padStart(2, '0')},${String(ms % 1000).padStart(3, '0')}`;
}
export function timedCaptions(project: DigitalHumanProject, seconds = 0) {
    const captions = buildCaptions(project.script);
    const scale = seconds > 0 && captions.length ? seconds / captions.at(-1)!.end : 1;
    return captions.map(({ text, start, end }) => ({ text, start: start * scale, end: end * scale }));
}
export function exportSrt(project: DigitalHumanProject, seconds = 0) {
    return timedCaptions(project, seconds).map((caption, index) => `${index + 1}\n${srtTime(caption.start)} --> ${srtTime(caption.end)}\n${caption.text}\n`).join('\n');
}
/** Strictly restore the editable fields; unknown schema versions are never silently interpreted. */
export function restoreProject(raw: unknown): DigitalHumanProject {
    if (!raw || typeof raw !== 'object') throw new Error('无法读取数字人草稿。');
    const p = raw as DigitalHumanProject;
    const color = (value: unknown) => typeof value === 'string' && /^(#[0-9a-f]{6}([0-9a-f]{2})?|transparent)$/i.test(value);
    const within = (value: unknown, min: number, max: number) => typeof value === 'number' && Number.isFinite(value) && value >= min && value <= max;
    if (p.version !== 1 || typeof p.title !== 'string' || p.title.length > 80 || !['presenter', 'travel', 'custom'].includes(p.actorId)
        || typeof p.script !== 'string' || p.script.length > 2000 || !['9:16', '16:9', '1:1'].includes(p.ratio)
        || (p.direction !== undefined && (typeof p.direction !== 'string' || p.direction.length > directionLimit))
        || (p.background !== 'original' && !color(p.background)) || !within(p.actorScale, 70, 140)
        || typeof p.headline !== 'string' || p.headline.length > 80 || !within(p.rate, .5, 1.5) || !within(p.volume, 0, 1)
        || typeof p.voice !== 'string' || !p.subtitle || !within(p.subtitle.fontSize, 24, 80) || !within(p.subtitle.bottom, 5, 45)
        || typeof p.subtitle.enabled !== 'boolean' || typeof p.subtitle.stroke !== 'boolean' || !color(p.subtitle.color) || !color(p.subtitle.background)
        || (p.customPhoto !== null && (typeof p.customPhoto !== 'string' || !/^data:image\/(png|jpeg|webp);base64,/.test(p.customPhoto)))) {
        throw new Error('数字人草稿格式不正确。');
    }
    if (p.speaker !== undefined && !isSpeaker(p.speaker)) throw new Error('请选择有效的配音音色。');
    if (p.videoModelId !== undefined && (typeof p.videoModelId !== 'string' || !/^[a-zA-Z0-9_-]{1,128}$/.test(p.videoModelId)))
        throw new Error('视频模型编号无效，请重新选择。');
    if (p.portraitId !== undefined && (typeof p.portraitId !== 'string' || !/^(?:[1-9][0-9]{0,18}|[a-f0-9]{64})$/.test(p.portraitId))) throw new Error('人物素材编号无效。');
    if (p.portraitName !== undefined && (typeof p.portraitName !== 'string' || p.portraitName.length > 255)) throw new Error('人物名称无效。');
    if (p.actorId === 'custom' && !p.customPhoto && !p.portraitId) throw new Error('草稿缺少自定义人物图片。');
    return { ...createProject(), ...p, direction: p.direction ?? '', speaker: p.speaker ?? speakers[0].id, subtitle: { ...p.subtitle } };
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

export const defaultSpeaker = 'auto';
export const aiStyles = [
    { id: defaultSpeaker, name: '自动匹配', direction: '根据人物、场景和台词自动选择自然的表达方式' },
    { id: 'ai-chat', name: '轻松聊天', direction: '像跟朋友分享，语调轻松，留出对话感' },
    { id: 'ai-sales', name: '热情推荐', direction: '开场有活力，亮点前稍停，邀请时真诚亲切' },
    { id: 'ai-explain', name: '清晰讲解', direction: '层次清楚，关键词放慢并稍加重音，句间留白' },
    { id: 'ai-story', name: '温柔叙述', direction: '柔和有温度，转折处自然换气，尾句轻缓收住' },
];
export const aiStyle = (id: string) => aiStyles.find(style => style.id === id);
export const speechPace = (id: string) => aiStyle(id) ? 'AI 自动' : '常速';
export const speakers = voiceCatalog.map(item => ({
    ...item,
    label: `${item.name} · ${item.tone}${item.gender}`,
    sample: `https://help-static-aliyun-doc.aliyuncs.com/file-manage-files/zh-CN/${item.sample}`,
}));
export const speakerGroups = [...new Set(speakers.map(item => item.group))];
export const isSpeaker = (id: string) => !!aiStyle(id) || speakers.some(item => item.id === id);
export function speakerName(id: string) {
    const style = aiStyle(id);
    if (style) return id === defaultSpeaker ? 'AI 智能配音' : `AI · ${style.name}`;
    return speakers.find(item => item.id === id)?.label ?? speakers[0].label;
}
export function generationSeconds({ script, speaker }: Pick<DigitalHumanProject, 'script' | 'speaker'>, minimum = 3) {
    if (!script.trim()) return 0;
    return aiStyle(speaker) ? Math.max(minimum, Math.ceil([...script.trim()].length / 4 + .5))
        : Math.ceil(projectDuration({ script }));
}

export function filterSpeakers(query: string, group: string, gender: string) {
    const terms = query.trim().toLowerCase().split(/\s+/);
    return speakers.filter(item => {
        if ((group && item.group !== group) || (gender && item.gender !== gender)) return false;
        const language = item.group === '地方方言' ? (item.tone === '粤语' ? '广东话' : '') : '普通话';
        const text = `${item.label} ${item.group} ${item.scene} ${item.id} ${language}`.toLowerCase();
        return terms.every(term => text.includes(term));
    });
}

/** Keep the entire draft. The user explicitly chooses which take to submit. */
export function scriptTakes(script: string, speaker = speakers[0].id, maximum = 15, minimum = 3) {
    const parts: string[] = [];
    const chars = Array.from(script);
    let from = 0;
    while (from < chars.length) {
        let cut = from, boundary = from;
        for (let end = from + 1; end <= chars.length; end++) {
            const part = chars.slice(from, end).join('');
            const seconds = generationSeconds({ script: part, speaker }, minimum);
            if (seconds > Math.max(minimum, Math.floor(maximum * .8)) || part.length > 200) break;
            cut = end;
            if (seconds >= 7 && /[，。！？、；,.!?;\s]/u.test(chars[end - 1])) boundary = end;
        }
        if (cut < chars.length && boundary > from) cut = boundary;
        // Avoid leaving a final phrase too short for the audio model.
        if (cut < chars.length && chars.length - cut < 120
            && projectDuration({ script: chars.slice(cut).join('') }) < minimum) {
            const remainder = chars.slice(from).join('');
            if (remainder.length <= 200 && generationSeconds({ script: remainder, speaker }, minimum) <= maximum) cut = chars.length;
            else cut = from + Math.ceil((chars.length - from) / 2);
        }
        parts.push(chars.slice(from, cut).join(''));
        from = cut;
    }
    return parts;
}
