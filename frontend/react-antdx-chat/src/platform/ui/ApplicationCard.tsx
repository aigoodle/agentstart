import { ExportOutlined, StarFilled, StarOutlined } from "@ant-design/icons";
import type { WorkspaceApplication } from "../applications";
import { useWorkspaceNavigation } from "../navigation";
import {
    toggleFavoriteApplication,
    useApplicationState,
} from "../application-state";
import { subtle, surface } from "./demo-styles";
const colors: Record<string, string> = {
    内容创作: "bg-violet-500/10 text-violet-500 dark:text-violet-300",
    制造运营: "bg-cyan-500/10 text-cyan-600 dark:text-cyan-300",
    工程技术: "bg-orange-500/10 text-orange-600 dark:text-orange-300",
    企业经营: "bg-emerald-500/10 text-emerald-600 dark:text-emerald-300",
};
export default function ApplicationCard({
    item,
}: {
    item: WorkspaceApplication;
}) {
    const { navigate } = useWorkspaceNavigation();
    const { favorites } = useApplicationState();
    const favorite = favorites.includes(item.id);
    return (
        <article
            className={`${surface} group flex min-w-0 flex-col p-5 transition-colors hover:border-[var(--wb-accent)]`}
        >
            <div className="flex items-center justify-between">
                <span
                    className={`grid h-10 w-10 place-items-center rounded-xl text-lg ${colors[item.application.category] || colors["企业经营"]}`}
                >
                    {item.icon}
                </span>
                <button
                    aria-label={`${favorite ? "取消收藏" : "收藏"} ${item.label}`}
                    aria-pressed={favorite}
                    onClick={() => toggleFavoriteApplication(item.id)}
                    className={`rounded-md p-2 hover:bg-[var(--ws-hover)] ${favorite ? "text-amber-500" : subtle}`}
                >
                    {favorite ? <StarFilled /> : <StarOutlined />}
                </button>
            </div>
            <button
                className="mt-4 text-left focus-visible:outline-2 focus-visible:outline-cyan-500"
                onClick={() => navigate(item.id)}
            >
                <h2 className="flex items-center justify-between gap-2 text-sm font-semibold">
                    {item.label}
                    <ExportOutlined
                        className={`text-xs opacity-0 group-hover:opacity-100 ${subtle}`}
                    />
                </h2>
                <p className={`mt-2 min-h-10 text-xs leading-5 ${subtle}`}>
                    {item.application.summary}
                </p>
            </button>
            <div className="mt-4 flex flex-wrap gap-1.5">
                {item.application.tags.slice(0, 3).map((tag) => (
                    <span
                        className={`rounded bg-[var(--ws-inset)] px-2 py-1 text-[10px] ${subtle}`}
                        key={tag}
                    >
                        {tag}
                    </span>
                ))}
            </div>
            <button
                className="mt-5 border-t border-[var(--ws-line)] pt-3 text-left text-[11px] text-[var(--wb-accent)]"
                onClick={() => navigate(item.id)}
            >
                打开工作区 <ExportOutlined />
            </button>
        </article>
    );
}
