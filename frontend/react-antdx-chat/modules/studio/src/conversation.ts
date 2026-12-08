import type { ConversationRuntime } from '@agentstart/sdk/conversations';
import { Result, Toolbar } from './ConversationResult';
import { scenarios } from './model';
import { studioReferences, visualStyles } from './references';
const placeholder = '描述这次想调整的画面、构图或镜头，修改要求会追加到上一轮描述…';
const execute: ConversationRuntime['execute'] = async ({ input, snapshot, initial, pageId, signal }) => {
    const scenario = scenarios.find(item => item.id === pageId);
    if (!scenario) throw new Error('创作功能不可用。');
    const prompt = initial ? input : `${typeof snapshot.prompt === 'string' ? snapshot.prompt : ''}\n修改要求：${input}`;
    if (prompt.length > 10000) throw new Error('累计创作描述过长，请在编辑器中整理后再提交。');
    const next = { pageId, prompt, mode: scenario.mode, ratio: ['9:16', '16:9', '1:1', '3:4'].includes(String(snapshot.ratio)) ? snapshot.ratio : scenario.ratio,
        style: visualStyles.includes(snapshot.style as typeof visualStyles[number]) ? snapshot.style : '商业摄影', duration: snapshot.duration === 10 ? 10 : 5,
        sampleId: studioReferences.some(item => item.id === snapshot.sampleId) ? snapshot.sampleId : 'citrus' };
    await new Promise<void>((resolve, reject) => { const timer = setTimeout(resolve, 1200); signal.addEventListener('abort', () => { clearTimeout(timer); reject(new DOMException('已取消', 'AbortError')); }, { once: true }); });
    return { text: '本轮创作参数已整理，以下为内置效果样片。当前未接入生成模型，修改描述不会改变样片内容。', snapshot: next, data: next };
};

export default { Result, Toolbar, placeholder, execute } satisfies ConversationRuntime;
