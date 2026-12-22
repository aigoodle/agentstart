import { useState } from 'react';
import type { CSSProperties } from 'react';
import { App, Badge, Button, Dropdown, Empty, Input, Segmented, Select, Tooltip, theme } from 'antd';
import { ContactsOutlined, FileDoneOutlined, InboxOutlined, MessageOutlined, PlusOutlined, ReloadOutlined, RobotOutlined, SearchOutlined, TeamOutlined } from '@ant-design/icons';
import { useOrganization, useOrganizationSummary, type Conversation } from '@agentstart/sdk/organization';
import { TeamContext, useResource, useRoutes, useTeam, type WorkSource } from './hooks';
import { departments, directory, filters, formatDate, inView, memberName, roomName, statuses } from './model';
import { Face, LoadState, RoomHeader, Status } from './Common';
import { Contact, ContactList, GroupEditor, NewChat } from './Contacts';
import Messages from './Messages';
import Agent from './Agent';
import WorkEditor from './WorkEditor';
import WorkDetail from './WorkDetail';
import './organization.css';

const tabs = {
  messages: { name: '消息', icon: <MessageOutlined /> },
  inbox: { name: '待办', icon: <InboxOutlined /> },
  contacts: { name: '通讯录', icon: <ContactsOutlined /> },
};

function ChatList({ query, selected }: { query: string; selected?: Conversation }) {
  const { conversations, me, members } = useTeam();
  const routes = useRoutes();
  const [filter, setFilter] = useState('all');
  const visible = conversations.filter(item => {
    const searchable = [roomName(item, me.id, members), item.lastMessage].join(' ').toLowerCase();
    return searchable.includes(query) && (filter === 'all' || (filter === 'unread' ? item.unread > 0 : item.type === filter));
  });
  return <>
    <Segmented size="small" block value={filter} onChange={setFilter} options={[
      { label: '全部', value: 'all' }, { label: '未读', value: 'unread' },
      { label: '群聊', value: 'GROUP' }, { label: '智能体', value: 'AGENT' },
    ]} />
    <div className="org-list">{visible.map(item => {
      const name = roomName(item, me.id, members);
      return <button key={item.id} className="org-list-item" aria-pressed={item.id === selected?.id} onClick={() => routes.room(item.id)}>
        <Badge count={item.unread} size="small">
          <Face id={item.memberIds.find(id => id !== me.id)} group={item.type === 'GROUP'} agent={item.type === 'AGENT'} />
        </Badge>
        <span className="org-list-text">
          <span><strong>{name}</strong><time>{formatDate(item.updatedAt, true)}</time></span>
          <small>{item.lastMessage || '暂无消息'}</small>
        </span>
      </button>;
    })}{!visible.length && <Empty description={query || filter !== 'all' ? '没有匹配的会话' : '点击上方加号发起会话'} image={Empty.PRESENTED_IMAGE_SIMPLE} />}</div>
  </>;
}
function WorkList({ query }: { query: string }) {
  const { tasks, me, members } = useTeam();
  const routes = useRoutes();
  const selected = tasks.find(t => t.id === routes.search.get('workItem'));
  const [choice, setFilter] = useState<keyof typeof filters>();
  const filter = choice ?? (selected && !inView(selected, 'inbox', me.id) ? 'all' : 'inbox');
  const outsideFilter = selected && !inView(selected, filter, me.id);
  const visible = tasks.filter(item => inView(item, filter, me.id) &&
    [item.title, item.assigneeName, item.requesterName, item.taskType, statuses[item.status]].join(' ').toLowerCase().includes(query));
  return <>
    <Select aria-label="待办筛选" value={filter} onChange={setFilter} options={Object.entries(filters).map(([value, label]) => ({
      value, label: label + ' ' + tasks.filter(item => inView(item, value, me.id)).length,
    }))} />
    {outsideFilter && <Button size="small" type="link" onClick={() => setFilter('all')}>在全部任务中查看当前任务</Button>}
    <div className="org-list">{visible.map(item => <button className="org-list-item" key={item.id}
      aria-pressed={routes.search.get('workItem') === item.id} onClick={() => routes.work(item.id)}>
      <span className="org-list-text">
        <span><strong>{item.title}</strong><Status status={item.status} /></span>
        <span><small>{item.assigneeName || memberName(item.assigneeUserId, members)}</small>
          <time>{item.dueAt ? formatDate(item.dueAt, true) + ' 截止' : formatDate(item.updatedAt, true)}</time></span>
      </span>
    </button>)}{!visible.length && <Empty description={query ? '没有匹配的任务' : '此分类暂无任务'} image={Empty.PRESENTED_IMAGE_SIMPLE} />}</div>
  </>;
}

