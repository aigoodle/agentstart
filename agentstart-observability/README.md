# Agent Start Observability

独立的自有运行观测项目。工作流、Agent、工具只依赖 `agentstart-observability-api`；数据库、文件队列和 HTTP 协议实现位于本项目。

## 模块

| 模块 | 职责 |
| --- | --- |
| observability-api | Run、事件、查询、上下文及采集接口；无业务模块依赖 |
| observability-core | UUIDv7、父子关系、dotted_order、完整快照、脱敏、生命周期 |
| observability-client | 本地磁盘队列、自建采集器客户端、OTLP/HTTP 多目标导出和 LangSmith 适配 |
| observability-store | JDBC 存储、单调版本更新、分页、租户隔离 |
| observability-server | 可独立启动的采集和查询服务 |

现有 `agentstart-foundation/agentstart-observability` 保留模型计量，并通过适配器接入新接口。已有记录不迁移或覆盖。

## 构建与启动

在仓库根目录执行：

```bash
mvn -f agentstart-observability/pom.xml verify
```

启动独立服务前设置 `OBSERVABILITY_API_KEY`，然后：

```bash
java -jar agentstart-observability/observability-server/target/agentstart-observability-server-0.2.0-SNAPSHOT.jar
```

默认端口 `8091`，数据库为 `./data/observability` 中的文件 H2。生产可通过以下环境变量使用 PostgreSQL：

| 环境变量 | 用途 |
| --- | --- |
| OBSERVABILITY_PORT | HTTP 端口 |
| OBSERVABILITY_API_KEY | 采集和查询的租户级管理密钥；未配置时拒绝受保护接口 |
| OBSERVABILITY_TENANT_ID | 单密钥对应租户，默认 default |
| OBSERVABILITY_JDBC_URL | JDBC URL |
| OBSERVABILITY_DB_USER | 数据库账号 |
| OBSERVABILITY_DB_PASSWORD | 数据库密码 |

多租户服务可以在 Spring 配置中设置 `observability.collector.keys`，将不同密钥映射到不同租户。密钥不发送到浏览器；宿主后端代理查询并执行应用权限检查。独立服务的密钥授予对应租户的读写权限。

## 宿主接入

默认启用本地 OTLP 目标。宿主启动模块依赖 `agentstart-observability-store` 和 `agentstart-observability-client`。每次更新先生成标准 Span，再分发给已启用目标。本地目标将 OTLP Protobuf 写入独立磁盘队列，后台批量送入嵌入式接收器，存储使用宿主数据源。

旧的自建采集器配置仍可使用。升级时先升级接收端，再升级宿主。设置 `endpoint` 后默认仅使用远端仓库，显式设 `otlp.targets.local.enabled: true` 即可双写。新部署推荐使用下方命名目标。

```yaml
spring-agent:
  telemetry:
    enabled: true
    endpoint: http://127.0.0.1:8091
    api-key: ${OBSERVABILITY_API_KEY}
    spool-directory: ./data/telemetry-spool
    batch-size: 100
    max-spool-bytes: 268435456
    flush-interval-millis: 500
```

多租户宿主可配置 `spring-agent.telemetry.tenant-api-keys`，将业务租户映射到对应采集密钥。未指定租户密钥时使用 `api-key`。endpoint 未配置或为空时使用嵌入式存储；设置 `enabled: false` 关闭新追踪，原有模型计量开关仍独立生效。

每个进程使用独立 spool 目录，运行时会持有文件锁。队列文件须位于持久化磁盘；不要将不同实例的队列目录合并。关闭后未确认的数据在下一次启动重放。

## 数据契约 v1

Run 字段采用兼容的中性数据模型：`id`、`trace_id`、`parent_run_id`、`dotted_order`、`name`、`run_type`、`start_time`、`end_time`、`inputs`、`outputs`、`extra`、`tags`、`events`、`error`。

