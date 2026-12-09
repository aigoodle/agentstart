import { useState } from "react";
import CloudArtifacts from "./CloudArtifacts";
import { FileDoneOutlined, DownloadOutlined, SearchOutlined, DeleteOutlined } from "@ant-design/icons";
import { Button, Input, Modal, Popconfirm } from "antd";
import XMarkdown from "@ant-design/x-markdown";
import type { WorkspaceArtifact } from "@agentstart/sdk/workspace";
import { empty } from "@agentstart/ui/empty";
import { useStorageNotice } from "@agentstart/ui/useStorageNotice";
import PageFrame from "@agentstart/ui/PageFrame";
import { useWorkspaceServices } from "@agentstart/sdk/services";
import { useWorkspaceNavigation } from "@agentstart/sdk/navigation";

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
    const filtered = workspace.artifacts.filter(a => `${a.title} ${a.content}`.toLowerCase().includes(query.trim().toLowerCase()));
    const [preview, setPreview] = useState<WorkspaceArtifact>();
    const { safe, holder } = useStorageNotice();
    return (
        <PageFrame id="artifacts" breadcrumb="成果库" title="成果库" description="按会话归档图片、视频、短剧和应用文件，展开类型即可预览与下载。" actions={<Button onClick={() => onNavigate("tasks")}>查看任务</Button>}>
            {holder}
            <CloudArtifacts />

                <>
                    <div className="workspace-collection-tabs"><span>浏览器收藏 <small>{workspace.artifacts.length}</small></span></div>
                    <div className="workspace-toolbar">
                        <Input
                            aria-label="搜索成果"
                            prefix={<SearchOutlined />}
                            placeholder="搜索已保存的成果"
                            value={query}
                            onChange={(e) => setQuery(e.target.value)}
                            allowClear
                        />
                        <span className="workspace-result-count">{filtered.length} 份成果</span>
                    </div>
                    {filtered.length ? (
                        <div className="workspace-artifact-grid">
                            {filtered
                                .map((a) => (
                                    <article
                                        className="workspace-artifact-card"
                                        key={a.id}
                                    >
                                        <div className="artifact-document-cover"><FileDoneOutlined /><span>任务成果</span><i /><i /><i /></div>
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
                            query ? "没有找到匹配的成果" : "好成果，值得留下来",
                            query ? "试试其他关键词，或清空搜索。" : "在任务对话中，点击「保存成果」收藏智能体的最新回答。",
                            <Button onClick={() => query ? setQuery('') : onNavigate("tasks")}>
                                {query ? '清空搜索' : '前往任务中心'}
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
