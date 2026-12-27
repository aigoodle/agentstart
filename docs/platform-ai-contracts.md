# 平台 AI 契约与适配边界

Spring Boot 继续承担应用装配、Web 和事务。Spring AI 的 BOM、客户端、模型兼容层和 MCP starter 依赖已移除；根构建以 Maven Enforcer 禁止直接或传递引入 `org.springframework.ai:*`。

## 选择 Maven 依赖

业务模块只声明所调用的接口。宿主负责选择实现，平台各模块版本由根 POM 的 `dependencyManagement` 统一管理。SDK 版本集中在 `agentscope.version`。保留原 Java 包名，迁移后请重新构建依赖这些类型的模块。

| 开发任务 | 最小平台依赖 | 扩展或调用入口 |
| --- | --- | --- |
| 调用模型和消费流式响应 | `agentstart-ai-api` | `ModelClientProvider`、`ModelClient`、`ChatModel`、`EmbeddingModel` |
| 新供应商、后端或计量装饰器 | `agentstart-model-spi` | `ModelProvider`、`ModelBackend`、`ChatModelDecorator`、`EmbeddingModelDecorator` |
| 复用供应商预设或自行装配缓存 | `agentstart-model-support` | `BuiltinModelProviders`、`ModelProviderRegistry`、`ModelInstanceFactory` |
| 运行时按租户解析模型 | `agentstart-model-support` | `ModelInstanceResolver` |
| 接收 Agent 模型计量事件 | `agentstart-observability-api` | `LlmMeasurementSink`、`LlmCallMeasurement` |
| 实现带身份的工具或权限策略 | `agentstart-tool-api` | `ContextualToolDefinition`、`ToolExecutionContextProvider`、`ToolExecutionPolicy`、`ToolExecutionListener` |
| 调用已发布应用 | `agentstart-agent-api` | `AgentClient`、`AgentRequest`、`AgentResponse` |
| 执行已解析定义、增加运行时或审计 | `agentstart-agent-api` | `AgentRuntime`、`AgentRuntimeExtension`、`AgentRuntimeInterceptor` |
| 扩展工具或记忆 | `agentstart-tool-api` 或 `agentstart-memory-api` | `ToolDefinition`、`ToolProvider`、`@Tool`、`MemoryManager`、`MemoryStore` |
| 接入向量索引 | `agentstart-vector-spi` | `VectorIndex`、`VectorIndexBackend`、`JdbcVectorIndexBackend` |

`agentstart-ai-api` 的生产依赖只有 Reactor 和 Jackson 注解。模型 SPI 保留可选的 MyBatis 枚举注解以兼容已存储的模型类型，向量 SPI 的 Spring JDBC 依赖仅用于 JDBC 接口。Agent API 通过工具和记忆契约复用公共类型。契约模块均可脱离模型管理、Agent 管理、数据库和 AgentScope 单独使用。

## 业务接入

以下方法放在业务服务中，两个接口由构造器注入。租户标识来自服务端可信身份。调用已发布应用时，空版本号表示本次请求开始时的当前发布版本。

```java
import io.aigoodle.agent.api.AgentClient;
import io.aigoodle.agent.api.AgentRequest;
import io.aigoodle.agent.api.AgentResponse;
import io.aigoodle.model.runtime.ModelClientProvider;
import java.util.function.Consumer;

record AssistantService(ModelClientProvider models, AgentClient agents) {
    String ask(String tenantId, String modelId, String question) {
        return models.getModelClient(tenantId, modelId)
                .prompt().user(question).call().content();
    }

    AgentResponse run(String tenantId, String appId, String question, Consumer<String> tokens) {
        return agents.runPublished(tenantId, appId, null, AgentRequest.of(question), null, tokens);
    }
}
```

模型流式调用使用 `prompt().user(question).stream()`，返回平台 `Flux<ChatResponse>`。一次订阅对应一次推理请求。同步 `call()` 会等待流结束，保留最后到达的用量帧。需要先校验输入再建立 SSE 时，调用 `AgentClient.prepare`，随后在同一份 `PreparedAgent` 上调用 `run`。草稿入口须在授权后单独调用 `previewDraft`。Web 和 Completion 接入使用该接口，RAG 查询规划使用 `ModelClientProvider`。

## 宿主装配和选择顺序

[供应商配置、能力覆盖、技能包和 OpenSandbox 部署示例](model-skill-extensions.md)

