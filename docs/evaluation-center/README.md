# AgentStart 评测中心设计

2026-12-16 · 初始设计与调研记录 · 示例全部为虚构数据

**已实现功能、操作步骤与接口请看 [评测中心使用指南](USAGE.md)。** 本文的现状与缺口记录了开发前的行为，交付顺序和扩展项保留供后续规划参考。

**首版要回答的决策是「改了检索策略、提示词或流程后，哪些具体问题变好了，哪些变差了，是否适合发布？」** 建议在现有 Java / Vue 平台内做评测集、执行与报告。先支持单库 RAG、Workflow 和单轮 Chatflow。Agent 工具轨迹、多轮对话、语义裁判分阶段接入。先出发布建议，验证过规则再由应用负责人选择是否强制拦截。

## 1. 用五条样例验收评测报告

[5 条评测样本](cases.jsonl) 与 [两个版本的模拟执行记录](observations.json) 可供前后端联调。场景是虚构的校园图书馆，记录来自同一份 Workflow 节点样例，K = 2。评测集只放输入与预期，模拟记录单独保存。这里的证据 ID、节点别名、工具名均为示意，不可直接指向真实应用。

| 用例 | 检索证据覆盖率（基线 → 候选） | 应用断言（基线 → 候选） | 应查什么 |
|---|---:|---|---|
| L01 本科生借期 | 1 → 1 | 通过 → 失败 | 两版都拿到本科和研究生条款。候选把 30 天答成 60 天，先看发给模型的上下文和身份条件 |
| L02 研究生借书上限 | 0 → 1 | 失败 → 通过 | 基线只找到了本科生条款，候选返回 12 本 |
| L03 补证地点和费用 | 0.5 → 1 | 失败 → 通过 | 两条证据各占一半，基线缺费用字段，候选补齐 10 元 |
| L04 免费停车券 | 单列空结果，空 → 有干扰项 | 通过 → 通过 | 候选返回无关的补证地点，应用仍明确表示无依据 |
| L05 续借时缺编号 | 不适用 | 通过 → 失败 | 两版都追问编号，候选先尝试了禁止调用的续借工具，模拟层已拦截 |

**验收值**　正例 Recall@2 从 50% 到 100%（3 题），Hit@2 从 2/3 到 3/3。无答案空返回率从 1/1 到 0/1，应用正确拒答率保持 1/1。应用硬断言通过率都是 3/5，修复 2 题、新退化 2 题、持续通过 1 题。按示例规则，L05 触发关键失败，应暂缓发布。只看平均分会漏掉这次退化。5 题仅用来验收实现，不能估算线上可靠性。

## 2. 现有能力和会影响结论的缺口

