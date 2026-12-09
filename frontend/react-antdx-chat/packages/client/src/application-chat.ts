import type { MessageData } from '@agentstart/sdk/submission';
import { checkChatResponse } from './chat-response';
import { getHostAuthHeaders } from './host-session-storage';

/** Invoke a named application through the same authenticated gateway as chat. */
export async function invokeApplication({ appCode, query, conversationId, signal, attachments, data }: {
    appCode: string; query: string; conversationId?: string; signal: AbortSignal; attachments?: unknown[]; data?: MessageData;
}): Promise<unknown> {
    if (!appCode.trim() || !query.trim()) throw new Error('请填写应用编码和输入内容。');
    const controller = new AbortController();
    const abort = () => controller.abort(signal.reason);
    if (signal.aborted) abort();
    else signal.addEventListener('abort', abort, { once: true });
    const timeout = setTimeout(() => controller.abort(new DOMException('图片生成超时，请稍后重试。', 'TimeoutError')), 240000);
    try {
        const response = await fetch(`/chatapi/agent-start/internal/apps/by-code/${encodeURIComponent(appCode)}/chat/completions`, {
            method: 'POST', signal: controller.signal,
            headers: { 'Content-Type': 'application/json', ...getHostAuthHeaders() },
            body: JSON.stringify({ model: 'spring-agent', stream: false, conversation_id: conversationId,
                messages: [{ role: 'user', content: query }], data: { query, ...data, ...(attachments?.length ? { attachments } : {}) }, timeout_ms: 240000 }),
        });
        await checkChatResponse(response);
        return await response.json();
    } catch (error) {
        if (controller.signal.aborted) throw controller.signal.reason ?? error;
        throw error;
    } finally {
        clearTimeout(timeout);
        signal.removeEventListener('abort', abort);
    }
}
