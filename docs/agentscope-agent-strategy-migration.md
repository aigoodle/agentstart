# Agent 策略原生迁移

> 本文记录此前迁移阶段；当前接口及依赖状态以 [平台 AI 契约与适配边界](platform-ai-contracts.md) 为准。后续已删除 Spring AI 兼容层，业务改用平台类型，旧 `getNative*` API 已移除。

本次将 Agent 的默认运行入口统一到 AgentScope `2.1.0-beta2`，保留平台应用、发布版本、工具权限、审批、审计及工作流恢复协议。

## 运行入口与策略

安装默认 AgentScope 工厂的服务中，旧应用与发布版本保存的 `NATIVE`（含空 runtime）作为输入别名进入 AgentScope。新运行快照统一保存 `AGENTSCOPE`，不修改历史发布版本与旧运行记录。草稿、发布版本、工作流 Agent 节点、直接调用 `AgentService`、委派 Agent 都通过运行时注册表选择 SDK。

| 策略 | 迁移后的行为 |
| --- | --- |
| `REACT` | SDK ReActAgent / HarnessAgent 负责推理、工具调用和审批；使用模型的原生工具调用接口。 |
| `FUNCTION_CALLING` | 使用同一 SDK 原生工具循环，移除 Spring AI ChatClient 内部的工具执行。 |
| `PLAN_EXECUTE` | 先通过同一原生模型生成有界 JSON 计划，再由 SDK 使用治理工具执行步骤并生成回答；计划作为 THOUGHT 步骤持久化。 |

规划模型调用与执行、压缩、记忆维护共享同一个调用/token 预算。规划输出单独校验，非法计划使本次执行失败。审批恢复从历史步骤恢复计划，避免重复生成与重复付费。规划内容不发送到用户回答的 token 流。

历史 `NATIVE` 运行仍由对应的历史检查点解码器读取；旧 ReAct 审批检查点恢复时，模型调用已改用 AgentScope 原生接口，不重复执行暂停前的模型轮次。未安装完整运行适配模块时，独立 agent 模块保留原生 Model 的文本 ReAct/Plan 编排兼容入口，Function Calling 使用 SDK ReActAgent；这些代码也不再调用 Spring AI。服务端包含完整适配模块，正常新运行统一交给 SDK。

旧的文本专用模型若不支持原生 tool calling，需替换为支持该能力的模型后使用 SDK 工具循环；历史文本检查点的恢复逻辑保留。宿主自定义运行后端仍通过 AgentRuntimeExtension 显式选择，未知后端继续报错。

## 工具与模型边界

- 删除生产代码中的 `SpringAiAgentScopeModel` 反向适配器，工厂直接使用模型实例缓存中的原生提供商模型。
- Agent 参数类型统一为 `GenerateOptions`，消息类型统一为 `Msg`；保留供应商参数别名、thinking 参数、超时和重试合并规则。
- 插件 `model.chat` 改为原生模型调用，保持租户模型权限、参数边界、调用身份及结果字段。
- 工具模块删除 `spring-ai-model` 直接依赖和 Spring ToolCallback 适配器；`ToolRegistry.agentTools(...)` 返回 SDK `AgentTool`，调用仍经过平台执行网关。
- 注解工具改用 `io.agentscope.core.tool.Tool` / `ToolParam`。每个参数显式声明 `name`；知识检索注解工具也已迁移。宿主自定义旧注解工具需一起换包名与参数声明。
- 知识库证据、查询预算及委派工具继续使用平台目录与权限，再作为 SDK Tool 接入，未绕过平台治理。

整个仓库仍有模型/观测的 Spring AI 兼容视图、OpenAI 协议 DTO 和可选 MCP 服务端 starter。此次移除了 Agent 执行与工具注册对这些接口的调用，不能据此声称整个工程的 Spring AI 依赖树已清零。

## 审批、记忆与日志

个人记忆关闭时，审批检查点仍可持久化；SDK session 按运行 ID 隔离，后续新运行不会复用该上下文。启用记忆时，首次切换到 SDK 的空会话会按租户、可信 owner、conversation 读取有界历史并通过 SDK 状态 API 导入；已有 SDK 会话不重复导入。

每次模型尝试记录 token 用量、缓存/推理 token 与调用次数；规划和恢复都计入同一累计预算。原生模型追踪带 tenant、app、conversation、Agent run，以及存在时的 workflow execution、node 关联，并记录首 token 耗时。完整工具参数与结果通过 SDK 事件按 tool call ID 关联。

## 验证

新增原生策略迁移测试覆盖三种策略、`NATIVE` 路由及规范化快照、规划预算、关闭个人记忆时的审批恢复、恢复时不重复规划及累计 token。既有工具治理、知识检索、委派、并发状态冲突、SDK 工作区记忆、历史文本检查点测试继续运行。

兼容模型视图的测试已移至 foundation/model，与其实现放在同一模块；删除已移除的反向适配器测试。2026-12-09 最终执行 `mvn -B -T1 clean verify`：69 个模块成功，1145 项测试中 1127 项通过、18 项跳过，0 失败、0 错误。包含独立 Java 进程重建 SDK/JDBC 状态后的审批恢复测试，以及真实本地 HTTP 模型、工作流和持久化日志的集成测试。

检查最终服务端 JAR 中 agent、runtime-agentscope、tools、rag-tools、plugin-agent、workflow、knowledge 七个模块的 531 个生产 class：无 `org/springframework/ai` 二进制引用，已删除的反向模型/旧工具回调类未进入产物。服务端仍包含四个 Spring AI 核心兼容库（client-chat、model、commons、template-st），用于尚未删除的通用兼容接口。
