# 应用调用参数与工作流模型选择

设计草案 · 2026-12-16 · AgentStart

本方案已完成本地开发和验收，范围扩展到独立 Agent。实际启用步骤、可用接口、兼容限制及验证结果见[应用调用参数使用与验收](application-invocation.md)。

## 1. 建议先做到什么程度

**编排者配置一次，用户每轮选择，节点按需引用。** 在应用编排页增加「调用参数」入口，与开始节点共用 `START.data.variables`。流程发布时一起发布参数。用户打开应用后，输入框按当前可用配置渲染。提交时，后端按实际执行版本校验，将生效值交给 START。

以文生视频为例，下表的模型和选项仅用于说明设计。

| 操作位置 | 编排者或用户看到的内容 | 系统行为 |
| --- | --- | --- |
| 应用编排 → 调用参数 | 添加「时长」，可选 5、8、10 秒，默认 5 秒 | START 出现数值变量 `duration` |
| 应用编排 → 调用参数 | 开放「视频模型」，候选为「标准」「高清」，默认「标准」 | START 出现模型变量 `videoModel`，类别为 VIDEO |
| 视频生成节点 | 模型来源选择「开始节点 → 视频模型」，时长引用「开始节点 → 时长」 | 视频生成用用户选择的模型，意图识别仍用固定 LLM |
| 用户输入框 | 选择「高清」「8 秒」并发送 | 本轮 `videoModel = "quality"`、`duration = 8`，视频节点使用授权模型 |
| 继续对话 | 改为「标准」「5 秒」 | 上一轮参数、标签和执行记录保持不变 |

```mermaid
flowchart LR
    A[应用调用参数] <-->|共用字段| B[START 草稿]
    B -->|校验并发布| C[应用绑定的快照]
    C -->|公开字段| D[输入框]
    D -->|本轮选择| E[校验并补默认值]
    C -->|约束及模型映射| E
    E --> F[START 输出]
    F -->|普通值| G[条件、提示词、工具参数]
    F -->|模型选项键| H[已绑定的模型节点]
```

首期覆盖有 START 的 Workflow 和 Chatflow。独立 Agent 应用可沿用同一套用户端协议，后续评估已有 `AppModelConfigEntity.userInputFormJson` 及应用版本快照。工作流内的 AGENT 节点也有独立的模型解析路径，需单独适配。

## 2. 现有能力与改造点

| 链路 | 当前代码与影响 |
| --- | --- |
| 草稿和发布 | [WorkflowDraftCoordinator](../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/service/WorkflowDraftCoordinator.java) 保存 `graphOnly`。[WorkflowEntityFactory](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/service/WorkflowEntityFactory.java) 根据图提取输入定义，发布时复制快照。把配置存在 START 内就能复用版本管理，首期无需加表。 |
| 变量编辑 | [StartNodeCard](../frontend/vue-agentstart/src/agent-flow/workflow/nodeCard/StartNodeCard.vue) 已维护输入变量。[VariableModal](../frontend/vue-agentstart/src/agent-flow/components/stubs/VariableModal.vue) 只回写基础字段，默认值按文本编辑。需保留扩展属性、按真实类型编辑默认值。 |
| 输入框 | [BusinessComposer](../frontend/react-antdx-chat/packages/chat/src/BusinessComposer.tsx) 已有工具栏、校验和提交扩展。[MessageData](../frontend/react-antdx-chat/packages/sdk/src/submission.ts) 已区分参数值与显示标签。 |
| 前端硬编码 | [工作室设置](../frontend/react-antdx-chat/modules/studio/src/model.ts) 把非 10 秒的值转为 5 秒，[工具栏](../frontend/react-antdx-chat/modules/studio/src/CreationToolbar.tsx) 重复转换，[发送逻辑](../frontend/react-antdx-chat/modules/studio/src/conversation.ts) 还可能用旧快照覆盖选择。需要一起改默认值、校验、组包和回显。 |
| 运行输入 | [WorkflowChatContext](../agentstart-access/agentstart-completion/src/main/java/io/aigoodle/completion/service/WorkflowChatContext.java) 解包 `data`。[StartNodeExecutor](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/node/builtin/StartNodeExecutor.java) 已将 `parameters` 中与声明同名的值提升为 START 输出，同名顶层值优先。还需统一校验和默认值处理。 |
| 模型执行 | [NodeModelResolver](../agentstart-engine/agentstart-workflow/src/main/java/io/aigoodle/workflow/node/builtin/NodeModelResolver.java) 解析静态模型。[数字人模型接口](../agentstart-access/agentstart-completion/src/main/java/io/aigoodle/completion/controller/DigitalHumanModelController.java) 已能按发布图提供候选项。数字人的 `videoModelId` 只在特定配音路径生效，普通视频需要接通连接器的模型输入。 |

