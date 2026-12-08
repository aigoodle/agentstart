import {
    customers,
    inventory,
    purchaseOrders,
    salesOrders,
    suppliers,
} from "./demo-data";
import type { ErpView, ResourceDefinition } from "../types";

export const money = (value: number) => `¥${value.toLocaleString("zh-CN")}`;
export const available = (item: (typeof inventory)[number]) =>
    item.stock - item.reserved;
export const lowStock = inventory.filter(
    (item) => available(item) < item.safety,
);
export const navItems: { id: ErpView; label: string }[] = [
    { id: "overview", label: "经营概览" },
    { id: "inventory", label: "库存管理" },
    { id: "suppliers", label: "供应商" },
    { id: "sales", label: "销售订单" },
    { id: "purchases", label: "采购订单" },
    { id: "customers", label: "客户管理" },
];
export const resources: Record<
    Exclude<ErpView, "overview">,
    ResourceDefinition
> = {
    inventory: {
        title: "库存管理",
        description: "看清可用库存，提前处理缺料。",
        search: "搜索商品、规格或仓库",
        filters: ["全部", "库存预警", "库存正常"],
        columns: [
            { key: "spec", label: "规格型号" },
            { key: "warehouse", label: "仓库" },
            { key: "stock", label: "现存量", numeric: true },
            { key: "reserved", label: "已占用", numeric: true },
            { key: "available", label: "可用量", numeric: true },
            { key: "safety", label: "安全库存", numeric: true },
        ],
        records: inventory.map((item) => ({
            id: item.id,
            name: item.name,
            fields: {
                spec: item.spec,
                warehouse: item.warehouse,
                stock: `${item.stock} ${item.unit}`,
                reserved: item.reserved,
                available: available(item),
                safety: item.safety,
                supplier: item.supplier,
            },
            status: available(item) < item.safety ? "库存预警" : "库存正常",
            tone: available(item) < item.safety ? "amber" : "green",
            prompt: `分析${item.name}的库存，结合在途采购给出补货建议`,
        })),
    },
    suppliers: {
        title: "供应商管理",
        description: "把交付表现和采购需求放在一起判断。",
        search: "搜索供应商或供应类别",
        filters: ["全部", "合作中", "交付关注"],
        columns: [
            { key: "category", label: "供应类别" },
            { key: "contact", label: "联系人" },
            { key: "lead", label: "交货周期" },
            { key: "onTime", label: "准时交付率", numeric: true },
        ],
        records: suppliers.map((item) => ({
            id: item.id,
            name: item.name,
            fields: {
                category: item.category,
                contact: item.contact,
                lead: `${item.leadDays} 天`,
                onTime: `${item.onTime}%`,
            },
            status: item.status,
            tone: item.onTime < 90 ? "amber" : "green",
            prompt: `评估${item.name}的交付表现和关联采购订单`,
        })),
    },
    sales: {
        title: "销售订单",
        description: "从客户交期出发，识别每一笔订单的履约风险。",
        search: "搜索单据编号、客户或商品",
        filters: ["全部", "待审核", "待出库", "部分出库", "已完成"],
        columns: [
            { key: "customer", label: "客户" },
            { key: "product", label: "商品" },
            { key: "amount", label: "订单金额", numeric: true },
            { key: "due", label: "交付日期" },
        ],
        records: salesOrders.map((item) => ({
            id: item.id,
            name: item.id,
            fields: {
                customer: item.customer,
                product: item.product,
                amount: money(item.amount),
                due: item.due,
                quantity: item.quantity,
                risk: item.risk ? "库存不足，需协调交期" : "未发现缺料风险",
            },
            status: item.status,
            tone: item.risk
                ? "amber"
                : item.status === "已完成"
                  ? "green"
                  : "cyan",
            prompt: `分析销售订单${item.id}的交付风险并生成跟进方案`,
        })),
    },
    purchases: {
        title: "采购订单",
        description: "跟进在途物料，优先关注影响交付的采购。",
        search: "搜索采购单、供应商或商品",
        filters: ["全部", "在途", "逾期未到", "待发货", "待审核"],
        columns: [
            { key: "supplier", label: "供应商" },
            { key: "product", label: "采购商品" },
            { key: "quantity", label: "采购数量", numeric: true },
            { key: "amount", label: "采购金额", numeric: true },
            { key: "due", label: "预计到货" },
        ],
        records: purchaseOrders.map((item) => ({
            id: item.id,
            name: item.id,
            fields: {
                supplier: item.supplier,
                product: item.product,
                quantity: item.quantity,
                amount: money(item.amount),
                due: item.due,
            },
            status: item.status,
            tone: item.status === "逾期未到" ? "red" : "cyan",
            prompt: `跟进采购订单${item.id}，检查到货日期和销售交期的冲突`,
        })),
    },
    customers: {
        title: "客户管理",
        description: "围绕订单与应收，准备下一次客户跟进。",
        search: "搜索客户、行业或联系人",
        filters: ["全部", "正常", "待回款"],
        columns: [
            { key: "industry", label: "所属行业" },
            { key: "contact", label: "联系人" },
            { key: "orders", label: "关联订单", numeric: true },
            { key: "receivable", label: "应收余额", numeric: true },
        ],
        records: customers.map((item) => ({
            id: item.id,
            name: item.name,
            fields: {
                industry: item.industry,
                contact: item.contact,
                orders: item.orders,
                receivable: money(item.receivable),
            },
            status: item.status,
            tone: item.status === "待回款" ? "amber" : "green",
            prompt: `整理${item.name}的订单、应收余额和客户跟进要点`,
        })),
    },
};
export function filterRecords(
    resource: ResourceDefinition,
    query: string,
    status: string,
) {
    const keyword = query.trim().toLowerCase();
    return resource.records.filter(
        (record) =>
            (status === "全部" || record.status === status) &&
            [record.id, record.name, ...Object.values(record.fields)]
                .join(" ")
                .toLowerCase()
                .includes(keyword),
    );
}
