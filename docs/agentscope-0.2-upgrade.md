# AgentStart 0.2：AgentScope 执行底座升级

> 本文记录此前迁移阶段；当前接口及依赖状态以 [平台 AI 契约与适配边界](platform-ai-contracts.md) 为准。后续已删除 Spring AI 兼容层，业务改用平台类型，旧 `getNative*` API 已移除。

本次开发版本为 `0.2.0-SNAPSHOT`，AgentScope 从 `2.0.3` 升级到 Maven Central 已发布的 `2.1.0-beta2`，MCP SDK 升级到 `2.2.0`。AgentScope 当前依赖是 beta，部署前应在目标供应商和基础设施上执行验收。

## 能力归属

| 链路 | 0.2 行为 |
| --- | --- |
| 新建 Agent 应用、未显式指定 runtime 的 Agent 节点 | 默认使用 AGENTSCOPE；已保存的 NATIVE 配置作为别名进入 SDK，历史检查点保留原解码协议 |
| 工作流 Agent 节点 | 通过 AgentRuntime 调用 HarnessAgent，使用 SDK 推理循环、上下文压缩和记忆工具 |
| LLM | 当前内置 OpenAI 兼容供应商、DeepSeek、Qwen、Kimi、智谱、火山、SiliconFlow 和 Ollama 使用 AgentScope 模型实现 |
| 工作流 LLM / 分类 / 参数提取 / 动态表单 | 使用 AgentScope 原生消息、选项与模型调用 |
| 既有 ChatClient 兼容调用 | 保留兼容接口，不使用 Spring AI 供应商 HTTP 客户端 |
| Embedding | 使用 AgentScope OpenAITextEmbedding / OllamaTextEmbedding，复用平台向量存储与计量 |
| 工具与 MCP | SDK Toolkit 调度平台工具网关，保留权限、限流、预算与审计；MCP 富内容由 SDK 转换并保留结构化结果 |
| 用户业务记忆和知识库 | 保留既有平台接口；Harness 模式的长期记忆由 SDK 工作区管理，平台保存会话记录，避免双重事实抽取 |
| 图片、视频、Rerank | 保留现有供应商/检索实现；本次未把未验证的能力映射成 LLM 接口 |

模型目录、租户凭证、供应商默认 URL、模型配置和发布版本继续由 AgentStart 管理。提供商 SPI 已改为直接返回 AgentScope `Model` / `EmbeddingModel`；DeepSeek、火山引擎及通用 OpenAI/Ollama 工厂不再创建 Spring AI 模型。第三方提供者也实现同一原生 SPI，无需进入运行模块的供应商白名单。模型模块单独运行时也使用 AgentScope，SDK 已移入 foundation，补齐独立模型调用所需的 Reactor Netty 传递依赖。

Agent 策略、工具注解及注册已继续迁移，详见 [Agent 策略迁移](agentscope-agent-strategy-migration.md)。

### Spring AI 迁移边界

模型提供商迁移之后，继续完成了知识库底层与工作流 LLM 的原生迁移，详见 [知识库与工作流迁移](agentscope-knowledge-workflow-migration.md)。**整个工程尚未完全移除 Spring AI**。`spring-ai-openai`、`spring-ai-ollama`、`spring-ai-deepseek` 提供商依赖已移除。旧 `ChatClient` / `ChatOptions` / Embedding 兼容接口、可选 MCP 服务端 starter 仍依赖 Spring AI；知识库文档读取、向量存储、检索与工作流 LLM 节点已在后续改造中迁出；模型兼容适配集中到 `agentstart-model.compat`，只转消息与选项，不创建供应商客户端。不能把提供商目录没有 Spring AI import 等同于整个依赖树已清零。

