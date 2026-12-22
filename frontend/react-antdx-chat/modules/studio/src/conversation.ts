import { describeStudio } from './submission';
import { isReadyArtifactFile } from '@agentstart/sdk/artifacts';
import { invokeApplication } from '@agentstart/client/application-chat';
import { parseGeneratedImages } from './image-generation';
import { firstFrameId, loadFirstFrame, parseGeneratedVideo } from './video-generation';
import type { ConversationRuntime } from '@agentstart/sdk/conversations';
import type { TaskCardEvent } from '@agentstart/sdk/task-cards';
import { Result } from './ConversationResult';
import { ConversationToolbar as Toolbar } from './CreationToolbar';
import { scenarios, buildStudioSnapshot, buildStudioQuery, studioTaskType, studioTarget } from './model';
const placeholder = '描述这次想调整的画面、构图或镜头，修改要求会追加到上一轮描述…';
const execute: ConversationRuntime['execute'] = async ({ input, snapshot, initial, pageId, conversationId, signal, data, onProgress, onTaskEvent }) => {
    const scenario = scenarios.find(item => item.id === pageId);
    if (!scenario) throw new Error('创作功能不可用。');
    const prompt = initial ? input : `${typeof snapshot.prompt === 'string' ? snapshot.prompt : ''}\n修改要求：${input}`;
    if (prompt.length > 10000) throw new Error('累计创作描述过长，请在编辑器中整理后再提交。');
    const target = studioTarget(pageId);
    const configured = !!data?.configRevision;
    if (configured && data.entry !== target?.entry) throw new Error('当前入口已切换，请重新确认生成参数。');
    const parameters = buildStudioSnapshot(pageId, prompt, { ...snapshot, invocation: configured ? data.parameters : undefined,
        imageSettingsExplicit: initial && snapshot.imageSettingsExplicit === true });
    const taskType = studioTaskType(scenario.mode);
    const isVideo = taskType === 'video';
    const query = isVideo && !initial ? input : buildStudioQuery(parameters);
    const frameId = scenario.mode === 'image-video' ? firstFrameId(data) ?? firstFrameId(snapshot) ?? firstFrameId(data?.parameters) : undefined;
    const frame: Record<string, string> = frameId ? { firstFrameId: frameId } : {};
    const next = { ...parameters, query, ...frame };
    // Only a matching media node can start a result card. Other nodes keep their own progress.
    const preview = { pageId, mode: parameters.mode, prompt: parameters.prompt, ratio: parameters.ratio,
        ...(configured ? { invocation: parameters.invocation } : {}),
        style: parameters.style, ...(isVideo ? { duration: parameters.duration, ...frame } : { imageSettingsExplicit: parameters.imageSettingsExplicit }) };
    const reportTask = onTaskEvent && ((event: TaskCardEvent) =>
        onTaskEvent(event, event.event === 'task_card' && event.type === taskType ? preview : undefined));
    // Never spread an editor snapshot, previous result, sample or signed URL into configured parameters.
    const business = { pageId, mode: parameters.mode, prompt: parameters.prompt,
        ...(parameters.referenceRoles ? { referenceRoles: parameters.referenceRoles } : {}),
        ...(parameters.imageSettingsExplicit ? { imageSettingsExplicit: true } : {}) };
    if (scenario.mode === 'image') {
        const response = await invokeApplication({
            appCode: target!.appCode, query, data: configured ? { ...data, parameters: { ...data.parameters, ...business } } : data,
            conversationId, signal, onProgress,
            onTaskEvent: reportTask,
            attachments: Array.isArray(snapshot.attachments) ? snapshot.attachments : undefined,
        });
        const text = applicationAnswer(response).trim();
        let images;
        try { images = parseGeneratedImages(response); } catch (error) {
            // A workflow clarification has no media node and should remain a normal reply.
            if (error instanceof Error && error.message.includes('未找到有效的图片地址') && text &&
                !text.startsWith('{') && !text.startsWith('[') && !/https?:\/\//i.test(text)) return { text, snapshot: next, data: { ...next, replyOnly: true } };
            throw error;
        }
        if (images.some(image => !isReadyArtifactFile(image)))
            throw new Error('图片尚未完成成果存储，请检查生成应用的文件输出。');
        return { text: `已生成 ${images.length} 张图片。`,
            snapshot: next, data: { ...next, generated: true, files: images.map(({artifactId, kind, url}) => ({artifactId, kind, url})) } };
    }
    if (isVideo) {
        let attachments = data?.attachments?.length ? data.attachments : Array.isArray(snapshot.attachments) ? snapshot.attachments : [];
        // An empty paste tray on a revision does not remove the selected image-to-video frame.
        if (!attachments.length && frameId) attachments = [await loadFirstFrame(frameId, signal)];
        if (attachments.some(file => !isReadyArtifactFile(file) || file.kind !== 'image')) throw new Error('请先完成参考图片上传。');
        if (attachments.length > 1) throw new Error('视频需要一张首帧，请在创作工作室将多张参考图合成首帧后再提交。');
        if (scenario.mode === 'image-video' && !attachments.length) throw new Error('图生视频需要先上传首帧图片。');
        const videoSnapshot = { ...next, attachments };
        const response = await invokeApplication({ appCode: target!.appCode, query,
            data: { ...(data ?? { version: 1, businessId: 'studio-video', skills: [], tools: [], attachments: [] }),
                parameters: { ...data?.parameters, ...(configured ? { ...business, ...frame } : parameters), ...(frameId ? { attachments } : {}),
                    generationMode: scenario.mode === 'image-video' ? 'IMAGE_TO_VIDEO' : 'TEXT_TO_VIDEO' }, attachments },
            attachments, conversationId, signal, onProgress, onTaskEvent: reportTask });
        const text = applicationAnswer(response);
        let video;
        try { video = parseGeneratedVideo(response); } catch (error) {
            if (error instanceof Error && error.message.includes('尚未完成成果存储') && text && !text.trimStart().startsWith('{') && !/https?:\/\//i.test(text))
                return { text, snapshot: videoSnapshot, data: { ...next, replyOnly: true } };
            throw error;
        }
        return { text: '视频已生成。', snapshot: videoSnapshot,
            data: { ...videoSnapshot, generated: true, files: [{artifactId: video.artifactId, kind: video.kind, url: video.url}] } };
    }
    await new Promise<void>((resolve, reject) => { const timer = setTimeout(resolve, 1200); signal.addEventListener('abort', () => { clearTimeout(timer); reject(new DOMException('已取消', 'AbortError')); }, { once: true }); });
    return { text: '本轮创作参数已整理，以下为内置效果样片。当前未接入生成模型，修改描述不会改变样片内容。', snapshot: next, data: next };
};

export default { Result, Toolbar, placeholder, describe: describeStudio,
    buildData: values => ({ parameters: values.mode === 'image' ? {} : values }), execute } satisfies ConversationRuntime;

function applicationAnswer(response: unknown): string {
    if (!response || typeof response !== 'object') return '';
    const value = response as { answer?: unknown; choices?: Array<{ message?: { content?: unknown } }> };
    const text = value.answer ?? value.choices?.[0]?.message?.content;
    return typeof text === 'string' ? text : '';
}
