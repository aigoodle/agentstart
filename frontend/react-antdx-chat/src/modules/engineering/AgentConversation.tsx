import { useEffect, useRef, useState } from "react";
import type { Dispatch } from "react";
import {
    CheckOutlined,
    FileSearchOutlined,
    RobotOutlined,
    SendOutlined,
    StopOutlined,
} from "@ant-design/icons";
import { action, accentAction, subtle } from "../../platform/ui/demo-styles";
import type { WorkflowAction, WorkflowState } from "./workflow";

const work = {
    analysis: ["载入示例图纸信息", "关联尺寸与加工特征", "整理待人工确认项"],
    process: ["读取已复核的特征", "匹配工序与检验要求", "整理工时与工艺草案"],
    quote: ["汇总材料与加工成本", "分摊准备费并计算毛利", "保存报价版本与差异"],
};
export default function AgentConversation({
    state,
    dispatch,
}: {
    state: WorkflowState;
    dispatch: Dispatch<WorkflowAction>;
}) {
    const [text, setText] = useState("");
    const thread = useRef<HTMLDivElement>(null);
    useEffect(() => {
        thread.current?.scrollTo({
            top: thread.current.scrollHeight,
            behavior: "instant",
        });
    }, [state.messages.length, state.run?.progress]);
    const suggestions = !state.analyzed
        ? ["开始分析"]
        : !state.reviewed
          ? ["定位安装孔公差", "确认全部明确项", "不做表面处理"]
          : !state.processReady
            ? ["重新生成工艺"]
            : !state.processApproved
              ? ["为什么采用这条工艺？", "确认工艺并报价"]
              : ["改为 200 件重新报价", "解释成本构成", "对比报价版本"];
    const send = () => {
        if (!text.trim() || state.run) return;
        dispatch({ type: "say", text });
        setText("");
    };
    return (
        <section
            className="flex min-h-0 flex-col overflow-hidden rounded-xl border border-[var(--ws-line)] bg-[var(--ws-surface)] lg:h-full"
            aria-label="制造工程智能体对话"
        >
            <header className="flex items-center gap-3 border-b border-[var(--ws-line)] px-4 py-4">
                <span className="flex size-9 items-center justify-center rounded-xl bg-cyan-500/10 text-lg text-[var(--wb-accent)]">
                    <RobotOutlined />
                </span>
                <div className="flex-1">
                    <h2 className="text-sm font-semibold">制造工程智能体</h2>
                    <p className={`mt-0.5 text-xs ${subtle}`}>
                        与你复核，每一步都可追溯
                    </p>
                </div>
                <span className="rounded border border-amber-500/20 px-1.5 py-1 text-[11px] text-amber-500">
                    演示
                </span>
            </header>
            <div
                role="log"
                ref={thread}
                aria-label="协作消息"
                aria-live="polite"
                aria-relevant="additions"
                className="max-h-[510px] min-h-[180px] flex-1 space-y-5 overflow-y-auto px-4 py-5 lg:max-h-none lg:min-h-0"
            >
                {state.messages.map((item) => (
                    <article
                        key={item.id}
                        className={
                            item.role === "user"
                                ? "ml-7 rounded-xl rounded-tr-sm border border-cyan-500/15 bg-cyan-500/10 px-3 py-2.5"
                                : ""
                        }
                    >
                        <p
                            className={`mb-1.5 flex items-center gap-1.5 text-[11px] ${subtle}`}
                        >
                            {item.role === "assistant" ? (
                                <>
                                    <RobotOutlined />
                                    工程智能体
                                </>
                            ) : (
                                "你"
                            )}
                        </p>
                        <p className="whitespace-pre-wrap text-sm leading-7">
                            {item.text}
                        </p>
                        {item.artifact && (
                            <button
                                className="mt-3 flex w-full items-center gap-3 rounded-lg border border-[var(--ws-line)] bg-[var(--ws-inset)] p-3 text-left hover:bg-[var(--ws-hover)]"
                                onClick={() =>
                                    dispatch({
                                        type: "stage",
                                        stage:
                                            item.artifact === "features"
                                                ? "review"
                                                : item.artifact === "process"
                                                  ? "process"
                                                  : "quote",
                                    })
                                }
                            >
                                <FileSearchOutlined className="text-[var(--wb-accent)]" />
                                <span>
                                    <strong className="block text-xs font-medium">
                                        {item.artifact === "features"
                                            ? "特征复核清单 · 4 项"
                                            : item.artifact === "process"
                                              ? "加工工艺草案"
                                              : `报价 V${item.version}`}
                                    </strong>
                                    <span
                                        className={`mt-1 block text-[11px] ${subtle}`}
                                    >
                                        {item.artifact === "quote"
                                            ? "打开报价与历史版本"
                                            : "在工作区查看当前内容"}
                                    </span>
                                </span>
                            </button>
                        )}
                    </article>
                ))}
                {state.run && (
                    <div
                        className="rounded-lg border border-cyan-500/20 bg-cyan-500/5 p-3"
                        role="status"
                        aria-label="智能体执行进度"
                    >
                        <div className="mb-3 flex items-center justify-between">
                            <span className="flex items-center gap-2 text-xs font-medium">
                                <span className="size-1.5 rounded-full bg-cyan-400 motion-safe:animate-pulse" />
                                正在处理
                            </span>
                            <span className={`text-[11px] ${subtle}`}>
                                {state.run.progress + 1} / 3
                            </span>
                        </div>
                        {work[state.run.kind].map((step, index) => (
                            <p
                                key={step}
                                className={`flex items-center gap-2 py-1.5 text-xs ${index > state.run!.progress ? "opacity-40" : ""}`}
                            >
                                {index < state.run!.progress ? (
                                    <CheckOutlined className="text-emerald-500" />
                                ) : (
                                    <span
                                        className={`size-3 rounded-full border ${index === state.run!.progress ? "border-cyan-500 border-t-transparent motion-safe:animate-spin" : "border-[var(--ws-line)]"}`}
                                    />
                                )}
                                {step}
                            </p>
                        ))}
                    </div>
                )}
            </div>
            <div className="border-t border-[var(--ws-line)] p-3">
                <div className="mb-3 flex flex-wrap gap-1.5">
                    {suggestions.map((suggestion) => (
                        <button
                            key={suggestion}
                            disabled={!!state.run}
                            className={`${action} !px-2 !py-1.5 !text-[11px] ${subtle}`}
                            onClick={() =>
                                dispatch({ type: "say", text: suggestion })
                            }
                        >
                            {suggestion}
                        </button>
                    ))}
                </div>
                <form
                    className="rounded-xl border border-[var(--ws-line)] bg-[var(--ws-inset)] p-2 focus-within:border-cyan-500/60"
                    onSubmit={(event) => {
                        event.preventDefault();
                        send();
                    }}
                >
                    <textarea
                        aria-label="给工程智能体发送消息"
                        placeholder="例如：改为 200 件重新报价…"
                        value={text}
                        maxLength={1000}
                        disabled={!!state.run}
                        onChange={(event) => setText(event.target.value)}
                        onKeyDown={(event) => {
                            if (
                                event.key === "Enter" &&
                                !event.shiftKey &&
                                !event.nativeEvent.isComposing
                            ) {
                                event.preventDefault();
                                send();
                            }
                        }}
                        className="min-h-16 w-full resize-none bg-transparent p-1 text-sm leading-6 outline-none placeholder:text-[var(--ws-muted)] disabled:opacity-60"
                    />
                    <div className="flex items-center justify-between gap-2">
                        <span className={`pl-1 text-[10px] ${subtle}`}>
                            本地规则演示 · 未连接模型
                        </span>
                        {state.run ? (
                            <button
                                type="button"
                                className={`${action} !px-2 !py-1.5`}
                                onClick={() => dispatch({ type: "cancel" })}
                            >
                                <StopOutlined />
                                停止
                            </button>
                        ) : (
                            <button
                                type="submit"
                                disabled={!text.trim()}
                                aria-label="发送消息"
                                className={`${accentAction} !px-2.5 !py-1.5`}
                            >
                                <SendOutlined />
                            </button>
                        )}
                    </div>
                </form>
            </div>
        </section>
    );
}
