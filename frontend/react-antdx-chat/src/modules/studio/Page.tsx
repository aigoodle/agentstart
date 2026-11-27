import { useEffect, useRef, useState } from "react";
import {
    DownloadOutlined,
    ExpandOutlined,
    PictureOutlined,
    PlayCircleOutlined,
    ThunderboltOutlined,
    UploadOutlined,
} from "@ant-design/icons";
import { Modal } from "antd";
import { useWorkspaceNavigation } from "../../platform/navigation";
import DemoHeading from "../../platform/ui/DemoHeading";
import {
    action,
    accentAction,
    field,
    subtle,
    surface,
} from "../../platform/ui/demo-styles";
import { scenarios, validateStudioInput } from "./model";
import { imageAsset, videoAsset } from "./assets";
import type { PreviewJob } from "./model";
export default function StudioPage() {
    const { location, navigate } = useWorkspaceNavigation();
    const scenario =
        scenarios.find((item) => item.path === location.path) || scenarios[0];
    const [prompt, setPrompt] = useState(scenario.prompt);
    const [ratio, setRatio] = useState(scenario.ratio);
    const [duration, setDuration] = useState(5);
    const [style, setStyle] = useState("商业摄影");
    const [reference, setReference] = useState<{
        url: string;
        name: string;
        local: boolean;
    } | null>(
        scenario.mode === "image-video"
            ? { url: imageAsset, name: "内置产品首帧", local: false }
            : scenario.mode === "remix"
              ? { url: videoAsset(5), name: "内置演示原片", local: false }
              : null,
    );
    const [jobs, setJobs] = useState<PreviewJob[]>([]);
    const [active, setActive] = useState<PreviewJob | null>(null);
    const [status, setStatus] = useState<"idle" | "planning" | "preview">(
        "idle",
    );
    const [error, setError] = useState("");
    const [expanded, setExpanded] = useState(false);
    const timers = useRef<ReturnType<typeof setTimeout>[]>([]);
    const localUrl = useRef<string | null>(null);
    useEffect(
        () => () => {
            timers.current.forEach(clearTimeout);
            if (localUrl.current) URL.revokeObjectURL(localUrl.current);
        },
        [],
    );
    const isImage = scenario.mode === "image";
    const needsReference =
        scenario.mode === "image-video" || scenario.mode === "remix";
    const output = active || {
        id: "sample",
        prompt: scenario.prompt,
        mode: scenario.mode,
        ratio: scenario.ratio,
        duration: 5,
        style: "商业摄影",
        createdAt: "内置示例",
    };
    const generate = () => {
        const warning = validateStudioInput(scenario.mode, prompt, !!reference);
        if (warning) {
            setError(warning);
            return;
        }
        setError("");
        setStatus("planning");
        const job: PreviewJob = {
            id: `DEMO-${Date.now()}`,
            prompt: prompt.trim(),
            mode: scenario.mode,
            ratio,
            duration,
            style,
            createdAt: new Date().toLocaleTimeString("zh-CN", {
                hour: "2-digit",
                minute: "2-digit",
                timeZone: "Asia/Shanghai",
            }),
        };
        timers.current.push(setTimeout(() => setStatus("preview"), 600));
        timers.current.push(
            setTimeout(() => {
                setActive(job);
                setJobs((current) => [job, ...current].slice(0, 12));
                setStatus("idle");
            }, 1500),
        );
    };
    const imageView = (
        <img
            src={imageAsset}
            alt="内置柑橘气泡水商业摄影示例"
            className="h-full w-full object-cover"
            style={{
                filter:
                    output.style === "胶片质感"
                        ? "sepia(.25) contrast(1.08)"
                        : output.style === "冷调产品"
                          ? "hue-rotate(14deg) saturate(.7)"
                          : undefined,
            }}
        />
    );
    return (
        <div className="mx-auto max-w-[1700px] p-4 md:p-7">
            <DemoHeading
                category="内容创作 / 创作工作室"
                title={scenario.label}
                description={scenario.description}
            />
            <nav
                className="mb-5 flex gap-2 overflow-x-auto pb-2"
                aria-label="创作场景"
            >
                {scenarios.map((item) => (
                    <button
                        key={item.id}
                        aria-current={
                            item.id === scenario.id ? "page" : undefined
                        }
                        className={`${action} shrink-0 ${item.id === scenario.id ? "border-[var(--wb-accent)] text-[var(--wb-accent)]" : subtle}`}
                        onClick={() => navigate(item.id)}
                    >
                        {item.label}
                    </button>
                ))}
            </nav>
            <div className="grid min-w-0 items-start gap-5 lg:grid-cols-[320px_minmax(0,1fr)]">
                <section className={`${surface} p-5`}>
                    <h2 className="text-sm font-semibold">创作输入</h2>
                    <label className="mt-4 block text-xs">
                        描述你的画面
                        <textarea
                            aria-label="创作提示词"
                            className={`${field} mt-2 min-h-36 resize-y leading-6`}
                            value={prompt}
                            onChange={(event) => setPrompt(event.target.value)}
                            maxLength={2000}
                            placeholder="主体、场景、光线与镜头运动…"
                        />
                    </label>
                    {needsReference && (
                        <div className="mt-4">
                            <div className="mb-2 flex justify-between text-xs">
                                <span>
                                    {scenario.mode === "remix"
                                        ? "原始视频"
                                        : "参考首帧"}
                                </span>
                                <button
                                    className="text-[var(--wb-accent)]"
                                    onClick={() =>
                                        setReference({
                                            url:
                                                scenario.mode === "remix"
                                                    ? videoAsset(5)
                                                    : imageAsset,
                                            name: "内置演示素材",
                                            local: false,
                                        })
                                    }
                                >
                                    使用演示素材
                                </button>
                            </div>
                            {reference && (
                                <div className="overflow-hidden rounded-lg border border-[var(--ws-line)]">
                                    {scenario.mode === "remix" ? (
                                        <video
                                            key={reference.url}
                                            src={reference.url}
                                            controls
                                            muted
                                            preload="metadata"
                                            className="aspect-video w-full object-cover"
                                        />
                                    ) : (
                                        <img
                                            src={reference.url}
                                            alt="用户选择的参考首帧"
                                            className="aspect-video w-full object-cover"
                                        />
                                    )}
                                    <p
                                        className={`truncate px-2 py-1.5 text-[10px] ${subtle}`}
                                    >
                                        {reference.name}
                                    </p>
                                </div>
                            )}
                            <label
                                className={`${action} mt-2 w-full cursor-pointer`}
                            >
                                <UploadOutlined />
                                选择本地
                                {scenario.mode === "remix" ? "视频" : "图片"}
                                <input
                                    className="hidden"
                                    type="file"
                                    aria-label="上传创作参考素材"
                                    accept={
                                        scenario.mode === "remix"
                                            ? "video/*"
                                            : "image/*"
                                    }
                                    onChange={(event) => {
                                        const file = event.target.files?.[0];
                                        if (!file) return;
                                        const expected =
                                            scenario.mode === "remix"
                                                ? "video/"
                                                : "image/";
                                        if (!file.type.startsWith(expected)) {
                                            setError(
                                                "请选择正确格式的参考素材。",
                                            );
                                            return;
                                        }
                                        if (localUrl.current)
                                            URL.revokeObjectURL(
                                                localUrl.current,
                                            );
                                        const url = URL.createObjectURL(file);
                                        localUrl.current = url;
                                        setReference({
                                            url,
                                            name: file.name,
                                            local: true,
                                        });
                                    }}
                                />
                            </label>
                        </div>
                    )}
                    <div className="mt-4 grid grid-cols-2 gap-3">
                        <label className="text-xs">
                            画幅
                            <select
                                aria-label="创作画幅"
                                className={`${field} mt-2`}
                                value={ratio}
                                onChange={(event) =>
                                    setRatio(event.target.value)
                                }
                            >
                                {["16:9", "9:16", "1:1", "3:4"].map((value) => (
                                    <option key={value}>{value}</option>
                                ))}
                            </select>
                        </label>
                        <label className="text-xs">
                            {isImage ? "视觉方向" : "片段时长"}
                            {isImage ? (
                                <select
                                    aria-label="视觉方向"
                                    className={`${field} mt-2`}
                                    value={style}
                                    onChange={(event) =>
                                        setStyle(event.target.value)
                                    }
                                >
                                    {["商业摄影", "胶片质感", "冷调产品"].map(
                                        (value) => (
                                            <option key={value}>{value}</option>
                                        ),
                                    )}
                                </select>
                            ) : (
                                <select
                                    aria-label="片段时长"
                                    className={`${field} mt-2`}
                                    value={duration}
                                    onChange={(event) =>
                                        setDuration(Number(event.target.value))
                                    }
                                >
                                    <option value={5}>5 秒</option>
                                    <option value={10}>10 秒</option>
                                </select>
                            )}
                        </label>
                    </div>
                    {error && (
                        <p role="alert" className="mt-3 text-xs text-rose-500">
                            {error}
                        </p>
                    )}
                    <button
                        disabled={status !== "idle"}
                        className={`${accentAction} mt-5 w-full`}
                        onClick={generate}
                    >
                        <ThunderboltOutlined />
                        {status === "idle"
                            ? "生成演示预览"
                            : status === "planning"
                              ? "整理创作参数…"
                              : "准备示例预览…"}
                    </button>
                    <p className={`mt-3 text-[10px] leading-6 ${subtle}`}>
                        当前不会调用模型。输入保留在本地任务中，结果使用内置示例，不随提示词重新生成。
                    </p>
                </section>
                <div className="min-w-0 space-y-5">
                    <section className={`${surface} overflow-hidden`}>
                        <div className="flex flex-wrap items-center justify-between gap-3 p-4">
                            <div>
                                <h2 className="text-sm font-semibold">
                                    {active ? "演示任务预览" : "内置作品示例"}
                                </h2>
                                <p className={`mt-1 text-[10px] ${subtle}`}>
                                    {isImage
                                        ? "AI 创作静物样片"
                                        : "由静帧制作的镜头运动样片"}{" "}
                                    · {output.ratio} ·{" "}
                                    {isImage
                                        ? output.style
                                        : `${output.duration} 秒`}
                                </p>
                            </div>
                            <div className="flex gap-2">
                                <button
                                    aria-label="放大作品预览"
                                    className={action}
                                    onClick={() => setExpanded(true)}
                                >
                                    <ExpandOutlined />
                                </button>
                                <a
                                    className={action}
                                    href={
                                        isImage
                                            ? imageAsset
                                            : videoAsset(output.duration)
                                    }
                                    download={
                                        isImage
                                            ? "citrus-demo.png"
                                            : "citrus-demo.mp4"
                                    }
                                >
                                    <DownloadOutlined />
                                    下载样片
                                </a>
                            </div>
                        </div>
                        <div className="grid min-h-[300px] place-items-center bg-[#101822] p-4 md:p-6">
                            <div
                                className="w-full overflow-hidden rounded-md shadow-2xl"
                                style={{
                                    aspectRatio: output.ratio.replace(":", "/"),
                                    maxHeight: "480px",
                                    maxWidth:
                                        output.ratio === "9:16" ||
                                        output.ratio === "3:4"
                                            ? "340px"
                                            : undefined,
                                }}
                            >
                                {isImage ? (
                                    imageView
                                ) : (
                                    <video
                                        key={`${output.id}-${output.duration}`}
                                        className="h-full w-full object-cover"
                                        src={videoAsset(output.duration)}
                                        poster={imageAsset}
                                        controls
                                        playsInline
                                        loop
                                        preload="metadata"
                                        aria-label="内置演示短片预览"
                                    />
                                )}
                            </div>
                        </div>
                        <div className="flex items-start gap-2 p-4 text-xs">
                            <span className="text-[var(--wb-accent)]">
                                {isImage ? (
                                    <PictureOutlined />
                                ) : (
                                    <PlayCircleOutlined />
                                )}
                            </span>
                            <p className={`line-clamp-2 leading-6 ${subtle}`}>
                                {output.prompt}
                            </p>
                        </div>
                    </section>
                    {scenario.mode === "remix" && (
                        <p
                            className={`rounded-lg bg-amber-500/10 p-3 text-[11px] leading-6 ${subtle}`}
                        >
                            左侧可播放你选择的原片，右侧为固定演示结果。未对上传的视频执行风格迁移或模型处理。
                        </p>
                    )}
                    {scenario.mode === "storyboard" && (
                        <section className={`${surface} p-4`}>
                            <h2 className="text-sm font-semibold">
                                三镜头分镜草案
                            </h2>
                            <div className="mt-4 grid gap-3 sm:grid-cols-3">
                                {[
                                    "环境建立 / 阳光与展台",
                                    "产品特写 / 水珠与柑橘",
                                    "品牌收尾 / 保留文案区",
                                ].map((shot, i) => (
                                    <div
                                        className="rounded-lg border border-[var(--ws-line)] p-3"
                                        key={shot}
                                    >
                                        <span className="text-[10px] text-[var(--wb-accent)]">
                                            镜头 {i + 1}
                                        </span>
                                        <p className="mt-2 text-xs leading-6">
                                            {shot}
                                        </p>
                                    </div>
                                ))}
                            </div>
                            <p className={`mt-3 text-[10px] ${subtle}`}>
                                预置分镜草案，不会根据输入自动改写。
                            </p>
                        </section>
                    )}
                    <section className={`${surface} p-4`}>
                        <div className="flex justify-between">
                            <h2 className="text-sm font-semibold">
                                本次创作记录
                            </h2>
                            <span className={`text-[10px] ${subtle}`}>
                                {jobs.length} 个演示任务
                            </span>
                        </div>
                        {jobs.length ? (
                            <div className="mt-4 grid gap-3 sm:grid-cols-3">
                                {jobs.map((job) => (
                                    <button
                                        key={job.id}
                                        className={`overflow-hidden rounded-lg border text-left ${active?.id === job.id ? "border-[var(--wb-accent)]" : "border-[var(--ws-line)]"}`}
                                        onClick={() => setActive(job)}
                                    >
                                        <img
                                            className="aspect-video w-full object-cover"
                                            src={imageAsset}
                                            alt="演示任务缩略图"
                                        />
                                        <p className="truncate px-2 pt-2 text-[11px]">
                                            {job.prompt}
                                        </p>
                                        <p
                                            className={`px-2 py-2 text-[10px] ${subtle}`}
                                        >
                                            {job.ratio} / {job.createdAt}
                                        </p>
                                    </button>
                                ))}
                            </div>
                        ) : (
                            <p className={`mt-4 text-xs ${subtle}`}>
                                点击“生成演示预览”，体验任务状态与作品切换。
                            </p>
                        )}
                    </section>
                </div>
            </div>
            <Modal
                open={expanded}
                onCancel={() => setExpanded(false)}
                title="作品预览 · 内置演示素材"
                footer={null}
                width={1000}
            >
                {isImage ? (
                    <img
                        src={imageAsset}
                        className="w-full rounded-lg"
                        alt="放大的演示作品"
                    />
                ) : (
                    <video
                        src={videoAsset(output.duration)}
                        className="w-full"
                        controls
                        playsInline
                    />
                )}
            </Modal>
        </div>
    );
}
