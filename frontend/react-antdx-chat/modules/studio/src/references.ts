import { imageAsset } from './assets';
import campaign from './assets/campaign.png';
import presenter from './assets/presenter.png';
import travel from './assets/travel.png';
import type { VisualStyle } from './model';
export type { VisualStyle } from './model';
export { visualStyles } from './model';
export interface StudioReference {
    id: string; title: string; category: string; image: string; position: string;
    style: VisualStyle; ratio: string; prompt: string;
}
export const studioReferences: StudioReference[] = [
    { id: 'citrus', title: '夏日气泡 · 产品大片', category: '产品', image: imageAsset, position: 'center', style: '商业摄影', ratio: '16:9', prompt: '夏日柑橘气泡水广告，罐身凝露，鲜切血橙与石灰岩展台，午后自然光，商业静物摄影，主体清晰，背景简洁。' },
    { id: 'fragrance', title: '琥珀香氛 · 光影叙事', category: '产品', image: campaign, position: 'center 42%', style: '胶片质感', ratio: '3:4', prompt: '琥珀色香氛瓶静置于石质展台，橙花与枝叶投下细腻影子，温暖斜阳，克制构图，胶片质感，留出品牌文案空间。' },
    { id: 'cool', title: '清透凝露 · 细节特写', category: '产品', image: imageAsset, position: '65% center', style: '冷调产品', ratio: '1:1', prompt: '气泡水产品细节特写，清晰水珠与金属罐身质感，冷调清透光线，极简背景，以近景突出包装与材质。' },
    { id: 'portrait', title: '自然人像 · 内容封面', category: '人像', image: presenter, position: 'center 25%', style: '商业摄影', ratio: '3:4', prompt: '自然亲切的人像内容封面，窗边柔和自然光，干净的生活场景，人物居中，背景轻微虚化，侧边保留标题空间。' },
    { id: 'travel', title: '冬日来信 · 旅行故事', category: '旅行', image: travel, position: 'center 28%', style: '商业摄影', ratio: '9:16', prompt: '雪山木屋前的冬日旅行记录，人物穿着温暖针织服装，清澈蓝天与积雪，明亮自然光，画面具有真实生活感。' },
    { id: 'film', title: '暖光静物 · 电影氛围', category: '产品', image: campaign, position: 'center 25%', style: '胶片质感', ratio: '1:1', prompt: '香氛产品的电影感画面，暖色侧光照亮瓶身，前景花枝，远景柔和虚化，丰富暗部层次，适当保留画面留白。' },
];
export function visualFilter(style: string) {
    return style === '胶片质感' ? 'sepia(.25) contrast(1.08)' : style === '冷调产品' ? 'hue-rotate(14deg) saturate(.7)' : undefined;
}
