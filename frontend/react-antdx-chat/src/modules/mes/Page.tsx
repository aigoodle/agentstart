import { useModuleHistory } from '../../platform/operation-history';
import { useState } from "react";
import { Drawer, Modal, message } from "antd";
import {
    CheckOutlined,
    PlayCircleOutlined,
    ThunderboltOutlined,
} from "@ant-design/icons";
import { useWorkspaceNavigation } from "../../platform/navigation";
import DemoHeading from "../../platform/ui/DemoHeading";
import {
    action,
    accentAction,
    field,
    subtle,
    surface,
} from "../../platform/ui/demo-styles";
import {
    workOrders,
    applyReport,
    inspectionFeatures,
    inspectDimensions,
} from "./model";
import type { WorkOrder } from "./model";
export default function MesPage() {
    const { location, navigate } = useWorkspaceNavigation();
    const history = useModuleHistory('mes', location.path.endsWith('quality') ? 'mes-quality' : location.path.endsWith('orders') ? 'mes-orders' : 'mes');
    const quality = location.path.endsWith("quality");
    const [orders, setOrders] = useState(workOrders);
    const [query, setQuery] = useState("");
    const [status, setStatus] = useState("全部");
    const [report, setReport] = useState<WorkOrder | null>(null);
    const [good, setGood] = useState(1);
    const [rejected, setRejected] = useState(0);
    const [process, setProcess] = useState<WorkOrder | null>(null);
    const [executionLog, setHistory] = useState<string[]>([]);
    const [measurements, setMeasurements] = useState([8.01, 64.02, 0.02]);
    const [inspection, setInspection] = useState(false);
    const [notice, holder] = message.useMessage();
    const filtered = orders.filter(
        (order) =>
            (status === "全部" || order.state === status) &&
            `${order.id} ${order.part} ${order.resource}`
                .toLowerCase()
                .includes(query.trim().toLowerCase()),
    );
    const complete = orders.filter((order) => order.state === "已完成").length;
    const total = orders.reduce(
        (sum, order) => sum + order.good + order.rejected,
        0,
    );
    const planned = orders.reduce((sum, order) => sum + order.planned, 0);
    const results = inspectDimensions(measurements);
    const submitReport = () => {
        if (!report) return;
        const recordId = history.start({ title: '生产报工 · ' + report.id, input: `工单：${report.id}\n本次合格：${good}\n本次不良：${rejected}` });
        try {
            const next = applyReport(report, good, rejected);
            history.complete(recordId, `本地报工成功。\n累计合格：${next.good}\n累计不良：${next.rejected}\n状态：${next.state}\n未提交真实 MES。`, { order: next });
            setOrders((current) =>
                current.map((order) => (order.id === next.id ? next : order)),
            );
            setHistory((current) => [
                `${report.id} 本地报工：合格 ${good}，不合格 ${rejected}`,
                ...current,
            ]);
            setReport(null);
            void notice.success("演示报工已记录，未提交至真实 MES。");
        } catch (error) {
            history.fail(recordId, (error as Error).message);
            void notice.error((error as Error).message);
        }
    };
    return (
        <div className="business-page business-page-mes">
            {holder}
            <DemoHeading
                category="制造运营 / MES"
                title={
                    quality
                        ? "首件质量检验"
                        : location.path.endsWith("orders") ? "工单执行与报工" : "MES 生产驾驶舱"
                }
                description="制造一车间 · 2026 年 11 月 26 日 · 本地执行演示"
                actions={
                    <button className={action} onClick={() => navigate("aps")}>
                        <ThunderboltOutlined />
                        打开 APS 排产
                    </button>
                }
            />
            <div className="business-section-tabs mb-5 flex flex-wrap gap-2" role="group" aria-label="MES 功能">
                {[
                    { id: "mes", label: "生产驾驶舱" },
                    { id: "mes-orders", label: "工单与报工" },
                    { id: "mes-quality", label: "首件检验" },
                ].map((item) => (
                    <button
                        className={action}
                        aria-pressed={location.path === (item.id === "mes" ? "/mes" : item.id === "mes-orders" ? "/mes/orders" : "/mes/quality")}
                        key={item.id}
                        onClick={() => navigate(item.id)}
                    >
                        {item.label}
                    </button>
                ))}
            </div>
            {quality ? (
                <div className="grid gap-5 lg:grid-cols-[1fr_340px]">
                    <section className={`${surface} p-5`}>
                        <h2 className="text-base font-semibold">
                            电机安装座 · 首件尺寸记录
                        </h2>
                        <p className={`mt-2 text-xs ${subtle}`}>
                            MO-2611-018 / 图号 JX-2048-A / 单位 mm
                        </p>
                        <div className="mt-6 space-y-5">
                            {inspectionFeatures.map((feature, i) => (
                                <label
                                    className="grid grid-cols-[1fr_110px] items-center gap-4"
                                    key={feature.name}
                                >
                                    <span>
                                        <span className="block text-sm">
                                            {feature.name}
                                        </span>
                                        <span
                                            className={`mt-1 block text-[11px] ${subtle}`}
                                        >
                                            {feature.oneSided
                                                ? `0–${feature.tolerance}`
                                                : `${feature.nominal} ± ${feature.tolerance}`}{" "}
                                            mm
                                        </span>
                                    </span>
                                    <input
                                        className={field}
                                        type="number"
                                        onWheel={(event) =>
                                            event.currentTarget.blur()
                                        }
                                        step={0.001}
                                        aria-label={feature.name}
                                        value={measurements[i]}
                                        onChange={(event) => {
                                            setMeasurements((current) =>
                                                current.map((value, j) =>
                                                    i === j
                                                        ? Number(
                                                              event.target
                                                                  .value,
                                                          )
                                                        : value,
                                                ),
                                            );
                                            setInspection(false);
                                        }}
                                    />
                                </label>
                            ))}
                        </div>
                        <button
                            className={`${accentAction} mt-6`}
                            onClick={() => { setInspection(true); history.record('首件质量检验', `测量值：${measurements.join(' / ')}`, JSON.stringify(results, null, 2), { measurements, results }); }}
                        >
                            <CheckOutlined />
                            计算检验结果
                        </button>
                        {inspection && (
                            <div className="mt-6 space-y-2" aria-live="polite">
                                {results.map((result) => (
                                    <p
                                        key={result.name}
                                        className={`rounded-lg px-4 py-3 text-xs ${result.passed ? "bg-emerald-500/10 text-emerald-600 dark:text-emerald-300" : "bg-rose-500/10 text-rose-600 dark:text-rose-300"}`}
                                    >
                                        {result.name}：{result.value} mm ·{" "}
                                        {result.passed ? "合格" : "超出公差"}
                                    </p>
                                ))}
                            </div>
                        )}
                    </section>
                    <section className={`${surface} p-5`}>
                        <h2 className="text-sm font-semibold">
                            质量智能体建议
                        </h2>
                        <p className={`mt-3 text-xs leading-7 ${subtle}`}>
                            {inspection
                                ? results.every((result) => result.passed)
                                    ? "三项尺寸均在演示公差范围内。真实放行还需核对量具校准、抽样方案与检验权限。"
                                    : "发现超差项。建议暂停该首件放行，核对刀补与装夹基准，并重新测量。"
                                : "输入测量值后计算结果。对偏差进行明确判断，比一段泛化的分析更有用。"}
                        </p>
                        <p
                            className={`mt-5 border-t border-[var(--ws-line)] pt-4 text-[10px] leading-6 ${subtle}`}
                        >
                            仅演示尺寸判定，不构成真实检验放行。
                        </p>
                    </section>
                </div>
            ) : (
                <>
                    <div className="mb-5 grid grid-cols-2 gap-3 xl:grid-cols-4">
                        {[
                            { label: "当班工单", value: `${orders.length} 笔` },
                            { label: "已完工", value: `${complete} 笔` },
                            {
                                label: "生产进度",
                                value: `${Math.round((total / planned) * 100)}%`,
                            },
                            {
                                label: "已报工数量",
                                value: `${total} / ${planned}`,
                            },
                        ].map((item) => (
                            <div key={item.label} className={`${surface} p-4`}>
                                <p className={`text-[11px] ${subtle}`}>
                                    {item.label}
                                </p>
                                <p className="mt-3 text-2xl tabular-nums">
                                    {item.value}
                                </p>
                            </div>
                        ))}
                    </div>
                    <div className="grid gap-5 xl:grid-cols-[1fr_290px]">
                        <section
                            className={`${surface} min-w-0 overflow-hidden`}
                        >
                            <div className="flex flex-wrap items-center justify-between gap-3 p-4">
                                <h2 className="text-sm font-semibold">
                                    车间工单
                                </h2>
                                <div className="flex flex-wrap gap-2">
                                    <input
                                        aria-label="搜索生产工单"
                                        className={field}
                                        style={{ width: 210 }}
                                        placeholder="搜索工单、零件或设备"
                                        value={query}
                                        onChange={(event) =>
                                            setQuery(event.target.value)
                                        }
                                    />
                                    <select
                                        aria-label="工单状态"
                                        className={field}
                                        style={{ width: 100 }}
                                        value={status}
                                        onChange={(event) =>
                                            setStatus(event.target.value)
                                        }
                                    >
                                        {[
                                            "全部",
                                            "待开工",
                                            "生产中",
                                            "已完成",
                                        ].map((item) => (
                                            <option key={item}>{item}</option>
                                        ))}
                                    </select>
                                </div>
                            </div>
                            <div className="overflow-x-auto">
                                <table className="w-full min-w-[650px] text-left text-xs">
                                    <thead
                                        className={`border-y border-[var(--ws-line)] bg-[var(--ws-inset)] text-[10px] ${subtle}`}
                                    >
                                        <tr>
                                            {[
                                                "工单 / 零件",
                                                "设备",
                                                "报工进度",
                                                "目标完成",
                                                "状态",
                                                "操作",
                                            ].map((label) => (
                                                <th
                                                    className="px-4 py-3 font-normal"
                                                    key={label}
                                                >
                                                    {label}
                                                </th>
                                            ))}
                                        </tr>
                                    </thead>
                                    <tbody>
                                        {filtered.map((order) => (
                                            <tr
                                                className="border-b border-[var(--ws-line)] last:border-0"
                                                key={order.id}
                                            >
                                                <td className="px-4 py-4">
                                                    <button
                                                        className="text-left hover:text-[var(--wb-accent)]"
                                                        onClick={() =>
                                                            setProcess(order)
                                                        }
                                                    >
                                                        {order.part}
                                                        <span
                                                            className={`mt-1 block text-[10px] ${subtle}`}
                                                        >
                                                            {order.id}
                                                        </span>
                                                    </button>
                                                </td>
                                                <td className="px-4">
                                                    {order.resource}
                                                </td>
                                                <td className="min-w-32 px-4">
                                                    <span className="tabular-nums">
                                                        {order.good +
                                                            order.rejected}{" "}
                                                        / {order.planned}
                                                    </span>
                                                    <div className="mt-2 h-1.5 rounded-full bg-[var(--ws-inset)]">
                                                        <div
                                                            className="h-full rounded-full bg-[var(--wb-accent)]"
                                                            style={{
                                                                width: `${((order.good + order.rejected) / order.planned) * 100}%`,
                                                            }}
                                                        />
                                                    </div>
                                                </td>
                                                <td className="whitespace-nowrap px-4">
                                                    {order.due}
                                                </td>
                                                <td className="whitespace-nowrap px-4 text-[var(--wb-accent)]">
                                                    {order.state}
                                                </td>
                                                <td className="whitespace-nowrap px-4">
                                                    {order.state ===
                                                    "待开工" ? (
                                                        <button
                                                            className="text-[var(--wb-accent)]"
                                                            onClick={() => {
                                                                setOrders(
                                                                    (current) =>
                                                                        current.map(
                                                                            (
                                                                                item,
                                                                            ) =>
                                                                                item.id ===
                                                                                order.id
                                                                                    ? {
                                                                                          ...item,
                                                                                          state: "生产中",
                                                                                      }
                                                                                    : item,
                                                                        ),
                                                                );
                                                                history.record('工单开工 · ' + order.id, '开工工单：' + order.id, '已在本地模拟开工，未下发真实 MES。', { orderId: order.id });
                                                                setHistory(
                                                                    (
                                                                        current,
                                                                    ) => [
                                                                        `${order.id} 已在本地模拟开工`,
                                                                        ...current,
                                                                    ],
                                                                );
                                                            }}
                                                        >
                                                            <PlayCircleOutlined />{" "}
                                                            开工
                                                        </button>
                                                    ) : (
                                                        <button
                                                            disabled={
                                                                order.state ===
                                                                "已完成"
                                                            }
                                                            className="text-[var(--wb-accent)] disabled:opacity-30"
                                                            onClick={() => {
                                                                setReport(
                                                                    order,
                                                                );
                                                                setGood(1);
                                                                setRejected(0);
                                                            }}
                                                        >
                                                            报工
                                                        </button>
                                                    )}
                                                </td>
                                            </tr>
                                        ))}
                                    </tbody>
                                </table>
                                {!filtered.length && (
                                    <p
                                        className={`p-8 text-center text-xs ${subtle}`}
                                    >
                                        没有匹配的工单，请调整筛选。
                                    </p>
                                )}
                            </div>
                        </section>
                        <section className={`${surface} p-5`}>
                            <h2 className="text-sm font-semibold">现场跟进</h2>
                            <p className={`mt-3 text-xs leading-7 ${subtle}`}>
                                演示基线中的 CNC-01 存在计划工序重叠，建议先在
                                APS 中核对资源冲突，再向现场确认执行顺序。
                            </p>
                            <button
                                className={`${action} mt-4 w-full`}
                                onClick={() => navigate("aps")}
                            >
                                查看资源甘特图
                            </button>
                            <h3 className="mt-6 border-t border-[var(--ws-line)] pt-4 text-xs">
                                本地执行记录
                            </h3>
                            <div className="mt-3 space-y-3" aria-live="polite">
                                {executionLog.length ? (
                                    executionLog.map((item, i) => (
                                        <p
                                            className={`text-[11px] leading-6 ${subtle}`}
                                            key={`${i}-${item}`}
                                        >
                                            {item}
                                        </p>
                                    ))
                                ) : (
                                    <p
                                        className={`text-[11px] leading-6 ${subtle}`}
                                    >
                                        开工或报工后，记录会出现在这里。
                                    </p>
                                )}
                            </div>
                        </section>
                    </div>
                </>
            )}
            <p className={`mt-5 text-[10px] leading-6 ${subtle}`}>
                演示记录仅存在当前页面会话中，不写入 MES，也不控制实际设备。
            </p>
            <Modal
                open={!!report}
                onCancel={() => setReport(null)}
                title={`演示报工 ${report?.id || ""}`}
                okText="记录本次报工"
                cancelText="取消"
                onOk={submitReport}
            >
                {report && (
                    <div className="space-y-4 py-3">
                        <p className={`text-xs ${subtle}`}>
                            剩余可报工数量：
                            {report.planned - report.good - report.rejected}
                        </p>
                        <label className="block text-xs">
                            合格数量
                            <input
                                className={`${field} mt-2`}
                                aria-label="合格报工数量"
                                type="number"
                                onWheel={(event) => event.currentTarget.blur()}
                                min={0}
                                step={1}
                                value={good}
                                onChange={(event) =>
                                    setGood(Number(event.target.value))
                                }
                            />
                        </label>
                        <label className="block text-xs">
                            不合格数量
                            <input
                                className={`${field} mt-2`}
                                aria-label="不合格报工数量"
                                type="number"
                                onWheel={(event) => event.currentTarget.blur()}
                                min={0}
                                step={1}
                                value={rejected}
                                onChange={(event) =>
                                    setRejected(Number(event.target.value))
                                }
                            />
                        </label>
                    </div>
                )}
            </Modal>
            <Drawer
                open={!!process}
                onClose={() => setProcess(null)}
                title="演示工艺卡"
                size={440}
            >
                {process && (
                    <>
                        <h2 className="text-lg">{process.part}</h2>
                        <p className={`mt-2 text-xs ${subtle}`}>
                            {process.id} / {process.resource}
                        </p>
                        <ol className="mt-6 space-y-5">
                            {[
                                "核对物料与图纸版本",
                                "装夹并检查基准",
                                "执行示例加工工序",
                                "首件检验与过程测量",
                                "报工与转序确认",
                            ].map((item, i) => (
                                <li key={item} className="flex gap-3 text-sm">
                                    <span className="text-[var(--wb-accent)]">
                                        {i + 1}
                                    </span>
                                    {item}
                                </li>
                            ))}
                        </ol>
                        <p className={`mt-6 text-xs leading-6 ${subtle}`}>
                            本工艺卡为交互样例，不提供实际设备加工参数。
                        </p>
                    </>
                )}
            </Drawer>
        </div>
    );
}
