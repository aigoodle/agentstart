import type { InvocationValues } from '@agentstart/sdk/invocation';

export type StudioMode =
    | "image"
    | "video"
    | "image-video"
    | "remix"
    | "storyboard";

export function studioTaskType(mode?: StudioMode) {
    if (mode === 'image') return 'image';
    if (mode === 'video' || mode === 'image-video') return 'video';
    return undefined;
}
export function studioTarget(pageId: string) {
    const mode = scenarios.find(item => item.id === pageId)?.mode;
    if (mode === 'image') return { appCode: 'text2image', entry: 'text-to-image' };
    if (mode === 'video' || mode === 'image-video') return {
        appCode: 'text2video', entry: mode === 'image-video' ? 'image-to-video' : 'text-to-video',
    };
}
export interface StudioScenario {
    id: string;
    path: `/${string}`;
    label: string;
    mode: StudioMode;
    description: string;
    prompt: string;
    ratio: string;
    sampleId: string;
}

export const studioGroups = [
    { id: 'image', label: '图片创作', pageId: 'studio' },
    { id: 'video', label: '视频创作', pageId: 'studio-video' },
] as const;

export function studioGroup(mode: StudioMode) {
    return mode === 'image' ? 'image' : 'video';
}

export const whalePrompt = '巨鲸游过云海，红衣旅人在盐湖中仰望。暖阳勾亮鲸的轮廓，水中倒映着远处的雪山。';
export const scenarios: StudioScenario[] = [
    {
        id: "studio",
        path: "/studio",
        label: "文生图创作",
        mode: "image",
        description: "输入描述，可搭配最多 3 张参考图",
        prompt: whalePrompt,
        sampleId: 'whale',
        ratio: "16:9",
    },
    {
        id: "studio-cover",
        path: "/studio/cover",
        label: "自媒体封面",
        mode: "image",
        description: "为社交内容准备构图与封面方向。",
        prompt: "淡紫色空间中的人像封面，柔和窗光，人物居中，背景简洁，在上方留出标题空间。",
        sampleId: 'portrait',
        ratio: "3:4",
    },
    {
        id: "studio-product",
        path: "/studio/product",
        label: "产品视觉海报",
        mode: "image",
        description: "围绕品牌与产品测试视觉方案。",
        prompt: "柑橘气泡水新品海报，石灰岩展台，真实凝露与清晰光影，极简商业摄影。",
        sampleId: 'citrus',
        ratio: "1:1",
    },
    {
        id: "studio-video",
        path: "/studio/video",
        label: "文生视频",
        mode: "video",
        description: "输入镜头描述，也可以添加参考图",
        prompt: "镜头缓慢推近柑橘气泡水，午后阳光照在瓶身水珠上，保持产品主体稳定。",
        sampleId: 'citrus',
        ratio: "16:9",
    },
    {
        id: "studio-image-video",
        path: "/studio/image-video",
        label: "图生视频",
        mode: "image-video",
        description: "单图作首帧，或用多张图合成首帧",
        prompt: "以这张图片为首帧，镜头缓慢推进，保持主体与背景结构一致。",
        sampleId: 'citrus',
        ratio: "16:9",
    },
    {
        id: "studio-remix",
        path: "/studio/remix",
        label: "视频＋文字再创作",
        mode: "remix",
        description: "用文字指令改编视频",
        prompt: "保留原片的产品主体与镜头节奏，将整体视觉调整为温暖的夏日广告风格。",
        sampleId: 'citrus',
        ratio: "16:9",
    },
    {
        id: "studio-storyboard",
        path: "/studio/storyboard",
        label: "短视频分镜规划",
        mode: "storyboard",
        description: "拆分镜头，规划短片节奏",
        prompt: "用三个镜头讲述旅人登顶的一刻。先拍夕阳下的群山，再跟随旅人走向崖边，最后拉远，露出金色云海。",
        sampleId: 'mountain',
        ratio: "16:9",
    },
];
export interface PreviewJob {
    id: string;
    prompt: string;
    mode: StudioMode;
    ratio: string;
    duration: number;
    style: string;
    createdAt: string;
}
export function validateStudioInput(
    mode: StudioMode,
    prompt: string,
    reference: boolean,
) {
    if (!prompt.trim()) return "请先描述要创作的内容。";
    if ((mode === "image-video" || mode === "remix") && !reference)
        return "请上传参考素材，或选择内置演示素材。";
    return "";
}

export const studioRatios = ['16:9', '9:16', '1:1', '3:4'];
export const visualStyles = ['奇幻插画', '商业摄影', '胶片质感', '冷调产品'] as const;
export type VisualStyle = typeof visualStyles[number];
export const studioDurations = [5, 10] as const;
// The studio's Qwen image route accepts up to three ordered inputs.
export const maxReferences = 3;
export const referenceRoles = ['主体', '场景', '风格', '构图', '服饰', '细节'] as const;
export type ReferenceRole = typeof referenceRoles[number];

