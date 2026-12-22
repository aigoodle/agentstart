# 智能组织开发方案

2026-12-16 · 设计评审稿 · 面向 AgentStart 工作台、流程设计器和后端

**业务把任务交给人，个人智能体在授权内代办，工作流依据经过校验的结果继续。** 同一个租户成员只有一个对外可识别的个人智能体身份，可以切换底层已发布的 Agent 版本，也可以调用获准的专业能力。人离线时仍能接任务，人回来可以查看依据、接管、修改或撤回授权。

**实施更新**　站内协作、组织任务节点、个人智能体和人员推荐已接入工作台与后端。部署、权限、现有 API 和限制请查看[接入与使用](organization.md)，串行流程可从[采购复核示例](organization-workflow.json)开始。本文保留原设计与后续规划，示例中的库存、报价和交期均为演示值。

**建议的第一版交付**　只保留智能组织入口，打通同租户两个人之间的消息和待办，允许流程指定真实成员，支持本人提交后继续原流程。第二版让获授权的个人智能体在成员离线时拟稿。等有了可核实的交付记录，再评估模型推荐能否比规则选人更准。

快速定位　[页面合并](#2-合并工作台) · [个人智能体](#3-租户里的每个人如何拥有智能体) · [人员指派](#4-谁合适模型做哪一步) · [流程节点](#5-工作流设计) · [IM 和接口](#6-站内-im-与服务端模块) · [开发清单](#7-开发顺序和放行条件)

## 1. 先验收一件完整的事

华东项目缺少 120 件 M-204，三天内要到货。现有演示里，用户需要在群里模拟接单、切到个人助理确认、回群再点一次交接。目标体验如下。

1. 项目经理从群消息点「转为任务」，确认需求和可共享资料，启动「紧急补货」流程。库存流程也能发起相同需求。对同一租户、业务单号、流程类型及请求轮次只启动一次，保存来源消息和运行 ID。直到流程到达组织任务节点才建单。选择普通独立待办时则直接建单，不启动流程。
2. 流程走到「制定补货方案」。首版由流程指定采购专员林悦，进阶版从华东采购岗中推荐负责人，列出命中条件和可替换人选。没有符合条件的人就交给采购主管安排。
3. 林悦离线，服务器仍把任务送进她的待办。她授权的采购助理只读库存、交期和报价，生成草稿。群里显示「林悦的采购助理正在比价」，只有有报价权限的人能打开明细。
4. 林悦在待办看到两份报价。恒川 38,400 元、3 个工作日，原供应商 36,000 元、7 个工作日。多花 2,400 元能提前 4 个工作日。预计交期是否满足实际到货日还要核对日历和供货承诺。她可以确认、退回补证或亲自修改。确认的是方案，尚未发生下单。
5. 林悦提交后，群卡片、个人待办和流程节点同步更新。原流程把结构化方案交给采购主管复核。实际下单另走授权和审批，首期只做到提交方案。主管验收后才追加能力证据。

验收时要能回答五个问题。**谁发起、谁负责、谁实际执行、谁批准、哪个结果让流程继续？** 同一份比价任务在群里、待办里和转派前后共用一个 ID，多端操作只推进一次。主管复核是下游独立审批，引用原任务 ID 和已提交结果版本。若后续还需他人执行新工作，则创建新的任务 ID，用业务单号串起整条历史。

### 人不在线也能做完的例子

每周五，项目流程把「汇总本周已交付事项」分给项目专员。专员事先授权智能体读取本项目已验收的工单，自动提交内部汇总。智能体读取源记录，用工单 ID 去重，计算交付数量，生成带来源的简报。服务端核对项目、日期、工单集合、计数和可见范围，通过后直接完成任务，下一节点将汇总交给项目经理的智能体并入部门周报。两个成员都可以离线，第二个智能体只收到获准的汇总字段。

如果工单来源缺失、数量对不上、主管无权查看某项内容，或者步骤改为对外发送，自动提交就在相应关口停止并转人工。此场景可在 P2 先运行到草稿，对照人工验收结果，再在 P4 允许自动提交。**自动完成的判断由可复查的业务条件决定，模型自报「已完成」不作为验收凭据。**

## 2. 合并工作台

唯一产品入口为 `#/organization`。借鉴飞书的[会话消息转任务与回到原会话](https://www.feishu.cn/hc/zh-CN/articles/360741352378-创建任务)和[任务变更提醒](https://www.feishu.cn/hc/zh-CN/articles/967004330274-快速上手即时消息)。站内协作可独立运行，已有飞书渠道后续作为可选投递通道。

| 组织内视图 | 使用方式 | 从现状迁移 |
| --- | --- | --- |
| 消息 | 同事单聊、群聊、与智能体对话，引用、@、转任务、查看工作群进度 | 保留双栏、窄屏返回、公共输入框与受控 ChatWindow。用真实联系人 ID 和服务端消息替换名字索引及本地回声 |
| 待办 | 待我处理、智能体处理中、我发起的、已结束。卡片可接单、补资料、确认、退回、改派和接管 | 将个人助理的筛选、资料、草稿、时间线和返回来源群并入共用详情。群卡片点开同一详情 |
| 通讯录 | 部门树、同事、专业智能体。人员名片提供「发消息」「交给他处理」「询问他的智能体」 | 人与代理在同一张名片上，明确标识消息作者。询问同事的智能体仅开放对外服务范围 |
| 我的智能体 | 处理中的任务、可代办事项、需我确认的动作、暂停授权、能力证据和纠错 | 把接单设置与工作记录分开。默认只通知，成员开启后才允许代办 |

**消息未读和待办未完成分开计数。** 已读不等于接单，回复「好」不等于批准。默认群聊不会唤醒所有人的智能体。只有显式 @智能体、指派、获准的订阅事件或日程触发才会启动，群机器人回复默认不再触发其他机器人。

### 前端迁移清单

- [工作台清单](../frontend/react-antdx-chat/apps/workbench/features.json)只注册智能组织。[任务详情](../frontend/react-antdx-chat/apps/workbench/src/features/organization/WorkDetail.tsx)和[组织页](../frontend/react-antdx-chat/apps/workbench/src/features/organization/Page.tsx)共用同一套数据，组织入口承接角标，保留 `#/organization?group=<id>`。
- 旧 `#/assistant?task=X` 用 replace 映射为 `#/organization?view=inbox&workItem=X`，无参数进入待办。旧演示 ID 查不到时提示切换到待办列表。保留 `#/tasks` 的应用运行历史职责，只关联可见的运行记录。
- 遵循[前端模块边界](../frontend/react-antdx-chat/docs/module-architecture.md)。SDK 提供组织服务接口和 hooks，client 实现鉴权、请求和订阅，runtime 在 [WorkspaceServicesProvider](../frontend/react-antdx-chat/packages/runtime/src/shell/WorkspaceServicesProvider.tsx) 装配，宿主 feature 负责页面。其他业务包只依赖 SDK。[组织 SDK](../frontend/react-antdx-chat/packages/sdk/src/organization.ts)提供异步接口，工作台不再使用本地演示响应。
- [旧演示数据](../frontend/react-antdx-chat/apps/workbench/src/features/organization/README.md)与助理的 localStorage 都不能作为生产数据迁入。真实身份切换时关闭旧订阅、清空内存和草稿缓存。生产草稿按租户、本人、任务和版本在服务端保存。普通消息仅呈现安全文本，任务卡只认服务端结构化引用，不解释聊天正文中的表单标签。

## 3. 租户里的每个人如何拥有智能体

| 角色 | 服务端标识示例 | 能做什么 |
| --- | --- | --- |
| 发起人 | requesterUserId | 提出要求、选择资料和可交办范围，按授权看进度 |
| 责任人 | assigneeUserId | 对结果负责、接管、提交或退回。首版每项任务只有一位当前责任人 |
| 个人智能体 | tenantId + memberId，另记 appId / versionId | 按该成员授权和任务约束代办，消息署名「林悦的采购助理」 |
| 实际操作方 | actorType + actorId + onBehalfOfUserId | 记录本人、个人智能体、专业 Agent 或系统动作。每轮执行保留 agentRunId |
| 审批人 | reviewerUserId + decisionId | 按业务规则批准具体版本的方案或具体工具参数，需要复核时与提交人分离 |

### 3.1 复用身份和绑定

1. [人员目录](../agentstart-foundation/agentstart-common/src/main/java/io/aigoodle/common/directory/UserDirectoryProvider.java)和[部门目录](../agentstart-foundation/agentstart-common/src/main/java/io/aigoodle/common/directory/DepartmentDirectoryProvider.java)已提供查人、查部门、搜索和批量回显，人员带角色 ID、状态和部门，部门带负责人。当前仓内未见生产目录实现。[独立服务示例](../agentstart-server/src/main/java/io/aigoodle/server/config/DemoCurrentUserWebFilter.java)默认固定演示用户。首个依赖是宿主可信登录及目录适配，独立部署可另供本地成员目录。无登录、无可信租户、无法核实成员时拒绝组织操作。
2. [员工绑定表](../agentstart-integrations/agentstart-channel/src/main/resources/db/channel-schema.sql)已有 `UNIQUE(tenant_id, employee_id)`，包含 Agent、版本和路由策略版本。通过共享的绑定查询接口适配 [ChannelAgentBindingService](../agentstart-integrations/agentstart-channel/src/main/java/io/aigoodle/channel/ChannelAgentBindingService.java)，先核对 employeeId 与宿主 userId 的映射。保留渠道原有优先级，个人代办单独授权。已有渠道机器人不得自动继承个人代办权限。
3. 入职同步或首次被指派时幂等建立个人身份。可共享已发布的岗位模板，每个人拥有独立配置、上下文和工作记录。开始执行时固定实际版本并检查应用权限。未绑定、停用、版本撤销或授权不足时转交本人。禁止静默改用高权限的租户兜底 Agent。调岗立即重算可见性，离职撤销授权、停止新任务，未完任务转主管处理。

### 3.2 服务器怎样一直工作

长期保存身份、配置、任务和运行检查点。**有任务才启动推理，等待期间释放线程和模型资源。** 工作进程按租户公平取任务，设置成员并发、租约、心跳、超时、最大调用次数和预算。首版同一成员最多一项自动执行，其他排队。关闭浏览器不影响工作，重启后检查运行记录再决定是否续做。

沿用[已发布 Agent 执行服务](../agentstart-engine/agentstart-agent/src/main/java/io/aigoodle/agent/service/AgentExecutionService.java)和 AgentScope。增加受限执行入口，固定版本后收窄工具、知识库、记忆和预算，参考 [AgentHandoff](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/node/builtin/AgentHandoff.java) 的执行约束。通过 onRunStarted 回绑运行 ID。同步 runDelegated 对需审批工具有限制，不用于跨人长任务。

| 代办模式 | 执行边界 | 典型用途 |
| --- | --- | --- |
| 本人处理 HUMAN_ONLY | 通知本人，禁止自动运行 | 审批决定、签署、例外判断 |
| 智能体拟稿 DRAFT_CONFIRM | 仅限获准的只读查询、计算与任务内草稿。本人确认后提交 | 比价、排查、材料整理，建议试点模式 |
| 授权自动完成 AUTO_LIMITED | 仅允许租户白名单内可验证、可撤销或无副作用的工作，通过输出校验才提交 | 内部周报、资料分类。后期按任务类型放开 |

有效授权取租户策略、成员当前业务权限、本人委托、节点范围、已发布 Agent 能力和本次资源授权的交集。发起人要有权发起和分享数据，接收者也要有权查看。执行时不携带浏览器长期令牌，使用服务器签发、限定任务与动作、可撤销的短期授权。执行前、每次工具调用、恢复和回传前重新检查；同步约束连接器、MCP、知识库、子 Agent 及文件访问。高权限服务凭据不能绕过此检查。

确认草稿、审批工具调用、批准业务单据是三个不同动作。审批绑定动作、参数摘要、结果版本、授权版本和有效期。参数改变须重新批准。现有 [AgentScope 恢复](../agentstart-engine/agentstart-runtime-agentscope/src/main/java/io/aigoodle/runtime/agentscope/AgentScopeRuntime.java)检查原调用者，组织服务另记审批人的实名决定，复核后由原受限执行身份恢复。个人智能体不能替本人批准自己的操作。

## 4. 谁合适，模型做哪一步

**把派单做成租户共享服务。** 群里转任务、工作流节点、应用和定时触发使用同一套预览、指派与解释接口。协调 Agent 可以提议拆解任务和调用该服务，最终写入由服务端校验。明确指定、找主管和角色队列均无须模型。

### 4.1 先形成有限的候选，再做推荐

| 顺序 | 处理 | 找不到或不确定时 |
| --- | --- | --- |
| 1. 说明工作 | 优先用结构化任务类型、项目、区域、交付物、时限。自由文本可让 LLM 提取到预定义技能字典 | 缺项目或数据范围时请发起人补充。文本不得改变权限或审批要求 |
| 2. 确定范围 | 指定成员、上游人员 ID、发起人的部门主管、部门加角色队列、智能推荐，选其一 | 输入 ID 也要在本租户目录重新解析。多部门主管不唯一时显式选择 |
| 3. 排除无资格者 | 过滤租户、在职状态、团队、角色、资质、数据权限、回避关系和硬性容量上限。离线和休假分开处理 | 无人符合则交指定调度人或进入待分配队列，保留原约束，不扩大数据范围 |
| 4. 可解释排序 | 比较已验证的同类交付、项目经验、技能匹配、可用时间和在办量。同等条件轮转，给新人可见机会 | 证据不足则列候选供人选择。未开个人代理的合格人仍可人工承办 |
| 5. 可选语义判断 | 只把少量候选的匿名序号及获准的能力摘要交给无记忆、无工具的路由 Agent。限定一次调用且可弃权 | 超时、越界、同分或缺证据时退回规则列表。理由用服务端真实证据生成 |
| 6. 指派和复核 | 提交时重新校验资格和负载，原子占用容量，保存选择者、规则版本、证据引用、被选成员和改派原因 | 并发冲突则刷新候选。选定人员后再解析代理授权，发现失效先转本人 |

**举例**　同一项目中，林悦有华东采购权限、做过同类比价，当前有 1 项在办。周远也符合条件，当前有 3 项在办。陈默熟悉设备，但没有采购报价权限。系统建议林悦并允许有调度权的人改选周远。陈默在模型调用前已被排除。群成员看不到候选的在办量或被排除原因。此例只演示决策过程，首期无需人为指定评分权重。

已有 [AGENT.AUTO](workflow-agent-handoff.md) 针对预先配置的应用版本或远端服务选一位。复用其受限选择方式和调用计量，把候选构建、成员授权、排班和分配历史留在组织服务。推荐先以「仅记录建议，不影响真实派单」模式评估，同规则基线比较，确认有收益后才打开推荐。自动选人和自动执行是两个独立开关。

若需要协调 Agent 处理「帮我把华东项目的补货安排好」这类宽泛请求，先让它生成可编辑计划，列出比价、复核、申请各自的交付物、依赖和候选岗位。用户确认后，优先匹配租户已发布的流程模板。没有模板时只创建获确认的独立待办，保留父子关联。限制拆分数量、委派深度和总预算，禁止循环转派。流程运行时由引擎控制先后顺序，群聊负责交流和展示状态。

### 4.2 能力怎样积累

| 来源 | 可进入推荐的内容 | 不能推出的结论 |
| --- | --- | --- |
| 宿主角色、部门、项目授权 | 经核实的职责、资质、有效期和范围 | 职位高就拥有所有业务数据权限 |
| 本人维护、主管认证 | 可公开的技能、擅长事项、服务时段 | 自报技能自动授予业务权限 |
| 已验收任务、工具事件 | 任务类型、贡献者、所用工具类别、是否通过复核、时间和证据引用 | 高频调用等于精通，或代理完成等于本人亲手完成 |
| 个人长期记忆 | 本人选择开启后，在本人私域提议一条技能标签，经确认和选定可见范围后发布 | 私聊原文、个人偏好、敏感属性可直接用于组织排序 |

每条证据至少记录技能编码、来源、实际贡献主体、核验状态、时间、适用范围和撤回状态。同一任务重试去重，区分「本人实操」「本人审核」「代理自动完成」。技能随时间降权，资质到期立即失效。本人可查看、更正、撤回非强制公开标签，撤回后从派单索引删除。组织画像只服务任务匹配，禁止隐式扩展成绩效排名。

两个实现细节会影响正确性。

- [MemoryManager](../agentstart-context/agentstart-memory/src/main/java/io/aigoodle/memory/MemoryManager.java) 可跨会话召回个人上下文。仅换 conversationId 不足以隔离。首期任务执行关闭个人记忆读写，仅传授权任务资料。后续通过独立任务记忆域保存过程，只按白名单把验收摘要送往个人私域供确认。
- [Agent 工具调用上下文](../agentstart-engine/agentstart-agent/src/main/java/io/aigoodle/agent/strategy/AgentRunContext.java)和[工作流工具节点](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/node/builtin/ToolNodeExecutor.java)里的 ownerId 可能是 Agent 或节点。以服务端记录的任务、执行轮次、agentRunId 关联[工具事件](../agentstart-engine/agentstart-agent/src/main/java/io/aigoodle/agent/runtime/AgentRunToolExecutionListener.java)，只在验收后提取必要的类别与结果。没有可靠归属的旧事件不回填给个人。

## 5. 工作流设计

建议新增一个业务节点 **组织任务 ORG_TASK**，复用原引擎的等待和恢复。它拥有责任人、委托、改派、结果和时限。已有 HUMAN_INPUT 继续收集输入，APPROVAL 继续表达批准或拒绝，AGENT 继续执行应用。后续可让这些节点共享人员选择器和待办通知，旧图行为保持不变。

### 5.1 设计器与输出

在 [Vue 流程画布](../frontend/vue-agentstart/src/agent-flow/workflow/FlowDesigner.vue) 提供「任务内容、交给谁、怎么执行、交付要求、超时处理」五项。设计态用样例输入预览候选和排除统计，默认无真实派单、无通知、无 Agent 执行。发布校验角色、目录可用性、输入输出、版本、超时和回退配置。配置保存策略，运行时解析实际人员并留存决策。

[WorkflowService](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/service/WorkflowService.java) 允许草稿预览走持久运行器，也支持跨租户共享应用。因此服务端应显式区分来源。首期只有同租户已发布流程可真实派单，运行时再校验一次。草稿调试的 ORG_TASK 采用样例输出，不建任务。首期禁止把含该节点的图发布为跨租户共享应用，执行入口再次拦截。串行限制在发布和运行时同时生效。

下面是拟议的节点 data。标识为示例值，试点从指定人员开始。角色队列、推荐、自动完成按阶段开放。

```json
{
  "title": "制定紧急补货方案",
  "taskType": "procurement.compare_quotes",
  "inputs": {
    "projectId": "{{#start.projectId#}}",
    "sku": "{{#start.sku#}}",
    "quantity": "{{#start.quantity#}}",
    "requiredDate": "{{#start.requiredDate#}}"
  },
  "assignment": { "mode": "USER", "userId": "example-buyer" },
  "execution": { "mode": "DRAFT_CONFIRM", "toolPolicy": "quote-readonly" },
  "delivery": { "audience": "ASSIGNEE", "groupCard": "SUMMARY_ONLY" },
  "resultSchema": {
    "type": "object",
    "required": ["supplierId", "amountFen", "leadDays", "evidenceRefs"],
    "properties": {
      "supplierId": { "type": "string", "minLength": 1 },
      "amountFen": { "type": "integer", "minimum": 1 },
      "leadDays": { "type": "integer", "minimum": 1 },
      "evidenceRefs": { "type": "array", "items": { "type": "string" }, "minItems": 1 }
    },
    "additionalProperties": false
  },
  "remindAfterSeconds": 3600,
  "escalateAfterSeconds": 7200,
  "onEscalation": "DEPARTMENT_LEADER",
  "timeoutSeconds": 14400
}
```

节点输出约定为 `workItemId, outcome, assigneeUserId, executedBy, reviewedBy, result, reason, artifactRefs`。只有白名单内且原流程有权接收的值才能回传。成功提交时 `outcome=SUBMITTED`，按 resultSchema 校验完整结果。例中 `result.amountFen = 3840000`，同时校验报价来源、币种、有效期和项目。业务拒绝时 `outcome=REJECTED`，必须填 reason，result 可空，走明确的拒绝分支。退回补证仍停在原任务。

提醒不改责任人，升级交主管处置，硬截止沿用引擎超时，永不自动批准。首期仅顶层串行，一个等待对应一位责任人。会签以后在组织层聚合，再向流程提交一次。

### 5.2 挂起、执行、恢复

```mermaid
sequenceDiagram
    participant F as 工作流
    participant T as 组织任务
    participant M as 消息与待办
    participant A as 林悦的智能体
    participant U as 林悦
    F->>T: 持久化等待、任务及待投递事件
    T-->>M: 发送任务引用
    T->>A: 授权内查询报价并拟稿
    A-->>T: 草稿、来源和运行标识
    T-->>M: 同一张卡更新为待本人确认
    U->>T: 确认当前版本或退回补证
    alt 确认有效
        T->>F: 接受一次完成事件并继续原流程
        F-->>M: 已交主管复核
    else 退回
        T->>A: 同一任务创建新的执行轮次
    end
```

1. 节点产生 [WorkflowWaitRequest](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/node/WorkflowWaitRequest.java)。在 [PersistentWorkflowRunner](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/service/PersistentWorkflowRunner.java) 完成等待的持久化边界增加事务服务。将 WAITING 检查点、唯一 waitId、任务与 outbox 事件放在同库同事务。提交后才派单、通知和启动代理。事务内不访问模型、目录或其他外部系统。
2. 任务状态主路径为 `UNASSIGNED → ASSIGNED → IN_PROGRESS → WAITING_REVIEW → COMPLETED`。本人直接提交可省去拟稿复核，但不可省去流程要求的独立审批。退回修改回到 IN_PROGRESS，无法接单回到 UNASSIGNED。异常进入 NEEDS_ATTENTION，取消和过期分别为 CANCELLED、EXPIRED。工具待批记录独立于成果待确认。任务完成与下游运行成功分开显示。
3. 改派递增 assignmentRevision，人工接管、退回重做和重试都更新执行轮次。旧任务卡、旧租约和旧审批立即失效。取消先冻结执行权再通知运行时；已在外部执行的动作保留回执，结果未知进入对账。群记录保留已发生事实，敏感数据按当前权限读取。
4. 实名操作统一经过任务 API。服务端检查当前租户、成员、动作权限、任务版本、执行轮次、结果和证据。只允许内部适配器对匹配的 `tenantId + runId + nodeId + waitId + assignmentRevision` 接受完成信号。复用 [WorkflowCheckpointStore.acceptSignal](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/service/WorkflowCheckpointStore.java) 的唯一事件和版本比较。任务终态、信号接收、检查点推进和继续执行事件同事务提交。重复请求返回已保存结果，旧等待不能唤醒下一节点。
5. 提交后由已有工作流调度器继续运行。引擎中的用户 ID 和实际线程认证上下文可能来自不同位置。在统一续跑入口恢复原执行主体和个人记忆归属，重新加载当前有效权限，同时覆盖任务提交、手工恢复和[故障扫描](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/service/WorkflowWaitRecoveryService.java)。无法核实身份时转人工处置，不能把审批者或后台管理员的身份带到下游。进程退出时由持久事件和检查点恢复，界面可区分「已提交，等待续跑」「已交接」「后续失败」。不重新执行已完成节点。
6. 现有[公开表单服务](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/service/HumanInteractionService.java)通过令牌恢复。ORG_TASK 须拒绝通用 signal、按关联键恢复及公开表单路径直达。工作流结果、SSE、历史和群消息都不返回可执行的恢复令牌。现有 [WorkflowStreamSession](../agentstart-access/agentstart-completion/src/main/java/io/aigoodle/completion/service/WorkflowStreamSession.java) 增加安全的任务引用事件，长等待时结束当前流，后续由组织订阅通知。

同步更新 Java NodeType、执行器注册、图校验、超时取消清理、[前端节点目录](../frontend/vue-agentstart/src/agent-flow/workflow/utils/node_config.ts)、配置面板、输出变量、图校验和 [MCP 编排契约](../tools/workflow-mcp/src/contract.mjs)。[工作流引擎](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/engine/WorkflowEngine.java)对外暴露当前等待，首期发布时拒绝并行或循环内的 ORG_TASK，避免多张卡争用同一恢复点。

## 6. 站内 IM 与服务端模块

首期保留现有 Spring Boot 部署，新增 `agentstart-integrations/agentstart-organization`，内部按目录、会话、任务、指派、代理执行分包。同库 PostgreSQL 持久化。工作流定义等待和回传接口，组织模块提供适配，接入层负责装配，避免引擎反向依赖工作台或渠道。HTTP 入口沿用 agentstart-web，流式入口兼顾独立服务 WebFlux 与宿主 MVC。

[应用会话](../agentstart-engine/agentstart-agent/src/main/java/io/aigoodle/agent/entity/AppConversationEntity.java)以单应用对话为主，[渠道会话](../agentstart-integrations/agentstart-channel/src/main/java/io/aigoodle/channel/persistence/ChannelConversationEntity.java)以外部连接、机器人和转人工为主。内部 IM 需要群成员、每人已读位置和成员变化后的历史可见性，独立建模。可以借鉴[渠道事件服务](../agentstart-integrations/agentstart-channel/src/main/java/io/aigoodle/channel/ChannelEventLogService.java)的去重与租约。聊天消息、任务事实、工作流检查点、Agent 执行记录各自有唯一来源，以 ID 关联。

### 6.1 消息投递和一致性

- 首版用 HTTP 写入和拉取，另建用户级 SSE 订阅。沿用宿主鉴权，支持请求头和重连游标。打字状态、实时在线和强双向需求出现后再评估 WebSocket。消息流与模型输出流独立，普通聊天不产生推理费用。
- 每次发送带 clientMessageId。服务端按会话分配单调 seq，先持久化消息和待投递事件，再推送给仍有权的成员。客户端按消息 ID 去重、按 seq 补缺；订阅游标过期重新拉会话摘要和差量。已读位置只前进。多实例可用 Redis 唤醒，缺失的通知可由数据库补取。
- 单聊按租户和规范化的参与者对去重。人和其代理是不同会话对象。入群保存可见起点，退群立即停止投递和读取。任务指派不自动授予整个群历史，群成员也不会自动获得任务资料。消息转任务先选择可共享的引用或摘录，附带业务权限校验。
- 结构化卡片仅包含 `workItemId + version + safeSummary`。点击后按本人权限读取详情和 allowedActions，旧卡刷新。只有受权者能看报价、草稿、审批意见。文件通过[成果服务](../agentstart-context/agentstart-artifact/src/main/java/io/aigoodle/artifact/ArtifactService.java)按所有者保护，跨人共享需显式资源授权和按次校验。首期未做共享时只传结构化摘要。

### 6.2 数据和接口草案

以下表均带 tenant_id，唯一键和查询都绑定租户，纳入 [TenantGuardTables](../agentstart-foundation/agentstart-persistence/src/main/java/io/aigoodle/persistence/TenantGuardTables.java)。目录以宿主为准，按需缓存；已有员工绑定继续使用。通常只需要以下几组新增数据。

| 表或记录 | 最少信息与约束 |
| --- | --- |
| org_agent_policy | 成员、授权版本、任务类型、工具与资源范围、自动化级别、有效期、暂停状态。每成员一份当前策略，变更留审计 |
| im_conversation / im_member | 会话类型、单聊唯一键、最新序号、成员类型和 ID、可见起点、离群时间、已读序号 |
| im_message | 会话、seq、发送者、代表谁、消息类型、内容或引用、clientMessageId。会话内序号唯一，发送者在会话内重发去重 |
| org_work_item | 来源类型与幂等键、业务单号、runId、nodeId、waitId、责任人、状态、截止时间、结果版本、乐观锁。每次等待最多一项任务 |
| org_work_assignment / org_work_attempt | 分派修订号、选择依据、策略版本、执行者、执行轮次、agentRunId、租约与预算。每项任务最多一位当前责任人 |
| org_work_event / org_work_draft | 不可覆盖的操作历史、决定、审计摘要、幂等键；草稿单独按本人和任务隔离。审批绑定结果摘要 |
| org_outbox / org_user_event | 本地事务消息、投递去重键、租约和重试时间；每用户可重放的通知游标 |
| org_skill_evidence | 成员、能力、实际贡献类型、证据来源、核验状态、有效期与可见范围。推荐阶段启用 |

示例接口相对宿主 API 前缀。租户和当前操作者从认证上下文取得，客户端不能指定执行身份。所有变更带幂等键，涉及已有对象时校验版本。相同键不同内容返回冲突，避免误复用成功响应。

| 接口 | 职责 |
| --- | --- |
| GET /organization/members、GET /organization/departments | 权限内搜索、目录与人员选择器 |
| GET /organization/me/agent、PATCH /organization/me/agent | 个人代理、授权和暂停 |
| GET 或 POST /organization/conversations | 获取会话或创建单聊和群聊 |
| GET 或 POST /organization/conversations/{id}/messages、PUT /organization/conversations/{id}/read | 分页与补拉、发消息、更新已读位置 |
| GET /organization/events?after=cursor | 当前用户的消息、任务与授权变化 |
| POST /organization/assignments/preview | 返回可选人、可见理由和回退，不产生任务。模型建议和规则预览分开控制 |
| POST /organization/work-items、GET /organization/work-items?view=inbox | 从消息或业务请求建任务、聚合待办。工作流通过内部端口建单 |
| GET /organization/work-items/{id}、PUT /organization/work-items/{id}/draft | 按权限返回当前详情、允许操作和本人草稿 |
| POST /organization/work-items/{id}/actions | 领取、接管、提交、退回、确认、转派、取消。携带 expectedVersion、assignmentRevision 和相关结果版本 |

首期后台任务只处理可幂等或只读动作。后续接外部写操作时按业务单据和动作生成稳定幂等键，先记录意图再调用，保存回执。遇到已发出但未收到确认的操作先查证，禁止靠重试再次下单。多次失败进入人工处理队列。

## 7. 开发顺序和放行条件

| 阶段 | 可独立验收的交付物 | 进入下一阶段前验证 |
| --- | --- | --- |
| P0 身份与入口 | 接宿主登录和目录，核实员工 ID、应用权限、角色与数据范围。并行完成工作台合并和演示隔离 | 两个用户、两个租户切换无串号，旧链接、草稿、返回群和退回均可用。切换模式不能绕过已有确认 |
| P1 真实协作 | 建站内单群聊、未读、卡片、服务端待办。串行 ORG_TASK 指定一名真实成员，支持人工提交、退回、转派及原流程恢复 | A 发起，B 关闭浏览器后仍收到任务，再登录提交。A 看到交接，C 无权审批。双击、旧卡、重启、超时与取消均符合约定 |
| P2 个人智能体试点 | 开通一类只读工具与一个发布模板，个人授权、离线拟稿、审核、接管、回执和预算。支持主管与角色队列 | 通过补货案例。撤权能止住下一次调用，换人后旧运行不能覆盖新结果。无权限或超预算时人工继续 |
| P3 智能指派 | 采集验收证据、个人确认技能、负载与轮转、规则推荐、LLM 对比实验、指派解释和纠错 | 对比规则与模型的选人采纳率、改派率、时效、人员负载集中度及成本。证据不足保持人工选择 |
| P4 受控扩展 | 按任务类型开放低风险自动完成，再考虑多人会签、跨部门子任务、外部 IM 投递及受控写操作 | 完成重复投递、晚到结果、部分失败、撤销和外部对账演练后逐租户开启 |

### 最先拆出的开发单

1. **身份与目录适配**。准备发起人、采购员、主管和另一租户的测试账号。实现同租户人员搜索与权限判断，明确个人代理绑定的成员 ID，验证禁用成员立即失效。
2. **组织页面合并**。在同一 feature 内做好消息到待办、待办回群和旧路由跳转。建立模拟与服务端两种适配器，生产失败不回退到本地模拟成功。
3. **任务及消息服务**。先以手工发起任务跑通两人收发、版本冲突、草稿、改派和未读同步，再把流程作为同一服务的第二个来源。
4. **流程纵向联调**。新建一条「开始 → 指定人制定方案 → 判断提交结果 → 结束」测试图。验证等待创建、提交中断、重复信号、错人操作和恢复，之后接采购主管复核。
5. **代理执行**。只开放查询、比价和草稿，拿执行证据验证待办与工作流均能识别实际操作者。此时再收集真实样本设计推荐策略。

### 回归、观测和回退

- 前端以 [organization.test.mjs](../frontend/react-antdx-chat/scripts/organization.test.mjs) 为基线补路由、待办、断网补拉、跨账号清理和多端竞态，加入模块边界、类型检查、Vue 设计器保存再打开及双浏览器联调。
- 后端用双实例和真实 PostgreSQL 演练「提交前崩溃」「提交后未推送」「收到决定未续跑」「超时和提交同时发生」「改派后旧 Agent 返回」。验证等待不丢失、同一卡不重复推进、普通消息无法伪造操作、下游身份不变化。
- 观测每租户的消息投递延迟、逾期任务、各阶段等待时间、恢复冲突、重复执行、人工接管、建议采纳及每个验收任务的模型费用。日志以 workItemId、runId、agentRunId 和事件 ID 关联，避免记录私聊、原始记忆或凭据。
- 分租户控制组织入口、真实派单、代理代办、模型推荐和自动完成。异常时先关自动执行和新派单，保留已有任务可读、可人工处理和可恢复。新节点上线先升级服务端，再开放设计器；处理完存量等待后才可降级到不识别节点的旧版本。

**试点前需核实的三项环境信息**　宿主真实身份和目录由谁提供；员工绑定与登录用户的标识能否一一对应；哪一类内部数据可供只读试点、谁有权验收。未确认前用隔离测试目录及模拟报价验证整条链路。