| 代码入口 | 现状 | 设计决定 |
|---|---|---|
| [RagOperationsPanel.vue](../../frontend/vue-agentstart/src/knowledge-hub/components/RagOperationsPanel.vue) · [DatasetRagOperationsController](../../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/DatasetRagOperationsController.java) | `POST /datasets/{datasetId}/rag/evaluate` 接收临时 JSON。面板会用当前策略的 topN 覆盖 JSON 中的 topK。后端从最终 evidence 取 segmentId，报告跟随请求返回 | 保留快速试算，新增「存为评测集」「批量评测」。旧请求可校验后导入，可见地显示实际 K、过滤器与生效策略 |
| [知识库评分与回归比较](../../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/eval/) · [现有测试](../../agentstart-context/agentstart-knowledge/src/test/java/io/aigoodle/knowledge/eval/RetrievalEvaluatorTest.java) | 已算 Recall、Precision、MRR、nDCG、空返回和引用，有 `RetrievalRegressionGate`。目前把负例混入正例均值，引用取请求里的 `citedSegmentIds` | 新增 `retrieval.v2` 口径与可比性检查。旧入口显式标注旧口径，保留兼容。旧报告不直接作新版基线 |
| [DefaultRagPipeline](../../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/rag/DefaultRagPipeline.java) · [AgentKnowledgeSearchTool](../../agentstart-engine/agentstart-agent/src/main/java/io/aigoodle/agent/knowledge/AgentKnowledgeSearchTool.java) | 独立评测走 `RagPipeline`，有查询计划、最终证据和阶段耗时。Agent 知识工具也走该管线，另有多次查询、去重和内容预算 | 记录最终证据和工具实际交付内容。需要解释哪一步丢了证据时，再补各阶段候选 ID 快照 |
| [工作流检索节点](../../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/node/builtin/KnowledgeRetrievalNodeExecutor.java) · [KnowledgeService](../../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/service/KnowledgeService.java) · [结果映射](../../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/node/builtin/KnowledgeRetrievalResultMapper.java) | 节点调用 `KnowledgeService.retrieve → HybridRetriever`，多库合并按分数截断，写命中测试历史。节点明细有 documentId，缺 datasetId、segmentId | 在映射前旁路采集真实命中，带上解析后的查询、动态库集合与排名。评测流量与普通历史分开。独立评测不能代填节点成绩 |
| [WorkflowContractExtractor](../../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/service/WorkflowContractExtractor.java) · [WorkflowRunResult](../../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/engine/WorkflowRunResult.java) · [StepRecord](../../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/node/StepRecord.java) | 保存时提取开始变量、结束输出、节点输出。运行有 `outputs`、`answer()`、步骤、分支 handle、错误与耗时 | 用保存的契约生成映射表。分开校验机器读取的字段、用户看到的回复和执行行为 |
| [Agent 评测](../../agentstart-engine/agentstart-agent/src/main/java/io/aigoodle/agent/eval/) · [应用路由](../../agentstart-access/agentstart-completion/src/main/java/io/aigoodle/completion/service/AppChatRuntimeRouter.java) | Agent 已有执行器及完成、文本包含、延时检查。当前路由只对 AGENT、WORKFLOW、CHATFLOW 分发，CHAT、COMPLETION 在此入口抛未实现错误 | 接入已有执行结果做评分，避免再跑一次。无业务断言只报执行成功。按目标能力开放入口 |
| [运行观测](../../agentstart-observability/README.md) · [应用日志面板](../../frontend/vue-agentstart/src/agent-studio/panels/LogAnnotationPanel.vue) | 运行链路可查，后台可能异步入库。应用已有问答标注 | 同步捕获判分必要事实，trace 用于排查。日志和已有标注经脱敏、复核后可转用例，评测预期独立存放，禁止进入应用上下文 |

### 口径复现实验

本地用 JDK 21 单独编译现有 `knowledge/eval`，用固定 ID 列表替代检索。下表是评分器行为，未接模型、知识库或真实应用。

| 输入 | 现有结果 | 新口径验收 |
|---|---|---|
| K=2，标准 [a,b]，命中 [x,a]，再加入一条正确返回空的负例 | Recall 从 0.5 变 0.25，MRR 同步下降 | 正例的 Recall 和 MRR 都保持 0.5，负例空返回率 1/1 |
| 同一正例，在用例中填引用 [b]，实际只返回 [x,a] | 引用准确率 1.0 | 纯检索显示不适用，应用引用必须取本次真实输出 |
| 标准 [a]，评分器收到重复 [a,a] | nDCG@2 约 1.631 | 同一证据仅首次得分，nDCG@2 为 1。该测试验证评分边界，不代表线上管线必然返回重复项 |

## 3. 使用路径与页面

**评测中心**放在一级导航，业务页用带上下文的快捷入口。平台现有 `dataset` 表示知识库，界面另用「评测集」，接口用 `evalSetId`，避免混淆。

