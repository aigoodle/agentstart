import {
    ArrowRightOutlined,
    ClockCircleOutlined,
    CloseOutlined,
    PlusOutlined,
} from "@ant-design/icons";
import { Tooltip } from "antd";
import { useEffect, useRef } from "react";
import type { WorkspacePage } from "@agentstart/sdk/modules";
import AiBotIcon from "@agentstart/ui/AiBotIcon";
import OpenApplications from "../shell/OpenApplications";
import AccountMenu from "./AccountMenu";
import type { WorkspaceTask } from "@agentstart/sdk/workspace";

interface Props {
    section: string;
    navigation: readonly WorkspacePage[];
    tasks: WorkspaceTask[];
    counts: Record<NonNullable<WorkspacePage["badge"]>, number>;
    activeTask?: string;
    requesting: boolean;
    open: boolean;
    onNavigate: (section: string) => void;
    onNew: () => void;
    onTask: (key: string) => void;
    onClose: () => void;
}
export default function WorkbenchSidebar({
    section,
    tasks,
    counts,
    navigation,
    activeTask,
    requesting,
    open,
    onNavigate,
    onNew,
    onTask,
    onClose,
}: Props) {
    const sidebarRef = useRef<HTMLElement>(null);
    const overlayActive = useRef(false);
    useEffect(() => {
        if (!open) return;
        const previous = document.activeElement as HTMLElement | null;
        sidebarRef.current?.querySelector<HTMLButtonElement>("button")?.focus();
        const keyboard = (event: KeyboardEvent) => {
            if (overlayActive.current) return;
            if (event.key === "Escape") {
                event.preventDefault();
                onClose();
            }
            if (event.key === "Tab") {
                const items =
                    sidebarRef.current?.querySelectorAll<HTMLButtonElement>(
                        "button",
                    );
                if (!items?.length) return;
                const first = items[0],
                    last = items[items.length - 1];
                if (event.shiftKey && document.activeElement === first) {
                    event.preventDefault();
                    last.focus();
                } else if (!event.shiftKey && document.activeElement === last) {
                    event.preventDefault();
                    first.focus();
                }
            }
        };
        document.addEventListener("keydown", keyboard);
        return () => {
            document.removeEventListener("keydown", keyboard);
            previous?.focus();
        };
    }, [open, onClose]);
    const navigate = (key: string) => {
        onNavigate(key);
        onClose();
    };
    return (
        <>
            {open && (
                <button
                    className="workspace-nav-scrim"
                    aria-label="关闭导航"
                    onClick={onClose}
                />
            )}
            <aside
                ref={sidebarRef}
                role={open ? "dialog" : undefined}
                aria-modal={open || undefined}
                aria-label="工作空间导航面板"
                className={`workbench-sidebar workspace-sidebar ${open ? "is-open" : ""}`}
            >
                <div className="workspace-activity-rail">
                    <nav className="workspace-rail-home" aria-label="首页">
                        {navigation.filter(item => item.id === "home").map(item => (
                            <Tooltip key={item.id} title="首页" placement="right">
                                <button className={`workspace-rail-button ${section === item.id ? "is-active" : ""}`}
                                    aria-label="首页" aria-current={section === item.id ? "page" : undefined}
                                    onClick={() => navigate(item.id)}>{item.icon}</button>
                            </Tooltip>
                        ))}
                    </nav>
                    <OpenApplications onNavigate={onClose} onOverlayChange={value => { overlayActive.current = value; }} />
                    <nav className="workspace-rail-tools" aria-label="工作空间导航">
                        {navigation.filter(item => item.id !== "home").map(item => (
                            <Tooltip key={item.id} title={`${item.label}${item.badge ? ` · ${counts[item.badge]}` : ""}`} placement="right">
                                <button className={`workspace-rail-button ${section === item.id ? "is-active" : ""}`}
                                    aria-label={item.label} aria-current={section === item.id ? "page" : undefined}
                                    onClick={() => navigate(item.id)}>{item.icon}</button>
                            </Tooltip>
                        ))}
                    </nav>
                </div>
                <div className="workspace-task-sidebar">
                    <div className="workspace-brand">
                        <span className="workspace-brand-icon">
                            <AiBotIcon size={25} />
                        </span>
                        <div>
                            <strong>AgentStart</strong>
                            <span>智能体工作空间</span>
                        </div>
                        <button
                            className="nav-mobile-close"
                            aria-label="关闭导航菜单"
                            onClick={onClose}
                        >
                            <CloseOutlined />
                        </button>
                    </div>
                    <button
                        className="workspace-new-task"
                        onClick={() => {
                            onNew();
                            onClose();
                        }}
                    >
                        <PlusOutlined />
                        <span>新建任务</span>
                        <span className="new-task-symbol">✦</span>
                    </button>
                    <div className="workspace-sidebar-scroll" role="region" aria-label="侧栏菜单" tabIndex={0}>
                        <div className="workspace-recent-heading">
                            <span>最近任务</span>
                            {navigation.some(item => item.id === "tasks") && <button
                                aria-label="查看全部任务"
                                onClick={() => navigate("tasks")}
                            >
                                <ArrowRightOutlined />
                            </button>}
                        </div>
                        <div className="workspace-recent">
                            {tasks.map((task) => (
                                <button
                                    key={task.key}
                                    title={task.label}
                                    className={
                                        task.key === activeTask
                                            ? "is-current"
                                            : ""
                                    }
                                    onClick={() => {
                                        onTask(task.key);
                                        onClose();
                                    }}
                                >
                                    <ClockCircleOutlined />
                                    <span>{task.label}</span>
                                    {(task.status === 'running' || requesting && task.key === activeTask && task.kind !== 'operation') && (
                                        <i className="task-live-dot" />
                                    )}
                                </button>
                            ))}
                            {tasks.length === 0 && (
                                <p>
                                    开始第一个任务，
                                    <br />
                                    你的探索会留在这里。
                                </p>
                            )}
                        </div>
                    </div>
                    <div className="workspace-sidebar-bottom shrink-0">
                        <div className="workspace-engine">
                            <span className="engine-status-dot" />
                            <span>
                                {requesting
                                    ? "智能体正在处理任务"
                                    : "准备好，与你一起创造"}
                            </span>
                        </div>
                        <AccountMenu
                            onOverlayChange={(value) => {
                                overlayActive.current = value;
                            }}
                        />
                    </div>
                </div>
            </aside>
        </>
    );
}
