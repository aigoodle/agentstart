import { useEffect, useState } from 'react';
import { Badge, Button, Tooltip } from 'antd';
import { CloseOutlined, RobotOutlined } from '@ant-design/icons';
import { dismissAssistantNotice, markAssistantRead, useAssistant } from '@agentstart/sdk/assistant';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';

export default function AssistantEntry() {
  const { tasks, noticeId } = useAssistant();
  const { navigate } = useWorkspaceNavigation();
  const [welcome, setWelcome] = useState(false);
  useEffect(() => {
    try { if (sessionStorage.getItem('assistant-demo-notice-seen')) return; } catch { /* Preview also works without session storage. */ }
    const timer = window.setTimeout(() => { setWelcome(true); try { sessionStorage.setItem('assistant-demo-notice-seen', '1'); } catch { /* Notice is session-only. */ } }, 2500);
    return () => window.clearTimeout(timer);
  }, []);
  const task = tasks.find(t => t.id === noticeId) || (welcome ? tasks.find(t => t.unread) : undefined);
  const close = () => { setWelcome(false); dismissAssistantNotice(); };
  const open = (id?: string) => { close(); if (id) markAssistantRead(id); navigate('assistant', id ? { task: id } : {}); };
  return <div className="relative">
    <Tooltip title="个人助理 · 查看协作任务">
      <Badge count={tasks.filter(t => t.unread).length} size="small" offset={[-2, 2]}>
        <button onClick={() => open()} aria-label="打开个人助理" className="flex h-10 w-10 cursor-pointer items-center justify-center rounded-full border border-blue-200 bg-blue-50 text-xl text-blue-600 transition-colors hover:bg-blue-100 focus-visible:outline-2 focus-visible:outline-offset-4 focus-visible:outline-blue-500 dark:border-blue-800 dark:bg-blue-950 dark:text-blue-300"><RobotOutlined /></button>
      </Badge>
    </Tooltip>
    {task && <div role="status" className="absolute top-14 right-0 z-50 w-[min(350px,calc(100vw-32px))] rounded-2xl border border-blue-200 bg-white p-5 text-left text-slate-800 shadow-xl dark:border-slate-700 dark:bg-slate-900 dark:text-slate-100">
      <div className="mb-3 flex items-center justify-between"><span className="text-xs font-medium text-blue-600 dark:text-blue-300">个人助理 · 演示消息</span><Button type="text" size="small" icon={<CloseOutlined />} aria-label="关闭消息气泡" onClick={close} /></div>
      <strong className="block text-base">有一项协作需要你处理</strong><p className="mt-2 text-sm leading-6 text-slate-500 dark:text-slate-400">{task.agent}：{task.title}</p>
      <div className="mt-4 flex items-center justify-between"><span className="text-xs text-slate-400">{task.deadline}</span><Button type="primary" onClick={() => open(task.id)}>查看任务</Button></div>
    </div>}
  </div>;
}
