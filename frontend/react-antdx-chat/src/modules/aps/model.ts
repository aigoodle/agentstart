export interface Machine {
    id: string;
    name: string;
    type: string;
}
export interface Operation {
    id: string;
    order: string;
    part: string;
    quantity: number;
    resource: string;
    start: number;
    duration: number;
    due: number;
    release: number;
    eligible: string[];
    previous?: string;
}
export interface Blackout {
    resource: string;
    start: number;
    end: number;
}
export const horizon = 12;
export const machines: Machine[] = [
    { id: "CNC-01", name: "立式加工中心 01", type: "CNC" },
    { id: "CNC-02", name: "立式加工中心 02", type: "CNC" },
    { id: "LASER-01", name: "激光切割机", type: "下料" },
    { id: "QC-01", name: "三坐标检测", type: "检验" },
];
export const initialOperations: Operation[] = [
    {
        id: "OP-101",
        order: "MO-2611-018",
        part: "电机安装座 · 精铣",
        quantity: 80,
        resource: "CNC-01",
        start: 0,
        duration: 3,
        due: 6,
        release: 0,
        eligible: ["CNC-01", "CNC-02"],
    },
    {
        id: "OP-102",
        order: "MO-2611-021",
        part: "传动连接板 · 钻孔",
        quantity: 120,
        resource: "CNC-01",
        start: 2.5,
        duration: 3,
        due: 8,
        release: 0,
        eligible: ["CNC-01", "CNC-02"],
    },
    {
        id: "OP-103",
        order: "MO-2611-024",
        part: "精密阀体 · 粗铣",
        quantity: 60,
        resource: "CNC-02",
        start: 1,
        duration: 4,
        due: 6,
        release: 1,
        eligible: ["CNC-01", "CNC-02"],
    },
    {
        id: "OP-104",
        order: "MO-2611-026",
        part: "机箱面板 · 下料",
        quantity: 200,
        resource: "LASER-01",
        start: 0,
        duration: 2,
        due: 4,
        release: 0,
        eligible: ["LASER-01"],
    },
    {
        id: "OP-105",
        order: "MO-2611-026",
        part: "机箱面板 · 检测",
        quantity: 200,
        resource: "QC-01",
        start: 2,
        duration: 1,
        due: 4,
        release: 0,
        eligible: ["QC-01"],
        previous: "OP-104",
    },
    {
        id: "OP-106",
        order: "MO-2611-028",
        part: "定位夹具 · 精铣",
        quantity: 40,
        resource: "CNC-02",
        start: 6,
        duration: 3,
        due: 10,
        release: 3,
        eligible: ["CNC-01", "CNC-02"],
    },
    {
        id: "OP-107",
        order: "MO-2611-018",
        part: "安装座 · 终检",
        quantity: 80,
        resource: "QC-01",
        start: 7,
        duration: 2,
        due: 8,
        release: 0,
        eligible: ["QC-01"],
        previous: "OP-101",
    },
    {
        id: "OP-108",
        order: "MO-2611-030",
        part: "加强筋板 · 下料",
        quantity: 150,
        resource: "LASER-01",
        start: 3,
        duration: 3,
        due: 9,
        release: 2,
        eligible: ["LASER-01"],
    },
];
export const urgentOperation: Operation = {
    id: "OP-URGENT",
    order: "MO-急单-001",
    part: "急单支架 · 精铣",
    quantity: 30,
    resource: "CNC-01",
    start: 9,
    duration: 2,
    due: 4,
    release: 0,
    eligible: ["CNC-01", "CNC-02"],
};
export const formatHour = (hour: number) =>
    `${String(8 + Math.floor(hour)).padStart(2, "0")}:${hour % 1 ? "30" : "00"}`;
const intersects = (a: number, b: number, c: number, d: number) =>
    a < d && c < b;