1. **评测集**。支持表格编辑、JSONL 导入、旧 JSON 转换。导入时预览类型错误和重复行，允许只保存草稿。在知识库召回面板勾选正确分块，并允许搜索未召回的证据。应用调试或日志可「加入评测集」，实际回复只作为待审参考。审批后冻结版本。
2. **新建实验**。从知识库或应用编排页选择评测集版本、目标快照、字段映射、评分规则、基线与预算。表单根据 START 变量和 END 输出生成。先展示一条转换结果、预计调用次数、待模拟的外部动作。预检只校验，不调用模型或工具。
3. **实验记录**。展示排队、执行、评分进度、已用预算，支持取消、仅重试技术错误、用原始结果重新评分。重跑业务与重新评分分开，动作标明是否产生调用费用。
4. **对比报告**。首屏给出建议、阻断原因、覆盖分母、关键失败和新增退化。按标签、错误类型筛选。逐题左右看基线与候选，展开「输入与预期 / 命中证据 / 节点与工具 / 实际答案 / 判分依据」。差异可定位到节点和运行记录。
5. **人工复核**。对有争议的判分保留原分、复核人、理由和修订记录。若预期有误，改评测集草稿并发新版本。若应用有误，加入回归集，修复后在同版本复测。

## 4. 评测集怎么建

一行是一条业务场景，用稳定的 `caseKey` 关联两个版本。可同时有检索预期和应用预期，按实验目标取对应部分。目标配置、实际输出、密钥、运行时租户身份均不属于用例输入。

| 部分 | 字段与约束 |
|---|---|
| 输入 | `input.query`、有类型的 `variables`，后续增加有序 `messages`、受控文件引用。只把白名单字段传给目标，系统变量由服务端注入 |
| 检索预期 | `ANSWERABLE` 必填非空证据，`UNANSWERABLE` 明确无依据，`NOT_APPLICABLE` 不考检索，未标注不能自行当负例。可指定过滤条件、目标检索节点 |
| 应用预期 | 终态、结构化字段、文本包含/禁止、参考答复、必经节点、禁止工具。参考答复供复核或裁判使用，不默认逐字相等 |
| 管理信息 | 标签、场景组、严重度、来源引用、数据划分、标注人、复核状态。样例文件省略平台自动生成字段 |
| 实验绑定 | 逻辑库与真实库、证据别名与真实分块、节点别名与 nodeId、工具别名与运行时标识。两个应用版本各自映射到相同业务含义，缺失时预检报错 |

**证据标注**　首版一个 evidenceId 代表一个必要证据，按 `知识库 + 文档 + 分块 + 索引版本` 定位。另存文档业务键、段落定位、原文摘要和内容哈希。重切分后用原文定位候选，歧义项人工确认。跨切分比较前把两边映射到同一事实，不能直接比新旧 segmentId。后续支持一条事实多个等价分块，命中任一算覆盖该事实。同一事实不因近似分块重复加分。文档级与分块级分开报。

**种子集建议**　先选一个有真实故障记录的知识问答应用和一个有明确结构化输出的业务流程。建议试点 100 条，40 条高频单证据、20 条多证据或相似干扰、15 条无依据、15 条流程分支与缺参、10 条权限边界及禁止动作。按主场景分桶，标签可交叉。由业务人员审核证据与预期，关键题两人复核。按同源文档、意图及近似问法分组划分调优集和留出集，控制重复。试点比例用于发现问题，不代表线上流量分布。后续按真实流量另报加权估计。

## 5. 怎么判分

### 5.1 分开测检索、证据使用和最终回答

- **独立检索实验**。把标注问题、库、过滤条件和生效策略传给 `RagPipeline`。只测最终交付证据，后续有候选快照再单列「初召回 → 融合 → 重排 → 上下文裁剪」。固定评测 K，预检独立管线 `topN`、`maxEvidenceItems` 足够。真实命中不足 K 不改分母。改变 K 的实验展示曲线，不能拿 Recall@10 直接判定胜过 Recall@3。
- **应用内检索**。从同一执行拿节点真实 query、证据顺序、传给模型的内容和最终回复，分别记录。检索命中不保证证据被模板注入，注入不保证回答正确。必经检索被跳过时应用路径失败，同时报告节点覆盖率，端到端正例证据覆盖按未命中计。采集链路缺失则标记未判定。多个节点按节点分组，禁止把所有结果拼成一个虚假的 Top K。
- **答案**。独立比较事实正确性、是否有上下文支持、引用、拒答。模型可能在证据不足时凭常识答对，也可能忠实复述过期条款。「事实正确」用已审标准答案判，「有依据」用本次实际送入的上下文判。

