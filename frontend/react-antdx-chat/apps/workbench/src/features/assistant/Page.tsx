import { useState } from 'react';
import type { CSSProperties } from 'react';
import { Alert, App, Avatar, Badge, Button, Card, Descriptions, Empty, Flex, Input, Modal, Segmented, Space, Tag, Timeline, Tooltip, Typography, theme } from 'antd';
import { ArrowLeftOutlined, ArrowRightOutlined, CheckCircleOutlined, ClockCircleOutlined, FileTextOutlined, InboxOutlined, InfoCircleOutlined, PlusOutlined, RobotOutlined, RollbackOutlined, SearchOutlined, SendOutlined, TeamOutlined } from '@ant-design/icons';
import { actOnAssistantTask, markAssistantRead, saveAssistantDraft, simulateAssistantTask, useAssistant } from '@agentstart/sdk/assistant';
import type { AssistantStatus, AssistantTask } from '@agentstart/sdk/assistant';
import { useModuleHistory } from '@agentstart/sdk/operation-history';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
import './assistant.css';

const { Title, Text, Paragraph } = Typography;
const statusLabel: Record<AssistantStatus, string> = { pending: '待我处理', working: '处理中', completed: '已完成', returned: '已退回' };
const statusColor: Record<AssistantStatus, string> = { pending: 'gold', working: 'blue', completed: 'green', returned: 'default' };
const filters = [{ value: 'active', label: '待处理' }, { value: 'all', label: '全部' }, { value: 'completed', label: '已完成' }, { value: 'returned', label: '已退回' }] as const;

