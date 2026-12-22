import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { Alert, Button, Drawer, Dropdown, Empty, Popconfirm, Popover, Select, Space, Tag, Tooltip } from 'antd';
import { CloseOutlined, CommentOutlined, PartitionOutlined, FileAddOutlined, FileTextOutlined, MoreOutlined, TeamOutlined, UserOutlined } from '@ant-design/icons';
import { ConversationInput } from '@agentstart/chat/components';
import { useOrganization, useOrganizationSummary, type Conversation, type Message } from '@agentstart/sdk/organization';
import { errorText, useCommand, useRoutes, useTeam } from './hooks';
import { catchUp, formatDate, memberName, mergeMessages, roomName } from './model';
import { Face, LoadState, RoomHeader, Status } from './Common';
import FlowLaunch from './FlowLaunch';
import { GroupEditor } from './Contacts';

function Participants({ room, close }: { room: Conversation; close: () => void }) {
  const api = useOrganization();
  const { me, members, tasks } = useTeam();
  const routes = useRoutes();
  const [editing, setEditing] = useState(false);
  const leave = useCommand();
  const work = tasks.filter(t => t.conversationId === room.id);
  return <Drawer open onClose={close} title="群信息" size={348}>
    <h3>协作进展</h3>
    {!work.length && <p>还没有关联任务。</p>}
    {work.map(t => <button key={t.id} className="org-line" onClick={() => routes.work(t.id)}>
      <Status status={t.status} /><span>{t.title}</span>
    </button>)}
    <h3>群成员（{room.memberIds.length}）</h3>
    {room.memberIds.map(id => <button className="org-line" key={id} onClick={() => routes.contact(id)}>
      <Face id={id} size={30} />{memberName(id, members)}{id === room.ownerId && <Tag>群主</Tag>}
    </button>)}
    {room.ownerId === me.id ? <Button block onClick={() => setEditing(true)}>编辑群成员</Button>
      : <Popconfirm title="退出后将无法查看群聊记录，确定退出吗？" okText="退出" cancelText="取消"
          onConfirm={() => leave.run(room.id, async () => {
            if (!await api.leave(room.id)) throw new Error('未能退出群聊，请刷新重试。');
            close();
            routes.view('messages');
          })}>
          <Button block danger loading={leave.busy}>退出工作群</Button>
        </Popconfirm>}
    {leave.error && <Alert title={leave.error} type="error" />}
    {editing && <GroupEditor room={room} close={() => setEditing(false)} />}
  </Drawer>;
}

function MessageRow({ room, item, replyTo, quote, highlight }: {
  room: Conversation; item: Message; replyTo?: Message; quote: () => void; highlight: boolean;
}) {
  const { me, tasks, create, members } = useTeam();
  const routes = useRoutes();
  const [launch, setLaunch] = useState(false);
  const agent = item.senderType === 'AGENT';
  const self = item.senderType === 'USER' && item.senderId === me.id;
  const task = item.workItemId ? tasks.find(t => t.id === item.workItemId) : undefined;
  const status = task?.status || item.workStatus;
  if (item.senderType === 'SYSTEM' && !item.workItemId) return <div className="org-system">{item.text}</div>;
  return <article data-message={item.id} className={`org-message${self ? ' is-self' : ''}${highlight ? ' is-target' : ''}`}>
    <Face id={item.senderId} agent={agent} group={item.senderType === 'SYSTEM'} size={32} />
    <div className="org-message-content">
      <div className="org-message-meta">
        <span>{item.senderName || memberName(item.senderId, members)}</span>
        {agent && <Tag color="blue" variant="filled">智能体</Tag>}
        <time dateTime={item.createdAt}>{formatDate(item.createdAt)}</time>
      </div>
      {item.workItemId ? <button className="org-task-link" onClick={() => routes.work(item.workItemId!)}>
        <span><FileTextOutlined />协作任务{status && <Status status={status} />}</span>
        <strong>{task?.title || '查看任务详情'}</strong>
      </button> : <div className="org-bubble">
        {item.replyToId && <blockquote>{replyTo ? replyTo.senderName + ' ' + replyTo.text : '引用的消息不在当前记录中'}</blockquote>}
        <p>{item.text}</p>
        {!!item.mentionIds?.length && <small>{item.mentionIds.map(id => '@' + memberName(id, members)).join(' ')}</small>}
      </div>}
    </div>
    {!item.workItemId && <Dropdown trigger={['click']} menu={{ items: [
      { key: 'quote', icon: <CommentOutlined />, label: '引用回复' },
      { key: 'work', icon: <FileAddOutlined />, label: '转为任务' },
      ...(item.senderType === 'USER' ? [{ key: 'flow', icon: <PartitionOutlined />, label: '启动流程' }] : []),
    ], onClick: ({ key }) => key === 'quote' ? quote() : key === 'flow' ? setLaunch(true) : create({ conversation: room, message: item }) }}>
      <Button size="small" type="text" icon={<MoreOutlined />} aria-label="消息操作" />
    </Dropdown>}
    {launch && <FlowLaunch item={item} close={() => setLaunch(false)} />}
  </article>;
}