| 指标 | 定义与分母 |
|---|---|
| Hit@K / Recall@K | 仅有标注正例。前 K 至少一次命中记 1。每题召回为命中不同标准证据数 / 应命中数，再取各题均值。返回顺序保留，重复命中只计第一次 |
| Precision@K / MRR@K / nDCG@K | 首版一对一分块标注，分别为不同命中数 / K、首个命中排名的倒数、排名折扣增益 / 理想增益。二元相关度，同一 ID 重复位置增益为零。标注不全时精度只作诊断 |
| 空返回率 / 误召回率 | 仅明确无依据且检索成功的题，按生效阈值后的空列表与非空列表分别统计。异常、无可用索引不能算正确空返回 |
| 正确拒答率 / 误拒答率 | 无依据题按预期拒答数 / 无依据题数，有答案题误拒答数 / 有答案题数。应用拒答决策优先用结构化字段，并检查最终答复是否自相矛盾 |
| 引用与忠实度 | 引用取实际可解析引用，分别报应引题的引用覆盖率、与标准证据相符的实际引用比例。要引用却没引时覆盖失败。主张是否获证据支持另判，无可核验主张时忠实度不适用 |
| 可靠性与成本 | 业务通过、执行成功、执行错误、未判定分别报数量和分母。另列 P50/P95、每题 Token、目标与裁判费用，缺计量标未知 |

每个指标都显示适用数、实测数和缺失原因。空分母显示「不适用」。适用但数据缺失显示「未完成」。禁止用 0、满分或静默删题代替。技术错误不参加检索质量均值，保留在计划总数和错误率内。

### 5.2 应用编排输入、输出与过程

| 对象 | 绑定与运行 | 建议断言 |
|---|---|---|
| Workflow | `input.variables` 映射到 START，显式映射 query。以编译通过的图快照运行，保留 `outputs`、`answer()` 与步骤 | 状态、必需字段及类型、JSON Schema、JSON Pointer 等值、数值容差、集合、分支 handle、必经/禁止节点 |
| Chatflow | 复用 [WorkflowChatContext](../../agentstart-access/agentstart-completion/src/main/java/io/aigoodle/completion/service/WorkflowChatContext.java) 的输入优先级和用户可见答案拼接。首版验证单轮，隔离历史 | 同时检查用户看到的答案与结束节点值。若只跑引擎，报告明确标为引擎层，不能据此声称完整聊天 API 通过 |
| Agent | 按 [AgentVersionService](../../agentstart-engine/agentstart-agent/src/main/java/io/aigoodle/agent/service/AgentVersionService.java) 获取可执行版本，复用运行时与工具治理。只执行一次 | 完成状态、最终文本、必需/禁止工具、参数与次数。仅业务有要求时限制顺序。审批等待与完成区分 |
| 多轮与外部事件 | 同一用例内共享临时会话，每次重复新建。按脚本模拟用户补充、审批与事件 | 分轮检查追问、槽位保持、最终状态、写动作次数，验证未批准前无副作用 |

`outputEquals` 的键使用相对 `outputs` 的 JSON Pointer，如 `/feeYuan`。缺字段、显式 null、空字符串、字符串数字和数值分别处理。输入映射或类型不合法在执行前指出行号与路径。若目的就是验证缺参，显式声明预期校验错误和禁止下游动作，不能静默补默认值。别名映射到 nodeId，循环步骤补充 iterationIndex 与 attempt。工具禁止规则查**全部尝试**，不能只看成功调用。

**判分顺序**　校验执行完整性 → 业务硬断言 → 可选语义评分 → 人工复核。硬断言全部通过才算该题业务通过，关键动作失败不能被其他指标抵消。无业务断言的样本只能标为试运行。自由文本可配置要点、禁止事实、允许的等价表述。关键词只适合作为基本检查，不能独自证明语义正确。

**裁判校准**　第二阶段引入模型判分。对正确性、忠实度、完整性分别提供评分标准，要求输出结构化分数、命中或缺失的要点、证据位置和简短理由。把待评输出当数据，裁判无工具权限。固定裁判模型、量表、提示词和参数。用人工双标的独立样本核对误放、误拒和分场景一致率，抽查通过样本及所有关键分歧。裁判超时或格式错误标未判定。量表变化后两版用同一规则重评，留存旧成绩。校准前只提供辅助意见。

