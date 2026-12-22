# AgentStart 工作流编排 MCP / CLI

让 Codex 根据自然语言需求读取平台资源，生成与可视化设计器共用的工作流 JSON，校验并保存到应用草稿。用户明确要求时，继续调试、发布或处理等待中的流程。

## 设计与边界

```mermaid
flowchart LR
  User[自然语言需求] --> Codex[Codex / MCP Client]
  Codex <-->|stdio| MCP[AgentStart MCP Server]
  CLI[CLI / 自动化脚本] --> Core[共用工具层 + HTTP Client]
  MCP --> Core
  Core -->|Bearer / 管理 API| Web[AgentStart 后端]
  Web --> Validator[现有编解码器 + WorkflowCompiler]
  Web --> Draft[应用草稿 / 发布版本]
  Web --> Runtime[现有工作流运行时]
  Draft <--> Designer[可视化设计器]
```

- **Codex 负责需求理解和编排推理**，服务端提供实际节点、资源、校验和操作能力，不额外调用大模型，无需新增 OpenAI API Key。
- **Node.js 独立进程 + stdio**，直接调用现有 Java 管理 API，避免绑定后端启动日志、重复数据库访问或引入第二套执行引擎。无需单独开发面向用户的 MCP Client，Codex 就是客户端；测试使用官方 MCP Client。
- **共用数据模型**：生成 `nodes/edges`，节点配置放在 `data`，变量用 `{{#nodeId.field#}}`。保留设计器元数据，画布仍可编辑。
- **服务端校验**：新增 `POST /agent-start/workflows/validate`，复用运行时编解码器和编译器；不保存、不调用节点、不运行 HTTP/模型。
- **权限沿用宿主**：Bearer Token 由环境变量提供，用户/租户/应用权限由后端判断；客户端不伪造租户头。
- **保存前检查草稿散列**：减少覆盖画布上的并行修改。读取和保存之间仍存在竞争窗口，这不是原子 CAS；多人同时编排时应串行保存。正式的原子版本锁需要后端保存/发布接口一起演进。
- **调试是真实执行**，可能计费、发消息或修改业务数据。MCP 初始化说明及工具元数据明确区分校验、保存、执行和发布。注解和说明不是后端授权边界。

## 安装与连接 Codex

要求 Node.js 22+，以及更新后、可访问的 AgentStart 后端。

```bash
cd /你的路径/agentstart/tools/workflow-mcp
npm ci
node src/cli.mjs help
node src/cli.mjs tools
```

环境变量：

| 变量 | 默认值 / 用法 |
| --- | --- |
| `AGENTSTART_BASE_URL` | `http://127.0.0.1:18090/agent-start`，包含完整管理 API 前缀；经过网关时可能为 `/api/agent-start` |
| `AGENTSTART_TOKEN` | 可选，宿主需要鉴权时提供 Bearer Token；不要写入仓库或对话 |
| `AGENTSTART_TIMEOUT_MS` | `60000`；超时不会保证后端执行停止，禁止自动重试执行请求 |

生成适合当前机器的 Codex 配置：

```bash
node src/cli.mjs config
```

将输出追加到该机器的 `~/.codex/config.toml`，保留其他配置。`env_vars` 让 Codex 转发上述变量，不在 TOML 中写入凭证。配置使用绝对 Node 和脚本路径，不依赖启动目录。若 GUI 启动的 Codex 没有继承终端环境，需要在 Codex 启动环境或 MCP 设置里配置这些值。

也可以直接注册默认本地地址：

```bash
codex mcp add agentstart_workflow -- /绝对路径/node /绝对路径/agentstart/tools/workflow-mcp/src/cli.mjs serve
codex mcp list
```

后者若需自定义环境，补充配置中的 `env_vars`。新增或修改后重启 MCP 连接；客户端没有重启入口时重启 Codex。正在运行的聊天不会因为修改文件立即增加工具。

检查后端：

```bash
node src/cli.mjs doctor
node src/cli.mjs call workflow_validate --file examples/validate-template.json
```

`doctor` 只检查节点目录可达；第二个命令同时检查新增校验接口已部署。404 通常意味着后端未更新或 URL 前缀错误；401/403 应检查宿主登录和应用权限。验证通过不代表模型、凭证和外部业务服务都可用。