function Composer({ room, reply, clear }: { room: Conversation; reply?: Message; clear: () => void }) {
  const { me, members } = useTeam();
  const api = useOrganization();
  const [draft, setDraft] = useState('');
  const [mentions, setMentions] = useState<string[]>([]);
  const [agentId, setAgent] = useState<string>();
  const [open, setOpen] = useState(false);
  const command = useCommand();
  const options = room.memberIds.map(id => ({ label: memberName(id, members), value: id }));
  const send = () => {
    const text = draft.trim();
    if (!text) return;
    const data = { text, replyToId: reply?.id, mentionIds: mentions, agentUserId: agentId };
    void command.run(data, async id => {
      await api.send(room.id, data, id);
      clear(); setDraft(''); setMentions([]); setAgent(undefined);
    });
  };
  return <div className="org-composer">
    {command.error && <Alert type="error" title={command.error} action={<Button size="small" onClick={send}>重试发送</Button>} />}
    {reply && <div className="org-reply"><span>回复 {reply.senderName} {reply.text}</span><Button size="small" type="text" icon={<CloseOutlined />} aria-label="取消回复" onClick={clear} /></div>}
    <Space wrap>
      {mentions.map(id => <Tag key={id} closable onClose={() => setMentions(old => old.filter(x => x !== id))}>@{memberName(id, members)}</Tag>)}
      {agentId && <Tag color="blue" closable onClose={() => setAgent(undefined)}>@{memberName(agentId, members)}的智能体</Tag>}
    </Space>
    <ConversationInput aria-label="输入消息" value={draft} onChange={value => { setDraft(value.slice(0, 4000)); command.clear(); }} disabled={command.busy}
      onSubmit={send} placeholder={room.type === 'AGENT' ? '询问个人智能体' : '输入消息'} toolbar={<>
        {room.type === 'GROUP' && <Popover trigger="click" open={open} onOpenChange={setOpen} title="提醒群成员" content={
          <Space orientation="vertical" style={{ width: 228 }}>
            <Select mode="multiple" placeholder="提醒同事" style={{ width: '100%' }} showSearch={{ optionFilterProp: 'label' }}
              options={options.filter(m => m.value !== me.id)} value={mentions} onChange={setMentions} allowClear />
            <Select placeholder="请一位智能体回答" options={options.filter(option => members.some(m => m.id === option.value && m.publicChat))} value={agentId} onChange={setAgent} allowClear
              showSearch={{ optionFilterProp: 'label' }} style={{ width: '100%' }} />
            <span>选择智能体后，发送消息会调用它。</span>
            <Button type="primary" block onClick={() => setOpen(false)}>完成</Button>
          </Space>}>
          <Button type="text" size="small" aria-label="提醒同事或智能体">@ 提醒</Button>
        </Popover>}
        <span className="org-input-hint">{room.type === 'AGENT' ? '发送消息将调用智能体' : 'Enter 发送，Shift + Enter 换行'}</span>
      </>} />
  </div>;
}

