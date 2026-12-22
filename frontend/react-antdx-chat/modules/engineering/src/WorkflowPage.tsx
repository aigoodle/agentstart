import { useEffect, useRef, useState } from "react";
import { Modal } from "antd";
import {
    CheckOutlined,
    FileSearchOutlined,
    ReloadOutlined,
    UploadOutlined,
} from "@ant-design/icons";
import {
    action,
    accentAction,
    subtle,
    surface,
} from "@agentstart/ui/demo-styles";
import AgentConversation from "./AgentConversation";
import DrawingDocument from "./DrawingDocument";
import WorkflowPanels from "./WorkflowPanels";
import useEngineeringAgent from "./useEngineeringAgent";
import { defaultQuote } from "./model";
import { currentQuote, stages } from "./workflow";

export default function WorkflowPage() {
    const { state, dispatch } = useEngineeringAgent();
    const [uploadError, setUploadError] = useState("");
    const [reset, setReset] = useState(false);
    const [mobileView, setMobileView] = useState<"workspace" | "agent">(
        "workspace",
    );
    const workArea = useRef<HTMLDivElement>(null);
    useEffect(() => {
        workArea.current?.scrollTo({ top: 0, behavior: "instant" });
    }, [state.stage]);
    const busy = !!state.run;
    const completed = [
        state.analyzed,
        state.reviewed,
        state.processApproved,
        currentQuote(state),
    ];
    const unlocked = [
        true,
        state.analyzed,
        state.reviewed,
        state.processApproved,
    ];
    const sample = () => {
        setUploadError("");
        dispatch({
            type: "attach",
            name: "JX-2048-A_电机安装座.pdf",
            size: 245760,
            sample: true,
        });
        dispatch({ type: "analyze" });
    };
    const drawing = (
        <DrawingDocument
            name={
                state.file?.sample
                    ? state.file.name
                    : "JX-2048-A_电机安装座.pdf"
            }
            highlight={state.highlight}
            onFeature={(id) => dispatch({ type: "feature", id })}
            scanning={state.run?.kind === "analysis"}
        />
    );
    return (
        <div className="business-page business-page-editor">
            <header className="business-heading mb-4 flex flex-wrap items-center justify-between gap-3">
                <div>
                    <p className={`mb-1 text-xs ${subtle}`}>
                        工程技术 / 制造协作任务
                    </p>
                    <h1 className="text-lg font-semibold tracking-tight">
                        电机安装座的制造方案
                    </h1>
                </div>
                <div className="flex flex-wrap items-center gap-2">
                    <span className={`mr-1 text-xs ${subtle}`}>
                        图纸复核到报价 · 本地演示
                    </span>
                    <button
                        className={`${action} !py-1.5`}
                        onClick={() => setReset(true)}
                    >
                        <ReloadOutlined />
                        重新开始
                    </button>
                </div>
            </header>
            <nav
                className="mb-4 grid grid-cols-4 gap-1.5 rounded-xl border border-[var(--ws-line)] bg-[var(--ws-surface)] p-1.5"
                aria-label="制造方案步骤"
            >
                {stages.map((stage, index) => (
                    <button
                        key={stage.id}
                        disabled={!unlocked[index]}
                        aria-current={
                            state.stage === stage.id ? "step" : undefined
                        }
                        className={`flex min-w-0 items-center justify-center gap-1 rounded-lg px-0.5 py-2.5 text-xs sm:gap-2 sm:px-2 transition-colors focus-visible:outline-2 focus-visible:outline-[var(--wb-accent)] disabled:opacity-60 md:text-sm ${state.stage === stage.id ? "bg-[var(--ws-tint)] text-[var(--wb-accent)]" : subtle}`}
                        onClick={() =>
                            dispatch({ type: "stage", stage: stage.id })
                        }
                    >
                        <span
                            className={`flex size-5 shrink-0 items-center justify-center rounded-full border text-[10px] ${completed[index] ? "border-emerald-500/30 bg-emerald-500/10 text-emerald-500" : "border-current/20"}`}
                        >
                            {completed[index] ? <CheckOutlined /> : index + 1}
                        </span>
                        <span>{stage.label}</span>
                    </button>
                ))}
            </nav>
            <div
                className="mb-3 flex gap-2 lg:hidden"
                role="group"
                aria-label="协作视图切换"
            >
                <button
                    className={action}
                    aria-pressed={mobileView === "workspace"}
                    onClick={() => setMobileView("workspace")}
                >
                    图纸与成果
                </button>
                <button
                    className={action}
                    aria-pressed={mobileView === "agent"}
                    onClick={() => setMobileView("agent")}
                >
                    与 AI 对话（{state.messages.length}）
                </button>
            </div>
            <div className="grid items-stretch gap-4 lg:h-[calc(100dvh-250px)] lg:min-h-[440px] lg:grid-cols-[minmax(290px,340px)_minmax(0,1fr)] 2xl:grid-cols-[380px_minmax(0,1fr)]">
                <div
                    className={`min-h-0 ${mobileView === "agent" ? "" : "hidden"} lg:block`}
                >
                    <AgentConversation state={state} dispatch={dispatch} />
                </div>
                <div
                    ref={workArea}
                    className={`min-h-0 min-w-0 space-y-4 lg:overflow-y-auto lg:pr-1 ${mobileView === "workspace" ? "" : "hidden"} lg:block`}
                >
                    {!state.file && (
                        <section
                            className={`${surface} p-5`}
                            aria-label="开始图纸任务"
                        >
                            <div className="flex items-start gap-3">
                                <span className="flex size-10 shrink-0 items-center justify-center rounded-lg bg-cyan-500/10 text-lg text-[var(--wb-accent)]">
                                    <FileSearchOutlined />
                                </span>
                                <div>
                                    <h2 className="text-base font-semibold">
                                        先从一份图纸开始
                                    </h2>
                                    <p
                                        className={`mt-2 text-sm leading-7 ${subtle}`}
                                    >
                                        打开电机安装座示例，体验 AI
                                        整理特征、提出问题、规划工艺，再与你一起完成报价。
                                    </p>
                                </div>
                            </div>
                            <div className="mt-4 flex flex-wrap gap-2">
                                <button
                                    className={accentAction}
                                    onClick={sample}
                                >
                                    打开示例，让 AI 分析
                                </button>
                                <label className={`${action} cursor-pointer`}>
                                    <UploadOutlined />
                                    登记我的图纸
                                    <input
                                        type="file"
                                        className="hidden"
                                        aria-label="登记制造图纸"
                                        accept=".pdf,.step,.stp,.dwg,.dxf,.sldprt,.sldasm"
                                        onChange={(event) => {
                                            const file =
                                                event.target.files?.[0];
                                            if (!file) return;
                                            if (
                                                !/\.(pdf|step|stp|dwg|dxf|sldprt|sldasm)$/i.test(
                                                    file.name,
                                                ) ||
                                                file.size > 30 * 1024 * 1024
                                            ) {
                                                setUploadError(
                                                    "请选择 PDF、STEP、DWG、DXF 或 SolidWorks 文件，大小不超过 30 MB。",
                                                );
                                                event.target.value = "";
                                                return;
                                            }
                                            setUploadError("");
                                            dispatch({
                                                type: "attach",
                                                name: file.name,
                                                size: file.size,
                                                sample: false,
                                            });
                                        }}
                                    />
                                </label>
                            </div>
                            <p
                                className={`mt-3 text-xs leading-6 ${subtle}`}
                            >
                                当前未连接 CAD
                                解析服务。登记个人图纸后，仍使用内置示例演示，不会读取或上传文件内容。
                            </p>
                            {uploadError && (
                                <p
                                    role="alert"
                                    className="mt-2 text-xs text-rose-500"
                                >
                                    {uploadError}
                                </p>
                            )}
                        </section>
                    )}
                    {state.file && !state.file.sample && (
                        <div className="rounded-lg border border-amber-500/20 bg-amber-500/5 p-3 text-xs leading-6 text-amber-500">
                            已登记附件：{state.file.name}（
                            {Math.ceil(state.file.size / 1024)}{" "}
                            KB）。未解析该附件；工作区仍为 JX-2048-A 内置示例。
                        </div>
                    )}
                    {state.stage === "drawing" || state.stage === "review" ? (
                        drawing
                    ) : (
                        <details className={surface}>
                            <summary
                                className={`cursor-pointer px-4 py-3 text-xs ${subtle}`}
                            >
                                图纸依据 · JX-2048-A · {state.checked.length}/4
                                项已复核
                            </summary>
                            {drawing}
                        </details>
                    )}
                    {state.file && !state.analyzed && !state.run && (
                        <section
                            className={`${surface} flex flex-wrap items-center justify-between gap-3 p-4`}
                        >
                            <p className={`text-sm ${subtle}`}>
                                图纸已就绪，等待开始示例分析。
                            </p>
                            <button
                                className={accentAction}
                                onClick={() => dispatch({ type: "analyze" })}
                            >
                                开始示例分析
                            </button>
                        </section>
                    )}
                    <WorkflowPanels state={state} dispatch={dispatch} />
                    <div className="flex flex-wrap items-center justify-between gap-2 px-1 text-[10px] text-[var(--ws-muted)]">
                        <span>本地交互演示 · 图纸、工艺与价格均为示例</span>
                        <span>
                            {busy
                                ? "智能体正在处理，可在对话中停止"
                                : "人工确认后推进下一步"}
                        </span>
                    </div>
                </div>
            </div>
            <Modal
                title="重新开始制造协作任务？"
                open={reset}
                onCancel={() => setReset(false)}
                onOk={() => {
                    dispatch({ type: "reset", input: defaultQuote });
                    setReset(false);
                    setUploadError("");
                }}
                okText="重新开始"
                cancelText="保留当前任务"
            >
                <p className="py-3 text-sm leading-7">
                    将清空当前演示对话、复核与报价版本，回到图纸选择。已下载的文件不受影响。
                </p>
            </Modal>
        </div>
    );
}
