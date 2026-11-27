import { useState } from "react";
import { FilePdfOutlined, ScanOutlined } from "@ant-design/icons";
import { action, subtle } from "../../platform/ui/demo-styles";
import PartViewer from "./PartViewer";
import { features } from "./workflow";
import type { FeatureId } from "./workflow";

export default function DrawingDocument({
    highlight,
    onFeature,
    name,
    scanning,
}: {
    highlight: FeatureId;
    onFeature(id: FeatureId): void;
    name: string;
    scanning: boolean;
}) {
    const [view, setView] = useState<"drawing" | "model">("drawing");
    const selected = features.find((item) => item.id === highlight)!;
    const ink = (id: FeatureId) => (highlight === id ? "#087f9a" : "#486078");
    const target = (id: FeatureId) => ({
        role: "button",
        tabIndex: 0,
        "aria-label": `图纸定位${features.find((f) => f.id === id)?.title}`,
        onClick: () => onFeature(id),
        onKeyDown: (event: React.KeyboardEvent<SVGGElement>) => {
            if (event.key === "Enter" || event.key === " ") {
                event.preventDefault();
                onFeature(id);
            }
        },
        className: "cursor-pointer focus:outline-2 focus:outline-cyan-600",
    });
    return (
        <section
            className="overflow-hidden rounded-xl border border-[var(--ws-line)] bg-[var(--ws-surface)]"
            aria-label="图纸工作区"
        >
            <div className="flex flex-wrap items-center justify-between gap-3 border-b border-[var(--ws-line)] px-4 py-3">
                <div className="min-w-0 flex-1">
                    <p className="flex items-center gap-2 text-sm font-medium">
                        <FilePdfOutlined className="text-rose-400" />
                        <span className="truncate">{name}</span>
                    </p>
                    <p className={`mt-1 text-xs ${subtle}`}>
                        内置图纸示例 / JX-2048-A / A.2
                    </p>
                </div>
                <div
                    className="flex gap-1"
                    role="group"
                    aria-label="图纸显示方式"
                >
                    {[
                        { id: "drawing" as const, text: "工程图" },
                        { id: "model" as const, text: "三维示意" },
                    ].map((item) => (
                        <button
                            key={item.id}
                            aria-pressed={view === item.id}
                            onClick={() => setView(item.id)}
                            className={`${action} !py-1.5 ${view === item.id ? "bg-cyan-500/10 text-[var(--wb-accent)]" : subtle}`}
                        >
                            {item.text}
                        </button>
                    ))}
                </div>
            </div>
            {view === "model" ? (
                <PartViewer
                    highlight={highlight}
                    onFeature={(id) => onFeature(id as FeatureId)}
                />
            ) : (
                <div className="relative overflow-hidden bg-[#e8eef4] p-3 md:p-5">
                    <svg
                        viewBox="0 0 760 440"
                        className="mx-auto max-h-[330px] w-full"
                        role="group"
                        aria-label="电机安装座示例工程图，外形120乘80乘20毫米，四个安装孔与中心型腔"
                    >
                        <defs>
                            <pattern
                                id="engineering-paper-grid"
                                width="20"
                                height="20"
                                patternUnits="userSpaceOnUse"
                            >
                                <path
                                    d="M20 0H0V20"
                                    fill="none"
                                    stroke="#cdd8e3"
                                    strokeWidth=".5"
                                />
                            </pattern>
                        </defs>
                        <rect
                            width="760"
                            height="440"
                            fill="url(#engineering-paper-grid)"
                        />
                        <rect
                            x="8"
                            y="8"
                            width="744"
                            height="424"
                            fill="none"
                            stroke="#91a6b9"
                        />
                        <text x="36" y="40" fill="#456079" fontSize="13">
                            JX-2048-A / 电机安装座
                        </text>
                        <text x="630" y="40" fill="#5e7488" fontSize="11">
                            单位：mm
                        </text>
                        <g
                            {...target("bounds")}
                            stroke={ink("bounds")}
                            strokeWidth={highlight === "bounds" ? 2.8 : 1.5}
                        >
                            <rect
                                x="135"
                                y="100"
                                width="360"
                                height="240"
                                rx="12"
                                fill={
                                    highlight === "bounds"
                                        ? "#d5eaf1"
                                        : "#f7fafc"
                                }
                            />
                            <path
                                d="M135 354V386 M495 354V386 M135 376H495 M119 100H86 M119 340H86 M96 100V340"
                                fill="none"
                            />
                            <path d="M129 382l12-12 M489 382l12-12 M90 106l12-12 M90 346l12-12" />
                            <text
                                x="304"
                                y="370"
                                fill={ink("bounds")}
                                stroke="none"
                                fontSize="14"
                            >
                                120
                            </text>
                            <text
                                x="65"
                                y="225"
                                fill={ink("bounds")}
                                stroke="none"
                                fontSize="14"
                            >
                                80
                            </text>
                            <rect
                                x="565"
                                y="100"
                                width="60"
                                height="240"
                                fill="#f7fafc"
                            />
                            <path d="M565 354V386 M625 354V386 M565 376H625" />
                            <text
                                x="584"
                                y="370"
                                fill={ink("bounds")}
                                stroke="none"
                                fontSize="13"
                            >
                                20
                            </text>
                        </g>
                        <g
                            {...target("pocket")}
                            stroke={ink("pocket")}
                            strokeWidth={highlight === "pocket" ? 3 : 1.5}
                        >
                            <rect
                                x="231"
                                y="166"
                                width="168"
                                height="108"
                                rx="12"
                                fill={
                                    highlight === "pocket"
                                        ? "#c8e6f0"
                                        : "#e3ecf3"
                                }
                            />
                            <path d="M399 175L444 149H520" fill="none" />
                            <text
                                x="442"
                                y="138"
                                fill={ink("pocket")}
                                stroke="none"
                                fontSize="12"
                            >
                                深 8 / R4
                            </text>
                            <path
                                d="M565 166H589V274H565"
                                fill="none"
                                strokeDasharray="5 4"
                            />
                        </g>
                        <g
                            {...target("holes")}
                            stroke={ink("holes")}
                            strokeWidth={highlight === "holes" ? 2.8 : 1.5}
                        >
                            {[
                                [174, 139],
                                [456, 139],
                                [174, 301],
                                [456, 301],
                            ].map(([x, y]) => (
                                <g key={`${x}-${y}`}>
                                    <circle
                                        cx={x}
                                        cy={y}
                                        r="12"
                                        fill={
                                            highlight === "holes"
                                                ? "#b8e4ef"
                                                : "#eef4f8"
                                        }
                                    />
                                    <path
                                        d={`M${x - 21} ${y}h42 M${x} ${y - 21}v42`}
                                        strokeWidth=".7"
                                        strokeDasharray="9 3 2 3"
                                    />
                                </g>
                            ))}
                            <path d="M174 127L206 72H355" fill="none" />
                            <text
                                x="214"
                                y="62"
                                fill={ink("holes")}
                                stroke="none"
                                fontSize="14"
                            >
                                4 × Ø8 ±0.02
                            </text>
                        </g>
                        <g stroke="#92a8bb" strokeDasharray="12 4 2 4">
                            <path d="M315 86V352 M120 220H640" />
                        </g>
                        <g {...target("finish")}>
                            <rect
                                x="655"
                                y="154"
                                width="73"
                                height="168"
                                rx="3"
                                fill={
                                    highlight === "finish"
                                        ? "#fef3d6"
                                        : "#f4f7fa"
                                }
                                stroke={
                                    highlight === "finish"
                                        ? "#c58620"
                                        : "#a7b8c7"
                                }
                            />
                            <text x="666" y="177" fill="#536b80" fontSize="11">
                                技术要求
                            </text>
                            <text x="666" y="203" fill="#536b80" fontSize="11">
                                去除毛刺
                            </text>
                            <text x="666" y="229" fill="#986a1c" fontSize="11">
                                表面处理
                            </text>
                            <text x="666" y="248" fill="#986a1c" fontSize="11">
                                待确认
                            </text>
                        </g>
                        <path
                            d="M8 402H752 M490 402V432 M625 402V432"
                            stroke="#91a6b9"
                        />
                        <text x="25" y="422" fill="#62798e" fontSize="10">
                            示例标注 · 不代表上传文件解析结果
                        </text>
                        <text x="505" y="422" fill="#62798e" fontSize="10">
                            版本 A.2
                        </text>
                        <text x="643" y="422" fill="#62798e" fontSize="10">
                            第 1 / 1 页
                        </text>
                    </svg>
                    {scanning && (
                        <div
                            className="absolute inset-x-5 bottom-5 flex items-center gap-2 rounded-lg border border-cyan-600/20 bg-white/95 px-4 py-2 text-sm text-cyan-800 shadow-sm"
                            role="status"
                        >
                            <ScanOutlined className="motion-safe:animate-pulse" />
                            正在整理示例图纸与技术要求…
                        </div>
                    )}
                </div>
            )}
            <div className="flex flex-wrap items-center justify-between gap-2 px-4 py-3 text-xs">
                <span className={subtle}>
                    当前定位：
                    <span className="font-medium text-[var(--ws-text)]">
                        {selected.title}
                    </span>
                </span>
                <span className={subtle}>{selected.source}</span>
            </div>
        </section>
    );
}
