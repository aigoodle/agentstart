import type { QuoteInput } from "./model";

export type Stage = "drawing" | "review" | "process" | "quote";
export type FeatureId = "bounds" | "holes" | "pocket" | "finish";
export const stages: { id: Stage; label: string }[] = [
    { id: "drawing", label: "图纸" },
    { id: "review", label: "特征复核" },
    { id: "process", label: "工艺" },
    { id: "quote", label: "报价" },
];
export const features: {
    id: FeatureId;
    title: string;
    value: string;
    source: string;
}[] = [
    {
        id: "bounds",
        title: "外形尺寸",
        value: "120 × 80 × 20 mm",
        source: "示例图纸 P1 · 主视图 / 侧视图",
    },
    {
        id: "holes",
        title: "安装通孔",
        value: "4 × Ø8 ±0.02 mm",
        source: "示例图纸 P1 · 孔径标注",
    },
    {
        id: "pocket",
        title: "矩形型腔",
        value: "深度 8 mm · 内角 R4",
        source: "示例图纸 P1 · 型腔详图",
    },
    {
        id: "finish",
        title: "表面处理",
        value: "需人工确认",
        source: "示例图纸 P1 · 技术要求待补充",
    },
];
export interface AgentMessage {
    id: number;
    role: "assistant" | "user";
    text: string;
    artifact?: "features" | "process" | "quote";
    version?: number;
}
export interface QuoteVersion {
    version: number;
    input: QuoteInput;
}
export interface Run {
    id: number;
    kind: "analysis" | "process" | "quote";
    progress: number;
}
export interface WorkflowState {
    stage: Stage;
    file: { name: string; size: number; sample: boolean } | null;
    analyzed: boolean;
    checked: FeatureId[];
    finish: "anodize" | "plain" | null;
    reviewed: boolean;
    processReady: boolean;
    processApproved: boolean;
    input: QuoteInput;
    versions: QuoteVersion[];
    messages: AgentMessage[];
    run: Run | null;
    serial: number;
    highlight: FeatureId;
}
export type WorkflowAction =
    | { type: "attach"; name: string; size: number; sample: boolean }
    | { type: "analyze" }
    | { type: "tick"; id: number; progress: number }
    | { type: "done"; id: number }
    | { type: "cancel" }
    | { type: "stage"; stage: Stage }
    | { type: "feature"; id: FeatureId }
    | { type: "check"; id: FeatureId }
    | { type: "check-clear" }
    | { type: "finish"; value: "anodize" | "plain" }
    | { type: "parameters"; patch: Partial<QuoteInput> }
    | { type: "process" }
    | { type: "quote" }
    | { type: "say"; text: string }
    | { type: "reset"; input: QuoteInput };

