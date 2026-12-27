# AgentStart 的 AgentScope 基座复用与模型目录审计

2026-12-24 · 工作树基准 `518712d` · Java 21 · 范围：项目后端、默认装配及本机插件安装条件。

**结论：AgentScope 是默认推理和 Agent 执行基座，模型目录与租户治理由 AgentStart 负责。** 不建议重写执行层。优先解决同一供应商在不同装配下声明不同能力的问题，并把目录与实际启用状态分开展示。

| 口径 | 供应商键 | 模型定义 | 解释 |
|---|---:|---:|---|
| 服务端基础装配 | 10 | 71 | 开启内置项，计入 Qwen 和火山增强实现，同名去重，不计本地数字人 |
| 叠加本机数字人 | 预计 11 | 预计 74 | 默认路径满足安装条件，增加 2 个视频、1 个 TTS；未启动完整 Spring 容器 |
| 租户已启用、已调用 | 未统计 | 未统计 | 未读取租户库、凭证或调用日志，未访问外部推理服务 |

这里的数量是注册键和目录条目，包含别名、本地服务及网关，不是独立厂商数、可用端点数或调用占比。

## 1. 复用了什么

根 `pom.xml:35` 锁定 AgentScope `2.1.0-beta2`。`agentstart-foundation/agentstart-agentscope-sdk/pom.xml:214` 聚合 SDK 并隔离部分依赖；升级时除了版本号还要检查打包、服务发现及 DashScope 工具排除规则。

| 层次 | 复用判断 | 代码依据与边界 |
|---|---|---|
| Agent 推理循环 | 直接复用 | `DefaultAgentScopeAgentFactory.open()` 在有 workspace 时构建 `HarnessAgent`，否则构建 `ReActAgent`。计划执行用 `PlanningAgentScopeModel` 包装模型，函数调用路径也构建 `ReActAgent`。平台另管审批、预算、状态恢复和工具授权。 |
| 聊天与向量化 | 默认后端复用 | `AgentScopeProviderModels` 实现平台 `ModelBackend`，聊天通过 SDK `ModelRegistry.resolve`，向量化走 Ollama 或 OpenAI SDK。`AgentScopeModelAdapter` 双向转换消息、工具、参数和响应。 |
| 工作流与知识库 | 间接复用 | `NodeModelResolver`、`ModelQueryPlanner` 取平台模型客户端，`VectorStoreManager` 取嵌入模型。更换模型后端不等于更换工作流引擎。 |
| 向量检索 | 直接复用 | `AgentScopeVectorIndex` 使用 `SimpleKnowledge` 和 SDK 文档、检索接口；部分存储实现也直接依赖 SDK，替换检索基座需一起验证。 |
| 图像、视频、语音 | 独立实现 | Qwen Image、Wan、Seedream、Seedance、vLLM Omni 和本机数字人有专用实现；不能把这些目录项计为 SDK 聊天接口覆盖。 |
| 目录与治理 | 平台自有 | 供应商注册、模型元数据、租户凭证、端点缓存和装饰器由平台维护。SDK 创建上下文关闭自身缓存。 |

**依赖核查**：生产 Java 文件中，30 个有 `io.agentscope` 导入：运行时 18、模型适配 1、向量适配 3、存储 7（Elasticsearch 3、Milvus 2、pgvector 2）。仅查 import 会漏掉使用全限定类名的 `AgentScopeModelAdapter`；服务端 `VisionRequestLogFilter` 另有日志类名字符串匹配。文件数衡量耦合范围，不代表代码复用率。

```text
工作流 / RAG / 普通请求 → 平台模型客户端 → 直接调用计量 ┐
Agent 执行 → AgentScopeModels → getAgentChatModel()  ├→ 共用治理后的模型 → Provider → ModelBackend → SDK
```

模型创建时从供应商进入后端；调用时 Agent 将平台模型转回 SDK 接口，因此不应绕过平台工厂直接新建客户端。`agentstart-model` 仅在测试范围依赖模型适配器，生产宿主可注入其他后端，否则按 Java SPI 发现实现。根 POM 的 `enforce-platform-contracts` 对启用该规则的模块限制 SDK 依赖。

## 2. 供应商与模型定义

`spring-agent.model.register-builtin-providers` 默认开启。`GoodleModelAutoConfiguration:89` 先收集 Bean，再加入 Ollama 和 9 个预设。`ModelProviderRegistry` 对名称、实现键分别按小写索引，先注册者优先。服务端直接引入 6 个供应商模块，其中 OpenAI、Kimi、智谱和自定义接口复用预设，Qwen、火山提供增强实现。

下表数字为**预定义条目数**。零表示没有固定条目，不等于不支持。协议列仅描述聊天路由。