## 3. 后台配置和 START 共用字段

在编排页「调试」「发布」附近增加「调用参数」。抽屉左侧列出字段、类型、默认值、引用节点数，右侧预览输入框。支持添加变量、开放已有 START 变量、调整顺序、查看引用。

- **基础设置**包括变量名、显示名、说明、类型、必填、默认值和约束。首期支持文本、数字、开关、单选和模型选择。单选的显示文案与提交值分开，数值型单选提交数字。
- **展示设置**包括是否开放、放在输入框底部或「更多参数」、排序。旧变量默认不公开。附件、首帧、配音和技能等继续使用专用控件。
- **模型设置**复用后台模型选择器。编排者先限定模型类别，再勾选允许的模型，填写显示名并选择默认项。可选模型字段必须有有效默认项，必选字段允许不设默认项。
- **同步规则**让两处编辑直接修改同一份画布状态。取消公开时保留变量和引用，检查内部输入来源。删除或改名前列出影响节点，更新结构化引用，自由文本和代码中的引用提示核对。失效的模型绑定阻止发布。已对外使用的变量名按接口字段管理。

### 建议存储

下例是 START 的 `data` 片段。`invocation.version` 表示启用新协议。`variables` 定义字段，`invocation.modelPolicies` 按稳定字段 ID 保存内部模型映射。模型引用为占位示例。

```json
{
  "variables": [
    {
      "id": "v_duration", "name": "duration", "label": "时长",
      "type": "number", "required": false, "defaultValue": 5,
      "options": [
        { "label": "5 秒", "value": 5 },
        { "label": "8 秒", "value": 8 },
        { "label": "10 秒", "value": 10 }
      ],
      "ui": { "exposed": true, "control": "select", "placement": "toolbar", "order": 20 }
    },
    {
      "id": "v_video", "name": "videoModel", "label": "视频模型",
      "type": "string", "required": false, "defaultValue": "standard",
      "modelType": "VIDEO",
      "ui": { "exposed": true, "control": "model", "placement": "toolbar", "order": 10 }
    }
  ],
  "invocation": {
    "version": 1,
    "modelPolicies": {
      "v_video": [
        { "key": "standard", "label": "标准", "ref": { "modelId": "example-video-a" } },
        { "key": "quality", "label": "高清", "ref": { "modelId": "example-video-b" } }
      ]
    }
  }
}
```

`type` 表示真实值类型，`ui.control` 决定呈现方式。模型变量存选项键，用 `modelType` 标识语义。具体模型引用仅供有权限的编排者和后端使用。字段 ID 在重命名后保持稳定。

新公开字段名必须唯一，避开系统变量、触发器字段、消息封装名和内部前缀，如 `query`、`tenant_id`、`parameters`、`attachments`、`_memory_*`。原有 `query` 继续由主输入区提供。历史图中 `variables` 与 `output` 可能出现同名项，编辑器按真实 START 节点类型识别并合并同名定义，避免旧输出遮蔽新字段。

## 4. 打开应用时预取，发送时提交值

### 建议接口

在 `/agent-start` 下增加只读接口，沿用对应聊天入口的身份、应用授权和版本解析。

| 场景 | 建议 GET 路径 | 定义来源 |
| --- | --- | --- |
| 工作台、创作模块 | `/internal/apps/by-code/{appCode}/invocation-config` | 应用当前绑定的发布快照 |
| 按 ID 嵌入 | `/internal/apps/{appId}/invocation-config` | 同上 |
| Chatflow 调试 | `/console/apps/{appId}/debug/invocation-config` | 通过调试权限校验的草稿或指定版本 |
| 外部客户端需要动态表单时 | `/v1/invocation-config` | 由已有 API Key 确定应用，只读发布版 |

前端配置请求和发送请求共用目标解析逻辑。确定应用后并行加载配置与会话，切换应用时取消旧请求。`businessId` 仅用于消息展示和业务适配。文生视频与图生视频共用 `text2video`，同一应用在首页和续聊的业务标识还可能不同。

多入口应用在读取时传 `?entry=text-to-video`，发送时使用相同的 `data.entry`，省略时两端均走默认入口。该键为协议保留字段。图生视频可隐藏画幅并要求首帧，文生视频允许选择画幅。服务端结合实际输入和流程能力复核，场景提示不能扩大权限。

