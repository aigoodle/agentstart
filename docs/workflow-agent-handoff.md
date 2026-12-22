# 工作流 Agent 编排与 A2A 接入

## 怎么选

| 业务场景 | 面板入口 | 执行规则 |
| --- | --- | --- |
| 给一个节点独立配置模型、提示词、知识库和工具 | 当前配置 | `INLINE`，默认使用 AgentScope。可为每个启用的工具勾选执行前审批 |
| 指定下一步由谁处理 | 下一位 Agent → 指定 Agent | 插入一个 `PUBLISHED` 节点。选定应用和发布版本，可继续切换成内联或远程 |
| 由模型决定谁处理 | 下一位 Agent → 自动选择 | `AUTO`，配置 1 至 16 位本地或远程候选，填写各自适用场景，一次选择一位 |
| 调用跨服务的 Agent | 远程 A2A | `A2A`，选择管理员在本租户登记的服务，只发送渲染后的 USER 文本 |
| 一个 Agent 按需咨询其他 Agent | 当前配置 → 可委派的 Agent | `delegateAgentIds`，沿用同步工具委派，执行子 Agent 的当前发布版本。需要人工审批的子 Agent 请使用画布节点 |

**例子**　材料整理 → 自动选择 Agent → 结束。材料整理只输出需处理的事实，自动选择的候选分别负责“退换货申请”和“政策解释”。如果政策解释使用外部服务，应先从上游结果中移除不应出域的信息。需要两位都执行时，使用两条并行连线，再把两个节点的结果传给汇总节点。

选中已有 Agent，在面板底部添加下一位。新节点的 USER 预填 `{{#上一步ID.text#}}`。如果原节点只有一条通向 END 或 ANSWER 的出边，编辑器会把新节点插入中间，并转接直接绑定的文本。复合模板保留原引用，需在回复模板中明确选用哪个结果。已有业务分支的节点请在画布上手动选择插入位置。可以撤销和重做。

## 数据和运行边界

- 工作流引擎管理图、分支、超时、检查点和人工交互。AgentScope 执行本地 Agent 的推理和工具。沿用一个工作流调度器，没有启用第二套 Durable 调度。
- `PUBLISHED` 固定 `appId` 和 `versionId`。运行时按当前租户查找并校验版本。新发布不会自动切换已固定的版本。禁用版本后，新调用失败。已暂停的本地运行使用原快照恢复。
- 多候选时，路由 Agent 只看到输入和候选描述，关闭记忆和注册工具，只能返回列表序号。单候选跳过模型，非法序号让节点失败。模型调用上限和 Token 预算计入路由开销，本地执行受发布版本和节点两者中更严格的上限约束。远端成本、同步工具委派的子运行要分开核算。
- `timeoutMillis` 优先于 `timeoutSeconds`。审批期限单独使用 `approvalTimeoutSeconds`。普通循环默认隔离各项的对话记忆。确有连续上下文需求时，同时开启对话记忆和 `shareIterationMemory`。
- 缺失 `tools` 或空数组时，不自动公开平台注册工具。显式授权的 Skill、知识库与委派仍可提供自己的能力。工具预设和模型参数合并后进入审批展示，敏感字段按名称遮蔽。每个待审批调用必须明确提交 `APPROVE` 或 `DENY`。
- 并行分支独立保存等待状态，前端一次处理一张表单。循环保留当前条目、已完成的子节点和子运行。`continueOnError` 不会把待审批当成失败并跳到下一项。
- `text` 是主结果。`files` 是文件列表，`file` 是首个可用文件。JSON 对象或数组可读取 `struct` 和 `json`。开启 `structOutputEnabled` 后，`structOutput` 必须是内联对象或数组 JSON Schema，不支持外部引用。校验不通过时节点失败。含 ANSWER 的图由回复节点负责发出最终文本。
- 用 `usage.modelCalls`、`usage.totalTokens`、`agentRunId`、`routeRunId`、`selectedAgent` 核对本地消耗和去向。远程任务按实际响应提供 `taskId`、`contextId`。`steps` 是兼容的执行明细，可能包含内部信息，避免直接绑定到用户可见回答。

### AUTO 节点的 data 示例

```json
{
  "agentSource": "AUTO",
  "userPrompt": { "text": "{{#prepare.text#}}" },
  "memoryEnabled": false,
  "maxModelCalls": 5,
  "maxTotalTokens": 12000,
  "timeoutSeconds": 90,
  "approvalTimeoutSeconds": 3600,
  "candidates": [
    { "appId": "replace-with-app-id", "versionId": "replace-with-version-id", "description": "处理退换货申请" },
    { "peerId": "policy", "description": "查询售后政策和条款" }
  ]
}
```