function TaskDetail({ task }: { task: AssistantTask }) {
  const history = useModuleHistory('assistant', 'assistant');
  const { message } = App.useApp();
  const [returnOpen, setReturnOpen] = useState(false);
  const [reason, setReason] = useState('');
  const closed = task.status === 'completed' || task.status === 'returned';
  function act(action: 'claim' | 'confirm' | 'submit') {
    if (action === 'submit' && !task.draft.trim()) { void message.warning('请先填写解决方案'); return; }
    const result = action === 'claim' ? '已接单，开始处理。' : action === 'confirm' ? `已确认方案。${task.draft.trim() ? `意见：${task.draft.trim()}` : ''}` : `已提交解决方案：${task.draft.trim()}`;
    actOnAssistantTask(task.id, action, result);
    history.record(`${action === 'claim' ? '接单' : action === 'confirm' ? '确认方案' : '提交方案'} · ${task.title}`, `${task.title}\n${task.document}\n${task.draft}`, `${result}（本地演示，未发送给其他人员）`);
    void message.success(action === 'claim' ? '已接单（本地演示）' : '处理结果已记录（本地演示）');
  }
  return <>
    <article className="assistant-detail-main">
      <Space wrap size={8}><Tag color={statusColor[task.status]}>{statusLabel[task.status]}</Tag><Text type="secondary" className="assistant-caption">{task.document}</Text></Space>
      <Title level={3} className="assistant-task-title">{task.title}</Title>
      <Flex align="center" gap={12} className="assistant-sender">
        <Avatar size={40} className="assistant-person-avatar">{task.sender.slice(0, 1)}</Avatar>
        <div><Space wrap size={8}><Text strong>{task.agent}</Text><Text type="secondary">发起协作</Text></Space><Text type="secondary" className="assistant-sender-project">代表 {task.sender} · {task.project}</Text></div>
      </Flex>
      <Paragraph className="assistant-task-summary">{task.summary}</Paragraph>
      <Alert type="info" showIcon icon={<TeamOutlined />} title="为什么需要你" description={task.reason} />
      <Card size="small" className="assistant-document" title={<Space><FileTextOutlined />{task.kind === 'confirmation' ? '待确认单据' : '任务资料'}</Space>} extra={<Tag>演示数据</Tag>}>
        <Descriptions size="small" layout="vertical" column={{ xs: 1, sm: 2, md: 1, lg: 2, xl: 2, xxl: 2 }} items={task.fields.map(([label, children]) => ({ key: label, label, children }))} />
      </Card>
      {!closed ? <section className="assistant-solution">
        <Flex align="center" justify="space-between" gap={8} wrap className="assistant-section-label"><Text strong><label htmlFor={`solution-${task.id}`}>{task.kind === 'confirmation' ? '确认意见' : '我的解决方案'}</label></Text><Text type="secondary" className="assistant-caption">草稿自动保存</Text></Flex>
        <Input.TextArea id={`solution-${task.id}`} value={task.draft} onChange={e => saveAssistantDraft(task.id, e.target.value)} autoSize={{ minRows: 5, maxRows: 12 }} maxLength={5000} showCount placeholder={task.kind === 'confirmation' ? '补充你的判断或执行要求（选填）…' : '写下原因判断、排查步骤与建议…'} />
        <Flex justify="space-between" align="center" gap={12} wrap className="assistant-detail-actions">
          <Button icon={<RollbackOutlined />} onClick={() => { setReason(''); setReturnOpen(true); }}>退回任务</Button>
          <Space wrap>{task.status === 'pending' && <Button onClick={() => act('claim')}>接单处理</Button>}<Button type="primary" icon={task.kind === 'confirmation' ? <CheckCircleOutlined /> : <SendOutlined />} onClick={() => act(task.kind === 'confirmation' ? 'confirm' : 'submit')}>{task.kind === 'confirmation' ? '确认方案' : '提交解决方案'}</Button></Space>
        </Flex>
        <Paragraph type="secondary" className="assistant-caption assistant-local-note">操作仅保存在当前浏览器，不会通知他人或执行真实业务单据。</Paragraph>
      </section> : <Alert className="assistant-closed" showIcon type={task.status === 'completed' ? 'success' : 'info'} title={task.status === 'completed' ? '协作已完成，处理结果已归档' : '已退回，等待重新分配'} description="你可以在协作进展中查看完整处理记录。" />}
    </article>
    <aside className="assistant-progress" aria-label="协作进展">
      <Space><TeamOutlined /><Text strong>协作进展</Text></Space>
      <Paragraph type="secondary" className="assistant-progress-intro">每次交接与判断，都有迹可循。</Paragraph>
      <Flex align="center" gap={10} className="assistant-participants"><Avatar className="assistant-person-avatar">{task.sender[0]}</Avatar><ArrowRightOutlined /><Avatar className="assistant-bot-avatar" icon={<RobotOutlined />} /><ArrowRightOutlined /><Avatar className="assistant-self-avatar">我</Avatar></Flex>
      <Timeline items={task.records.map(r => ({ key: r.id, color: r.actor === '我' ? 'green' : 'blue', content: <div><Text strong>{r.actor}</Text><Paragraph type="secondary" className="assistant-record-text">{r.text}</Paragraph><Text type="secondary" className="assistant-caption"><time dateTime={new Date(r.at).toISOString()}>{new Date(r.at).toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })}</time></Text></div> }))} />
      <Card size="small" className="assistant-next-step"><Space><ClockCircleOutlined /><Text strong>{task.deadline}</Text></Space><Paragraph type="secondary">下一步：{closed ? '处理记录已归档' : task.kind === 'confirmation' ? '确认后由采购助理继续跟进' : '提交后由发起方评估与跟进'}（演示）</Paragraph></Card>
    </aside>
    <Modal title="退回协作任务" open={returnOpen} onCancel={() => setReturnOpen(false)} okText="记录退回原因" cancelText="继续处理" okButtonProps={{ disabled: !reason.trim() }} onOk={() => { actOnAssistantTask(task.id, 'return', `退回任务：${reason.trim()}`); history.record(`退回协作 · ${task.title}`, `${task.title}\n退回原因：${reason.trim()}`, '已记录退回原因（本地演示，未通知他人）。'); setReturnOpen(false); void message.success('退回原因已记录（本地演示）'); }}><Paragraph type="secondary">说明缺少的资料、时间冲突或其他原因，帮助协同中心调整分工。</Paragraph><Input.TextArea aria-label="退回原因" rows={4} value={reason} onChange={e => setReason(e.target.value)} maxLength={1000} showCount /></Modal>
  </>;
}

