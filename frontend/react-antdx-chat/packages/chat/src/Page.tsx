import { legacyConversationSearch } from '@agentstart/sdk/conversation-routing';
import { useEffect } from 'react';
import { Button, Empty } from 'antd';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import TaskStart from './TaskStart';
/** Task launcher and old-link redirect only; conversations have one dedicated page. */
export default function ChatPage() {
    const { location, navigate } = useWorkspaceNavigation();
    const target = legacyConversationSearch(location);
    const targetKey = JSON.stringify(target);
    useEffect(() => {
        const search = JSON.parse(targetKey) as Record<string, string> | null;
        if (search) navigate('conversation', search, { replace: true });
    }, [targetKey, navigate]);
    if (target) return null;
    if (location.path === '/tasks/record') return <Empty description="缺少会话标识"><Button onClick={() => navigate('chat')}>新建任务</Button></Empty>;
    return <TaskStart />;
}
