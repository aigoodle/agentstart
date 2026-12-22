# 个人记忆

短期和长期记忆归属于 `(tenantId, ownerId)`。运行入口从宿主认证后的 `CurrentUser.userId` 获取 owner，同一用户跨应用共享；应用只是 `sourceAppId`，不会作为用户 ID，也不再信任请求变量中的 `memoryOwnerId`。不同租户之间不共享。

宿主必须在 Web、异步任务和渠道入口传播真实用户身份。渠道 Agent 对已验证企业用户使用企业用户 ID，未绑定的外部发送者使用渠道命名空间身份；跨渠道共享须先绑定同一个企业用户。无法确认用户的工作流渠道和匿名调用使用 `session:<conversationFingerprint>`，不提取长期偏好。宿主也可以在可信 `CurrentUser.extra.personalMemoryOwnerId` 中指定完成身份映射后的个人 ID；该字段不能来自客户端提交。

## 分层与时间

| 层级 | 范围 | 保存和召回 |
| --- | --- | --- |
| WORKING | 用户 + 会话 | 本进程有限窗口，默认 32 条、2 小时 TTL，定时清理闲置窗口 |
| CONVERSATION | 用户 + 会话 | 永久数据库聊天记录，不受短期 TTL 影响 |
| SHORT_TERM | 用户，跨应用/会话 | 默认 7 天，自动过期；当前会话原始消息单独从历史读取 |
| LONG_TERM | 用户，跨应用/会话 | 稳定事实/偏好，SQL 审计记录 + 可选 pgvector 向量内容索引 |

`rememberExchange(..., sourceAppId)` 同时维护会话记录、短期记忆和工作窗口，再提取长期事实。原生 Agent、工作流 LLM 节点、AgentScope 均已接入个人上下文。工作流仍需开启节点的记忆窗口；Agent/AgentScope 的 `memoryEnabled=false` 关闭该入口的记忆读写。

每条 `MemoryItem` 提供 UTC `Instant`：`createdAt`、`updatedAt`、`lastAccessedAt`、`expiresAt`。数据库 timestamp 字段统一存 UTC，展示层可转换本地时区。访问次数单独更新，不修改事实的更新时间。metadata 保存来源应用、来源会话、提取器和事实键；旧记录如果没有来源和用户映射，不能自动推断归属。

`MemoryManager.personalContext` 获取同一用户的长期和其他会话的短期信息；`history` 获取本会话永久记录。来源应用的活动指标按 `sourceAppId` 查询，不再按 owner 查询。

## MyBatis-Plus 映射

基础增删改查使用 `MemoryMapper` 的 `BaseMapper` 和 Lambda 条件。自定义 SQL 分在两个 XML 文件中。

- [MemoryMapper.xml](src/main/resources/mapper/memory/MemoryMapper.xml) 处理关键词召回、向量命中校验、近期记录、索引任务行锁和召回计数。
- [MemoryInspectionMapper.xml](src/main/resources/mapper/memory/MemoryInspectionMapper.xml) 处理管理端的用户列表、应用来源、分层统计、待核对检查与分页检索。统计与列表共用过滤条件，查询不更新召回次数。

默认配置可直接加载这两个文件。宿主若自定义了 `mybatis-plus.mapper-locations`，请在原有扫描路径中包含 `classpath*:/mapper/memory/*.xml`。数据库时间按 UTC 解析，检索与统计复用同一查询时刻。

## PostgreSQL + pgvector 配置

依赖 `agentstart-store-pgvector`（示例 server 已包含），记忆索引与知识库索引各自配置和使用独立表。

```yaml
spring-agent:
  memory:
    vector-store: pgvector # 默认 jdbc，不会静默启用缺少基础设施的向量后端
    short-term-ttl: 7d
    working-capacity: 32
    working-ttl: 2h
    maintenance:
      enabled: true
      interval: 30s
    pgvector:
      schema-name: public
      table-name: personal_memory_vectors
      dimensions: 1536 # 必须与实际 embedding 输出一致
      embedding-model-id: your-embedding-model-id
      similarity-threshold: 0.5
      initialize-schema: false
      # 可选；不设置 url 时复用 spring.datasource
      # url: jdbc:postgresql://localhost:5433/personal_memory
      # username: ${MEMORY_PGVECTOR_USER}
      # password: ${MEMORY_PGVECTOR_PASSWORD}
```

也可以使用 server 环境变量 `MEMORY_VECTOR_STORE=pgvector`、`MEMORY_EMBEDDING_MODEL_ID`、`MEMORY_EMBEDDING_DIMENSIONS`、`MEMORY_PGVECTOR_URL/USER/PASSWORD/SCHEMA/TABLE/INIT_SCHEMA`。未指定模型 ID 时使用该租户的默认 `TEXT_EMBEDDING` 模型，必须先通过平台模型配置注册凭据、端点和默认模型。聊天模型不能替代 embedding 模型。

本实现使用 Spring AI `PgVectorStore`、余弦距离和 HNSW。开发环境可显式设置 `initialize-schema=true`，由具有建表权限的账号初始化；生产环境由数据库管理员预建，保持 false。默认表可用下列 SQL 创建（自定义 schema/table/dimensions 时同步调整）：

