import { useState } from "react";
import { useWorkspaceNavigation } from "../../platform/navigation";
import DemoHeading from "../../platform/ui/DemoHeading";
import { action, field, subtle, surface } from "../../platform/ui/demo-styles";
import PartViewer from "./PartViewer";

export default function BomPage() {
    const { navigate } = useWorkspaceNavigation();
    const [quantity, setQuantity] = useState(80);
    const [highlight, setHighlight] = useState("holes");
    return (
        <div className="business-page business-page-engineering">
            <DemoHeading
                category="工程技术"
                title="装配 BOM 核对"
                description="预置装配结构与批量用量演示，不解析上传文件。"
            />
            <button
                className={`${action} mb-5`}
                onClick={() => navigate("cad-extract")}
            >
                打开图纸制造智能体
            </button>
            <div className="grid gap-5 xl:grid-cols-2">
                <PartViewer highlight={highlight} onFeature={setHighlight} />
                <section className={`${surface} p-5`}>
                    <h2 className="text-base font-semibold">演示装配 BOM</h2>
                    <label className="mt-4 flex items-center gap-3 text-sm">
                        装配批量
                        <input
                            type="number"
                            aria-label="BOM 装配批量"
                            min={1}
                            max={100000}
                            step={1}
                            className={`${field} !w-32`}
                            value={quantity}
                            onWheel={(event) => event.currentTarget.blur()}
                            onChange={(event) =>
                                setQuantity(
                                    Math.max(
                                        1,
                                        Math.min(
                                            100000,
                                            Math.trunc(
                                                Number(event.target.value),
                                            ) || 1,
                                        ),
                                    ),
                                )
                            }
                        />
                    </label>
                    <div className="mt-4 overflow-x-auto">
                        <table className="w-full min-w-[390px] text-left text-sm">
                            <thead className={subtle}>
                                <tr>
                                    {["物料", "类型", "单套用量", "总需求"].map(
                                        (item) => (
                                            <th
                                                className="whitespace-nowrap border-b border-[var(--ws-line)] py-3 pr-3 text-xs font-normal"
                                                key={item}
                                            >
                                                {item}
                                            </th>
                                        ),
                                    )}
                                </tr>
                            </thead>
                            <tbody>
                                {[
                                    {
                                        name: "电机安装座 JX-2048-A",
                                        type: "自制件",
                                        count: 1,
                                    },
                                    {
                                        name: "底板 JX-2049-A",
                                        type: "自制件",
                                        count: 1,
                                    },
                                    {
                                        name: "内六角螺栓 M8×20",
                                        type: "标准件",
                                        count: 4,
                                    },
                                ].map((item) => (
                                    <tr key={item.name}>
                                        <td className="whitespace-nowrap py-4 pr-3">
                                            {item.name}
                                        </td>
                                        <td className="pr-3">{item.type}</td>
                                        <td>{item.count}</td>
                                        <td className="tabular-nums">
                                            {item.count * quantity}
                                        </td>
                                    </tr>
                                ))}
                            </tbody>
                        </table>
                    </div>
                    <p className={`mt-4 text-xs leading-7 ${subtle}`}>
                        这是预置装配结构，不是 SolidWorks 装配文件的解析结果。
                    </p>
                </section>
            </div>
        </div>
    );
}