- Run ID 使用 UUIDv7。业务工作流 ID、节点 ID、重试次数和循环索引保存在 `extra.metadata`，不复用为 Span ID。
- 根 Run 的 ID 等于 trace_id；并行节点是同级 Run，重试具有独立节点 Run。
- 子运行保留整条 Trace 的 tenant_id 和 app_id；嵌套资源自身的不同归属记录为 resource_tenant_id / resource_app_id，避免嵌套 Agent 导致执行树查询失效。
- `extra.metadata.agentstart.status` 表示 success、running、error、waiting、paused、cancelled、timed_out 等运行状态。
- 模型参数在 `extra.invocation_params`；模型身份在 metadata；用量在输出 `usage_metadata`。未返回用量时省略，未知成本不伪造为零；配置价格产生的成本标为 configured_estimate。
- 输入只保存实际请求。LLM 为标准 messages；Retriever 为 query 和召回条件，输出 documents；工具保存每次实际调用参数和结果。
- 业务节点包装 Run 为 chain；实际模型、检索、工具、向量化操作为 llm、retriever、tool、embedding。
- 流式调用在实际订阅时开始，首个内容记录 new_token，完成、失败或取消时结束。采集不增加订阅，不为日志阻塞读取流。Answer 转发后记录最终实际输入。
- 模型节点返回流句柄后，其逻辑 Run 保持运行状态直到流结束。没有消费者的流在工作流退出时标记取消。
- 人工等待结束当前执行段；恢复产生新 Trace，并通过 workflow_execution_id 或 agent_run_id 和 conversation_id 关联。
- 旧的 JSON 批量入口仅保留接收兼容性。新客户端统一发送 OTLP，旧版磁盘队列可在启动时继续重放。

## OTLP 与 LangSmith

