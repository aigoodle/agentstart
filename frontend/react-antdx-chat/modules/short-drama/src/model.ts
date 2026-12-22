export type ShotStatus = 'draft' | 'ready' | 'approved';
export interface Character {
    id: string;
    name: string;
    role: string;
    motivation: string;
    arc: string;
    appearance: string;
    wardrobe: string;
    voice: string;
    relationship: string;
    image: string;
}
export interface LocationAsset {
    id: string;
    name: string;
    description: string;
    props: string;
}
export interface MediaRef {
    artifactId: string;
    kind: 'image' | 'video';
}
export interface RenderVersion {
    artifactId: string;
    createdAt: number;
    duration: number;
    ratio: DramaProject['ratio'];
}
export interface Shot {
    media?: MediaRef;
    sample?: 'watch' | 'letter' | 'postman';
    id: string;
    title: string;
    sceneId: string;
    characterIds: string[];
    duration: number;
    framing: string;
    camera: string;
    action: string;
    dialogue: string;
    sound: string;
    image: string;
    status: ShotStatus;
    x: number;
    y: number;
}
export interface Episode {
    renders?: RenderVersion[];
    muted?: boolean;
    subtitles?: boolean;
    id: string;
    title: string;
    targetSeconds: number;
    hook: string;
    conflict: string;
    twist: string;
    cliffhanger: string;
    script: string;
    shots: Shot[];
}
export interface DramaProject {
    version: 1;
    id: string;
    title: string;
    format: 'series' | 'short';
    ratio: '9:16' | '16:9' | '1:1';
    genre: string;
    audience: string;
    style: string;
    logline: string;
    world: string;
    synopsis: string;
    characters: Character[];
    scenes: LocationAsset[];
    episodes: Episode[];
}
export interface Issue {
    level: 'error' | 'warning';
    target: string;
    message: string;
    episodeId?: string;
    shotId?: string;
}
export const uid = () => crypto.randomUUID();
export const newCharacter = (): Character => ({
    id: uid(),
    name: '新人物',
    role: '',
    motivation: '',
    arc: '',
    appearance: '',
    wardrobe: '',
    voice: '',
    relationship: '',
    image: '',
});
export const newScene = (): LocationAsset => ({ id: uid(), name: '新场景', description: '', props: '' });
export const newEpisode = (): Episode => ({
    id: uid(),
    title: '新的一集',
    targetSeconds: 90,
    hook: '',
    conflict: '',
    twist: '',
    cliffhanger: '',
    script: '',
    shots: [],
});
export const newShot = (index: number, sceneId = ''): Shot => ({
    id: uid(),
    title: `镜头 ${index + 1}`,
    sceneId,
    characterIds: [],
    duration: 5,
    framing: '中景',
    camera: '固定',
    action: '',
    dialogue: '',
    sound: '',
    image: '',
    status: 'draft',
    x: 70 + index * 320,
    y: 120,
});
export function createProject(demo = false): DramaProject {
    const p: DramaProject = {
        version: 1,
        id: uid(),
        title: '未命名作品',
        format: 'series',
        ratio: '9:16',
        genre: '都市悬疑',
        audience: '',
        style: '',
        logline: '',
        world: '',
        synopsis: '',
        characters: [],
        scenes: [],
        episodes: [newEpisode()],
    };
    if (!demo) return p;
    p.title = '午夜来信';
    p.audience = '喜欢都市悬疑与人物反转的年轻观众';
    p.style = '冷蓝夜景，胶片颗粒，克制的表演；暖色只出现在旧日记忆';
    p.logline = '一名修复旧物的女孩，收到三年前失踪的自己寄来的信。';
    p.world = '当代沿江旧城。每天午夜，停业的邮局会送出一封没有邮戳的信。信只能预告未来，不能更改已经发生的事实。';
    p.synopsis =
        '林夏试图用来信寻找失踪的姐姐，却发现每封信都在抹去她的一段记忆。邮递员陈默知道信件的代价，而最后一封信要求她在真相和亲人之间作出选择。';
    const a = {
        ...newCharacter(),
        name: '林夏',
        role: '旧物修复师 / 女主',
        motivation: '找到失踪的姐姐',
        arc: '从依赖来信到主动承担选择的代价',
        appearance: '26 岁，黑色齐肩短发，左眼下一颗小痣',
        wardrobe: '灰蓝工作服，银色手表',
        voice: '中低音，语速偏慢，紧张时停顿',
        relationship: '与陈默互相试探，姐姐是她唯一的家人',
    };
    const b = {
        ...newCharacter(),
        name: '陈默',
        role: '夜班邮递员',
        motivation: '阻止林夏打开最后一封信',
        arc: '从隐瞒到坦白',
        appearance: '30 岁，清瘦，右眉有浅疤',
        wardrobe: '深绿邮差制服，旧皮包',
        voice: '低沉，短句',
        relationship: '曾答应林夏的姐姐保护她',
    };
    p.characters = [a, b];
    const scene = {
        ...newScene(),
        name: '旧物修复店',
        description: '临街木门，窗外雨夜，台灯提供暖光；墙上时钟停在 23:59',
        props: '无邮戳信封、银色手表、修复台',
    };
    p.scenes = [scene];
    const beats = [
        [
            '没有邮戳的信',
            '信封上的寄件人竟是林夏自己。',
            '陌生来信准确描述店内下一秒发生的事。',
            '信中提到了失踪三年的姐姐。',
            '门外的人说：别相信明天的你。',
        ],
        [
            '雨中的邮差',
            '陈默的皮包里装着同样的信封。',
            '林夏追问信的来源，陈默坚持收回信。',
            '陈默拿出只有姐姐拥有的钥匙。',
            '邮局监控里，林夏昨夜也出现过。',
        ],
        [
            '被删除的昨天',
            '手机相册少了一整年的照片。',
            '林夏用录像记录自己，防止记忆被抹去。',
            '录像中的自己请求她不要再追查。',
            '最后一封信从门缝里滑了进来。',
        ],
    ];
    p.episodes = beats.map(([title, hook, conflict, twist, cliffhanger], i) => ({
        ...newEpisode(),
        title,
        hook,
        conflict,
        twist,
        cliffhanger,
        targetSeconds: 30,
        script: `【旧物修复店 / 夜 / 内】\n${hook}\n林夏：这不可能。\n${conflict}\n${twist}\n${cliffhanger}`,
        shots: i
            ? []
            : [
                  {
                      ...newShot(0, scene.id),
                      sample: 'watch',
                      title: '午夜，修复店',
                      duration: 6,
                      framing: '远景',
                      camera: '缓慢推进',
                      action: '雨水划过玻璃。林夏在台灯下修复手表，钟声响起。',
                      characterIds: [a.id],
                      sound: '雨声，钟声',
                      y: 120,
                  },
                  {
                      ...newShot(1, scene.id),
                      sample: 'letter',
                      title: '自己的名字',
                      duration: 8,
                      framing: '特写',
                      camera: '俯拍',
                      action: '她翻过无邮戳的信封，寄件人一栏赫然写着林夏。',
                      characterIds: [a.id],
                      dialogue: '林夏：这字……是我写的。',
                      sound: '纸张摩擦，低频氛围',
                      y: 120,
                  },
                  {
                      ...newShot(2, scene.id),
                      sample: 'postman',
                      title: '门外的警告',
                      duration: 10,
                      framing: '近景',
                      camera: '手持微晃',
                      action: '林夏猛地抬头，门外站着一位浑身湿透的邮差。',
                      characterIds: [a.id, b.id],
                      dialogue: '陈默：别相信明天的你。',
                      sound: '敲门三声，雨声骤停',
                      y: 120,
                  },
              ],
    }));
    return p;
}
export function editShot(shot: Shot, patch: Partial<Shot>): Shot {
    const contentChanged = Object.keys(patch).some(
        (k) =>
            !['x', 'y', 'status'].includes(k) &&
            JSON.stringify(shot[k as keyof Shot]) !== JSON.stringify(patch[k as keyof Shot]),
    );
    return { ...shot, ...patch, status: contentChanged ? 'draft' : (patch.status ?? shot.status) };
}
export function removeAsset(p: DramaProject, kind: 'characters' | 'scenes', id: string): DramaProject {
    return {
        ...p,
        [kind]: p[kind].filter((a) => a.id !== id),
        episodes: p.episodes.map((e) => ({
            ...e,
            shots: e.shots.map((s) =>
                kind === 'characters' && s.characterIds.includes(id)
                    ? editShot(s, { characterIds: s.characterIds.filter((c) => c !== id) })
                    : kind === 'scenes' && s.sceneId === id
                      ? editShot(s, { sceneId: '' })
                      : s,
            ),
        })),
    };
}
export function invalidateShots(p: DramaProject, kind: 'characters' | 'scenes', id: string): DramaProject {
    return {
        ...p,
        episodes: p.episodes.map((e) => ({
            ...e,
            shots: e.shots.map((s) =>
                (kind === 'characters' ? s.characterIds.includes(id) : s.sceneId === id)
                    ? { ...s, status: 'draft' }
                    : s,
            ),
        })),
    };
}
export function moveItem<T>(items: T[], index: number, delta: number): T[] {
    const next = [...items];
    if (index + delta < 0 || index + delta >= items.length) return next;
    [next[index], next[index + delta]] = [next[index + delta], next[index]];
    return next;
}
export const episodeDuration = (e: Episode) => e.shots.reduce((sum, s) => sum + s.duration, 0);
export function shotErrors(p: DramaProject, s: Shot): string[] {
    return [
        !s.title.trim() && '填写镜头名称',
        !s.action.trim() && '填写画面动作',
        !p.scenes.some((a) => a.id === s.sceneId) && '绑定场景',
    ].filter((s): s is string => Boolean(s));
}
export function checkProject(p: DramaProject): Issue[] {
    const issues: Issue[] = [];
    const add = (level: Issue['level'], target: string, message: string, episodeId?: string, shotId?: string) =>
        issues.push({ level, target, message, episodeId, shotId });
    if (!p.title.trim()) add('error', '项目设定', '填写作品名称');
    if (!p.logline.trim() || !p.synopsis.trim()) add('warning', '项目设定', '补齐一句话故事与剧情总纲');
    p.characters.forEach((c) => {
        if (!c.name.trim() || !c.appearance.trim())
            add('error', '人物与场景', `人物「${c.name || '未命名'}」缺少姓名或固定外观`);
        if (!c.image) add('warning', '人物与场景', `人物「${c.name}」尚未添加参考图`);
    });
    if (!p.episodes.length) add('error', '剧情与剧集', '至少创建一集');
    p.episodes.forEach((e, i) => {
        const label = `第 ${i + 1} 集`;
        if (!e.hook.trim() || !e.script.trim()) add('error', label, '补齐开场钩子与剧本', e.id);
        if (p.format === 'series' && !e.cliffhanger.trim()) add('warning', label, '补齐结尾悬念', e.id);
        if (!e.shots.length) add('error', label, '尚未创建分镜', e.id);
        else if (Math.abs(episodeDuration(e) - e.targetSeconds) > e.targetSeconds * 0.2)
            add('warning', label, `分镜 ${episodeDuration(e)} 秒，与目标 ${e.targetSeconds} 秒偏差超过 20%`, e.id);
        e.shots.forEach((s, n) => {
            shotErrors(p, s).forEach((error) => add('error', `${label} · 镜头 ${n + 1}`, error, e.id, s.id));
            if (s.status !== 'approved') add('warning', `${label} · 镜头 ${n + 1}`, '分镜方案尚未审定', e.id, s.id);
        });
    });
    return issues;
}
export function shotPrompt(p: DramaProject, s: Shot) {
    const scene = p.scenes.find((a) => a.id === s.sceneId);
    return [
        `画幅：${p.ratio}；风格：${p.style || '未设定'}`,
        `场景：${scene ? `${scene.name}。${scene.description}。道具：${scene.props}` : '未绑定'}`,
        ...s.characterIds
            .map((id) => p.characters.find((c) => c.id === id))
            .filter((c): c is Character => Boolean(c))
            .map((c) => `人物 ${c.name}：${c.appearance}；服装：${c.wardrobe}；声线：${c.voice}`),
        `${s.framing}；${s.camera}；${s.duration} 秒`,
        `动作：${s.action}`,
        s.dialogue && `对白：${s.dialogue}`,
        s.sound && `声音：${s.sound}`,
    ]
        .filter(Boolean)
        .join('\n');
}
export function exportMarkdown(p: DramaProject) {
    return [
        `# ${p.title}`,
        `${p.format === 'series' ? '连续短剧' : '短视频'} / ${p.ratio} / ${p.genre}`,
        `> 前期制作方案，不含已渲染视频。`,
        `## 项目设定\n${p.logline}\n\n受众：${p.audience}\n风格：${p.style}\n世界观：${p.world}\n\n${p.synopsis}`,
        '## 人物设定',
        ...p.characters.map(
            (c) =>
                `### ${c.name}\n身份：${c.role}\n动机：${c.motivation}\n弧光：${c.arc}\n外观：${c.appearance}\n服装：${c.wardrobe}\n声线：${c.voice}\n关系：${c.relationship}\n参考图：${c.image ? '见 JSON 方案' : '待补充'}`,
        ),
        '## 场景资产',
        ...p.scenes.map((s) => `### ${s.name}\n${s.description}\n道具：${s.props}`),
        ...p.episodes.flatMap((e, i) => [
            `## 第 ${i + 1} 集 · ${e.title}\n目标 ${e.targetSeconds} 秒 / 分镜 ${episodeDuration(e)} 秒\n开场：${e.hook}\n冲突：${e.conflict}\n反转：${e.twist}\n悬念：${e.cliffhanger}\n\n${e.script}`,
            ...e.shots.map(
                (s, n) => `### 镜头 ${n + 1} · ${s.title}\n状态：${statusLabel[s.status]}\n${shotPrompt(p, s)}`,
            ),
        ]),
        '## 制作检查',
        ...checkProject(p).map((i) => `- ${i.level === 'error' ? '待补齐' : '建议'} / ${i.target}：${i.message}`),
    ].join('\n\n');
}
export const statusLabel: Record<ShotStatus, string> = { draft: '草稿', ready: '待制作', approved: '已审定' };
export function exportCsv(p: DramaProject) {
    const cell = (v: unknown) => {
        const s = String(v);
        return `"${/^[\s]*[=+@-]/.test(s) ? "'" : ''}${s.replaceAll('"', '""')}"`;
    };
    return (
        '\ufeff' +
        [
            [
                '剧集',
                '镜号',
                '镜头',
                '时长(秒)',
                '场景',
                '人物',
                '景别',
                '运镜',
                '动作',
                '对白',
                '声音',
                '状态',
                '提示词',
            ],
            ...p.episodes.flatMap((e, i) =>
                e.shots.map((s, n) => [
                    i + 1,
                    n + 1,
                    s.title,
                    s.duration,
                    p.scenes.find((a) => a.id === s.sceneId)?.name ?? '',
                    s.characterIds.map((id) => p.characters.find((c) => c.id === id)?.name ?? '').join('、'),
                    s.framing,
                    s.camera,
                    s.action,
                    s.dialogue,
                    s.sound,
                    statusLabel[s.status],
                    shotPrompt(p, s),
                ]),
            ),
        ]
            .map((row) => row.map(cell).join(','))
            .join('\r\n')
    );
}
// Import is a trust boundary: reject malformed data before using it in the editor.
export function restoreProject(raw: unknown): DramaProject {
    const obj = (v: unknown): Record<string, unknown> => {
        if (!v || typeof v !== 'object' || Array.isArray(v)) throw Error('方案字段格式错误');
        return v as Record<string, unknown>;
    };
    const str = (v: unknown, max = 30000): string => {
        if (typeof v !== 'string' || v.length > max) throw Error('方案文本无效或过长');
        return v;
    };
    const num = (v: unknown, min: number, max: number): number => {
        if (typeof v !== 'number' || !Number.isFinite(v) || v < min || v > max) throw Error('方案数值超出范围');
        return v;
    };
    const arr = (v: unknown, max: number): unknown[] => {
        if (!Array.isArray(v) || v.length > max) throw Error('方案列表无效或数量超限');
        return v;
    };
    const pick = (o: Record<string, unknown>, keys: string[]) => Object.fromEntries(keys.map((k) => [k, str(o[k])]));
    const image = (v: unknown) => {
        const s = str(v, 2800000);
        if (s && !/^data:image\/(png|jpeg|webp);base64,[a-zA-Z0-9+/]+=*$/.test(s))
            throw Error('参考图必须是 PNG、JPEG 或 WebP 内嵌图片');
        return s;
    };
    const p = obj(raw);
    if (p.version !== 1) throw Error('不支持的方案版本');
    if (!['series', 'short'].includes(String(p.format)) || !['9:16', '16:9', '1:1'].includes(String(p.ratio)))
        throw Error('作品类型或画幅无效');
    const ids = new Set<string>();
    const id = (v: unknown) => {
        const s = str(v, 100);
        if (!s || ids.has(s)) throw Error('方案 ID 重复或为空');
        ids.add(s);
        return s;
    };
    const characters = arr(p.characters, 50).map((v) => {
        const c = obj(v);
        return {
            ...pick(c, ['name', 'role', 'motivation', 'arc', 'appearance', 'wardrobe', 'voice', 'relationship']),
            id: id(c.id),
            image: image(c.image),
        } as Character;
    });
    const scenes = arr(p.scenes, 100).map((v) => {
        const s = obj(v);
        return { ...pick(s, ['name', 'description', 'props']), id: id(s.id) } as LocationAsset;
    });
    const artifactId = (value: unknown) => {
        const parsed = str(value, 64);
        if (!/^(?:[1-9][0-9]{0,18}|[a-f0-9]{64})$/.test(parsed)) throw Error('成果编号无效');
        return parsed;
    };
    const media = (value: unknown): MediaRef => {
        const item = obj(value);
        if (item.kind !== 'image' && item.kind !== 'video') throw Error('镜头素材类型无效');
        return { artifactId: artifactId(item.artifactId), kind: item.kind };
    };
    const renders = (value: unknown) =>
        arr(value, 20).map((item) => {
            const render = obj(item);
            if (render.ratio !== '9:16' && render.ratio !== '16:9' && render.ratio !== '1:1')
                throw Error('成片画幅无效');
            return {
                artifactId: artifactId(render.artifactId),
                ratio: render.ratio,
                createdAt: num(render.createdAt, 1, Number.MAX_SAFE_INTEGER),
                duration: num(render.duration, 1, 120),
            };
        });
    const episodes = arr(p.episodes, 100).map((v) => {
        const e = obj(v);
        return {
            ...pick(e, ['title', 'hook', 'conflict', 'twist', 'cliffhanger', 'script']),
            id: id(e.id),
            targetSeconds: num(e.targetSeconds, 1, 7200),
            ...(typeof e.muted === 'boolean' ? { muted: e.muted } : {}),
            ...(typeof e.subtitles === 'boolean' ? { subtitles: e.subtitles } : {}),
            ...(e.renders === undefined ? {} : { renders: renders(e.renders) }),
            shots: arr(e.shots, 200).map((v) => {
                const s = obj(v);
                const sceneId = str(s.sceneId, 100);
                const characterIds = arr(s.characterIds, 50).map((v) => str(v, 100));
                if (
                    (sceneId && !scenes.some((a) => a.id === sceneId)) ||
                    characterIds.some((cid) => !characters.some((c) => c.id === cid)) ||
                    new Set(characterIds).size !== characterIds.length
                )
                    throw Error('镜头引用了不存在或重复的资产');
                if (!['draft', 'ready', 'approved'].includes(String(s.status))) throw Error('镜头状态无效');
                return {
                    ...pick(s, ['title', 'framing', 'camera', 'action', 'dialogue', 'sound']),
                    id: id(s.id),
                    sceneId,
                    characterIds,
                    image: image(s.image),
                    ...(s.media === undefined ? {} : { media: media(s.media) }),
                    ...(s.sample === 'watch' || s.sample === 'letter' || s.sample === 'postman'
                        ? { sample: s.sample }
                        : {}),
                    status: s.status,
                    duration: num(s.duration, 1, 600),
                    x: num(s.x, 0, 20000),
                    y: num(s.y, 0, 20000),
                } as Shot;
            }),
        } as Episode;
    });
    return {
        ...pick(p, ['title', 'genre', 'audience', 'style', 'logline', 'world', 'synopsis']),
        version: 1,
        id: id(p.id),
        format: p.format,
        ratio: p.ratio,
        characters,
        scenes,
        episodes,
    } as DramaProject;
}
