import { useState } from 'react';
import { Alert, Button, Empty, Form, Input, Modal, Segmented, Space, Tag, TreeSelect } from 'antd';
import { MessageOutlined, RobotOutlined, SendOutlined, TeamOutlined } from '@ant-design/icons';
import { useOrganization, type Conversation, type Member } from '@agentstart/sdk/organization';
import { useCommand, useRoutes, useTeam } from './hooks';
import { departmentPath } from './model';
import { Face, MemberSelect, RoomHeader } from './Common';

function useDirect() {
  const api = useOrganization();
  const routes = useRoutes();
  const command = useCommand();
  return {
    ...command,
    open(id: string, agent: boolean, done?: () => void) {
      const input = agent ? { type: 'AGENT' as const, memberIds: [], agentUserId: id }
        : { type: 'DIRECT' as const, memberIds: [id] };
      void command.run(input, async key => {
        const room = await api.open(input, key);
        done?.();
        routes.room(room.id);
      });
    },
  };
}

export function NewChat({ close }: { close: () => void }) {
  const { me, members } = useTeam();
  const direct = useDirect();
  const [agent, setAgent] = useState(false);
  const [id, setId] = useState<string>();
  return <Modal open title="发起单聊" onCancel={close} okText="打开会话" cancelText="取消" confirmLoading={direct.busy}
    okButtonProps={{ disabled: !id }} onOk={() => id && direct.open(id, agent, close)}>
    <Space orientation="vertical" className="org-form-stack" size="middle">
      <Segmented block options={[{ value: 'user', label: '同事' }, { value: 'agent', label: '个人智能体' }]}
        value={agent ? 'agent' : 'user'} onChange={value => { setAgent(value === 'agent'); setId(undefined); direct.clear(); }} />
      <MemberSelect value={id} ids={agent ? members.filter(m => m.publicChat).map(m => m.id) : undefined} exclude={agent ? [] : [me.id]} onChange={value => setId(value as string)} />
      {agent && <span>只可询问已开放对话的智能体。发送消息将调用智能体。</span>}
      {direct.error && <Alert type="error" title={direct.error} />}
    </Space>
  </Modal>;
}

export function GroupEditor({ room, close }: { room?: Conversation; close: () => void }) {
  const api = useOrganization();
  const { me } = useTeam();
  const routes = useRoutes();
  const command = useCommand();
  const [form] = Form.useForm();
  return <Modal open title={room ? '编辑群成员' : '创建工作群'} cancelText="取消" okText={room ? '保存成员' : '创建'}
    confirmLoading={command.busy} onCancel={close} onOk={() => form.submit()}>
    <Form form={form} layout="vertical" initialValues={{ memberIds: room?.memberIds.filter(id => id !== me.id) ?? [] }}
      onFinish={({ name, memberIds }) => command.run({ name, memberIds }, async key => {
        const updated = room ? await api.setMembers(room.id, [me.id, ...memberIds])
          : await api.open({ type: 'GROUP', name: name.trim(), memberIds }, key);
        close();
        routes.room(updated.id);
      })}>
      {!room && <Form.Item label="群名称" name="name" rules={[{ required: true, whitespace: true, message: '请填写群名称' }]}>
        <Input maxLength={60} placeholder="例如，华东交付保障群" />
      </Form.Item>}
      <Form.Item label="群成员" name="memberIds" extra="你是群主，会自动加入。"
        rules={[{ type: 'array', required: true, min: 1, message: '请至少选择一位同事' }]}>
        <MemberSelect multiple exclude={[me.id]} />
      </Form.Item>
      {command.error && <Alert type="error" title={command.error} />}
    </Form>
  </Modal>;
}

export function ContactList({ query }: { query: string }) {
  const { members, departments } = useTeam();
  const routes = useRoutes();
  const [department, setDepartment] = useState<string>();
  const [agent, setAgent] = useState(false);
  const scope = new Set([department]);
  if (department) for (const id of scope) departments.filter(d => d.parentId === id).forEach(d => scope.add(d.id));
  const visible = members.filter(member => (!agent || member.publicChat) && (!department || member.departmentIds?.some(id => scope.has(id)) || scope.has(member.primaryDepartmentId))
    && [member.displayName, member.id, ...member.roleIds || []].join(' ').toLowerCase().includes(query));
  return <>
    <Segmented block size="small" options={['同事', '智能体']} value={agent ? '智能体' : '同事'} onChange={value => setAgent(value === '智能体')} />
    {!!departments.length && <TreeSelect treeDataSimpleMode allowClear placeholder="全部部门" value={department} onChange={value => setDepartment(value)}
      treeData={departments.map(d => ({ id: d.id, value: d.id, pId: d.parentId || null, title: d.name }))} />}
    <div className="org-list">{visible.map(member =>
      <button className="org-list-item" key={member.id} aria-pressed={routes.search.get('contact') === member.id} onClick={() => routes.contact(member.id)}>
        <Face id={member.id} agent={agent} />
        <span className="org-list-text">
          <strong>{member.displayName}{agent && '的智能体'}</strong>
          <small>{departmentPath(member.primaryDepartmentId || '', departments) || member.id}</small>
        </span>
      </button>)}
      {!visible.length && <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description="没有匹配的联系人" />}
    </div>
  </>;
}

export function Contact({ member }: { member: Member }) {
  const { me, conversations, departments, create } = useTeam();
  const direct = useDirect();
  const routes = useRoutes();
  const common = conversations.filter(c => c.type === 'GROUP' && c.memberIds.includes(member.id));
  return <section className="org-room">
    <RoomHeader title="联系人资料" view="contacts" />
    <div className="org-scroll"><div className="org-document">
      <div className="org-identity"><Face id={member.id} size={60} /><div><h2>{member.displayName}</h2><span>{member.id}</span></div></div>
      <Space wrap>
        {member.id !== me.id && <Button type="primary" icon={<MessageOutlined />} disabled={direct.busy} onClick={() => direct.open(member.id, false)}>发消息</Button>}
        <Button icon={<SendOutlined />} onClick={() => create({ assignee: member.id })}>交办任务</Button>
        <Button icon={<RobotOutlined />} disabled={direct.busy || !member.publicChat} onClick={() => direct.open(member.id, true)}>询问智能体</Button>
      </Space>
      {direct.error && <Alert type="error" title={direct.error} showIcon />}
      <dl className="org-facts">
        <dt>所属部门</dt><dd>{(member.departmentIds || []).map(id => departmentPath(id, departments)).join('、') || '未设置'}</dd>
        <dt>角色</dt><dd>{member.roleIds?.map(role => <Tag key={role}>{role}</Tag>)}{!member.roleIds?.length && '未设置'}</dd>
        <dt>个人智能体</dt><dd>{member.publicChat ? '已开放对话。请确认发送的资料可共享。' : '暂未开放对话。'}</dd>
      </dl>
      <h3>共同工作群（{common.length}）</h3>
      {common.map(c => <button key={c.id} className="org-line" onClick={() => routes.room(c.id)}><TeamOutlined />{c.name}</button>)}
    </div></div>
  </section>;
}
