import { useModuleHistory } from '../../platform/operation-history';
import { useState } from "react";
import { Modal, message } from "antd";
import {
    CheckOutlined,
    DragOutlined,
    ReloadOutlined,
    ThunderboltOutlined,
    WarningOutlined,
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
    initialOperations,
    machines,
    urgentOperation,
    operationIssues,
    scheduleOperations,
    scheduleMetrics,
    formatHour,
    horizon,
    availableHours,
} from "./model";
import type { Operation, Blackout } from "./model";
export default function ApsPage() {
    const { location } = useWorkspaceNavigation();
    const history = useModuleHistory('aps', location.path.endsWith('urgent') ? 'aps-urgent' : location.path.endsWith('capacity') ? 'aps-capacity' : 'aps');
    const saved = history.restored?.snapshot;
    const initial = location.path.endsWith("urgent")
        ? [...initialOperations, urgentOperation]
        : initialOperations;
    const [operations, setOperations] = useState<Operation[]>(() => {
        if (!Array.isArray(saved?.operations) || saved.operations.length > 100) return initial;
        const known = [...initialOperations, urgentOperation];
        const restored = saved.operations.map(raw => {
            if (!raw || typeof raw !== 'object') return null;
            const base = known.find(item => item.id === raw.id);
            return base && typeof raw.start === 'number' && Number.isFinite(raw.start) && raw.start >= 0 && raw.start <= horizon && base.eligible.includes(raw.resource)
                ? { ...base, start: raw.start, resource: raw.resource } : null;
        });
        return restored.length && restored.every((item): item is Operation => !!item) && new Set(restored.map(item => item.id)).size === restored.length ? restored : initial;
    });
    const [strategy, setStrategy] = useState<"due" | "short">(saved?.strategy === "short" ? "short" : "due");
    const [stopped, setStopped] = useState(typeof saved?.stopped === "boolean" ? saved.stopped : location.path.endsWith("capacity"));
    const [selected, setSelected] = useState<Operation | null>(null);
    const [edit, setEdit] = useState<Operation | null>(null);
    const [confirmed, setConfirmed] = useState(false);
    const [notice, holder] = message.useMessage();
    const blackouts: Blackout[] = stopped
        ? [{ resource: "CNC-02", start: 4, end: 8 }]
        : [];
    const metrics = scheduleMetrics(operations, blackouts);
    const baseline = scheduleMetrics(initial, blackouts);
    const nextOps = edit
        ? operations.map((item) => (item.id === edit.id ? edit : item))
        : operations;
    const issues = edit
        ? [
              ...operationIssues(edit, nextOps, blackouts),
              ...nextOps
                  .filter(
                      (item) =>
                          item.previous === edit.id &&
                          item.start < edit.start + edit.duration,
                  )
                  .map((item) => `后续工序 ${item.id} 早于本工序完成时间`),
          ]
        : [];
    const openEditor = (item: Operation) => {
        setSelected(item);
        setEdit({ ...item });
    };
    const optimize = () => {
        const recordId = history.start({ title: 'APS 排产试算', input: `排产策略：${strategy === 'due' ? '交期优先' : '短工序优先'}\n工序数：${operations.length}\n设备停机：${stopped ? 'CNC-02 第4–8小时' : '无'}`, snapshot: { operations, strategy, stopped }, resumable: true });
        try {
            const next = scheduleOperations(operations, strategy, blackouts);
            setOperations(next);
            history.complete(recordId, `本地试算完成，未下发生产系统。\n${JSON.stringify(scheduleMetrics(next, blackouts), null, 2)}`, { operations: next, strategy, stopped });
            setConfirmed(false);
            void notice.success("本地排产试算完成，请检查交期与约束。");
        } catch (error) {
            history.fail(recordId, (error as Error).message);
            void notice.error((error as Error).message);
        }
    };
    return (
        <div className="business-page business-page-aps">
            {holder}
            <DemoHeading
                category="制造运营 / APS"
                title={location.path.endsWith("urgent") ? "急单插单推演" : location.path.endsWith("capacity") ? "设备产能负荷" : "APS 智能排产"}
                description="2026 年 11 月 26 日 · 当班 08:00–20:00 · 演示数据"
                actions={
                    <button
                        className={action}
                        onClick={() => {
                            setOperations(initialOperations);
                            setStopped(false);
                            setConfirmed(false);
                        }}
                    >
                        <ReloadOutlined />
                        恢复基线
                    </button>
                }
            />
            <div className="mb-5 grid grid-cols-2 gap-3 xl:grid-cols-4">
                {[
                    {
                        label: "待排工序",
                        value: `${operations.length} 道`,
                        detail: "4 台设备 / 单班 12 小时",
                    },
                    {
                        label: "约束冲突工序",
                        value: `${metrics.conflicts} 道`,
                        detail: `基线 ${baseline.conflicts} 道，重叠工序分别计数`,
                    },
                    {
                        label: "晚于目标交期",
                        value: `${metrics.late} 道`,
                        detail: `基线 ${baseline.late} 道`,
                    },
                    {
                        label: "平均产能占用",
                        value: `${metrics.load}%`,
                        detail: "已扣除停机，不含换型与休息",
                    },
                ].map((item) => (
                    <div className={`${surface} p-4`} key={item.label}>
                        <p className={`text-[11px] ${subtle}`}>{item.label}</p>
                        <p className="mt-2 text-2xl tabular-nums">
                            {item.value}
                        </p>
                        <p className={`mt-2 text-[10px] ${subtle}`}>
                            {item.detail}
                        </p>
                    </div>
                ))}
            </div>
            <section className={`${surface} overflow-hidden`}>
                <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--ws-line)] p-4">
                    <div>
                        <h2 className="text-sm font-semibold">资源甘特图</h2>
                        <p className={`mt-1 text-[10px] ${subtle}`}>
                            <DragOutlined />{" "}
                            拖动工序到目标位置，或点击后精确修改设备与开始时间。
                        </p>
                    </div>
                    <div className="flex flex-wrap items-center gap-2">
                        <select
                            aria-label="排产策略"
                            className={field}
                            style={{ width: "auto" }}
                            value={strategy}
                            onChange={(event) =>
                                setStrategy(
                                    event.target.value as "due" | "short",
                                )
                            }
                        >
                            <option value="due">交期优先</option>
                            <option value="short">短工序优先</option>
                        </select>
                        <button
                            className={action}
                            onClick={() => {
                                if (
                                    !operations.some(
                                        (item) =>
                                            item.id === urgentOperation.id,
                                    )
                                ) {
                                    setOperations([
                                        ...operations,
                                        urgentOperation,
                                    ]);
                                    setConfirmed(false);
                                }
                            }}
                            disabled={operations.some(
                                (item) => item.id === urgentOperation.id,
                            )}
                        >
                            加入急单
                        </button>
                        <button className={accentAction} onClick={optimize}>
                            <ThunderboltOutlined />
                            重新试算
                        </button>
                    </div>
                </div>
                <div className="overflow-x-auto">
                    <div className="min-w-[850px]">
                        <div className="grid grid-cols-[170px_1fr] border-b border-[var(--ws-line)] bg-[var(--ws-inset)]">
                            <span className={`p-3 text-xs ${subtle}`}>
                                设备 / 资源
                            </span>
                            <div className="grid grid-cols-12">
                                {Array.from({ length: 12 }, (_, i) => (
                                    <span
                                        className={`border-l border-[var(--ws-line)] py-3 pl-1 text-[10px] ${subtle}`}
                                        key={i}
                                    >
                                        {formatHour(i)}
                                    </span>
                                ))}
                            </div>
                        </div>
                        {machines.map((machine) => (
                            <div
                                key={machine.id}
                                className="grid grid-cols-[170px_1fr] border-b border-[var(--ws-line)] last:border-b-0"
                            >
                                <div className="p-4">
                                    <p className="text-xs font-medium">
                                        {machine.id}
                                    </p>
                                    <p className={`mt-1 text-[10px] ${subtle}`}>
                                        {machine.name}
                                    </p>
                                </div>
                                <div
                                    className="relative min-h-24 overflow-hidden"
                                    onDragOver={(event) =>
                                        event.preventDefault()
                                    }
                                    onDrop={(event) => {
                                        event.preventDefault();
                                        const item = operations.find(
                                            (op) =>
                                                op.id ===
                                                event.dataTransfer.getData(
                                                    "text/plain",
                                                ),
                                        );
                                        if (item) {
                                            const bounds =
                                                event.currentTarget.getBoundingClientRect();
                                            const start = Math.max(
                                                0,
                                                Math.min(
                                                    horizon - item.duration,
                                                    Math.round(
                                                        ((event.clientX -
                                                            bounds.left) /
                                                            bounds.width) *
                                                            horizon *
                                                            2,
                                                    ) / 2,
                                                ),
                                            );
                                            openEditor({
                                                ...item,
                                                resource: machine.id,
                                                start,
                                            });
                                        }
                                    }}
                                >
                                    <div className="pointer-events-none absolute inset-0 grid grid-cols-12">
                                        {Array.from({ length: 12 }, (_, i) => (
                                            <span
                                                key={i}
                                                className="border-l border-[var(--ws-line)]"
                                            />
                                        ))}
                                    </div>
                                    {blackouts
                                        .filter(
                                            (item) =>
                                                item.resource === machine.id,
                                        )
                                        .map((item) => (
                                            <div
                                                key={item.resource}
                                                className="absolute inset-y-0 bg-rose-500/15 text-center text-[10px] text-rose-500"
                                                style={{
                                                    left: `${(item.start / horizon) * 100}%`,
                                                    width: `${((item.end - item.start) / horizon) * 100}%`,
                                                }}
                                            >
                                                停机窗口
                                            </div>
                                        ))}
                                    {operations
                                        .filter(
                                            (item) =>
                                                item.resource === machine.id,
                                        )
                                        .map((item, i) => {
                                            const invalid =
                                                operationIssues(
                                                    item,
                                                    operations,
                                                    blackouts,
                                                ).length > 0;
                                            return (
                                                <button
                                                    key={item.id}
                                                    draggable
                                                    onDragStart={(event) =>
                                                        event.dataTransfer.setData(
                                                            "text/plain",
                                                            item.id,
                                                        )
                                                    }
                                                    onClick={() =>
                                                        openEditor(item)
                                                    }
                                                    aria-label={`调整工序 ${item.id}`}
                                                    className={`absolute min-w-12 cursor-grab overflow-hidden rounded-md border px-2 py-2 text-left text-[10px] shadow-sm focus-visible:outline-2 focus-visible:outline-white ${invalid ? "border-rose-400/70 bg-rose-500/20 text-rose-700 dark:text-rose-200" : item.id === "OP-URGENT" ? "border-amber-500/60 bg-amber-500/20 text-amber-700 dark:text-amber-200" : i % 2 ? "border-violet-400/50 bg-violet-500/20 text-violet-700 dark:text-violet-200" : "border-cyan-400/50 bg-cyan-500/20 text-cyan-700 dark:text-cyan-200"}`}
                                                    style={{
                                                        left: `${(item.start / horizon) * 100}%`,
                                                        width: `${(item.duration / horizon) * 100}%`,
                                                        top: i % 2 ? 48 : 8,
                                                    }}
                                                >
                                                    <span className="block truncate font-medium">
                                                        {item.order}
                                                    </span>
                                                    <span className="mt-0.5 block truncate opacity-80">
                                                        {item.part}
                                                    </span>
                                                </button>
                                            );
                                        })}
                                </div>
                            </div>
                        ))}
                    </div>
                </div>
                <div className="flex flex-wrap items-center justify-between gap-3 border-t border-[var(--ws-line)] p-4">
                    <label className="flex items-center gap-2 text-xs">
                        <input
                            type="checkbox"
                            checked={stopped}
                            onChange={(event) => {
                                setStopped(event.target.checked);
                                setConfirmed(false);
                            }}
                        />
                        模拟 CNC-02 在 12:00–16:00 停机
                    </label>
                    <div className={`flex gap-4 text-[10px] ${subtle}`}>
                        <span className="text-cyan-500">● 正常工序</span>
                        <span className="text-rose-500">● 约束冲突</span>
                        <span className="text-amber-500">● 急单</span>
                    </div>
                </div>
            </section>
            <div className="mt-5 grid gap-5 lg:grid-cols-[1fr_340px]">
                <section className={`${surface} p-5`}>
                    <h2 className="text-sm font-semibold">设备负荷</h2>
                    <div className="mt-4 grid gap-4 sm:grid-cols-2">
                        {machines.map((machine) => {
                            const load = operations
                                .filter((op) => op.resource === machine.id)
                                .reduce((sum, op) => sum + op.duration, 0);
                            return (
                                <div key={machine.id}>
                                    <div className="flex justify-between text-[11px]">
                                        <span>{machine.id}</span>
                                        <span className={subtle}>
                                            {load} /{" "}
                                            {availableHours(
                                                machine.id,
                                                blackouts,
                                            )}{" "}
                                            小时
                                        </span>
                                    </div>
                                    <div className="mt-2 h-2 overflow-hidden rounded-full bg-[var(--ws-inset)]">
                                        <div
                                            className="h-full rounded-full bg-[var(--wb-accent)]"
                                            style={{
                                                width: `${Math.min(100, (load / Math.max(availableHours(machine.id, blackouts), 1)) * 100)}%`,
                                            }}
                                        />
                                    </div>
                                </div>
                            );
                        })}
                    </div>
                </section>
                <section className={`${surface} p-5`}>
                    <h2 className="text-sm font-semibold">
                        <ThunderboltOutlined className="mr-2 text-[var(--wb-accent)]" />
                        排产建议
                    </h2>
                    <p className={`mt-3 text-xs leading-6 ${subtle}`}>
                        {metrics.conflicts
                            ? "当前存在设备重叠或工序约束冲突，建议重新试算或手动调整红色工序。"
                            : metrics.late
                              ? "资源约束已满足，仍有工序超过目标交期。可以比较另一种策略或协调交期。"
                              : "当前演示方案满足设备与前置工序约束，且未发现超期工序。"}
                    </p>
                    <button
                        className={`${accentAction} mt-4 w-full`}
                        disabled={metrics.conflicts > 0}
                        onClick={() => { setConfirmed(true); history.record('确认排产方案', '确认当前本地排产方案', '方案已在本地确认，未下发 MES 或设备。', { operations, strategy, stopped }, true); }}
                    >
                        <CheckOutlined />
                        {confirmed ? "本地方案已确认" : "确认演示方案"}
                    </button>
                    <p className={`mt-2 text-[10px] ${subtle}`}>
                        仅本地确认，不下发至 MES 或设备。
                    </p>
                </section>
            </div>
            <p className={`mt-5 text-[10px] leading-5 ${subtle}`}>
                有限产能启发式演示，包含设备能力、物料就绪、前置工序与停机约束；不包含完整换型、班次日历及生产优化求解。
            </p>
            <Modal
                open={!!selected}
                onCancel={() => setSelected(null)}
                title={selected ? `调整工序 ${selected.id}` : "调整工序"}
                okText="应用调整"
                cancelText="取消"
                okButtonProps={{ disabled: !!issues.length }}
                onOk={() => {
                    if (edit && !issues.length) {
                        history.record('调整工序 ' + edit.id, `设备：${edit.resource}\n开始时间：${edit.start}`, '工序调整已保存到本地演示方案。', { operations: nextOps, strategy, stopped }, true);
                        setOperations(nextOps);
                        setSelected(null);
                        setConfirmed(false);
                    }
                }}
            >
                {edit && (
                    <div className="space-y-4 py-3">
                        <p className="text-sm">
                            {edit.part} · {edit.quantity} 件
                        </p>
                        <label className="block text-xs">
                            设备
                            <select
                                className={`${field} mt-2`}
                                value={edit.resource}
                                onChange={(event) =>
                                    setEdit({
                                        ...edit,
                                        resource: event.target.value,
                                    })
                                }
                            >
                                {machines.map((machine) => (
                                    <option key={machine.id}>
                                        {machine.id}
                                    </option>
                                ))}
                            </select>
                        </label>
                        <label className="block text-xs">
                            开始时间（距 08:00 的小时数）
                            <input
                                className={`${field} mt-2`}
                                aria-label="工序开始小时"
                                type="number"
                                onWheel={(event) => event.currentTarget.blur()}
                                min={0}
                                max={12}
                                step={0.5}
                                value={edit.start}
                                onChange={(event) =>
                                    setEdit({
                                        ...edit,
                                        start: Number(event.target.value),
                                    })
                                }
                            />
                        </label>
                        <p className={`text-xs ${subtle}`}>
                            {formatHour(edit.start)}–
                            {formatHour(edit.start + edit.duration)}
                            ，目标完成时间 {formatHour(edit.due)}
                        </p>
                        {issues.length > 0 && (
                            <div
                                role="alert"
                                className="rounded-lg bg-rose-500/10 p-3 text-xs leading-6 text-rose-600 dark:text-rose-300"
                            >
                                <WarningOutlined className="mr-2" />
                                {issues.join("；")}
                            </div>
                        )}
                    </div>
                )}
            </Modal>
        </div>
    );
}
