# AgentStart 给指定机器派发 Codex 任务

[当前实现与验收](README.md) · 初始设计 · 2026-12-25 · [HTTP 接口定义](openapi.yaml) · [Codex 最终输出格式](../../tools/codex-worker/result.schema.json)

## 1. 产品目标与选型

调用方指定一台已授权的电脑或服务器，发送任务后立即拿到任务号。机器在线时自动领取，离线时保留队列，超过截止时间则超时。交付有两种形式，返回文字结论，或返回结论和可下载的文件。日常执行无需用户打开桌面会话。

**推荐把自动接单放在常驻 Worker 中，把可复用的执行规范放在 Codex 插件中。** 任务、权限和结果归 AgentStart 管理。首版面向受信任的内部任务，先部署一台 Linux 机器、一个并发，同时保留按机器分配的接口。以下为拟议设计，尚未部署。

| 组件 | 主要职责 | 首版做法 |
|---|---|---|
| AgentStart 任务服务 | 接受派单、校验机器权限、排队、计时、验收、提供结果 | Spring Boot 和现有数据库，直接派单与工作流共用同一服务 |
| 常驻 Worker | 自动接单、下载输入、启动和停止 Codex、续租、校验与上传文件、回写结果 | TypeScript 独立进程，由系统服务管理，出站 HTTPS 长轮询 |
| Codex 插件 | 让不同任务使用相同的资料读取、输出与自检规则 | 一个交付 Skill，按需加本地 MCP 工具，规则随 Worker 版本发布 |
| AgentStart 工作流插件 | 将“交给 Codex”加入可视化编排 | 在直接 API 跑通后实现 Java AsyncPlugin，工作流等待结果后继续 |