```sql
CREATE EXTENSION IF NOT EXISTS vector;
CREATE TABLE IF NOT EXISTS public.personal_memory_vectors (
    id UUID PRIMARY KEY,
    content TEXT,
    metadata JSON,
    embedding VECTOR(1536)
);
CREATE INDEX IF NOT EXISTS personal_memory_vectors_hnsw
    ON public.personal_memory_vectors USING hnsw (embedding vector_cosine_ops);
CREATE INDEX IF NOT EXISTS personal_memory_vectors_scope
    ON public.personal_memory_vectors ((metadata->>'tenantId'), (metadata->>'ownerId'));
```

每次相似检索都在 top-k **之前**过滤 tenant 和 owner，向量命中还会回到 SQL 按当前归属和删除状态校验。所有租户写入同一表时，必须使用相同 embedding 模型语义空间和维度；更换模型或维度时使用新表并重新索引，不能把不同模型的向量混写。当前 HNSW 配置支持 1–2000 维。

参考：[Spring AI pgvector 官方文档](https://docs.spring.io/spring-ai/reference/api/vectordbs/pgvector.html)。

## 更新、遗忘与失败恢复

- 长期记录以用户范围的 `metadata.factKey` 更新；保留原 ID/创建时间，修改内容、更新时间和来源。未传 factKey 时用规范化内容指纹去重。内置规则抽取同一条消息中的多条显式陈述，姓名和回答风格使用稳定键，允许后续纠正；其他事实的语义冲突需由自定义 `MemoryExtractor` 明确事实键，本实现不宣称能理解任意自然语言纠错。
- `forget(tenant, owner, id)` 删除单条；`forgetPerson(tenant, owner)` 清除个人全部记忆和会话记录；`forgetConversation` 删除本会话记录及最新来源为本会话的长期事实。SQL 先标记不可召回，再异步删除对应向量。默认 AgentScope 工厂同时清理其持久会话状态；单条事实遗忘也会清空该用户的 SDK 会话缓存，避免保留旧提示词副本。自定义运行时须实现 `MemoryForgetListener`。跨多个会话反复确认的事实目前保留最新来源，不维护完整证据图。
- 长期写入在 SQL 中持久标记 `index_pending`；向量数据库或 embedding 故障不丢审计记录。默认每 30 秒重试一批，成功后清除标记。向量不可用时记录警告并退回 SQL 关键词检索；SQL 在全个人范围预筛关键词，再限制候选，避免只搜索最近几条。
- 索引任务用数据库行锁与 `SKIP LOCKED` 防止多进程索引/删除互相覆盖。定时任务也清理过期短期记录和工作窗口。禁用 maintenance 的宿主须定期调用 `MemoryMaintenance.runOnce()`。
- SQL 和向量存储最终一致，更新后到下次任务执行前可能尚无新向量；已删除数据始终被 SQL 过滤。向量存储不作为权限来源。SQL 审计记录和向量数据都需要备份。

## 已有数据库升级

`db/memory-schema.sql` 包含可重复执行的增量列和索引 DDL；部署时应检查实际执行结果，不能忽略 DDL 失败。新记录自动按个人写入。旧版 owner 是应用 ID，不能直接改成当前登录者，否则会把其他人的数据分配错。

如历史 `goodle_conversations.from_account_id/from_end_user_id` 已可靠填充，可先备份并核对身份映射，再按下列 PostgreSQL 语句迁移**会话消息**；不能证明归属的记录保留待人工处理：

```sql
UPDATE goodle_memories m
SET owner_id = COALESCE(NULLIF(c.from_end_user_id, ''), NULLIF(c.from_account_id, '')),
    source_app_id = c.app_id,
    tier = 'CONVERSATION',
    expires_at = NULL
FROM goodle_conversations c
WHERE m.tenant_id = c.tenant_id
  AND m.conversation_id = c.id
  AND m.owner_id = c.app_id
  AND m.tier = 'SHORT_TERM'
  AND COALESCE(NULLIF(c.from_end_user_id, ''), NULLIF(c.from_account_id, '')) IS NOT NULL;
```

历史长期事实没有可信用户或来源时，不自动共享。确认归属后通过个人记忆 API 重新写入，生成 factKey 和索引任务。历史 timestamp 的原始时区也须核实，勿盲目整体偏移。切换新向量表后，可将已确认个人归属的长期记录 `index_pending` 置 true 重新构建；只有检索通过验证后才切换生产配置。

## 验证

```bash
mvn -pl agentstart-context/agentstart-memory -am test
# 隔离 PostgreSQL + pgvector 数据库，测试使用本地确定性 embedding，不调用外部模型
MEMORY_PGVECTOR_TEST_URL=jdbc:postgresql://127.0.0.1:5433/memory_test \
MEMORY_PGVECTOR_TEST_USER=memory_test MEMORY_PGVECTOR_TEST_PASSWORD=memory_test \
mvn -pl agentstart-context/agentstart-store/agentstart-store-pgvector -am test \
  -Dtest=PgVectorMemoryIntegrationTest -Dsurefire.failIfNoSpecifiedTests=false
```
