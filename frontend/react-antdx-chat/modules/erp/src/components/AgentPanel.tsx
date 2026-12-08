import { useState } from "react";
import {
    ArrowUpOutlined,
    CheckOutlined,
    FileTextOutlined,
    RobotOutlined,
    ThunderboltOutlined,
} from "@ant-design/icons";
import type { AgentPlan, ErpDraft } from "../types";
import { Status } from "./primitives";
import { button, muted, panel, primary } from "./styles";

export default function AgentPanel({
    plan,
    drafts,
    onAsk,
    onDraft,
    onOpenDraft,
    scope,
}: {
    plan: AgentPlan | null;
    drafts: ErpDraft[];
    onAsk(question: string): void;
    onDraft(): void;
    onOpenDraft(draft: ErpDraft): void;
    scope: string;
}) {
    const [question, setQuestion] = useState("");
    const submit = (value: string) => {
        if (!value.trim()) return;
        onAsk(value.trim());
        setQuestion("");
    };
    return (
        <aside
            className={`${panel} flex min-w-0 flex-col overflow-hidden`}
            aria-label="ERP 智能体"
        >
            <div className="flex items-center justify-between border-b border-[var(--ws-line)] p-4">
                <div className="flex items-center gap-2.5">
                    <span className="grid h-9 w-9 place-items-center rounded-lg bg-cyan-500/10 text-lg text-[var(--wb-accent)]">
                        <RobotOutlined />
                    </span>
                    <div>
                        <h2 className="text-sm font-semibold">ERP 智能体</h2>
                        <p className={`mt-0.5 text-[10px] ${muted}`}>
                            围绕业务，推进下一步
                        </p>
                    </div>
                </div>
                <Status tone="slate">演示</Status>
            </div>
            <div className="flex items-center gap-2 border-b border-[var(--ws-line)] bg-[var(--ws-inset)] px-4 py-2.5 text-[11px]">
                <span className={`shrink-0 ${muted}`}>当前上下文</span>
                <span className="truncate">{scope}</span>
            </div>
            <div className="space-y-5 p-4" aria-live="polite">
                {plan && (
                    <p className="ml-5 rounded-lg bg-[var(--ws-inset)] px-3 py-2.5 text-xs leading-6">
                        {plan.question}
                    </p>
                )}
                {plan ? (
                    <>
                        <div className="flex items-center gap-1.5 text-[11px] text-emerald-600 dark:text-emerald-400">
                            <CheckOutlined />
                            演示分析已完成
                        </div>
                        <div>
                            <h3 className="text-sm font-semibold leading-6">
                                {plan.title}
                            </h3>
                            <p className={`mt-2 text-xs leading-6 ${muted}`}>
                                {plan.summary}
                            </p>
                        </div>
                        <dl className="divide-y divide-[var(--ws-line)] rounded-lg border border-[var(--ws-line)] px-3">
                            {plan.facts.map((fact) => (
                                <div className="py-3" key={fact.label}>
                                    <dt className={`text-[10px] ${muted}`}>
                                        {fact.label}
                                    </dt>
                                    <dd className="mt-1 text-xs leading-5">
                                        {fact.value}
                                    </dd>
                                </div>
                            ))}
                        </dl>
                        <div className="space-y-2">
                            {plan.steps.map((step) => (
                                <div
                                    className={`flex items-center gap-2 text-[11px] ${muted}`}
                                    key={step}
                                >
                                    <CheckOutlined className="text-[var(--wb-accent)]" />
                                    {step}
                                </div>
                            ))}
                        </div>
                        <button
                            className={`${primary} w-full`}
                            onClick={onDraft}
                        >
                            <FileTextOutlined />
                            {plan.action}
                        </button>
                    </>
                ) : (
                    <>
                        <div className="pt-1">
                            <h3 className="text-base font-semibold leading-7">
                                从一件具体的事开始。
                            </h3>
                            <p className={`mt-2 text-xs leading-6 ${muted}`}>
                                把缺料、订单和交付信息串起来，先看清原因，再决定怎么处理。
                            </p>
                        </div>
                        <div className="space-y-2">
                            {[
                                "检查库存预警并给出补货建议",
                                "分析销售订单的交付风险",
                                "评估供应商的交付表现",
                            ].map((prompt) => (
                                <button
                                    key={prompt}
                                    className={`${button} w-full justify-between text-left leading-5`}
                                    onClick={() => submit(prompt)}
                                >
                                    <span>{prompt}</span>
                                    <ThunderboltOutlined className="shrink-0 text-[var(--wb-accent)]" />
                                </button>
                            ))}
                        </div>
                        <div className="rounded-lg border-l-2 border-[var(--wb-accent)] bg-cyan-500/5 p-3 text-xs leading-6">
                            <span className="font-medium">你掌握决定权</span>
                            <p className={muted}>
                                所有建议先生成草稿，确认后再推进。本次演示不会改动业务数据。
                            </p>
                        </div>
                    </>
                )}
                {drafts.length > 0 && (
                    <div className="border-t border-[var(--ws-line)] pt-4">
                        <h3 className={`mb-2 text-[11px] ${muted}`}>
                            本次会话的草稿 · {drafts.length}
                        </h3>
                        {drafts.slice(0, 3).map((draft) => (
                            <button
                                key={draft.id}
                                className={`${button} mb-2 w-full justify-start text-left`}
                                onClick={() => onOpenDraft(draft)}
                            >
                                <FileTextOutlined />
                                <span className="truncate">{draft.title}</span>
                            </button>
                        ))}
                    </div>
                )}
            </div>
            <form
                className="mt-auto border-t border-[var(--ws-line)] p-3"
                onSubmit={(event) => {
                    event.preventDefault();
                    submit(question);
                }}
            >
                <div className="rounded-lg border border-[var(--ws-line)] bg-[var(--ws-inset)] p-2.5 focus-within:border-[var(--wb-accent)]">
                    <textarea
                        aria-label="向 ERP 智能体描述需求"
                        className="min-h-16 w-full resize-y bg-transparent text-xs leading-6 outline-none placeholder:text-[var(--ws-muted)]"
                        placeholder="例如：哪些订单可能无法按时交付？"
                        value={question}
                        onChange={(event) => setQuestion(event.target.value)}
                        maxLength={1000}
                    />
                    <div className="flex items-center justify-between">
                        <span className={`text-[10px] ${muted}`}>
                            演示分析 · 无真实执行
                        </span>
                        <button
                            type="submit"
                            aria-label="分析 ERP 需求"
                            disabled={!question.trim()}
                            className={`${primary} !px-2.5 !py-2`}
                        >
                            <ArrowUpOutlined />
                        </button>
                    </div>
                </div>
            </form>
        </aside>
    );
}