1. **模型**。管理服务 `agentstart-model` 解析租户、凭证和端点。供应商 Bean 优先于同名内置预设。共享后端优先使用宿主注入的 `ModelBackend`，否则在需要推理时通过 `META-INF/services/io.aigoodle.model.provider.ModelBackend` 发现唯一实现。未安装或存在多个候选会明确报错。使用默认实现时引入 `agentstart-model-agentscope`，不安装 Agent 引擎也能独立调用模型。
2. **Agent**。管理模块 `agentstart-agent` 负责版本绑定、策略拦截、状态与路由。`agentstart-runtime-agentscope` 引入模型适配，注册运行时、SDK 工具包装和隔离评测工厂。其他引擎可注册唯一类型的 `AgentRuntimeExtension` Bean，并通过 `capabilities()` 声明能力。未声明时，同步导出默认关闭。隔离评测只使用显式允许的工具与只读历史，缺少对应的 `IsolatedAgentRuntimeFactory` 或快照标识不一致时拒绝执行。
3. **向量检索**。独立使用 `agentstart-knowledge` 的宿主需为默认内存或 JDBC 索引引入 `agentstart-vector-agentscope`，或提供自有实现。业务 `VectorStoreFactory` 优先，默认索引依次使用宿主 Bean 和唯一 Java SPI 实现。服务端已装配默认适配器。显式分段 ID 保持原值，未指定 ID 的临时文档使用 UUID。
4. **工具与记忆**。平台负责注解扫描、权限网关和用户上下文。SDK 工具 Bean 仅在安装对应运行时后注册。记忆读写和召回对外使用平台接口，持久化和工作区实现分别装配。

## 调用链与扩展约束

```text
ModelClientProvider ──┐
                      ├─ 租户模型实例 → 通用业务装饰器 ─┬─ 直接调用计量 → ModelClient
ModelInstanceResolver ┘                                 └─ Agent 预算与计量 → 推理循环
```

- **模型治理**。普通 `ChatModelDecorator` 按 Spring 顺序装配一次，两个入口共用。限流、鉴权和脱敏均放在这条链上。只有普通调用的计量扩展才实现 `ChatModelDecorator.DirectObservation`，统一放在普通调用最外层。Agent 使用 `getAgentChatModel()`，并按供应商尝试记录预算。兼容方法 `getProviderChatModel()` 已弃用，也会返回经过治理的模型。
- **实例生命周期**。持久化端点按租户、端点 ID 和模型类型缓存。没有 ID 的临时端点由调用方关闭。聊天和向量连通性测试均调用 `build` 后立即关闭，避免用旧客户端验证新配置。装饰器抛出异常或返回空值时，工厂关闭底层资源并终止构建。
- **工具授权**。Spring 宿主通过 `ToolExecutionContextProvider` 提供可信身份，Agent 在创建执行上下文前校验租户。原生工具回调通过类型解析网关和身份提供者，有多个候选时需要唯一主实现。上下文日志省略元数据，工具仍能按业务需要读取。
- **快照路由**。带租户的事件查询、取消、审批恢复均使用已校验的同一份快照选择运行时。运行时实现仍负责在实际读写时检查租户、状态和版本。
- **响应式链路**。观测核心模块按类路径装配 `ReactiveObservationAutoConfiguration`，集中传播身份、模型计量归属和父链路。单独部署 WebFlux 组件时保留身份传播。Servlet 专属异常处理器仅在 MVC 环境装配。

## 模型供应商与 AgentScope Java

平台的 `ModelProvider` 负责目录、凭证规则、远端模型发现和模型名解析。内置供应商把聊天和向量模型的构造交给 `ModelBackend`。默认实现 `AgentScopeProviderModels` 使用 AgentScope Java 2.1.0-beta2。业务层保留平台 `ChatModel` 和 `EmbeddingModel`，AgentScope Runtime 复用缓存中的原生模型，按运行叠加参数。

| 平台供应商 | SDK 聊天 Provider | 说明 |
| --- | --- | --- |
| `openai` | `openai` | 使用 Chat Completions |
| `deepseek` | `deepseek` | 使用 SDK 的 DeepSeek 格式化器和能力声明 |
| `moonshot` | `kimi` | 保留 Kimi 现有数据标识和凭证 |
| `zhipu` | `glm` | 保留智谱现有数据标识和凭证 |
| `qwen` | `dashscope` 或 `openai` | 按下文规则保留已配置的网关 |
| `ollama` | `ollama` | 保留模型标签和端点生成参数 |
| 火山方舟、SiliconFlow、vLLM、自定义兼容服务 | `openai` | 方舟继续优先使用 `endpointId`，vLLM 可免密 |

聊天模型通过 `ModelRegistry.resolve` 和 `ModelCreationContext` 创建。SDK 的全局缓存关闭，平台按租户、端点 ID、模型类型缓存并负责失效。SDK 分发包合并各扩展的 ServiceLoader 声明，也包含 MiniMax Provider。扩展可用与平台已配置供应商是两件事，新增供应商仍需注册目录和凭证规则。

Qwen 使用以下规则选择聊天协议。

- 未填写地址时，默认调用百炼原生 DashScope。显式填写官方根地址 `https://dashscope.aliyuncs.com` 也使用原生协议。
- 显式填写 `/compatible-mode/v1` 地址、其他兼容网关或 `chatCompletionsPath` 时，保留 OpenAI 协议。无需修改旧凭证。
- 可在模型端点属性中设置 `chatProtocol` 为 `openai` 或 `dashscope`。自建原生网关使用根地址，SDK 自动拼接原生路径。原生协议与自定义 `chatCompletionsPath` 不能同时指定。
- DashScope 在创建模型时确定思考开关。平台按需创建同一端点内的开关实例，工作流和 Agent 的单次覆盖不会修改其他请求的默认值。

