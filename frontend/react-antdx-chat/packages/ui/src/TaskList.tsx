import { ArrowRightOutlined, FileTextOutlined, DeleteOutlined } from "@ant-design/icons";
import { Button, Select, Popconfirm } from "antd";
import { useWorkspaceServices } from "@agentstart/sdk/services";
import { useStorageNotice } from "./useStorageNotice";
import type { WorkspaceTask } from "@agentstart/sdk/workspace";

export default function TaskList({ items, assign = false }: { items: WorkspaceTask[]; assign?: boolean }) {
    const { workspace, requesting, activeTask, onTask, onDeleteTask } = useWorkspaceServices();
    const { safe, holder } = useStorageNotice();
    return <>{holder}{(
        <div className="workspace-task-list">
            {items.map((task) => (
                <div className="workspace-task-row" key={task.key}>
                    <button
                        className="task-open"
                        onClick={() => onTask(task.key)}
                    >
                        <span className="task-row-icon">
                            <FileTextOutlined />
                        </span>
                        <span>
                            <strong>{task.label}</strong>
                            <small>
                                {task.group || "会话任务"}
                                {workspace.projects.find(
                                    (p) =>
                                        p.id ===
                                        workspace.assignments[task.storageKey],
                                )
                                    ? ` / ${workspace.projects.find((p) => p.id === workspace.assignments[task.storageKey])?.name}`
                                    : ""}
                            </small>
                        </span>
                    </button>
                    <span
                        className={`task-state ${(task.status === "running" || requesting && task.key === activeTask && task.kind !== "operation") ? "is-running" : ""}`}
                    >
                        <i />
                        {task.status ? ({ running: '进行中', completed: '已完成', failed: '失败', cancelled: '已取消', interrupted: '已中断' }[task.status]) : requesting && task.key === activeTask ? '进行中' : '可继续'}
                    </span>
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
                        aria-label={`继续 ${task.label}`}
                        onClick={() => onTask(task.key)}
                    >
                        <ArrowRightOutlined />
                    </button>
                </div>
            ))}
        </div>
) } </>;
}