| 注册键 | 聊天协议 | LLM | 向量 | 图片 | 视频 | TTS | 合计 |
|---|---|---:|---:|---:|---:|---:|---:|
| qwen | DashScope 或 OpenAI | 20 | 6 | 4 | 3 | 0 | 33 |
| volcengine | OpenAI，优先使用 endpointId | 4 | 1 | 2 | 1 | 0 | 8 |
| moonshot | kimi | 7 | 0 | 0 | 0 | 0 | 7 |
| openai | openai | 4 | 2 | 0 | 0 | 0 | 6 |
| zhipu | glm | 5 | 1 | 0 | 0 | 0 | 6 |
| vllm | openai | 0 | 1 | 1 | 3 | 1 | 6 |
| siliconflow | openai | 2 | 1 | 0 | 0 | 0 | 3 |
| deepseek | deepseek | 2 | 0 | 0 | 0 | 0 | 2 |
| ollama | ollama，动态发现 | 0 | 0 | 0 | 0 | 0 | 0 |
| openai-compatible | openai，自定义地址 | 0 | 0 | 0 | 0 | 0 | 0 |
| **基础合计** | | **44** | **12** | **7** | **7** | **1** | **71** |
| local-avatar（条件项） | 无 | 0 | 0 | 0 | 2 | 1 | 3 |

Qwen 未覆盖默认地址时选原生 DashScope；自定义网关或路径通常保留 OpenAI 兼容协议，显式 `chatProtocol` 优先且校验路径冲突。向量化独立选择协议：除 Ollama 外使用 OpenAI 兼容实现，维度先取端点 `dimensions`，再查预定义模型，缺失或非正则拒绝构建。`minimax` 有协议分支，`minimax-h3` 是 vLLM 视频条目，二者都不构成独立注册的 MiniMax 供应商。

本机 `agentstart-server/.local/digital-human` 下已核对脚本、解释器可执行权限、模型文件和 Echo 就绪标记，满足 `LocalAvatarProvider.Installed` 的默认文件检查。若覆盖 `spring-agent.plugins.video.local-directory`，结果需重算。未运行本地生成任务。

### 模型 ID 清单

按代码原值列出，不代表厂商当前在线目录。每组内按上表非零类型顺序排列。

- **qwen / LLM**：`qwen3-235b-a22b-instruct-2507`、`qwen3-30b-a3b-instruct-2507`、`qwen3-32b`、`qwen3-14b`、`qwen3-8b`、`qwen2.5-72b-instruct`、`qwen2.5-32b-instruct`、`qwen2.5-14b-instruct`、`qwen2.5-7b-instruct`、`qwen2.5-coder-32b-instruct`、`qwen-plus`、`qwen-plus-latest`、`qwen-max`、`qwen-max-latest`、`qwen-turbo`、`qwen-turbo-latest`、`qwen-long`、`qwen-vl-plus`、`qwen-vl-max`、`qwen2.5-vl-72b-instruct`。
- **qwen / 向量**：`text-embedding-v1`、`text-embedding-v2`、`text-embedding-v3`、`text-embedding-v4`、`text-embedding-async-v1`、`text-embedding-async-v2`。
- **qwen / 图片和视频**：`qwen-image-2.0`、`qwen-image-2.0-pro`、`qwen-image-3.0`、`qwen-image-3.0-pro`；`wan2.6-t2v`、`wan2.6-i2v`、`wan2.6-i2v-flash`。
- **volcengine**：`doubao-1-5-pro-32k`、`doubao-1-5-pro-256k`、`doubao-1-5-lite-32k`、`doubao-vision-lite-32k`；`doubao-embedding`；`doubao-seedream-4-0-250828`、`doubao-seedream-4-5-251128`；`doubao-seedance-1-5-pro-251215`。
- **moonshot**：`kimi-k3`、`kimi-k2.7-code`、`kimi-k2.7-code-highspeed`、`kimi-k2.6`、`moonshot-v1-8k`、`moonshot-v1-32k`、`moonshot-v1-128k`。
- **openai**：`gpt-4o`、`gpt-4o-mini`、`gpt-4.1`、`gpt-4.1-mini`；`text-embedding-3-small`、`text-embedding-3-large`。
- **zhipu**：`glm-5.3`、`glm-5.3-flash`、`glm-4-plus`、`glm-4-flash`、`glm-4-air`；`embedding-3`。
- **vllm**：`qwen3-embedding`；`z-image-turbo`；`minimax-h3`、`wan2.1-t2v`、`wan2.2-ti2v-5b`；`qwen3-tts`。
- **siliconflow**：`Qwen/Qwen2.5-72B-Instruct`、`deepseek-ai/DeepSeek-V3`；`BAAI/bge-m3`。
- **deepseek**：`deepseek-chat`、`deepseek-reasoner`。
- **local-avatar**：`ditto-v0.4`、`echomimic-v3-flash`；`kokoro-v1.1-zh`。

## 3. 模型定义如何生效

