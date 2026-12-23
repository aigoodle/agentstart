import { useCallback, useState } from "react";
import { MenuOutlined, PlusOutlined } from "@ant-design/icons";
import { clsx } from "clsx";
import WorkbenchSidebar from "../components/WorkbenchSidebar";
import { useWorkspaceServices } from "@agentstart/sdk/services";
import { useWorkspaceNavigation } from "@agentstart/sdk/navigation";
import { useWorkspaceRuntime } from './registry';
import ModuleOutlet from "./ModuleOutlet";

import type { WorkbenchCustomization } from '../Workbench';

export default function WorkbenchLayout({ customization }: { customization?: WorkbenchCustomization }) {
    const { workspaceRegistry, workspaceViews } = useWorkspaceRuntime();
    const [mobileNav, setMobileNav] = useState(false);
    const closeNav = useCallback(() => setMobileNav(false), []);
    const { location, navigate } = useWorkspaceNavigation();
    const { tasks, activeTask, requesting, onNew, onTask } =
        useWorkspaceServices();
    const page = workspaceRegistry.findPath(location.path);
    const views = page ? workspaceViews.get(page.id) : undefined;
    const navigation = workspaceRegistry.navigation.filter(item => !item.application);
    return (
        <div className="workbench flex w-full overflow-hidden">
            <WorkbenchSidebar
                customization={customization}
                section={page?.id || ""}
                navigation={navigation}
                tasks={tasks}
                activeTask={activeTask}
                requesting={requesting}
                open={mobileNav}
                onNavigate={navigate}
                onNew={onNew}
                onTask={onTask}
                onClose={closeNav}
            />
            <div
                className={clsx(
                    "workbench-main box-border flex h-full min-w-0 flex-1 flex-col overflow-hidden",
                    "[&_.ant-bubble-content-updating]:bg-[linear-gradient(90deg,#ff6b23_0%,#af3cb8_31%,#53b6ff_89%)]",
                    "[&_.ant-bubble-content-updating]:bg-[length:100%_2px]",
                    "[&_.ant-bubble-content-updating]:bg-no-repeat",
                    "[&_.ant-bubble-content-updating]:bg-bottom",
                )}
            >
                {(views?.Heading || views?.Actions) && (
                    <div className="workspace-module-tools">
                        {views.Heading && <ModuleOutlet view={views.Heading} pageId={`${page?.id}:heading`} />}
                        {views.Actions && <ModuleOutlet view={views.Actions} pageId={`${page?.id}:actions`} />}
                    </div>
                )}
                <main
                    className="min-h-0 flex-1 overflow-y-auto"
                    key={`${page?.id || location.path}:${location.search.get('record') ?? location.search.get('task') ?? ''}`}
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
                <nav className="workspace-mobile-bar" aria-label="常用功能">
                    <button aria-label="打开导航菜单" onClick={() => setMobileNav(true)}
                        aria-controls="workspace-sidebar" aria-expanded={mobileNav}>
                        <MenuOutlined /><span>菜单</span>
                    </button>
                    {["home", "chat", "tasks", "applications"].map(id => {
                        if (id === "chat") return workspaceRegistry.findPage(id) && <button key={id} className="mobile-new-task" aria-label="新建任务" onClick={onNew}><PlusOutlined /></button>;
                        const item = navigation.find(link => link.id === id);
                        return item && <button key={id} aria-label={item.label} aria-current={page?.id === id ? "page" : undefined} onClick={() => navigate(id)}>
                            {item.icon}<span>{item.label}</span>
                        </button>;
                    })}
                </nav>
            </div>
        </div>
    );
}
