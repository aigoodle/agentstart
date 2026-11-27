import { ArrowRightOutlined, ThunderboltOutlined, PlusOutlined, FileTextOutlined } from "@ant-design/icons";
import TaskList from "../../platform/ui/TaskList";
import PageFrame from "../../platform/ui/PageFrame";
import { useWorkspaceServices } from "../../platform/services";
import { useWorkspaceNavigation } from "../../platform/navigation";

export default function HomePage() {
    const { tasks, templates, onNew, onTemplate } = useWorkspaceServices();
    const { navigate: onNavigate } = useWorkspaceNavigation();
    return (
        <PageFrame id="home" breadcrumb="概览" title="今天，让想法向前一步。" description="把目标交给智能体，把时间留给更重要的事。" signal>

                <>
                    <div className="workspace-start hud-panel">
                        <div className="workspace-start-copy">
                            <span className="workspace-start-icon">
                                <ThunderboltOutlined />
                            </span>
                            <div>
                                <h2>一个目标，无限可能。</h2>
                                <p>
                                    写方案、做分析、梳理知识……从你手头的工作开始。
                                </p>
                            </div>
                        </div>
                        <button className="workspace-primary" onClick={onNew}>
                            开始新任务 <PlusOutlined />
                        </button>
                        <div className="workspace-start-tags">
                            <span>
                                <i />
                                理解你的目标
                            </span>
                            <span>拆解复杂任务</span>
                            <span>交付可用成果</span>
                        </div>
                    </div>
                    <section className="workspace-section">
                        <div className="workspace-section-heading">
                            <div>
                                <h2>从这些事情开始</h2>
                                <p>选择一项能力，带上你的具体需求。</p>
                            </div>
                            <button onClick={() => onNavigate("skills")}>
                                探索能力库 <ArrowRightOutlined />
                            </button>
                        </div>
                        <div className="workspace-quick-grid">
                            {templates
                                .filter((_, i) => [0, 4, 7, 11].includes(i))
                                .map((t, i) => (
                                    <button
                                        key={t.key}
                                        className={`workspace-quick-card quick-tone-${i}`}
                                        onClick={() =>
                                            onTemplate(t.description)
                                        }
                                    >
                                        <span className="quick-card-icon">
                                            {t.icon}
                                        </span>
                                        <h3>{t.title}</h3>
                                        <p>{t.description}</p>
                                        <span className="quick-card-link">
                                            开始探索 <ArrowRightOutlined />
                                        </span>
                                    </button>
                                ))}
                        </div>
                    </section>
                    <section className="workspace-section">
                        <div className="workspace-section-heading">
                            <div>
                                <h2>接着上次的灵感</h2>
                                <p>每次对话，都是向目标迈出的一步。</p>
                            </div>
                            <button onClick={() => onNavigate("tasks")}>
                                全部任务 <ArrowRightOutlined />
                            </button>
                        </div>
                        {tasks.length ? (
                            <TaskList items={tasks.slice(0, 3)} />
                        ) : (
                            <div className="workspace-first-task">
                                <span>
                                    <FileTextOutlined />
                                </span>
                                <div>
                                    <strong>
                                        你的第一个任务，即将从这里开始
                                    </strong>
                                    <p>在下方描述目标，或选择一个能力模板。</p>
                                </div>
                                <button onClick={onNew}>
                                    开始 <ArrowRightOutlined />
                                </button>
                            </div>
                        )}
                    </section>
                    <div className="workspace-bottom-note">
                        <span>✧</span> 让智能处理繁琐，让你专注创造。
                    </div>
                </>
        </PageFrame>
    );
}
