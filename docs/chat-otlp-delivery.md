# 应用聊天与可观测性改造

## 方案与边界

以应用为授权单位，保留应用密钥、发布快照和已有内部调试协议。外部模型名对应密钥授权的应用，调用者不能越过应用选择供应商凭据。OpenAI Chat Completions 定义对外的消息、生成参数、错误及 SSE。OpenAPI 3 描述 HTTP 接口。OpenTelemetry GenAI 语义约定定义追踪字段，OTLP/HTTP Protobuf 负责投递追踪数据。

让本地存储、自建服务、通用 Collector 和 LangSmith 共用一条 OTLP 追踪链路。每个目标可单独启停，按需接收同一 Span 的运行中版本或终态。监测页从选定仓库读取数据，跨平台用原生 Trace ID、Span ID 关联。默认保留本地完整脱敏记录，第三方投递和正文采集均需显式开启。

## 开发任务与验收标准

| 顺序 | 任务 | 通过条件 |
| --- | --- | --- |
| 1 | 管理端开关与密钥 | 按应用单独保存 enableApi，权限校验且不改草稿、发布绑定和模型配置。刷新后状态一致，关闭即拒绝，示例地址与模型标识可用。 |
| 2 | 公开模型与协议 | Key 只能列出并调用绑定应用，保留 app-runtime、spring-agent 旧别名。未认证、禁用、无效参数、失败有对应状态和错误体。OpenAPI 路径不重复，认证、响应和流格式可见。 |
| 3 | 引擎参数与会话 | 多轮文本保序，应用指令保留，避免重复拼接历史。采样参数只影响本轮。流程目标不明确时显式拒绝有歧义的覆盖。冲突会话不得继续。未实现的能力返回明确参数错误。 |
| 4 | 响应与流 | 三种应用均能被 Java SDK 读取。公开 SSE 只含标准聊天分块或错误及唯一结束标记，不含内部事件。状态、会话、用量可核对，未知用量不伪造。原工作台事件及人工交互保留。 |
| 5 | 标准追踪与平台适配 | 真实工作流、节点、Agent、模型、工具、检索的父子关系与本地树一致。运行中可查，多个目标收到同一追踪，终态不重复计算。外发显式开启，租户可限定，密钥不写日志或浏览器。 |
| 6 | 验收与运维 | 对本地 HTTP 接收器校验 OTLP Protobuf、LangSmith 路径和请求头、并行多目标、异常隔离与关停。执行前后端定向测试和 SDK 集成测试，记录配置、迁移和未验证范围。 |

## 外部聊天契约

先发布应用，在「访问 API」开启开关并创建应用密钥。独立服务默认的 SDK Base URL 为 `http://127.0.0.1:18090/agent-start/v1`。如果使用代理，保留一次对外发布的前缀。所有 v1 聊天和模型请求都使用 `Authorization: Bearer <应用密钥>`。应用密钥与模型供应商和 LangSmith 的凭据分别管理。

下例假设终端已通过密钥管理注入 `APP_API_KEY`，并已安装 jq。先查看应用标识，再发起一个兼容三种应用模式的请求。

```bash
BASE_URL=http://127.0.0.1:18090/agent-start/v1
MODEL=$(curl -fsS "$BASE_URL/models" -H "Authorization: Bearer $APP_API_KEY" | jq -er '.data[0].id')
jq -n --arg model "$MODEL" '{
  model: $model,
  messages: [{role:"user",content:"请介绍你的能力"}],
  stream: true,
  stream_options: {include_usage:true}
}' | curl -sS -N "$BASE_URL/chat/completions" \
    -H "Authorization: Bearer $APP_API_KEY" \
    -H 'Content-Type: application/json' --data-binary @-
```