export function initialWorkflow(input: QuoteInput): WorkflowState {
    return {
        stage: "drawing",
        file: null,
        analyzed: false,
        checked: [],
        finish: null,
        reviewed: false,
        processReady: false,
        processApproved: false,
        input: { ...input },
        versions: [],
        run: null,
        serial: 0,
        highlight: "holes",
        messages: [
            {
                id: 1,
                role: "assistant",
                text: "你好，我是制造工程智能体。我们可以一起把图纸整理成可复核的工艺和报价。先打开示例图纸，我会找出特征与待确认项，再请你做关键决定。",
            },
        ],
    };
}
function message(
    state: WorkflowState,
    role: AgentMessage["role"],
    text: string,
    artifact?: AgentMessage["artifact"],
): WorkflowState {
    const id = (state.messages.at(-1)?.id ?? 0) + 1;
    return {
        ...state,
        messages: [
            ...state.messages.slice(-59),
            {
                id,
                role,
                text,
                artifact,
                version:
                    artifact === "quote"
                        ? state.versions.at(-1)?.version
                        : undefined,
            },
        ],
    };
}
function reply(state: WorkflowState, text: string) {
    return message(state, "assistant", text);
}
function start(
    state: WorkflowState,
    kind: Run["kind"],
    text: string,
): WorkflowState {
    const serial = state.serial + 1;
    return {
        ...reply(state, text),
        serial,
        run: { id: serial, kind, progress: 0 },
    };
}
export function quoteSignature(input: QuoteInput) {
    return [
        input.material,
        input.quantity,
        input.minutes,
        input.hourlyRate,
        input.margin,
        input.setup,
        input.finish,
    ].join("|");
}
export function currentQuote(state: WorkflowState) {
    const last = state.versions.at(-1);
    return (
        !!last &&
        state.processApproved &&
        state.reviewed &&
        quoteSignature(last.input) === quoteSignature(state.input)
    );
}
function validInput(input: QuoteInput) {
    return (
        ["6061", "45", "304"].includes(input.material) &&
        Number.isInteger(input.quantity) &&
        input.quantity >= 1 &&
        input.quantity <= 100000 &&
        [
            input.minutes,
            input.hourlyRate,
            input.margin,
            input.setup,
            input.finish,
        ].every(Number.isFinite) &&
        input.minutes > 0 &&
        input.hourlyRate >= 0 &&
        input.margin >= 0 &&
        input.margin < 95 &&
        input.setup >= 0 &&
        input.finish >= 0
    );
}
function parameters(
    state: WorkflowState,
    patch: Partial<QuoteInput>,
): WorkflowState {
    const input = { ...state.input, ...patch };
    if (!validInput(input))
        return reply(
            state,
            "参数没有应用。批量需为 1–100000 的整数，工时需大于 0，费率非负，毛利率需在 0–95% 之间。",
        );
    const processChanged =
        input.material !== state.input.material ||
        input.minutes !== state.input.minutes ||
        input.finish !== state.input.finish;
    const invalidFinish =
        input.material !== "6061" && state.finish === "anodize";
    return {
        ...state,
        input: invalidFinish ? { ...input, finish: 0 } : input,
        finish: invalidFinish ? null : state.finish,
        checked: invalidFinish
            ? state.checked.filter((id) => id !== "finish")
            : state.checked,
        reviewed:
            input.material !== state.input.material ? false : state.reviewed,
        processReady: processChanged ? false : state.processReady,
        processApproved: processChanged ? false : state.processApproved,
    };
}
export function workflowReducer(
    state: WorkflowState,
    action: WorkflowAction,
): WorkflowState {
    if (action.type === "reset")
        return { ...initialWorkflow(action.input), serial: state.serial + 1 };
    if (action.type === "tick")
        return state.run?.id === action.id
            ? { ...state, run: { ...state.run, progress: action.progress } }
            : state;
    if (action.type === "done") {
        if (!state.run || state.run.id !== action.id) return state;
        const kind = state.run.kind;
        state = { ...state, run: null };
        if (kind === "analysis")
            return message(
                { ...state, analyzed: true, stage: "review" },
                "assistant",
                "示例特征已整理：外形、4 个安装孔和 1 处型腔。孔径公差为 ±0.02 mm，需要保留精加工与检验。表面处理缺少明确要求，请先选择处理方式，再逐项核对；我不会替你默认确认。",
                "features",
            );
        if (kind === "process")
            return message(
                { ...state, processReady: true, stage: "process" },
                "assistant",
                `工艺草案已更新：先建立基准，再铣削型腔、精加工与钻铰孔，最后检验${state.finish === "anodize" ? "并做阳极氧化" : "；按你的确认不做表面处理"}。机加工合计 ${state.input.minutes} 分钟/件，准备费另按批次分摊。请审核工序与工时，确认后我再计算报价。`,
                "process",
            );
        const version = (state.versions.at(-1)?.version ?? 0) + 1;
        return message(
            {
                ...state,
                stage: "quote",
                versions: [
                    ...state.versions,
                    { version, input: { ...state.input } },
                ],
            },
            "assistant",
            `报价 V${version} 已整理，按 ${state.input.quantity} 件、${state.input.minutes} 分钟/件和 ${state.input.margin}% 目标毛利率计算。请查看成本明细${version > 1 ? "与上一版差异" : "与计算假设"}。你可以继续让我调整批量；草稿不会对外发送。`,
            "quote",
        );
    }
    if (action.type === "cancel") {
        if (!state.run) return state;
        return reply(
            { ...state, run: null },
            "已停止本次演示任务，已确认的信息和历史报价仍保留。你可以调整输入后重试。",
        );
    }
    if (action.type === "stage") return { ...state, stage: action.stage };
    if (state.run) return state;
    switch (action.type) {
        case "attach": {
            const clean = initialWorkflow(state.input);
            return message(
                {
                    ...clean,
                    serial: state.serial,
                    file: {
                        name: action.name,
                        size: action.size,
                        sample: action.sample,
                    },
                },
                "user",
                action.sample
                    ? `请分析这份电机安装座示例图纸，按 ${state.input.quantity} 件准备工艺和报价。`
                    : `已登记附件 ${action.name}。请用内置示例演示后续流程。`,
            );
        }
        case "analyze":
            if (!state.file)
                return reply(
                    state,
                    "请先打开示例图纸，或登记一个本地 CAD / PDF 文件。",
                );
            return start(
                {
                    ...state,
                    analyzed: false,
                    checked: [],
                    reviewed: false,
                    processReady: false,
                    processApproved: false,
                    stage: "drawing",
                },
                "analysis",
                state.file.sample
                    ? "我会先检查示例图纸的尺寸、加工特征与技术要求。整理完成后，把需要你判断的项目单独列出来。"
                    : "附件名称已登记；当前不会解析该文件。我将使用标明的内置图纸演示特征复核流程。",
            );
        case "feature":
            return reply(
                {
                    ...state,
                    highlight: action.id,
                    stage: state.analyzed ? "review" : "drawing",
                },
                {
                    bounds: "已定位示例外形尺寸 120 × 80 × 20 mm。报价以该尺寸的毛坯重量计算材料费用，材料损耗系数暂按 1.15；真实下料余量需要另行核对。",
                    holes: "已定位示例安装孔标注：4 × Ø8 ±0.02 mm，允许范围 7.98–8.02 mm。请确认孔径要求，工艺会保留钻铰与终检。",
                    pocket: "已定位示例型腔：深度 8 mm、内角 R4。工艺草案采用粗铣和精铣；真实刀具可达性与装夹还需要工程师审核。",
                    finish: state.finish
                        ? `这项要求由你人工确认，当前选择${state.finish === "anodize" ? "本色阳极氧化，演示费用 ¥12/件" : "不做表面处理，费用 ¥0/件"}。修改后会撤销工艺确认并使旧报价失效。`
                        : "示例图纸的表面处理要求尚待补充。我已定位技术要求区域；请选择处理方式后再勾选确认，这项决定将影响工艺与单价。",
                }[action.id],
            );
        case "check": {
            if (!state.analyzed || (action.id === "finish" && !state.finish))
                return state;
            return {
                ...state,
                checked: state.checked.includes(action.id)
                    ? state.checked.filter((id) => id !== action.id)
                    : [...state.checked, action.id],
                reviewed: false,
                processReady: false,
                processApproved: false,
            };
        }
        case "check-clear":
            return state.analyzed
                ? {
                      ...state,
                      checked: state.finish
                          ? features.map((f) => f.id)
                          : ["bounds", "holes", "pocket"],
                      reviewed: false,
                      processReady: false,
                      processApproved: false,
                  }
                : state;
        case "finish": {
            if (!state.analyzed)
                return reply(
                    state,
                    "请先完成图纸示例分析，再确认表面处理要求。",
                );
            if (action.value === "anodize" && state.input.material !== "6061")
                return reply(
                    state,
                    "本例的阳极氧化选项仅适用于铝合金。当前材料请重新确认表面要求；演示可选择不做处理，其他处理方式需工程师另行评估。",
                );
            const next = parameters(state, {
                finish: action.value === "anodize" ? 12 : 0,
            });
            return reply(
                {
                    ...next,
                    finish: action.value,
                    checked: next.checked.filter((id) => id !== "finish"),
                    reviewed: false,
                    processReady: false,
                    processApproved: false,
                },
                action.value === "anodize"
                    ? "已按你的选择采用本色阳极氧化，演示外协费用为 ¥12/件。请核对该要求；后续工艺和报价都会采用这项决定。"
                    : "已按你的选择取消表面处理，相关费用为 ¥0/件。我会在工艺中移除阳极氧化，旧报价仍保留供对比。",
            );
        }
        case "parameters":
            return parameters(state, action.patch);
        case "process":
            if (
                !state.analyzed ||
                state.checked.length !== features.length ||
                !state.finish
            )
                return reply(
                    { ...state, stage: "review" },
                    "还不能生成工艺。请先选择表面处理方式，并完成 4 项特征复核。",
                );
            return start(
                {
                    ...state,
                    reviewed: true,
                    processReady: false,
                    processApproved: false,
                    stage: "process",
                },
                "process",
                "收到，特征复核已确认。我正在把尺寸、公差与处理要求关联到加工工序，并估算机加工时间。",
            );
        case "quote":
            if (!state.reviewed || !state.processReady)
                return reply(
                    { ...state, stage: "process" },
                    "请先完成特征复核并生成当前参数下的工艺草案，审核后才能报价。",
                );
            return start(
                { ...state, processApproved: true, stage: "quote" },
                "quote",
                "工艺已由你确认。我会核算材料、机加工、批次准备费、表面处理与检验，再按目标毛利率整理报价。",
            );
        case "say":
            return conversation(state, action.text.trim());
    }
}

