import AssistantEntry from "./AssistantEntry";
import ApplicationSwitcher from "./ApplicationSwitcher";
import RecentApplications from "./RecentApplications";
import { useState } from "react";
import { MenuOutlined, ThunderboltOutlined } from "@ant-design/icons";
import { clsx } from "clsx";
import WorkbenchSidebar from "../components/WorkbenchSidebar";
import { useWorkspaceServices } from "../platform/services";
import { useWorkspaceNavigation } from "../platform/navigation";
import { workspaceRegistry, workspaceViews } from "./registry";
import ModuleOutlet from "./ModuleOutlet";

export default function WorkbenchLayout() {
    const [mobileNav, setMobileNav] = useState(false);
    const { location, navigate } = useWorkspaceNavigation();
    const { tasks, workspace, activeTask, requesting, onNew, onTask } =
        useWorkspaceServices();
    const page = workspaceRegistry.findPath(location.path);
    const views = page ? workspaceViews.get(page.id) : undefined;
    return (
        <div className="workbench flex h-screen w-screen overflow-hidden bg-white dark:bg-[#141414]">
            <WorkbenchSidebar
                recentApplications={
                    <RecentApplications
                        onNavigate={() => setMobileNav(false)}
                    />
                }
                section={
                    page?.menu === false && page.application
                        ? "applications"
                        : page?.id || ""
                }
                navigation={workspaceRegistry.navigation}
                tasks={tasks}
                counts={{
                    tasks: tasks.length,
                    projects: workspace.projects.length,
                    artifacts: workspace.artifacts.length,
                }}
                activeTask={activeTask}
                requesting={requesting}
                open={mobileNav}
                onNavigate={navigate}
                onNew={onNew}
                onTask={onTask}
                onClose={() => setMobileNav(false)}
            />
            <div
                className={clsx(
                    "workbench-main box-border flex h-full w-[calc(100%-280px)] flex-col overflow-hidden",
                    "[&_.ant-bubble-content-updating]:bg-[linear-gradient(90deg,#ff6b23_0%,#af3cb8_31%,#53b6ff_89%)]",
                    "[&_.ant-bubble-content-updating]:bg-[length:100%_2px]",
                    "[&_.ant-bubble-content-updating]:bg-no-repeat",
                    "[&_.ant-bubble-content-updating]:bg-bottom",
                )}
            >
                <header className="workbench-header workspace-topbar">
                    <div className="workbench-heading">
                        <button
                            className="workspace-mobile-toggle"
                            aria-label="打开导航菜单"
                            onClick={() => setMobileNav(true)}
                        >
                            <MenuOutlined />
                        </button>
                        <span className="header-mark">
                            <ThunderboltOutlined />
                        </span>
                        <div>
                            {views?.Heading ? (
                                <ModuleOutlet
                                    view={views.Heading}
                                    pageId={`${page?.id}:heading`}
                                />
                            ) : (
                                <strong>{page?.label || "页面不存在"}</strong>
                            )}
                            <span>
                                {page?.description ||
                                    "AgentStart 智能体工作空间"}
                            </span>
                        </div>
                    </div>
                    <div className="workspace-header-actions">
                        <AssistantEntry />
                        <ApplicationSwitcher key={location.path} />
                        {views?.Actions && (
                            <ModuleOutlet
                                view={views.Actions}
                                pageId={`${page?.id}:actions`}
                            />
                        )}
                        <span className="workspace-online">
                            <i />
                            {requesting ? "任务处理中" : "智能体就绪"}
                        </span>
                    </div>
                </header>
                <main
                    className="min-h-0 flex-1 overflow-y-auto"
                    key={page?.id || location.path}
                >
                    {page && views ? (
                        <ModuleOutlet view={views.Page} pageId={page.id} />
                    ) : (
                        <div className="p-10 text-center" role="alert">
                            <h1>找不到这个页面</h1>
                            <p className="mt-2">
                                地址可能已失效，请从菜单选择板块。
                            </p>
                            <button
                                className="mt-4 underline"
                                onClick={() => navigate("home")}
                            >
                                返回工作台
                            </button>
                        </div>
                    )}
                </main>
                {views?.Footer && (
                    <ModuleOutlet
                        view={views.Footer}
                        pageId="workspace-footer"
                    />
                )}
            </div>
        </div>
    );
}
