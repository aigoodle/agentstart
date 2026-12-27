# AgentStart 知识库功能梳理与改造建议

基于当前工作区，Git 基线 `518712d`。范围覆盖 Vue 管理端、Web 接口、解析与分段、向量索引、检索、评测、智能体和工作流。本文区分本地复现、源码判断和设计建议。

**建议先解决创建失败、规则不一致和空索引切换，再评估是否需要更多检索方式。** 同一份资料在三个入口产生了三种上下文。现阶段即使召回算法改进，用户也难以从测试页判断应用会用到哪些内容。

## 1. 三个可以直接复测的问题

| 本地样例 | 观测结果 | 影响 |
| --- | --- | --- |
| 按创建向导初始值发送请求，只改变 `retrievalConfig.method` | MockMvc 接入真实控制器和异常处理器，`HYBRID`、`FULL_TEXT` 均为 HTTP 400，`VECTOR` 为 200 | 选好嵌入模型后，默认流程仍可能无法建库。向导会提前显示“知识库已创建” |
| 父子模式，上传 900 个连续的“中”，分别使用预览和保存的默认规则 | 预览为 1 段，按保存规则实际入库得到 512 和 388 两段 | 用户无法依据预览调整检索粒度 |
| 已有 1 段可检索内容，通过版本接口创建空版本后直接激活 | 传统检索与 RAG 检索各从 1 段降到 0 段，文档列表下仍能列出原段 | 内容仍在，当前版本查不到。初始无版本的库也没有对应的旧版本记录供页面回退 |

### 同库、同问题、同 Top K 的对照

本地 H2 + JDBC 索引，使用仓库测试用的确定性 Embedding。把以下三行存成一份文档，父块选全文，子块按换行切，目标 2 个估算 Token，重叠 0。查询 `alpha`。三个入口 Top K 均为 3，传统配置和 RAG 策略均限制每篇最多 1 段，RAG 策略关闭父文扩展。以下是**送往下游的上下文**，没有调用生成模型。

```text
alpha a
alpha b
alpha c
```

| 实际调用 | 返回条数 | 上下文 | 原因 |
| --- | ---: | --- | --- |
| 用已保存策略调用 RAG 管线 | 1 | 仅 `alpha a` | 按策略限制每篇数量，关闭父文扩展 |
| 工作流知识检索节点 | 1 | 完整三行 | 传统检索保留单篇上限，输出优先取扩展上下文或父文 |
| 智能体内置知识检索工具 | 3 | 每条都是相同的完整三行 | 工具重建默认策略，按子段 ID 去重，默认扩展父文 |

这说明应分别核对**命中的子段**和**传给模型的内容**。只统计命中数会漏掉重复上下文，限制 Top K 也不能保证引用精确。样例验证了执行差异，无法据此推断真实中文语料的召回率。

## 2. 入口、功能和数据归属

