import { SearchOutlined, ThunderboltOutlined } from "@ant-design/icons";
import type { ResourceDefinition, ResourceRecord } from "../types";
import { filterRecords } from "../services/catalog";
import { Status } from "./primitives";
import { button, muted, panel } from "./styles";

export default function ResourceTable({
    resource,
    query,
    status,
    onQuery,
    onStatus,
    onSelect,
    onAsk,
}: {
    resource: ResourceDefinition;
    query: string;
    status: string;
    onQuery(value: string): void;
    onStatus(value: string): void;
    onSelect(record: ResourceRecord): void;
    onAsk(question: string): void;
}) {
    const rows = filterRecords(resource, query, status);
    return (
        <section className={`${panel} overflow-hidden`}>
            <div className="flex flex-wrap items-center justify-between gap-3 p-5">
                <div>
                    <h2 className="text-base font-semibold">
                        {resource.title}
                    </h2>
                    <p className={`mt-1.5 text-xs ${muted}`}>
                        {resource.description}
                    </p>
                </div>
                <button
                    className={button}
                    onClick={() => onAsk(`分析${resource.title}并给出跟进建议`)}
                >
                    <ThunderboltOutlined className="text-[var(--wb-accent)]" />
                    智能分析
                </button>
            </div>
            <div className="flex flex-wrap items-center justify-between gap-3 border-y border-[var(--ws-line)] bg-[var(--ws-inset)] px-5 py-3">
                <label className="flex min-w-0 flex-1 items-center gap-2 text-xs">
                    <SearchOutlined className={muted} />
                    <input
                        aria-label={resource.search}
                        placeholder={resource.search}
                        value={query}
                        onChange={(event) => onQuery(event.target.value)}
                        className="w-full min-w-32 bg-transparent py-1 outline-none placeholder:text-[var(--ws-muted)]"
                    />
                </label>
                <select
                    aria-label={`${resource.title}状态筛选`}
                    value={status}
                    onChange={(event) => onStatus(event.target.value)}
                    className="max-w-36 rounded-md border border-[var(--ws-line)] bg-[var(--ws-surface)] px-2 py-1.5 text-xs outline-none focus:border-[var(--wb-accent)]"
                >
                    {resource.filters.map((filter) => (
                        <option key={filter}>{filter}</option>
                    ))}
                </select>
            </div>
            <div className="overflow-x-auto">
                <table className="w-full text-left text-xs">
                    <thead>
                        <tr
                            className={`border-b border-[var(--ws-line)] ${muted}`}
                        >
                            <th className="whitespace-nowrap px-5 py-3 font-normal">
                                {resource.title.includes("订单")
                                    ? "单据编号"
                                    : "名称 / 编码"}
                            </th>
                            {resource.columns.map((column) => (
                                <th
                                    key={column.key}
                                    className={`whitespace-nowrap px-3 py-3 font-normal ${column.numeric ? "text-right" : ""}`}
                                >
                                    {column.label}
                                </th>
                            ))}
                            <th className="whitespace-nowrap px-3 py-3 font-normal">
                                状态
                            </th>
                            <th className="px-4 py-3 font-normal">操作</th>
                        </tr>
                    </thead>
                    <tbody>
                        {rows.map((record) => (
                            <tr
                                key={record.id}
                                className="border-b border-[var(--ws-line)] last:border-0 hover:bg-[var(--ws-hover)]"
                            >
                                <td className="px-5 py-4">
                                    <button
                                        onClick={() => onSelect(record)}
                                        className="whitespace-nowrap text-left font-medium hover:text-[var(--wb-accent)] focus-visible:outline-2 focus-visible:outline-cyan-500"
                                    >
                                        {record.name}
                                    </button>
                                    {record.id !== record.name && (
                                        <div
                                            className={`mt-1 text-[10px] ${muted}`}
                                        >
                                            {record.id}
                                        </div>
                                    )}
                                </td>
                                {resource.columns.map((column) => (
                                    <td
                                        className={`whitespace-nowrap px-3 py-4 tabular-nums ${column.numeric ? "text-right" : ""}`}
                                        key={column.key}
                                    >
                                        {record.fields[column.key]}
                                    </td>
                                ))}
                                <td className="px-3 py-4">
                                    <Status tone={record.tone}>
                                        {record.status}
                                    </Status>
                                </td>
                                <td className="px-4 py-4">
                                    <button
                                        aria-label={`分析 ${record.id}`}
                                        onClick={() => onAsk(record.prompt)}
                                        className="whitespace-nowrap text-[var(--wb-accent)] hover:underline"
                                    >
                                        让 AI 分析
                                    </button>
                                </td>
                            </tr>
                        ))}
                    </tbody>
                </table>
                {!rows.length && (
                    <div className={`p-12 text-center text-xs ${muted}`}>
                        <SearchOutlined className="mb-3 text-xl" />
                        <p>没有匹配的记录，试试其他关键词或状态。</p>
                        <button
                            className={`${button} mt-4`}
                            onClick={() => {
                                onQuery("");
                                onStatus("全部");
                            }}
                        >
                            清除筛选
                        </button>
                    </div>
                )}
            </div>
            <div
                className={`border-t border-[var(--ws-line)] px-5 py-3 text-[10px] ${muted}`}
            >
                共 {resource.records.length} 条演示记录，当前显示 {rows.length}{" "}
                条
            </div>
        </section>
    );
}
