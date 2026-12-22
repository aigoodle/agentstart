# 智能组织接入与使用

在 React 工作台打开 **智能组织**。成员可以从消息创建待办，也可以把消息全文交给已发布流程。任务始终分给同租户的具体成员。成员可以自己提交，也可以授权个人智能体离线拟稿。只有两类可独立校验的任务支持自动提交。

建议先用两个账号跑通「发消息 → 转为任务 → 本人提交 → 发起人验收」，再接入模型和流程。普通 IM 和人工待办不要求绑定模型。

## 1. 选择部署方式

后端需要 JDK 21、Maven 3.9+ 和 PostgreSQL。独立服务的其他依赖及环境变量见[仓库启动说明](../README.md)和[服务配置](../agentstart-server/src/main/resources/application.yml)。工作流检查点、组织任务和消息使用同一数据源及事务管理器。多个实例应使用相同的成员目录、身份配置和数据库。

| 部署方式 | 身份来源 | 目录来源 |
| --- | --- | --- |
| 业务系统集成 | 宿主验证登录会话或 SSO，在请求上下文写入可信用户 | 宿主的人员、部门目录 Bean |
| 独立服务联调 | `agentstart-server` 的组织专用 Bearer 过滤器 | 配置文件中的成员和部门 |

### 宿主接入

`agentstart-server` 已引入组织模块。自建宿主在已有 `agentstart-web` 或 `agentstart-spring-boot-starter` 基础上显式引入 `io.aigoodle:agentstart-organization`，版本与其他 AgentStart 依赖一致。`agentstart-web` 将它声明为可选依赖。需要执行个人智能体时，按[独立服务 POM](../agentstart-server/pom.xml)装配对应的 AgentScope 运行时与模型提供方。

1. 关闭 `spring-agent.demo.enabled`，保持 `spring-agent.organization.local-auth=false`。在宿主认证通过后构建 [CurrentUser](../agentstart-foundation/agentstart-common/src/main/java/io/aigoodle/common/context/CurrentUser.java)，提供可信的 `tenantId`、`userId`、`principalType=USER`、`departmentId` 和 `roleIds`。WebFlux 在认证过滤器内调用 `chain.filter(exchange).contextWrite(ctx -> ctx.put(UserContextHolder.CONTEXT_KEY, user))`。同步请求用 `UserContextHolder.openScope(user)` 绑定并在请求结束时关闭。勿直接信任客户端提交的租户、角色或用户名。
2. 注册 [UserDirectoryProvider](../agentstart-foundation/agentstart-common/src/main/java/io/aigoodle/common/directory/UserDirectoryProvider.java) 与 [DepartmentDirectoryProvider](../agentstart-foundation/agentstart-common/src/main/java/io/aigoodle/common/directory/DepartmentDirectoryProvider.java)。按传入租户查询，支持按 ID、批量、分页、部门和子部门查人，返回主部门、实际所属部门、业务角色 ID、状态和部门负责人 ID。目录还要支持后台工作线程查询，不能依赖浏览器 Cookie。
3. 成员和部门的有效状态支持 `ACTIVE`、`ENABLED`、`NORMAL`、`1`。角色指派匹配 `roleIds`，与系统管理角色 `roles` 分开。确认宿主用户 ID 与已有员工 Agent 绑定的 `employeeId` 一致。后台会按当前目录重建执行身份，不沿用浏览器令牌或管理权限。
4. 在同一租户分别以两名成员调用 `GET /agent-start/organization/me`。先核对返回的 `tenantId`、`id` 和 `roleIds`，然后测试通讯录和待办。演示模式中的固定账号无法验证多用户隔离。

### 独立服务与本机测试身份

[组织身份过滤器](../agentstart-server/src/main/java/io/aigoodle/server/config/OrganizationMemberWebFilter.java)只处理 `/agent-start/organization/` 下的请求。开启 `local-auth` 时必须关闭演示身份。其他管理、模型、应用和编排接口仍由宿主或网关负责鉴权。以下示例只监听回环地址，使用隔离测试库，勿直接对外开放。

