import { useState } from "react";
import type { Dispatch } from "react";
import {
    CheckOutlined,
    DownloadOutlined,
    HistoryOutlined,
    WarningOutlined,
} from "@ant-design/icons";
import {
    action,
    accentAction,
    field,
    subtle,
    surface,
} from "../../platform/ui/demo-styles";
import { downloadText } from "../../platform/download";
import { calculateQuote, materials, quoteCsv } from "./model";
import { currentQuote, features, quoteSignature } from "./workflow";
import type { WorkflowAction, WorkflowState } from "./workflow";

type Props = { state: WorkflowState; dispatch: Dispatch<WorkflowAction> };
const money = (value: number) => `¥${value.toFixed(2)}`;
function FeatureReview({ state, dispatch }: Props) {
    return (
        <section className={`${surface} p-4 md:p-5`} aria-label="特征复核清单">
            <div className="mb-4 flex flex-wrap items-start justify-between gap-3">
                <div>
                    <h2 className="text-base font-semibold">
                        与你一起复核图纸
                    </h2>
                    <p className={`mt-1 text-xs leading-6 ${subtle}`}>
                        点击特征定位标注，核对后再用于工艺与报价。
                    </p>
                </div>
                <span className="rounded-full bg-cyan-500/10 px-3 py-1.5 text-xs text-[var(--wb-accent)]">
                    {state.checked.length} / 4 已核对
                </span>
            </div>
            <div className="mb-4 flex flex-wrap items-center justify-between gap-3 rounded-lg bg-[var(--ws-inset)] px-3 py-2">
                <span className={`text-xs ${subtle}`}>
                    示例材料 / 影响加工工时
                </span>
                <select
                    aria-label="复核材料"
                    className={`${field} !w-auto !py-1.5`}
                    value={state.input.material}
                    disabled={!!state.run}
                    onChange={(event) =>
                        dispatch({
                            type: "say",
                            text: `材料改为 ${event.target.value === "45" ? "45钢" : event.target.value}`,
                        })
                    }
                >
                    {materials.map((item) => (
                        <option key={item.id} value={item.id}>
                            {item.name}
                        </option>
                    ))}
                </select>
            </div>
            <div className="grid gap-3 md:grid-cols-2">
                {features.map((feature) => (
                    <div
                        key={feature.id}
                        className={`rounded-lg border p-3 ${state.highlight === feature.id ? "border-cyan-500/50 bg-cyan-500/5" : "border-[var(--ws-line)]"}`}
                    >
                        <button
                            className="block w-full text-left"
                            onClick={() =>
                                dispatch({ type: "feature", id: feature.id })
                            }
                        >
                            <span className={`text-xs ${subtle}`}>
                                {feature.title}
                            </span>
                            <strong className="mt-1.5 block text-sm font-medium">
                                {feature.id === "finish" && state.finish
                                    ? state.finish === "anodize"
                                        ? "本色阳极氧化 · ¥12/件"
                                        : "不做表面处理 · ¥0/件"
                                    : feature.value}
                            </strong>
                            <span
                                className={`mt-2 block text-[11px] ${subtle}`}
                            >
                                {feature.source}
                            </span>
                        </button>
                        {feature.id === "finish" && (
                            <div
                                className="mt-3 flex flex-wrap gap-2"
                                role="group"
                                aria-label="选择表面处理"
                            >
                                {[
                                    {
                                        value: "anodize" as const,
                                        label: "本色阳极氧化",
                                    },
                                    {
                                        value: "plain" as const,
                                        label: "不做处理",
                                    },
                                ].map((option) => (
                                    <button
                                        disabled={
                                            !!state.run ||
                                            (option.value === "anodize" &&
                                                state.input.material !== "6061")
                                        }
                                        key={option.value}
                                        aria-pressed={
                                            state.finish === option.value
                                        }
                                        className={`${action} !px-2 !py-1.5 !text-[11px] ${state.finish === option.value ? "border-cyan-500/50 text-[var(--wb-accent)]" : subtle}`}
                                        onClick={() =>
                                            dispatch({
                                                type: "finish",
                                                value: option.value,
                                            })
                                        }
                                    >
                                        {option.label}
                                        {option.value === "anodize" &&
                                        state.input.material !== "6061"
                                            ? "（仅铝件）"
                                            : ""}
                                    </button>
                                ))}
                            </div>
                        )}
                        <label
                            className={`mt-3 flex cursor-pointer items-center gap-2 text-xs ${feature.id === "finish" && !state.finish ? "text-amber-500" : subtle}`}
                        >
                            <input
                                type="checkbox"
                                aria-label={`确认${feature.title}`}
                                checked={state.checked.includes(feature.id)}
                                disabled={
                                    !!state.run ||
                                    (feature.id === "finish" && !state.finish)
                                }
                                onChange={() =>
                                    dispatch({ type: "check", id: feature.id })
                                }
                                className="size-3.5 accent-cyan-600"
                            />
                            {feature.id === "finish" && !state.finish
                                ? "请先选择处理方式"
                                : state.checked.includes(feature.id)
                                  ? "已核对，可用于下一步"
                                  : "确认此项信息"}
                        </label>
                    </div>
                ))}
            </div>
            <div className="mt-4 flex flex-wrap items-center justify-between gap-3 border-t border-[var(--ws-line)] pt-4">
                <button
                    disabled={!!state.run}
                    className={`${action} ${subtle}`}
                    onClick={() => dispatch({ type: "check-clear" })}
                >
                    勾选已明确项
                </button>
                <button
                    disabled={
                        state.checked.length < 4 || !!state.run || !state.finish
                    }
                    className={accentAction}
                    onClick={() =>
                        dispatch({ type: "say", text: "请生成工艺草案" })
                    }
                >
                    <CheckOutlined />
                    确认复核，生成工艺
                </button>
            </div>
        </section>
    );
}
function ProcessPlan({ state, dispatch }: Props) {
    const rough = Math.round(state.input.minutes * 0.45 * 10) / 10;
    const finish = Math.round(state.input.minutes * 0.35 * 10) / 10;
    const drilling =
        Math.round((state.input.minutes - rough - finish) * 10) / 10;
    const operations = [
        {
            name: "下料与基准装夹",
            device: "锯床 / CNC",
            basis: "核对材料与毛坯余量，建立定位基准",
            time: "按批次准备费",
        },
        {
            name: "粗铣外形与型腔",
            device: "立式加工中心",
            basis: "外形 120 × 80 × 20 / 型腔深 8",
            time: `${rough} 分钟/件`,
        },
        {
            name: "精铣基准与轮廓",
            device: "立式加工中心",
            basis: "保留精加工余量，核对装夹与刀具可达性",
            time: `${finish} 分钟/件`,
        },
        {
            name: "钻铰安装孔",
            device: "钻铰刀具 / CNC",
            basis: "4 × Ø8 ±0.02，需核对刀具与孔径检测",
            time: `${drilling} 分钟/件`,
        },
        {
            name: "去毛刺与终检",
            device: "人工 / 量检具",
            basis: "核对孔径、尺寸与基准面",
            time: "检验 ¥3.50/件",
        },
        ...(state.finish === "anodize"
            ? [
                  {
                      name: "本色阳极氧化",
                      device: "表面处理外协",
                      basis: "依据本次人工复核决定",
                      time: "外协 ¥12/件",
                  },
              ]
            : []),
    ];
    return (
        <section className={`${surface} p-4 md:p-5`} aria-label="工艺草案">
            <div className="flex flex-wrap items-start justify-between gap-3">
                <div>
                    <h2 className="text-base font-semibold">
                        把已复核的特征，变成工序
                    </h2>
                    <p className={`mt-2 text-xs leading-6 ${subtle}`}>
                        {
                            materials.find(
                                (item) => item.id === state.input.material,
                            )?.name
                        }{" "}
                        / 机加工 {state.input.minutes} 分钟/件 /{" "}
                        {state.input.quantity} 件
                    </p>
                </div>
                <span
                    className={`rounded-full px-3 py-1.5 text-xs ${state.processApproved ? "bg-emerald-500/10 text-emerald-500" : "bg-amber-500/10 text-amber-500"}`}
                >
                    {state.processApproved
                        ? "已由你确认"
                        : state.processReady
                          ? "待你审核"
                          : "草案待生成"}
                </span>
            </div>
            {!state.processReady && (
                <p className="mt-4 rounded-lg border border-amber-500/20 bg-amber-500/5 p-3 text-xs leading-6 text-amber-500">
                    {state.reviewed
                        ? "参数已变化或任务已停止，请重新生成工艺。下方为按当前参数预览的路线。"
                        : "请先完成特征复核。下方仅为路线预览，尚未生成或确认。"}
                </p>
            )}
            <ol className="mt-5 space-y-0">
                {operations.map((operation, index) => (
                    <li
                        key={operation.name}
                        className="relative flex gap-3 pb-5 last:pb-0"
                    >
                        <span className="relative z-10 flex size-7 shrink-0 items-center justify-center rounded-full border border-[var(--ws-line)] bg-[var(--ws-inset)] text-xs tabular-nums text-[var(--wb-accent)]">
                            {index + 1}
                        </span>
                        {index < operations.length - 1 && (
                            <span className="absolute bottom-0 left-[13px] top-7 border-l border-[var(--ws-line)]" />
                        )}
                        <div className="min-w-0 flex-1">
                            <div className="flex flex-wrap justify-between gap-2">
                                <h3 className="text-sm font-medium">
                                    {operation.name}
                                </h3>
                                <span className="text-xs tabular-nums text-[var(--wb-accent)]">
                                    {operation.time}
                                </span>
                            </div>
                            <p className={`mt-1 text-xs leading-6 ${subtle}`}>
                                {operation.device} · {operation.basis}
                            </p>
                        </div>
                    </li>
                ))}
            </ol>
            <form
                key={state.input.minutes}
                className="mt-5 flex flex-wrap items-end gap-3 border-t border-[var(--ws-line)] pt-4"
                onSubmit={(event) => {
                    event.preventDefault();
                    const value = new FormData(event.currentTarget).get(
                        "minutes",
                    );
                    dispatch({
                        type: "parameters",
                        patch: { minutes: Number(value) },
                    });
                    dispatch({ type: "say", text: "请重新生成工艺草案" });
                }}
            >
                <label className={`text-xs ${subtle}`}>
                    机加工总工时（分钟/件）
                    <input
                        name="minutes"
                        aria-label="机加工总工时"
                        type="number"
                        min="0.1"
                        max="10000"
                        step="0.1"
                        required
                        defaultValue={state.input.minutes}
                        onWheel={(event) => event.currentTarget.blur()}
                        disabled={!!state.run}
                        className={`${field} mt-2 !w-40`}
                    />
                </label>
                <button
                    disabled={!!state.run || !state.reviewed}
                    className={action}
                >
                    调整工时并重新规划
                </button>
            </form>
            <div className="mt-4 flex flex-wrap justify-between gap-3">
                <button
                    disabled={!!state.run}
                    className={`${action} ${subtle}`}
                    onClick={() =>
                        dispatch({ type: "say", text: "为什么采用这条工艺？" })
                    }
                >
                    询问工艺依据
                </button>
                {state.processReady ? (
                    <button
                        disabled={!!state.run}
                        className={accentAction}
                        onClick={() =>
                            dispatch({ type: "say", text: "确认工艺并报价" })
                        }
                    >
                        <CheckOutlined />
                        确认工艺，生成报价
                    </button>
                ) : (
                    <button
                        disabled={!!state.run || !state.reviewed}
                        className={accentAction}
                        onClick={() =>
                            dispatch({
                                type: "say",
                                text: "请重新生成工艺草案",
                            })
                        }
                    >
                        重新生成工艺草案
                    </button>
                )}
            </div>
            <p className={`mt-4 text-[11px] leading-6 ${subtle}`}>
                演示路线与估算工时，未计算真实刀路、换刀和装夹时间；实际生产需工程师审核。
            </p>
        </section>
    );
}
function QuoteResult({ state, dispatch }: Props) {
    const [history, setHistory] = useState(false);
    const latest = state.versions.at(-1);
    if (!latest)
        return (
            <section className={`${surface} p-6`}>
                <h2 className="text-base font-semibold">报价将在这里生成</h2>
                <p className={`mt-3 text-sm leading-7 ${subtle}`}>
                    先完成特征复核，确认工艺与工时后，智能体会整理成本明细与可下载草稿。
                </p>
                <button
                    className={`${action} mt-4`}
                    onClick={() =>
                        dispatch({
                            type: "stage",
                            stage: state.processReady ? "process" : "review",
                        })
                    }
                >
                    返回待确认步骤
                </button>
            </section>
        );
    const quote = calculateQuote(latest.input);
    const previous = state.versions.at(-2);
    const oldQuote = previous ? calculateQuote(previous.input) : null;
    const fresh = currentQuote(state);
    const costs = [
        {
            label: "材料与损耗",
            value: quote.materialCost,
            color: "bg-cyan-500",
        },
        { label: "机加工", value: quote.machining, color: "bg-indigo-400" },
        { label: "准备费分摊", value: quote.setup, color: "bg-amber-400" },
        {
            label: "表面处理",
            value: latest.input.finish,
            color: "bg-emerald-500",
        },
        { label: "检验", value: quote.inspection, color: "bg-slate-400" },
    ];
    return (
        <section
            className={`${surface} p-4 md:p-5`}
            aria-label="智能体报价结果"
        >
            <div className="flex flex-wrap items-center justify-between gap-3">
                <h2 className="text-base font-semibold">
                    电机安装座 · 报价草稿{" "}
                    <span className="ml-1 text-sm text-[var(--wb-accent)]">
                        V{latest.version}
                    </span>
                </h2>
                <span
                    className={`rounded-full px-3 py-1.5 text-xs ${fresh ? "bg-emerald-500/10 text-emerald-500" : "bg-amber-500/10 text-amber-500"}`}
                >
                    {fresh ? "当前参数 · 待商务审核" : "参数已变化 · 旧版草稿"}
                </span>
            </div>
            {!fresh && (
                <p
                    role="status"
                    className="mt-4 rounded-lg bg-amber-500/5 p-3 text-xs leading-6 text-amber-500"
                >
                    <WarningOutlined className="mr-2" />
                    下方展示 V{latest.version}{" "}
                    的原始结果。当前参数尚未重新报价；工艺或复核变化时需先重新确认。
                </p>
            )}
            <div className="mt-5 grid gap-5 border-b border-[var(--ws-line)] pb-5 sm:grid-cols-2">
                <div>
                    <p className={`text-xs ${subtle}`}>建议单价 / 未税</p>
                    <p className="mt-2 text-4xl font-semibold tracking-tight tabular-nums text-[var(--wb-accent)]">
                        {money(quote.unit)}
                        <span className={`ml-2 text-xs font-normal ${subtle}`}>
                            / 件
                        </span>
                    </p>
                    <p className={`mt-3 text-xs ${subtle}`}>
                        {quote.material.name} · {latest.input.quantity} 件 ·
                        毛利 {latest.input.margin}%
                    </p>
                </div>
                <div className="sm:text-right">
                    <p className={`text-xs ${subtle}`}>批量合计 / 未税</p>
                    <p className="mt-2 text-2xl font-medium tabular-nums">
                        {money(quote.total)}
                    </p>
                    {oldQuote && (
                        <p className={`mt-3 text-xs ${subtle}`}>
                            较 V{previous!.version} 单价{" "}
                            {quote.unit - oldQuote.unit >= 0 ? "+" : "−"}
                            {money(Math.abs(quote.unit - oldQuote.unit))}
                        </p>
                    )}
                </div>
            </div>
            <h3 className="mt-5 text-sm font-medium">每件成本，逐项可查</h3>
            <div
                className="my-4 flex h-2.5 overflow-hidden rounded-full"
                aria-hidden="true"
            >
                {costs.map((item) => (
                    <span
                        key={item.label}
                        className={item.color}
                        style={{ width: `${(item.value / quote.cost) * 100}%` }}
                    />
                ))}
            </div>
            <div className="space-y-2.5">
                {costs.map((item) => (
                    <div
                        key={item.label}
                        className="flex items-center justify-between text-sm"
                    >
                        <span className={`flex items-center gap-2 ${subtle}`}>
                            <span
                                className={`size-2 rounded-sm ${item.color}`}
                            />
                            {item.label}
                        </span>
                        <span className="tabular-nums">
                            {money(item.value)}
                        </span>
                    </div>
                ))}
                <div className="flex justify-between border-t border-[var(--ws-line)] pt-3 text-sm font-medium">
                    <span>单件总成本</span>
                    <span className="tabular-nums">{money(quote.cost)}</span>
                </div>
            </div>
            <p
                className={`mt-4 rounded-lg bg-[var(--ws-inset)] p-3 text-xs leading-6 ${subtle}`}
            >
                单价 = {money(quote.cost)} ÷（1 − {latest.input.margin}%）。毛坯{" "}
                {quote.stockKg.toFixed(3)} kg，材料损耗系数 1.15；准备费 ¥
                {latest.input.setup}/批。未含税费与运费。
            </p>
            <form
                key={quoteSignature(state.input)}
                className="mt-5 rounded-lg border border-[var(--ws-line)] p-3"
                onSubmit={(event) => {
                    event.preventDefault();
                    const values = new FormData(event.currentTarget);
                    dispatch({
                        type: "parameters",
                        patch: {
                            quantity: Number(values.get("quantity")),
                            margin: Number(values.get("margin")),
                            hourlyRate: Number(values.get("rate")),
                        },
                    });
                    dispatch({ type: "say", text: "请按当前参数重新报价" });
                }}
            >
                <h3 className="text-sm font-medium">继续调整，我来重新算</h3>
                <div className="mt-3 grid grid-cols-3 gap-2">
                    {[
                        {
                            key: "quantity",
                            title: "批量 / 件",
                            value: state.input.quantity,
                            min: 1,
                            max: 100000,
                            step: 1,
                        },
                        {
                            key: "rate",
                            title: "费率 / 元·时",
                            value: state.input.hourlyRate,
                            min: 0,
                            max: 100000,
                            step: 0.1,
                        },
                        {
                            key: "margin",
                            title: "毛利率 / %",
                            value: state.input.margin,
                            min: 0,
                            max: 94.9,
                            step: 0.1,
                        },
                    ].map((item) => (
                        <label
                            className={`text-[11px] ${subtle}`}
                            key={item.key}
                        >
                            {item.title}
                            <input
                                aria-label={item.title}
                                name={item.key}
                                type="number"
                                required
                                defaultValue={item.value}
                                min={item.min}
                                max={item.max}
                                step={item.step}
                                disabled={!!state.run}
                                onWheel={(event) => event.currentTarget.blur()}
                                className={`${field} mt-2 !px-2`}
                            />
                        </label>
                    ))}
                </div>
                <button
                    disabled={!!state.run}
                    className={`${accentAction} mt-3 w-full`}
                >
                    应用参数并重新报价
                </button>
            </form>
            <div className="mt-4 flex flex-wrap gap-2">
                <button
                    className={action}
                    aria-expanded={history}
                    onClick={() => setHistory((value) => !value)}
                >
                    <HistoryOutlined />
                    版本记录（{state.versions.length}）
                </button>
                <button
                    className={action}
                    disabled={!fresh || !!state.run}
                    onClick={() =>
                        downloadText(
                            `JX-2048-A-报价V${latest.version}.csv`,
                            quoteCsv(latest.input),
                            "text/csv;charset=utf-8",
                        )
                    }
                >
                    <DownloadOutlined />
                    下载当前报价 CSV
                </button>
            </div>
            {history && (
                <div className="mt-4 overflow-x-auto">
                    <table className="w-full min-w-[430px] text-left text-xs">
                        <thead className={subtle}>
                            <tr>
                                {[
                                    "版本",
                                    "批量",
                                    "材料",
                                    "单价",
                                    "合计",
                                    "草稿",
                                ].map((label) => (
                                    <th
                                        key={label}
                                        className="border-b border-[var(--ws-line)] py-3 font-normal"
                                    >
                                        {label}
                                    </th>
                                ))}
                            </tr>
                        </thead>
                        <tbody>
                            {[...state.versions].reverse().map((version) => {
                                const result = calculateQuote(version.input);
                                return (
                                    <tr key={version.version}>
                                        <td className="py-3">
                                            V{version.version}
                                        </td>
                                        <td>{version.input.quantity} 件</td>
                                        <td>{version.input.material}</td>
                                        <td className="tabular-nums">
                                            {money(result.unit)}
                                        </td>
                                        <td className="tabular-nums">
                                            {money(result.total)}
                                        </td>
                                        <td>
                                            <button
                                                className="text-[var(--wb-accent)] underline"
                                                onClick={() =>
                                                    downloadText(
                                                        `JX-2048-A-历史报价V${version.version}.csv`,
                                                        quoteCsv(version.input),
                                                        "text/csv;charset=utf-8",
                                                    )
                                                }
                                            >
                                                下载 V{version.version}
                                            </button>
                                        </td>
                                    </tr>
                                );
                            })}
                        </tbody>
                    </table>
                </div>
            )}
            <p className={`mt-4 text-[11px] leading-6 ${subtle}`}>
                依据示例图纸与本次人工确认计算，仅为本地草稿，不对外发送或构成实际生产报价。
            </p>
        </section>
    );
}
export default function WorkflowPanels(props: Props) {
    return props.state.stage === "review" && props.state.analyzed ? (
        <FeatureReview {...props} />
    ) : props.state.stage === "process" ? (
        <ProcessPlan {...props} />
    ) : props.state.stage === "quote" ? (
        <QuoteResult {...props} />
    ) : null;
}
