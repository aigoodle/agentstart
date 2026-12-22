import { normalizeMessageData } from './submission';
import type { MessageData, SubmissionSnapshot } from './submission';
import { useConversations, loadConversation } from './conversations';
import type { RegisteredConversation } from './conversations';
import { beginOperation, cancelOperation, finishOperation, getOperation, updateOperationProgress, updateOperationTask } from './operation-history';
import { useWorkspaceNavigation } from './navigation';
const controllers = new Map<string, AbortController>();
export function cancelConversation(id: string) { controllers.get(id)?.abort(); controllers.delete(id); cancelOperation(id); }
/** Runs independently of the originating editor's lifetime. No replay on mount. */
export function submitConversation(extension: RegisteredConversation, request: { pageId: string; title: string; input: string; data?: MessageData; submission?: SubmissionSnapshot | MessageData; snapshot: Record<string, unknown>; existingId?: string; search?: Record<string, string>; initial?: boolean }) {
    if (!request.input.trim() || request.input.length > 12000 || !extension.pageIds.includes(request.pageId)) throw new Error('请填写有效的创作内容。');
    const data = normalizeMessageData(request.data ?? request.submission);
    const snapshot = JSON.parse(JSON.stringify({ ...request.snapshot, ...(data ? { attachments: data.attachments } : {}),
        ...(data?.configRevision ? { invocation: data.parameters } : {}) })) as Record<string, unknown>;
    if (JSON.stringify(snapshot).length > 90000) throw new Error('创作参数过大，请先将素材上传并使用文件标识。');
    const prior = getOperation(request.existingId);
    const history = prior?.conversation === extension.key && prior.moduleId === extension.moduleId && prior.pageId === request.pageId
        ? prior.events : undefined;
    const initial = request.initial ?? !history;
    const submission = extension.buildSubmission?.({ input: request.input, snapshot, initial, data }) ?? data;
    const id = beginOperation({ ...request, data: submission, submission: undefined, moduleId: extension.moduleId, conversation: extension.key, resumable: true }, request.existingId);
    const controller = new AbortController(); controllers.set(id, controller);
    void loadConversation(extension).then(runtime => {
        if (controller.signal.aborted) throw new DOMException('已取消', 'AbortError');
        return runtime.execute({
            input: request.input, snapshot, pageId: request.pageId, initial, history, data, conversationId: id, signal: controller.signal,
            onProgress: message => { if (controllers.get(id) === controller) updateOperationProgress(id, message); },
            onTaskEvent: (event, preview) => { if (controllers.get(id) === controller) updateOperationTask(id, event, preview); },
        });
    }).then(result => {
        if (!controller.signal.aborted) finishOperation(id, result.text, 'completed', result.snapshot, [{ renderer: extension.key, version: 1, data: result.data }]);
    }).catch(error => {
        if (!controller.signal.aborted) finishOperation(id, error instanceof Error ? error.message : '创作执行失败，请重试。', 'failed');
    }).finally(() => { if (controllers.get(id) === controller) controllers.delete(id); });
    return id;
}
export function useCreationConversation(moduleId: string, pageId: string) {
    const extensions = useConversations();
    const { navigate, location } = useWorkspaceNavigation();
    return (title: string, input: string, snapshot: Record<string, unknown>, data?: MessageData) => {
        const extension = extensions.find(item => item.moduleId === moduleId && item.pageIds.includes(pageId));
        if (!extension) throw new Error('当前应用未注册创作会话。');
        const id = submitConversation(extension, { pageId, title, input, snapshot, data, initial: true, existingId: location.search.get('record') ?? undefined, search: Object.fromEntries([...location.search].filter(([key]) => key !== 'record')) });
        navigate('conversation', { record: id });
        return id;
    };
}
