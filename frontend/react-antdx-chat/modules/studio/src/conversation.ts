import { describeStudio } from './submission';
import { artifactReferenceId } from '@agentstart/client/artifacts';
import { invokeApplication } from '@agentstart/client/application-chat';
import { parseGeneratedImages } from './image-generation';
import type { ConversationRuntime } from '@agentstart/sdk/conversations';
import { Result } from './ConversationResult';
import { ConversationToolbar as Toolbar } from './CreationToolbar';
import { scenarios, buildStudioSnapshot, buildStudioQuery } from './model';
const placeholder = '描述这次想调整的画面、构图或镜头，修改要求会追加到上一轮描述…';
const execute: ConversationRuntime['execute'] = async ({ input, snapshot, initial, pageId, conversationId, signal, data }) => {
    const scenario = scenarios.find(item => item.id === pageId);
    if (!scenario) throw new Error('创作功能不可用。');
    const prompt = initial ? input : `${typeof snapshot.prompt === 'string' ? snapshot.prompt : ''}\n修改要求：${input}`;
    if (prompt.length > 10000) throw new Error('累计创作描述过长，请在编辑器中整理后再提交。');
    const parameters = buildStudioSnapshot(pageId, prompt, snapshot);
    const query = buildStudioQuery(parameters);
    const next = { ...parameters, query };
    if (scenario.mode === 'image') {
        const response = await invokeApplication({ appCode: 'text2image', query, data, conversationId, signal, attachments: Array.isArray(snapshot.attachments) ? snapshot.attachments : undefined });
        const images = parseGeneratedImages(response);
        if (images.some(image => !image.artifactId || artifactReferenceId(image.url) !== image.artifactId || image.status !== 'READY'))
            throw new Error('图片尚未完成成果存储，请检查生成应用的文件输出。');
        return { text: `已生成 ${images.length} 张图片。可以继续描述修改要求，生成下一版。`,
            snapshot: next, data: { ...next, generated: true, images, files: images, imageUrl: images[0].url } };
    }
    await new Promise<void>((resolve, reject) => { const timer = setTimeout(resolve, 1200); signal.addEventListener('abort', () => { clearTimeout(timer); reject(new DOMException('已取消', 'AbortError')); }, { once: true }); });
    return { text: '本轮创作参数已整理，以下为内置效果样片。当前未接入生成模型，修改描述不会改变样片内容。', snapshot: next, data: next };
};

export default { Result, Toolbar, placeholder, describe: describeStudio, execute } satisfies ConversationRuntime;