| 字段 | 已交付的行为 |
| --- | --- |
| `model` | 推荐取 `GET /models` 唯一返回项的 id，优先应用编码，缺失时为应用 ID。兼容应用 ID、`app-runtime`、`spring-agent` 和旧客户端省略 model 的行为。其他值返回 404。换供应商模型仍由应用公开的候选项控制。 |
| `messages` | 文本字符串或 `[{"type":"text","text":"…"}]`。最后一条为非空 user。保留 user 和 assistant 历史顺序，显式历史优先于自动补入的聊天历史。system 和 developer 作为调用者提供的上下文，保留应用预设指令及其权限。 |
| 采样与限额 | `temperature` 0 到 2，`top_p` 0 到 1，`presence_penalty` 与 `frequency_penalty` 为 -2 到 2，`stop` 接受 1 至 4 个非空字符串。`max_completion_tokens` 与 `max_tokens` 为正整数且互斥。实际采样能力取决于应用绑定的模型。 |
| `stream` | 默认 JSON。true 时为 data-only SSE。开启 `stream_options.include_usage` 后用量可用时多一个 `choices: []` 的汇总块，最后发一次 `data: [DONE]`。不要假设每一块都有第一项 choice。 |
| 应用扩展 | `conversation_id` 用于续聊。`timeout_ms` 用于独立 Agent。`data` 或 `inputs` 传应用变量，`data.query` 如有值须和最后一条 user 文本相同。用 `GET /v1/invocation-config` 查询选模和表单版本，详见[调用参数](application-invocation.md)。 |
| 范围 | `response_format` 仅支持 `{"type":"text"}`。图片、客户端工具、工具结果、结构化回答等未实现的输入返回 400。工作流里已有的工具和结构化节点仍按应用定义执行。 |

工作流收到显式历史或采样参数时，会在本次运行图中查找可接收参数的普通文本 LLM 或本地 Agent 节点。仅有一个合适节点时绑定，零个或多个时返回 400，流程不会启动。单轮且没有覆盖参数的请求仍可执行多模型流程。流程的当前问题通过编排中的 `query` 模板进入模型。发布配置和其他节点不受本次覆盖影响。

### 状态及迁移

- JSON 正常结束返回 `finish_reason=stop`，Agent 达到最大迭代返回 `length`。保留可用的 `conversation_id`、`run_id` 和真实用量。缺失或无法确认用量时省略。暂停恢复的历史执行段不保证有完整的输入输出拆分。
- 开流前的错误形如 `{"error":{"message":"…","type":"invalid_request_error","param":"…","code":"invalid_parameter"}}`。401 表示密钥无效，403 表示无权访问、应用未发布或 API 关闭，404 表示模型不可用，409 用于会话冲突、配置变化、需要人工交互，429 为限流，502 为执行失败，503 为无法验证会话。已经发出 200 的流若失败，则发送错误体并结束，不能只看 HTTP 状态。
- 外部旧入口 `/agent-start/chat/completions/{appId}` 同样要求有效且匹配的 Key。切换前将任意回显模型名替换为授权模型标识，去掉相冲突的 `data.query`。客户端如依赖节点事件、审批或 `human_input`，请使用有权限的工作台内部会话和调试入口。Dify 保留独立事件协议，外部过程事件只保留公开字段。
- 管理端使用 `PUT /agent-start/apps/{id}/api-access` 和 `{"enableApi":true}` 单独保存。关闭后旧密钥发起的新请求也会拒绝。回滚只需关闭开关。存量开关、密钥和发布快照无需迁移。
- 独立服务部署时关闭演示身份 `AGENT_DEMO_ENABLED=false`。对外仅暴露需要的路由，管理端和内部聊天需由宿主提供可信用户身份及访问控制。嵌入式接入可实现 `ChatAccessPolicy`，缺少策略时仍默认拒绝。外部 API 使用密钥绑定的租户和应用，不能用请求正文指定调试版本或冒充用户。新会话标记为 api，拒绝其他应用或已归属控制台账号的会话。同一应用多把 Key 共享应用级身份，业务端仍需隔离不同终端用户的会话 ID。

## 追踪与平台接入

[OTLP 分发器](../agentstart-observability/observability-client/src/main/java/io/aigoodle/telemetry/otlp/OtlpRunExporter.java) 对每个更新构建一次基础 Span，再交给注册的 [OtlpTarget](../agentstart-observability/observability-client/src/main/java/io/aigoodle/telemetry/otlp/OtlpTarget.java) 目标。本地和自建服务用持久队列接收版本化快照，通用 Collector 和 LangSmith 使用独立后台线程投递终态。每个目标独立确认，任何一个目标失败都不要求其他目标重发。

