import type { MessageData, SubmissionSnapshot } from '@agentstart/sdk/submission';
import SubmissionDetails from './SubmissionDetails';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { beginOperation, finishOperation } from '@agentstart/sdk/operation-history';
import { Component, useEffect, useState } from 'react';
import type { ReactNode, Ref } from 'react';
import { Actions, Bubble } from '@ant-design/x';
import type { BubbleListRef } from '@ant-design/x/es/bubble';
import { Alert, ConfigProvider, Skeleton } from 'antd';
import { useIsDark } from '@agentstart/client/useHostBridge';
import { useConversations, loadConversation } from '@agentstart/sdk/conversations';
import type { ConversationRuntime, MessageBlock, RegisteredConversation } from '@agentstart/sdk/conversations';
import { getRole } from './bubbles';
class CardBoundary extends Component<{ children: ReactNode }, { failed: boolean }> {
    state = { failed: false };
    static getDerivedStateFromError() { return { failed: true }; }
    render() { return this.state.failed ? <Alert type="warning" title="结果组件加载失败，文字记录仍可查看。请刷新后重试。" /> : this.props.children; }
}
function RegisteredBlock({ extension, block, onEdit, onReuse, disabled }: { extension: RegisteredConversation; block: MessageBlock; onEdit: () => void; onReuse: () => void; disabled?: boolean }) {
    const [runtime, setRuntime] = useState<ConversationRuntime | null>(null);
    const [failed, setFailed] = useState(false);
    useEffect(() => { let active = true; void loadConversation(extension).then(value => { if (active) setRuntime(value); }).catch(() => { if (active) setFailed(true); }); return () => { active = false; }; }, [extension]);
    if (failed) return <Alert type="warning" title="结果组件加载失败，文字记录仍可查看。" />;
    if (!runtime) return <Skeleton active />;
    return <div data-conversation-result><CardBoundary><ConfigProvider componentSize="small"><runtime.Result disabled={disabled} data={block.data} onEdit={onEdit} onReuse={onReuse} /></ConfigProvider></CardBoundary></div>;
}
export interface ThreadMessage { key: string | number; role: string; content: string; status?: 'local' | 'loading' | 'updating' | 'success' | 'error' | 'abort'; loading?: boolean; extraInfo?: Record<string, unknown>; blocks?: MessageBlock[]; data?: MessageData; submission?: SubmissionSnapshot }
/** Shared streaming text and registered structured-result surface for all conversations. */
export default function ConversationPanel({ items, listRef, onEdit, onReuse, agentActions = true, disabledActions = false }: { items: ThreadMessage[]; agentActions?: boolean; disabledActions?: boolean; listRef?: Ref<BubbleListRef>; onEdit?: (block: MessageBlock) => void; onReuse?: (block: MessageBlock) => void }) {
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
    const roles = getRole(dark ? 'x-markdown-dark' : 'x-markdown-light');
    const assistant = roles.assistant;
    return <Bubble.List ref={listRef} styles={{ root: { maxWidth: 940, marginBlockEnd: 24, marginInline: 'auto', width: '100%' } }} items={items} role={{ ...roles, user: { ...roles.user, contentRender: (content, info) => <><div style={{ whiteSpace: 'pre-wrap' }}>{String(content ?? '')}</div><SubmissionDetails value={items.find(item => item.key === info.key)?.data ?? items.find(item => item.key === info.key)?.submission} /></> }, assistant: { ...assistant,
        footer: agentActions ? assistant.footer : (content, info) => info.status === 'loading' ? null : <Actions.Copy text={String(content)} />,
        contentRender: (content, info) => <>{typeof assistant.contentRender === 'function' ? assistant.contentRender(content, info) : content}{items.find(item => item.key === info.key)?.blocks?.map((block, index) => {
            const extension = extensions.find(item => item.key === block.renderer);
            return extension && block.version === 1 ? <RegisteredBlock key={`${info.key}-${index}`} extension={extension} block={block} disabled={disabledActions} onEdit={() => onEdit ? onEdit(block) : adopt(block, true)} onReuse={() => onReuse ? onReuse(block) : adopt(block, false)} /> : <Alert key={index} type="info" title="所属结果组件未安装，已保留文字记录。" />;
        })}</>,
    } }} />;
}
