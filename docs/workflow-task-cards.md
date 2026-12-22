# 工作流创作任务卡

图片、视频和数字人共用现有的 `POST /agent-start/internal/apps/by-code/{appCode}/chat/completions`，请求设置 `stream: true`。一次提交保留一条 SSE，工作流继续管理节点依赖和视频服务的等待、恢复。浏览器不再为查询进度提交生成请求。媒体节点真正开始后才出卡，意图识别、补图提示和普通问答不会凭空创建任务。

## 在工作流中配置

在设计器打开媒体节点，展开「创作任务卡」。MCP 读取契约、目录、实际应用、资源和最新草稿，在 `node.data.taskCard` 修改同一份配置。保留原节点的接口、模型、输入、输出和连线。编译通过后携带原草稿的 `expectedGraphHash` 保存，发布后按编码调用使用新配置。

```json
{
  "enabled": true,
  "type": "image",
  "title": "商品宣传图",
  "showOnStart": true,
  "runningText": "正在生成商品图片",
  "resultSelector": ["result", "data"],
  "showOnSuccess": true
}
```

| 字段 | 行为 |
| --- | --- |
| enabled | 设为 false 关闭。未配置的 media.image/generate、media.video/generate、media.compose/compose 和 VIDEO_GENERATION 默认开启 |
| type | image、video、digital-human。视频参数含 narration 时默认识别为数字人 |
| title、runningText | 面向用户的静态文案。不要放入密钥、原始输入或模型配置 |
| showOnStart | false 表示首次显示推迟到节点结束 |
| showOnSuccess | false 表示成功后隐藏此卡，失败仍提示。适合只需展示最终成片的中间步骤 |
| resultSelector | 指向当前节点输出。媒体连接器默认读取 result.data，支持 result.data.files 等路径。只展示符合条件的已存储成果引用 |

卡片只描述当前节点。图生视频仍等待所需图片，多步数字人任务的口播、商品画面合成、片段替换分别有自己的状态。最终结果取工作流的 ANSWER 或 END，避免中间文件取代成片。

## 同一条 SSE 中的事件

```text
event: task_card
data: {"cardId":"card_example","node_id":"image","seq":1,"type":"image","title":"商品宣传图","status":"RUNNING","stage":"正在生成商品图片","parameters":{"size":"1024x1024"}}

event: task_status
data: {"cardId":"card_example","seq":2,"status":"SUCCEEDED","result":{"files":[{"artifactId":"123","kind":"image","url":"/agent-start/artifacts/123/content"}]}}
```

- `task_id` 属于 SSE 会话，`run_id` 属于工作流。卡片使用 `cardId` 区分同一轮内的不同节点与迭代项。重试和视频查询沿用原卡，`seq` 单调递增。丢弃重复、过期、终态之后和找不到原卡的更新。
- `RUNNING` 支持排队、生成、保存等实际阶段。通用任务卡的计时器显示本次等待时长。没有模型进度时不猜百分比。`SUCCEEDED`、`FAILED`、`CANCELLED` 为远端终态。后端可在失败时带 `error.message` 和 `error.retryable`，前端不会自动重提。
- 普通 `message` 继续传正文。`task_card` 和 `task_status` 不进入正文、模型上下文或复制文本。Dify 使用 `event` 和 `data` 包装同一事件。无需向模型提示词加入特殊标签。
- 直接创作与通用聊天共用 [SSE 解码](../frontend/react-antdx-chat/packages/client/src/application-stream.ts)、[任务状态合并](../frontend/react-antdx-chat/packages/sdk/src/task-cards.ts)，默认使用[通用任务卡](../frontend/react-antdx-chat/packages/chat/src/CreationTasks.tsx)。新增创作模块把运行时提供的 `onTaskEvent` 传给 `invokeApplication` 即可。
- 已有结果组件的模块可以用 `resultTaskType(pageId)` 声明接管的任务类型，并在收到 `task_card` 时调用 `onTaskEvent(event, preview)`。[创作工作室](../frontend/react-antdx-chat/modules/studio/src/ConversationResult.tsx)为图片、文生视频和图生视频显示本轮描述与参数，进度更新和最终结果共用一张卡。工作流返回最终文件后，图片加载完成或视频元数据就绪时才替换占位图。图生视频预览仅通过 `firstFrameId` 引用首帧，预览参数不包含附件、旧成果或节点输出。
- 工作台创作记录按轮保存卡片，切换菜单后原 SSE 继续。停止等待、断流或刷新会将未确认的卡片标记为本地中断。远端可能仍在生成，请先查看成果库或运行记录。刷新不会自动续接，也不会再次扣费提交。普通 Agent 聊天的服务端历史继续保存回答与文件，不保存卡片状态流。

## 验收

1. 在网络面板检查提交只有一次 chat/completions。媒体节点执行前出现 task_card，临时状态只更新该卡。代理应关闭 SSE 缓冲，长任务需足够的连接超时。
2. 切换至任务列表再返回原会话，确认卡片继续变化。生成成功后仅一份正式结果，编辑和下载仍可用。刷新后不重提。
3. 测试失败、取消、断流、乱序、并行分支与等待恢复。确认普通澄清无假卡片，失败不会展示样片。Java 用 WorkflowTaskCardTest、PluginTaskCheckpointTest 和 DifyEmitAdapterTest，前端运行 `node --test scripts/*.test.mjs`。
4. 按应用编码的工作流和聊天流使用以上协议。管理端单独的 run/stream 调试接口、人工审批提交后的独立恢复请求仍按原有接口工作。
