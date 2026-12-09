# 平台 AI 契约与适配边界

Spring Boot 继续承担应用装配、Web 和事务。Spring AI 的 BOM、客户端、模型兼容层和 MCP starter 依赖已移除；根构建以 Maven Enforcer 禁止直接或传递引入 `org.springframework.ai:*`。

## 业务使用平台类型

新增 `agentstart-foundation/agentstart-ai-api`，生产依赖只有 Reactor 和 Jackson 注解，不依赖 AgentScope 或 Spring AI。它定义 `ChatModel`、`ChatMessage`、`ContentBlock`、`ChatOptions`、`ChatResponse`、`ChatUsage`、`EmbeddingModel` 等。扩展值限定为 JSON 数据；请求、消息及 schema 复制嵌套数据，向量复制数组，避免缓存对象被外部修改。

`ModelProvider`、`ModelService`、`ModelInstance` 和 `ModelClient` 只暴露平台类型。业务调用 `getChatModel`、`getEmbeddingModel`、`getModelClient`；供应商地址、凭证、模型目录和租户策略继续由平台管理。`ModelOptions` 负责平台参数归一化。

`model.adapter.agentscope` 负责供应商 SDK 创建、消息与富内容转换、选项覆盖、结构化输出及重试观察器桥接。AgentScope 的类型只出现在适配实现中。`agentstart-runtime-agentscope` 实现 Agent 执行，包括 Function Calling 循环；业务 Agent、工作流、RAG 和插件 Agent 不再导入 SDK 类型。

工具使用平台 `ToolDefinition`、`ToolRegistry.selectedTools` 和 `io.aigoodle.tool.annotation.Tool/ToolParam`。注解扫描在平台生成 schema，支持嵌套参数和异步返回值；调用仍经过治理网关及 Spring AOP。SDK 工具注册属于适配层。

知识库使用平台 `IndexDocument`、`VectorIndex`、`VectorStoreFactory` 和 `EmbeddingModel`。AgentScope 文档与向量存储实现封装在存储适配中；文档 ID、分数和业务元数据通过显式转换保存。检索、工作流和知识库业务不需要 SDK Document。

## 计量与链路

模型装饰器也使用平台接口。模型调用、供应商重试、首 token、成功、失败和取消统一计量并关联工作流节点及父执行。用量取终态累计值，不逐片相加；缓存和 reasoning token 是明细，不重复加入总量。向量调用使用独立 embedding 运行类型。输入输出先转换为平台 JSON 数据，再进入既有快照和脱敏策略，避免把对象写成类型占位符。

## MCP 服务端

可选 MCP 鉴权 starter 改用原生 MCP SDK 2.2 的服务端和平台 WebFlux Streamable HTTP 传输。SDK 仍作为协议适配依赖保留。平台传输改编自 Spring AI `mcp-spring-webflux` 2.0.1 的 Apache-2.0 源码，保留版权头、NOTICE 和 LICENSE；没有 Spring AI 二进制依赖，后续需跟踪上游传输修复。

新配置前缀 `spring-agent.mcp.server`，包括 `enabled`、`endpoint`（默认 `/mcp`）、`name`、`version`、`keep-alive-interval`、`disallow-delete`。迁移时兼容读取旧 `spring.ai.mcp.server.enabled/name/version` 和 `spring.ai.mcp.server.streamable-http.mcp-endpoint`，新配置优先。服务端通过 `McpServerFeatures.AsyncToolSpecification` bean 注册协议工具；不再使用 Spring AI 注解自动发布。此服务端提供 Streamable HTTP；原 SSE 服务端配置需要迁移。对外 MCP 客户端能力不受此项配置迁移影响。

## 更换底座的范围

更换模型框架时实现平台 ChatModel/EmbeddingModel 并替换供应商适配；更换 Agent 引擎时实现平台执行 SPI 和运行时装配；更换向量实现时实现 VectorIndex。业务接口无需透传新 SDK 类型。

持久化状态仍有版本边界：历史 AgentScope 检查点包含 SDK 状态，不能假设新引擎直接恢复；向量维度、距离算法和索引结构变化仍需重建或迁移。平台接口减少改动范围，不承诺持久化数据自动跨引擎兼容。

## 验证

契约模块包含无 SDK 类路径及业务源码边界检查；适配测试覆盖富消息、工具参数、结构化输出和终态用量；链路测试覆盖失败、取消及快照内容；MCP 测试通过实际本地 HTTP 完成初始化、发现和带鉴权工具调用。

为避免 IDE 同时写入默认 target 导致类文件竞争，可使用独立构建目录：

```bash
mvn -B -T1 -Dagentstart.build.directory=target-ai-contracts clean verify
```

服务端产物位于 `agentstart-server/target-ai-contracts/agentstart-server-0.2.0-SNAPSHOT.jar`。本次未重启运行中的服务。

2026-12-09 验收：上述 clean verify 命令完成，70 模块全部成功；Surefire 1147 项测试，1129 项通过、18 项跳过、0 失败、0 错误。最终服务端 JAR 无 Spring AI 库；ai-api、agent、workflow、rag、rag-tools、plugin-agent 的 381 个生产 class 均无 AgentScope/Spring AI 二进制引用；模型模块旧 compat 类未进入产物。该结果不代表所有外部供应商及实际生产向量数据库都已在线验收，跳过的外部环境测试仍需部署环境运行。