新调用方使用 `ModelService.getNativeChatModel(...)` / `getNativeEmbeddingModel(...)`。Agent 节点直接复用 `ModelInstance` 中缓存的原生模型，再叠加单次执行参数与原生调用计量，不会另建一套客户端。工作流 LLM 节点直接使用原生模型，兼容视图供尚未迁出的通用调用方使用。`AgentScopeOptions` 直接转换参数别名、思考模式、扩展 body、超时及重试配置；单次参数覆盖不会重置模型端点上的超时和重试策略。

## 工作流执行链

`触发器 / API / 渠道 → 工作流 → AgentRuntime → HarnessAgent → 模型 → Toolkit → 平台工具网关 → MCP / 业务工具 → Agent → 后续工作流节点`

Agent 节点的模型选择、提示词、工具、技能、知识库、委派 Agent、模型设置、调用预算和记忆开关均传入运行时。`modelId` 选择也会在 AgentScope 模式下解析。

工具需要审批时，节点进入持久化等待状态，通过现有 HumanInteraction 表单为每项工具调用收集 `APPROVE` / `DENY`。表单显示工具名和待执行参数。后续提交恢复原 Agent run，不重新发送最初的用户请求。连续多轮审批轮换访问令牌和去重事件 ID；取消和等待超时同时清理 SDK Agent run 与交互状态。

Agent 节点失败默认不可自动重试，避免工作流重新执行已经产生副作用的工具。当前保留 SDK AgentState 快照与平台工作流检查点，不声称具有 2.1 DurableRuntime 的任意中途崩溃重放语义：进程在非幂等工具执行中退出时，仍需按现有工作流恢复规则人工核对结果。

`streamOutput: true` 可把 Agent 的文本增量直接推送到工作流聊天流；默认通过节点结果交给后续 ANSWER / END 节点，避免重复输出。审批恢复通过最终结果继续流程。

## Token 与费用

- 每轮原生模型请求记录供应商报告的输入、输出 Token、耗时和结果；原生客户端暴露的重试请求也逐次记录。
- 计量携带执行租户、应用、会话、Agent run 和工作流节点归属，避免把共享模型资源租户误记成消费租户。
- `AgentResponse.usage` 与持久化 `MODEL_USAGE` / `RUN_USAGE` 事件保存输入、输出、缓存读写、推理 Token 和工具结果输入 Token。缓存与推理为子集，不重复加入总量。
- `maxTotalTokens` 控制累计报告用量，达到预算后阻止后续模型请求；它是执行预算，不是供应商计费硬上限，当前请求可能超出预算，未报告的用量不能推算成准确账单。
- `maxModelCalls`、`maxToolCalls` 在审批恢复后延续计数。SDK 内置记忆工具也计入工具调用上限。
- 上下文达到阈值后由 Harness 压缩，压缩、记忆抽取和整理使用的模型同样经过计量与调用预算。
- Agent 实例按调用创建，因此记忆维护的十分钟窗口通过共享 AgentStateStore 的版本写入协调，避免每次重建实例都重复触发额外模型调用。
- 工作流节点在多轮等待/恢复时只报告新增 Token；节点输出的 usage 保留整个 Agent run 的累计值。
- 费用沿用平台配置的模型价格；没有价格或供应商未报告用量时，不生成推测性账单。缓存价格折扣未另行建模。

## 日志与链路

工作流、Agent、模型和工具通过 ObservationContext 关联。Reactor 上下文注册了调用身份、模型归属与观测上下文的访问器，虚拟线程和工具工作线程显式恢复可信身份。

控制台 MDC 字段：`agentTraceId`、`workflowRunId`、`agentRunId`、`agentNodeId`、`agentTenantId`。持久化工作流检查点保存初始 TraceContext，审批恢复继续原 trace。Agent 事件同时记录 TRACE_CONTEXT，便于从 run 定位链路。

MCP 请求 `_meta` 附带 `agentstart/traceId` 和 `agentstart/runId`，远端可用这些字段关联自身日志；授权仍按调用传递。

## 配置与数据迁移

