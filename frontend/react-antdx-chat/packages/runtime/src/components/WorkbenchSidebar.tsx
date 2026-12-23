import {
    ArrowRightOutlined, CloseOutlined, CommentOutlined, FileTextOutlined,
    MenuFoldOutlined, MenuUnfoldOutlined, MoonOutlined, PlusOutlined,
    SearchOutlined, SunOutlined,
} from "@ant-design/icons";
import { Badge, Tooltip } from "antd";
import { useEffect, useRef, useState } from "react";
import { setAppearance } from "@agentstart/client/appearance";
import { useIsDark } from "@agentstart/client/useHostBridge";
import type { WorkspacePage } from "@agentstart/sdk/modules";
import type { WorkspaceTask } from "@agentstart/sdk/workspace";
import ApplicationSwitcher from "../shell/ApplicationSwitcher";
import { useOrganizationSummary } from "@agentstart/sdk/organization";
import OpenApplications from "../shell/OpenApplications";
import AccountMenu from "./AccountMenu";
import type { WorkbenchCustomization } from "../Workbench";

interface Props {
    customization?: WorkbenchCustomization;
    section: string;
    navigation: readonly WorkspacePage[];
    tasks: WorkspaceTask[];
    activeTask?: string;
    requesting: boolean;
    open: boolean;
    onNavigate: (section: string) => void;
    onNew: () => void;
    onTask: (key: string) => void;
    onClose: () => void;
}

const preference = "agentstart.chat.taskListCollapsed";
function readCollapsed() {
    try { return localStorage.getItem(preference) === "true"; }
    catch { return false; }
}

function taskPeriod(timestamp?: number) {
    if (!timestamp) return "其他任务";
    const day = new Date();
    day.setHours(0, 0, 0, 0);
    if (timestamp >= day.getTime()) return "今天";
    if (timestamp >= day.setDate(day.getDate() - 1)) return "昨天";
    if (timestamp >= day.setDate(day.getDate() - 6)) return "过去 7 天";
    return "更早";
}

function RecentTasks({ tasks, activeTask, requesting, onTask, onClose, section }: Pick<Props,
    "tasks" | "activeTask" | "requesting" | "onTask" | "onClose" | "section">) {
    const [query, setQuery] = useState("");
    const term = query.trim().toLowerCase();
    const visible = tasks.filter(task => !term || `${task.label} ${task.group ?? ""}`.toLowerCase().includes(term));
    return <>
        {tasks.length > 0 && <label className="workspace-task-search">
            <SearchOutlined />
            <input type="search" value={query} placeholder="搜索任务" aria-label="搜索最近任务"
                onChange={event => setQuery(event.target.value)} />
        </label>}
        <div className="workspace-recent" role="region" aria-label="最近任务列表">
            {visible.map((task, index) => {
                const active = task.key === activeTask;
                const running = task.status === "running" || (requesting && active && task.kind !== "operation");
                const period = taskPeriod(task.updatedAt);
                const showPeriod = !index || period !== taskPeriod(visible[index - 1].updatedAt);
                return <div key={task.key}>
                    {showPeriod && <div className="workspace-task-period">{period}</div>}
                    <button title={task.label} aria-label={task.label}
                        aria-current={active && (section === "conversation" || section === "task-record") ? "page" : undefined}
                        onClick={() => { onTask(task.key); onClose(); }}>
                        {task.kind === "operation" ? <FileTextOutlined /> : <CommentOutlined />}
                        <span className="workspace-task-name">{task.label}</span>
                        {running && <i className="task-live-dot" title="处理中" />}
                    </button>
                </div>;
            })}
            {!tasks.length && <div className="workspace-no-tasks">
                <CommentOutlined />
                <p>还没有任务</p>
                <span>新建任务后，可以在这里继续。</span>
            </div>}
            {!!tasks.length && !visible.length && <div className="workspace-no-tasks">
                <p>没有匹配的任务</p>
                <button onClick={() => setQuery("")}>清空搜索</button>
            </div>}
        </div>
    </>;
}

