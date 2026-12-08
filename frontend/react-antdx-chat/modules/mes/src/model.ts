export interface WorkOrder {
    id: string;
    part: string;
    resource: string;
    planned: number;
    good: number;
    rejected: number;
    due: string;
    state: "待开工" | "生产中" | "已完成";
}
export const workOrders: WorkOrder[] = [
    {
        id: "MO-2611-018",
        part: "电机安装座",
        resource: "CNC-01",
        planned: 80,
        good: 46,
        rejected: 2,
        due: "11-26 16:00",
        state: "生产中",
    },
    {
        id: "MO-2611-021",
        part: "传动连接板",
        resource: "CNC-01",
        planned: 120,
        good: 0,
        rejected: 0,
        due: "11-26 18:00",
        state: "待开工",
    },
    {
        id: "MO-2611-024",
        part: "精密阀体",
        resource: "CNC-02",
        planned: 60,
        good: 24,
        rejected: 1,
        due: "11-26 14:00",
        state: "生产中",
    },
    {
        id: "MO-2611-026",
        part: "机箱面板",
        resource: "LASER-01",
        planned: 200,
        good: 200,
        rejected: 0,
        due: "11-26 12:00",
        state: "已完成",
    },
    {
        id: "MO-2611-028",
        part: "定位夹具",
        resource: "CNC-02",
        planned: 40,
        good: 0,
        rejected: 0,
        due: "11-26 18:00",
        state: "待开工",
    },
    {
        id: "MO-2611-030",
        part: "加强筋板",
        resource: "LASER-01",
        planned: 150,
        good: 82,
        rejected: 3,
        due: "11-26 17:00",
        state: "生产中",
    },
];
export function applyReport(
    order: WorkOrder,
    good: number,
    rejected: number,
): WorkOrder {
    if (
        !Number.isInteger(good) ||
        !Number.isInteger(rejected) ||
        good < 0 ||
        rejected < 0 ||
        good + rejected <= 0
    )
        throw new Error("请填写大于零的整数报工数量");
    if (order.state === "待开工") throw new Error("请先开工，再录入报工");
    if (order.good + order.rejected + good + rejected > order.planned)
        throw new Error("本次报工数量超过工单剩余数量");
    return {
        ...order,
        good: order.good + good,
        rejected: order.rejected + rejected,
        state:
            order.good + order.rejected + good + rejected === order.planned
                ? "已完成"
                : "生产中",
    };
}
export const inspectionFeatures = [
    { name: "安装孔直径", nominal: 8, tolerance: 0.02, unit: "mm" },
    { name: "孔中心距", nominal: 64, tolerance: 0.05, unit: "mm" },
    {
        name: "基准面平面度",
        nominal: 0,
        tolerance: 0.03,
        unit: "mm",
        oneSided: true,
    },
];
export function inspectDimensions(values: number[]) {
    return inspectionFeatures.map((feature, i) => ({
        ...feature,
        value: values[i],
        passed:
            Number.isFinite(values[i]) &&
            values[i] >=
                (feature.oneSided ? 0 : feature.nominal - feature.tolerance) -
                    1e-9 &&
            values[i] <= feature.nominal + feature.tolerance + 1e-9,
    }));
}