建议返回的 `ApiResponse.data` 如下，示例省略说明和排序。

```json
{
  "mode": "configured", "schemaVersion": 1, "revision": "example-rev-7",
  "fields": [
    {
      "name": "videoModel", "label": "视频模型", "type": "string",
      "control": "model", "modelType": "VIDEO", "placement": "toolbar",
      "required": false, "defaultValue": "standard",
      "options": [{"value": "standard", "label": "标准"}, {"value": "quality", "label": "高清"}]
    },
    {
      "name": "duration", "label": "时长", "type": "number",
      "control": "select", "placement": "toolbar", "required": false, "defaultValue": 5,
      "options": [{"value": 5, "label": "5 秒"}, {"value": 8, "label": "8 秒"}, {"value": 10, "label": "10 秒"}]
    }
  ]
}
```

- `mode=legacy` 表示未启用新配置，继续使用原有控件。`mode=configured` 且字段为空表示主动关闭可选项。配置加载失败保留输入并显示重试，避免误用旧控件。
- `schemaVersion` 表示协议格式。`revision` 由实际发布快照或草稿内容、入口和有效选项生成。按租户、身份、应用、场景和调试版本隔离缓存，调试保存后失效，正式版可用 ETag 复验。
- 只返回公开字段、选项、标签和必要约束。现有 [工作流选择接口](../agentstart-access/agentstart-web/src/main/java/io/aigoodle/web/controller/AppController.java) 直接读取 `output.inputs`，定时任务还会消费这些定义。给该接口保留必要的输入描述，避免带出映射、内部规则和凭证。

### 发送示例

沿用现有聊天接口，保留顶层兼容字段 `model`。用户选择放在 `data.parameters`，新增 `data.configRevision` 仅检测配置过期，不允许用它指定执行版本。

```json
{
  "model": "spring-agent",
  "stream": true,
  "messages": [{ "role": "user", "content": "拍一段海浪冲上沙滩的慢镜头" }],
  "data": {
    "version": 1, "businessId": "studio-video", "entry": "text-to-video",
    "configRevision": "example-rev-7",
    "parameters": { "videoModel": "quality", "duration": 8 },
    "skills": [], "tools": [], "attachments": []
  }
}
```

新建任务、完整编辑器和续聊共用字段渲染与提交逻辑。用户本轮选择优先于仍合法的会话值，其次取配置默认值。用同一份生效参数生成请求、提示词、任务卡和历史。业务适配器只额外提交约定的累积提示词、生成模式和素材引用，避免把历史结果、样片或整个编辑器状态展开到参数里。

## 5. 下游节点如何指定模型

模型选择区增加「固定模型 / 引用开始节点」两种来源。后一种只列出类型兼容的 START 模型变量。示例中的 `start` 是实际节点 ID，若画布的开始节点 ID 为 `1`，选择器应保存 `["1","videoModel"]`。

| 节点 | 建议的节点配置 | 执行方式 |
| --- | --- | --- |
| 意图识别 LLM | 现有 `model`，不设置 `modelSelector` | 继续使用固定模型 |
| 文案生成 LLM | `modelSelector: ["start","writerModel"]` | 引用另行定义的 LLM 模型变量，流式、阻塞、结构化输出共用解析结果 |
| 视频生成或 `media.video/generate` | `modelSelector: ["start","videoModel"]` | 把本轮授权模型写入执行参数 `inputs.model`，复用视频插件 |
| 普通时长参数 | 专用视频节点填 `data.parameters.duration`，通用连接器填 `data.inputs.parameters.duration` | 两处均可用完整变量引用 `{{#start.duration#}}` 传递数字 8，进入连接器前复核取值范围 |

**固定模式沿用原行为。** 动态模式关闭模型选择器的默认回填，只保留一条有效模型来源。前端提交的选项键仅在该字段所属的发布策略中有效。后端按已校验的选择和原始策略定位模型，不把任意模板字符串、请求里的供应商、模型 ID 或凭证当作模型配置。运行时只修改本次执行参数，避免并发用户相互影响。

