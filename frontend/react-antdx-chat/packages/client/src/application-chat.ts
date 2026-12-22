import { readApplicationStream } from './application-stream';
import type { MessageData } from '@agentstart/sdk/submission';
import type { TaskCardEvent } from '@agentstart/sdk/task-cards';
import { checkChatResponse, invocationFailure } from './chat-response';
import { getHostAuthHeaders } from './host-session-storage';

export function applicationEndpoint(appCode: string, appId?: string) {
    const target = appId ? encodeURIComponent(appId) : `by-code/${encodeURIComponent(appCode)}`;
    return `/chatapi/agent-start/internal/apps/${target}/chat/completions`;
}

/** Invoke a named application through the same authenticated gateway as chat. */
export async function invokeApplication({ appCode, appId, query, conversationId, signal, attachments, data, onProgress, onTaskEvent }: {
    appCode: string; appId?: string; query: string; conversationId?: string; signal: AbortSignal; attachments?: unknown[]; data?: MessageData; onProgress?: (message: string) => void;
    onTaskEvent?: (event: TaskCardEvent) => void;
}): Promise<unknown> {
    if (!appCode.trim() || !query.trim()) throw new Error('请填写应用编码和输入内容。');
    const controller = new AbortController();
    const abort = () => controller.abort(signal.reason);
    if (signal.aborted) abort();
    else signal.addEventListener('abort', abort, { once: true });
    const video = ['text2video', 'image2video', 'digital-human'].includes(appCode);
    const image = appCode === 'text2image';
    const timeoutMillis = video ? 3900000 : image ? 900000 : appCode === 'short-drama' ? 300000 : 240000;
    const timeout = setTimeout(() => controller.abort(new DOMException('生成超时，请稍后重试。', 'TimeoutError')), timeoutMillis);
    try {
        const endpoint = applicationEndpoint(appCode, appId);
        const response = await fetch(endpoint, {
            method: 'POST', signal: controller.signal,
            headers: { 'Content-Type': 'application/json', ...getHostAuthHeaders() },
            body: JSON.stringify({ model: 'spring-agent', stream: video || image || !!onTaskEvent, conversation_id: conversationId,
                messages: [{ role: 'user', content: query }], data: { query, ...data, ...(attachments?.length ? { attachments } : {}) }, timeout_ms: timeoutMillis }),
        });
        await checkChatResponse(response, endpoint);
        if (response.headers.get('Content-Type')?.toLowerCase().includes('text/event-stream'))
            return await readApplicationStream(response, onProgress, onTaskEvent, image ? '图片' : video ? '视频' : '内容',
                event => invocationFailure(endpoint, event));
        const body = await response.json();
        if (body?.error || body?.success === false || body?.code && body.code !== 'ok') {
            const failure = invocationFailure(endpoint, body);
            if (failure) throw new Error(failure);
        }
        return body;
    } catch (error) {
        if (controller.signal.aborted) throw controller.signal.reason ?? error;
        throw error;
    } finally {
        clearTimeout(timeout);
        signal.removeEventListener('abort', abort);
    }
}
