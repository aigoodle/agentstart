import { Button } from 'antd';
import type { CreationSlotProps } from '@agentstart/sdk/creation';
export default function CreationSuggestions({ setDraft, values }: CreationSlotProps) {
    const ideas = values.duration ? [
        ['产品短片', '一瓶柑橘气泡水置于阳光下，水珠缓缓滑落，镜头从特写拉远到全景。'],
        ['旅行故事', '雪山脚下的木屋，晨光穿过薄雾，镜头沿小路缓缓推进。'],
        ['品牌叙事', '从一双手的制作细节开始，展示产品诞生的过程，节奏舒缓。'],
    ] : [
        ['产品海报', '为柑橘气泡水设计一张清爽的产品海报，橙花、透明玻璃与柔和自然光。'],
        ['人像封面', '简洁的人像封面，暖色侧光，干净背景，右侧留出标题空间。'],
        ['创意插画', '一座漂浮在云端的花园，细腻的植物，柔和的晨光，富有想象力。'],
    ];
    return <><span>试试这些</span>{ideas.map(([title, prompt]) => <Button key={title} htmlType="button" onClick={() => setDraft(prompt)}>{title}</Button>)}</>;
}