export default function WorkbenchSidebar(props: Props) {
    const { section, navigation, open, onNavigate, onNew, onClose } = props;
    const { unread, pending } = useOrganizationSummary();
    const dark = useIsDark();
    const [collapsed, setCollapsed] = useState(readCollapsed);
    const sidebarRef = useRef<HTMLElement>(null);
    const overlayActive = useRef(false);
    const links = navigation.toSorted((a, b) => (a.home?.order ?? 0) - (b.home?.order ?? 0));
    const toggle = () => {
        setCollapsed(!collapsed);
        try { localStorage.setItem(preference, String(!collapsed)); }
        catch { /* The panel still toggles when storage is unavailable. */ }
        requestAnimationFrame(() => sidebarRef.current?.querySelector<HTMLButtonElement>(
            collapsed ? ".workspace-collapse" : ".workspace-expand",
        )?.focus({ preventScroll: true }));
    };
    useEffect(() => {
        if (!open) return;
        const wide = window.matchMedia("(min-width: 961px)");
        wide.addEventListener("change", onClose);
        const previous = document.activeElement as HTMLElement | null;
        sidebarRef.current?.querySelector<HTMLButtonElement>(".nav-mobile-close")?.focus();
        const keyboard = (event: KeyboardEvent) => {
            if (overlayActive.current || event.defaultPrevented) return;
            if (event.key === "Escape") {
                event.preventDefault();
                onClose();
            }
            if (event.key === "Tab") {
                const items = Array.from(sidebarRef.current?.querySelectorAll<HTMLElement>(
                    "button:not(:disabled), input",
                ) ?? []).filter(element => element.getClientRects().length);
                if (!items.length) return;
                const first = items[0], last = items[items.length - 1];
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
            wide.removeEventListener("change", onClose);
            previous?.focus();
        };
    }, [open, onClose]);
    const navigate = (key: string) => { onNavigate(key); onClose(); };
    const newTask = () => { onNew(); onClose(); };
    const themeLabel = dark ? "切换到明亮模式" : "切换到暗黑模式";
    return <>
        {open && <button className="workspace-nav-scrim" tabIndex={-1} aria-label="关闭导航" onClick={onClose} />}
        <aside ref={sidebarRef} id="workspace-sidebar"
            role={open ? "dialog" : undefined} aria-modal={open || undefined}
            aria-label="工作空间导航面板"
            className={`workbench-sidebar workspace-sidebar${open ? " is-open" : ""}${collapsed ? " is-collapsed" : ""}`}>
            <div className="workspace-activity-rail">
                <div className="workspace-mark" aria-hidden="true">
                    {props.customization?.logo ?? <svg viewBox="0 0 36 36" width="30" height="30">
                        <path fill="currentColor" d="M1 31 14 5q4-7 8 0l3 6L14 31Z" />
                        <path fill="var(--wb-primary)" d="m14 5 13 26h8L22 5q-4-7-8 0Z" />
                        <path fill="var(--wb-accent)" d="m20 21 5 10H15Z" />
                    </svg>}
                </div>
                <div className="workspace-rail-scroll">
                    <nav className="workspace-links" aria-label="工作空间导航">
                        {collapsed && <>
                            <Tooltip title="展开任务列表" placement="right">
                                <button className="workspace-rail-button workspace-expand" aria-label="展开任务列表"
                                    aria-controls="workspace-tasks" aria-expanded={false} onClick={toggle}><MenuUnfoldOutlined /></button>
                            </Tooltip>
                            <Tooltip title="新建任务" placement="right">
                                <button className="workspace-rail-button rail-new-task" aria-label="新建任务" onClick={newTask}><PlusOutlined /></button>
                            </Tooltip>
                        </>}
                        {links.map(item => <Tooltip key={item.id} title={item.id === "organization" ? `${item.label} ${unread} 条未读 ${pending} 项待办` : item.label} placement="right">
                            <button className="workspace-rail-button" aria-label={item.label}
                                aria-current={section === item.id ? "page" : undefined}
                                onClick={() => navigate(item.id)}>
                                {item.id === "organization"
                                    ? <Badge size="small" count={unread} dot={!unread && pending > 0} color={unread ? undefined : "blue"}>
                                        <span style={{ display: "flex", fontSize: 19, color: section === item.id ? "var(--wb-accent)" : "var(--ws-muted)" }}>{item.icon}</span>
                                      </Badge>
                                    : item.icon}
                            </button>
                        </Tooltip>)}
                    </nav>
                    <OpenApplications onNavigate={onClose} onOverlayChange={value => { overlayActive.current = value; }} />
                </div>
                <div className="workspace-utilities">
                    <ApplicationSwitcher key={section} onOpen={onClose} />
                    <Tooltip title={themeLabel} placement="right">
                        <button className="workspace-rail-button" aria-label={themeLabel}
                            onClick={() => setAppearance({ mode: dark ? "light" : "dark" })}>
                            {dark ? <SunOutlined /> : <MoonOutlined />}
                        </button>
                    </Tooltip>
                    <AccountMenu onOverlayChange={value => { overlayActive.current = value; }} />
                </div>
            </div>
            <section className="workspace-tasks" id="workspace-tasks" aria-label="任务列表">
                <div className="workspace-brand">
                    <strong>{props.customization?.brand ?? "AgentStart"}</strong>
                    <button className="workspace-collapse" aria-label="收起任务列表" title="收起任务列表"
                        aria-expanded={true} aria-controls="workspace-tasks" onClick={toggle}><MenuFoldOutlined /></button>
                    <button className="nav-mobile-close" aria-label="关闭导航菜单" onClick={onClose}><CloseOutlined /></button>
                </div>
                <button className="workspace-new-task" onClick={newTask}><PlusOutlined aria-hidden /> 新建任务</button>
                <div className="workspace-recent-heading">
                    <span>最近任务</span>
                    {links.some(item => item.id === "tasks") && <button title="查看全部任务" aria-label="查看全部任务"
                        onClick={() => navigate("tasks")}><ArrowRightOutlined /></button>}
                </div>
                <RecentTasks {...props} />
                {!collapsed && props.customization?.sidebarFooter}
            </section>
        </aside>
    </>;
}
