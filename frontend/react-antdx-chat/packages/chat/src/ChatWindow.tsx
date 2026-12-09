import type { MessageData } from '@agentstart/sdk/submission';
import SubmissionDetails from './SubmissionDetails';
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
function MessageSurface({ messages = [], onSend, onCancel, loading, toolbar, placeholder, className, dark }: ChatWindowProps) {
    const [draft, setDraft] = useState('');
    const { token } = theme.useToken();
    const { theme: inheritedTheme } = useContext(ConfigProvider.ConfigContext);
    const algorithm = inheritedTheme?.algorithm;
    const isDark = dark ?? (Array.isArray(algorithm) ? algorithm.includes(theme.darkAlgorithm) : algorithm === theme.darkAlgorithm);
    const surfaceStyle = { '--ws-surface': token.colorBgContainer, '--ws-text': token.colorText, '--ws-muted': token.colorTextSecondary, '--ws-line': token.colorBorder, '--wb-accent': token.colorPrimary } as CSSProperties;
    const role = getRole(isDark ? 'x-markdown-dark' : 'x-markdown-light');
    // A reusable widget must not assume an Agent transport or expose transport-specific retry callbacks.
    return <div style={surfaceStyle} className={className ?? 'flex h-full min-h-0 flex-col gap-4'}>
        <div className="min-h-0 flex-1 overflow-auto"><Bubble.List items={messages} role={{ ...role, user: { ...role.user, contentRender: (content, info) => <><div style={{ whiteSpace: 'pre-wrap' }}>{String(content ?? '')}</div><SubmissionDetails value={messages.find(item => item.key === info.key)?.data ?? messages.find(item => item.key === info.key)?.submission} /></> }, assistant: { ...role.assistant, footer: undefined } }} /></div>
        <BusinessComposer draft={draft} onDraftChange={setDraft} values={{}} onValuesChange={() => {}}
            loading={loading} disabled={!onSend} onCancel={onCancel} toolbar={toolbar}
            extension={{ id: 'chat-window', placeholder: placeholder ?? '请输入消息…', submit: (text, _values, submission) => onSend?.(text, submission) }} />
    </div>;
}
function AgentSurface({ chat, shared = false, ...props }: ChatWindowProps & { chat: ReturnType<typeof useChat>; shared?: boolean }) {
    const messages: ThreadMessage[] = chat.messages.map(item => ({ key: item.id, role: item.message.role,
        content: typeof item.message.content === 'string' ? item.message.content : (item.message.content as { text?: string } | undefined)?.text ?? '',
        data: (item.message as { data?: MessageData }).data, status: item.status, loading: item.status === 'loading', extraInfo: item.extraInfo }));
    return <>{!shared && chat.contextHolder}<AgentApprovalCard approval={chat.pendingApproval} loading={chat.approvalResolving} onDecision={decision => void chat.decideApproval(decision)} />
        <MessageSurface {...props} messages={messages} onSend={(text, submission) => chat.sendMessage(text, undefined, submission)} onCancel={chat.abort} loading={chat.isRequesting}
            toolbar={<><Button size="small" onClick={() => chat.newConversation()}>新对话</Button>{props.toolbar}</>} /></>;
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
