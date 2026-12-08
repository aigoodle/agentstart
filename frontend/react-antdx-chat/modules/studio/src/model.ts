export type StudioMode =
    | "image"
    | "video"
    | "image-video"
    | "remix"
    | "storyboard";
export interface StudioScenario {
    id: string;
    path: `/${string}`;
    label: string;
    mode: StudioMode;
    description: string;
    prompt: string;
    ratio: string;
}
export const scenarios: StudioScenario[] = [
    {
        id: "studio",
        path: "/studio",
        label: "文生图创作",
        mode: "image",
        description: "从文字与视觉方向，预览一张作品。",
        prompt: "夏日柑橘气泡水广告，浅薄荷色罐身，血橙与水珠，地中海午后阳光，商业静物摄影。",
        ratio: "16:9",
    },
    {
        id: "studio-cover",
        path: "/studio/cover",
        label: "自媒体封面",
        mode: "image",
        description: "为社交内容准备构图与封面方向。",
        prompt: "为夏日饮品内容制作竖版封面，主体突出，保留标题空间，温暖橙色背景。",
        ratio: "3:4",
    },
    {
        id: "studio-product",
        path: "/studio/product",
        label: "产品视觉海报",
        mode: "image",
        description: "围绕品牌与产品测试视觉方案。",
        prompt: "柑橘气泡水新品海报，石灰岩展台，真实凝露与清晰光影，极简商业摄影。",
        ratio: "1:1",
    },
    {
        id: "studio-video",
        path: "/studio/video",
        label: "文生视频",
        mode: "video",
        description: "通过镜头描述、画幅与时长预览短片。",
        prompt: "镜头缓慢推近柑橘气泡水，午后阳光照在瓶身水珠上，保持产品主体稳定。",
        ratio: "16:9",
    },
    {
        id: "studio-image-video",
        path: "/studio/image-video",
        label: "图生视频",
        mode: "image-video",
        description: "选择首帧，再描述镜头运动。",
        prompt: "以这张产品图为首帧，镜头缓慢推进，保持主体与背景结构一致。",
        ratio: "16:9",
    },
    {
        id: "studio-remix",
        path: "/studio/remix",
        label: "视频＋文字再创作",
        mode: "remix",
        description: "上传片段、补充指令，对比原片与演示结果。",
        prompt: "保留原片的产品主体与镜头节奏，将整体视觉调整为温暖的夏日广告风格。",
        ratio: "16:9",
    },
    {
        id: "studio-storyboard",
        path: "/studio/storyboard",
        label: "短视频分镜规划",
        mode: "storyboard",
        description: "先拆分镜头，再预览短片方向。",
        prompt: "为新品柑橘气泡水策划三镜头短片：环境建立、产品特写、品牌收尾。",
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