先在仓库根目录执行以下 Bash 命令。每位成员使用独立的 32 字节随机值，客户端持有原始令牌，服务端只接收对原始令牌文本计算的小写 SHA-256 十六进制摘要。摘要不包含 `Bearer ` 前缀或换行。

```bash
umask 077
export ORG_TEST_DIR="$(mktemp -d)"
export ORG_TEST_TOKENS_FILE="$ORG_TEST_DIR/sessions.json"
python3 - <<'PY'
import json, os, secrets
with open(os.environ["ORG_TEST_TOKENS_FILE"], "x", encoding="utf-8") as stream:
    json.dump({k: secrets.token_hex(32) for k in "abcde"}, stream)
PY
org_member_hash() {
  python3 - "$1" <<'PY'
import hashlib, json, os, sys
with open(os.environ["ORG_TEST_TOKENS_FILE"], encoding="utf-8") as stream:
    print(hashlib.sha256(json.load(stream)[sys.argv[1]].encode()).hexdigest())
PY
}
export ORG_A_HASH="$(org_member_hash a)" ORG_B_HASH="$(org_member_hash b)"
export ORG_C_HASH="$(org_member_hash c)" ORG_D_HASH="$(org_member_hash d)"
export ORG_E_HASH="$(org_member_hash e)"
```

将以下内容保存到 `$ORG_TEST_DIR/organization-local.yml`，保留 Spring 占位符。`a` 到 `d` 属于同一租户，`e` 用来检查跨租户访问。`buyer` 和 `leaderUserId` 对应下文的采购流程。

```yaml
server:
  address: 127.0.0.1
  port: 19381
spring-agent:
  demo:
    enabled: false
  organization:
    enabled: true
    local-auth: true
    initialize-schema: true
    departments:
      - { tenant-id: east, id: purchase, name: 采购部, leader-user-id: d }
    members:
      - { tenant-id: east, id: a, name: 张帆, department-id: purchase, role-ids: [manager], token-sha256: "${ORG_A_HASH}" }
      - { tenant-id: east, id: b, name: 林悦, department-id: purchase, role-ids: [buyer], token-sha256: "${ORG_B_HASH}" }
      - { tenant-id: east, id: c, name: 周远, department-id: purchase, role-ids: [buyer], token-sha256: "${ORG_C_HASH}" }
      - { tenant-id: east, id: d, name: 王宁, department-id: purchase, role-ids: [leader], token-sha256: "${ORG_D_HASH}" }
      - { tenant-id: west, id: e, name: 陈默, role-ids: [buyer], token-sha256: "${ORG_E_HASH}" }
```

在同一终端配置专用库的 `DB_HOST`、`DB_PORT`、`DB_NAME`、`DB_USER`、`DB_PASSWORD`，以及 `REDIS_HOST`、`REDIS_PORT`、`REDIS_PASSWORD`、`REDIS_DB` 和模型加密密钥 `AGENT_SECRET`。以下命令直接运行 Jar，使用当前进程环境。启动前确认数据库指向测试库。

```bash
mvn -pl agentstart-server -am package -DskipTests
java -jar agentstart-server/target/agentstart-server-0.2.0-SNAPSHOT.jar \
  --spring.config.additional-location="file:$ORG_TEST_DIR/organization-local.yml"
```

版本变化时按构建产物调整 Jar 名。第二个实例可以复用同一套配置并追加 `--server.port=19382`。原始令牌保存在临时文件，切勿提交到仓库、写进前端构建变量或发到日志。配置式目录和摘要在启动时加载，更换令牌或停用成员后需让各实例加载新配置。

### 建表与升级

[自动装配](../agentstart-integrations/agentstart-organization/src/main/java/io/aigoodle/organization/OrganizationAutoConfiguration.java)默认开启组织功能和建表。已有平台的应用、Agent、渠道、模型、记忆和流程基础表仍由各自模块初始化。使用人工迁移时设置 `spring-agent.organization.initialize-schema=false`，在启动新版服务前按下列顺序执行三个脚本。