在运行 Agent 和工作流的 **宿主进程** 配置。每次运行更新只创建一份基础 OTLP Span。各目标从同一份不可变数据按需补充字段，使用相同的 trace ID、span ID 和父子关系，独立确认投递。使用 [OTLP/HTTP Protobuf](https://opentelemetry.io/docs/specs/otlp/) 的 traces 数据模型。独立接收器不重复转发，当前未导出 metrics 和 logs。

```mermaid
flowchart LR
    app[Agent / Workflow] --> span[OTLP Span]
    span --> local[本地目标]
    local --> disk[Protobuf 磁盘队列]
    disk --> jdbc[嵌入式接收器与 JDBC]
    span --> mirror[自建 OTLP 采集器]
    span --> ls[LangSmith]
    span --> external[其他 OTLP 平台]
    jdbc --> query[监测查询]
    mirror --> query
    query --> ui[应用监测页]
```

- `local` 使用进程内 OTLP Protobuf 消息，无需回环 HTTP。每个新记录在原表的 `payload` 中保存带 `otlp:` 前缀的 Base64 Protobuf，旧 JSON 行可继续读。无需改表，升级后如需回退服务版本，旧版本无法解码新行，建议保留兼容读取器。
- `agentstart` 使用同一消息经 HTTP POST 到自建服务的 `/v1/traces`。本地和自建目标接收运行中及终态的快照，以 `agentstart.revision` 单调更新同一 Run。运行中快照标有 `agentstart.open=true`。重试、乱序、重复投递不增加监测列表行数。
- `otlp` 与 `langsmith` 每次运行只接收终态 Span，避免第三方平台重复统计。标准 OTLP 规范用于写入。监测页查询沿用原有 HTTP 接口，从选定仓库的 OTLP 记录还原运行详情，无需在浏览器设置采集凭据。

### 独立启动包

在服务端密钥管理中注入 `LANGSMITH_API_KEY`，再为目标进程设置以下变量并重启。不要把密钥放进前端环境变量、Git 或终端历史。

```bash
export AGENT_OTLP_LOCAL_ENABLED=true
export AGENT_LANGSMITH_ENABLED=true
export LANGSMITH_PROJECT=agentstart-staging
```

默认发送到 `https://api.smith.langchain.com/otel/v1/traces`。区域或自托管实例用 `LANGSMITH_OTLP_TRACES_ENDPOINT` 指定完整地址。请求头使用 `x-api-key` 和可选的 `Langsmith-Project`。使用 Agent 路由时取消项目变量，同时设置 `LANGSMITH_AGENT_ID` 与 `LANGSMITH_AGENT_ENVIRONMENT`，后者可取 `local`、`development`、`staging`、`production`。两种路由互斥。参考 [LangSmith 官方接入说明](https://docs.langchain.com/langsmith/trace-with-opentelemetry)。

通用 Collector 可单独启用或与 LangSmith 同时启用。若 Collector 也将数据转发给同一个 LangSmith 项目，请只保留一个发送入口。

```bash
export AGENT_OTLP_ENABLED=true
export OTEL_SERVICE_NAME=agentstart
export OTEL_EXPORTER_OTLP_TRACES_ENDPOINT=http://127.0.0.1:4318/v1/traces
```

以上变量由独立服务的 [application.yml](../agentstart-server/src/main/resources/application.yml) 映射。LangSmith 和通用 Collector 默认关闭。本地默认保留原来的完整脱敏快照，设 `AGENT_OTLP_LOCAL_CAPTURE_CONTENT=false` 可限为元数据。只需要在线追踪时设置 `AGENT_OTLP_LOCAL_ENABLED=false`。宿主自行集成时引入 `agentstart-observability-client`，用下方 Spring 配置。每个目标独立设置 URL、凭据与租户范围，新增支持 OTLP 的平台可直接增加同级目标。

### 多租户和多目标

```yaml
spring-agent:
  telemetry:
    enabled: true
    otlp:
      service-name: agentstart
      queue-capacity: 1024
      timeout-millis: 5000
      query-target: local
      targets:
        local:
          type: local
          enabled: true
          capture-content: true
          tenant-ids: [tenant-a, tenant-b]
        mirror:
          type: agentstart
          enabled: true
          traces-endpoint: https://observability.example.org/v1/traces
          api-key: ${OBSERVABILITY_API_KEY}
          tenant-ids: [tenant-a]
          capture-content: false
        langsmith:
          enabled: true
          type: langsmith
          traces-endpoint: https://api.smith.langchain.com/otel/v1/traces
          api-key: ${LANGSMITH_API_KEY}
          project: agentstart-staging
          tenant-ids: [tenant-a]
          capture-content: false
        audit:
          enabled: true
          type: otlp
          traces-endpoint: https://collector.example.org/v1/traces
          headers:
            Authorization: "Bearer ${COLLECTOR_TOKEN}"
          tenant-ids: [tenant-a, tenant-b]
```

各目标可在启动配置中独立启停，改动后重启宿主。保留本地、LangSmith 两段即可双写。本地固定名为 `local`，允许添加多个不同名称的 `agentstart`、`langsmith` 或 `otlp`。命名的自建目标每个使用一把租户密钥，应限制为该密钥对应的租户。旧配置 `telemetry.endpoint` 使用保留名 `agentstart` 并沿用 `tenant-api-keys`。不要让两个目标同时指向同一个存储实例。

监测查询通过 `query-target` 选择一个已启用的本地或自建仓库，例如填 `mirror` 读取镜像。省略时按租户优先本地，其次匹配的自建仓库。明确指定的仓库无权访问时不切换到其他仓库。只有第三方目标时，监测页继续显示投递状态，并提示当前无查询源。多处写入不会导致页面合并重复数据。

**未设置或留空 `tenant-ids` 的已启用目标接收全部租户。** 多租户部署先配置允许名单。租户取自根运行，嵌套资源沿用追踪归属。带认证头或采集正文的非本机端点必须使用 HTTPS。开启内容采集前还需核实数据出境、用户授权、目标保留期与访问权限。

### 字段和扩展方式

| 原始运行 | OTLP 表达 |
| --- | --- |
| 根与子 Run | 16 字节 trace ID，Run UUID 的低 8 字节映射为 span ID 和 parent span ID，保留 `agentstart.run_id` 便于本地比对 |
| 工作流、节点、Agent | `invoke_workflow`、内部节点 Span、`invoke_agent`，关联执行 ID、应用 ID、节点、尝试次数和会话 |
| 模型、向量、工具、检索 | `chat`、`embeddings`、`execute_tool`、`retrieval`。记录已知的模型、提供商、采样值、首个内容块耗时和 token 用量 |
| 错误、等待、取消 | `agentstart.status`、错误状态和 `error.type`。LangSmith 另外接收运行类型、UUID、层级顺序、会话及 interrupted 或 cancelled |

遵循 [OpenTelemetry GenAI 语义约定](https://opentelemetry.io/docs/specs/semconv/gen-ai/)，该约定仍有版本变化。新建自建目标和第三方目标默认不发送输入、输出、事件正文和原始异常。旧 endpoint 配置延续原有完整脱敏快照策略。名称、标识符等元数据会发送，请勿在这些字段嵌入个人资料。仅在第三方目标上显式设置 `capture-content: true` 后，聊天模型导出文本部分到 `gen_ai.input.messages` 和 `gen_ai.output.messages`，其他运行可导出脱敏 JSON 到 `input.value` 和 `output.value`。过大属性会被省略。工具及节点快照可能有业务数据，字段脱敏无法识别自由文本中的所有敏感内容。

[OtlpTarget](observability-client/src/main/java/io/aigoodle/telemetry/otlp/OtlpTarget.java) 是可插拔目标接口。支持 OTLP 的平台一般只需配置一个命名目标。定制传输时注册 `OtlpTarget` Spring Bean，实现名称、非阻塞入队和健康状态，按需限制租户。默认只订阅终态。完整应用快照仅限可信适配器使用，避免把原始 `RunUpdate` 发送给第三方。通用属性在 [OtlpSpans](observability-client/src/main/java/io/aigoodle/telemetry/otlp/OtlpSpans.java)，仓库字段和查询还原在 [OtlpSnapshotCodec](observability-client/src/main/java/io/aigoodle/telemetry/otlp/OtlpSnapshotCodec.java)，供应商差异在 [OtlpDestination](observability-client/src/main/java/io/aigoodle/telemetry/otlp/OtlpDestination.java)。

### 运维验收

1. 在允许的租户发一次含模型节点的聊天请求。打开应用「监测」，用详情区的十六进制 Trace ID 和 Span ID 对照目标平台，LangSmith 同时保留原始 Run UUID。结束的子节点可能比根先到达。等待后恢复的执行段通过业务 ID 关联。
2. 查看 `GET /agent-start/apps/{appId}/observability/delivery` 的 `data.exporters` 和 `data.querySource`。本地及自建目标的已发送数含运行中的各版本，因此可能高于第三方平台。它只展示该租户可见的目标，计数为当前进程中该目标的累计值，多个应用共享。确认 `sentSpans` 增加、`pending` 回落，检查 `lastError`、`failedBatches`、`droppedSpans`。HTTP 200 仅代表接收端响应，仍需在目标平台核实项目和实际展示。
3. 第三方目标各有独立内存队列，单 Span 上限 64 KiB，批次按 `batch-size` 和 `flush-interval-millis` 发送。网络故障和 429、502、503、504 最多尝试三次，部分接收不重发。第三方目标共用最多 5 秒关停等待。队列满、进程异常退出、拒收或重试耗尽会丢失外发数据。需要持久外发时，在邻近 Collector 配置持久队列和重试。
4. 停用目标并重启时同步调整 `query-target`。本地和自建目标保留独立磁盘队列，重新启用会重放未确认的快照。调整租户名单会隔离已不允许的旧快照，收紧正文策略时重放也会重新过滤。更换自建接收地址应使用新的目标名，避免把旧队列送入新环境。第三方内存目标不补发历史记录。

## HTTP 接口

独立服务使用 `X-Api-Key`：

| 方法 | 路径 | 用途 |
| --- | --- | --- |
| GET | /health | 存活检查 |
| POST | /v1/traces | OTLP Protobuf，Content-Type 为 application/x-protobuf，支持 identity、gzip 及空批次。非空批次最多 1,000 个 Span，解压后最多 16 MiB |
| POST | /v1/runs/batch | 兼容旧 JSON 客户端，批量接收 1–1000 个快照 |
| GET | /v1/traces | 根运行分页；app_id、conversation_id、status、limit、offset |
| GET | /v1/traces/{traceId} | 按 dotted_order 返回执行树 |
| GET | /v1/runs/{runId} | 单 Run 完整记录 |

自建入口面向 AgentStart 的追踪数据，依赖 `agentstart.run_id`、`agentstart.dotted_order`、`agentstart.run_type`、`agentstart.revision`、`agentstart.event_id`、`agentstart.name` 等扩展属性还原业务树。使用 Collector 转发时保留这些字段。缺少这些字段的任意第三方遥测数据不在接收范围内。

宿主控制台接口位于 `/agent-start/apps/{appId}/observability`（实际前缀由宿主配置决定）：traces、traces/{traceId}、runs/{runId}、delivery。每次请求均执行应用访问检查并绑定当前租户；独立服务不会信任载荷中的租户声明。

前端在应用“监测”页展示运行列表、执行树、完整输入输出、首 Token 时间、事件和投递队列状态。载荷区滚动显示全文，不使用截断内容替代原始记录。

## 自建采集器的可靠性与数据保护

已写入队列的数据在接收端确认后才删除。网络退避时不持有采集锁，接收端按租户和 Run ID 单调更新，重复投递不产生重复 Run。损坏的文件保留为 .invalid 并计入健康状态。

队列容量是有限的。满盘或容量限制会拒绝新观测更新并增加计数，业务执行继续；不能将这种情况称为零丢失。delivery 接口在相应目标下提供 pending、failedBatches、rejectedUpdates、quarantinedUpdates 和 lastError。自建接收器的 429、502、503、504 和网络故障会退避重试。其他明确的 HTTP 拒收及部分拒收批次会隔离，不自动重发。

完整请求在生成后按值快照。凭据、密码和认证 Header 脱敏，普通文本和集合不任意截断。当前载荷保存在数据库 TEXT 中；独立服务默认请求上限 16MB，可通过 `spring.http.codecs.max-in-memory-size` 调整。附件对象存储和多模态二进制的单独归档不在 v1 范围内。

数据库表 telemetry_runs 由存储模块启动时初始化；使用受限数据库账号的部署应提前运行 `observability-store/src/main/resources/db/telemetry-schema.sql`，并设置 `spring-agent.telemetry.initialize-schema: false`，或接入现有迁移系统。本版不自动删除历史数据；JdbcObservationStore.deleteBefore 可用于有明确保留策略的维护作业。

## 验证

项目测试覆盖契约序列化、上下文和并行隔离、完整载荷、脱敏、幂等、乱序、跨租户拒绝、磁盘重放、队列上限、慢网络隔离、损坏文件隔离及真实 HTTP 鉴权和查询。

仓库业务测试还覆盖模型流父级传播、部分输出与取消、已知用量和成本、工作流到存储的完整执行树、Answer 首 Token 到达、工具和 Agent 兼容性，以及前端执行树、全文显示和旧请求隔离。

本次聊天接口与 OTLP 的测试结果及环境边界见[交付记录](../docs/chat-otlp-delivery.md)。PostgreSQL 提供驱动和兼容 DDL，本轮测试使用 H2。
