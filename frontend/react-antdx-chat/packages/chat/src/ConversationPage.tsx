import { EditFileContext } from '@agentstart/ui/ArtifactMedia';
import { agentConversationRoute } from '@agentstart/sdk/conversation-routing';
import { useCallback, useEffect, useRef, useState } from 'react';
import { Alert, Button, Empty, Typography } from 'antd';
import { ArrowLeftOutlined, EditOutlined } from '@ant-design/icons';
import { restoreOperationSnapshot, useOperationHistory } from '@agentstart/sdk/operation-history';
import { normalizeMessageBlocks } from '@agentstart/sdk/operation-history-model';
import { findConversation, useConversations } from '@agentstart/sdk/conversations';
import type { MessageBlock } from '@agentstart/sdk/conversations';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import { useWorkspacePages } from '@agentstart/sdk/applications';
import { useAgentSession } from './session';
import ChatHeaderActions from './HeaderActions';
import { TaskInput } from './Composer';
import CreationComposer from './CreationComposer';
import { visibleTasks, type TaskCard } from '@agentstart/sdk/task-cards';
import ConversationWelcome from './ConversationWelcome';
import ConversationPanel from './ConversationPanel';
import type { ThreadMessage } from './ConversationPanel';
import './conversation.css';
const labels = { running: '进行中', completed: '已完成', failed: '失败', cancelled: '已取消', interrupted: '已中断' };
/** The sole conversation page: transport/session adapters supply data and toolbar slots. */
export default function ConversationPage() {
    const { location, navigate } = useWorkspaceNavigation();
    const session = useAgentSession();
    const { records, persistent } = useOperationHistory();
    const pages = useWorkspacePages();
    const extensions = useConversations();
    const recordId = location.search.get('record');
    const agentId = location.search.get('task');
    const record = records.find(item => item.id === recordId);
    const extension = record ? findConversation(extensions, record) : undefined;
    const target = pages.find(page => page.id === record?.pageId && page.moduleId === record?.moduleId);
    const [reused, setReused] = useState<MessageBlock | null>(null);
    const scroll = useRef<HTMLDivElement>(null);
    const content = useRef<HTMLDivElement>(null);
    const dock = useRef<HTMLDivElement>(null);
    const frame = useRef<HTMLDivElement>(null);
    const following = useRef(true);
    const autoTop = useRef(0);
    const resolvedAgentId = session.resolveConversationId(session.curConversation);
    const { setCurConversation } = session;
    const agentRoute = agentConversationRoute(agentId, session.curConversation, resolvedAgentId);
    useEffect(() => {
        if (!recordId && agentRoute.switchTo) setCurConversation(agentRoute.switchTo);
    }, [recordId, agentRoute.switchTo, setCurConversation]);
    useEffect(() => {
        if (!recordId && agentRoute.canonical) navigate('conversation', { task: agentRoute.canonical }, { replace: true });
    }, [recordId, agentRoute.canonical, navigate]);
    const resultType = record && extension?.resultTaskType?.(record.pageId);
    function results(turn: { taskCards?: TaskCard[]; taskPreview?: Record<string, unknown>; blocks?: MessageBlock[] }, running = false) {
        const blocks = turn.blocks?.filter(block => block.renderer === (extension?.key ?? record?.conversation));
        const taskCards = visibleTasks(turn.taskCards)?.flatMap((task): TaskCard[] => {
            if (task.status !== 'SUCCEEDED' || task.type !== resultType) return [task];
            if (running || blocks?.length) return [];
            if (!turn.taskPreview) return [task];
            return [{ ...task, status: 'INTERRUPTED', stage: '未收到最终结果，请先查看成果库。', result: undefined }];
        });
        return { blocks, taskCards };
    }
    const items: ThreadMessage[] = record ? record.events.map((event, index) => ({
        key: `${record.id}-${index}`, role: event.role, content: event.text, data: event.data, status: 'success', ...results(event),
    })) : session.messages.map(item => ({
        ...item.message, key: item.id, data: (item.message as { data?: import('@agentstart/sdk/submission').MessageData }).data, status: item.status, loading: item.status === 'loading', extraInfo: item.extraInfo,
        content: typeof item.message.content === 'string' ? item.message.content : (item.message.content as { text?: string } | undefined)?.text ?? '',
        blocks: normalizeMessageBlocks((item.message.content as { blocks?: unknown } | undefined)?.blocks),
    }));
    if (record?.status === 'running') {
        const presentation = results(record, true);
        items.push({ key: `${record.id}-${record.events.length}`, role: 'assistant', ...presentation,
            content: '', progress: record.progress || '正在处理本轮创作…', status: 'updating' });
    }
    const identity = recordId ?? agentId ?? session.curConversation;
    const hasComposer = !recordId || !!(extension && target);
    const lastHasResult = !!items.at(-1)?.blocks?.length;
    const followLatest = useCallback(() => {
        const viewport = scroll.current;
        if (!viewport) return;
        let top = viewport.scrollHeight - viewport.clientHeight;
        const results = lastHasResult ? content.current?.querySelectorAll('[data-conversation-result]:not(:empty)') : undefined;
        const last = results?.item(results.length - 1);
        if (last) {
            const bounds = last.getBoundingClientRect();
            const viewportBounds = viewport.getBoundingClientRect();
            const available = Math.max(60, (dock.current?.getBoundingClientRect().top ?? viewportBounds.bottom) - viewportBounds.top - 24);
            const bottom = last.closest('.ant-bubble-body')?.getBoundingClientRect().bottom ?? bounds.bottom;
            // The copy action belongs to the result and must clear the floating composer too.
            top = Math.max(bounds.top, bottom - available) - viewportBounds.top + viewport.scrollTop - 12;
        }
        autoTop.current = Math.max(0, Math.min(top, viewport.scrollHeight - viewport.clientHeight));
        viewport.scrollTop = autoTop.current;
    }, [lastHasResult]);
    useEffect(() => {
        const viewport = scroll.current;
        if (!viewport || !content.current || !frame.current) return;
        const observer = new ResizeObserver(() => {
            frame.current?.style.setProperty('--conversation-dock-height', `${dock.current?.offsetHeight ?? 0}px`);
            if (following.current) followLatest();
        });
        // Dock height changes the viewport's bottom padding. Only its outer size
        // should trigger another scroll measurement while media controls load.
        observer.observe(viewport, { box: 'border-box' });
        observer.observe(content.current);
        if (dock.current) observer.observe(dock.current);
        return () => observer.disconnect();
    }, [identity, hasComposer, followLatest]);
    useEffect(() => { following.current = true; followLatest(); }, [identity, items.length, followLatest]);
    const back = () => navigate(pages.some(page => page.id === 'tasks') ? 'tasks' : 'home');
    if (recordId && !record) return <Empty className="conversation-missing" description="这项会话不存在或已删除"><Button onClick={back}>返回任务列表</Button></Empty>;
    const title = record?.title ?? session.conversations.find(item => String(item.key) === session.curConversation)?.label ?? '新对话';
    const statusLabel = record ? labels[record.status] : session.isRequesting ? '正在思考' : '就绪';
    const editorLabel = extension ? '完整编辑器' : record?.resumable ? '继续操作' : '打开应用';
    const openEditor = (snapshot?: Record<string, unknown>) => {
        if (!record || record.status === 'running') return;
        if (snapshot) restoreOperationSnapshot(record.id, snapshot);
        navigate(record.pageId, { ...record.search, ...(record.resumable ? { record: record.id } : {}) });
    };
    return <div className={`conversation-page ${hasComposer ? 'has-composer' : ''}`} ref={frame}>
        <header className="conversation-page-heading">
            <div className="conversation-heading-inner">
                <Button type="text" icon={<ArrowLeftOutlined />} aria-label="返回任务列表" onClick={back} />
                <div className="conversation-heading-line">
                    <Typography.Title level={1} title={typeof title === 'string' ? title : undefined}>{title}</Typography.Title>
                    <div className="conversation-meta">
                        <span>{target?.label ?? (record ? record.moduleId : 'Agent 模式')}</span>
                        <span className="conversation-status" title={statusLabel} data-state={record?.status ?? (session.isRequesting ? 'running' : 'ready')}>
                            <span>{statusLabel}</span>
                        </span>
                        {record && <time>{new Date(record.createdAt).toLocaleString('zh-CN')}</time>}
                    </div>
                </div>
                {!recordId && <ChatHeaderActions />}
                {target && <Button disabled={record?.status === 'running'} aria-label={editorLabel} title={editorLabel} icon={<EditOutlined />} onClick={() => openEditor()}><span className="heading-action-label">{editorLabel}</span></Button>}
            </div>
        </header>
        <div className="conversation-scroll" role="log" aria-label="会话消息" tabIndex={0} ref={scroll} onScroll={() => { if (scroll.current) following.current = scroll.current.scrollHeight - scroll.current.scrollTop - scroll.current.clientHeight < 100 || Math.abs(scroll.current.scrollTop - autoTop.current) < 3; }}><div className="conversation-content" ref={content}>
            {record && !persistent && <Alert type="warning" title="浏览器存储不可用，记录暂时仅保留在本次会话。" />}
            {record?.status === 'interrupted' && <Alert type="info" title="上次执行已中断，已保存的版本仍可查看。" />}
            {record && !target && <Alert type="info" title="所属模块未安装，仍可查看历史记录。" />}
            {target && record?.conversation && !extension && <Alert type="info" title="创作组件未安装或已升级，暂不可继续创作。" />}
            {items.length ? <EditFileContext.Provider value={recordId ? null : session.setEditingFile}><ConversationPanel items={items} Submission={extension?.Submission} listRef={!recordId ? session.listRef : undefined} agentActions={!recordId} disabledActions={record?.status === 'running'}
                onEdit={record ? block => { if (block.renderer === extension?.key) openEditor(block.data); } : undefined}
                onReuse={record ? block => { if (record.status !== 'running' && block.renderer === extension?.key) setReused({ ...block }); } : undefined} /></EditFileContext.Provider> : <ConversationWelcome showStarters={!recordId && !session.isRequesting} />}
        </div></div>
        {hasComposer && <div className="conversation-dock" ref={dock}><div className="conversation-dock-inner">{record && extension ? <CreationComposer key={record.id} record={record} extension={extension} reused={reused} /> : <TaskInput />}{!record && <p className="conversation-storage-note">内容由 AI 生成，请结合实际情况判断</p>}</div></div>}
    </div>;
}