Codex 官方支持 stdio 与项目/用户配置，详见 [官方 MCP 文档](https://learn.chatgpt.com/docs/extend/mcp?surface=cli)。实现使用 [MCP 官方 TypeScript SDK](https://ts.sdk.modelcontextprotocol.io/v2/)。

## 编排操作闭环

1. `workflow_contract`、`workflow_catalog`：读取格式、变量规则、当前节点和示例。内置配置提示覆盖常见节点，并非全部执行器的完整 JSON Schema；复杂节点应参考后端示例或执行器定义。
2. `workflow_apps` 定位应用；若用户要新建，`workflow_create_app` 创建未发布的 workflow/chatflow 应用。
3. `workflow_resources` 查实际模型、连接器动作 schema、知识库和应用工具。不要臆造资源 ID。
4. `workflow_get_draft` 读取原图及 `graphHash`，根据需求生成或修改 JSON。保留已有节点、分支和画布配置。
5. `workflow_validate` 编译检查并修正错误；`workflow_save_draft` 传入原 `graphHash`，再次校验后保存。
6. 用户要求调试时调用 `workflow_run`；查看输出、步骤、错误和 runId，按需迭代。临时流程的运行记录以应用 ID 查询 `workflow_runs`。
7. 用户明确要求上线时调用 `workflow_publish`，传入最终草稿散列；发布可能同步定时触发器。

可在 Codex 中直接描述：

> 使用 agentstart_workflow，为我新建“客户咨询分类”工作流应用。接收 query，用已配置的模型判断问题，分别处理售前和售后请求。先查真实节点与模型，生成画布、校验并保存草稿，告诉我测试输入和分支逻辑。

修改现有流程：

> 使用 agentstart_workflow，读取应用 `<appId>` 的现有草稿，保留原节点，在 HTTP 调用后增加条件分支和错误回复。校验并保存草稿。

## 工具列表

| 工具 | 作用 |
| --- | --- |
| `workflow_contract` | JSON 格式、变量规则、常见节点配置和最小示例 |
| `workflow_catalog` | 当前节点类型与完整后端示例 |
| `workflow_apps` | 可访问应用的简要信息 |
| `workflow_create_app` | 新建未发布 workflow/chatflow 应用 |
| `workflow_resources` | 查询模型、连接器、知识库、应用工具和本租户成员、部门 |
| `workflow_get_draft` | 只读草稿及散列；使用版本列表，避免读取时隐式创建草稿 |
| `workflow_versions` | 草稿与发布快照 |
| `workflow_validate` | 无副作用编译校验 |
| `workflow_save_draft` | 校验、检查散列并保存 |
| `workflow_run` | 应用归属的真实临时流程调试 |
| `workflow_runs` | 流程运行记录与诊断信息 |
| `workflow_publish` | 校验草稿并发布 |
| `workflow_run_control` | 取消、暂停、恢复运行 |
| `workflow_signal` | 提交人工输入、审批或事件，继续流程；eventId 应保持稳定以防重复回调 |

CLI 与 MCP 复用相同工具和参数校验：

```bash
node src/cli.mjs call workflow_apps --json '{}'
node src/cli.mjs call workflow_resources --json '{"kind":"models"}'
node src/cli.mjs call workflow_resources --json '{"kind":"members","keyword":"张","page":1}'
node src/cli.mjs call workflow_resources --json '{"kind":"departments"}'
node src/cli.mjs call workflow_get_draft --json '{"appId":"实际应用ID"}'
node src/cli.mjs call workflow_save_draft --file /路径/save-arguments.json
```

保存参数文件格式为 `{ "appId": "...", "expectedGraphHash": "读取时返回的64位散列", "graph": { "nodes": [], "edges": [] } }`。`tools` 命令会输出各工具完整输入 Schema。成功结果输出到 stdout，CLI 错误输出到 stderr 且退出码非零；MCP stdout 只用于协议。

## 组织任务

以租户成员身份查询人员和部门。参考 `workflow_contract.nodeHints.ORG_TASK` 填写任务输入、指派对象、执行方式、交付结果 Schema 和截止时间。首版支持顶层串行流程和互斥分支。临时调试时该节点返回 `SIMULATED`，其余节点仍可能调用模型或外部服务。

从站内消息确认启动已发布流程时，上游输入为 `sys.description`、`sys.conversationId`、`sys.messageId`。需要在原群展示摘要时可设置 `delivery.conversationId` 为 `{{#sys.conversationId#}}`。流程挂起后，由当前责任人或已授权的个人智能体交付任务。普通 `workflow_signal` 无法完成组织任务。

## 测试与交付范围

```bash
npm test
# 仓库根目录；本地依赖齐全时可以加 -o
mvn -pl agentstart-access/agentstart-web -am test \
  -Dtest=WorkflowValidationHttpTest -Dsurefire.failIfNoSpecifiedTests=false
```

测试覆盖 HTTP 鉴权与错误、凭证字段过滤、保存前校验、冲突拒绝、发布顺序、真实 stdio 初始化和工具调用。Java 测试通过 MockMvc 使用真实 WorkflowService 编解码器和 WorkflowCompiler，并验证没有访问数据库 mapper 或执行引擎。

当前交付为本机 Codex 的可运行接入版本。没有新增公网 MCP HTTP 服务、OAuth 签发服务或第二套编排 UI。团队远程接入可在现有工具层上增加 Streamable HTTP 与独立授权；多人并发写入应先补后端原子版本锁。业务模型效果和真实外部动作仍应在你们的测试环境中验证。
