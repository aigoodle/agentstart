import { useState } from "react";
import { RotateRightOutlined } from "@ant-design/icons";
import { action, subtle, surface } from "../../platform/ui/demo-styles";
import { part } from "./model";
export default function PartViewer({
    highlight,
    onFeature,
}: {
    highlight: string;
    onFeature(feature: string): void;
}) {
    const [view, setView] = useState<"iso" | "drawing">("iso");
    const [rotation, setRotation] = useState(0);
    return (
        <section className={`${surface} overflow-hidden`}>
            <div className="flex flex-wrap items-center justify-between gap-2 border-b border-[var(--ws-line)] p-3">
                <div className="flex gap-1">
                    {[
                        { id: "iso" as const, label: "三维示意" },
                        { id: "drawing" as const, label: "二维工程图" },
                    ].map((item) => (
                        <button
                            className={`${action} !py-1.5 ${view === item.id ? "text-[var(--wb-accent)]" : subtle}`}
                            key={item.id}
                            onClick={() => setView(item.id)}
                        >
                            {item.label}
                        </button>
                    ))}
                </div>
                <button
                    className={`${action} !py-1.5`}
                    onClick={() => setRotation((value) => (value + 90) % 360)}
                >
                    <RotateRightOutlined />
                    旋转
                </button>
            </div>
            <div className="relative bg-[#101e30] p-4">
                <svg
                    className="h-[350px] w-full"
                    viewBox="0 0 600 350"
                    role="img"
                    aria-label="电机安装座演示模型，包含四个安装孔和一个型腔"
                >
                    <defs>
                        <pattern
                            id="cad-grid"
                            width="25"
                            height="25"
                            patternUnits="userSpaceOnUse"
                        >
                            <path
                                d="M 25 0 L 0 0 0 25"
                                fill="none"
                                stroke="#23384f"
                                strokeWidth="0.5"
                            />
                        </pattern>
                        <linearGradient
                            id="cad-metal"
                            x1="0"
                            y1="0"
                            x2="1"
                            y2="1"
                        >
                            <stop stopColor="#b6c9da" />
                            <stop offset="1" stopColor="#526c87" />
                        </linearGradient>
                    </defs>
                    <rect width="600" height="350" fill="url(#cad-grid)" />
                    <g transform={`translate(300 170) rotate(${rotation})`}>
                        <g
                            transform={
                                view === "iso" ? "skewY(-18) scale(1 .8)" : ""
                            }
                        >
                            {view === "iso" && (
                                <>
                                    <path
                                        d="M-180 110 L-180 140 L180 140 L180 110Z"
                                        fill="#3c536c"
                                        stroke="#b8cee0"
                                    />
                                    <path
                                        d="M180 -110 L205 -90 L205 130 L180 140Z"
                                        fill="#283f58"
                                        stroke="#9ab5ce"
                                    />
                                </>
                            )}
                            <rect
                                x="-180"
                                y="-110"
                                width="360"
                                height="220"
                                rx="15"
                                fill={
                                    view === "iso"
                                        ? "url(#cad-metal)"
                                        : "#122a40"
                                }
                                stroke={
                                    highlight === "bounds"
                                        ? "#f6b658"
                                        : "#b8d9ed"
                                }
                                strokeWidth="2"
                                onClick={() => onFeature("bounds")}
                                className="cursor-pointer"
                            />
                            <rect
                                x="-88"
                                y="-53"
                                width="176"
                                height="106"
                                rx="13"
                                fill="#243b52"
                                stroke={
                                    highlight === "pocket"
                                        ? "#f6b658"
                                        : "#8eabbf"
                                }
                                strokeWidth="3"
                                onClick={() => onFeature("pocket")}
                                className="cursor-pointer"
                            />
                            <rect
                                x="-77"
                                y="-41"
                                width="154"
                                height="83"
                                rx="9"
                                fill="#1c3148"
                                opacity=".6"
                            />
                            {[
                                [-140, -72],
                                [140, -72],
                                [-140, 72],
                                [140, 72],
                            ].map(([x, y], i) => (
                                <g
                                    key={i}
                                    onClick={() => onFeature("holes")}
                                    className="cursor-pointer"
                                >
                                    <ellipse
                                        cx={x}
                                        cy={y}
                                        rx="17"
                                        ry="17"
                                        fill="#14263b"
                                        stroke={
                                            highlight === "holes"
                                                ? "#f6b658"
                                                : "#d4e6f1"
                                        }
                                        strokeWidth="3"
                                    />
                                    <path
                                        d={`M${x - 24} ${y} h48 M${x} ${y - 24} v48`}
                                        stroke="#77b9d4"
                                        strokeWidth=".7"
                                    />
                                </g>
                            ))}
                        </g>
                    </g>
                    {view === "drawing" && (
                        <g
                            stroke="#54c7d5"
                            fill="#54c7d5"
                            fontSize="12"
                            fontFamily="sans-serif"
                        >
                            <path
                                d="M120 295H480 M120 280V305 M480 280V305 M87 60V280 M75 60H100 M75 280H100"
                                fill="none"
                            />
                            <text x="290" y="315">
                                120
                            </text>
                            <text x="63" y="175">
                                80
                            </text>
                            <text x="450" y="45">
                                4 × Ø8 ±0.02
                            </text>
                            <path d="M470 50 L440 85" />
                        </g>
                    )}
                    <g stroke="#5d91b0" strokeWidth="2">
                        <path d="M35 310h35 M35 310v-35 M35 310l-14 15" />
                    </g>
                    <text x="76" y="314" fill="#b5cddd" fontSize="11">
                        X
                    </text>
                    <text x="31" y="267" fill="#b5cddd" fontSize="11">
                        Y
                    </text>
                </svg>
                <span className="absolute bottom-3 right-4 text-[10px] text-slate-400">
                    {part.number} · 示例模型 · 非 CAD 解析结果
                </span>
            </div>
            <div
                className={`flex flex-wrap items-center justify-between gap-2 px-4 py-3 text-[10px] ${subtle}`}
            >
                <span>点击孔、型腔或外形，联动查看特征。</span>
                <span>mm / 版本 {part.revision}</span>
            </div>
        </section>
    );
}