管理入口是 [Vue Demo 的 /knowledge](../frontend/agentstart-demo/src/builtin-modules/agentstart/module.ts#L39)，由 [KnowledgeApp](../frontend/vue-agentstart/src/knowledge-hub/components/KnowledgeApp.vue) 接入 [KnowledgeHubApp](../frontend/vue-agentstart/src/knowledge-hub/components/KnowledgeHubApp.vue)、[适配器](../frontend/vue-agentstart/src/knowledge-hub/adapters/springAgentStart.ts) 和 [知识库客户端](../frontend/vue-agentstart/src/client/knowledge.ts)。下表省略可配置的 API 前缀，`D` 代表 `/datasets/{id}`，`F` 代表 `D/documents/{documentId}`。

| 功能 | 前端实际入口 | 接口与后端职责 |
| --- | --- | --- |
| 知识库管理 | 卡片列表、空库、[创建向导](../frontend/vue-agentstart/src/knowledge-hub/components/CreateDatasetWizard.vue)、基础信息、设置 | [DatasetController](../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/DatasetController.java) 提供 `/datasets` 和 `D` 的增删改查。库保存默认嵌入模型、分段规则、检索配置和活动版本 |
| 导入与预览 | 创建或[追加文档](../frontend/vue-agentstart/src/knowledge-hub/components/AddDocumentsWizard.vue)，文件为可用来源，Notion 和网页同步选项禁用 | [上传](../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/ReactiveDatasetUploadController.java) 与 [Servlet 版本](../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/ServletDatasetUploadController.java) 支持 `/datasets/preview-chunks`、`D/documents/upload`。另有 `D/documents/text` 和 `D/documents/markdown` 两种内容接口 |
| 解析与任务 | 文档列表、状态、解析告警、异常任务重试 | [文档接口](../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/DatasetDocumentController.java) 支持查看解析结果、启停、重解析和重建向量。默认同步，可开启[异步导入](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/config/GoodleKnowledgeAutoConfiguration.java#L370)和[失败任务重放](../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/IngestionRecoveryController.java) |
| 片段维护 | [分段浏览](../frontend/vue-agentstart/src/knowledge-hub/components/DocumentChunksView.vue)、编辑、追加、启停、删除 | [DatasetSegmentController](../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/DatasetSegmentController.java) 对 `F/segments` 操作，语义索引由 [IndexingService](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/index/IndexingService.java) 同步 |
| 检索与评测 | 详情内“RAG 运行”和设置页复用 [RagOperationsPanel](../frontend/vue-agentstart/src/knowledge-hub/components/RagOperationsPanel.vue)，可看证据、通道得分、阶段耗时和历史 | `/datasets/rag/capabilities`、`D/rag/retrieve`、`D/hit-testing/history`。[运行管理](../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/DatasetRagOperationsController.java) 包含 `D/rag/evaluate` 和索引版本管理 |
| 应用使用 | [智能体知识库配置](../frontend/vue-agentstart/src/agent-flow/components/AgentKnowledgeConfig.vue)、[工作流知识检索卡片](../frontend/vue-agentstart/src/agent-flow/workflow/nodeCard/KnowledgeRetrievalCard.vue) | [应用挂载](../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/AppDatasetController.java) 管理 `/apps/{appId}/datasets`。智能体调用工具，工作流节点读取静态或动态库列表，各走独立入口 |

### 入库链路

1. [DocumentIngestionService](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/service/DocumentIngestionService.java#L89) 在提交文件时先解析，生成带页码、标题、块类型和告警的 `ParsedDocument`。文件保留源字节的 Base64。文本和 Markdown 内容接口直接包装单个段落。
2. 同步路径直接切分，异步路径先写队列表，再由 [DocumentIngestionRunner](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/async/DocumentIngestionRunner.java#L125) 读取库规则、切分并写索引。队列有租约、重试和失败重放。开启异步仍会在上传阶段解析文件，且任务未固定提交时的规则快照。
3. 分段写关系表，再经 [向量存储管理器](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/index/VectorStoreManager.java) 和 AgentScope 适配层写入向量。检索会使用租户、库和活动版本确定候选范围。
4. [数据库定义](../agentstart-context/agentstart-knowledge/src/main/resources/db/knowledge-schema.sql) 中，`goodle_dataset` 保存配置，`goodle_documents` 保存来源和解析结果，`goodle_document_ingest_queue` 保存任务，`goodle_document_segments` 保存片段和定位信息，`goodle_embeddings` 用于 JDBC 向量，`goodle_index_versions` 记录版本，`goodle_dataset_query` 保存检索历史。外部向量库另有存储。

## 3. 文本分段与文档管理

### 实际分段方式

[注册表](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/chunk/ChunkerRegistry.java#L22) 提供六种模板。文件预览与正常文件入库都经过 [StructuredDocumentChunker](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/chunk/StructuredDocumentChunker.java#L21)。其中结构感知直接遍历解析块，其余模板先将文档拼成文本。只改 `chunk/template/StructureAwareChunker` 不会改变这条文件路径。

| 模板 | 生效方式与适用资料 | 当前限制 |
| --- | --- | --- |
| `NAIVE` 通用 | 按有序分隔符递归切分、合并和重叠，适用于普通正文 | 服务端默认 256/50。新建向导通用模式默认 1024/50，只提交一个分隔符，削弱了句子边界回退 |
| `STRUCTURE_AWARE` 结构感知 | 新建向导默认。按解析块切分，带标题路径、页码等来源信息 | 逐块输出，短段没有按同节合并，超长表格或代码会退回普通切分，标题在切分后再拼入 |
| `PARENT_CHILD` 父子 | 小段检索，大段或全文供阅读 | [父子两层共用分隔符](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/chunk/template/ParentChildChunker.java#L29)。[每个子段复制父文](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/index/SegmentIndexDocumentMapper.java#L21)，编辑子段后父文可能过期 |
| `QA` 问答 | 识别中文、英文问答标记，找不到问题标记时回到通用切分 | [QaChunker](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/chunk/template/QaChunker.java#L21) 解析已有问答。创建向导的“摘要自动生成”、语言选项没有写入请求 |
| `MARKDOWN` 标题层级 | 按 Markdown 标题分节，正文过长再切 | 与结构感知走不同分支。创建向导无独立选项 |
| `ONE` 整篇 | 适合非常短的资料 | 不切分，需额外校验模型输入上限。创建向导无独立选项 |

### 已复现的偏差与根因

| 环节 | 证据 | 建议修复及验收 |
| --- | --- | --- |
| 新建预览 | [保存规则](../frontend/vue-agentstart/src/knowledge-hub/components/CreateDatasetWizard.vue#L200) 和 [预览规则](../frontend/vue-agentstart/src/knowledge-hub/components/CreateDatasetWizard.vue#L245) 分别构造。父子默认预览 1024/50、不传分隔符，保存 512/0、传双换行与单换行。默认结构感知面板没有直接预览按钮 | 创建、追加、预览共用一份完整规则，支持选文件。固定源内容和规则后，预览与入库的总数、正文、顺序和来源应一致 |
| 追加污染全库 | [追加向导](../frontend/vue-agentstart/src/knowledge-hub/components/AddDocumentsWizard.vue#L221) 中把子段从 512 改为 128、分隔符改为 `##`，模拟预览和提交仍传 512 且丢失分隔符。原库为 QA 时会变成 NAIVE。[详情页](../frontend/vue-agentstart/src/knowledge-hub/components/DatasetDetailDrawer.vue#L217) 可能先更新全库，[服务端](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/service/DatasetPatchApplicator.java#L35) 整体替换规则 | 默认继承，新增“仅本批使用”和明确的“设为库默认”。上传失败、未修改、未知模板三种情况都不得改写全库规则 |
| 长度与原文 | [RecursiveSplitter](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/chunk/RecursiveSplitter.java#L46) 对连续 512 个“中”按 256/50 切出 256、306。按 3/0 切 `甲乙。丙丁` 得 `甲乙。`、`丙丁。`，多出句号 | 用源文本区间保留真实边界，重叠和标题先占预算，再加入正文。统一界面单位为估算 Token，标明[估算规则](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/chunk/TokenCounter.java)，手工编辑也使用同一计数器 |
| Markdown | 示例含标题、围栏代码与表格。文件预览中结束围栏独立成段、四空格缩进变一格、表格为普通段落。同文通过 Markdown 内容接口只得 1 段。仅有标题的文件实测为 `COMPLETED`、0 段 | 统一文件和内容解析入口。[解析器](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/reader/MarkdownDocumentReader.java#L49) 识别成对围栏和表格，代码跳过[通用空白清洗](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/chunk/TextCleaner.java#L27)。0 个有效片段应提示原因并允许重新处理 |
| 表格和扫描件 | 实测测试容器中 `.csv` 选中 `text`，`.tsv` 选中 `csv`。[文本读取器](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/reader/TextDocumentReader.java) 和 [CSV 读取器](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/reader/CsvDocumentReader.java) 都匹配 CSV，注册表取首个。静态核查发现[无文本层 PDF 页](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/reader/PdfDocumentReader.java#L44) 仅有 OCR 告警和占位块 | 专用读取器优先。CSV、Excel 按行组切，每组复制列名，记录工作表与行号。扫描页进入待 OCR 状态，禁止把占位内容当作正文 |
| 父文与手工维护 | 上述三行样例把第一段改为 `changed`，按新词命中后父文仍是旧三行。随后删除一段，实际剩 2 段，文档和库计数仍为 3。见 [编辑映射](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/index/SegmentIndexDocumentMapper.java#L43) 和 [删除路径](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/service/KnowledgeService.java#L277) | 用版本化父段 ID 和原文区间关联子段。修改、禁用或删除时同步重建受影响上下文、计数和向量，按父段合并重复上下文，保留全部命中子段引用 |

### 前端使用中的其他断点

- **提前报成功。** [新建](../frontend/vue-agentstart/src/knowledge-hub/components/CreateDatasetWizard.vue#L316) 和 [追加](../frontend/vue-agentstart/src/knowledge-hub/components/AddDocumentsWizard.vue#L280) 在发出事件后直接进入第三步。父组件仍在[创建和逐个上传](../frontend/vue-agentstart/src/knowledge-hub/components/KnowledgeHubApp.vue#L158)。应按文件展示等待、解析、索引、成功与失败，保留已创建库 ID，失败时仅重试失败文件。超出 5 个或 15 MB 的文件目前会被静默过滤或截断。
- **解析菜单可能无响应。** [适配器](../frontend/vue-agentstart/src/knowledge-hub/adapters/springAgentStart.ts#L184) 已实现查看解析结果与重新解析，[详情桥接对象](../frontend/vue-agentstart/src/knowledge-hub/components/KnowledgeHubApp.vue#L237) 漏传两个函数，[处理器](../frontend/vue-agentstart/src/knowledge-hub/components/DatasetDetailDrawer.vue#L326) 直接返回。应按后端能力和原文件可用性显示操作，无法重解析时解释原因。
- **长文分页失真。** [适配器](../frontend/vue-agentstart/src/knowledge-hub/adapters/springAgentStart.ts#L196) 取首批 200 段计算全文统计，[分页组件](../frontend/vue-agentstart/src/knowledge-hub/components/DocumentChunksView.vue#L129) 用这个总量限制跳页。模拟 201 段时显示 200，后端仍可读第 11 页。命中次数固定为 0，平均嵌入耗时固定为 2.5 毫秒。应返回活动版本的准确总数和聚合值，缺失统计显示“暂无数据”。
- **三个操作要分开。** [重建向量](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/index/IndexingService.java#L304) 复用已有段，[重新解析](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/service/KnowledgeService.java#L237) 依赖原文件，修改默认分段规则只影响后续使用该规则的任务。对历史文档应提供单独的“按新规则重切”，先比较前后分段数、手工修改和预计嵌入量。

## 4. 检索方式和策略为什么不一致

### 入口如何选策略

| 入口 | 策略来源 | 需要保留或修正的行为 |
| --- | --- | --- |
| 创建向导 | [旧选择器](../frontend/vue-agentstart/src/knowledge-hub/components/RetrievalMethodPicker.vue#L241) 提供向量、全文、混合，[默认 HYBRID](../frontend/vue-agentstart/src/knowledge-hub/components/CreateDatasetWizard.vue#L185) 原样提交 | [RetrievalMethod](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/enums/RetrievalMethod.java) 只接受 VECTOR。[旧 JSON 转换](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/config/RetrievalConfig.java#L60) 只在读取已存数据时执行，因此新建请求报错 |
| 详情“RAG 运行” | [前端](../frontend/vue-agentstart/src/knowledge-hub/components/RagOperationsPanel.vue#L71) 还原已存策略或推导旧配置，按可用通道调整，试查显式传策略。保存时写 `ragPolicy` 并镜像部分传统字段 | 试查草稿与服务端默认值可能不同。通道被调整、模型回退、未保存时应明确提示 |
| `POST D/rag/retrieve` | [控制器](../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/DatasetController.java#L108) 依次选择请求策略、库内 `ragPolicy`、[平台默认值](../agentstart-context/agentstart-rag/src/main/java/io/aigoodle/rag/api/RagPolicy.java) | 默认直接查询、向量候选 30、返回上限 8、开启父块、上下文 6000 估算 Token。未指定策略时不会完整复现前端对旧字段的推导 |
| `POST D/retrieve` | [KnowledgeService](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/service/KnowledgeService.java#L341) 调用 [HybridRetriever](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/retrieve/HybridRetriever.java#L54)，使用传统配置和请求覆盖 | 实际执行稠密向量召回，支持查询变体、阈值、重排、每文档上限和邻段，默认 Top K 为 5。名称容易让人误认为包含全文召回 |
| 工作流 | [配置读取](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/node/builtin/KnowledgeRetrievalConfiguration.java#L22) 解析问题、Top K、库 ID，[执行器](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/node/builtin/KnowledgeRetrievalNodeExecutor.java#L25) 调传统路径 | [设计器](../frontend/vue-agentstart/src/agent-flow/components/DatasetItemCard.vue#L106) 的标注与元数据条件未进入此请求。[节点输出](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/node/builtin/KnowledgeRetrievalResultMapper.java#L19) 保留 `result`、`result[]` 和 `segments`，缺少稳定的库、片段、版本和页码引用 |
| 智能体 | [agent_knowledge_search](../agentstart-engine/agentstart-agent/src/main/java/io/aigoodle/agent/knowledge/AgentKnowledgeSearchTool.java#L109) 用默认策略和应用 Top K，固定 DIRECT、VECTOR、关闭重排。另有[通用工具](../agentstart-context/agentstart-rag-tools/src/main/java/io/aigoodle/rag/agent/KnowledgeSearchTool.java#L37) 使用平台默认策略 | 保留应用授权库范围、多问题、多轮预算和去重。明确是否继承库级通道、每文档上限、重排与上下文，避免重复调用模型做问题规划 |
| 快速试算与评测中心 | [快速试算](../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/DatasetRagOperationsController.java#L75) 使用请求策略或库策略，评测中心 [KnowledgeTarget](../agentstart-engine/agentstart-evaluation/src/main/java/io/aigoodle/evaluation/runner/KnowledgeTarget.java#L208) 从快照执行并单独合并过滤条件 | 快速试算不执行答案生成，不能用于判断引用准确率。评测与线上调用应复用同一过滤和执行规则 |

### 哪些检索能力实际可用

- **默认部署。** [服务端配置](../agentstart-server/src/main/resources/application.yml#L172) 使用 JDBC。测试容器注册的召回通道只有 VECTOR。[JdbcVectorStore](../agentstart-context/agentstart-vector-agentscope/src/main/java/io/aigoodle/knowledge/index/JdbcVectorStore.java#L59) 按租户和库读取候选，逐条算余弦、排序后截断。大库、并发与多查询场景需要单独压测。
- **全文和混合。** 仓库有 pgvector、Milvus 和 Elasticsearch 适配器。内置 BM25 来自 [Elasticsearch 条件装配](../agentstart-context/agentstart-store/agentstart-store-elasticsearch/src/main/java/io/aigoodle/knowledge/elasticsearch/GoodleElasticsearchStoreAutoConfiguration.java#L26)，需引入相应模块并启用该后端。向量加稀疏召回用 `ragPolicy.retrieval.channels = ["VECTOR","SPARSE"]`，可选 [RRF 排名融合](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/rag/ReciprocalRankFusion.java)。默认 JDBC 下不能只靠改枚举开启全文检索。图谱、RAPTOR、多模态通道和加权融合在策略中有枚举，本次未找到对应的内置执行实现。
- **查询规划。** [ModelQueryPlanner](../agentstart-context/agentstart-rag/src/main/java/io/aigoodle/rag/query/ModelQueryPlanner.java) 的多查询、HyDE、退一步提问和分解共用一条提示词生成路径，根据策略名返回多行文本。缺模型或调用异常回到原问题。直接查询也可能在向量层产生词法变体，计划中的问题条数与实际嵌入次数可能不同。
- **重排。** [重排模型列表](../frontend/vue-agentstart/src/knowledge-hub/adapters/springAgentStart.ts#L309) 按 RERANK 类型筛选，[实际执行](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/rerank/ModelReranker.java#L44) 通过聊天客户端提示词打分，异常保留原顺序。应分开标注专用重排接口与大模型打分，显示是否成功、是否回退。[得分重排](../agentstart-context/agentstart-rag/src/main/java/io/aigoodle/rag/rerank/ScoreReranker.java#L18) 先截到 Top N，再由[管线](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/rag/DefaultRagPipeline.java#L108) 限制单篇数量，可能提前丢掉能补足结果的其他文档。
- **过滤。** H2 实测，设置一个必不匹配的 `source`，只放入 `policy.retrieval.metadataFilter` 时仍命中 1 段，放到请求顶层 `metadataFilter` 时为 0 段。[向量通道](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/rag/KnowledgeVectorRetriever.java#L56) 读取顶层字段，[邻段扩展](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/retrieve/HybridRetriever.java#L150) 没有重新校验版本与业务过滤条件。[ES 稀疏通道](../agentstart-context/agentstart-store/agentstart-store-elasticsearch/src/main/java/io/aigoodle/knowledge/elasticsearch/ElasticsearchSparseRetriever.java#L55) 在截取候选后才过滤，异常返回空列表。这里验证的是业务过滤，不代表发生了跨租户访问。

### 建议统一的执行顺序

1. 先校验租户、可访问库和活动版本。每库解析自己的默认策略，应用或节点仅覆盖明确允许的字段，执行预算取更严格的上限。不同库策略冲突时分别检索，再合并排名。
2. 合并库级约束与调用过滤条件，冲突时返回空集或明确错误。语义召回、全文召回、邻段、父段和最终引用遵循相同的可见性检查。
3. 规划问题 → 每通道初筛 → 多路排名融合 → 候选池重排 → 每篇限额与补位 → 父段或相邻段扩展 → 去重与上下文裁剪。固定查询标明是否发生改写、额外嵌入和回退。
4. 复用 [Evidence](../agentstart-context/agentstart-rag/src/main/java/io/aigoodle/rag/api/Evidence.java)，保留命中原文、实际上下文、来源定位、各阶段分数。增补活动版本、最终策略、覆盖来源、通道错误和截断原因。旧接口和工作流保留原有输出字段，附加结构化证据。
5. 测试页增加“按知识库 / 按智能体 / 按工作流节点”三种预览，用同一问题显示各自生效设置和上下文差异。真实应用中的问题规划与调用预算仍允许不同。

## 5. 索引版本和数据生命周期

| 操作 | 当前行为 | 应达到的结果 |
| --- | --- | --- |
| 新建与激活 | [IndexVersionService](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/index/IndexVersionService.java#L30) 新建只插入计数为 0 的 REBUILDING 记录。[页面](../frontend/vue-agentstart/src/knowledge-hub/components/RagOperationsPanel.vue#L323) 可激活该状态，后端没有完成度校验。写入指定版本的方法已存在，常规导入写活动版本 | 新建时固定文档清单、模型、规则与内容快照，后台构建。校验应处理文档、有效片段、向量覆盖及试查结果，满足条件才转 READY。仅允许切换到已校验版本，首次切换也要有回退点 |
| 手工追加与查看 | 本地激活新版本后手工追加，片段的 `indexVersionId` 为 null，用原文查询命中 0。同版本常规新导入命中 1。[手工映射](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/index/SegmentIndexDocumentMapper.java#L33) 未赋版本，[列表](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/index/IndexingService.java#L120) 未按活动版本筛选 | 追加、分页、计数、编辑、邻段扩展和检索都使用同一版本。历史版本只能在明确的版本视图中读取 |
| 重解析失败 | 源码显示[先移除文档旧段再建新段](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/service/DocumentIngestionService.java#L311)，移除按租户和文档执行，覆盖多个版本。新写入失败有丢失旧索引的风险，未注入生产故障 | 先写候选版本并校验，失败保留旧版本和手工修订。切换时校验源文档未改变，延迟清理旧版本 |
| 删除知识库 | [DatasetService.delete](../agentstart-context/agentstart-knowledge/src/main/java/io/aigoodle/knowledge/service/DatasetService.java#L69) 删除库记录。在独立样例中，删除后立即查询，该库仍有 2 条文档、3 个片段、3 条 JDBC 向量、1 个版本、4 条查询记录 | 明确归档、审计保留和彻底清理的差异。先检查应用引用并停止新任务，再按租户和库执行可重试清理。显示各存储的清理状态，保留范围按产品要求配置 |

## 6. 建议实施顺序与验收

| 顺序 | 交付内容 | 验收用例 |
| --- | --- | --- |
| P0　阻止误操作 | 新建复用 [RagPolicyEditor](../frontend/vue-agentstart/src/knowledge-hub/components/RagPolicyEditor.vue)，按实际能力展示选项。等待创建和上传结果。禁止未构建版本激活，重解析保留旧数据 | JDBC 默认向导成功建库，未启用的通道不可选。上传失败可定位到文件。空版本切换被拒绝，旧查询命中不变 |
| P0　统一规则与可见范围 | 创建、追加共用分段配置，按任务保存规则快照。统一活动版本、元数据过滤、启停语义和删除清理 | 900 字样例预览与保存一致。追加不改变已有 QA 库。必不匹配过滤在各入口返回 0，邻段无跨版本内容。手工段可搜，清理结果可核对 |
| P1　修复分段质量与页面 | 修复分隔符、重叠、标题预算、代码、表格、父文更新和分页。补齐解析菜单 | 无凭空标点，短代码完整保留缩进，长表带表头及行号。仅标题有清晰告警。编辑后父文不再返回被替换内容，201 段可翻到最后一段 |
| P1　统一检索调用 | 共用策略解析和 RAG 执行，保留智能体多轮、节点输出和旧配置兼容。明确模型重排与通道降级 | 三行样例在无显式覆盖时均只返回一个子段。启用父文时允许多个子段引用，但同一父文只拼一次。失败与空命中可区分 |
| P2　按场景提升召回 | 先建分组评测集，再比较不同分段、全文通道、融合和重排。按瓶颈决定是否换存储 | 分开报告质量、延迟、模型调用和索引成本，保留现有基线与回退方案 |

### 如何判断该加哪种检索能力

| 资料和问法 | 对照实验 | 重点观察 |
| --- | --- | --- |
| 规章、技术手册，问题跨相邻条款 | 通用切分对比按标题合并短段，再对比父子检索和邻段扩展 | 是否找对条款，例外条件是否被截断，父文重复占比 |
| 商品编码、错误码、专有名词 | 向量基线对比 BM25、向量与 BM25 的 RRF 融合 | 完整编号是否靠前，相近编号是否误命中 |
| Excel 价目表、FAQ | 同一批问题对比普通切分与带表头的行组、已标注问答对 | 行列归属、页码或工作表、回答与问题是否配对 |
| 多条件、无答案、历史版本问题 | 比较直接检索、问题分解和重排，加入同名旧文档、禁用段和过滤条件 | 无答案拒答率、失效内容命中、分阶段耗时与调用次数 |

先固定来源文档和答案所在页、行或文本区间。**换分段规则后，旧 segmentId 不能直接作为新索引的唯一标准答案**，应按来源区间重新映射标注。固定分段比较检索方式，再固定检索策略比较分段。复用评测中心查看 Recall@K、MRR、nDCG@K 和无答案拒答率，应用级测试再核对引用准确率。没有真实业务基线前，不预设最优段长和阈值。

## 7. 验证范围

- Java 21，Maven 离线定向测试通过 111 项。知识库 78、Elasticsearch 适配 4、Web 4、智能体及应用挂载 9、工作流 16。Elasticsearch 传输测试使用本机模拟 HTTP 服务。
- Vue Vitest 通过 47 项，范围为 `src/knowledge-hub` 和 `src/agent-flow/components/AgentKnowledgeConfig.test.ts`。额外用向导脚本、模拟回调和客户端数据检查请求体、进度和 201 段分页。
- 额外复现使用 MockMvc、真实 DatasetController、模拟数据库 Mapper，以及独立 H2/JDBC 实例和仓库 [FakeEmbeddingProvider](../agentstart-context/agentstart-knowledge/src/test/java/io/aigoodle/knowledge/support/FakeEmbeddingProvider.java)。跨入口对照直接调用管线、节点执行器和智能体工具。额外样例未计入上述测试数量。
- 未连接生产库，未调用付费模型，未对真实外部向量库做性能或中文检索效果测试，未做浏览器端到端验证。本文给出诊断和改造方案，业务逻辑保持原状。
