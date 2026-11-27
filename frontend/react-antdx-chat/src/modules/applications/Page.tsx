import { useState } from "react";
import {
    SearchOutlined,
    StarOutlined,
    ArrowRightOutlined,
} from "@ant-design/icons";
import {
    useApplications,
    searchApplications,
} from "../../platform/applications";
import { useApplicationState } from "../../platform/application-state";
import { useWorkspaceNavigation } from "../../platform/navigation";
import ApplicationCard from "../../platform/ui/ApplicationCard";
import DemoHeading from "../../platform/ui/DemoHeading";
import { action, field, subtle, surface } from "../../platform/ui/demo-styles";
export default function ApplicationsPage() {
    const applications = useApplications();
    const { favorites, recent } = useApplicationState();
    const { navigate } = useWorkspaceNavigation();
    const [query, setQuery] = useState("");
    const [category, setCategory] = useState("全部");
    const [onlyFavorites, setOnlyFavorites] = useState(false);
    const categories = [
        "全部",
        ...new Set(applications.map((item) => item.application.category)),
    ];
    const filtered = searchApplications(applications, query, category).filter(
        (item) => !onlyFavorites || favorites.includes(item.id),
    );
    return (
        <div className="mx-auto max-w-[1600px] p-4 md:p-7">
            <DemoHeading
                category="应用中心"
                title="为不同的工作，打开不同的能力。"
                description={`${applications.length} 个可体验场景，覆盖内容创作、制造运营、工程技术与企业经营。`}
            />
            {!!recent.length && (
                <section
                    className={`${surface} mb-6 flex flex-wrap items-center gap-3 px-4 py-3`}
                    aria-label="最近使用的应用"
                >
                    <span className={`mr-1 text-[11px] ${subtle}`}>
                        最近使用
                    </span>
                    {recent
                        .map((id) =>
                            applications.find((item) => item.id === id),
                        )
                        .filter((item) => !!item)
                        .map((item) => (
                            <button
                                key={item.id}
                                onClick={() => navigate(item.id)}
                                className={`${action} !border-0 !bg-[var(--ws-inset)] !py-1.5`}
                            >
                                {item.icon}
                                {item.label}
                                <ArrowRightOutlined className="text-[10px]" />
                            </button>
                        ))}
                </section>
            )}
            <div className="mb-5 flex flex-wrap items-center gap-3">
                <label className="relative min-w-52 flex-1">
                    <SearchOutlined
                        className={`absolute left-3 top-3 ${subtle}`}
                    />
                    <input
                        className={`${field} !pl-9`}
                        aria-label="搜索应用"
                        placeholder="搜索应用、功能或场景，例如：视频、排产、报价"
                        value={query}
                        onChange={(event) => setQuery(event.target.value)}
                    />
                </label>
                <button
                    aria-pressed={onlyFavorites}
                    onClick={() => setOnlyFavorites((value) => !value)}
                    className={`${action} ${onlyFavorites ? "border-amber-500 text-amber-500" : ""}`}
                >
                    <StarOutlined />
                    我的收藏
                </button>
            </div>
            <div
                className="mb-6 flex flex-wrap gap-2"
                role="group"
                aria-label="应用分类"
            >
                {categories.map((item) => (
                    <button
                        key={item}
                        aria-pressed={category === item}
                        onClick={() => setCategory(item)}
                        className={`${action} ${category === item ? "border-[var(--wb-accent)] bg-cyan-500/10 text-[var(--wb-accent)]" : subtle}`}
                    >
                        {item}
                        <span className="opacity-60">
                            {item === "全部"
                                ? applications.length
                                : applications.filter(
                                      (app) =>
                                          app.application.category === item,
                                  ).length}
                        </span>
                    </button>
                ))}
            </div>
            <div className="grid gap-4 sm:grid-cols-2 xl:grid-cols-3 2xl:grid-cols-4">
                {filtered.map((item) => (
                    <ApplicationCard key={item.id} item={item} />
                ))}
            </div>
            {!filtered.length && (
                <div className={`${surface} p-12 text-center`}>
                    <SearchOutlined className={`text-2xl ${subtle}`} />
                    <h2 className="mt-4 text-base">
                        {onlyFavorites && !favorites.length
                            ? "还没有收藏的应用"
                            : "没有找到匹配的应用"}
                    </h2>
                    <p className={`mt-2 text-xs ${subtle}`}>
                        点击应用上的星标收藏，或更换关键词和分类。
                    </p>
                    <button
                        className={`${action} mt-5`}
                        onClick={() => {
                            setQuery("");
                            setCategory("全部");
                            setOnlyFavorites(false);
                        }}
                    >
                        查看全部应用
                    </button>
                </div>
            )}
            <p className={`mt-6 text-[10px] leading-5 ${subtle}`}>
                这里展示的是交互演示。收藏和最近使用保存在当前浏览器；业务结果、排产与报价均为示例。
            </p>
        </div>
    );
}
