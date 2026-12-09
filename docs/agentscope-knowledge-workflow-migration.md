# 知识库与工作流：AgentScope 原生迁移

> 本文记录此前迁移阶段；当前接口及依赖状态以 [平台 AI 契约与适配边界](platform-ai-contracts.md) 为准。后续已删除 Spring AI 兼容层，业务改用平台类型，旧 `getNative*` API 已移除。

本阶段继续使用 `0.2.0-SNAPSHOT` 和 AgentScope `2.1.0-beta2`，不自动改写生产索引，也不提交生产模型请求。

## 保留的业务能力

知识库目录、文档及分段管理、处理规则、元数据、租户权限、证据引用、查询规划、多路召回、融合与重排策略继续由平台管理。工作流节点配置、提示词模板、会话历史、结构化输出、实时输出与取消接口保留。

## 已切换的执行链路

- `ModelService` 提供原生 `Model` / `EmbeddingModel` 和轻量 `NativeChatClient`，直接使用 AgentScope `Msg`、`GenerateOptions`、`ChatResponse`。
- LLM、问题分类、参数提取、日程提取、动态表单的模型调用，以及知识检索的查询规划、模型重排，均不再经过 Spring AI ChatClient。
- `VectorStoreFactory` 接收原生 Embedding；`AgentScopeVectorIndex` 使用 `SimpleKnowledge.addDocuments/retrieve` 完成文本嵌入与召回，底层契约为 `VDBStoreBase`。
- 内存存储使用 AgentScope `InMemoryStore`，PostgreSQL、Milvus 和 Elasticsearch 使用 SDK 对应适配器。JDBC 提供实现相同原生 VDB 契约的持久化适配，继续读取现有向量格式。
- Elasticsearch 的 API Key、多地址和非 cosine 配置通过共享 Rest5Client 的原生 VDB 扩展保留，因为当前 SDK builder 没有这些注入能力；普通配置直接使用 SDK ElasticsearchStore。写入和删除后刷新索引，避免刚完成的索引任务读到旧数据。
- 个人记忆的 pgvector 实现使用原生 Embedding 与既有 SQL 表。租户、所有者、会话过滤仍在 SQL top-k 之前执行；SDK 通用搜索接口没有这些过滤字段，不能用搜索后过滤替代。
- 文档结构解析保留平台实现，通用文本提取直接使用 Apache Tika；移除 Spring AI 文档读取依赖。

## 正确性与计量

- 业务文档 ID 保留在 payload；原生 docId 对齐持久化分段向量 ID。这样 SDK 按 docId 删除时，不会误删同一业务文档的其他分段。
- 按旧平台相似度尺度转换 Elasticsearch 和 L2 得分，再应用阈值，避免切换 SDK 后沿用同一阈值却召回不同范围。索引版本、元数据过滤在最终 top-k 之前执行。扩大候选池时复用同一个查询向量，不额外调用 Embedding。外部服务对候选数的限制仍可能使极大规模的过滤查询返回明确错误；应清理无用的旧索引代。
- JDBC 检索和删除包含 tenant + dataset；历史行按知识库所属租户回填。外部库使用包含完整 tenant/dataset 身份的独立命名空间，避免清洗字符串产生碰撞。
- 原生模型与 Embedding 注册独立计量、错误、取消及追踪装饰器。执行租户、应用、会话、run、node 在异步边界前捕获，避免把凭证所属租户记为消费租户。
- Agent Runtime 继续在原始模型外维护自己的调用/Token 预算；其原生模型绕过通用装饰器，避免双重计量。
- 流式 LLM 消费同一条模型流，保留最后一帧 usage，重复读取文本不重新调用模型。流结束后回写该节点对应 attempt 的用量和输出，不能覆盖另一次尝试。
- 文档嵌入并发最多 32，校验向量维度及有限数值。模型凭证或配置失效后，索引管理器刷新模型引用并释放旧后端。

## 现有索引迁移

JDBC 表格式兼容，增加 tenant_id 并按 dataset 所属租户回填。无需因为框架切换再次支付整库 Embedding 成本。

旧 Spring AI 外部索引的数据格式不同。新存储使用 `{prefix}as21_{tenant_dataset_hash}` 命名空间，保留旧表、集合、索引。现有数据库行标记为 `SPRING_AI`；旧外部索引在迁移前返回 `vector_reindex_required`，避免静默返回空召回。

执行 `POST /agent-start/datasets/{datasetId}/rag/migrate-native` 可迁移当前活动索引：

1. 校验当前租户的知识库与模型，获取数据库迁移租约，避免并发操作重复消耗 Embedding。
2. 按每页 200 段读取活动索引中的启用分段，保留业务分段、引用 ID 和内容，写入新的原生向量存储。
3. 对源分段做前后摘要校验，检查活动索引和模型引用未改变，再用事务更新原生状态；失败时保持旧标记并释放租约。
4. 返回重嵌入段数；兼容 JDBC 直接复用已有向量。再次请求已迁移的知识库不会重复计费。

迁移期间应停止编辑该知识库。摘要校验能发现迁移过程中大部分内容变动，但不提供与所有文档编辑操作共享的数据库快照。该接口同步执行，大库需要配置足够的请求超时；失败可重试，未完成的数据不会被标记为可检索。旧外部索引可供旧版本回退；不会自动删除。跨维度、跨后端切换仍应按索引重建流程执行。

## 外部适配器配置

- pgvector：默认从 spring.datasource.url/username/password 获取连接参数，也可显式设置 `spring-agent.knowledge.pgvector.jdbc-url/username/password`。自定义 DataSource 宿主需要显式提供这些参数。当前 SDK 创建 HNSW，要求 initialize-schema=true、index-type=HNSW；不支持的旧配置会明确报错。
- Milvus：SDK V2 使用 AUTOINDEX 和 vector 字段，新默认值已对齐；显式旧字段名或旧索引类型应调整后重建。URI、数据库、Token、用户名/密码及相似度参数保留。
- Elasticsearch：URI、Basic Auth、API Key 与相似度配置保留。新的 namespace 和 payload 格式同时接入稠密检索和 BM25 证据映射。

## 依赖边界与验证

知识库、查询规划和向量存储模块已移除 Spring AI vector-store、rag、tika/markdown reader 以及 pgvector/milvus/elasticsearch store 依赖。工作流的 LLM 类生产源码不再导入 Spring AI；旧 Agent 工具选择兼容、原生工具的旧桥接接口、旧 Agent 策略和 MCP 服务端等依赖仍在，因此不宣称全工程已清零 Spring AI。

新增验证覆盖原生 LLM HTTP 与末帧用量、流式节点用量持久化、原生调用归属、SDK Elasticsearch HTTP CRUD、索引版本过滤且查询只嵌入一次、稳定分段删除、JDBC 跨租户与重启读取、凭证失效刷新，以及迁移成功/失败/租约竞争。真实外部数据库和生产模型仍需部署环境验收。

最终验证：根目录 `mvn -B -T1 clean verify` 通过，得分兼容补充后再次执行 `mvn -B -T1 verify`，69 个模块全部成功。Surefire 共 1144 项，1126 项通过、18 项按外部环境条件跳过，0 失败、0 错误。服务端产物包含原生 Knowledge 及四种 SDK 存储；检查不含本阶段移除的 Spring AI RAG、向量存储和文档读取包。