本地和自建服务存储的内容与查询方式已统一。嵌入式目标使用进程内 Protobuf，自建服务使用 `POST /v1/traces`，监测页沿用原有查询接口。首选本地，可通过 `query-target` 设定查询仓库。监测页展示目标、状态和原生 ID。已有 JSON 行和旧磁盘队列可继续读取。升级时请先升级独立接收端。参考[配置、数据流与运维](../agentstart-observability/README.md#otlp-与-langsmith)。

多租户接入前明确指定每个目标的 `tenant-ids`。未配置名单的已启用目标会接收全部租户数据。监测页按目标展示本进程累计值。LangSmith 和通用 Collector 的内存队列有容量和重试上限，可靠投递需求较高时建议配置具有持久队列的 Collector。本地完整快照的存储策略独立。

## 交付与验收记录

| 范围 | 验收结果 |
| --- | --- |
| 后端 | Java 21 离线 Maven 定向打包回归 77 个测试类，335 项通过，零跳过。服务端和独立采集器均已打包。额外以测试 H2 驱动启动服务端 JAR，关闭演示模式和本地存储后，无密钥请求模型列表返回 401，`/v3/api-docs` 返回 200 并包含监测投递接口。 |
| HTTP 和 SDK | [PublicChatSdkIntegrationTest](../agentstart-server/src/test/java/io/aigoodle/server/PublicChatSdkIntegrationTest.java) 通过真实本机 HTTP、H2 发布和 OpenAI Java SDK 验证 Agent、ChatFlow、Workflow 模型发现、普通及流式请求、开关和文档。另有 START → LLM → ANSWER → END 流程连接本地模拟模型，核对上游收到的历史顺序、指令、温度、token 上限、SDK 流末用量和节点下的模型 Span。同一次请求在本地监测、模拟 Collector 和模拟 LangSmith 三处核对追踪 ID、Span ID 和父子关系，并核验第三方默认不采集正文。 |
| 错误及授权 | [OpenAIControllerTest](../agentstart-access/agentstart-completion/src/test/java/io/aigoodle/completion/controller/OpenAIControllerTest.java) 验证非法参数、会话隔离、失败、暂停、事件过滤。权限集成测试覆盖受限应用的只读用户和管理者。独立模块在缺少运行时的宿主中可正常装配。 |
| 多目标与查询 | [目标选择测试](../agentstart-observability/observability-store/src/test/java/io/aigoodle/telemetry/store/OtlpTargetSelectionTest.java) 覆盖仅在线、旧队列重放、运行中可查、磁盘不足和异常隔离。[双写集成测试](../agentstart-observability/observability-server/src/test/java/io/aigoodle/telemetry/server/OtlpFanoutE2eTest.java) 使用两套独立 H2 验证相同追踪在两地分别持久化，指定远端查询并防止重复。 |
| 追踪投递 | [OtlpDeliveryTest](../agentstart-observability/observability-client/src/test/java/io/aigoodle/telemetry/otlp/OtlpDeliveryTest.java) 使用本地接收器实际反序列化 Protobuf，核对双目标、租户筛选、LangSmith 路由和字段、正文开关、错误隔离、队列满、重试、部分成功与关闭刷写。 |
| 前端 | Vue 408 项、React 284 项、演示工程 24 项、starter 4 项通过。类型检查与构建通过，Vite 提示部分分块大于 500 kB。演示包已更新并用冻结锁离线安装，组件挂载配合模拟接口验证开启、重新挂载、关闭及四类目标状态与 ID 关联。浏览器实测覆盖登录与搜索。 |

全程未使用真实模型或 LangSmith 账号，未向供应商发送业务数据。真实租户中的项目路由、平台渲染与保留策略、生产 PostgreSQL 和网关的 SSE 缓冲仍需环境验收。构建不含上线或外部发布。

## 依据

[OpenAI 聊天协议](https://developers.openai.com/api/reference/resources/chat/subresources/completions/methods/create) · [OTLP 规范](https://opentelemetry.io/docs/specs/otlp/) · [GenAI 语义约定](https://opentelemetry.io/docs/specs/semconv/gen-ai/) · [LangSmith 的 OpenTelemetry 接入](https://docs.langchain.com/langsmith/trace-with-opentelemetry)
