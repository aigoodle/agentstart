import { useState } from "react";
import { ArrowRightOutlined, SearchOutlined, FolderOpenOutlined, PlusOutlined, DeleteOutlined } from "@ant-design/icons";
import { Button, Input, Modal, Popconfirm } from "antd";
import { empty } from "../../platform/ui/empty";
import { useStorageNotice } from "../../platform/ui/useStorageNotice";
import PageFrame from "../../platform/ui/PageFrame";
import { useWorkspaceServices } from "../../platform/services";
import { useWorkspaceNavigation } from "../../platform/navigation";

export default function ProjectsPage() {
    const { tasks, workspace } = useWorkspaceServices();
    const { navigate } = useWorkspaceNavigation();
    const [query, setQuery] = useState('');
    const projects = workspace.projects.filter(project => `${project.name} ${project.description}`.toLowerCase().includes(query.trim().toLowerCase()));
    const [projectOpen, setProjectOpen] = useState(false);
    const [projectName, setProjectName] = useState("");
    const [projectDescription, setProjectDescription] = useState("");
    const { safe, holder } = useStorageNotice();
    return (
        <PageFrame id="projects" breadcrumb="项目空间" title="项目空间" description="围绕同一个目标，整理任务与上下文。项目归组保存在此浏览器。" actions={<Button type="primary" icon={<PlusOutlined />} onClick={() => setProjectOpen(true)}>新建项目</Button>}>
            {holder}

                <>
                    <div className="workspace-collection-tabs"><span>全部项目 <small>{workspace.projects.length}</small></span></div>
                    <div className="workspace-toolbar"><Input prefix={<SearchOutlined />} aria-label="搜索项目" placeholder="搜索项目名称或说明" value={query} onChange={e => setQuery(e.target.value)} allowClear /><span className="workspace-result-count">{projects.length} 个项目</span></div>
                    {projects.length ? (
                        <div className="workspace-project-grid">
                            {projects.map((project) => (
                                <section
                                    className="workspace-project-card"
                                    key={project.id}
                                >
                                    <div className="project-cover"><FolderOpenOutlined className="project-folder" /><span>项目空间</span></div>
                                    <h2>{project.name}</h2>
                                    <p>
                                        {project.description ||
                                            "围绕这个目标，继续探索。"}
                                    </p>
                                    <div className="project-card-footer">
                                        <span>
                                            {
                                                tasks.filter(
                                                    (t) =>
                                                        workspace.assignments[
                                                            t.storageKey
                                                        ] === project.id,
                                                ).length
                                            }{" "}
                                            项任务
                                        </span>
                                        <button
                                            onClick={() => {
                                                navigate("tasks", { project: project.id });
                                            }}
                                        >
                                            查看任务 <ArrowRightOutlined />
                                        </button>
                                        <Popconfirm
                                            title="删除项目？其中的会话任务会保留。"
                                            onConfirm={() =>
                                                safe(() =>
                                                    workspace.removeProject(
                                                        project.id,
                                                    ),
                                                )
                                            }
                                        >
                                            <Button
                                                type="text"
                                                aria-label={`删除项目 ${project.name}`}
                                                icon={<DeleteOutlined />}
                                            />
                                        </Popconfirm>
                                    </div>
                                </section>
                            ))}
                        </div>
                    ) : (
                        empty(
                            <FolderOpenOutlined />,
                            query ? "没有找到匹配的项目" : "给下一个目标，一个专属空间",
                            query ? "试试其他关键词，或清空搜索。" : "创建项目后，在任务中心把相关任务归入其中。",
                            <Button
                                onClick={() => query ? setQuery('') : setProjectOpen(true)}
                                icon={query ? <SearchOutlined /> : <PlusOutlined />}
                            >
                                {query ? '清空搜索' : '新建项目'}
                            </Button>,
                        )
                    )}
                </>
            <Modal
                title="新建项目"
                open={projectOpen}
                okText="创建项目"
                cancelText="取消"
                okButtonProps={{ disabled: !projectName.trim() }}
                onCancel={() => setProjectOpen(false)}
                onOk={() =>
                    safe(() => {
                        workspace.addProject(
                            projectName.trim(),
                            projectDescription.trim(),
                        );
                        setProjectOpen(false);
                        setProjectName("");
                        setProjectDescription("");
                    })
                }
            >
                <label className="workspace-form-label">
                    项目名称
                    <Input
                        autoFocus
                        maxLength={60}
                        value={projectName}
                        onChange={(e) => setProjectName(e.target.value)}
                        placeholder="例如：产品发布计划"
                    />
                </label>
                <label className="workspace-form-label">
                    项目说明
                    <Input.TextArea
                        maxLength={300}
                        value={projectDescription}
                        onChange={(e) => setProjectDescription(e.target.value)}
                        placeholder="这个项目想完成什么？"
                        rows={3}
                    />
                </label>
            </Modal>
        </PageFrame>
    );
}