/** Limited local intents for an honest, reproducible frontend prototype. */
function conversation(state: WorkflowState, text: string): WorkflowState {
    if (!text || text.length > 1000) return state;
    state = message(state, "user", text);
    const quantity = text.match(
        /(?:批量|数量|改为|改成|按)?\s*(-?\d+(?:\.\d+)?)\s*(?:件|个|套)/,
    );
    const margin = text.match(
        /毛利(?:率)?\s*(?:改为|改成|为|到)?\s*(-?\d+(?:\.\d+)?)\s*%?/,
    );
    const material = /304/.test(text)
        ? "304"
        : /45\s*钢/.test(text)
          ? "45"
          : /6061/.test(text)
            ? "6061"
            : undefined;
    if (quantity || margin || material) {
        const patch: Partial<QuoteInput> = {};
        if (quantity) patch.quantity = Number(quantity[1]);
        if (margin) patch.margin = Number(margin[1]);
        if (material && material !== state.input.material) {
            patch.material = material;
            patch.minutes =
                material === "304" ? 28 : material === "45" ? 22 : 15;
        }
        const next = parameters(state, patch);
        if (next.input === state.input) return next;
        state = reply(
            next,
            `已更新：批量 ${next.input.quantity} 件、材料 ${next.input.material}、毛利率 ${next.input.margin}%。${material ? "材料变化会影响工时，需要重新复核并确认工艺。" : "历史版本保留，新的报价会采用当前参数。"}${state.finish === "anodize" && !next.finish ? " 原铝件的阳极氧化要求已撤回，请重新选择表面处理。" : ""}`,
        );
        return state.processApproved
            ? workflowReducer(state, { type: "quote" })
            : {
                  ...state,
                  stage: state.analyzed
                      ? state.reviewed
                          ? "process"
                          : "review"
                      : "drawing",
              };
    }
    if (/不做表面|不处理|取消.*(氧化|表面)/.test(text))
        return workflowReducer(state, { type: "finish", value: "plain" });
    if (/阳极|氧化/.test(text))
        return workflowReducer(state, { type: "finish", value: "anodize" });
    if (/孔|公差/.test(text))
        return reply(
            {
                ...state,
                highlight: "holes",
                stage: state.analyzed ? "review" : "drawing",
            },
            "已定位示例图纸的安装孔。标注为 4 × Ø8 ±0.02 mm，允许直径范围 7.98–8.02 mm。工艺草案保留钻铰工序，检验按该公差判定；这里的标注来自内置示例。",
        );
    if (/全部|明确项/.test(text) && /核对|确认/.test(text))
        return reply(
            workflowReducer(state, { type: "check-clear" }),
            state.analyzed
                ? "已勾选当前明确的特征。表面处理需要先由你选择；完整复核后可生成工艺。"
                : "请先运行示例图纸分析，得到特征清单后再复核。",
        );
    if (/为什么|解释|依据|成本构成/.test(text))
        return reply(
            state,
            /工艺/.test(text)
                ? `这条示例工艺先建立装夹基准，再加工型腔与安装孔，目的是保留精加工和孔径公差检验。当前机加工按 ${state.input.minutes} 分钟/件估算，仍需工程师结合设备和刀具审核。`
                : "演示成本由材料损耗、机加工、准备费分摊、表面处理和检验构成。单价 = 单件成本 ÷（1 − 毛利率）。增加批量会降低每件分摊的 ¥220 批次准备费，不会自动降低材料或加工费率。",
        );
    if (/工艺/.test(text) && /确认/.test(text))
        return workflowReducer(state, { type: "quote" });
    if (/工艺/.test(text) && /生成|规划|重新/.test(text))
        return workflowReducer(state, { type: "process" });
    if (/报价|对比|版本/.test(text)) {
        if (/对比|版本/.test(text))
            return reply(
                { ...state, stage: "quote" },
                state.versions.length > 1
                    ? "右侧保留了每个报价版本，展开“版本记录”可对比批量、材料与单价变化。"
                    : "当前还没有两个报价版本。生成首版后，试试“改为 200 件重新报价”，就能看到差异。",
            );
        return workflowReducer(state, { type: "quote" });
    }
    if (/分析|提取|开始/.test(text))
        return workflowReducer(state, { type: "analyze" });
    return reply(
        state,
        "这条需求已留在对话中。当前是本地交互演示，我支持定位孔公差、核对特征、选择表面处理、生成工艺，以及修改批量、材料和毛利率。例如：“改为 200 件重新报价”或“材料改为 304”。其他要求需要后续接入真实智能体处理。",
    );
}
