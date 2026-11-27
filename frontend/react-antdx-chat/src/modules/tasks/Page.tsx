import { FileTextOutlined, SearchOutlined, PlusOutlined } from "@ant-design/icons";
import { Button, Input, Select } from "antd";
import TaskList from "../../platform/ui/TaskList";
import { empty } from "../../platform/ui/empty";
import PageFrame from "../../platform/ui/PageFrame";
import { useWorkspaceServices } from "../../platform/services";
import { useWorkspaceNavigation } from "../../platform/navigation";

export default function TasksPage() {
    const { tasks, workspace, onNew } = useWorkspaceServices();
    const { location, navigate } = useWorkspaceNavigation();
    const query = location.search.get("q") || "";
    const projectFilter = location.search.get("project") || undefined;
    const setQuery = (q: string) => navigate("tasks", { q, project: projectFilter || "" }, { replace: true });
    const setProjectFilter = (project?: string) => navigate("tasks", { q: query, project: project || "" }, { replace: true });
    const filteredTasks = tasks.filter(t => t.label.toLowerCase().includes(query.toLowerCase()) && (!projectFilter || workspace.assignments[t.storageKey] === projectFilter));
    return (
        <PageFrame id="tasks" breadcrumb="任务中心" title="每一项任务，都有迹可循。" description="搜索、继续对话，或把任务归入一个项目。">

                <>
                    <div className="workspace-toolbar">
                        <Input
                            prefix={<SearchOutlined />}
                            aria-label="搜索任务"
                            placeholder="搜索任务名称"
                            value={query}
                            onChange={(e) => setQuery(e.target.value)}
                            allowClear
                        />
                        <Select
                            aria-label="按项目筛选"
                            allowClear
                            placeholder="全部项目"
                            value={projectFilter}
                            onChange={setProjectFilter}
                            options={workspace.projects.map((p) => ({
                                value: p.id,
                                label: p.name,
                            }))}
                        />
                        <Button
                            type="primary"
                            icon={<PlusOutlined />}
                            onClick={onNew}
                        >
                            新建任务
                        </Button>
                    </div>
                    {filteredTasks.length
                        ? <TaskList items={filteredTasks} assign />
                        : empty(
                              <FileTextOutlined />,
                              "还没有匹配的任务",
                              tasks.length
                                  ? "换一个关键词或项目试试。"
                                  : "创建一个任务，开始你的第一次探索。",
                              <Button onClick={onNew}>新建任务</Button>,
                          )}
                </>
        </PageFrame>
    );
}