将应用和版本替换为当前租户的真实资源。候选描述不应包含密钥或客户信息。路由失败时不会默认转给任意一个候选。

## A2A 服务端配置

按 [A2A 1.0 HTTP+JSON 规范](https://a2a-protocol.org/latest/specification/) 实现文本子集。默认没有远端候选，也没有对外导出的 Agent。下例使用环境变量占位，可分别只配置 `peers` 或 `exports`。

```yaml
spring-agent:
  a2a:
    peers:
      - tenant-id: example
        id: policy
        name: 政策查询
        base-url: https://partner.example/agent-start/a2a/policy
        bearer-token: ${A2A_POLICY_TOKEN}
    exports:
      - tenant-id: example
        id: support
        name: 客户支持
        app-id: ${A2A_SUPPORT_APP_ID}
        version-id: ${A2A_SUPPORT_VERSION_ID}
        public-url: https://service.example/agent-start/a2a/support
        user-id: ${A2A_SUPPORT_SERVICE_USER}
        bearer-token: ${A2A_SUPPORT_TOKEN}
```

- 接口路径相对于宿主配置的 API 前缀。`GET /agent-runtimes/peers` 只返回当前租户的 ID 和名称。生产使用 HTTPS，客户端不跟随重定向。仅本机回环地址可用 HTTP 测试。
- 出站 `POST /message:send` 发送单条文本。收到 `SUBMITTED` 或 `WORKING` 任务时，流程持久化任务标识并进入定时等待，约两秒后具备唤醒条件，实际间隔取决于恢复扫描。醒来只请求 `GET /tasks/{id}`。超时或取消时尝试 `POST /tasks/{id}:cancel`。远端是否真正停止需核对回执。
- 入站提供 `GET /a2a/{id}/.well-known/agent-card.json` 和 `POST /a2a/{id}/message:send`。客户端使用 `A2A-Version: 1.0`、`Content-Type: application/a2a+json` 和 Bearer 鉴权。导出标识全局唯一，令牌至少 32 个字符。服务端绑定固定的租户、低权限服务用户、应用和版本。调用方不能指定这些身份。宿主网关也需允许这两个接口并传递 Authorization。
- 入站仅接受单轮文本、同步返回消息，关闭记忆，拒绝包含审批或下级委派的版本。出站暂不支持远端要求继续输入、额外认证、流式订阅和推送回调。先接只读服务。服务端未对重复入站消息提供持久去重保证。

## 上线顺序与回退

1. 盘点旧图中的隐式工具、拼错的策略、负预算、无效的 Agent 输出引用和需要共享循环记忆的节点。逐项补齐授权，保留上一版图和程序。未显式选工具的旧流程升级后可用工具会收窄。
2. 先部署服务端到测试环境，再部署设计器。使用本地已发布 Agent 跑通串联、自动选择、并行审批和循环审批。核对审批前后工具调用次数、节点输出、路由次数和费用。
3. 只为测试租户配置一个只读 A2A 服务。测试错误凭据、权限不匹配、即时消息、延迟完成、取消和断线。核实真实网关前缀、令牌传递、任务查询和计费策略，再逐租户开放。
4. 对会产生副作用的接入，在连接器或业务系统落实稳定业务幂等键、查询接口和外部回执。在双实例 PostgreSQL 环境演练提交前、提交后未收到回执、回执已写但节点未完成三种故障。工作流已提前保存本地运行或远端消息的关联，无法确认外部结果时应先对账，避免直接重发。
5. 回退时先停止新流量，处理完新格式的审批与远程等待，再切回旧流程和旧程序。旧程序无法识别新 Agent 来源，直接降级可能把交接节点当作内联 Agent 执行。

## 可复现验证

- `AgentWorkflowOrchestrationIntegrationTest` 使用 H2、真实 AgentScope、模拟模型及受控工具，覆盖审批、隔离、用量、结构化输出、自动选择和远程任务恢复。
- `AgentScopeWorkflowChainIntegrationTest` 验证工具链生成文件以及连续两次审批。`AgentHandoffTest`、`A2aClientTest` 和 `A2aControllerTest` 覆盖无效选择、固定版本、回环 HTTP 请求和入站身份。
- 设计器的 `AgentRouting.test.ts`、`AgentNodeCard.test.ts`、`FlowDesigner.test.ts` 覆盖候选配置、下游变量、策略、插入节点及撤销。浏览器联调使用模拟目录，不涉及真实应用的保存与发布。
