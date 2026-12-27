import { EditFileContext, FileEditNotice } from '@agentstart/ui/ArtifactMedia';
import type { MessageData } from '@agentstart/sdk/submission';
import { normalizeMessageBlocks } from '@agentstart/sdk/operation-history-model';
import { MessagePrompt } from './SubmissionDetails';
import { Bubble, XProvider } from '@ant-design/x';
import { Button, ConfigProvider, theme } from 'antd';
import { useContext, useState } from 'react';
import type { CSSProperties, ReactNode } from 'react';
import { useChat } from '@agentstart/client/useChat';
import AgentApprovalCard from '@agentstart/ui/AgentApprovalCard';
import BusinessComposer from './BusinessComposer';
import { getRole } from './bubbles';
import type { ThreadMessage } from './ConversationPanel';
import { AgentSessionContext } from './session';

export interface ChatWindowProps {
    /** Controlled mode: supply messages and onSend. Omit both to use the existing Agent transport. */
    messages?: ThreadMessage[];
    onSend?: (text: string, submission: MessageData) => boolean | void | Promise<boolean | void>;
    onCancel?: () => void;
    loading?: boolean;
    toolbar?: ReactNode;
    placeholder?: string;
    className?: string;
    dark?: boolean;
}
function MessageSurface({ messages = [], onSend, onCancel, loading, toolbar, placeholder, className, dark, invocation, editNotice }:
    ChatWindowProps & { editNotice?: ReactNode; invocation?: ReturnType<typeof useChat>['invocation'] }) {
    const [draft, setDraft] = useState('');
    const { token } = theme.useToken();
    const { theme: inheritedTheme } = useContext(ConfigProvider.ConfigContext);
    const algorithm = inheritedTheme?.algorithm;
    const isDark = dark ?? (Array.isArray(algorithm) ? algorithm.includes(theme.darkAlgorithm) : algorithm === theme.darkAlgorithm);
    const surfaceStyle = {
        '--ws-surface': token.colorBgContainer, '--ws-text': token.colorText, '--ws-muted': token.colorTextSecondary,
        '--ws-line': token.colorBorderSecondary, '--ws-control-line': token.colorBorder, '--ws-inset': token.colorFillQuaternary,
        '--ws-hover': token.colorFillTertiary, '--wb-primary': token.colorPrimary, '--wb-accent': token.colorPrimaryText,
    } as CSSProperties;
    const role = getRole(isDark ? 'x-markdown-dark' : 'x-markdown-light', messages);
    // A reusable widget must not assume an Agent transport or expose transport-specific retry callbacks.
    return <div style={surfaceStyle} className={className ?? 'flex h-full min-h-0 flex-col gap-4'}>
        <div className="min-h-0 flex-1 overflow-auto">
            <Bubble.List className="conversation-thread" items={messages.map(({ key, role, content, status, loading, extraInfo }) => ({ key, role, content, status, loading, extraInfo }))} role={{
                ...role,
                user: { ...role.user, contentRender: (content, info) => {
                    const message = messages.find(item => item.key === info.key);
                    return <MessagePrompt input={String(content ?? '')} value={message?.data ?? message?.submission} />;
                } },
                assistant: { ...role.assistant, footer: undefined },
            }} />
        </div>
        {editNotice}
        <BusinessComposer invocation={invocation} draft={draft} onDraftChange={setDraft} values={{}} onValuesChange={() => {}}
            loading={loading} disabled={!onSend} onCancel={onCancel} toolbar={toolbar}
            extension={{ id: 'chat-window', placeholder: placeholder ?? '请输入消息…', submit: (text, _values, submission) => onSend?.(text, submission) }} />
    </div>;
}
function AgentSurface({ chat, shared = false, ...props }: ChatWindowProps & { chat: ReturnType<typeof useChat>; shared?: boolean }) {
    const messages: ThreadMessage[] = chat.messages.map(item => ({ key: item.id, role: item.message.role,
        blocks: normalizeMessageBlocks((item.message.content as { blocks?: unknown } | undefined)?.blocks),
        content: typeof item.message.content === 'string' ? item.message.content : (item.message.content as { text?: string } | undefined)?.text ?? '',
        data: (item.message as { data?: MessageData }).data, taskCards: item.message.taskCards, progress: item.message.progress, generatingFile: item.message.generatingFile, status: item.status, loading: item.status === 'loading', extraInfo: item.extraInfo }));
    return <>{!shared && chat.contextHolder}<AgentApprovalCard approval={chat.pendingApproval} loading={chat.approvalResolving} onDecision={decision => void chat.decideApproval(decision)} />
        <EditFileContext.Provider value={chat.setEditingFile}>
        <MessageSurface {...props} editNotice={<FileEditNotice file={chat.editingFile} clear={() => chat.setEditingFile()} />} invocation={chat.invocation} messages={messages} onSend={(text, submission) => chat.sendMessage(text, undefined, submission)} onCancel={chat.abort} loading={chat.isRequesting}
            toolbar={<><Button size="small" onClick={() => chat.newConversation()}>新对话</Button>{props.toolbar}</>} /></EditFileContext.Provider></>;
}
function AgentChatWindow(props: ChatWindowProps) {
    const chat = useChat();
    return <AgentSurface {...props} chat={chat} />;
}
/** Standalone React chat widget: controlled messages or the existing Agent API; no workbench required. */
export default function ChatWindow(props: ChatWindowProps) {
    const session = useContext(AgentSessionContext);
    if ((props.messages !== undefined) !== (props.onSend !== undefined)) throw new Error('ChatWindow controlled mode requires both messages and onSend');
    return <ConfigProvider theme={props.dark === undefined ? undefined : { algorithm: props.dark ? theme.darkAlgorithm : theme.defaultAlgorithm }}><XProvider>
        {props.onSend ? <MessageSurface {...props} /> : session ? <AgentSurface {...props} chat={session} shared /> : <AgentChatWindow {...props} />}
    </XProvider></ConfigProvider>;
}