```yaml
spring-agent:
  agentscope:
    state-store: jdbc
    harness:
      enabled: true
    workspace: ${AGENTSCOPE_WORKSPACE:data/agentscope/workspaces}
    memory:
      enabled: true
    compaction:
      trigger-tokens: 24000
```

- `goodle_app_model_configs` 新增可空 BIGINT 字段 `max_total_tokens`，启动 SQL 包含幂等 ALTER；现有审批、运行与工作流检查点表继续使用。
- 生产环境应保留 AgentStateStore 的 JDBC 数据，以及配置的工作区目录。多实例应使用同一持久化工作区/共享卷，不能把用户记忆放在容器临时目录。
- 工作区按包含租户的用户标识和 Agent 标识哈希隔离，关闭默认 Shell、文件、Web、工作区技能和动态子 Agent 工具。
- `memoryEnabled: false` 时不注入工作区长期记忆。
- SDK 合并记忆目前不能按原会话精确删除派生事实。忘记会话时会清除此用户的 SDK 派生工作区记忆；平台自身仍按既有规则删除会话/个人记忆。忘记用户会清理其全部 SDK 状态。
- Embedding 模型需要明确的向量维度，可来自供应商目录或 `dimensions` 配置；切换向量维度后仍需按既有知识库流程重建索引。
- 原生 Embedding 客户端在模型配置失效、租户缓存清理和应用关闭时释放；连接测试使用同一运行时工厂，独立探测实例在结束后关闭。
- OpenAI Java SDK 的 core/client 版本统一为 `4.116.0`，避免 AgentScope Embedding 客户端与 Spring AI 兼容类型间出现二进制版本混用。

## 验证入口

```bash
mvn -B -T1 test
mvn -B -T1 -pl agentstart-server -am package -DskipTests
cd frontend/vue-agentstart
pnpm run typecheck
pnpm test
pnpm run build
```

新增集成测试覆盖原生模型 HTTP、真实 Embedding HTTP、工作流两轮审批恢复与取消、数据库用量归属、trace 延续、Token 预算跨恢复、SDK 记忆跨会话隔离/忘记和既有 ChatClient 工具调用兼容。供应商生产接口、生产数据库、Redis 和共享卷仍需在部署环境验收。

## 本次验证结果（2026-12-09）

- 根目录 `mvn -B -T1 verify`：69 个模块通过；Surefire 报告共 1130 项测试，0 失败、0 错误、18 项按条件跳过。
- 已生成 `agentstart-server/target/agentstart-server-0.2.0-SNAPSHOT.jar`；检查包内存在 Harness、原生模型、Embedding、MCP 转换类及原生模型自动装配配置，MCP / OpenAI 客户端版本一致。
- 前端 `pnpm run typecheck`、`pnpm run build` 通过；本次修改相关 4 项测试通过。
- 全量前端测试 295 项通过、1 项失败：未修改的 `ProviderHubShell.vue` 中 `.phs-loading-card` 的样式覆盖触发既有 `CardArchitecture.test.ts` 规则。本次未调整该供应商页面样式。
- 实际云端供应商、生产数据迁移、共享卷和生产部署尚未执行；测试使用本地 HTTP/MCP 夹具及测试数据库。


### 提供商迁移补充验证

- 清理旧产物后构建，再执行根工程 `mvn -B -T1 verify`，69 个模块全部通过。
- 当前后端测试 1130 项，1112 项通过、18 项跳过，0 失败、0 错误。
- 火山本地 HTTP 测试验证原生 API 与旧 ChatClient 共享模型实例、`endpointId` 路由、参数覆盖、思考开关和供应商 Token 用量。服务端工作流集成验证两轮审批恢复、用量落库和取消。
- 检查生成的服务端 JAR：包含新的原生提供商工厂与参数转换器，不含 `spring-ai-openai`、`spring-ai-ollama`、`spring-ai-deepseek`。Spring AI 核心兼容接口及存储等依赖仍保留。
