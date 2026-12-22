import { imageAsset } from './assets';
import campaign from './assets/campaign.webp';
import presenter from './assets/presenter.webp';
import travel from './assets/travel.webp';
import mountain from './assets/storyboard.webp';
import whale from './assets/whale.webp';
import { whalePrompt, type StudioMode, type VisualStyle } from './model';

export interface StudioReference {
    id: string;
    title: string;
    category: string;
    image: string;
    position: string;
    style: VisualStyle;
    ratio: string;
    prompt: string;
    motion: string;
}

export const studioReferences: StudioReference[] = [
    {
        id: 'whale', title: '云端鲸歌', category: '插画', image: whale, position: 'center', style: '奇幻插画', ratio: '16:9',
        prompt: whalePrompt,
        motion: '镜头贴着水面缓慢推进，巨鲸掠过旅人头顶，外套随风扬起，倒影在涟漪中散开。',
    },
    {
        id: 'fragrance', title: '琥珀香氛', category: '产品', image: campaign, position: 'center 44%', style: '胶片质感', ratio: '3:4',
        prompt: '琥珀色香氛瓶静置于石质展台，橙花与枝叶投下细腻影子，温暖斜阳，克制构图，留出品牌文案空间。',
        motion: '镜头沿瓶身缓慢环绕，日光在玻璃上流动，橙花轻轻摇动。',
    },
    {
        id: 'travel', title: '冬日来信', category: '人像', image: travel, position: 'center 28%', style: '商业摄影', ratio: '9:16',
        prompt: '雪山木屋前的冬日旅行记录，人物穿着温暖针织服装，清澈蓝天与积雪，明亮自然光，画面具有真实生活感。',
        motion: '镜头从雪山移向木屋前的旅行者，她迎着晨光转身微笑，围巾随风轻摆。',
    },
    {
        id: 'mountain', title: '云海之上', category: '插画', image: mountain, position: '80% center', style: '奇幻插画', ratio: '16:9',
        prompt: '落日映照群山，身披红色斗篷的旅人站在悬崖上，脚下是翻涌的云海，远处几只飞鸟掠过天空。',
        motion: '镜头从旅人背后缓慢拉远，斗篷在风中扬起，云海随光线流动。',
    },
    {
        id: 'citrus', title: '夏日气泡', category: '产品', image: imageAsset, position: '70% center', style: '商业摄影', ratio: '16:9',
        prompt: '夏日柑橘气泡水广告，罐身凝露，鲜切血橙与石灰岩展台，午后自然光，商业静物摄影，主体清晰，背景简洁。',
        motion: '镜头缓慢推近柑橘气泡水，午后阳光照在瓶身水珠上，保持产品主体稳定。',
    },
    {
        id: 'portrait', title: '柔光人像', category: '人像', image: presenter, position: 'center 25%', style: '商业摄影', ratio: '3:4',
        prompt: '自然亲切的人像内容封面，窗边柔和自然光，干净的生活场景，人物居中，背景轻微虚化，侧边保留标题空间。',
        motion: '固定镜头，人物转向镜头微笑，做出自然的介绍手势，保持柔和的窗光。',
    },
];

export function findSample(id: unknown) {
    // Older snapshots used two additional crops of the same products.
    const key = id === 'cool' ? 'citrus' : id === 'film' ? 'fragrance' : id;
    return studioReferences.find(item => item.id === key);
}

export function samplePrompt(item: StudioReference, mode: StudioMode) {
    if (mode === 'image') return item.prompt;
    if (mode === 'image-video') return item.motion;
    if (mode === 'storyboard') return '规划三个镜头，从环境全景过渡到主体特写，再以远景收尾。' + item.prompt;
    if (mode === 'remix') return '保留原片的主体与节奏，参考以下画面的光线与构图进行改编。' + item.prompt;
    return item.prompt + item.motion;
}

export const styleCovers: Record<VisualStyle, string> = {
    奇幻插画: mountain,
    商业摄影: campaign,
    胶片质感: travel,
    冷调产品: imageAsset,
};

export function visualFilter(style: string) {
    return style === '胶片质感' ? 'sepia(.22) contrast(1.06)'
        : style === '冷调产品' ? 'grayscale(.9) sepia(.28) hue-rotate(158deg) saturate(1.45) contrast(1.06)' : undefined;
}
