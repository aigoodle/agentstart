# 应用调用参数使用与验收

2026-12-16 · 协议版本 1

应用可以为输入框开放文本、数字、开关、单选和模型选择。Workflow 和 Chatflow 共用 START 的变量，独立 Agent 使用应用表单。既有应用按原方式运行，升级无需修改数据库结构。

## 用视频应用试用

1. 在应用编排页打开「调用参数」，打开「启用调用参数」。选择已有的开始节点变量，或添加新变量，打开「开放给用户」。
2. 新增 `duration`，显示名填「时长」，控件选「单选」，提交值类型选「数字」。例如把「5 秒」和「8 秒」分别配成数字 `5` 和 `8`，默认值填 `5`。从右侧预览输入框。常用项放在输入框底部，其他项放在「更多参数」。
3. 新增 `videoModel`，选择模型控件和 VIDEO 类别。为候选设置稳定的选项键、用户可见名称和后台已启用的模型。示例键为 `standard` 和 `quality`。两个候选都需要支持实际操作和全部时长选项。可选模型需要有效默认项，必选模型可以让用户主动选。
4. 点击「应用到画布」。在视频生成节点的「模型来源」选择开始节点的 `videoModel`。将时长参数引用到 `duration`。保留意图识别节点的固定模型。普通变量也能用于提示词、条件分支和工具输入。
5. 先调试。Workflow 使用当前画布，Chatflow 保存草稿后再加载调试对话。确认视频节点收到的时长为数字，以及只有绑定节点采用本轮选择。保存草稿不会切换正式应用。
6. 发布后重新打开应用，选择「高清」和「8 秒」发送。后续修改选项只需重新发布配置。需要回退时恢复上一份发布快照，再按现有应用发布流程生效。

### 节点绑定

| 使用位置 | 写入字段 | 示例 |
| --- | --- | --- |
| LLM、内联 AGENT | `data.modelSelector` | `["begin","writerModel"]`，要求 LLM |
| VIDEO_GENERATION | `data.modelSelector` 和 `data.parameters.duration` | `["begin","videoModel"]` 和 `"{{#begin.duration#}}"` |
| 插件连接器 media.video/generate | `data.modelSelector` 和 `data.inputs.parameters.duration` | 同上，执行时服务端写入 `inputs.model` |
| 插件连接器 media.image/generate | `data.modelSelector` | `["begin","imageModel"]`，要求 IMAGE |
| 独立 Agent | 应用设计器「调用参数」 | 最多一个 LLM 变量。普通字段在指令中按 `{{tone}}` 引用，单次替换 |

把示例中的 `begin` 换成真实 START ID。参数要保留数字、布尔等类型时使用完整变量引用。固定模型、密钥选择器、数字人旧字段 `videoModelId` 与动态模型互斥。模型字段至少绑定一个兼容节点。已发布 Agent 引用、A2A 和路由节点各自管理模型，不接受上级流程覆盖模型。

### 上线注意事项

- 先升级后端和前端，再逐个应用启用。未开启时返回 `legacy`。开启后未公开任何字段时返回 `configured` 和空数组，输入框隐藏通用可选项。专用素材、配音和首帧控件仍由相应模块处理。短剧使用独立流程。
- START 的 `ui.exposed` 控制输入框展示。未公开的已声明变量仍可供原有调用方传值。身份、权限或密钥应从服务端获取。新增必填项前检查渠道、定时任务和 API 调用方是否能提供，必要时配置默认值或更新定时任务入参。
- 改名会影响外部调用方。编辑器同步结构化引用和可以识别的插值，按提示核对自由文本与脚本。模型策略以稳定字段 ID 关联。避免复用选项键表达不同的业务含义。
- 共享工作流的 LLM 按资源租户复核。跨租户媒体候选不开放，独立 Agent 仅支持同租户。模型停用后刷新候选，未选择新的可用项前不会自动换模。
- 发布前检查各模型和连接器是否已配置凭证并启用。预取只读取本地配置和能力信息。供应商实时可用性、账户额度和最终生成质量需要在目标环境另行验证。

## 客户端协议

在 `/agent-start` 下按实际聊天目标取配置。所有接口使用对应聊天入口的鉴权，响应为 `ApiResponse.data`，禁用共享缓存。

| GET 路径 | 取值范围 |
| --- | --- |
| `/internal/apps/by-code/{appCode}/invocation-config` | 应用编码对应的正式版 |
| `/internal/apps/{appId}/invocation-config` | 应用 ID 对应的正式版 |
| `/console/apps/{appId}/debug/invocation-config` | 有调试权限的草稿。工作流可附带 `workflow_id` 指向同应用版本 |
| `/v1/invocation-config` | API Key 对应的已发布且启用 API 的应用 |

