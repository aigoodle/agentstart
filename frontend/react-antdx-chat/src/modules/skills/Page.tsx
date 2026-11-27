import { useState } from "react";
import { ArrowRightOutlined, SearchOutlined } from "@ant-design/icons";
import { Input } from "antd";
import { empty } from "../../platform/ui/empty";
import PageFrame from "../../platform/ui/PageFrame";
import { useWorkspaceServices } from "../../platform/services";

export default function SkillsPage() {
    const { templates, onTemplate } = useWorkspaceServices();
    const [query, setQuery] = useState("");
    const [category, setCategory] = useState("全部");
    return (
        <PageFrame id="skills" breadcrumb="能力库" title="找到你的下一项超能力。" description="从一个经过整理的提示开始，补充你的需求，再交给智能体。">

                <>
                    <div className="workspace-toolbar">
                        <Input
                            aria-label="搜索能力"
                            prefix={<SearchOutlined />}
                            placeholder="搜索你想完成的工作"
                            value={query}
                            onChange={(e) => setQuery(e.target.value)}
                            allowClear
                        />
                        <span>{templates.length} 个提示模板</span>
                    </div>
                    <div
                        className="workspace-filter-tabs"
                        role="group"
                        aria-label="能力分类"
                    >
                        {[
                            "全部",
                            ...new Set(templates.map((t) => t.category)),
                        ].map((c) => (
                            <button
                                aria-pressed={category === c}
                                className={category === c ? "selected" : ""}
                                key={c}
                                onClick={() => setCategory(c)}
                            >
                                {c}
                            </button>
                        ))}
                    </div>
                    <div className="workspace-template-grid">
                        {templates
                            .filter(
                                (t) =>
                                    (category === "全部" ||
                                        t.category === category) &&
                                    (t.title + t.description).includes(query),
                            )
                            .map((t) => (
                                <button
                                    className="workspace-template-card"
                                    key={t.key}
                                    onClick={() => onTemplate(t.description)}
                                >
                                    <span className="template-icon">
                                        {t.icon}
                                    </span>
                                    <span className="template-category">
                                        {t.category}
                                    </span>
                                    <h2>{t.title}</h2>
                                    <p>{t.description}</p>
                                    <span className="quick-card-link">
                                        使用模板 <ArrowRightOutlined />
                                    </span>
                                </button>
                            ))}
                    </div>
                    {!templates.some(
                        (t) =>
                            (category === "全部" || t.category === category) &&
                            (t.title + t.description).includes(query),
                    ) &&
                        empty(
                            <SearchOutlined />,
                            "没有找到相关能力",
                            "换个关键词，或直接新建任务描述你的需求。",
                        )}
                </>
        </PageFrame>
    );
}
