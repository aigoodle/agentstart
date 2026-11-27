import { useState } from "react";
import { FileDoneOutlined, DownloadOutlined, SearchOutlined, DeleteOutlined } from "@ant-design/icons";
import { Button, Input, Modal, Popconfirm } from "antd";
import XMarkdown from "@ant-design/x-markdown";
import type { WorkspaceArtifact } from "../../platform/workspace";
import { empty } from "../../platform/ui/empty";
import { useStorageNotice } from "../../platform/ui/useStorageNotice";
import PageFrame from "../../platform/ui/PageFrame";
import { useWorkspaceServices } from "../../platform/services";
import { useWorkspaceNavigation } from "../../platform/navigation";

function download(artifact: WorkspaceArtifact) {
    const url = URL.createObjectURL(
        new Blob([artifact.content], { type: "text/markdown;charset=utf-8" }),
    );
    const link = document.createElement("a");
    link.href = url;
    link.download = `${artifact.title.replace(/[\\/:*?"<>|]/g, "_")}.md`;
    link.click();
    setTimeout(() => URL.revokeObjectURL(url), 1000);
}
export default function ArtifactsPage() {
    const { workspace } = useWorkspaceServices();
    const { navigate: onNavigate } = useWorkspaceNavigation();
    const [query, setQuery] = useState("");
    const [preview, setPreview] = useState<WorkspaceArtifact>();
    const { safe, holder } = useStorageNotice();
    return (
        <PageFrame id="artifacts" breadcrumb="成果库" title="让好想法，有一个归处。" description="收藏对话中的回答，随时查看或导出为 Markdown。成果保存在此浏览器。">
            {holder}

                <>
                    <div className="workspace-toolbar">
                        <Input
                            aria-label="搜索成果"
                            prefix={<SearchOutlined />}
                            placeholder="搜索已保存的成果"
                            value={query}
                            onChange={(e) => setQuery(e.target.value)}
                            allowClear
                        />
                        <span>{workspace.artifacts.length} 份成果</span>
                    </div>
                    {workspace.artifacts.length ? (
                        <div className="workspace-artifact-grid">
                            {workspace.artifacts
                                .filter(
                                    (a) =>
                                        a.title.includes(query) ||
                                        a.content.includes(query),
                                )
                                .map((a) => (
                                    <article
                                        className="workspace-artifact-card"
                                        key={a.id}
                                    >
                                        <span className="artifact-file-icon">
                                            <FileDoneOutlined />
                                        </span>
                                        <button
                                            className="artifact-preview"
                                            onClick={() => setPreview(a)}
                                        >
                                            <h2>{a.title}</h2>
                                            <p>{a.content.slice(0, 150)}</p>
                                        </button>
                                        <div className="artifact-footer">
                                            <span>
                                                {new Date(
                                                    a.createdAt,
                                                ).toLocaleDateString("zh-CN")}
                                            </span>
                                            <Button
                                                type="text"
                                                aria-label={`导出 ${a.title}`}
                                                icon={<DownloadOutlined />}
                                                onClick={() => download(a)}
                                            />
                                            <Popconfirm
                                                title="删除这份已保存的成果？"
                                                onConfirm={() =>
                                                    safe(() =>
                                                        workspace.removeArtifact(
                                                            a.id,
                                                        ),
                                                    )
                                                }
                                            >
                                                <Button
                                                    type="text"
                                                    aria-label={`删除成果 ${a.title}`}
                                                    icon={<DeleteOutlined />}
                                                />
                                            </Popconfirm>
                                        </div>
                                    </article>
                                ))}
                        </div>
                    ) : (
                        empty(
                            <FileDoneOutlined />,
                            "好成果，值得留下来",
                            "在任务对话中，点击「保存成果」收藏智能体的最新回答。",
                            <Button onClick={() => onNavigate("tasks")}>
                                前往任务中心
                            </Button>,
                        )
                    )}
                </>
            <Modal
                title={preview?.title}
                open={!!preview}
                onCancel={() => setPreview(undefined)}
                width={800}
                footer={
                    <Button
                        icon={<DownloadOutlined />}
                        onClick={() => preview && download(preview)}
                    >
                        导出 Markdown
                    </Button>
                }
            >
                <div className="workspace-artifact-markdown">
                    <XMarkdown>{preview?.content || ""}</XMarkdown>
                </div>
            </Modal>
        </PageFrame>
    );
}
