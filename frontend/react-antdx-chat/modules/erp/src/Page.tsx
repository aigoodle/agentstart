import { useModuleHistory } from '@agentstart/sdk/operation-history';
import { useRef, useState } from "react";
import {
    AppstoreOutlined,
    ShopOutlined,
    ThunderboltOutlined,
} from "@ant-design/icons";
import { useWorkspaceNavigation } from "@agentstart/sdk/navigation";
import type { AgentPlan, ErpDraft, ErpView, ResourceRecord } from "./types";
import { navItems, resources } from "./services/catalog";
import { buildDemoPlan } from "./services/demo-agent";
import Overview from "./components/Overview";
import ResourceTable from "./components/ResourceTable";
import AgentPanel from "./components/AgentPanel";
import DetailDrawer from "./components/DetailDrawer";
import { Status } from "./components/primitives";
import { muted } from "./components/styles";

export default function ErpPage() {
    const { location, navigate } = useWorkspaceNavigation();
    const history = useModuleHistory('erp', 'erp');
    const savedQuestion = history.restored?.snapshot?.question;
    const requestedView = location.search.get("view");
    const view: ErpView =
        navItems.find((item) => item.id === requestedView)?.id || "overview";
    const [queries, setQueries] = useState<Partial<Record<ErpView, string>>>(
        {},
    );
    const [filters, setFilters] = useState<Partial<Record<ErpView, string>>>(
        {},
    );
    const [plan, setPlan] = useState<AgentPlan | null>(() => typeof savedQuestion === "string" ? buildDemoPlan(savedQuestion, view) : null);
    const [drafts, setDrafts] = useState<ErpDraft[]>([]);
    const [selected, setSelected] = useState<ResourceRecord | null>(null);
    const [openedDraft, setOpenedDraft] = useState<ErpDraft | null>(null);
    const assistantRef = useRef<HTMLDivElement>(null);
    const resource = view === "overview" ? null : resources[view];
    const switchView = (next: ErpView) => {
        setSelected(null);
        navigate("erp", next === "overview" ? {} : { view: next });
    };
    const ask = (question: string) => {
        const result = buildDemoPlan(question, view);
        setPlan(result);
        history.record(result.title, question, `${result.summary}\n\n${result.facts.map(fact => fact.label + '：' + fact.value).join('\n')}\n\n${result.steps.join('\n')}`, { question }, true);
        if (window.innerWidth < 1024)
            assistantRef.current?.scrollIntoView({
                behavior: window.matchMedia("(prefers-reduced-motion: reduce)")
                    .matches
                    ? "instant"
                    : "smooth",
                block: "start",
            });
    };
    const createDraft = () => {
        if (!plan) return;
        const draft = {
            id: `DEMO-${String(drafts.length + 1).padStart(3, "0")}`,
            title: plan.draftTitle,
            createdAt: new Date().toLocaleTimeString("zh-CN", {
                hour: "2-digit",
                minute: "2-digit",
                timeZone: "Asia/Shanghai",
            }),
            items: plan.draftItems,
        };
        history.record(draft.title, plan.question, `已创建本地草稿，未提交业务系统。\n${draft.items.map(item => item.name + '：' + item.detail).join('\n')}`, { question: plan.question, draft }, true);
        setDrafts((current) => [draft, ...current]);
        setOpenedDraft(draft);
    };
    return (
        <div className="business-page business-page-erp">
            <div className="business-heading mb-6 flex flex-wrap items-start justify-between gap-4">
                <div>
                    <div
                        className={`mb-3 flex items-center gap-2 text-[11px] ${muted}`}
                    >
                        <AppstoreOutlined />
                        <span>业务工作空间</span>
                        <span className="opacity-40">/</span>
                        <span>ERP</span>
                    </div>
                    <h1 className="flex items-center gap-3 text-[25px] font-semibold tracking-tight">
                        <ShopOutlined className="text-[var(--wb-accent)]" />
                        ERP 经营工作台
                    </h1>
                    <p className={`mt-2.5 text-xs leading-6 ${muted}`}>
                        从库存到订单，让每个经营决策都有依据。
                    </p>
                </div>
                <div className="flex flex-wrap items-center gap-3 pt-1">
                    <span className={`text-[10px] ${muted}`}>
                        演示快照 · 2026.11.26
                    </span>
                    <Status tone="amber">演示数据</Status>
                </div>
            </div>
            <nav
                aria-label="ERP 功能导航"
                className="mb-6 flex gap-1 overflow-x-auto border-b border-[var(--ws-line)]"
            >
                {navItems.map((item) => (
                    <button
                        key={item.id}
                        onClick={() => switchView(item.id)}
                        aria-current={view === item.id ? "page" : undefined}
                        className={`shrink-0 border-b-2 px-4 py-3 text-xs font-medium transition-colors focus-visible:outline-2 focus-visible:outline-cyan-500 ${view === item.id ? "border-[var(--wb-accent)] text-[var(--wb-accent)]" : "border-transparent text-[var(--ws-muted)] hover:text-[var(--ws-text)]"}`}
                    >
                        {item.label}
                    </button>
                ))}
            </nav>
            <div className="grid min-w-0 items-start gap-5 lg:grid-cols-[minmax(0,1fr)_300px] 2xl:grid-cols-[minmax(0,1fr)_330px]">
                <div className="min-w-0">
                    {view === "overview" ? (
                        <Overview onNavigate={switchView} onAsk={ask} />
                    ) : (
                        resource && (
                            <ResourceTable
                                resource={resource}
                                query={queries[view] || ""}
                                status={filters[view] || "全部"}
                                onQuery={(value) =>
                                    setQueries((current) => ({
                                        ...current,
                                        [view]: value,
                                    }))
                                }
                                onStatus={(value) =>
                                    setFilters((current) => ({
                                        ...current,
                                        [view]: value,
                                    }))
                                }
                                onSelect={setSelected}
                                onAsk={ask}
                            />
                        )
                    )}
                    <div
                        className={`mt-5 flex items-start gap-2 text-[10px] leading-5 ${muted}`}
                    >
                        <ThunderboltOutlined className="mt-1 text-[var(--wb-accent)]" />
                        <p>
                            演示数据仅用于体验工作流程。智能体使用本地规则生成建议，所有草稿均未提交至
                            ERP。
                        </p>
                    </div>
                </div>
                <div
                    className="min-w-0 scroll-mt-6 lg:sticky lg:top-6"
                    ref={assistantRef}
                >
                    <AgentPanel
                        plan={plan}
                        drafts={drafts}
                        onAsk={ask}
                        onDraft={createDraft}
                        onOpenDraft={setOpenedDraft}
                        scope={
                            plan
                                ? plan.question
                                : navItems.find((item) => item.id === view)!
                                      .label
                        }
                    />
                </div>
            </div>
            <DetailDrawer
                record={selected}
                resource={resource}
                draft={openedDraft}
                onClose={() => {
                    setSelected(null);
                    setOpenedDraft(null);
                }}
                onAsk={ask}
            />
        </div>
    );
}
