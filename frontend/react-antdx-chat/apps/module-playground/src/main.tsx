/* eslint-disable react-refresh/only-export-components */
import '@agentstart/ui/style.css';
import '@agentstart/runtime/style.css';
import '@agentstart/chat/style.css';
import { StrictMode, Suspense, lazy, useState } from 'react';
import { createRoot } from 'react-dom/client';
import { ConfigProvider } from 'antd';
import { WorkspaceProvider } from '@agentstart/runtime';
import { ChatWindow } from '@agentstart/chat/components';
import type { ThreadMessage } from '@agentstart/chat/components';
import modules from 'virtual:workspace-modules';
import '@ant-design/x-markdown/themes/light.css';
import '@ant-design/x-markdown/themes/dark.css';
const module = modules.find(item => item.id === (import.meta.env.VITE_PREVIEW_MODULE || 'short-drama')) ?? modules.find(item => !['home', 'chat', 'applications', 'skills', 'tasks', 'assistant', 'projects', 'artifacts'].includes(item.id)) ?? modules.find(item => item.id === 'chat');
const Page = module ? lazy(module.pages[0].load) : () => <p>请选择模块</p>;
function Playground() {
    const [messages, setMessages] = useState<ThreadMessage[]>([]);
    return <WorkspaceProvider modules={modules}><div className="grid h-screen grid-cols-1 gap-4 p-4 lg:grid-cols-[1fr_360px]">
        <main className="min-h-0 overflow-auto"><Suspense fallback={<p>加载模块…</p>}><Page /></Suspense></main>
        <aside className="min-h-0"><ChatWindow messages={messages} onSend={text => setMessages(previous => [...previous,
            { key: `${previous.length}-user`, role: 'user', content: text },
            { key: `${previous.length}-assistant`, role: 'assistant', content: '这是组件接入预览，尚未调用生成服务。可通过 onSend 接入业务后端。' },
        ])} /></aside>
    </div></WorkspaceProvider>;
}
createRoot(document.getElementById('root')!).render(<StrictMode><ConfigProvider><Playground /></ConfigProvider></StrictMode>);