向量模型沿用 SDK 的 `OpenAITextEmbedding` 和 `OllamaTextEmbedding`。图片、视频、语音和远端模型列表保持既有供应商实现，聊天协议切换不改变这些功能。

## 新运行与历史恢复

服务端和 Spring Boot Starter 均安装 `agentstart-runtime-agentscope`。通过注册表发起新运行时，空值和 `NATIVE` 使用 `spring-agent.agent.default-runtime`，默认值为 `AGENTSCOPE`。新增应用未指定类型时保存当前默认值。修改默认值不会重写已明确指定运行时的应用。扩展应把自己的实际类型写入运行快照，保留旧适配器直至相关运行结束。缺少所选运行时会在发布或运行时返回 `agent_runtime_unavailable`。宿主可显式选择其他已注册的 `AgentRuntimeExtension`。旧 `NATIVE` 快照仍用历史处理器读取事件、恢复审批和取消。兼容入口 `AgentService.runStandalone` 已弃用，标准运行路径不会调用它。

## 计量与链路

运行时通过 `LlmMeasurementSink` 上报事件。默认服务端和 Spring Boot Starter 显式安装 `agentstart-observability`，由该模块提供计量存储和计价。单独引用 `agentstart-runtime-agentscope` 时，如需记录费用，须装配计量模块或提供自己的计量出口。关闭 `spring-agent.observability.enabled` 会禁用默认计量出口，模型预算仍然生效。

计量事件及 `TokenUsage`、`ModelCallContext` 已移到 `agentstart-observability-api`，Java 包名保持不变。直接使用旧 `withPayload(input, output, scope)` 的调用方需改为显式传入 `conversationId`、`runId` 和 `nodeId`。自定义 AgentScope 工厂的模型依赖改用 `ModelInstanceResolver`，已有 `ModelService` 实现该接口。升级时需要重新编译接入模块。

模型装饰器也使用平台接口。模型调用、供应商重试、首 token、成功、失败和取消统一计量并关联工作流节点及父执行。用量取终态累计值，不逐片相加；缓存和 reasoning token 是明细，不重复加入总量。向量调用使用独立 embedding 运行类型。输入输出先转换为平台 JSON 数据，再进入既有快照和脱敏策略，避免把对象写成类型占位符。

## MCP 服务端

可选 MCP 鉴权 starter 改用原生 MCP SDK 2.2 的服务端和平台 WebFlux Streamable HTTP 传输。SDK 仍作为协议适配依赖保留。平台传输改编自 Spring AI `mcp-spring-webflux` 2.0.1 的 Apache-2.0 源码，保留版权头、NOTICE 和 LICENSE；没有 Spring AI 二进制依赖，后续需跟踪上游传输修复。

新配置前缀 `spring-agent.mcp.server`，包括 `enabled`、`endpoint`（默认 `/mcp`）、`name`、`version`、`keep-alive-interval`、`disallow-delete`。迁移时兼容读取旧 `spring.ai.mcp.server.enabled/name/version` 和 `spring.ai.mcp.server.streamable-http.mcp-endpoint`，新配置优先。服务端通过 `McpServerFeatures.AsyncToolSpecification` bean 注册协议工具；不再使用 Spring AI 注解自动发布。此服务端提供 Streamable HTTP；原 SSE 服务端配置需要迁移。对外 MCP 客户端能力不受此项配置迁移影响。

## 更换底座的范围

更换聊天和向量模型底座时，可在宿主应用中注册一个 `io.aigoodle.model.provider.ModelBackend` Bean，返回平台 `ChatModel` 和 `EmbeddingModel`。自动配置将它注入使用共享后端的供应商。单独替换某一家仍可注册同名 `ModelProvider`。宿主自行实现的模型可通过消息适配继续供 AgentScope 使用。替换模型工厂不会卸载 AgentScope 依赖，若还要更换 Agent 引擎或向量存储，需分别实现 `AgentRuntimeExtension` 或 `VectorIndex`。

持久化状态仍有版本边界：历史 AgentScope 检查点包含 SDK 状态，不能假设新引擎直接恢复；向量维度、距离算法和索引结构变化仍需重建或迁移。平台接口减少改动范围，不承诺持久化数据自动跨引擎兼容。

## 验证

根 POM 的 Maven Enforcer 对契约、模型通用支持和 RAG 模块检查传递依赖。新增契约模块请设置 `agentstart.contract.check.skip=false`。源码边界测试 `PlatformContractTest` 自动遍历 Maven 子模块，检查业务是否直接引用 SDK 或具体适配包，并限制运行时直接依赖模型管理服务与计量存储。独立类路径测试覆盖模型 SPI、Agent API 和 Agent 管理模块。服务端集成测试覆盖模型推理、工具调用、审批恢复及工作流事件。

在仓库根目录运行全量验证，使用独立构建目录可避免与 IDE 正在编译的默认目录冲突。

```bash
mvn -B -T3 -Dagentstart.build.directory=target-ai-contracts/platform-boundaries verify
```

供应商 HTTP 测试使用本地桩服务，外部模型和向量数据库仍需在配置了真实环境的部署中验收。
