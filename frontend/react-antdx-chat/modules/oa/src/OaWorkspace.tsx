import { useEffect, useRef, useState } from 'react';
import type { CSSProperties, ReactNode } from 'react';
import { Alert, Button, Drawer, Empty, Input, Modal, Segmented, Select, Skeleton, Space, Table, Tabs, Tag, Tooltip, theme } from 'antd';
import {
  AppstoreOutlined, ArrowRightOutlined, CalendarOutlined, CheckCircleFilled,
  CheckSquareOutlined, ClockCircleOutlined, CoffeeOutlined, CopyOutlined,
  DollarOutlined, ExportOutlined, FileTextOutlined, InboxOutlined, MailOutlined,
  ReloadOutlined, SearchOutlined, SendOutlined, ShoppingOutlined, ThunderboltFilled,
  SafetyCertificateOutlined, VideoCameraOutlined, CloseOutlined,
} from '@ant-design/icons';
import { demoOaService } from './demo';
import { categoryLabels, formatDate, formatTime, isActionable, isDueSoon, safeSourceUrl, selectItems, shanghaiDay, statusLabels, summarizeOffice, viewLabels } from './model';
import type { OaAnswer } from './model';
import type { OaCategory, OaItem, OaService, OaShortcut, OaSnapshot, OaView } from './types';
import './style.css';
const categoryIcons: Record<OaCategory, ReactNode> = { expense: <DollarOutlined />, leave: <CoffeeOutlined />, purchase: <ShoppingOutlined />, travel: <SendOutlined />, notice: <MailOutlined />, attendance: <CheckSquareOutlined /> };
const viewIcons: Record<OaView, ReactNode> = { overview: <AppstoreOutlined />, pending: <InboxOutlined />, applications: <FileTextOutlined />, copied: <CopyOutlined />, calendar: <CalendarOutlined />, services: <AppstoreOutlined /> };
function ColorIcon({ category, children }: { category: OaCategory | 'assistant'; children?: ReactNode }) {
  return <span className={`oa-icon oa-color-${category}`}>{children || (category !== 'assistant' && categoryIcons[category])}</span>;
}
function SourceButton({ url, label = '前往 OA 办理', onUnavailable }: { url?: string; label?: string; onUnavailable: () => void }) {
  const href = safeSourceUrl(url);
  return href ? <Button type="primary" href={href} target="_blank" rel="noopener noreferrer" icon={<ExportOutlined />}>{label}</Button> : <Button icon={<ExportOutlined />} onClick={onUnavailable}>{label}</Button>;
}
export interface OaWorkspaceProps {
  service?: OaService;
  view?: OaView;
  onViewChange?: (view: OaView) => void;
}
export function OaWorkspace({ service = demoOaService, view: controlledView, onViewChange }: OaWorkspaceProps) {
  const { token } = theme.useToken();
  const [localView, setLocalView] = useState<OaView>('overview');
  const view = controlledView ?? localView;
  const [snapshot, setSnapshot] = useState<OaSnapshot | null>(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [query, setQuery] = useState('');
  const [category, setCategory] = useState('all');
  const [applicationStatus, setApplicationStatus] = useState('all');
  const [selected, setSelected] = useState<OaItem | null>(null);
  const [shortcut, setShortcut] = useState<OaShortcut | null>(null);
  const [notice, setNotice] = useState(false);
  const [question, setQuestion] = useState('');
  const [answer, setAnswer] = useState<OaAnswer | null>(null);
  const [now, setNow] = useState(() => new Date());
  const request = useRef<AbortController | null>(null);
  const assistantInput = useRef<import('antd').InputRef>(null);
  useEffect(() => {
    const controller = new AbortController();
    request.current?.abort(); request.current = controller;
    // A host may replace the service when switching identity; clear the previous snapshot before loading.
    Promise.resolve().then(async () => {
      if (controller.signal.aborted) return;
      setSnapshot(null); setSelected(null); setShortcut(null); setAnswer(null); setLoading(true); setError('');
      try {
        const result = await service.load(controller.signal);
        if (!controller.signal.aborted) { setSnapshot(result); setNow(new Date()); }
      } catch (cause) {
        if (!controller.signal.aborted) setError(cause instanceof Error ? cause.message : '加载失败，请重试。');
      } finally { if (!controller.signal.aborted) setLoading(false); }
    });
    return () => controller.abort();
  }, [service]);
  const refresh = async () => {
    request.current?.abort();
    const controller = new AbortController(); request.current = controller;
    setLoading(true); setError(''); setAnswer(null); setSelected(null);
    try {
      const result = await service.load(controller.signal);
      if (!controller.signal.aborted) { setSnapshot(result); setNow(new Date()); }
    } catch (cause) {
      if (!controller.signal.aborted) setError(cause instanceof Error ? cause.message : '加载失败，请重试。');
    } finally { if (!controller.signal.aborted) setLoading(false); }
  };
  const switchView = (next: OaView) => {
    setQuery(''); setCategory('all'); setApplicationStatus('all'); setLocalView(next); onViewChange?.(next);
  };
  const ask = (text: string) => {
    if (!snapshot || !text.trim() || loading || error) return;
    setQuestion(text); setAnswer(summarizeOffice(snapshot, text, now));
  };
  const items = snapshot?.items ?? [];
  const pending = items.filter(isActionable);
  const due = pending.filter(item => isDueSoon(item, now));
  const processing = items.filter(item => item.relation === 'applications' && item.status === 'processing');
  const unread = items.filter(item => item.relation === 'copied' && item.status === 'unread');
  const activeCategory = category === 'due' && view !== 'pending' && view !== 'overview' ? 'all' : category;
  const compact = view === 'applications' || view === 'pending' || view === 'copied';
  const visibleItems = (activeCategory === 'due' ? selectItems(due, view, query) : selectItems(items, view, query, activeCategory)).filter(item => view !== 'applications' || applicationStatus === 'all' || item.status === applicationStatus);
  const todayEvents = (snapshot?.events ?? []).filter(event => shanghaiDay(event.startAt) === shanghaiDay(now)).sort((a, b) => Date.parse(a.startAt) - Date.parse(b.startAt));
  const greeting = new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', hour: 'numeric', hour12: false }).format(now);
  const hour = Number.parseInt(greeting);
  const dateLabel = new Intl.DateTimeFormat('zh-CN', { timeZone: 'Asia/Shanghai', month: 'long', day: 'numeric', weekday: 'long' }).format(now);
  const style = {
    '--oa-panel': `var(--ws-surface, ${token.colorBgContainer})`, '--oa-soft': `var(--ws-inset, ${token.colorFillQuaternary})`,
    '--oa-text': `var(--ws-text, ${token.colorText})`, '--oa-muted': `var(--ws-muted, ${token.colorTextSecondary})`,
    '--oa-line': `var(--ws-line, ${token.colorBorderSecondary})`, '--oa-bg': token.colorBgLayout,
  } as CSSProperties;
  const stats = [
    { label: '待我处理', value: pending.length, hint: '需要我继续推进', icon: <InboxOutlined />, tone: 'expense', next: 'pending' as OaView },
    { label: '即将到期', value: due.length, hint: '已到期或 24 小时内', icon: <ClockCircleOutlined />, tone: 'purchase', next: 'pending' as OaView },
    { label: '进行中申请', value: processing.length, hint: '随时掌握办理进度', icon: <SendOutlined />, tone: 'travel', next: 'applications' as OaView },
    { label: '抄送待阅', value: unread.length, hint: '与我相关的新消息', icon: <MailOutlined />, tone: 'leave', next: 'copied' as OaView },
  ];
  const renderSchedule = (full = false) => <section className={`oa-panel oa-schedule ${full ? 'oa-schedule-full' : ''}`}>
    <div className="oa-section-heading"><div><h2>今日安排 <span className="oa-count">{todayEvents.length}</span></h2><p>{dateLabel}</p></div><span className="oa-heading-icon"><CalendarOutlined /></span></div>
    {todayEvents.length ? <div className="oa-timeline">{todayEvents.map(event => <button className={`oa-event oa-event-${event.kind}`} key={event.id} onClick={() => {
      const related = items.find(item => event.location.includes(item.id));
      if (related) setSelected(related); else setShortcut({ id: event.id, label: event.title, description: `${formatTime(event.startAt)}–${formatTime(event.endAt)} · ${event.location}`, category: 'notice', sourceUrl: event.sourceUrl });
    }}><span className="oa-event-time">{formatTime(event.startAt)}</span><span className="oa-event-marker" /><span className="oa-event-content"><strong>{event.title}</strong><small>{event.kind === 'meeting' ? <VideoCameraOutlined /> : event.kind === 'focus' ? <CoffeeOutlined /> : <ClockCircleOutlined />}{event.location}</small>{full && <small>{formatTime(event.startAt)}–{formatTime(event.endAt)}</small>}</span></button>)}</div> : <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="今天暂无安排" />}
    {!full && <Button type="link" size="small" className="oa-text-button oa-schedule-link" onClick={() => switchView('calendar')}>查看我的日程 <ArrowRightOutlined /></Button>}
  </section>;
  const renderServices = (full = false) => <section className={`oa-panel oa-services ${full ? 'oa-services-full' : ''}`}>
    <div className="oa-section-heading"><div><h2>常用服务</h2><p>从这里，快速开始</p></div>{!full && <button className="oa-text-button" onClick={() => switchView('services')}>全部 <ArrowRightOutlined /></button>}</div>
    <div className="oa-shortcuts">{snapshot?.shortcuts.map(item => <button className="oa-shortcut" key={item.id} onClick={() => setShortcut(item)}><ColorIcon category={item.category} /><strong>{item.label}</strong>{full && <small>{item.description}</small>}</button>)}</div>
    {snapshot && !snapshot.shortcuts.length && <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="暂无可用服务" />}
  </section>;
  return <div className={`oa-workspace${compact ? ' oa-workspace-compact' : ''}`} style={style}>
    <Tabs className="oa-view-tabs" activeKey={view} onChange={next => switchView(next as OaView)} size="small" tabBarGutter={22} aria-label="我的办公导航"
      items={(Object.keys(viewLabels) as OaView[]).map(key => ({ key, icon: viewIcons[key], label: <Space size={6}>{viewLabels[key]}{key === 'pending' && pending.length > 0 && <Tag>{pending.length}</Tag>}</Space> }))}
      tabBarExtraContent={<Space size={8}><Tooltip title={snapshot?.mode === 'live' ? snapshot.sourceName : '当前使用演示数据，未连接企业 OA'}><Tag color={snapshot?.mode === 'live' ? 'green' : 'gold'}>{snapshot?.mode === 'live' ? snapshot.sourceName : '演示'}</Tag></Tooltip><Button size="small" icon={<ReloadOutlined spin={loading} />} loading={loading} onClick={() => void refresh()} aria-label="刷新办公事项">刷新</Button></Space>} />
    {error && <Alert className="oa-alert" type="warning" showIcon title="OA 信息暂时无法更新" description={`${error}${snapshot ? ' 下方保留上次快照，请以 OA 实际状态为准。' : ''}`} action={<Button onClick={() => void refresh()} loading={loading}>重试</Button>} />}
    {!snapshot && loading ? <div className="oa-panel oa-loading"><Skeleton active paragraph={{ rows: 12 }} /></div> : !snapshot ? <div className="oa-panel oa-loading"><Empty description="尚未获取到个人办公信息"><Button onClick={() => void refresh()}>重新加载</Button></Empty></div> : <>
      {view === 'overview' && <section className="oa-welcome"><div><div className="oa-welcome-date"><span className="oa-sun">✦</span>{dateLabel}</div><h2>{hour < 12 ? '上午好' : hour < 18 ? '下午好' : '晚上好'}，让工作有条不紊。</h2><p>你有 <strong>{pending.length}</strong> 项待办{due.length > 0 ? `，其中 ${due.length} 项已到期或即将到期` : ''}。从最重要的一件开始。</p><button className="oa-welcome-button" onClick={() => { assistantInput.current?.focus(); ask('今天有哪些需要我处理的事？'); }}><ThunderboltFilled />生成今日简报<ArrowRightOutlined /></button></div><div className="oa-welcome-art" aria-hidden="true"><div className="oa-art-sheet"><span className="oa-art-heading" /><span className="oa-art-check"><CheckCircleFilled /><i /></span><span className="oa-art-check"><CheckCircleFilled /><i /></span><span className="oa-art-check oa-art-unchecked"><ClockCircleOutlined /><i /></span></div><span className="oa-art-calendar"><CalendarOutlined /></span><span className="oa-art-spark">✦</span></div></section>}
      {compact ? <div className="oa-compact-stats" aria-label="个人办公统计">{stats.map(stat => <Tooltip key={stat.label} title={stat.hint}><Button type="text" size="small" icon={stat.icon} onClick={() => { switchView(stat.next); if (stat.label === '即将到期') setCategory('due'); }}>{stat.label}<strong>{stat.value}</strong></Button></Tooltip>)}</div> : <>
      {view === 'overview' && <div className="oa-stat-grid">{stats.map(stat => <button key={stat.label} className="oa-stat" onClick={() => { switchView(stat.next); if (stat.label === '即将到期') setCategory('due'); }}><span className={`oa-icon oa-color-${stat.tone}`}>{stat.icon}</span><div><span className="oa-stat-label">{stat.label}</span><strong>{stat.value}<small>项</small></strong><span className="oa-stat-hint">{stat.hint}</span></div><ArrowRightOutlined className="oa-stat-arrow" /></button>)}</div>}
      </>}
      <div className="oa-content-grid"><div className="oa-main-column">
        {view === 'calendar' ? renderSchedule(true) : view === 'services' ? renderServices(true) : <section className="oa-panel oa-inbox">
          <div className="oa-section-heading"><div><h2>{view === 'overview' ? '需要我关注' : viewLabels[view]}<span className="oa-count">{visibleItems.length}</span></h2><p>{view === 'applications' ? '关注申请进度，及时补充所需信息' : view === 'copied' ? '及时了解与我相关的消息' : '按截止时间排序，优先处理临近事项'}</p></div>{view === 'overview' && <button className="oa-text-button" onClick={() => switchView('pending')}>全部待办 <ArrowRightOutlined /></button>}</div>
          {view === 'applications' && <div className="oa-application-status"><Segmented value={applicationStatus} onChange={setApplicationStatus} aria-label="申请状态" options={[{ value: 'all', label: '全部申请' }, { value: 'processing', label: '进行中' }, { value: 'completed', label: '已完成' }, { value: 'returned', label: '已退回' }]} /></div>}
          <div className="oa-filters"><Input prefix={<SearchOutlined />} placeholder="搜索事项、发起人或编号" aria-label="搜索办公事项" allowClear value={query} onChange={event => setQuery(event.target.value)} /><Select aria-label="事项类型" value={activeCategory} onChange={setCategory} options={[{ value: 'all', label: '全部类型' }, ...(view === 'pending' || view === 'overview' ? [{ value: 'due', label: '即将到期' }] : []), ...Object.entries(categoryLabels).map(([value, label]) => ({ value, label }))]} /></div>
          {compact ? <Table<OaItem> className="oa-record-table" size="small" rowKey="id" dataSource={visibleItems} loading={loading} tableLayout="fixed"
            pagination={{ pageSize: 8, hideOnSinglePage: true, size: 'small', showTotal: total => `共 ${total} 项`, showSizeChanger: false }}
            locale={{ emptyText: <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={query || activeCategory !== 'all' || applicationStatus !== 'all' ? '没有匹配的事项' : '这里暂时没有事项'}>{(query || activeCategory !== 'all' || applicationStatus !== 'all') && <Button size="small" onClick={() => { setQuery(''); setCategory('all'); setApplicationStatus('all'); }}>清空筛选</Button>}</Empty> }}
            columns={[
              { title: view === 'applications' ? '申请事项' : '办公事项', key: 'title', render: (_, item) => <div className="oa-table-subject"><ColorIcon category={item.category} /><div><Button type="link" className="oa-table-title" onClick={() => setSelected(item)}>{item.title}</Button><span className="oa-table-meta">{item.id} · {categoryLabels[item.category]} · {item.initiator}</span></div></div> },
              { title: '当前节点', dataIndex: 'node', key: 'node', width: 128, responsive: ['lg'], ellipsis: true },
              { title: '状态', key: 'status', width: 88, render: (_, item) => <Tag color={item.status === 'processing' ? 'blue' : item.status === 'completed' || item.status === 'read' ? 'green' : item.status === 'returned' ? 'orange' : 'gold'}>{statusLabels[item.status]}</Tag> },
              { title: '时间', key: 'time', width: 130, responsive: ['xl'], render: (_, item) => <span className={isDueSoon(item, now) ? 'oa-deadline' : 'oa-table-time'}>{formatDate(item.dueAt ?? item.updatedAt)} {formatTime(item.dueAt ?? item.updatedAt)}<small>{item.dueAt ? '截止' : '更新'}</small></span> },
              { title: '', key: 'action', width: 48, render: (_, item) => <Button type="text" size="small" icon={<ArrowRightOutlined />} aria-label={`查看${item.title}`} onClick={() => setSelected(item)} /> },
            ]} /> : <>
          <div className="oa-item-list">{visibleItems.map(item => <button key={item.id} className="oa-item" onClick={() => setSelected(item)}><ColorIcon category={item.category} /><span className="oa-item-body"><span className="oa-item-title">{item.title}</span><span className="oa-item-meta"><span>{item.initiator}</span><span>{categoryLabels[item.category]}</span><span>{item.node}</span></span></span><span className="oa-item-end"><span className={`oa-status oa-status-${item.status}`}>{statusLabels[item.status]}</span><small className={isDueSoon(item, now) ? 'oa-deadline' : ''}>{item.dueAt ? `${formatDate(item.dueAt)} ${formatTime(item.dueAt)} 截止` : `${formatTime(item.updatedAt)} 更新`}</small></span><ArrowRightOutlined className="oa-item-arrow" /></button>)}</div>
          {visibleItems.length === 0 && <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={query || activeCategory !== 'all' ? '没有找到匹配的事项' : '这里暂时没有事项'}>{(query || activeCategory !== 'all') && <Button onClick={() => { setQuery(''); setCategory('all'); }}>清空筛选</Button>}</Empty>}
          </>}
          <div className="oa-list-footer"><SafetyCertificateOutlined />仅展示个人事项摘要，完整内容与办理结果以 OA 为准。</div>
        </section>}
        {view === 'overview' && renderServices()}
      </div><aside className="oa-side-column">
        <section className="oa-assistant"><div className="oa-assistant-heading"><span className="oa-assistant-icon"><ThunderboltFilled /></span><div><h2>办公助手</h2><p>理清事项，把握今天</p></div><span className="oa-assistant-tag">快照整理</span></div><p className="oa-assistant-intro">帮你整理待办、查询申请进度，安排今天的工作。</p><div className="oa-prompts">{['今天有哪些需要我处理的事？', '我的报销到哪一步了？', '今天有哪些日程安排？'].map(text => <Button key={text} disabled={loading || !!error} onClick={() => ask(text)} icon={<ArrowRightOutlined />} iconPlacement="end">{text}</Button>)}</div><form className="oa-ask-form" onSubmit={event => { event.preventDefault(); ask(question); }}><Input ref={assistantInput} value={question} onChange={event => setQuestion(event.target.value)} placeholder="问问我的办公事项…" aria-label="向办公助手提问" maxLength={200} /><Button htmlType="submit" type="primary" icon={<ArrowRightOutlined />} aria-label="发送问题" disabled={!question.trim() || loading || !!error} /></form><small className="oa-assistant-note">基于当前个人快照整理，不执行审批或提交。</small>
          {answer && <div className="oa-answer" aria-live="polite"><div className="oa-answer-title"><strong>{answer.title}</strong><Button type="text" size="small" aria-label="关闭简报" onClick={() => setAnswer(null)} icon={<CloseOutlined />} /></div><p>{answer.text}</p>{answer.items.map(item => <button className="oa-answer-item" key={item.id} onClick={() => setSelected(item)}><span>{item.title}<small>{item.node} · {statusLabels[item.status]}</small></span><ArrowRightOutlined /></button>)}{answer.events.map(event => <p className="oa-answer-event" key={event.id}><ClockCircleOutlined />{formatTime(event.startAt)} {event.title}</p>)}</div>}
        </section>
        {view !== 'calendar' && renderSchedule()}
        <div className="oa-privacy"><SafetyCertificateOutlined /><p><strong>只关注与你有关的内容</strong><span>流程正文和附件留在 OA，个人摘要按需查看。</span></p></div>
      </aside></div>
      <footer className="oa-footer"><span><span className="oa-sync-dot" />{snapshot.mode === 'demo' ? '演示数据，未连接企业 OA' : snapshot.sourceName} · {error ? '快照可能已过期' : '更新于'} {formatDate(snapshot.fetchedAt)} {formatTime(snapshot.fetchedAt)}</span><span>个人办公空间</span></footer>
    </>}
    <Drawer title="事项摘要" open={!!selected} onClose={() => setSelected(null)} size={480} className="oa-drawer" footer={selected && <SourceButton url={selected.sourceUrl} onUnavailable={() => setNotice(true)} />}>
      {selected && <div className="oa-detail"><ColorIcon category={selected.category} /><h2>{selected.title}</h2><span className={`oa-status oa-status-${selected.status}`}>{statusLabels[selected.status]}</span><p>{selected.summary}</p><dl>{[['事项编号', selected.id], ['事项类型', categoryLabels[selected.category]], ['发起人', selected.initiator], ['所属部门', selected.department], ['当前节点', selected.node], ['更新时间', `${formatDate(selected.updatedAt)} ${formatTime(selected.updatedAt)}`], ...(selected.dueAt ? [['截止时间', `${formatDate(selected.dueAt)} ${formatTime(selected.dueAt)}`]] : [])].map(([label, value]) => <div key={label}><dt>{label}</dt><dd>{value}</dd></div>)}</dl><Alert type="info" showIcon title="完整内容请前往 OA 查看" description="此处仅展示摘要。审批、驳回、修改和撤回均在 OA 中完成。" /></div>}
    </Drawer>
    <Modal open={!!shortcut} onCancel={() => setShortcut(null)} title={shortcut?.label} footer={shortcut && <SourceButton url={shortcut.sourceUrl} label="前往 OA 查看" onUnavailable={() => setNotice(true)} />}><p>{shortcut?.description}</p><p className="oa-modal-note">{safeSourceUrl(shortcut?.sourceUrl) ? '将在新窗口打开来源系统，请在 OA 中查看或办理。' : '当前尚未配置 OA 入口。接入企业 OA 后，可从这里直接前往对应服务。'}</p></Modal>
    <Modal open={notice} onCancel={() => setNotice(false)} onOk={() => setNotice(false)} cancelButtonProps={{ style: { display: 'none' } }} okText="知道了" title="尚未连接企业 OA"><p>当前事项未配置来源地址。接入企业 OA 后，可直接打开对应流程；本次操作没有提交或修改任何业务数据。</p></Modal>
  </div>;
}