function AssistantWorkspace() {
  const { tasks, storageFailed } = useAssistant();
  const { token } = theme.useToken();
  const { location, navigate } = useWorkspaceNavigation();
  const [filter, setFilter] = useState<typeof filters[number]['value']>('active');
  const [query, setQuery] = useState('');
  const selectedId = location.search.get('task');
  const selected = tasks.find(t => t.id === selectedId);
  const visible = tasks.filter(t => (filter === 'all' || filter === 'active' && ['pending', 'working'].includes(t.status) || t.status === filter) && `${t.title} ${t.sender} ${t.project} ${t.agent} ${t.document}`.toLocaleLowerCase().includes(query.trim().toLocaleLowerCase()));
  const unread = tasks.filter(t => t.unread).length;
  const open = (task: AssistantTask) => { markAssistantRead(task.id); navigate('assistant', { task: task.id }, { replace: true }); };
  const stats = [
    { status: 'pending', label: '待处理', icon: <InboxOutlined /> },
    { status: 'working', label: '处理中', icon: <ClockCircleOutlined /> },
    { status: 'completed', label: '已完成', icon: <CheckCircleOutlined /> },
  ];
  const style = { '--assistant-accent': token.colorPrimary, '--assistant-accent-bg': token.colorPrimaryBg, '--assistant-surface': token.colorBgContainer, '--assistant-inset': token.colorFillAlter, '--assistant-border': token.colorBorderSecondary, '--assistant-text': token.colorText, '--assistant-muted': token.colorTextSecondary } as CSSProperties;
  return <div className="workspace-hub workspace-view-assistant">
    <div className="assistant-content" style={style}>
      <div className="assistant-compact-toolbar">
        <Space size={[8, 8]} wrap aria-label="协作任务统计">{stats.map(s => <Tag key={s.status} color={statusColor[s.status as AssistantStatus]} icon={s.icon}>{s.label} <strong>{tasks.filter(t => t.status === s.status).length}</strong></Tag>)}</Space>
        <Space size={8} className="assistant-toolbar-actions">
          <Tooltip title="交互演示：使用虚构人员与单据；操作仅保存在当前浏览器，不会通知他人。"><Button type="text" size="small" icon={<InfoCircleOutlined />} aria-label="查看演示说明">演示</Button></Tooltip>
          <Button icon={<PlusOutlined />} onClick={simulateAssistantTask}>模拟新任务</Button>
        </Space>
      </div>
      {storageFailed && <Alert className="assistant-storage-notice" type="warning" showIcon title="浏览器存储不可用，当前操作仅在本次页面会话保留。" />}
      <div className={`assistant-inbox${selected ? ' has-selection' : ''}`}>
        <section aria-label="协作任务列表" className="assistant-task-sidebar">
          <div className="assistant-inbox-toolbar"><Flex justify="space-between" align="center"><Space size={8}><InboxOutlined /><Title level={5}>协作收件箱</Title></Space><Badge count={unread} overflowCount={99} showZero color={token.colorPrimary} title={`${unread} 条未读`} /></Flex>
            <Input size="large" prefix={<SearchOutlined />} aria-label="搜索协作任务" placeholder="搜索任务、人员或项目" value={query} onChange={e => setQuery(e.target.value)} allowClear />
            <Segmented block aria-label="筛选任务" value={filter} onChange={setFilter} options={[...filters]} />
            <Text type="secondary" className="assistant-caption">{visible.length} 项协作{unread > 0 ? ` · ${unread} 条未读` : ''}</Text>
          </div>
          <div className="assistant-task-list">{visible.length ? visible.map(t => <Button type="text" key={t.id} onClick={() => open(t)} aria-pressed={selected?.id === t.id} className={`assistant-task-item${selected?.id === t.id ? ' is-selected' : ''}`}>
            <div className="assistant-task-item-content"><Flex justify="space-between" align="center"><Text type="secondary" className="assistant-caption">{t.kind === 'confirmation' ? <FileTextOutlined /> : <TeamOutlined />} {t.kind === 'confirmation' ? '单据确认' : '方案协作'}</Text>{t.unread && <Badge status="processing" title="未读" aria-label="未读" />}</Flex><Text strong className="assistant-item-title">{t.title}</Text><Text type="secondary" className="assistant-item-agent">{t.agent}</Text><Flex justify="space-between" align="center" gap={8}><Tag color={statusColor[t.status]}>{statusLabel[t.status]}</Tag><Text type="secondary" ellipsis className="assistant-item-project">{t.project}</Text></Flex></div>
          </Button>) : <Empty description="没有匹配的协作任务" image={Empty.PRESENTED_IMAGE_SIMPLE}>{query && <Button onClick={() => setQuery('')}>清空搜索</Button>}</Empty>}</div>
        </section>
        {selected ? <section className="assistant-detail"><div className="assistant-mobile-back"><Button type="text" icon={<ArrowLeftOutlined />} onClick={() => navigate('assistant', {}, { replace: true })}>返回任务列表</Button></div><div className="assistant-detail-layout"><TaskDetail key={selected.id} task={selected} /></div></section> : <div className="assistant-welcome"><Avatar shape="square" size={80} className="assistant-bot-avatar" icon={<RobotOutlined />} /><Title level={3}>每一次协作，都有来有往</Title><Paragraph type="secondary">选择一项任务，查看来龙去脉、确认单据，<br />或写下你的解决方案。</Paragraph>{visible[0] && <Button size="large" type="primary" icon={<ArrowRightOutlined />} iconPlacement="end" onClick={() => open(visible[0])}>查看{['completed', 'returned'].includes(visible[0].status) ? '处理记录' : '协作任务'}</Button>}<Space size={20} className="assistant-welcome-hints"><Text type="secondary"><FileTextOutlined /> 完整任务资料</Text><Text type="secondary"><TeamOutlined /> 协作记录留存</Text></Space></div>}
      </div>
    </div>
  </div>;
}
export default function AssistantPage() { return <App><AssistantWorkspace /></App>; }
