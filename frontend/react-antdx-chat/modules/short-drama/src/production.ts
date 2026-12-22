import { newCharacter, newScene, newShot, episodeDuration, restoreProject } from './model';
import type { DramaProject, Episode, Shot } from './model';

export const sizeFor = { '9:16': '720x1280', '16:9': '1280x720', '1:1': '720x720' };
// Local Omni only accepts a fixed set of still sizes. FFmpeg crops to the final ratio.
export const stillSizeFor = { '9:16': '512x768', '16:9': '768x512', '1:1': '512x512' };
// The gateway counts the workflow's framing instruction towards its 4,000 character limit.
export const stillPromptLimit = 3900;
export const hasMedia = (s: Shot) => Boolean(s.media || s.image || s.sample);
export const clock = (s: number) =>
    [Math.floor(s / 60), Math.floor(s % 60)].map((n) => String(n).padStart(2, '0')).join(':');

export function compositionIssue(e: Episode, subtitles: boolean) {
    if (!e.shots.length) return '先添加镜头或从剧本拆镜';
    if (e.shots.length > 24 || episodeDuration(e) > 120) return '每次最多合成 24 个镜头、120 秒，请拆分剧集';
    for (const [i, s] of e.shots.entries()) {
        const name = '镜头 ' + (i + 1);
        if (!hasMedia(s)) return name + ' 缺少画面';
        if (!Number.isInteger(s.duration) || s.duration < 1) return name + ' 时长须为正整数秒';
        if (subtitles && s.dialogue.trim().length > 120) return name + ' 字幕超过 120 字，请精简或关闭字幕';
    }
    return '';
}

export function timeline(p: DramaProject, e: Episode, subtitles: boolean, muted: boolean) {
    const problem = compositionIssue(e, subtitles);
    if (problem) throw Error(problem);
    return {
        title: [p.title.trim().slice(0, 80) || '短剧', e.title.trim().slice(0, 100) || '未命名剧集'].join(' - '),
        ratio: p.ratio,
        muted,
        clips: e.shots.map((s) => {
            if (!s.media) throw Error('请先保存全部镜头素材');
            return {
                artifactId: s.media.artifactId,
                duration: s.duration,
                subtitle: subtitles ? s.dialogue.trim() : '',
            };
        }),
    };
}

export function boardPrompt(p: DramaProject, e: Episode) {
    return JSON.stringify({
        title: p.title,
        style: p.style,
        ratio: p.ratio,
        targetSeconds: Math.min(120, e.targetSeconds),
        episode: e.title,
        script: e.script,
        characters: p.characters.map((c) => ({ name: c.name, role: c.role, appearance: c.appearance })),
        scenes: p.scenes.map((s) => ({ name: s.name, description: s.description })),
    });
}

function field(value: unknown, max: number, required = false) {
    if (typeof value !== 'string' || value.length > max || (required && !value.trim()))
        throw Error('分镜资料不完整或过长，未更改剧本');
    return value.trim();
}

// Review a validated, independent proposal. Never assign IDs, file references or coordinates supplied by a model.
export function proposeBoard(p: DramaProject, e: Episode, data: unknown): DramaProject {
    if (
        !data ||
        typeof data !== 'object' ||
        !('shots' in data) ||
        !Array.isArray(data.shots) ||
        !data.shots.length ||
        data.shots.length > 24
    )
        throw Error('需要 1 至 24 个镜头');
    const characters = [...p.characters],
        scenes = [...p.scenes];
    const shots: Shot[] = data.shots.map((row, i) => {
        if (
            !row ||
            !Array.isArray(row.characters) ||
            row.characters.length > 50 ||
            !Number.isInteger(row.duration) ||
            row.duration < 1 ||
            row.duration > 120
        )
            throw Error('镜头人物或时长无效，请重新拆镜');
        const name = field(row.scene, 100, true);
        let scene = scenes.find((item) => item.name.trim() === name);
        if (!scene) {
            scene = { ...newScene(), name };
            scenes.push(scene);
        }
        const ids = row.characters.map((raw: unknown) => {
            const cast = field(raw, 100, true);
            let character = characters.find((item) => item.name.trim() === cast);
            if (!character) {
                character = { ...newCharacter(), name: cast };
                characters.push(character);
            }
            return character.id;
        });
        return {
            ...newShot(i, scene.id),
            title: field(row.title, 100, true),
            duration: row.duration,
            characterIds: [...new Set<string>(ids)],
            framing: field(row.framing, 60, true),
            camera: field(row.camera, 100),
            action: field(row.action, 2000, true),
            dialogue: field(row.dialogue, 120),
            sound: field(row.sound, 500),
        };
    });
    if (episodeDuration({ ...e, shots }) > 120) throw Error('分镜总长超过 120 秒，请缩短剧本后重试');
    return restoreProject({
        ...p,
        characters,
        scenes,
        episodes: p.episodes.map((item) => (item.id === e.id ? { ...e, shots } : item)),
    });
}

// Keep script text on the device. A standalone scene heading changes the following shots, without consuming time.
export function splitLines(p: DramaProject, e: Episode) {
    let scene = p.scenes[0]?.name.trim() || '默认场景';
    const shots = [];
    for (const raw of e.script.split(/\r?\n/)) {
        const line = raw.trim();
        if (!line) continue;
        const heading = line.match(/^【([^】]+)】$/);
        if (heading) {
            scene = heading[1].split(/[/／]/)[0].trim() || scene;
            continue;
        }
        const speaker = line.match(/^([\p{L}·]{1,12})[：:]\s*(.+)$/u);
        const character = speaker && !['旁白', '画外音', '独白'].includes(speaker[1]) ? speaker[1] : '';
        const cast = p.characters.filter((c) => c.name.trim() && line.includes(c.name)).map((c) => c.name);
        if (character) cast.push(character);
        if (line.length > (speaker ? 120 : 2000))
            throw Error('第 ' + (shots.length + 1) + ' 镜内容过长，请在剧本中分行。');
        shots.push({
            scene,
            characters: [...new Set(cast)],
            title: speaker ? speaker[1] + ' · ' + (shots.length + 1) : Array.from(line).slice(0, 16).join(''),
            action: speaker ? (character ? character + '说话' : scene + '的环境画面') : line,
            framing: character ? '近景' : '中景',
            camera: '固定',
            dialogue: speaker ? line : '',
            sound: '',
        });
    }
    if (!shots.length || shots.length > 24) throw Error('请保留 1 至 24 行动作或对白，场景标题单独一行。');
    const seconds = Math.max(shots.length, Math.min(120, Math.round(e.targetSeconds)));
    return proposeBoard(p, e, {
        shots: shots.map((shot, i) => ({
            ...shot,
            duration: Math.floor(seconds / shots.length) + (i < seconds % shots.length ? 1 : 0),
        })),
    });
}