export function operationIssues(
    operation: Operation,
    operations: Operation[],
    blackouts: Blackout[] = [],
) {
    const issues: string[] = [];
    if (
        !Number.isFinite(operation.start) ||
        !Number.isFinite(operation.duration) ||
        operation.duration <= 0 ||
        !Number.isInteger(operation.start * 2)
    )
        issues.push("开始时间需为半小时刻度，工时需为正数");
    if (!operation.eligible.includes(operation.resource))
        issues.push("设备不具备该工序能力");
    if (operation.start < operation.release) issues.push("早于物料齐套时间");
    if (operation.start < 0 || operation.start + operation.duration > horizon)
        issues.push("超出当班 08:00–20:00 时间范围");
    const previous = operations.find((item) => item.id === operation.previous);
    if (
        operation.previous &&
        (!previous || operation.start < previous.start + previous.duration)
    )
        issues.push("前置工序尚未完成");
    if (
        operations.some(
            (item) =>
                item.id !== operation.id &&
                item.resource === operation.resource &&
                intersects(
                    operation.start,
                    operation.start + operation.duration,
                    item.start,
                    item.start + item.duration,
                ),
        )
    )
        issues.push("与同设备上的其他工序重叠");
    if (
        blackouts.some(
            (item) =>
                item.resource === operation.resource &&
                intersects(
                    operation.start,
                    operation.start + operation.duration,
                    item.start,
                    item.end,
                ),
        )
    )
        issues.push("与设备停机窗口冲突");
    return issues;
}
export function availableHours(resource: string, blackouts: Blackout[] = []) {
    const intervals = blackouts
        .filter((item) => item.resource === resource)
        .map((item) => ({
            start: Math.max(0, item.start),
            end: Math.min(horizon, item.end),
        }))
        .filter((item) => item.end > item.start)
        .sort((a, b) => a.start - b.start);
    let unavailable = 0;
    let end = 0;
    for (const item of intervals) {
        unavailable += Math.max(0, item.end - Math.max(end, item.start));
        end = Math.max(end, item.end);
    }
    return horizon - unavailable;
}
export function scheduleMetrics(
    operations: Operation[],
    blackouts: Blackout[] = [],
) {
    const capacity = machines.reduce(
        (sum, machine) => sum + availableHours(machine.id, blackouts),
        0,
    );
    return {
        late: operations.filter((item) => item.start + item.duration > item.due)
            .length,
        conflicts: operations.filter(
            (item) => operationIssues(item, operations, blackouts).length,
        ).length,
        load: Math.round(
            (operations.reduce((sum, item) => sum + item.duration, 0) /
                Math.max(capacity, 1)) *
                100,
        ),
        end: Math.max(
            ...operations.map((item) => item.start + item.duration),
            0,
        ),
    };
}
/** Small deterministic finite-capacity heuristic; not a production optimizer. */
export function scheduleOperations(
    operations: Operation[],
    strategy: "due" | "short",
    blackouts: Blackout[] = [],
): Operation[] {
    const pending = [...operations].sort((a, b) =>
        strategy === "short"
            ? a.duration - b.duration || a.due - b.due
            : a.due - b.due || a.duration - b.duration,
    );
    const result: Operation[] = [];
    while (pending.length) {
        const index = pending.findIndex(
            (item) =>
                !item.previous ||
                result.some((previous) => previous.id === item.previous),
        );
        if (index < 0) throw new Error("工序依赖缺失或存在循环");
        const item = pending.splice(index, 1)[0];
        const previous = result.find((other) => other.id === item.previous);
        const earliest = Math.max(
            item.release,
            previous ? previous.start + previous.duration : 0,
        );
        const slots = item.eligible
            .map((resource) => {
                let start = earliest;
                const occupied = [
                    ...result
                        .filter((other) => other.resource === resource)
                        .map((other) => ({
                            start: other.start,
                            end: other.start + other.duration,
                        })),
                    ...blackouts.filter((other) => other.resource === resource),
                ].sort((a, b) => a.start - b.start);
                for (const other of occupied)
                    if (
                        intersects(
                            start,
                            start + item.duration,
                            other.start,
                            other.end,
                        )
                    )
                        start = other.end;
                return { resource, start };
            })
            .sort((a, b) => a.start - b.start);
        if (!slots.length) throw new Error(`工序 ${item.id} 没有可用设备`);
        result.push({ ...item, ...slots[0] });
    }
    return operations.map(
        (item) => result.find((next) => next.id === item.id)!,
    );
}