| 脚本 | 用途 |
| --- | --- |
| [organization-schema.sql](../agentstart-integrations/agentstart-organization/src/main/resources/db/organization-schema.sql) | 会话、成员、消息、已读和通知游标、工作项、草稿、操作记录、任务队列、执行租约及尝试记录 |
| [organization-agent-schema.sql](../agentstart-integrations/agentstart-organization/src/main/resources/db/organization-agent-schema.sql) | 个人授权、授权变更历史、能力证据 |
| [organization-launch-schema.sql](../agentstart-integrations/agentstart-organization/src/main/resources/db/organization-launch-schema.sql) | 消息启动流程时预留运行 ID 和去重 |

## 2. 接入 React 工作台

准备 Node.js 和 pnpm，在 `frontend/react-antdx-chat` 执行以下命令。更多交互说明见[组织页面说明](../frontend/react-antdx-chat/apps/workbench/src/features/organization/README.md)。

```bash
pnpm install --frozen-lockfile
VITE_HOST=127.0.0.1 VITE_AGENT_API_TARGET=http://127.0.0.1:19381 pnpm dev
```

默认入口为 [http://127.0.0.1:5073/chat/#/organization](http://127.0.0.1:5073/chat/#/organization)。`#/organization?group=<id>` 打开会话，`?view=inbox&workItem=<id>` 打开待办，`?view=contacts` 打开通讯录，`?view=agent` 打开我的智能体。旧 `#/assistant?task=<id>` 自动跳转待办，原浏览器演示数据不会导入。

- [客户端](../frontend/react-antdx-chat/packages/client/src/organization.ts)使用 `/chatapi/agent-start/organization`。[Vite 代理](../frontend/react-antdx-chat/apps/workbench/vite.config.ts)移除 `/chatapi`，默认指向 `127.0.0.1:18090`。部署静态文件时配置同等反向代理，转发 `Authorization`，允许 `text/event-stream` 持续输出并关闭响应缓冲。
- [会话适配器](../frontend/react-antdx-chat/packages/client/src/host-session-storage.ts)将 `token` 原样作为 `Authorization`。嵌入模式通过 `host:context` 提供 `user.userId` 和完整的 `Bearer <原始令牌>`。独立模式读取当前站点 `localStorage` 下的 `boot-school-ai-session`，使用 `user_id` 和 `token`。身份和租户最终由服务端核验。
- 仅在隔离测试浏览器中，可以用下面的控制台代码设置测试身份。给成员 a、b 使用不同浏览器配置文件或独立上下文，同一站点的两个普通标签页会共享存储。完成后清除测试会话。

```js
const member = 'a'
const token = window.prompt('输入该测试成员的原始令牌')
if (token) {
  localStorage.setItem('boot-school-ai-session', JSON.stringify({
    user_id: member, token: 'Bearer ' + token.trim()
  }))
  location.reload()
}
```

## 3. 从一条消息走完任务

**直接交办**　a 从通讯录找到 b，发送一条消息，选择「转为任务」。核对可共享的标题和说明，选择 b 和「本人处理」。b 在待办点击「接单」，保存草稿并提交。a 验收后才生成能力证据。未读消息和待办分别计数，已读或回复不会批准任务。群成员可以看到卡片和进度，任务详情及草稿按当前权限返回。

**启动流程**　[采购流程样例](organization-workflow.json)是包含 `nodes` 和 `edges` 的工作流图。用具备编排权限的宿主账号将图配置到同租户的工作流应用，核对 `buyer` 和部门负责人后发布。应用必须启用并指向自己的已发布版本，图中包含 `ORG_TASK`。从 IM 启动时，开始节点的必填变量仅允许 `description`、`conversationId` 和 `messageId`。独立组织令牌不能代替平台管理权限。

1. 在可见的普通成员消息上选择「启动流程」，核对将提交的消息全文，选择流程并确认。服务端读取原始消息，同租户、会话、消息与应用的组合只预留一个运行 ID。真实流程中的其他节点可能调用模型或外部服务。
2. 样例把比价任务派给 `buyer`，一小时提醒，两小时升级，四小时超时。提交后由发起人主部门负责人复核。拒绝走拒绝分支。复核和原任务的「验收」是独立动作，样例不下单。
3. 每个等待节点创建独立待办。提交的 `result` 必须符合节点内联的对象 JSON Schema，样例要求非空字符串 `text`。流程根据 `outcome=SUBMITTED` 或 `REJECTED` 继续，可以读取 `workItemId`、`assigneeUserId`、`executedBy`、`reviewedBy`、`result` 和 `reason` 等适用字段。任务交付不会把后续流程的执行身份改成责任人。
4. 组织节点当前只允许串行、同租户、真实成员发起的已发布持久化流程。草稿中的组织任务返回 `SIMULATED` 和空结果，不会派单。该保证只覆盖组织任务节点。流程恢复走待办操作，不能用聊天文字或通用恢复令牌代替。

## 4. 谁接单，谁执行

| `assignment.mode` | 配置和行为 |
| --- | --- |
| `USER` | 指定 `userId`，服务端重新检查本租户有效成员。流程可通过上游变量传入成员 ID |
| `DEPARTMENT_LEADER` | 指定 `departmentId` 或取发起人的主部门，解析当前有效的 `leaderUserId` |
| `ROLE` | 必填 `roleId`，可指定部门。按在办量和最近任务更新时间等排序，配置 `skills` 时考虑匹配情况 |
| `SMART` | 按可选部门、角色筛选，再比较已确认标签、近一年同类验收记录和负载。返回至多五位候选，证据不足或没有人选时允许待指派 |

普通预览走规则。显式 `assignment.useLlm=true` 时，智能推荐可以用发起人已绑定的可用模型，在候选序号中选择一次。模型只收到任务标题、类型、期望技能以及候选公开标签和同类工作标记，不传任务说明、候选姓名、账号或私聊。标题本身仍可能包含敏感信息，交给模型前请核对。无可用模型、超时、越界或弃权时回到规则。手工建单不会重复支付预览调用，需要采纳特定推荐时选定该成员。流程节点可以显式开启模型推荐。

**个人代理**　在「我的智能体」选择有权使用的本租户已发布 Agent。首次可预选已有员工渠道绑定，保存后才产生独立授权。授权固定版本，不改变消息渠道路由。默认仅本人处理。可按任务类型限制代办，空列表表示不限制类型，自动提交白名单仍然有效。

| `execution.mode` | 有效范围 |
| --- | --- |
| `HUMAN_ONLY` | 发送待办，个人智能体不执行 |
| `DRAFT_CONFIRM` | 后台生成草稿，本人可以确认、退回补充要求或接管 |
| `AUTO_LIMITED` | 本人和节点都允许时，仅下列任务可自动提交。其他类型最多生成草稿 |

- `math.calculate` 的说明只填四则表达式，例如 `6*7`。需授权计算器，模板显式选择内置 `calculator` 且该工具无需审批。服务端独立使用十进制精确运算核对，无法精确验证的除法不自动提交。
- `work.summary` 只给自己派给自己的任务读取汇总，按当前租户和本人统计近 7 日已验收工单的数量及类型，不发明细。结果与服务端再次核对一致后才能自动提交。两类自动结果使用 `{"text":"..."}`，流程仍需校验结果 Schema。
- 代理执行关闭个人记忆召回，使用独立会话，不继承知识库、业务技能、子 Agent 或其他工具。公开问答需单独开启，不带私人模板指令或工具。普通群消息不会唤醒所有人的代理。
- 单次模型推荐的请求超时为 10 秒，其他代理请求为 45 秒。普通任务最多调用模型一次，允许计算器时最多三次模型调用和两次工具调用。每次执行总预算上限为 8192 个 token，模板设置更低时沿用更低值。
- 本人主动请求技能建议时，在私域用预设词表匹配至多 100 条长期记忆，确认保存后才公开标签。移除并保存即可撤回标签。验收证据区分本人交付、本人审核和代理自动完成，代理独立完成不计为本人实操。技能与经历均不会扩大业务权限。

## 5. HTTP 接口和并发约定

下表路径相对 `/agent-start/organization`。普通成功响应为 `{"code":"ok","data":...}`。后端入口见 [OrganizationController](../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/OrganizationController.java)，前端契约见 [SDK](../frontend/react-antdx-chat/packages/sdk/src/organization.ts)。

| 用途 | 方法与相对路径 |
| --- | --- |
| 本人和目录 | `GET /me`、`GET /members`、`GET /departments`、`GET /summary` |
| 个人代理及推荐 | `GET /me/agent`、`PATCH /me/agent`、`POST /me/agent/suggestions`、`POST /assignments/preview` |
| 会话 | `GET /conversations`、`POST /conversations`、`PUT /conversations/{id}/members`、`POST /conversations/{id}/leave` |
| 消息 | `GET /conversations/{id}/messages`、`POST /conversations/{id}/messages`、`PUT /conversations/{id}/read`、`GET /events?after=<cursor>` |
| 待办 | `GET /work-items?view=inbox`、`POST /work-items`、`GET /work-items/{id}`、`PUT /work-items/{id}/draft`、`POST /work-items/{id}/actions` |
| 消息发起流程 | `GET /flows`、`POST /flows/{appId}/launch` |

创建会话、任务、发起流程和提交操作使用唯一 `clientRequestId`，发送消息用 `clientMessageId`。同一请求重试保留原键，不同内容不能复用。消息按会话 `seq` 排序，历史分页二选一使用 `before` 或 `after`，已读游标只前进。新成员从入群时开始可见。SSE 的 `cursor` 是本人的事件游标，收到通知后重新加载有权查看的数据，单次连接最长 10 分钟，断线用最后游标续接。

调用 `POST /flows/{appId}/launch` 时从 `GET /flows` 选取同一项的 `appId` 与 `workflowId`，请求体包含 `workflowId`、`conversationId`、`messageId` 和 `clientRequestId`。

绑定代理前先调用 `GET /me/agent`，从 `apps` 中选择 `appId`，用返回的 `version` 替换示例中的 `expectedVersion`。以下 `PATCH /me/agent` 仅允许指定类型拟稿。

```json
{
  "expectedVersion": 0,
  "appId": "replace-with-published-app-id",
  "mode": "DRAFT_CONFIRM",
  "taskTypes": ["procurement.compare_quotes"],
  "paused": false,
  "allowCalculator": false,
  "publicChat": false
}
```

下面的任务请求发往 `POST /work-items`。请求号由客户端为每个新任务生成。

```json
{
  "clientRequestId": "example-task-001",
  "title": "确认供应商交期",
  "description": "比较两份已获授权的报价",
  "taskType": "procurement.compare_quotes",
  "assignment": {"mode": "ROLE", "roleId": "buyer", "departmentId": "purchase"},
  "execution": {"mode": "HUMAN_ONLY"}
}
```

按详情中的 `allowedActions` 展示动作。更新个人策略时用 `expectedVersion`，写草稿和执行待办动作还要附上 `assignmentRevision`。提交示例中的两个版本值必须从最新任务详情获取。

```json
{
  "clientRequestId": "example-action-001",
  "action": "SUBMIT",
  "expectedVersion": 1,
  "assignmentRevision": 1,
  "result": {"text": "供应商已确认三个工作日内交付"}
}
```

### 失败和恢复

- `401` 先检查令牌前缀、摘要和演示开关。`403` 检查在职状态、当前责任人、角色和业务权限。`404` 也可能是记录对当前账号不可见。`409` 重新读取任务和操作列表，避免旧卡片覆盖新结果。
- `UNASSIGNED` 由有权人员在原范围内重新指派。`WAITING_REVIEW` 等待本人审查草稿。`NEEDS_ATTENTION` 检查模板、版本、授权、模型和业务输入后，再选择人工处理或重试。接管、改派和撤权会阻止旧结果继续写入，已发出的模型请求仍可能计费。
- 后台从数据库领取任务，同一成员串行执行。默认 `poll-ms=1000`，`deadlines-ms=15000`，`directory-check-ms=30000`，均位于 `spring-agent.organization`。目录检查按批次回收停用或不再符合岗位要求的指派。工作队列租约为 120 秒。实例退出后由其他实例处理到期租约，无法确认结果的代理运行不会盲目重放。
- 流程启动返回 `UNCERTAIN` 时记录 `runId`，核对 `org_flow_launch` 和工作流运行记录。同一消息、应用再次请求只查询已有运行。不要通过复制消息或改请求号绕过去重。已有等待任务应先完成、取消或超时，再停用组织模块。

## 6. 回归验证

常规测试使用受控运行时和 H2 的 PostgreSQL 兼容模式。仓库根目录执行后端测试，React 项目内执行前端测试。

```bash
mvn -pl agentstart-integrations/agentstart-organization -am \
  -Dtest='Organization*Test' -Dsurefire.failIfNoSpecifiedTests=false test
cd frontend/react-antdx-chat
node --test scripts/organization*.test.mjs
pnpm typecheck
```

以下两个脚本在仓库根目录运行，**会真实写入测试库**。仅对一次性本地服务执行。第二个脚本还会创建本机测试模型、Agent 和已发布的测试流程快照，测试后暂停代理，数据留给测试环境统一清理。

| 脚本 | 条件和参数 |
| --- | --- |
| [organization-smoke.mjs](../scripts/organization-smoke.mjs) | `ORG_TEST_URL` 默认 `http://127.0.0.1:19381/agent-start/organization/`，末尾保留斜杠。`ORG_TEST_TOKENS` 是包含 a 到 e 原始令牌的 JSON 字符串。a 到 d 同租户，e 属另一租户 |
| [organization-agent-smoke.mjs](../scripts/organization-agent-smoke.mjs) | 需要本机 Docker、`agentstart-organization-test-` 开头的专用 PostgreSQL 容器、`orgtest` 库和 `postgres` 用户。测试账号 b、d 属于 east，e 属于 west。d 起初未绑定。east 的 `openai-compatible` 不应有供应商级凭证。`ORG_TEST_TOKENS_FILE` 指向原始令牌 JSON 文件，也支持 `ORG_TEST_TOKENS`。`ORG_TEST_PORT` 默认 19381，`ORG_TEST_SECOND_PORT` 默认与主实例相同。若更改测试服务的模型加密密钥，`ORG_TEST_MODEL_SECRET` 应使用相同的测试值 |

```bash
ORG_TEST_TOKENS="$(cat "$ORG_TEST_TOKENS_FILE")" node scripts/organization-smoke.mjs

ORG_TEST_CONTAINER=agentstart-organization-test-local \
ORG_TEST_MODEL_SECRET="$AGENT_SECRET" ORG_TEST_PORT=19381 ORG_TEST_SECOND_PORT=19382 \
node scripts/organization-agent-smoke.mjs
```

第二个脚本会从采购样例派生核算流程，验证群消息发起、按技能指派、离线计算并自动交付、另一位成员复核、两台实例重复提交和原运行成功结束。

### 故障和权限演练

以下场景已在本机隔离环境验收，可在测试租户复现。

| 场景 | 验收方法与结果 |
| --- | --- |
| 服务重启 | 从群里启动采购流程，记录运行、待办和来源消息 ID。在等待接单期间同时停止两个应用实例，保留 PostgreSQL。重启后使用原消息查询，同一待办仍可提交，主管复核后原运行返回 `SUCCEEDED` |
| 超时与重复调度 | 复制采购样例，首个组织节点设置 2 秒提醒、4 秒升级和 22 秒截止。两台实例共用默认调度周期，等待不提交。时间线中提醒、主管升级、过期各一条，群中保留一张任务卡，流程返回 `TIMED_OUT` |
| 账号切换 | 在两个共享存储的测试标签页中打开组织页面，一个标签查看任务，在另一个标签切换到其他租户。原详情重新取数返回 404，旧任务标题和联系人从页面移除 |
| 同群不同权限 | 群成员可以看到状态。未获得任务访问权的同事打开详情返回 404，发起人可查看正式提交结果，不能读取他人的草稿 |

双实例联调已验证 PostgreSQL 持久化、消息和待办协作、租户隔离、真实 AgentScope 调用内置计算器、用户确认草稿、验收留证、匿名候选选择、本人工作汇总、公开问答和暂停授权。推理使用随机回环端口上的模拟服务，没有调用外部模型提供商。**真实推荐准确率和业务系统权限适配仍需在各自租户验证。** 当前代理不执行采购下单、付款、签署或对外发送，不支持并行会签、跨租户组织派单或飞书消息双向同步。

