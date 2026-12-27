import type { MessageData, SubmissionSnapshot } from '@agentstart/sdk/submission';
import type { TaskCard } from '@agentstart/sdk/task-cards';
import { mediaFiles } from '@agentstart/sdk/artifacts';
import { MediaResult, ProgressLine } from '@agentstart/ui/ArtifactMedia';
import { MessagePrompt } from './SubmissionDetails';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { beginOperation, finishOperation } from '@agentstart/sdk/operation-history';
import { Component, Suspense, useEffect, useState } from 'react';
import type { ReactNode, Ref } from 'react';
import { Bubble } from '@ant-design/x';
import type { BubbleListRef } from '@ant-design/x/es/bubble';
import { Alert, ConfigProvider } from 'antd';
import { useIsDark } from '@agentstart/client/useHostBridge';
import { useConversations, loadConversation } from '@agentstart/sdk/conversations';
import type { ConversationRuntime, MessageBlock, RegisteredConversation } from '@agentstart/sdk/conversations';
import { AnswerActions } from './BubbleFooter';
import { getRole } from './bubbles';
class CardBoundary extends Component<{ children: ReactNode; fallback?: ReactNode }, { failed: boolean }> {
    state = { failed: false };
    static getDerivedStateFromError() { return { failed: true }; }
    render() { return this.state.failed ? this.props.fallback ?? <Alert type="warning" title="结果组件加载失败，文字记录仍可查看。请刷新后重试。" /> : this.props.children; }
}
type RenderBlock = MessageBlock & { task?: TaskCard };
function RegisteredBlock({ extension, block, onEdit, onReuse, disabled }: { extension: RegisteredConversation; block: RenderBlock; onEdit: () => void; onReuse: () => void; disabled?: boolean }) {
    const [runtime, setRuntime] = useState<ConversationRuntime | null>(null);
    const [failed, setFailed] = useState(false);
    useEffect(() => { let active = true; void loadConversation(extension).then(value => { if (active) setRuntime(value); }).catch(() => { if (active) setFailed(true); }); return () => { active = false; }; }, [extension]);
    const files = mediaFiles(block.data.files);
    const fallback = files.length ? <MediaResult files={files} /> : undefined;
    if (failed) return fallback ?? <Alert type="warning" title="结果组件加载失败，文字记录仍可查看。" />;
    if (!runtime) return <ProgressLine>正在载入结果…</ProgressLine>;
    if (!runtime.Result) return <div data-conversation-result>{fallback}</div>;
    return <div data-conversation-result><CardBoundary fallback={fallback}><ConfigProvider componentSize="small"><runtime.Result disabled={disabled} task={block.task} data={block.data} onEdit={onEdit} onReuse={onReuse} /></ConfigProvider></CardBoundary></div>;
}
export interface ThreadMessage { key: string | number; role: string; content: string; status?: 'local' | 'loading' | 'updating' | 'success' | 'error' | 'abort'; loading?: boolean; extraInfo?: Record<string, unknown>; blocks?: RenderBlock[]; taskCards?: TaskCard[]; progress?: string; generatingFile?: boolean; data?: MessageData; submission?: SubmissionSnapshot }
/** Shared streaming text and registered structured-result surface for all conversations. */
export default function ConversationPanel({ items, Submission, listRef, onEdit, onReuse, agentActions = true, disabledActions = false }: { items: ThreadMessage[]; Submission?: RegisteredConversation['Submission']; agentActions?: boolean; disabledActions?: boolean; listRef?: Ref<BubbleListRef>; onEdit?: (block: MessageBlock) => void; onReuse?: (block: MessageBlock) => void }) {
    const extensions = useConversations();
    const { navigate } = useWorkspaceNavigation();
    const adopt = (block: MessageBlock, edit: boolean) => {
        const extension = extensions.find(item => item.key === block.renderer);
        if (!extension) return;
        const pageId = extension.pageIds.find(id => id === block.data.pageId) ?? extension.pageIds[0];
        const id = beginOperation({ moduleId: extension.moduleId, pageId, title: '继续创作', input: '沿用已生成结果的参数继续创作', snapshot: block.data, conversation: extension.key, resumable: true });
        finishOperation(id, '已载入这版创作结果。', 'completed', block.data, [block]);
        navigate(edit ? pageId : 'conversation', { record: id });
    };
    const dark = useIsDark();
    const roles = getRole(dark ? 'x-markdown-dark' : 'x-markdown-light', items, true);
    const assistant = roles.assistant;
    // Bubble forwards unknown props to the DOM. Keep structured message data in the renderers.
    const bubbles = items.map(({ key, role, content, status, loading, extraInfo }) => ({ key, role, content, status, loading, extraInfo }));
    return <Bubble.List ref={listRef} className="conversation-thread" items={bubbles} role={{ ...roles, user: { ...roles.user,
        contentRender: (content, info) => {
            const message = items.find(item => item.key === info.key);
            const input = String(content ?? '');
            const fallback = <MessagePrompt input={input} value={message?.data ?? message?.submission} />;
            if (!Submission || !message?.data) return fallback;
            return <CardBoundary fallback={fallback}><Suspense fallback={fallback}>
                <Submission input={input} data={message.data}>{fallback}</Submission>
            </Suspense></CardBoundary>;
        },
    }, assistant: { ...assistant,
        footer: agentActions ? assistant.footer : (content, info) => {
            const message = items.find(item => item.key === info.key);
            if (message?.blocks?.some(block => mediaFiles(block.data.files).length)
                || message?.taskCards?.some(task => task.status !== 'SUCCEEDED')) return null;
            return <AnswerActions turn={String(info.key)} status={info.status} content={String(content ?? '')} />;
        },
        contentRender: (content, info) => {
            const message = items.find(item => item.key === info.key);
            return <>
                {assistant.contentRender(content, info)}
                {message?.blocks?.map((block, index) => {
                    const extension = extensions.find(item => item.key === block.renderer);
                    if (!extension || block.version !== 1) {
                        const files = mediaFiles(block.data.files);
                        return files.length ? <MediaResult key={index} files={files} />
                            : <Alert key={index} type="info" title="所属结果组件未安装，已保留文字记录。" />;
                    }
                    return <RegisteredBlock key={`${info.key}-${index}`} extension={extension} block={block} disabled={disabledActions} onEdit={() => onEdit ? onEdit(block) : adopt(block, true)} onReuse={() => onReuse ? onReuse(block) : adopt(block, false)} />;
                })}
            </>;
        },
    } }} />;
}
