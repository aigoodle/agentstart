# Agent Start Observability

独立的自有运行观测项目。工作流、Agent、工具只依赖 `agentstart-observability-api`；数据库、文件队列和 HTTP 协议实现位于本项目。

## 模块

| 模块 | 职责 |
| --- | --- |
| observability-api | Run、事件、查询、上下文及采集接口；无业务模块依赖 |
| observability-core | UUIDv7、父子关系、dotted_order、完整快照、脱敏、生命周期 |
| observability-client | 本地磁盘队列、异步批量投递、退避重试、远程查询 |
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
java -jar agentstart-observability/observability-server/target/agentstart-observability-server-0.1.0-SNAPSHOT.jar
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

默认模式为嵌入式：宿主启动模块依赖 `agentstart-observability-store` 和 `agentstart-observability-client`。存储使用宿主数据源，业务线程先写本地磁盘队列，再由后台线程批量落库。

连接独立服务时：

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
- 自有批量传输为 `{ "updates": [{ "event_id": "UUID", "revision": 1, "run": { ... } }] }`。revision 对同一 Run 单调递增；数据为完整快照，支持终态先到、重复和乱序重放。

本版参考 LangSmith 的 Run 与消息语义，提供自有 `/v1` 协议，未声明完整替代 LangSmith REST API 或 SDK；本期不包含外部平台导出器。

## HTTP 接口

独立服务使用 `X-Api-Key`：

| 方法 | 路径 | 用途 |
| --- | --- | --- |
| GET | /health | 存活检查 |
| POST | /v1/runs/batch | 批量接收 1–1000 个快照 |
| GET | /v1/traces | 根运行分页；app_id、conversation_id、status、limit、offset |
| GET | /v1/traces/{traceId} | 按 dotted_order 返回执行树 |
| GET | /v1/runs/{runId} | 单 Run 完整记录 |

宿主控制台接口位于 `/agent-start/apps/{appId}/observability`（实际前缀由宿主配置决定）：traces、traces/{traceId}、runs/{runId}、delivery。每次请求均执行应用访问检查并绑定当前租户；独立服务不会信任载荷中的租户声明。

前端在应用“监测”页展示运行列表、执行树、完整输入输出、首 Token 时间、事件和投递队列状态。载荷区滚动显示全文，不使用截断内容替代原始记录。

## 可靠性与数据保护

已写入队列的数据在接收端确认后才删除。网络退避时不持有采集锁，接收端按租户和 Run ID 单调更新，重复投递不产生重复 Run。损坏的文件保留为 .invalid 并计入健康状态。

队列容量是有限的。满盘或容量限制会拒绝新观测更新并增加计数，业务执行继续；不能将这种情况称为零丢失。delivery 接口暴露 pending、failedBatches、rejectedUpdates、quarantinedUpdates 和 lastError。

完整请求在生成后按值快照。凭据、密码和认证 Header 脱敏，普通文本和集合不任意截断。当前载荷保存在数据库 TEXT 中；独立服务默认请求上限 16MB，可通过 `spring.http.codecs.max-in-memory-size` 调整。附件对象存储和多模态二进制的单独归档不在 v1 范围内。

数据库表 telemetry_runs 由存储模块启动时初始化；使用受限数据库账号的部署应提前运行 `observability-store/src/main/resources/db/telemetry-schema.sql`，并设置 `spring-agent.telemetry.initialize-schema: false`，或接入现有迁移系统。本版不自动删除历史数据；JdbcObservationStore.deleteBefore 可用于有明确保留策略的维护作业。

## 验证

项目测试覆盖契约序列化、上下文和并行隔离、完整载荷、脱敏、幂等、乱序、跨租户拒绝、磁盘重放、队列上限、慢网络隔离、损坏文件隔离及真实 HTTP 鉴权和查询。

仓库业务测试还覆盖模型流父级传播、部分输出与取消、已知用量和成本、工作流到存储的完整执行树、Answer 首 Token 到达、工具和 Agent 兼容性，以及前端执行树、全文显示和旧请求隔离。

本轮验证结果：独立模块 13 项测试、业务相关回归 43 项测试、前端 21 项测试通过；Vue 类型检查和生产构建通过。独立可执行 JAR 使用临时 H2 数据库完成启动、无密钥拒绝和有密钥查询验证。PostgreSQL 提供驱动和兼容 DDL，尚未在本轮连接真实 PostgreSQL 实例验证。
