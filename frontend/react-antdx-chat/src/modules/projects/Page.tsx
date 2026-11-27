import { useState } from "react";
import { ArrowRightOutlined, FolderOpenOutlined, PlusOutlined, DeleteOutlined } from "@ant-design/icons";
import { Button, Input, Modal, Popconfirm } from "antd";
import { empty } from "../../platform/ui/empty";
import { useStorageNotice } from "../../platform/ui/useStorageNotice";
import PageFrame from "../../platform/ui/PageFrame";
import { useWorkspaceServices } from "../../platform/services";
import { useWorkspaceNavigation } from "../../platform/navigation";

export default function ProjectsPage() {
    const { tasks, workspace } = useWorkspaceServices();
    const { navigate } = useWorkspaceNavigation();
    const [projectOpen, setProjectOpen] = useState(false);
    const [projectName, setProjectName] = useState("");
    const [projectDescription, setProjectDescription] = useState("");
    const { safe, holder } = useStorageNotice();
    return (
        <PageFrame id="projects" breadcrumb="项目空间" title="把相关的探索，放在一起。" description="用项目串联任务与上下文，专注一个目标。项目归组保存在此浏览器。">
            {holder}

                <>
                    <div className="workspace-toolbar">
                        <span>{workspace.projects.length} 个项目</span>
                        <Button
                            type="primary"
                            icon={<PlusOutlined />}
                            onClick={() => setProjectOpen(true)}
                        >
                            新建项目
                        </Button>
                    </div>
                    {workspace.projects.length ? (
                        <div className="workspace-project-grid">
                            {workspace.projects.map((project) => (
                                <section
                                    className="workspace-project-card hud-panel"
                                    key={project.id}
                                >
                                    <FolderOpenOutlined className="project-folder" />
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
                            "给下一个目标，一个专属空间",
                            "创建项目后，在任务中心把相关任务归入其中。",
                            <Button
                                onClick={() => setProjectOpen(true)}
                                icon={<PlusOutlined />}
                            >
                                新建项目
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