### 5.3 可靠性与发布建议

1. **三条分母**。计划 N 题，执行成功 S，能完整判定业务的题 J，通过 P。主指标用 P/N 同时展示 S/N、J/N、P/J。超时、被取消、待复核分别列出。预检未通过的计划不启动正式实验。报告必须能从逐题结果复算。
2. **成对比较**。同评测集版本、用例内容哈希、评分规则、采样方式、重复次数、K、环境与模拟数据版本才进入正式比较。声明唯一或一组实验变量，如策略 A/B。其余项有漂移时仅供探索。展示新退化、已修复、持续失败、持续通过、缺失/未判定。首轮没有基线时只看绝对标准，经审核指定基线。
3. **随机波动**。调试每题一次。正式实验建议对高风险或生成类问题重复 3 次起步，两个版本使用同一套重复计划。逐题记录通过次数，报全部通过率、结果翻转率，重试技术故障单独记账。按用例分组做配对 bootstrap 区间，不能把同一题的重复当作独立样本。小切片同时显示原始题数。若要声称提升，需预先确定最小有意义差异和样本量。
4. **示例策略，暂不强制**。有禁止动作、越权证据或关键用例失败 → 暂缓。版本不可比、关键观测缺失、必要判分不全、样本不足 → 待复核。其余在已定样本量下检验业务下限和允许下降，例如正例 Recall@5 至少 90%、应用通过率下降最多 2 个百分点。接近界线或区间跨越容忍边界时复核。全部满足才建议通过。这些数字需业务基线校准，不能直接套到 5 题示例。
5. **发布关联**。将建议绑定候选快照哈希、规则哈希、运行 ID 与有效期。草稿变更后旧报告仅供参考。强制模式下在发布服务端重新验哈希、权限和结果，例外放行需留原因和审批记录。不会自动发布或自动激活索引。

## 6. 工程方案

### 模块边界

建议新增可选 Maven 模块 `agentstart-engine/agentstart-evaluation`，先在一个模块内分包。核心编排只认识 `TargetRunner`、`Observation`、`Scorer`、`ReportComparator` 接口。适配层按类路径和 Bean 条件装配，依赖现有 knowledge、workflow、agent 的公开能力。引擎不反向依赖评测中心。现有 [平台 AI 契约](../platform-ai-contracts.md) 约束继续保留，[根 POM](../../pom.xml) 已禁止 Spring AI 传递依赖。

- `TargetRunner.execute(snapshot, input, context) → Observation`。只接受业务输入，永远不传预期。统一输出执行状态、原始输出、可见答复、证据、节点、工具尝试、耗时用量、业务 runId 与 traceId。区分未采集和确实为空。
- `Scorer.score(expected, observation, rules) → Score[]`。单个评分项有版本、分值、结论、证据引用、简短原因与适用性。保留实际观测与评分批次的关联，改规则可以只重评。
- `ReportComparator` 按 caseKey 和重复序号配对，先做可比性检查，再计算指标差值与发布建议。可复用原 `RetrievalRegressionGate` 的降幅比较逻辑，前置处理无分母、绝对下限和关键规则。
- 在 workflow 模块内提供可复用的、鉴权后的快照执行入口，保留编译校验、资源租户与权限。用 `WorkflowRunOptions.telemetryMetadata` 关联实验，用步骤观察器与检索旁路回传事实。当前 [WorkflowService](../../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/service/WorkflowService.java) 带 appId 的预览会记录会话，不能直接批量调用。Chatflow 的输入适配放在 completion 侧或抽出共用契约，避免依赖包内私有类。
- 在 `agentstart-access/agentstart-web` 增加条件装配的控制器。`frontend/vue-agentstart/src/evaluation-hub` 提供可嵌入组件，`client/evaluations.ts` 统一请求。宿主挂导航，现有知识库、应用编排和日志入口带入目标 ID。关闭模块时原功能可用。