export function referenceRole(value: unknown, index: number): ReferenceRole {
    return referenceRoles.includes(value as ReferenceRole) ? value as ReferenceRole : referenceRoles[index] ?? '细节';
}

/** One parameter contract for new tasks, full editors, and follow-up turns. */
export function normalizeStudioSettings(pageId: string, values: Record<string, unknown> = {}) {
    const scenario = scenarios.find(item => item.id === pageId);
    if (!scenario) throw new Error('创作功能不可用。');
    return {
        ratio: studioRatios.includes(String(values.ratio)) ? String(values.ratio) : scenario.ratio,
        style: visualStyles.includes(values.style as VisualStyle) ? values.style as VisualStyle : '商业摄影' as VisualStyle,
        duration: Number(studioDurations.find(item => item === Number(values.duration)) ?? studioDurations[0]),
    };
}
export function buildStudioSnapshot(pageId: string, prompt: string, values: Record<string, unknown> = {}) {
    const scenario = scenarios.find(item => item.id === pageId);
    if (!scenario) throw new Error('创作功能不可用。');
    const roles = Array.isArray(values.referenceRoles) ? values.referenceRoles : [];
    const images = scenario.mode === 'image' && Array.isArray(values.attachments) ? values.attachments : [];
    const invocation = values.invocation as InvocationValues | undefined;
    return { pageId, prompt: prompt.trim(), mode: scenario.mode, ...normalizeStudioSettings(pageId, values),
        ...(invocation ? { invocation,
            ratio: typeof invocation.ratio === 'string' ? invocation.ratio : undefined,
            style: typeof invocation.style === 'string' ? invocation.style : undefined,
            duration: typeof invocation.duration === 'number' ? invocation.duration : undefined,
        } : {}),
        ...(images.length && roles.length ? { referenceRoles: images.map((_, i) => referenceRole(roles[i], i)) } : {}),
        ...(scenario.mode === 'image' && values.imageSettingsExplicit === true ? { imageSettingsExplicit: true } : {}),
        ...(Array.isArray(values.attachments) ? { attachments: values.attachments } : {}),
        sampleId: typeof values.sampleId === 'string' ? values.sampleId : 'citrus' };
}
export function studioCreationDefaults(pageId: string): Record<string, string> {
    const settings = normalizeStudioSettings(pageId);
    return { ratio: settings.ratio, style: settings.style,
        ...(scenarios.find(item => item.id === pageId)?.mode !== 'image' ? { duration: String(settings.duration) } : {}) };
}
export function buildStudioSearch(pageId: string, prompt: string, values: Record<string, unknown>): Record<string, string> {
    const snapshot = buildStudioSnapshot(pageId, prompt, values);
    return { prompt: snapshot.prompt, ratio: snapshot.ratio, style: snapshot.style,
        ...(snapshot.mode !== 'image' ? { duration: String(snapshot.duration) } : {}) };
}
export function buildStudioQuery(snapshot: ReturnType<typeof buildStudioSnapshot>): string {
    if (snapshot.invocation) {
        const instructions = [snapshot.prompt];
        if (snapshot.referenceRoles?.length) instructions.push(snapshot.referenceRoles.map((role, i) => `图${i + 1}参考${role}`).join('，'));
        if (snapshot.mode === 'image-video') instructions.push('以本轮上传图片为视频首帧，画幅跟随首帧。');
        else if (snapshot.ratio) instructions.push(`画面比例：${snapshot.ratio}`);
        if (snapshot.style) instructions.push(`视觉方向：${snapshot.style}`);
        if (snapshot.mode !== 'image' && snapshot.duration != null) instructions.push(`片段时长：${snapshot.duration} 秒`);
        return instructions.join('\n');
    }
    if (snapshot.mode === 'image') {
        if (!snapshot.imageSettingsExplicit) return snapshot.prompt;
        const references = snapshot.referenceRoles?.length
            ? `请按本轮上传顺序参考全部 ${snapshot.referenceRoles.length} 张图片，${snapshot.referenceRoles.map((role, i) => `图${i + 1}参考${role}`).join('，')}，将它们融合为一张完整画面。\n` : '';
        return `请根据以下创作要求生成图片。\n\n${references}画面描述：${snapshot.prompt}\n画面比例：${snapshot.ratio}\n视觉方向：${snapshot.style}\n请将画面比例、构图和视觉方向应用到生成结果。`;
    }
    const frame = snapshot.mode === 'image-video' ? '以本轮上传图片为视频首帧，画幅跟随首帧。' : `画面比例：${snapshot.ratio}`;
    return `请根据以下创作要求生成视频。\n\n画面与镜头描述：${snapshot.prompt}\n${frame}\n视觉方向：${snapshot.style}\n片段时长：${snapshot.duration} 秒\n请将画面比例、镜头运动、时长和视觉方向应用到生成结果。`;
}
