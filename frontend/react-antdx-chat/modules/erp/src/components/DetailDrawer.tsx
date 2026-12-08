import { Drawer } from "antd";
import { FileTextOutlined, ThunderboltOutlined } from "@ant-design/icons";
import type { ErpDraft, ResourceDefinition, ResourceRecord } from "../types";
import { Status } from "./primitives";
import { button, muted, primary } from "./styles";

export default function DetailDrawer({
    record,
    resource,
    draft,
    onClose,
    onAsk,
}: {
    record: ResourceRecord | null;
    resource: ResourceDefinition | null;
    draft: ErpDraft | null;
    onClose(): void;
    onAsk(question: string): void;
}) {
    const labels = Object.fromEntries(
        (resource?.columns || []).map((column) => [column.key, column.label]),
    );
    const extraLabels: Record<string, string> = {
        supplier: "供应商",
        quantity: "数量",
        risk: "履约提示",
    };
    return (
        <Drawer
            open={!!record || !!draft}
            onClose={onClose}
            title={draft ? "演示草稿" : "业务记录详情"}
            size={460}
        >
            {draft ? (
                <div>
                    <Status tone="cyan">仅演示 · 未提交 ERP</Status>
                    <h2 className="mt-5 text-lg font-semibold">
                        {draft.title}
                    </h2>
                    <p className={`mt-2 text-xs ${muted}`}>
                        {draft.id} · {draft.createdAt}
                    </p>
                    <div className="mt-6 space-y-3">
                        {draft.items.map((item, i) => (
                            <article
                                className="rounded-lg border border-[var(--ws-line)] p-4"
                                key={`${item.name}-${i}`}
                            >
                                <h3 className="flex items-center gap-2 text-sm font-medium">
                                    <FileTextOutlined className="text-[var(--wb-accent)]" />
                                    {item.name}
                                </h3>
                                <p
                                    className={`mt-2 text-xs leading-6 ${muted}`}
                                >
                                    {item.detail}
                                </p>
                            </article>
                        ))}
                    </div>
                    <p className={`mt-5 text-xs leading-6 ${muted}`}>
                        草稿仅保留在当前页面会话中。刷新页面后清空，不会写入真实采购单或发送给供应商。
                    </p>
                    <button
                        onClick={onClose}
                        className={`${button} mt-5 w-full`}
                    >
                        返回工作台
                    </button>
                </div>
            ) : (
                record && (
                    <div>
                        <div className="flex items-start justify-between gap-3">
                            <div>
                                <h2 className="text-lg font-semibold">
                                    {record.name}
                                </h2>
                                <p className={`mt-2 text-xs ${muted}`}>
                                    {record.id}
                                </p>
                            </div>
                            <Status tone={record.tone}>{record.status}</Status>
                        </div>
                        <dl className="mt-6 divide-y divide-[var(--ws-line)]">
                            {Object.entries(record.fields).map(
                                ([key, value]) => (
                                    <div
                                        className="flex gap-4 py-3 text-xs"
                                        key={key}
                                    >
                                        <dt
                                            className={`w-24 shrink-0 ${muted}`}
                                        >
                                            {labels[key] ||
                                                extraLabels[key] ||
                                                key}
                                        </dt>
                                        <dd className="leading-5">{value}</dd>
                                    </div>
                                ),
                            )}
                        </dl>
                        <button
                            className={`${primary} mt-6 w-full`}
                            onClick={() => {
                                onAsk(record.prompt);
                                onClose();
                            }}
                        >
                            <ThunderboltOutlined />
                            让智能体分析这条记录
                        </button>
                    </div>
                )
            )}
        </Drawer>
    );
}
