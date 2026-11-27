import {
    customers,
    inventory,
    purchaseOrders,
    salesOrders,
    suppliers,
} from "./demo-data";
import { available, lowStock, money } from "./catalog";
import type { AgentPlan, ErpView } from "../types";

/** Deterministic preview adapter. Replace this boundary when connecting the agent service. */
export function buildDemoPlan(question: string, view: ErpView): AgentPlan {
    const base = {
        question,
        steps: ["读取当前演示记录", "交叉核对关联单据", "整理建议与待确认事项"],
    };
    const supplier = suppliers.find((item) => question.includes(item.name));
    const order = salesOrders.find((item) => question.includes(item.id));
    const purchase = purchaseOrders.find((item) => question.includes(item.id));
    const customer = customers.find((item) => question.includes(item.name));
    const material = inventory.find((item) => question.includes(item.name));
    // Explicit business entities and intent take precedence over the active tab.
    const fallback: Record<ErpView, AgentPlan["kind"]> = {
        overview: "overview",
        inventory: "replenishment",
        suppliers: "supplier",
        sales: "sales",
        purchases: "purchase",
        customers: "customer",
    };
    const kind = order
        ? "sales"
        : purchase
          ? "purchase"
          : supplier || /供应商/.test(question)
            ? "supplier"
            : customer || /客户|回款|应收/.test(question)
              ? "customer"
              : material
                ? "replenishment"
                : /销售|履约|订单.*交付/.test(question)
                  ? "sales"
                  : /库存|补货|缺料/.test(question)
                    ? "replenishment"
                    : /催单|到货|采购/.test(question)
                      ? "purchase"
                      : /交付/.test(question)
                        ? "sales"
                        : fallback[view];
    if (kind === "sales") {
        const orders = order
            ? [order]
            : salesOrders.filter((item) => item.risk);
        return {
            ...base,
            kind: "sales",
            title: "先确认库存，再承诺交期",
            summary: `${orders.length} 笔选中订单已完成演示分析。缺料订单需要协调在途采购，不能仅根据预计到货日期承诺交付。`,
            facts: orders.map((item) => ({
                label: item.customer,
                value: `${item.product} · ${item.due.slice(5)} 交付`,
            })),
            action: "生成履约跟进草稿",
            draftTitle: "销售履约跟进",
            draftItems: orders.map((item) => ({
                name: item.id,
                detail: `${item.customer}：核对${item.product} ${item.quantity} 件需求，${item.risk ? "优先联系仓库与采购确认可交付数量" : "推进审核与出库"}，目标交期 ${item.due}。`,
            })),
        };
    }
    if (kind === "purchase") {
        const orders = purchase
            ? [purchase]
            : purchaseOrders.filter((item) =>
                  ["逾期未到", "在途", "待发货"].includes(item.status),
              );
        return {
            ...base,
            kind: "purchase",
            title: "优先跟进逾期与交期冲突",
            summary:
                "已核对演示采购单。预计到货不等于实际入库，请向供应商确认发货凭证和可提前交付的数量。",
            facts: orders.map((item) => ({
                label: item.product,
                value: `${item.due.slice(5)} 到货 · ${item.status}`,
            })),
            action: "生成采购跟进草稿",
            draftTitle: "采购到货跟进",
            draftItems: orders.map((item) => ({
                name: item.id,
                detail: `联系${item.supplier}确认${item.product} ${item.quantity} 件的实际到货时间；${item.status === "逾期未到" ? "已逾期，优先安排催交" : "核实是否支持分批提前交付"}。`,
            })),
        };
    }
    if (kind === "supplier") {
        const selected = supplier
            ? [supplier]
            : suppliers.filter((item) => item.onTime < 95);
        return {
            ...base,
            kind: "supplier",
            title: "用交付表现安排供应商跟进",
            summary:
                "按演示准时率和交货周期整理。当前样本不足以形成正式供应商评级，建议先核对相关采购单。",
            facts: selected.map((item) => ({
                label: item.name,
                value: `准时率 ${item.onTime}% · 交期 ${item.leadDays} 天`,
            })),
            action: "生成供应商跟进草稿",
            draftTitle: "供应商交付跟进",
            draftItems: selected.map((item) => ({
                name: item.name,
                detail: `联系${item.contact}，核对未到货订单与交期承诺；当前准时率 ${item.onTime}%，约定下一次跟进时间。`,
            })),
        };
    }
    if (kind === "customer") {
        const selected = customer
            ? [customer]
            : customers.filter((item) => item.receivable > 0);
        return {
            ...base,
            kind: "customer",
            title: "带着订单与应收信息联系客户",
            summary:
                "已汇总演示客户的订单与应收余额。应收不代表逾期，回款安排还需核对合同账期。",
            facts: selected.map((item) => ({
                label: item.name,
                value: `${item.orders} 笔订单 · 应收 ${money(item.receivable)}`,
            })),
            action: "生成客户跟进草稿",
            draftTitle: "客户业务跟进",
            draftItems: selected.map((item) => ({
                name: item.name,
                detail: `与${item.contact}确认订单进度和对账安排，应收余额 ${money(item.receivable)}；先核实合同账期。`,
            })),
        };
    }
    if (kind === "replenishment") {
        const selected = material ? [material] : lowStock;
        const replenishment = selected.map((item) => {
            const incoming = purchaseOrders
                .filter(
                    (order) =>
                        order.product === item.name &&
                        ["在途", "待发货", "逾期未到"].includes(order.status),
                )
                .reduce((sum, order) => sum + order.quantity, 0);
            return {
                item,
                incoming,
                suggested: Math.max(
                    0,
                    item.safety * 2 - available(item) - incoming,
                ),
            };
        });
        return {
            ...base,
            kind: "replenishment",
            title: "先跟进在途，再补齐库存缺口",
            summary: `已核对 ${selected.length} 项商品。以安全库存的 2 倍作为演示补货目标，扣除可用量和未到货采购，避免重复采购；在途物料仍需核实交期。`,
            facts: replenishment.map(({ item, incoming, suggested }) => ({
                label: item.name,
                value: `可用 ${available(item)} / 在途 ${incoming} / 建议追加 ${suggested} ${item.unit}`,
            })),
            action: "生成补货建议草稿",
            draftTitle: "库存补货与到货协调",
            draftItems: replenishment.map(({ item, incoming, suggested }) => ({
                name: item.name,
                detail: suggested
                    ? `${item.supplier}：建议追加 ${suggested} ${item.unit}，参考金额 ${money(suggested * item.price)}；另有 ${incoming} ${item.unit} 采购待到货，提交前确认实际交期。`
                    : `${incoming ? `先跟进已有 ${incoming} ${item.unit} 采购的实际到货时间，` : ""}按演示补货规则无需追加采购。`,
            })),
        };
    }
    return {
        ...base,
        kind: "overview",
        title: "今天优先处理交付链路",
        summary:
            "这是基于当前演示数据的固定规则分析。先核实缺料，再协调采购和销售交期；可以指定商品、供应商或单据继续查看。",
        facts: [
            {
                label: "库存预警",
                value: `${lowStock.length} 项商品低于安全库存`,
            },
            {
                label: "销售风险",
                value: `${salesOrders.filter((item) => item.risk).length} 笔订单需要协调`,
            },
            {
                label: "采购逾期",
                value: `${purchaseOrders.filter((item) => item.status === "逾期未到").length} 笔订单需要催交`,
            },
        ],
        action: "生成今日跟进草稿",
        draftTitle: "今日经营跟进清单",
        draftItems: [
            {
                name: "库存与采购",
                detail: "核实伺服电机、直线导轨、接近开关的在途数量和实际到货日期。",
            },
            {
                name: "客户交付",
                detail: "与远航自动化、科瑞装备、新程科技确认可分批交付的数量。",
            },
        ],
    };
}