[官方插件格式](https://developers.openai.com/plugins/build/plugins)支持打包技能和 MCP 工具。[桌面深链](https://learn.chatgpt.com/docs/app/commands#deep-links)只预填内容，需要用户发送。[MCP Events](https://developers.openai.com/plugins/build/mcp-events)的适用范围有云端运行和订阅条件。指定机器自动启动任务，采用[官方非交互命令](https://learn.chatgpt.com/docs/non-interactive-mode)最容易验证。需要程序化多轮续作时再评估 [Codex SDK](https://learn.chatgpt.com/docs/codex-sdk)，需要自建实时对话和审批界面时再评估 [App Server](https://learn.chatgpt.com/docs/app-server)。

## 2. 一份报告怎样交付

示例用一份已入库的测试记录生成 `report.md`。示例 ID 均为占位值。接口前缀为 `/agent-start/codex/v1`。

```mermaid
sequenceDiagram
    participant B as 业务系统
    participant A as AgentStart
    participant W as 指定机器的 Worker
    participant C as 本机 Codex
    B->>A: POST /jobs 提交任务和交付要求
    A-->>B: 202，返回 jobId
    W->>A: POST /worker/claim 持续等待本机任务
    A-->>W: 任务、执行轮次、限时租约
    W->>A: 下载获准的输入
    W->>C: 在独立目录启动 codex exec
    loop 执行和上传期间
        W->>A: heartbeat 续租并检查取消
    end
    C-->>W: 结构化结论与输出文件清单
    opt 需要文件
        W->>A: 校验后逐个上传
        A-->>W: 归档就绪的 artifactId
    end
    W->>A: complete 提交结论和 artifactIds
    A-->>W: 校验通过，确认成功
    B->>A: GET /jobs/{jobId}
    A-->>B: 状态、结论、文件引用
    opt 下载交付物
        B->>A: GET /jobs/{jobId}/artifacts/{artifactId}
        A-->>B: 已授权的文件内容
    end
```

### 业务方请求

`POST /jobs` 由服务端根据调用凭证确定租户和成果归属人。只允许选择已授权的机器 ID。禁止通过请求指定本机绝对路径、命令行参数、回调地址或环境变量。

```json
{
  "clientRequestId": "qa-weekly-20261225-01",
  "targetId": "build-linux-01",
  "instruction": "根据输入的测试记录汇总通过率和失败用例，注明数据缺口，生成中文报告。",
  "inputArtifactIds": ["10001"],
  "outputMode": "FILES_REQUIRED",
  "requiredFiles": ["report.md"],
  "timeoutSeconds": 1800
}
```

如果只需要结论，用另一条请求。Worker 无需上传任何文件。

```json
{
  "clientRequestId": "qa-check-20261225-02",
  "targetId": "build-linux-01",
  "instruction": "检查输入记录中是否有失败用例，给出数量和简短结论。",
  "inputArtifactIds": ["10001"],
  "outputMode": "RESULT_ONLY"
}
```

### 机器交付

Codex 在独立工作区的 `out/` 中生成文件，最后按 [JSON Schema](../../tools/codex-worker/result.schema.json) 返回给本机 Worker。

```json
{
  "outcome": "DONE",
  "text": "共 120 条用例，通过 118 条，失败 2 条。已列出失败用例和复现条件。",
  "files": ["report.md"]
}
```

Worker 将文件传给 AgentStart，取得服务器生成的成果 ID，再提交 `POST /worker/jobs/{jobId}/attempts/{attemptId}/complete`。模型无须拥有上传或结单权限。

```json
{
  "requestId": "delivery-001",
  "text": "共 120 条用例，通过 118 条，失败 2 条。已列出失败用例和复现条件。",
  "artifactIds": ["20001"]
}
```

业务方凭原身份查询 `GET /jobs/{jobId}`。成功后可读取 `result.text` 和 `result.artifactIds`。文件下载使用相同身份，服务端核对任务归属和结果清单。首版由调用方查询状态，若要主动通知第三方，后续用预配置的通知目标和事务发件箱投递，通知重试独立于 Codex 执行。

## 3. 执行机与插件

1. **初始化一次。** 在平台登记机器与允许调用它的主体，给 Worker 配置可吊销的设备凭证。机器在本地完成 Codex 身份配置、目录权限、磁盘和所需工具检查。先用系统服务拉起 Worker，后续可补安装器和设备绑定界面。机器仅出站访问 AgentStart 和已获准的模型服务。
2. **自动领单。** 空闲时以唯一请求号长轮询，最长建议 25 秒。无任务返回 204。抢占和生成执行轮次在同一数据库事务中完成。领取后启动独立的续租计时器，建议每 15 秒一次，租约 60 秒。机器繁忙时不再领取，到期时间由服务端计算。
3. **隔离工作内容。** 每次执行使用新的受限工作区，按授权将输入写到 `in/`，输出只从 `out/` 读取。文件处理任务可用独立的临时 Git 仓库。代码类任务按本机预先登记的仓库模板准备独立副本或 worktree，禁止直接改开发者当前目录。保留独立系统账号或容器边界，工作目录本身不足以隔离主机文件。
4. **运行 Codex。** 初期通过固定程序和参数数组启动子进程，任务正文走标准输入，不经 shell 拼接。使用 `codex exec --json --sandbox workspace-write --output-schema <受管配置路径> -` 获取执行事件和结构化回答。仅需读文件时可收紧为只读。遇到权限不足或缺资料时上报阻塞，禁止自动扩大权限。检查进程退出状态、最终事件、输出结构、非空结论与实际文件。按任务类型增加核验，例如报告是否可解析、代码测试是否通过。
5. **交付与回收。** Codex 与其子进程退出后，Worker 固定输出快照、检查文件并上传。确认结单后按保留策略清理。上传和回写中断时保留有限期的本机交付记录，重试原请求。避免保存原始命令输出、密钥、敏感文档正文或完整模型事件流。

### Codex 插件的最小内容

建议用 `tools/codex-plugin/plugin.json` 和 `skills/deliver-task/SKILL.md` 交付技能。明确输入材料、输出命名、验收要求、失败说明和自检清单。按固定版本在目标机验证技能加载。即使技能没有激活，Worker 仍通过任务指令、输出 Schema 和实际文件强制校验交付条件。

首版输入文件和任务说明已经完整时，无需额外 MCP。需要动态信息时，再加 `mcp.json` 及本地受限工具，例如 `get_current_task`、`list_inputs`、`report_progress`。工具只能处理当前任务。不要把平台管理端凭证、任意目录上传、领取其他任务或修改最终状态的能力交给模型。

### 权限与成本

派单凭证、Worker 凭证、单次任务租约、Codex 模型凭证分别管理。Worker 调用平台，Codex 负责推理和工作区操作。收紧子进程环境和文件读取范围，隔离宿主机密钥与未经审核的工程脚本。机器注册时配置允许的输入、最大执行时间、文件大小、并发与用量预算。模型调用可能计费，验证目标机认证和额度后再接真实任务。参见[官方自动化认证说明](https://learn.chatgpt.com/docs/non-interactive-mode#authenticate-in-automation)与[沙箱说明](https://learn.chatgpt.com/docs/sandboxing)。

## 4. 怎样判定完成，怎样避免重复执行

首版以任务表为状态依据。建立 `codex_job` 记录请求、内容摘要、目标、归属、截止时间、状态、结果和来源。用 `codex_attempt` 记录领取请求号、轮次、设备、租约和回执。用 `codex_job_artifact` 记录任务、轮次、文件名、摘要和成果 ID。设备身份可先由服务端受管配置绑定。后续需要多台机器在线管理时再增加设备表。

| 场景 | 处理与验收 |
|---|---|
| 重复创建，两个进程同时领取 | 租户、调用主体、请求号联合唯一。相同内容返回原任务，内容不同返回 409。数据库条件更新保证一个有效轮次。丢失领单响应时复用原领取请求号 |
| 指定机器离线 | 保持 QUEUED，不转给其他设备。到达创建时确定的截止时间转 TIMED_OUT |
| 纯文字结论 | RUNNING → SUCCEEDED。只接受非空结论和空文件清单，禁止调用文件上传 |
| 要求文件 | RUNNING → UPLOADING → SUCCEEDED。输出文件名必须与约定集合一致。Worker 只处理输出目录下的普通文件，拒绝绝对路径、目录穿越、链接、空文件、过大文件和类型不符的文件。服务端再次核对内容和权限 |
| 文件缺失、检查失败或进程异常 | 上报 FAILED 和明确错误码。Codex 输出 DONE 只能触发交付校验，不直接修改平台状态 |
| 缺资料、缺权限、执行中失联或外部操作结果未知 | 进入 NEEDS_ATTENTION，保留可核对信息，停止自动执行。首版由运维核对后再决定是否新建任务，避免重复调用收费服务或重复写业务数据 |
| 上传或完成响应丢失 | 相同轮次、文件名和内容摘要返回原成果 ID，内容不同则拒绝覆盖。同轮次相同完成请求返回已保存回执。仅重试交付，不重新运行 Codex |
| 取消、超时、过期租约 | 撤销当轮写权限。终态写入使用条件更新，已经完成的任务不再取消。Worker 在续租遭拒或本地租约到期时停止进程树和上传。断网时不能保证立刻停机，旧轮次不得回写 |
| 越权访问与未提交文件 | 拒绝跨租户、跨任务和跨轮次引用。归档后尚未结单的文件需限制可见性并定期清理，避免用户从通用成果列表看到半成品 |

首次联调建议用固定样本模拟 Codex，先验证这些故障场景。之后在目标机分别跑一次纯结论、一次实际文件交付，在上传成功后主动中断回执，确认计费执行只有一次。文件存在与内容正确是两项不同的验收，生产任务按模板增加业务校验。

## 5. 落到现有 AgentStart 项目

以下定位基于新仓库，旧仓库无需同步改造。

| 已有代码或文档 | 建议改造 |
|---|---|
| [工作流 MCP](../../tools/workflow-mcp/README.md#L3) | 已经支持 Codex 调用平台编排工作流。新增同级 `tools/codex-worker` 管理执行进程，勿把管理端令牌转给执行机 |
| [AsyncPlugin](../../agentstart-integrations/agentstart-plugin/src/main/java/io/aigoodle/plugin/AsyncPlugin.java#L3) 与 [节点注册](../../docs/plugin-workflow-nodes.md) | 增加 `agentstart-plugin-codex`，注册 `codex/run`。execute 根据租户和 executionId 幂等建单并返回 PluginTask，query 只读任务状态，cancel 撤销任务。任务句柄仅存引用和下次查询时间 |
| [ConnectorNodeExecutor](../../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/node/builtin/ConnectorNodeExecutor.java#L256) | 复用现有等待、唤醒查询和取消。流程成功输出 `result.data.text` 和 `result.data.files`，由服务端按权限把成果 ID 转成文件对象。任务时限与节点等待时限对齐，给末次查询预留时间。先放主流程，避开异步节点受限的循环分支 |
| [视频任务租约](../../agentstart-integrations/agentstart-plugins/agentstart-plugin-video/src/main/java/io/aigoodle/plugin/video/VideoTaskStore.java#L161) | 借鉴条件领取，独立保存 Codex 执行轮次。机器只访问受限 HTTP 接口，不直接访问数据库 |
| [ArtifactController](../../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/ArtifactController.java#L44) 与 [ArtifactService](../../agentstart-context/agentstart-artifact/src/main/java/io/aigoodle/artifact/ArtifactService.java#L81) | 现有通用 POST 登记 URL。新增任务专属 multipart 上传，服务端生成暂存路径，复用 storeLocalFile。现有归档会为每次调用生成新 ID，应在调用前预留上传记录，处理归档后崩溃与孤立对象。按派单时确定的归属保存，下载仍需校验任务和用户权限 |
| [组织工单](../../agentstart-integrations/agentstart-organization/src/main/java/io/aigoodle/organization/OrganizationWork.java#L546) 与 [代办规则](../../docs/organization.md#L145) | 如需联动员工待办，关联 workItemId 和 assignmentRevision。现有 CLAIM 会切到人工模式，机器领单走独立接口。受复核约束的工单只回填草稿，改派、接管或撤权后拒绝旧执行结果 |

**任务成功和业务审批分开处理。** 直接 API 的一次交付可自动结单。涉及已有工单、下单、发信、合并代码等操作时，业务服务仍执行原有授权与审批。首版不向外部开放任意命令执行或任意系统写入。

## 6. 迭代安排

以一名熟悉项目的开发者、Linux 单机、现有鉴权和成果存储已可用为估算前提。工作量为规划值，包含基础测试，未计跨平台安装器、正式生产审查和定制业务集成。

| 阶段 | 交付与验收 | 估算 |
|---|---|---|
| 1. 验证目标机 | 用脱敏输入验证无人值守认证、非交互命令、输出结构、文件读取与写入。确认无桌面依赖 | 0.5–1 人日 |
| 2. 自动派单 | 建单、指定机器领取、心跳、查询、取消、纯文字完成和异常回写。机器离线重连与并发领取测试通过 | 2–3 人日 |
| 3. 文件交付 | 输入下载、上传归档、授权下载、丢失响应重试、成功判定。复测跨任务误传与过期结果 | 2–3 人日 |
| 4. 插件与编排 | 打包交付 Skill，增加 AgentStart 异步节点，验证工作流重启后继续查询、超时、取消和下游文件引用 | 2–4 人日 |

建议在第三阶段后试用，累计约 4.5–7 人日。接入插件与工作流后累计约 6.5–11 人日。若仅为文件总结和报告生成，可延后多轮会话、MCP 工具、集群调度和实时日志界面。
