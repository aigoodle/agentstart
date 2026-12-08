import {
    ArrowRightOutlined,
    ClockCircleOutlined,
    InboxOutlined,
    SafetyCertificateOutlined,
    ShoppingCartOutlined,
    TeamOutlined,
    WarningOutlined,
} from "@ant-design/icons";
import type { ErpView } from "../types";
import {
    inventory,
    purchaseOrders,
    salesOrders,
    suppliers,
} from "../services/demo-data";
import { available, lowStock, money } from "../services/catalog";
import { Status } from "./primitives";
import { button, muted, panel } from "./styles";

export default function Overview({
    onNavigate,
    onAsk,
}: {
    onNavigate(view: ErpView): void;
    onAsk(question: string): void;
}) {
    const risky = salesOrders.filter((order) => order.risk);
    const openSales = salesOrders.filter((order) => order.status !== "已完成");
    const overdue = purchaseOrders.filter(
        (order) => order.status === "逾期未到",
    );
    const stats = [
        {
            label: "待履约销售订单",
            value: openSales.length,
            suffix: "笔",
            detail: `${risky.length} 笔存在缺料风险`,
            icon: <ShoppingCartOutlined />,
            view: "sales" as const,
        },
        {
            label: "库存预警",
            value: lowStock.length,
            suffix: "项",
            detail: `已检查 ${inventory.length} 项商品`,
            icon: <InboxOutlined />,
            view: "inventory" as const,
        },
        {
            label: "采购待到货",
            value: purchaseOrders.filter((order) => order.status !== "待审核")
                .length,
            suffix: "笔",
            detail: `${overdue.length} 笔已超过预计到货日`,
            icon: <ClockCircleOutlined />,
            view: "purchases" as const,
        },
        {
            label: "合作供应商",
            value: suppliers.length,
            suffix: "家",
            detail: "1 家需要关注交付表现",
            icon: <TeamOutlined />,
            view: "suppliers" as const,
        },
    ];
    const bars = Array.from({ length: 7 }, (_, i) => {
        const day = 20 + i;
        return {
            day: `11.${day}`,
            value: salesOrders
                .filter((order) => order.date === `2026-11-${day}`)
                .reduce((sum, order) => sum + order.amount, 0),
        };
    });
    const total = bars.reduce((sum, bar) => sum + bar.value, 0);
    const peak = Math.max(...bars.map((bar) => bar.value), 1);
    return (
        <div className="space-y-5">
            <section className="relative overflow-hidden rounded-xl border border-amber-500/25 bg-amber-500/5 p-5">
                <div className="flex flex-wrap items-start justify-between gap-4">
                    <div className="flex min-w-0 gap-3">
                        <WarningOutlined className="mt-1 text-xl text-amber-600 dark:text-amber-300" />
                        <div>
                            <h2 className="text-base font-semibold">
                                {risky.length} 笔订单，需要先解决缺料问题
                            </h2>
                            <p
                                className={`mt-2 max-w-lg text-xs leading-6 ${muted}`}
                            >
                                伺服电机、直线导轨、接近开关的可用量不足。最早交付日为
                                11 月 28 日，先核实在途物料，再协调客户交期。
                            </p>
                        </div>
                    </div>
                    <button
                        className={`${button} border-amber-500/30 text-amber-700 dark:text-amber-300`}
                        onClick={() =>
                            onAsk("分析销售订单的交付风险，先处理缺料问题")
                        }
                    >
                        查看处理建议 <ArrowRightOutlined />
                    </button>
                </div>
                <div className="mt-4 flex flex-wrap gap-x-5 gap-y-2 border-t border-amber-500/15 pt-3 text-[10px]">
                    <span className="text-amber-700 dark:text-amber-300">
                        优先处理
                    </span>
                    <span>3 项库存预警</span>
                    <span>1 笔采购逾期</span>
                    <span className={muted}>
                        建议由采购、仓库与销售共同确认
                    </span>
                </div>
            </section>
            <div className="grid grid-cols-2 gap-3 xl:grid-cols-4">
                {stats.map((stat) => (
                    <button
                        key={stat.label}
                        className={`${panel} group p-4 text-left transition-colors hover:border-[var(--wb-accent)]`}
                        onClick={() => onNavigate(stat.view)}
                    >
                        <div
                            className={`flex items-center justify-between gap-2 text-[11px] ${muted}`}
                        >
                            <span>{stat.label}</span>
                            <span className="text-sm group-hover:text-[var(--wb-accent)]">
                                {stat.icon}
                            </span>
                        </div>
                        <div className="mt-3 flex items-baseline gap-2">
                            <strong className="text-[30px] font-medium leading-none tabular-nums">
                                {stat.value}
                            </strong>
                            <span className={`text-[11px] ${muted}`}>
                                {stat.suffix}
                            </span>
                        </div>
                        <p className={`mt-3 text-[10px] ${muted}`}>
                            {stat.detail}
                        </p>
                    </button>
                ))}
            </div>
            <section className={`${panel} overflow-hidden`}>
                <div className="flex items-center justify-between gap-2 border-b border-[var(--ws-line)] px-5 py-4">
                    <div>
                        <h2 className="text-sm font-semibold">需要你关注</h2>
                        <p className={`mt-1 text-[11px] ${muted}`}>
                            从异常出发，找到可以推进的下一步。
                        </p>
                    </div>
                    <Status tone="amber">
                        {lowStock.length + overdue.length} 项待跟进
                    </Status>
                </div>
                <div className="divide-y divide-[var(--ws-line)]">
                    {lowStock.map((item, index) => (
                        <div
                            key={item.id}
                            className="flex flex-wrap items-center justify-between gap-3 px-5 py-4"
                        >
                            <div className="flex items-start gap-3">
                                <span className="mt-0.5 grid h-7 w-7 shrink-0 place-items-center rounded-md bg-amber-500/10 text-amber-600 dark:text-amber-300">
                                    <InboxOutlined />
                                </span>
                                <div>
                                    <h3 className="text-xs font-medium">
                                        {item.name}低于安全库存
                                    </h3>
                                    <p
                                        className={`mt-1.5 text-[11px] ${muted}`}
                                    >
                                        可用{" "}
                                        <span className="text-amber-600 dark:text-amber-300">
                                            {available(item)} {item.unit}
                                        </span>{" "}
                                        / 安全库存 {item.safety} {item.unit}
                                        <span className="mx-2 opacity-40">
                                            |
                                        </span>
                                        {item.warehouse}
                                    </p>
                                </div>
                            </div>
                            <button
                                className="text-[11px] text-[var(--wb-accent)] hover:underline"
                                onClick={() =>
                                    onAsk(
                                        `分析${item.name}库存，结合在途采购给出补货建议`,
                                    )
                                }
                            >
                                {index === 0 ? "分析补货方案" : "让智能体分析"}{" "}
                                <ArrowRightOutlined />
                            </button>
                        </div>
                    ))}
                    {overdue.map((order) => (
                        <div
                            key={order.id}
                            className="flex flex-wrap items-center justify-between gap-3 px-5 py-4"
                        >
                            <div className="flex items-start gap-3">
                                <span className="mt-0.5 grid h-7 w-7 place-items-center rounded-md bg-rose-500/10 text-rose-600 dark:text-rose-300">
                                    <ClockCircleOutlined />
                                </span>
                                <div>
                                    <h3 className="text-xs font-medium">
                                        {order.supplier}的采购订单已逾期
                                    </h3>
                                    <p
                                        className={`mt-1.5 text-[11px] ${muted}`}
                                    >
                                        {order.product} · 预计 11 月 25 日到货
                                    </p>
                                </div>
                            </div>
                            <button
                                className="text-[11px] text-[var(--wb-accent)] hover:underline"
                                onClick={() =>
                                    onAsk(
                                        `跟进采购订单${order.id}，检查到货日期与销售交期`,
                                    )
                                }
                            >
                                整理催交要点 <ArrowRightOutlined />
                            </button>
                        </div>
                    ))}
                </div>
            </section>
            <div className="grid gap-5 xl:grid-cols-[1.15fr_1fr]">
                <section className={`${panel} p-5`}>
                    <div className="flex items-start justify-between">
                        <div>
                            <h2 className="text-sm font-semibold">
                                销售订单趋势
                            </h2>
                            <p className={`mt-1 text-[10px] ${muted}`}>
                                11 月 20 日至 26 日
                            </p>
                        </div>
                        <span className="text-lg font-medium tabular-nums">
                            {money(total)}
                        </span>
                    </div>
                    <div
                        className="mt-7 flex h-32 items-end gap-3"
                        role="img"
                        aria-label={`近七天销售订单金额合计 ${money(total)}`}
                    >
                        {bars.map((bar) => (
                            <div
                                key={bar.day}
                                className="flex h-full min-w-0 flex-1 flex-col justify-end gap-2 text-center"
                            >
                                <div
                                    title={`${bar.day}：${money(bar.value)}`}
                                    className="min-h-1 rounded-t-sm bg-[var(--wb-accent)]/65 transition-colors hover:bg-[var(--wb-accent)]"
                                    style={{
                                        height: `${Math.max(3, (bar.value / peak) * 100)}%`,
                                    }}
                                />
                                <span
                                    className={`whitespace-nowrap text-[9px] ${muted}`}
                                >
                                    {bar.day}
                                </span>
                            </div>
                        ))}
                    </div>
                </section>
                <section className={`${panel} p-5`}>
                    <div className="flex items-center gap-2">
                        <SafetyCertificateOutlined className="text-[var(--wb-accent)]" />
                        <h2 className="text-sm font-semibold">业务流转</h2>
                    </div>
                    <p className={`mt-2 text-[11px] ${muted}`}>
                        把进、销、存放在同一条链路里。
                    </p>
                    <div className="mt-5 space-y-1">
                        {[
                            {
                                label: "采购到货",
                                detail: "核实在途与入库",
                                view: "purchases" as const,
                            },
                            {
                                label: "库存保障",
                                detail: "检查可用量与预警",
                                view: "inventory" as const,
                            },
                            {
                                label: "销售履约",
                                detail: "协调出库与交付",
                                view: "sales" as const,
                            },
                        ].map((item, i) => (
                            <button
                                key={item.label}
                                onClick={() => onNavigate(item.view)}
                                className="flex w-full items-center gap-3 rounded-lg px-2 py-2 text-left hover:bg-[var(--ws-hover)]"
                            >
                                <span className="grid h-6 w-6 place-items-center rounded-full border border-[var(--ws-line)] text-[10px] text-[var(--wb-accent)]">
                                    {i + 1}
                                </span>
                                <span className="flex-1 text-xs">
                                    {item.label}
                                </span>
                                <span className={`text-[10px] ${muted}`}>
                                    {item.detail}
                                </span>
                                <ArrowRightOutlined
                                    className={`text-[10px] ${muted}`}
                                />
                            </button>
                        ))}
                    </div>
                </section>
            </div>
        </div>
    );
}