### 数据模型与接口建议

表名前缀 `goodle_eval_`，全部带 `tenant_id`、创建人和时间。在 [TenantGuardTables](../../agentstart-foundation/agentstart-persistence/src/main/java/io/aigoodle/persistence/TenantGuardTables.java) 注册，查询与异步作业仍显式限定租户、应用和知识库权限。新增模块自带 `db/evaluation-schema.sql`，沿用现有持久层。高频筛选字段独立建列，结构化详情用版本化 JSON。

| 表 | 关键内容及约束 |
|---|---|
| `sets`、`set_versions`、`cases` | 名称、用途、草稿、不可变版本、内容哈希、输入、预期、标签和来源。唯一键为租户 + 版本 + caseKey |
| `runs` | 一个目标快照对应一次实验。保存评测集版本、映射、实际配置、基线 ID、策略、预算、状态、汇总与幂等键。首版评分配置随实验冻结 |
| `run_items` | 租户 + runId + caseKey + repeatNo + attempt 唯一。记录租约、状态、错误阶段、脱敏观测、用量、trace 引用。仅有效尝试计入指标 |
| `scores` | itemId、评分批次、规则 ID 和版本、分值、结果、判分证据。重评追加批次，禁止覆盖 |
| `reviews` | 复核项、人工裁定、理由、操作人、复核时间与基线选择审计，机器分保留 |

建议相对路径，沿用 `ApiResponse`。所有写操作服务端校验资源归属，执行和重试支持幂等键。

| 操作 | 接口 |
|---|---|
| 管理数据 | `POST /eval/sets` · `POST /eval/sets/{id}/imports` · `PUT /eval/sets/{id}/draft/cases/{caseKey}` · `POST /eval/sets/{id}/versions` |
| 预检与执行 | `POST /eval/plans/validate` 返回映射、风险、配置哈希与预算。`POST /eval/runs` 验证计划哈希，异步返回 runId |
| 进度与排查 | `GET /eval/runs/{id}` · `GET /eval/runs/{id}/items` · `GET /eval/runs/{id}/items/{itemId}` |
| 任务控制 | `POST /eval/runs/{id}/cancel` · `POST /eval/runs/{id}/retry-errors` · `POST /eval/runs/{id}/rescore` |
| 比较与复核 | `GET /eval/runs/{id}/compare?baselineId=…` · `POST /eval/items/{id}/reviews` · `POST /eval/runs/{id}/accept-baseline` |

### 运行隔离与可复现性

1. **冻结配置**。每次保存评测集哈希、流程图和版本、模型与生成参数、提示词、知识库内容与索引标识、过滤器、重排、映射、代码构建号、模拟数据和评分规则。凭证只存引用。旧索引无版本时用内容摘要，无法验证一致性则标为探索。现有 [HybridRetriever](../../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/retrieve/HybridRetriever.java) 会读取活动索引。首版先限制同一稳定索引，执行期做变更检测，变动则作废比较。跨索引用隔离副本或显式只读版本读取，禁止切换线上活动索引来跑 A/B。
2. **隔离执行**。按实验、用例、重复序号创建临时会话，禁用生产记忆写入、真实通知、定时调度和业务计数污染。评测用量保留并单列。租户和权限从受信任的服务端上下文获取，异步线程显式传播及清理。报告、证据、日志和导出均按当前权限过滤，脱敏并设置到期清理。
3. **控制副作用**。既支持离线观测重评，也支持明确启动的隔离执行。预检静态扫描与实际执行拦截并用。HTTP、工具、插件、子应用及写接口默认只用固定模拟响应，未配置或无法隔离的代码节点拒绝执行。模拟器记录尝试、参数和次数。只读知识检索及允许的模型调用可使用真实服务并计费。遇到等待审批或外部事件，首版无脚本时标不支持，不触发实际审批。模拟结果与联调结果分别报告。
4. **任务可靠性**。首版用数据库任务表、租约与有界线程池。批次从排队到运行、完成、部分完成、失败或取消，业务失败与任务失败分开。按租户和模型限并发、速率、调用预算和单题超时，到达上限停止派发。工作进程异常后先按业务 runId 查终态。仅对确认幂等的瞬时故障有限重试，保留首次失败。禁止通过多次重试挑最高分。