- **发布校验**在 `GraphValidator` 和 `AppPublicationCheck` 分别检查字段结构与模型资源。引用必须指向真实 START、已声明的模型变量且类型匹配。模型字段没有消费者时提示并阻止无效开放。新选择器需覆盖原本只认可固定模型的 VIDEO_GENERATION 校验。
- **候选过滤**取应用允许清单、当前授权、已启用模型和所绑定节点能力的交集。首期同一变量绑定多个节点时取共同支持范围。模型仅支持一种视频操作时可拆分变量或绑定对应分支。时长、画幅等约束优先取共同范围，后续再支持按模型联动。没有可用项时明确提示，不自动切换供应商。
- **模型调用**让 `NodeModelResolver` 使用实际选中模型构建客户端和兼容的推理参数，处理结构化输出和视觉输入限制。`VideoGenerationNodeExecutor` 最终走 `ConnectorNodeExecutor`，两种入口共用执行前的模型绑定。内部运行记录保存节点实际模型和选择来源，用户侧只保留公开标签。
- **数字人兼容**保留旧流程的 `inputs.parameters.videoModelId`。新动态模型绑定与该字段互斥，发布和运行时都要检查，避免配音分支在 [VideoTaskService](../agentstart-integrations/agentstart-plugins/agentstart-plugin-video/src/main/java/io/aigoodle/plugin/video/VideoTaskService.java) 内覆盖已校验的 `inputs.model`。
- **共享应用**按执行器实际使用的资源权限预取和复核。当前 LLM 使用 `resourceTenant`，连接器执行上下文使用执行租户。跨租户媒体授权无法确认时关闭该候选，不能直接拿应用所属租户的模型 ID 到调用租户执行。预取只读，不创建模型记录、不调用推理服务。

## 6. 校验、版本与历史

1. **调试和正式运行分开。** Workflow 直接调试使用当前画布图。Chatflow 的 iframe 使用已保存的调试版本，打开前确认草稿已同步。公开参数由输入框填写，宿主保留其他调试变量，消除同名双写。保存草稿不改变正式控件，发布、回退时参数和流程一起切换。
2. **执行前只解析一次。** 在进入引擎和发送首个工作流事件前，锁定授权的实际快照并校验。聊天、直跑、调试、定时和渠道入口共用一套校验逻辑。直跑现有顶层输入由适配层转成统一形式。新协议同名字段在多处传入且值冲突时拒绝。系统字段由后端注入，未声明的用户参数不进入变量池，内部上下文与约定业务字段独立处理。
3. **校验后再进 START。** 只给缺失值补默认值，保留 `false` 和 `0`。校验必填、类型、范围、枚举、模型状态和实际节点能力。规范化后的 `parameters` 与 START 别名必须一致。API 调用方未带版本时也要按当前快照校验。旧版未启用的流程沿用原输入规则。
4. **可恢复错误要指向具体字段。** 建议用 `config_changed` 表示版本过期，刷新后保留合法选择，请用户确认再提交。`invalid_parameter` 返回字段和原因，`model_unavailable` 提示重新选择。拒绝后不创建模型任务，不自动重发。
5. **历史、重试和恢复分开。** 历史保存生效值、当时标签和配置版本，扩展 SDK 及 [MemoryManager](../agentstart-context/agentstart-memory/src/main/java/io/aigoodle/memory/MemoryManager.java) 的字段清单。主动重试从原消息取值并按新版本复核。等待任务恢复沿用原执行快照和已选模型，已提交任务只跟踪原任务。若后续新调用所需模型已停用，明确失败，不静默换模。

## 7. 实施顺序与验收

| 阶段 | 交付 | 验收重点 |
| --- | --- | --- |
| 一 · 跑通普通参数 | 统一 START 定义、配置读取、服务端校验、Vue 编辑和预览、React 动态控件。用 `text2video` 的时长试点 | 后台增加 8 秒并发布，无需改前端。新建、编辑器、续聊、实际连接器入参和历史都保持数字 8。草稿未发布时只有调试看得到 |
| 二 · 跑通选模 | 接 LLM 及视频生成连接器。更新编译校验、节点选择器、调试和 [MCP 编排示例](../tools/workflow-mcp/src/contract.mjs) | 用两个测试模型验证同一流程不同用户选择互不影响。只有绑定节点改变。禁用或伪造选项时，模型调用次数为零 |
| 三 · 迁移更多应用 | 逐个接入图片、数字人和普通 Agent。迁移已有深度思考等开关，保留各业务的素材能力 | 旧版发布快照仍可用。跨应用切换、权限变更、历史重试、暂停恢复、回退发布均有回归用例 |

**建议先用一个可复现的场景验收前两阶段。** 在测试草稿开放 8 秒和两个模型选项，保留固定的意图识别节点。通过测试替身分别记录 LLM 和视频连接器收到的参数，验证切换模型、修改时长、移除候选和旧配置提交。现有 [视频流程说明](video-chat-workflow.md) 记载的本机版本使用单一视频模型，不能据此假设线上已有两个可切换模型。正式应用逐个启用，必要时切回上一发布快照。
