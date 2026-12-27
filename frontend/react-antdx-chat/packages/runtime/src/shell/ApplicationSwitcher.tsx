import { useEffect, useState } from "react";
import { Modal } from "antd";
import {
    SearchOutlined,
    StarFilled,
} from "@ant-design/icons";
import { searchApplications, useApplications } from "@agentstart/sdk/applications";
import { useApplicationState } from "@agentstart/sdk/application-state";
import { useWorkspaceNavigation } from "@agentstart/sdk/navigation";
import { action, field, subtle } from "@agentstart/ui/demo-styles";
export default function ApplicationSwitcher({ onOpen }: { onOpen: () => void }) {
    const [open, setOpen] = useState(false);
    const [query, setQuery] = useState("");
    const applications = useApplications();
    useEffect(() => {
        if (!applications.length) return;
        const shortcut = (event: KeyboardEvent) => {
            if ((event.metaKey || event.ctrlKey) && event.key.toLowerCase() === "k" && !event.isComposing && !event.defaultPrevented) {
                if (document.querySelector('[aria-modal="true"]:not([aria-hidden="true"])')) return;
                event.preventDefault();
                setOpen(true);
            }
        };
        document.addEventListener("keydown", shortcut);
        return () => document.removeEventListener("keydown", shortcut);
    }, [applications.length]);
    const { favorites, recent } = useApplicationState();
    const { navigate, location } = useWorkspaceNavigation();
    if (!applications.length) return null;
    const matches = searchApplications(applications, query).toSorted(
        (a, b) =>
            Number(favorites.includes(b.id)) -
                Number(favorites.includes(a.id)) ||
            (recent.includes(a.id) ? recent.indexOf(a.id) : 999) -
                (recent.includes(b.id) ? recent.indexOf(b.id) : 999),
    );
    const choose = (id: string) => {
        navigate(id);
        setOpen(false);
        setQuery("");
    };
    return (
        <>
            <button
                className="workspace-rail-button"
                title={/Mac/.test(navigator.platform) ? "查找应用 (⌘ K)" : "查找应用 (Ctrl K)"}
                aria-label="查找应用" aria-keyshortcuts="Control+k Meta+k"
                onClick={() => { onOpen(); setOpen(true); }}
            >
                <SearchOutlined />
            </button>
            <Modal
                open={open}
                onCancel={() => setOpen(false)}
                title="切换应用"
                destroyOnHidden
                footer={null}
                width={620}
            >
                <label className="relative mt-3 block">
                    <SearchOutlined
                        className={`absolute left-3 top-3 ${subtle}`}
                    />
                    <input
                        autoFocus
                        className={`${field} !pl-9`}
                        value={query}
                        onChange={(event) => setQuery(event.target.value)}
                        aria-label="快速搜索应用"
                        placeholder="输入应用名称、功能或行业"
                    />
                </label>
                <div className="mt-3 max-h-[55dvh] space-y-1 overflow-y-auto">
                    {matches.map((item) => (
                        <button
                            className={`flex w-full items-center gap-3 rounded-lg p-3 text-left hover:bg-[var(--ws-hover)] ${location.path === item.path ? "bg-[var(--ws-inset)]" : ""}`}
                            key={item.id}
                            onClick={() => choose(item.id)}
                        >
                            <span className="text-lg text-[var(--wb-accent)]">
                                {item.icon}
                            </span>
                            <span className="min-w-0 flex-1">
                                <span className="block text-sm">
                                    {item.label}
                                </span>
                                <span
                                    className={`mt-1 block truncate text-[11px] ${subtle}`}
                                >
                                    {item.application.summary}
                                </span>
                            </span>
                            {favorites.includes(item.id) && (
                                <StarFilled className="text-amber-500" />
                            )}
                            <span className={`text-[10px] ${subtle}`}>
                                {item.application.category}
                            </span>
                        </button>
                    ))}
                    {!matches.length && (
                        <p className={`p-8 text-center text-xs ${subtle}`}>
                            没有匹配的应用，请换个关键词。
                        </p>
                    )}
                </div>
                <button
                    className={`${action} mt-4 w-full`}
                    onClick={() => choose("applications")}
                >
                    打开完整应用中心
                </button>
            </Modal>
        </>
    );
}
