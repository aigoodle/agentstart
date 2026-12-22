import { parseTaskCardEvent, type TaskCardEvent } from '@agentstart/sdk/task-cards';

interface WorkflowEvent {
    code?: string;
    event?: string;
    data?: WorkflowEvent;
    conversation_id?: string;
    run_id?: string;
    status?: string;
    message?: string;
    error?: string | { message?: string };
    outputs?: unknown;
    answer?: string;
    choices?: Array<{ finish_reason?: string; delta?: { content?: string } }>;
}

interface WorkflowFrame { event: string; data: string; id?: string }

/** Both the chat provider and direct application calls use one decoder per stream. */
export function createWorkflowFrames() {
    let buffer = '', previousCR = false;
    function dispatch(block: string, controller: TransformStreamDefaultController<WorkflowFrame>) {
        const frame: WorkflowFrame = { event: 'message', data: '' };
        const lines: string[] = [];
        for (const line of block.split('\n')) {
            if (line.startsWith('event:')) frame.event = line.slice(6).trim();
            if (line.startsWith('id:')) frame.id = line.slice(3).trim();
            if (line.startsWith('data:')) lines.push(line.slice(5).replace(/^ /, ''));
        }
        frame.data = lines.join('\n').trim();
        if (frame.data && frame.data !== '[DONE]' && frame.event !== 'ping') controller.enqueue(frame);
    }
    return new TransformStream<string, WorkflowFrame>({
        transform(chunk, controller) {
            if (!chunk) return;
            // Normalize CR, LF and CRLF once, including CRLF split across reads.
            const skipLF = previousCR && chunk.startsWith('\n');
            previousCR = chunk.endsWith('\r');
            buffer += chunk.slice(skipLF ? 1 : 0).replace(/\r\n?/g, '\n');
            let end;
            while ((end = buffer.indexOf('\n\n')) >= 0) {
                dispatch(buffer.slice(0, end), controller);
                buffer = buffer.slice(end + 2);
            }
        },
        flush(controller) { if (buffer.trim()) dispatch(buffer, controller); },
    });
}

/** Task events share the transport with text deltas, never the answer buffer. */
export async function readApplicationStream(
    response: Response,
    onProgress?: (message: string) => void,
    onTaskEvent?: (event: TaskCardEvent) => void,
    medium = '视频',
    onFailure?: (event: WorkflowEvent) => string | undefined,
): Promise<unknown> {
    if (!response.body) throw new Error('创作进度连接不可用。');
    const reader = response.body.pipeThrough(new TextDecoderStream()).pipeThrough(createWorkflowFrames()).getReader();
    let answer = '', conversationId: string | undefined, runId: string | undefined, outputs: unknown;
    let finished = false, failed = false, receivedCard = false;
    const disconnected = '创作连接已中断，后台任务可能仍在运行。请查询任务状态，不要重复提交。';

    function event({ event: name, data: raw }: WorkflowFrame) {
        let envelope: WorkflowEvent;
        try { envelope = JSON.parse(raw); }
        catch {
            // A malformed optional progress event must not discard the eventual result.
            if (name === 'task_card' || name === 'task_status') return;
            throw new Error('创作进度响应格式错误。');
        }
        if (!envelope || typeof envelope !== 'object') return;
        // Dify wraps event names and payloads inside a transport-level message.
        if (name === 'message' && envelope.event) name = envelope.event;
        const item = envelope.data ?? envelope;
        conversationId = envelope.conversation_id ?? item.conversation_id ?? conversationId;
        runId = item.run_id ?? envelope.run_id ?? runId;
        if (name === 'task_card' || name === 'task_status') {
            const task = parseTaskCardEvent(name, item);
            if (task && onTaskEvent) {
                if (task.event === 'task_card') receivedCard = true;
                onTaskEvent(task);
            }
            return;
        }
        const status = String(item.status ?? '').toUpperCase();
        const error = typeof item.error === 'string' ? item.error : item.error?.message;
        if (name === 'error') throw new Error(onFailure?.(envelope) || item.message || error || `${medium}生成失败。`);
        if (name === 'workflow_started') onProgress?.(`正在处理${medium}创作需求`);
        if (name === 'node_progress' && !receivedCard) {
            const labels: Record<string, string> = {
                SUBMITTING: `正在提交${medium}任务`, QUEUED: `${medium}任务排队中`, RUNNING: `${medium}生成中`,
                STORING: `${medium}已生成，正在存储成果`, WAITING: `正在等待${medium}生成结果`,
            };
            onProgress?.(labels[status] || `正在处理${medium}任务`);
        }
        if (name === 'message' || name === 'agent_message') {
            if (typeof item.answer === 'string') answer += item.answer;
            else for (const choice of item.choices ?? []) {
                if (choice.finish_reason === 'error') failed = true;
                if (typeof choice.delta?.content === 'string') answer += choice.delta.content;
            }
        }
        if (name === 'workflow_finished') {
            if (failed || (status && status !== 'SUCCEEDED') || item.error)
                throw new Error(onFailure?.(envelope) || error || item.message || `${medium}生成失败。`);
            outputs = item.outputs;
            finished = true;
        }
        if (name === 'message_end' && ['FAILED', 'CANCELLED'].includes(status))
            throw new Error(error || item.message || `${medium}生成失败。`);
    }

    try {
        while (true) {
            const { value, done } = await reader.read().catch(error => {
                if (error?.name === 'AbortError') throw error;
                if (finished) return { done: true as const, value: undefined };
                throw new Error(disconnected, { cause: error });
            });
            if (done) break;
            event(value);
        }
        if (failed) throw new Error(`${medium}生成失败，请查看运行记录，确认状态后再重试。`);
        if (!finished) throw new Error(disconnected);
        return { answer, outputs, conversation_id: conversationId, run_id: runId };
    } finally {
        await reader.cancel().catch(() => {});
        reader.releaseLock();
    }
}