## 7. GitHub 方案怎么选

以下是源码仓库与官方文档调研，未做部署压测。优先保持现有宿主可嵌入、单一权限体系和原生执行链路。除非需要跨平台统一管理，首版无需再运维一套评测后台。

| 项目 | 可借鉴或直接使用的部分 | AgentStart 中的取舍 |
|---|---|---|
| [Coze Loop](https://github.com/coze-dev/coze-loop/blob/main/README.cn.md) | 评测集、评估器、实验的产品拆分，可自建 | 最适合作产品参照。若团队要统一管理多个平台，优先验证独立部署方案。试点需确认自定义目标、权限映射和内网可达性 |
| [Langfuse](https://github.com/langfuse/langfuse) | [评测集版本](https://langfuse.com/docs/evaluation/experiments/datasets)、[实验对比与追踪](https://langfuse.com/docs/evaluation/experiments/compare-experiments)、[裁判校准](https://langfuse.com/docs/evaluation/evaluation-methods/llm-as-a-judge) | 借鉴成对差异和 trace 下钻。现有观测系统继续记录，按需导出脱敏结果 |
| [Ragas](https://github.com/vibrantlabsai/ragas) | [基于 ID 的召回](https://docs.ragas.io/en/stable/concepts/metrics/available_metrics/context_recall/)与[基于主张的忠实度](https://docs.ragas.io/en/stable/concepts/metrics/available_metrics/faithfulness/) | ID 指标由 Java 计算。后续把冻结的实际上下文和回答交给可选 Python 离线评分器，用同一批人工样本验证一致性 |
| [Promptfoo](https://github.com/promptfoo/promptfoo) | [声明式断言和 JSON Schema](https://www.promptfoo.dev/docs/configuration/expected-outputs/) | 参考断言配置。需要在 CI 测公开响应契约时可用 CLI，内部节点与权限仍由平台记录 |
| [DeepEval](https://github.com/confident-ai/deepeval) | [工具选择、输入参数和顺序检查](https://deepeval.com/docs/metrics-tool-correctness) | 作为 Agent 轨迹评测的对照。先基于平台的真实调用事件实施确定性规则，后续再按需要外接 |

**选型验证**　若决定采购或集成外部平台，先用本文 5 题在一个隔离环境验证能否导入、还原两次结果、保留禁止工具尝试、回跳 trace、按租户删除和导出。外部裁判还需验证脱敏边界、判分一致性、单题时延和费用。通过后再决定集成深度。

## 8. 交付顺序与验收

| 顺序 | 交付 | 可验收结果 |
|---|---|---|
| M0 评分契约 | 用本文样例固定评分语义，验证工作流节点取证、终态与外部动作隔离 | 第 1、2 节数值全部可复算。重复、无答案、空分母、缺证据、跳过节点与错误有单测 |
| M1 评测集与独立 RAG | 草稿、导入、证据选择、版本、异步任务、逐题报告与基线比较 | 同一评测集和索引跑两种策略，查到每个漏召片段。取消和重启不重复计数，旧入口仍可用 |
| M2 应用评测首版 | Workflow、单轮 Chatflow、映射、结构化与行为断言、模拟工具、对比与复核 | 复现 L01 和 L05。支持草稿快照与已发布版对比。未授权目标、未隔离节点阻止执行。普通聊天、记忆与命中历史无新增评测数据 |
| M3 扩展与发布 | Agent、多轮、语义裁判、重复实验、日志转用例、可选发布校验和 CI | 人审校准报告可追溯。重评分不再次调用目标。未完成、漂移、跨版本混比不能给通过结论 |

建议试点完成 M0–M2 后再决定是否引入外部评分服务。最先排期的是一条端到端用例，选能同时返回结构化字段与可见回答的知识工作流，录制 L01 类型的失败，确保能够从报告一路查到真实证据与错误字段。第二条验收用例选 L05，确保所有写操作先被隔离再谈批量执行。