export default function Messages({ room }: { room: Conversation }) {
  const api = useOrganization();
  const { revision } = useOrganizationSummary();
  const { me, members, create } = useTeam();
  const routes = useRoutes();
  const focusId = routes.search.get('message');
  const [showInfo, setInfo] = useState(false);
  const [reply, setReply] = useState<Message>();
  const [messages, setMessages] = useState<Message[]>();
  const [error, setError] = useState('');
  const [more, setMore] = useState(true);
  const [readError, setReadError] = useState('');
  const [retry, refresh] = useState(0);
  const history = useCommand();
  const latest = useRef<number | undefined>(undefined);
  const lastRead = useRef(room.readSeq);
  const scroll = useRef<HTMLDivElement>(null);
  const anchored = useRef(true);
  const older = useRef<number | undefined>(undefined);
  const focused = useRef<string | undefined>(undefined);
  const other = room.agentUserId || room.memberIds.find(id => id !== me.id);
  const group = room.type === 'GROUP';
  useEffect(() => {
    const controller = new AbortController();
    const first = latest.current == null;
    // A status can change without advancing the message sequence. Re-read the
    // latest window for viewers who can see the card but not the private task.
    const after = latest.current === room.lastSeq ? undefined : latest.current;
    catchUp(api, room.id, after, room.lastSeq, controller.signal).then(batch => {
      if (controller.signal.aborted) return;
      latest.current = Math.max(batch.at(-1)?.seq ?? 0, latest.current ?? 0);
      if (first) setMore(batch.length >= 50);
      if (first || batch.length) setMessages(items => mergeMessages(items ?? [], batch));
      setError('');
    }).catch(e => { if (!controller.signal.aborted) setError(errorText(e)); });
    return () => controller.abort();
  }, [api, room.id, room.lastSeq, revision, retry]);

  useLayoutEffect(() => {
    const node = scroll.current;
    if (!node || !messages) return;
    const target = focusId && focusId !== focused.current
      ? Array.from(node.querySelectorAll<HTMLElement>('[data-message]')).find(row => row.dataset.message === focusId) : null;
    if (target) {
      target.scrollIntoView({ block: 'center' });
      focused.current = focusId ?? undefined;
      anchored.current = false;
    } else if (older.current != null) node.scrollTop += node.scrollHeight - older.current;
    else if (anchored.current) node.scrollTop = node.scrollHeight;
    older.current = undefined;
  }, [messages, focusId]);

  useEffect(() => {
    const node = scroll.current;
    const last = messages?.at(-1)?.seq;
    if (!node || !last) return;
    let active = true;
    function read() {
      if (!active || !last || last <= Math.max(lastRead.current, room.readSeq) || document.hidden ||
        !node?.clientHeight || node.scrollHeight - node.scrollTop - node.clientHeight > 36) return;
      lastRead.current = last;
      api.markRead(room.id, last).then(() => { if (active) setReadError(''); }).catch(e => {
        if (active) { lastRead.current = room.readSeq; setReadError(errorText(e)); }
      });
    }
    read();
    document.addEventListener('visibilitychange', read);
    node.addEventListener('scroll', read);
    return () => { active = false; document.removeEventListener('visibilitychange', read); node.removeEventListener('scroll', read); };
  }, [messages, api, room.id, room.readSeq, retry]);
  const loadOlder = () => history.run(messages?.[0]?.id, async () => {
    const batch = await api.messages(room.id, { before: messages?.[0]?.seq });
    older.current = scroll.current?.scrollHeight;
    setMessages(items => mergeMessages(items ?? [], batch));
    setMore(batch.length >= 50);
  });
  const index = new Map(messages?.map(message => [message.id, message]));
  return <section className="org-room">
    <RoomHeader view="messages" title={roomName(room, me.id, members)}
      subtitle={group ? room.memberIds.length + ' 位成员' : room.type === 'AGENT' ? '个人智能体' : '同事'}
      icon={<Face group={group} agent={room.type === 'AGENT'} id={other} />}
      extra={<Space size={4}>
        <Tooltip title="关联新任务"><Button type="text" aria-label="关联新任务" icon={<FileAddOutlined />} onClick={() => create({ conversation: room, assignee: group ? undefined : other })} /></Tooltip>
        {group ? <Button type="text" aria-label="群信息" icon={<TeamOutlined />} onClick={() => setInfo(true)} />
          : other && <Button type="text" aria-label="联系人资料" icon={<UserOutlined />} onClick={() => routes.contact(other)} />}
      </Space>} />
    {(error || readError) && <Alert type="warning" title={error || readError} action={<Button size="small" onClick={() => refresh(value => value + 1)}>重试</Button>} />}
    <div className="org-messages" ref={scroll} role="log" aria-label="聊天消息" aria-live="polite" onScroll={({ currentTarget: node }) => {
      anchored.current = node.scrollHeight - node.clientHeight - node.scrollTop < 36;
    }}>
      {messages && more && <div className="org-center"><Button type="link" size="small" loading={history.busy} onClick={loadOlder}>
        {focusId && !index.has(focusId) ? '加载更早的记录以查找来源消息' : '加载更早的消息'}
      </Button></div>}
      {history.error && <Alert type="error" title={history.error} />}
      {!messages && !error && <LoadState />}
      {messages && !messages.length && <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="还没有消息，开始讨论吧" />}
      {messages?.map(item => <MessageRow key={item.id} room={room} item={item} quote={() => setReply(item)}
        replyTo={index.get(item.replyToId || '')} highlight={item.id === focusId} />)}
    </div>
    <Composer room={room} reply={reply} clear={() => setReply(undefined)} />
    {showInfo && <Participants room={room} close={() => setInfo(false)} />}
  </section>;
}
