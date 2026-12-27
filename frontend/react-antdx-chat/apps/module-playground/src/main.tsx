/* eslint-disable react-refresh/only-export-components */
import '@agentstart/ui/style.css';
import '@agentstart/runtime/style.css';
import '@agentstart/chat/style.css';
import { StrictMode, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { ConfigProvider } from 'antd';
import { pageHash } from '@agentstart/sdk/navigation';
import { WorkspaceOutlet, WorkspaceProvider } from '@agentstart/runtime';
import { ChatWindow } from '@agentstart/chat/components';
import type { ThreadMessage } from '@agentstart/chat/components';
import modules from 'virtual:workspace-modules';
import features from '../../workbench/features.json';
import '@ant-design/x-markdown/themes/light.css';
import '@ant-design/x-markdown/themes/dark.css';
const previewId = import.meta.env.VITE_PREVIEW_MODULE || 'short-drama';
const previewPage = modules.find(item => item.id === previewId)?.pages[0]
    ?? modules.find(item => item.pages.length && item.id !== 'chat' && !features.some(feature => feature.id === item.id))?.pages[0]
    ?? modules.find(item => item.id === 'chat')?.pages[0];

// Seed only a fresh preview. Keep deep links, query parameters and browser history intact.
if (previewPage && !window.location.hash) {
    window.history.replaceState(window.history.state, '', pageHash(previewPage.path));
}

function Playground() {
    const [messages, setMessages] = useState<ThreadMessage[]>([]);
    return <WorkspaceProvider modules={modules}><div className="grid h-screen grid-cols-1 gap-4 p-4 lg:grid-cols-[1fr_360px]">
        <div className="workbench-main flex min-h-0 min-w-0 flex-col overflow-hidden">
            <WorkspaceOutlet fallbackPageId={previewPage?.id} />
        </div>
        <aside className="min-h-0"><ChatWindow messages={messages} onSend={text => setMessages(previous => [...previous,
            { key: `${previous.length}-user`, role: 'user', content: text },
            { key: `${previous.length}-assistant`, role: 'assistant', content: '这是组件接入预览，尚未调用生成服务。可通过 onSend 接入业务后端。' },
        ])} /></aside>
    </div></WorkspaceProvider>;
}
createRoot(document.getElementById('root')!).render(<StrictMode><ConfigProvider><Playground /></ConfigProvider></StrictMode>);
