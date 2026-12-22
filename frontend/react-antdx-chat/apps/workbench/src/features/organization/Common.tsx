import { ArrowLeftOutlined, RobotOutlined, TeamOutlined } from '@ant-design/icons';
import { Alert, Avatar, Button, Empty, Select, Spin, Tag } from 'antd';
import type { ReactNode } from 'react';
import type { WorkStatus } from '@agentstart/sdk/organization';
import { useRoutes, useTeam } from './hooks';
import { memberName, statuses } from './model';

export function Face({ id, agent, group, size = 36 }: { id?: string; agent?: boolean; group?: boolean; size?: number }) {
  const { members } = useTeam();
  const member = members.find(item => item.id === id);
  return <Avatar shape="square" size={size} className={`org-face ${agent ? 'agent' : group ? 'group' : ''}`}
    src={!agent && !group ? member?.avatarUrl : undefined}
    icon={agent ? <RobotOutlined /> : group ? <TeamOutlined /> : undefined}>
    {!agent && !group && memberName(id, members, '人').slice(0, 1)}
  </Avatar>;
}

export function Status({ status }: { status: WorkStatus }) {
  const color = status === 'COMPLETED' ? 'green' : ['WAITING_REVIEW', 'NEEDS_ATTENTION', 'UNASSIGNED'].includes(status)
    ? 'gold' : ['IN_PROGRESS', 'ASSIGNED'].includes(status) ? 'blue' : undefined;
  return <Tag color={color} variant="filled">{statuses[status] || status}</Tag>;
}

export function RoomHeader({ title, view, icon, extra, subtitle }: {
  title: string; view: string; icon?: ReactNode; extra?: ReactNode; subtitle?: string;
}) {
  const routes = useRoutes();
  return <header className="org-room-header">
    <div className="org-room-title">
      <Button className="org-back" type="text" icon={<ArrowLeftOutlined />} aria-label="返回列表" onClick={() => routes.view(view)} />
      {icon}
      <div><h2 title={title}>{title}</h2>{subtitle && <span title={subtitle}>{subtitle}</span>}</div>
    </div>
    {extra}
  </header>;
}

export function LoadState({ error, retry, empty, children }: {
  error?: string; retry?: () => void; empty?: string; children?: ReactNode;
}) {
  return <div className="org-load">
    {error ? <Alert showIcon type="error" title={error} action={retry && <Button size="small" onClick={retry}>重试</Button>} />
      : empty ? <Empty image={Empty.PRESENTED_IMAGE_SIMPLE} description={empty} /> : <Spin aria-label="正在加载" />}
    {children}
  </div>;
}

export function MemberSelect({ value, onChange, multiple, exclude = [], ids, placeholder = '选择同事' }: {
  value?: string | string[]; onChange?: (value: string | string[]) => void; multiple?: boolean;
  exclude?: string[]; ids?: string[]; placeholder?: string;
}) {
  const { members } = useTeam();
  return <Select mode={multiple ? 'multiple' : undefined} value={value} onChange={onChange} allowClear
    style={{ width: '100%' }} showSearch={{ optionFilterProp: 'label' }} placeholder={placeholder}
    options={members.filter(m => !exclude.includes(m.id) && (!ids || ids.includes(m.id))).map(m => ({
      value: m.id, label: `${m.displayName} ${m.id}`,
    }))} />;
}
