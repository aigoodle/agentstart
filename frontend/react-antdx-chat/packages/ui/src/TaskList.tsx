import { ArrowRightOutlined, FileTextOutlined, DeleteOutlined, AppstoreOutlined, MessageOutlined } from "@ant-design/icons";
import { Button, Select, Popconfirm } from "antd";
import { useWorkspaceServices } from "@agentstart/sdk/services";
import { useStorageNotice } from "./useStorageNotice";
import type { WorkspaceTask } from "@agentstart/sdk/workspace";

export default function TaskList({ items, assign = false, detailed = false }: { items: WorkspaceTask[]; assign?: boolean; detailed?: boolean }) {
    const { workspace, requesting, activeTask, onTask, onDeleteTask } = useWorkspaceServices();
    const { safe, holder } = useStorageNotice();
    return <>{holder}
        <div className="workspace-task-list">
            {items.map((task) => {
                const running = task.status === 'running' || requesting && task.key === activeTask && task.kind !== 'operation';
                const status = running ? 'running' : task.status || 'ready';
                const statusLabel = { running: '进行中', completed: '已完成', failed: '失败', cancelled: '已取消', interrupted: '已中断', ready: '可继续' }[status];
                const date = task.updatedAt !== undefined ? new Date(task.updatedAt) : undefined;
                const updated = date && !Number.isNaN(date.getTime()) ? date : undefined;
                const project = workspace.projects.find(p => p.id === workspace.assignments[task.storageKey]);
                return (
                    <div className={`workspace-task-row${detailed ? " task-row-detailed" : ""}`} key={task.key}>
                        <button
                            className="task-open"
                            onClick={() => onTask(task.key)}
                        >
                            <span className={`task-row-icon${task.kind === "operation" ? " is-operation" : ""}`}>
                                {detailed ? task.kind === 'operation' ? <AppstoreOutlined /> : <MessageOutlined /> : <FileTextOutlined />}
                            </span>
                            <span>
                                <strong>{task.label}</strong>
                                <small>
                                    {task.group || "会话任务"}
                                    {project ? ` / ${project.name}` : ''}
                                </small>
                            </span>
                        </button>
                        <span
                            className={`task-state is-${status}`}
                        >
                            <i />{statusLabel}
                        </span>
                        {detailed && <time className="task-updated" dateTime={updated?.toISOString()} title={updated?.toLocaleString('zh-CN')}>
                            {updated ? updated.toLocaleString('zh-CN', { month: '2-digit', day: '2-digit', hour: '2-digit', minute: '2-digit', hour12: false }) : '暂无记录'}
                        </time>}
                        {assign && (
                            <>
                                <Select
                                    aria-label={`归组 ${task.label}`}
                                    className="task-project-select"
                                    placeholder="归入项目"
                                    allowClear
                                    value={
                                        workspace.assignments[task.storageKey] || undefined
                                    }
                                    onChange={(value) =>
                                        safe(() =>
                                            workspace.assignTask(
                                                task.storageKey,
                                                value || "",
                                            ),
                                        )
                                    }
                                    options={workspace.projects.map((p) => ({
                                        value: p.id,
                                        label: p.name,
                                    }))}
                                />
                                <Popconfirm
                                    title="删除这项任务的会话记录？"
                                    description="删除后无法恢复。"
                                    okText="删除" cancelText="取消" okButtonProps={{ danger: true }}
                                    onConfirm={() => onDeleteTask(task.key)}
                                >
                                    <Button
                                        type="text"
                                        aria-label={`删除任务 ${task.label}`}
                                        icon={<DeleteOutlined />}
                                    />
                                </Popconfirm>
                            </>
                        )}
                        <button
                            className="task-continue"
                            aria-label={`${task.kind === "operation" ? "查看记录" : "继续"} ${task.label}`}
                            onClick={() => onTask(task.key)}
                        >
                            {detailed && <span>{task.kind === 'operation' ? '查看记录' : '继续任务'}</span>}<ArrowRightOutlined />
                        </button>
                    </div>
                );
            })}
        </div>
    </>;
}
