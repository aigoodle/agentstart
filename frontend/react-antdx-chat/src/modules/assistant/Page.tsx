import { useState } from 'react';
import { Alert, App, Avatar, Button, Empty, Input, Modal, Tag } from 'antd';
import { ArrowLeftOutlined, CheckCircleOutlined, ClockCircleOutlined, FileTextOutlined, MessageOutlined, PlusOutlined, RobotOutlined, SearchOutlined, SendOutlined, TeamOutlined } from '@ant-design/icons';
import { actOnAssistantTask, markAssistantRead, saveAssistantDraft, simulateAssistantTask, useAssistant } from '../../platform/assistant';
import type { AssistantStatus, AssistantTask } from '../../platform/assistant';
import { useWorkspaceNavigation } from '../../platform/navigation';

const statusLabel: Record<AssistantStatus, string> = { pending: '待我处理', working: '处理中', completed: '已完成', returned: '已退回' };
const statusColor: Record<AssistantStatus, string> = { pending: 'gold', working: 'blue', completed: 'green', returned: 'default' };
const filters = [{ id: 'active', label: '待我处理' }, { id: 'all', label: '全部记录' }, { id: 'completed', label: '已完成' }, { id: 'returned', label: '已退回' }] as const;

function TaskDetail({ task }: { task: AssistantTask }) {
  const { message } = App.useApp();
  const [returnOpen, setReturnOpen] = useState(false);
  const [reason, setReason] = useState('');
  const closed = task.status === 'completed' || task.status === 'returned';
  function act(action: 'claim' | 'confirm' | 'submit') {
    if (action === 'submit' && !task.draft.trim()) { void message.warning('请先填写解决方案'); return; }
    actOnAssistantTask(task.id, action, action === 'claim' ? '已接单，开始处理。' : action === 'confirm' ? `已确认方案。${task.draft.trim() ? `意见：${task.draft.trim()}` : ''}` : `已提交解决方案：${task.draft.trim()}`);
    void message.success(action === 'claim' ? '已接单（本地演示）' : '处理结果已记录（本地演示）');
  }
  return <>
    <div className="min-w-0 flex-1 px-5 py-6 lg:px-8">
      <div className="flex flex-wrap items-center gap-2"><Tag color={statusColor[task.status]}>{statusLabel[task.status]}</Tag><span className="text-xs text-slate-400">{task.document}</span></div>
      <h2 className="mt-4 text-2xl font-semibold leading-snug tracking-tight">{task.title}</h2>
      <div className="mt-4 flex items-center gap-3 text-sm"><Avatar className="!bg-blue-100 !text-blue-700">{task.sender.slice(0, 1)}</Avatar><div><span className="font-medium">{task.agent}</span><span className="ml-2 text-slate-400">发起协作</span><p className="mt-1 text-xs text-slate-500">代表 {task.sender} · {task.project}</p></div></div>
      <p className="mt-6 text-sm leading-7 text-slate-600 dark:text-slate-300">{task.summary}</p>
      <div className="mt-5 rounded-xl border-l-4 border-blue-400 bg-blue-50/80 px-4 py-3 dark:bg-blue-950/40"><div className="flex items-center gap-2 text-xs font-semibold text-blue-700 dark:text-blue-300"><TeamOutlined /> 为什么需要你</div><p className="mt-2 text-sm leading-6 text-slate-600 dark:text-slate-300">{task.reason}</p></div>
      <section className="mt-7 overflow-hidden rounded-xl border border-slate-200 dark:border-slate-700">
        <div className="flex items-center justify-between border-b border-slate-200 bg-slate-50 px-4 py-3 dark:border-slate-700 dark:bg-slate-800"><h3 className="flex items-center gap-2 text-sm font-semibold"><FileTextOutlined className="text-blue-500" /> {task.kind === 'confirmation' ? '待确认单据' : '任务资料'}</h3><span className="text-xs text-slate-400">演示数据</span></div>
        <dl className="grid grid-cols-1 sm:grid-cols-2">{task.fields.map(([name, value]) => <div key={name} className="border-b border-slate-100 px-4 py-4 dark:border-slate-800"><dt className="text-xs text-slate-500">{name}</dt><dd className="mt-2 text-sm font-medium">{value}</dd></div>)}</dl>
      </section>
      {!closed ? <section className="mt-7">
        <div className="mb-3 flex items-center justify-between"><label htmlFor={`solution-${task.id}`} className="text-sm font-semibold">{task.kind === 'confirmation' ? '确认意见' : '我的解决方案'}</label><span className="text-xs text-slate-400">输入自动保存草稿</span></div>
        <Input.TextArea id={`solution-${task.id}`} value={task.draft} onChange={e => saveAssistantDraft(task.id, e.target.value)} rows={5} maxLength={5000} showCount placeholder={task.kind === 'confirmation' ? '补充你的判断或执行要求（选填）…' : '写下原因判断、排查步骤与建议。你的方案会保留在协作记录中…'} />
        <div className="mt-7 flex flex-wrap items-center justify-between gap-3"><Button onClick={() => setReturnOpen(true)}>退回并说明原因</Button><div className="flex gap-2">{task.status === 'pending' && <Button onClick={() => act('claim')}>接单处理</Button>}<Button type="primary" icon={task.kind === 'confirmation' ? <CheckCircleOutlined /> : <SendOutlined />} onClick={() => act(task.kind === 'confirmation' ? 'confirm' : 'submit')}>{task.kind === 'confirmation' ? '确认方案' : '提交解决方案'}</Button></div></div>
        <p className="mt-4 text-xs leading-5 text-slate-400">此版本仅记录本地操作，不会发送给其他人员或执行真实业务单据。</p>
      </section> : <div className="mt-7 rounded-xl bg-slate-50 p-5 dark:bg-slate-800"><CheckCircleOutlined className="mr-2 text-emerald-500" /><span className="text-sm">{task.status === 'completed' ? '你的处理结果已保留在右侧协作记录中。' : '已记录退回原因，等待重新分配（演示）。'}</span></div>}
    </div>
    <aside className="w-full shrink-0 border-t border-slate-200 bg-slate-50/60 p-5 xl:w-72 xl:border-t-0 xl:border-l dark:border-slate-700 dark:bg-slate-800/30">
      <h3 className="flex items-center gap-2 text-sm font-semibold"><TeamOutlined /> 协作进展</h3>
      <p className="mt-2 text-xs leading-5 text-slate-500">围绕同一件事，保留每次交接和你的判断。</p>
      <div className="mt-6 flex items-center gap-2"><Avatar size="small" className="!bg-violet-100 !text-violet-700">{task.sender[0]}</Avatar><span className="h-px w-6 bg-slate-300" /><Avatar size="small" className="!bg-blue-100 !text-blue-700" icon={<RobotOutlined />} /><span className="h-px w-6 bg-slate-300" /><Avatar size="small" className="!bg-emerald-100 !text-emerald-700">我</Avatar></div>
      <div className="mt-7 space-y-6">{task.records.map((r, i) => <div key={r.id} className="relative pl-5"><span className={`absolute top-1 left-0 h-2 w-2 rounded-full ${r.actor === '我' ? 'bg-emerald-500' : 'bg-blue-400'}`} />{i !== task.records.length - 1 && <span className="absolute top-5 -bottom-5 left-[3px] w-px bg-slate-200 dark:bg-slate-700" />}<strong className="text-xs font-medium">{r.actor}</strong><p className="mt-2 whitespace-pre-wrap break-words text-xs leading-6 text-slate-500 dark:text-slate-400">{r.text}</p><time className="mt-2 block text-[11px] text-slate-400">{new Date(r.at).toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit' })}</time></div>)}</div>
      <div className="mt-8 rounded-xl border border-dashed border-slate-200 p-3 text-xs leading-6 text-slate-500 dark:border-slate-700"><ClockCircleOutlined className="mr-2" />{task.deadline}<p>下一步：{closed ? '处理记录已归档' : task.kind === 'confirmation' ? '确认后由采购助理继续跟进' : '提交后由发起方评估与跟进'}（演示）</p></div>
    </aside>
    <Modal title="退回协作任务" open={returnOpen} onCancel={() => setReturnOpen(false)} okText="记录退回原因" cancelText="继续处理" okButtonProps={{ disabled: !reason.trim() }} onOk={() => { actOnAssistantTask(task.id, 'return', `退回任务：${reason.trim()}`); setReturnOpen(false); void message.success('退回原因已记录（本地演示）'); }}><p className="my-4 text-sm text-slate-500">说明缺少的资料、时间冲突或其他原因，帮助协同中心调整分工。</p><Input.TextArea aria-label="退回原因" rows={4} value={reason} onChange={e => setReason(e.target.value)} maxLength={1000} /></Modal>
  </>;
}

function AssistantWorkspace() {
  const { tasks, storageFailed } = useAssistant();
  const { location, navigate } = useWorkspaceNavigation();
  const [filter, setFilter] = useState<typeof filters[number]['id']>('active');
  const [query, setQuery] = useState('');
  const selectedId = location.search.get('task');
  const selected = tasks.find(t => t.id === selectedId);
  const visible = tasks.filter(t => (filter === 'all' || filter === 'active' && ['pending', 'working'].includes(t.status) || t.status === filter) && `${t.title} ${t.sender} ${t.project}`.includes(query.trim()));
  const active = tasks.filter(t => ['pending', 'working'].includes(t.status));
  const open = (task: AssistantTask) => { markAssistantRead(task.id); navigate('assistant', { task: task.id }, { replace: true }); };
  return <div className="min-h-full bg-[#f5f7fb] p-4 text-slate-800 md:p-6 dark:bg-[#141a24] dark:text-slate-100">
    <div className="mx-auto max-w-[1520px]">
      <header className="mb-6 flex flex-wrap items-start justify-between gap-4"><div><div className="mb-2 flex items-center gap-2 text-xs text-slate-500"><span>我的工作空间</span><span>/</span><span>个人助理</span></div><h1 className="text-3xl font-semibold tracking-tight">让协作，来到你身边。</h1><p className="mt-3 text-sm text-slate-500 dark:text-slate-400">我会接住分配给你的工作，把需要你判断的事情带到这里。</p></div><Button icon={<PlusOutlined />} onClick={simulateAssistantTask}>模拟收到新任务</Button></header>
      <div className="mb-5 flex flex-wrap items-center gap-x-6 gap-y-3 rounded-2xl border border-blue-100 bg-blue-50 px-5 py-4 dark:border-blue-900 dark:bg-blue-950/40"><div className="flex h-12 w-12 items-center justify-center rounded-2xl bg-blue-600 text-2xl text-white"><RobotOutlined /></div><div className="flex-1"><strong className="text-sm">你的个人助理</strong><p className="mt-1 text-xs leading-5 text-slate-500 dark:text-slate-400">今天有 {active.length} 项协作等待推进，我已为你整理好上下文。</p></div><div className="flex gap-7"><div><strong className="text-xl text-amber-600">{tasks.filter(t => t.status === 'pending').length}</strong><span className="ml-2 text-xs text-slate-500">待处理</span></div><div><strong className="text-xl text-blue-600 dark:text-blue-300">{tasks.filter(t => t.status === 'working').length}</strong><span className="ml-2 text-xs text-slate-500">处理中</span></div><div><strong className="text-xl text-emerald-600">{tasks.filter(t => t.status === 'completed').length}</strong><span className="ml-2 text-xs text-slate-500">已完成</span></div></div></div>
      <div className="mb-4 flex items-start gap-2 text-xs leading-5 text-slate-500"><MessageOutlined className="mt-1" />交互演示 · 使用虚构人员与单据；操作仅保存在当前浏览器，不会通知他人。</div>
      {storageFailed && <Alert className="mb-4" type="warning" showIcon title="浏览器存储不可用，当前操作仅在本次页面会话保留。" />}
      <div className="flex min-h-[640px] flex-col overflow-hidden rounded-2xl border border-slate-200 bg-white lg:flex-row dark:border-slate-700 dark:bg-[#1b2330]">
        <section aria-label="协作任务列表" className={`w-full shrink-0 border-slate-200 lg:w-[310px] lg:border-r dark:border-slate-700 ${selected ? 'hidden lg:block' : ''}`}>
          <div className="p-4"><div className="mb-4 flex items-center justify-between"><h2 className="text-sm font-semibold">协作收件箱</h2><span className="text-xs text-slate-400">{tasks.filter(t => t.unread).length} 条未读</span></div><Input prefix={<SearchOutlined />} aria-label="搜索协作任务" placeholder="搜索任务、人员或项目" value={query} onChange={e => setQuery(e.target.value)} allowClear /><div className="mt-4 flex flex-wrap gap-1" aria-label="筛选任务">{filters.map(f => <button key={f.id} aria-pressed={filter === f.id} onClick={() => setFilter(f.id)} className={`cursor-pointer rounded-lg px-2.5 py-2 text-xs focus-visible:outline-2 focus-visible:outline-blue-500 ${filter === f.id ? 'bg-blue-50 font-semibold text-blue-600 dark:bg-blue-950 dark:text-blue-300' : 'text-slate-500 hover:bg-slate-50 dark:hover:bg-slate-800'}`}>{f.label}</button>)}</div></div>
          <div className="max-h-[640px] overflow-y-auto">{visible.length ? visible.map(t => <button key={t.id} onClick={() => open(t)} className={`block w-full cursor-pointer border-t border-slate-100 px-5 py-5 text-left focus-visible:outline-2 focus-visible:outline-blue-500 dark:border-slate-800 ${selected?.id === t.id ? 'border-l-[3px] border-l-blue-500 bg-blue-50/60 dark:bg-blue-950/30' : 'border-l-[3px] border-l-transparent hover:bg-slate-50 dark:hover:bg-slate-800/60'}`}><div className="mb-2 flex items-center justify-between"><span className="text-[11px] text-slate-500">{t.kind === 'confirmation' ? '单据确认' : '方案协作'}</span>{t.unread && <span aria-label="未读" className="h-1.5 w-1.5 rounded-full bg-blue-500" />}</div><h3 className="text-sm font-semibold leading-6">{t.title}</h3><p className="mt-2 text-xs text-slate-500">{t.agent}</p><div className="mt-3 flex items-center justify-between"><Tag color={statusColor[t.status]}>{statusLabel[t.status]}</Tag><span className="truncate text-[11px] text-slate-400">{t.project}</span></div></button>) : <Empty className="!my-14" description="没有匹配的协作任务" image={Empty.PRESENTED_IMAGE_SIMPLE} />}</div>
        </section>
        {selected ? <div className="flex min-w-0 flex-1 flex-col"><div className="px-5 pt-4 lg:hidden"><Button type="text" icon={<ArrowLeftOutlined />} onClick={() => navigate('assistant', {}, { replace: true })}>返回任务列表</Button></div><div className="flex min-w-0 flex-1 flex-col xl:flex-row"><TaskDetail key={selected.id} task={selected} /></div></div> : <div className="flex min-h-80 flex-1 flex-col items-center justify-center px-8 text-center"><div className="mb-5 flex h-20 w-20 items-center justify-center rounded-3xl bg-blue-50 text-4xl text-blue-500 dark:bg-blue-950"><RobotOutlined /></div><h2 className="text-xl font-semibold">每一次协作，都有来有往</h2><p className="mt-3 max-w-sm text-sm leading-7 text-slate-500">选择一项任务，查看来龙去脉、确认单据，或写下你的解决方案。</p>{visible[0] && <Button className="mt-6" type="primary" onClick={() => open(visible[0])}>查看{visible[0].status === 'completed' ? '处理记录' : '协作任务'}</Button>}</div>}
      </div>
    </div>
  </div>;
}
export default function AssistantPage() { return <App><AssistantWorkspace /></App>; }
