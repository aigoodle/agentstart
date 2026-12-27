import { useCallback, useState } from "react";
import { MenuOutlined, PlusOutlined } from "@ant-design/icons";
import { clsx } from "clsx";
import WorkbenchSidebar from "../components/WorkbenchSidebar";
import { useWorkspaceServices } from "@agentstart/sdk/services";
import { useWorkspaceNavigation } from "@agentstart/sdk/navigation";
import { useWorkspaceRuntime } from './registry';
import WorkspaceOutlet from "./WorkspaceOutlet";

import type { WorkbenchCustomization } from '../Workbench';

export default function WorkbenchLayout({ customization }: { customization?: WorkbenchCustomization }) {
    const { workspaceRegistry } = useWorkspaceRuntime();
    const [mobileNav, setMobileNav] = useState(false);
    const closeNav = useCallback(() => setMobileNav(false), []);
    const { location, navigate } = useWorkspaceNavigation();
    const { tasks, activeTask, requesting, onNew, onTask } =
        useWorkspaceServices();
    const page = workspaceRegistry.findPath(location.path);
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
                <WorkspaceOutlet />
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