外部调用可以先用同一把应用密钥请求 `GET /agent-start/v1/models`，再把返回的 `data[0].id` 放入 `POST /agent-start/v1/chat/completions` 的 `model`。它标识获授权的应用。流程中的具体模型仍由编排和公开的模型选项控制。`spring-agent` 是兼容别名。常规聊天参数、流式结束标记、消息角色和错误处理见[外部聊天契约](chat-otlp-delivery.md#外部聊天契约)。

返回 `mode=configured` 时读取 `schemaVersion`、`revision`、`fields`。字段只含公开描述、控件、顺序、类型、默认值和约束。模型选项只含键值和标签。GET 的 `entry` 与 POST 的 `data.entry` 保持一致，也可同时省略。工作室使用 `text-to-image`、`text-to-video` 和 `image-to-video`。图生视频要求携带已就绪的首帧图片引用，并过滤不支持图生视频的候选。各入口共用该应用公开字段。

以下是向原聊天接口发送的请求示例。将 `configRevision` 替换为 GET 返回的 `revision`，选项值也应来自该次返回。

```json
{
  "model": "spring-agent",
  "stream": true,
  "messages": [{"role": "user", "content": "拍一段海浪冲上沙滩的慢镜头"}],
  "data": {
    "version": 1,
    "businessId": "studio-video",
    "entry": "text-to-video",
    "configRevision": "<revision>",
    "parameters": {"duration": 8, "videoModel": "quality"}
  }
}
```

服务端解析当前快照后校验输入，保留 `0` 和 `false`，只给缺失字段补默认值。直跑接口可以用顶层同名字段，多处传值冲突时拒绝。模型映射只应用到本次执行图。等待恢复沿用原任务快照，主动重试按当前配置复核。

| HTTP 状态和错误码 | 客户端处理 |
| --- | --- |
| 400 `invalid_parameter` | 按错误提示更正字段值、类型、范围或素材 |
| 400 `invalid_invocation_config` | 编排者检查字段定义和绑定冲突 |
| 403 `app_unavailable` | 检查应用发布与停用状态 |
| 409 `config_changed` | 刷新配置，保留仍合法的选择，请用户确认后再发送 |
| 409 `model_unavailable` | 检查候选与模型状态，重新选择。禁止自动重发 |

## 验收依据

本地验收共通过 882 项。后端为本次改造相关模块的定向回归。未操作现有业务应用或向真实供应商发送生成请求。

| 范围 | 通过 | 附加检查 |
| --- | ---: | --- |
| Java 后端 | 226 | 52 组，包括 4 项完整的应用与 HTTP 集成场景 |
| Vue 管理端 | 380 | 91 个测试文件、类型检查、生产构建 |
| React 使用端 | 266 | 35 个测试文件、类型检查、模块依赖检查、生产构建 |
| 工作流 MCP | 10 | 含客户端与本机模拟后端通信 |

Chromium 验收覆盖桌面及移动端。模拟接口记录了 10 次提交，检查了首页切换到完整编辑器、模型与时长选择、续聊、重试沿用原消息的 8 秒、配置过期后重新确认、加载失败时禁止发送并保留输入。

- [服务端 HTTP 集成用例](../agentstart-server/src/test/java/io/aigoodle/server/InvocationHttpIntegrationTest.java) 运行真实 Spring 应用、H2 持久化、发布、模型目录、参数校验和工作流引擎。替换外部模型、连接器副作用和独立 Agent 最终推理调用。覆盖 8 秒与默认 5 秒、固定节点隔离、草稿与正式版、配置过期、模型停用、伪造选项、首帧、暂停恢复、旧版回退、空表单及 API Key。
- [工作流协议测试](../agentstart-engine/agentstart-workflow/src/test/java/io/aigoodle/workflow/invocation/InvocationContractTest.java) 覆盖绑定类型、值冲突、默认值、公开投影与运行图隔离。
- [Vue 编辑器测试](../frontend/vue-agentstart/src/agent-flow/workflow/InvocationSettings.test.ts) 和 [React 客户端测试](../frontend/react-antdx-chat/scripts/invocation.test.mjs) 覆盖保存、改名、参数类型、地址解析、历史标签、失效刷新。浏览器验收采用本地构建与模拟接口。
- [完整设计](application-invocation-design.md) 和 [MCP 编排示例](../tools/workflow-mcp/src/contract.mjs) 给出了 START 字段和模型策略结构。
