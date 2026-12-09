import './tasks.css';
import { FileTextOutlined, SearchOutlined, PlusOutlined, AppstoreOutlined, MessageOutlined, UnorderedListOutlined, ClockCircleOutlined, FolderOutlined } from '@ant-design/icons';
import { Button, Input, Select } from 'antd';
import TaskList from '@agentstart/ui/TaskList';
import { empty } from '@agentstart/ui/empty';
import PageFrame from '@agentstart/ui/PageFrame';
import { useWorkspaceServices } from '@agentstart/sdk/services';
import { useWorkspaceNavigation } from '@agentstart/sdk/navigation';
export default function TasksPage() {
    const { tasks, workspace, onNew, requesting, activeTask } = useWorkspaceServices();
    const { location, navigate } = useWorkspaceNavigation();
    const query = location.search.get('q') || '';
    const project = location.search.get('project') || undefined;
    const filter = ['running', 'unassigned', 'operation', 'chat'].includes(location.search.get('filter') ?? '') ? location.search.get('filter')! : 'all';
    const update = (patch: Record<string, string>) => navigate('tasks', { q: query, project: project || '', filter, ...patch }, { replace: true });
    const groups = [
        { icon: <UnorderedListOutlined />, id: 'all', label: '全部任务', count: tasks.length },
        { icon: <AppstoreOutlined />, id: 'operation', label: '应用操作', count: tasks.filter(t => t.kind === 'operation').length },
        { icon: <MessageOutlined />, id: 'chat', label: '聊天任务', count: tasks.filter(t => t.kind !== 'operation').length },
        { icon: <ClockCircleOutlined />, id: 'running', label: '进行中', count: tasks.filter(t => t.status === 'running' || t.kind !== 'operation' && requesting && t.key === activeTask).length },
        { icon: <FolderOutlined />, id: 'unassigned', label: '未归入项目', count: tasks.filter(t => !workspace.assignments[t.storageKey]).length },
    ];
    const filtered = tasks.filter(t => t.label.toLowerCase().includes(query.trim().toLowerCase()) && (!project || workspace.assignments[t.storageKey] === project)
        && (filter === 'all' || filter === 'operation' && t.kind === 'operation' || filter === 'chat' && t.kind !== 'operation' || filter === 'running' && (t.status === 'running' || requesting && t.key === activeTask && t.kind !== 'operation') || filter === 'unassigned' && !workspace.assignments[t.storageKey]));
    return <PageFrame id="tasks" title="任务中心" description="查看执行进度与结果，继续处理任务。" actions={<Button type="primary" icon={<PlusOutlined />} onClick={onNew}>新建任务</Button>}>
        <div className="tasks-surface"><div className="workspace-collection-tabs" role="group" aria-label="任务状态">{groups.map(group => <button key={group.id} aria-pressed={filter === group.id} onClick={() => update({ filter: group.id })}>{group.icon}{group.label}<span>{group.count}</span></button>)}</div>
        <div className="workspace-toolbar"><Input prefix={<SearchOutlined />} aria-label="搜索任务" placeholder="搜索任务名称" value={query} onChange={e => update({ q: e.target.value })} allowClear /><Select aria-label="按项目筛选" allowClear placeholder="全部项目" value={project} onChange={value => update({ project: value || '' })} options={workspace.projects.map(p => ({ value: p.id, label: p.name }))} /><span className="workspace-result-count">{filtered.length} 项任务</span></div>
        {filtered.length > 0 && <div className="tasks-column-head" aria-hidden="true"><span>任务名称 / 来源</span><span>执行状态</span><span>更新时间</span><span>所属项目</span><span>操作</span></div>}
        {filtered.length ? <TaskList items={filtered} assign detailed /> : empty(<FileTextOutlined />, tasks.length ? '没有找到匹配的任务' : '从第一项任务开始', tasks.length ? '调整搜索条件，或查看其他任务分类。' : '描述你的目标，让 Agent 帮你推进工作。', tasks.length ? <Button onClick={() => navigate('tasks', {}, { replace: true })}>清空筛选</Button> : <Button type="primary" icon={<PlusOutlined />} onClick={onNew}>新建任务</Button>)}
        </div>
    </PageFrame>;
}
