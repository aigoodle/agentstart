import { invokeApplication } from '@agentstart/client/application-chat';
import { getHostAuthHeaders } from '@agentstart/client/host-session-storage';
import { normalizeArtifactFile } from '@agentstart/sdk/artifacts';
import type { MessageData } from '@agentstart/sdk/submission';
import type { MediaRef } from './model';

// Use the published gateway only. A different tenant can bind its own short-drama app at build time.
const appId = import.meta.env?.VITE_SHORT_DRAMA_APP_ID?.trim() || '2133044367202299905';
type Operation = 'PLAN' | 'EPISODES' | 'BOARD' | 'FRAME' | 'COMPOSE';
type ResponseBody = {
    outputs?: { answer?: unknown };
    answer?: unknown;
    choices?: { message?: { content?: string } }[];
};

async function invoke(
    operation: Operation,
    query: string,
    signal: AbortSignal,
    parameters: MessageData['parameters'] = {},
    progress?: (stage: string) => void,
) {
    const data: MessageData = {
        version: 1,
        businessId: 'short-drama',
        parameters: { ...parameters, operation },
        attachments: [],
        skills: [],
        tools: [],
    };
    const response = (await invokeApplication({
        appCode: 'short-drama',
        appId,
        query,
        signal,
        data,
        onTaskEvent: progress
            ? (event) => {
                  if (event.stage && event.status === 'RUNNING') progress(event.stage);
              }
            : undefined,
    })) as ResponseBody;
    const result = response?.outputs?.answer ?? response?.answer ?? response?.choices?.[0]?.message?.content;
    if (!result) throw Error('短剧流程没有返回内容，请检查应用的发布版本与运行记录。');
    return result;
}

export async function writeDrama(operation: 'PLAN' | 'EPISODES' | 'BOARD', prompt: string, signal: AbortSignal) {
    // Leave room for the system message, template and up to 3,584 output tokens in the 8K context.
    if (prompt.length > 3800)
        throw Error(
            operation === 'BOARD'
                ? '本集文字超出本地模型的输入预算，请精简剧本和人物场景描述，或使用按行拆镜。'
                : '创作资料超出本地模型的输入预算，请精简创作要求、项目设定或全剧规划。',
        );
    const value = await invoke(operation, prompt, signal);
    return typeof value === 'string' ? value : JSON.stringify(value);
}

function reference(value: unknown, kind: MediaRef['kind']): MediaRef {
    const file = normalizeArtifactFile(value);
    if (!file || file.kind !== kind) throw Error('未收到已归档的素材，请先在成果库核对本次任务。');
    return { kind, artifactId: file.artifactId };
}

export async function produce(
    operation: 'FRAME' | 'COMPOSE',
    query: string,
    parameters: MessageData['parameters'],
    signal: AbortSignal,
    progress: (stage: string) => void,
) {
    let value = await invoke(operation, query, signal, parameters, progress);
    if (typeof value === 'string') {
        try {
            value = JSON.parse(value);
        } catch {
            throw Error(value as string);
        }
    }
    const data = value as { files?: unknown[] };
    return reference(data?.files?.[0], operation === 'FRAME' ? 'image' : 'video');
}

export async function uploadMedia(file: Blob, name: string, signal: AbortSignal) {
    const video = ['video/mp4', 'video/webm'].includes(file.type);
    if (!video && !['image/png', 'image/jpeg', 'image/webp'].includes(file.type))
        throw Error('请选择 JPG、PNG、WebP 图片或 MP4、WebM 视频。');
    if (!file.size || file.size > (video ? 25 : 5) * 1024 * 1024)
        throw Error('文件为空或超出限制，图片最多 5 MB，视频最多 25 MB。');
    const response = await fetch('/chatapi/agent-start/short-drama/media?filename=' + encodeURIComponent(name), {
        method: 'POST',
        body: file,
        signal,
        headers: { ...getHostAuthHeaders(), 'Content-Type': file.type },
    });
    const result = await response.json().catch(() => null);
    if (!response.ok || result?.code !== 'ok')
        throw Error(result?.message || '素材入库失败，请检查存储配置和短剧服务版本。');
    return reference(result.data, video ? 'video' : 'image');
}