| 对象 | 定义及作用 |
|---|---|
| `ModelProvider` / `goodle_model_provider` | 供应商名称、实现键、支持类型、凭证结构、默认地址、参数规则和启用状态。新增数据库行不等于新增协议实现。 |
| `PredefinedModel` / `goodle_predefined_model` | 模型 ID、显示名、类型、能力、上下文长度、向量维度、参数规则。例：`gpt-4o` 上下文 128000，`text-embedding-3-small` 维度 1536。 |
| 租户配置 | `goodle_provider_credential` 保存凭证，`goodle_provider_model_setting` 保存供应商模型设置，`goodle_model` 关联模型名、类型、凭证和加密配置，`goodle_tenant_default_model` 保存默认选择。 |
| `ModelEndpoint` | 将租户、实例 ID、供应商、模型名、类型、地址、密钥和附加属性组合为运行时输入。审计导出不应包含密钥或加密配置。 |

`ModelType` 有 8 类：LLM、向量、图片、视频、重排、语音转文字、TTS、内容审核。`DefaultModelType` 另有视觉、视频理解、图片理解三个用途。`ModelFeature` 定义工具调用、流式工具调用、思考、视觉、流式输出和结构化输出。视觉是能力标记，不重复计入模型数。

`ModelInstanceFactory:80` 通用构建分支只有 LLM 和向量；图片、视频及旁白走专用接口。`ModelReranker` 使用聊天客户端打分，不证明存在独立重排端点。`ProviderDefinitionSeeder:44` 按供应商、模型 ID、类型补缺，已存在的定义不做全量覆盖。目录同步入口和按供应商补种均存在，本次没有执行写库同步。

## 4. 发现和建议

| 优先级 | 发现及影响 | 建议与验收 |
|---|---|---|
| 高 | DeepSeek 独立模块只声明 LLM，服务端未直接引入该模块，默认兼容预设却声明 LLM 和向量。按类型筛选可能展示未验证的向量能力。 | 统一两处类型声明，增加默认服务端装配测试，验证实际注册类及类型；没有可验证的向量端点时不展示该能力。 |
| 高 | 通用预设 `llm()` 统一赋予流式、工具调用和流式工具调用。声明不代表每个模型、网关都能执行。 | 对关键模型按协议做工具回传、流式拼接和结构化输出测试；未验证能力与已通过能力分开标注。 |
| 中 | Qwen 声明 TTS 但无固定 TTS 条目；vLLM 声明 LLM 但无固定 LLM 条目。单看目录会误判。 | 管理页分列声明能力、预置、远程发现、租户启用、最近验证结果。 |
| 中 | 新版代码预设不会自动覆盖同键历史行；SDK 打包及日志过滤还依赖具体类路径。 | 升级前导出不含凭证的目录差异，保留租户覆盖；升级后验证服务发现、协议、日志脱敏、会话恢复和向量检索。 |

## 5. 验证记录与复查入口

**离线 Maven 定向测试：12 类、51 项，失败 0、错误 0、跳过 0。** 首轮沙箱阻止本地 HTTP 监听，允许本地模拟服务后重跑通过。未做真实厂商连通性、全量集成、计费或生产流量验证。

```bash
mvn -o -pl :agentstart-runtime-agentscope,:agentstart-model,:agentstart-model-qwen,:agentstart-model-volcengine,:agentstart-model-deepseek -am test \
  -Dtest=ProviderRegistryTest,ModelBackendTest,AgentScopeModelAdapterTest,AgentScopeProviderModelsTest,AgentScopeEmbeddingModelTest,ProviderDefinitionSeederTest,AgentScopeModelsTest,AgentScopeRuntimeTest,VolcengineArkModelProviderTest,DeepSeekModelProviderTest,VllmProviderTest,QwenImageValidationTest \
  -Dsurefire.failIfNoSpecifiedTests=false
```

目录交叉验证：用编译后的 `QwenModelProvider`、`VolcengineArkModelProvider`、`OllamaModelProvider` 加 `BuiltinModelProviders.openAiCompatible()` 构造注册表，逐项枚举 `predefinedModels()`；其余四个服务端供应商 Bean 直接返回相同预设。条件插件另查文件，不计入此枚举。

- [服务端依赖](../agentstart-server/pom.xml) · [默认装配](../agentstart-foundation/agentstart-model/src/main/java/io/aigoodle/model/config/GoodleModelAutoConfiguration.java) · [注册表](../agentstart-foundation/agentstart-model-support/src/main/java/io/aigoodle/model/registry/ModelProviderRegistry.java)
- [内置目录](../agentstart-foundation/agentstart-model-support/src/main/java/io/aigoodle/model/provider/builtin/BuiltinModelProviders.java) · [供应商模块](../agentstart-foundation/agentstart-model-provider) · [本机插件](../agentstart-integrations/agentstart-plugins/agentstart-plugin-video/src/main/java/io/aigoodle/plugin/video/LocalAvatarProvider.java)
- [SDK 协议选择](../agentstart-foundation/agentstart-model-agentscope/src/main/java/io/aigoodle/model/adapter/agentscope/AgentScopeProviderModels.java) · [Agent 工厂](../agentstart-engine/agentstart-runtime-agentscope/src/main/java/io/aigoodle/runtime/agentscope/DefaultAgentScopeAgentFactory.java) · [向量索引](../agentstart-context/agentstart-vector-agentscope/src/main/java/io/aigoodle/knowledge/index/agentscope/AgentScopeVectorIndex.java)
