import { useEffect, useState } from 'react';
import { Badge, Button, Flex, Popover, Space, Tooltip, Typography } from 'antd';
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
  return <Popover open={!!task} placement="bottomRight" onOpenChange={visible => { if (!visible) close(); }} content={task ? <div role="status" style={{ width: 'min(300px, calc(100vw - 64px))', padding: 6 }}>
    <Flex align="center" justify="space-between" gap={12} style={{ marginBottom: 12 }}><Typography.Text type="secondary" style={{ fontSize: 12 }}>个人助理 · 演示消息</Typography.Text><Button type="text" size="small" icon={<CloseOutlined />} aria-label="关闭消息气泡" onClick={close} /></Flex>
    <Typography.Title level={5} style={{ margin: '0 0 8px' }}>有一项协作需要你处理</Typography.Title>
    <Typography.Paragraph type="secondary" style={{ lineHeight: 1.8 }}>{task.agent}：{task.title}</Typography.Paragraph>
    <Flex align="center" justify="space-between" wrap gap={12}><Space size={4}><Typography.Text type="secondary" style={{ fontSize: 12 }}>{task.deadline}</Typography.Text></Space><Button type="primary" onClick={() => open(task.id)}>查看任务</Button></Flex>
  </div> : null}>
    <Tooltip title="个人助理 · 查看协作任务">
      <Badge count={tasks.filter(t => t.unread).length} size="small" offset={[-2, 2]}>
        <Button type="default" shape="circle" size="large" icon={<RobotOutlined />} onClick={() => open()} aria-label="打开个人助理" />
      </Badge>
    </Tooltip>
  </Popover>;
}