function Workspace({ refresh }: { refresh: () => void }) {
  const { me, conversations, members, create } = useTeam();
  const { unread, pending, status } = useOrganizationSummary();
  const routes = useRoutes();
  const [query, setQuery] = useState('');
  const [dialog, setDialog] = useState('');
  const target = routes.search.get('view');
  const view = target === 'inbox' || target === 'contacts' || target === 'agent' ? target : 'messages';
  const groupId = routes.search.get('group');
  const group = conversations.find(c => c.id === groupId);
  const contact = members.find(m => m.id === routes.search.get('contact'));
  const workId = routes.search.get('workItem');
  const room = view === 'agent' || (view === 'inbox' ? workId : view === 'contacts' ? routes.search.has('contact') : groupId);
  const term = query.trim().toLowerCase();
  const selectView = (tab: string) => { setQuery(''); routes.view(tab); };
  return <div className={`org-layout${room ? ' mobile-room' : ''}`}>
    <aside className="org-sidebar" aria-label="智能组织">
      <div className="org-sidebar-nav">
        {Object.entries(tabs).map(([key, { icon, name }]) => {
          const count = key === 'inbox' ? pending : key === 'messages' ? unread : 0;
          return <button key={key} aria-pressed={key === view} onClick={() => selectView(key)}>
            <Badge count={count} color={key === 'inbox' ? 'blue' : undefined} size="small">{icon}</Badge>{name}
          </button>;
        })}
        <Dropdown trigger={['click']} menu={{ items: [
          { key: 'chat', label: '发起单聊', icon: <MessageOutlined /> },
          { key: 'group', label: '创建工作群', icon: <TeamOutlined /> },
          { key: 'task', label: '新建任务', icon: <FileDoneOutlined /> },
        ], onClick: ({ key }) => key === 'task' ? create({}) : setDialog(key) }}>
          <Button type="text" aria-label="新建会话或任务" icon={<PlusOutlined />} />
        </Dropdown>
      </div>
      {view === 'agent' ? <div className="org-agent-nav">
        <Face agent size={44} /><strong>{me.displayName}的智能体</strong>
        <p>在这里选择允许代办的任务，查看能力依据，随时暂停授权。</p>
        <Button onClick={() => selectView('inbox')}>查看我的待办</Button>
      </div> : <>
        <Input allowClear prefix={<SearchOutlined />} placeholder={'搜索' + tabs[view].name} aria-label={'搜索' + tabs[view].name}
          value={query} onChange={event => setQuery(event.target.value)} />
        {view === 'messages' ? <ChatList query={term} selected={group} /> : view === 'inbox' ? <WorkList query={term} /> : <ContactList query={term} />}
      </>}
      <div className="org-sidebar-foot">
        <Button type="text" icon={<RobotOutlined />} onClick={() => selectView('agent')}>我的智能体</Button>
        <Tooltip title={status === 'live' ? '实时同步中，点击刷新' : '正在定时同步，点击刷新'}>
          <Button type="text" size="small" aria-label="刷新组织" onClick={refresh}>
            <Badge status={status === 'live' ? 'success' : 'warning'} /><ReloadOutlined />
          </Button>
        </Tooltip>
      </div>
    </aside>
    {view === 'agent' ? <Agent /> : view === 'inbox' && workId ? <WorkDetail key={workId} id={workId} />
      : view === 'contacts' && contact ? <Contact key={contact.id} member={contact} />
      : view === 'messages' && group ? <Messages key={group.id} room={group} />
      : <section className="org-room">
        <RoomHeader view={view} title={tabs[view].name} />
        <LoadState empty={room ? '内容不存在或已无访问权限。请返回列表重新选择。'
          : view === 'inbox' ? '选择一项待办查看处理记录' : view === 'contacts' ? '选择一位同事查看资料' : '选择会话，或与同事开始讨论'}>
          <Button type="primary" icon={view === 'inbox' ? <PlusOutlined /> : <MessageOutlined />}
            onClick={() => view === 'inbox' ? create({}) : setDialog('chat')}>{view === 'inbox' ? '新建任务' : '发起单聊'}</Button>
        </LoadState>
      </section>}
    {dialog === 'group' && <GroupEditor close={() => setDialog('')} />}
    {dialog === 'chat' && <NewChat close={() => setDialog('')} />}
  </div>;
}

function Session() {
  const api = useOrganization();
  const { revision, status, error } = useOrganizationSummary();
  const [source, setSource] = useState<WorkSource>();
  const { token } = theme.useToken();
  const [generation, setGeneration] = useState(0);
  const people = useResource('directory', generation, async signal => {
    const [me, members] = await Promise.all([api.me(signal), directory(api, signal)]);
    return { me, members };
  });
  const departmentsQuery = useResource('departments', generation, signal => departments(api, signal));
  const lists = useResource('lists', revision, async signal => {
    const [conversations, tasks] = await Promise.all([api.conversations(signal), api.listWork('all', signal)]);
    return { conversations, tasks };
  });
  const refresh = () => { setGeneration(value => value + 1); api.refresh(); };
  const style = {
    '--org-accent': token.colorPrimaryText, '--org-accent-bg': token.colorPrimaryBg,
    '--org-bg': token.colorBgContainer, '--org-inset': token.colorFillAlter,
    '--org-border': token.colorBorderSecondary, '--org-text': token.colorText, '--org-muted': token.colorTextSecondary,
  } as CSSProperties;
  if (!people.data || !lists.data || status === 'unavailable') return <LoadState error={error || people.error || lists.error} retry={refresh} />;
  return <TeamContext.Provider value={{ ...people.data, ...lists.data, departments: departmentsQuery.data ?? [], create: setSource }}>
    <div className="org-page" style={style}>
      <Workspace refresh={refresh} />
      {source && <WorkEditor source={source} close={() => setSource(undefined)} />}
    </div>
  </TeamContext.Provider>;
}

export default function OrganizationPage() {
  const api = useOrganization();
  return <App className="org-host"><Session key={api.sessionKey} /></App>;
}
