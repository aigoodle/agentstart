# 视频生成插件

`media.video/generate` 通过插件目录声明 CONNECTOR 工作流节点，与图片生成共用模型选择器、提示词编辑器和只读“输出变量”组件。插件能力全租户可用，模型、凭证、默认配置及视频任务按租户隔离。

## 使用

1. 构建并重启 `agentstart-server`，更新前端包。节点面板重新打开后从插件目录读取“视频生成”。已有 VIDEO_GENERATION 节点仍可编辑和执行。
2. 在模型管理中配置 Qwen 凭证，启用 VIDEO 类型的 `wan2.6-t2v`（或已适配的 `wan2.6-t2v-us`）。API Key、模型和服务地址应属于同一地域。聊天用的 `/compatible-mode/v1` 地址会自动转换为原生 `/api/v1` 地址。
3. 可在插件管理中选择默认视频模型，也可在节点中选择模型覆盖默认值。节点只展示 VIDEO 模型。
4. 提示词使用统一 PromptEditor，点击“+变量”插入上游变量。生成参数不显示原始 JSON 输入框；运行时读取所选模型已配置的参数，未配置的参数由供应商使用默认值。已保存工作流的 parameters 对象保留兼容，仍按实际模型参数 schema 校验。
5. Wan 当前适配为文生视频，提示词最多 1500 字符。`wan2.6-t2v` 时长支持 2–15 秒；尺寸采用明确的 `宽*高` 枚举。不要将生图的 2K/4K 直接当作视频尺寸。

## 执行与输出

提交前持久化唯一执行标识，提交后保存供应商 task_id；后续仅查询同一任务，不重复提交生成。原始模型端点和凭证加密保存，用于重启后的任务恢复。明确拒绝的请求保存为 FAILED；响应不确定的提交保存为 UNKNOWN，禁止自动重新生成。Wan 不提供任务取消接口，取消流程不会虚报云端任务已停止。

工作流生成期间进入等待状态，完成后输出：

- `{{#视频节点ID.result.success#}}`
- `{{#视频节点ID.result.data.taskId#}}`：平台任务编号
- `{{#视频节点ID.result.data.status#}}`：SUCCEEDED
- `{{#视频节点ID.result.data.videoUrl#}}`：视频地址
- `{{#视频节点ID.result.data.usage#}}`：供应商用量

插件中心的“试运行”会自动查询异步结果。查询网络异常仅重试查询，不重新提交生成；关闭面板停止前端查询，后台任务继续。管理查询接口校验当前租户、当前用户与原执行任务的归属。

## 后端心跳与流式进度

供应商任务只由视频后台恢复任务查询（默认每 5 秒扫描），连接器的 query 读取本地持久化状态。工作流节点进入持久化 WAITING，按约 2 秒的唤醒间隔检查同一任务，成功后恢复下游；失败或超时结束本次运行。等待期间不占用工作流执行租约，不重复提交生成请求。

WORKFLOW 和 CHATFLOW App 的流式请求、编排调试 SSE 都会保持订阅，每秒读取本地快照，发送 `node_progress`（`run_id`、`node_id`、`task_id`、`status`、`message`、`updated_at`、`poll_attempts`）。状态包括提交中、排队和生成中；供应商未返回百分比时不虚构百分比。最终按正常 `node_finished` / `workflow_finished` 和答案事件返回输出变量。

关闭前端只结束状态订阅，后台任务和工作流恢复继续运行。`GET /workflow-runs/{runId}/stream` 可重新订阅当前租户、原执行用户的已有运行；该接口只读取快照，不会重新生成。重连可以获取已完成节点和最终结果，同进程在线订阅还会继续接收后续节点的文本分片。历史运行状态随后台恢复更新，不依赖页面在线。

## 验证

包含 Wan 原生 HTTP 请求/响应契约、H2 持久化任务生命周期、服务重建后恢复同一任务、默认模型及参数、跨租户/用户隔离、失败分类、工作流等待和最终输出，以及节点表单和管理试运行轮询测试。测试使用本地 HTTP 服务，未调用真实付费云端生成。

协议依据：[Wan 文生视频官方 API](https://www.alibabacloud.com/help/en/model-studio/legacy-wan-text-to-video-api-reference)。

## 成果文件输出协议

流程、Agent 和管理 API 通过统一插件执行入口调用；供应商结果只在内部处理。执行入口持久化生成回执并等待文件 READY 后，才输出 `files` 和规范的媒体字段。每个文件包含 artifactId、filename、kind、mimeType、byteSize、status、url、previewUrl、downloadUrl；所有对外地址都是成果模块路径。存储等待期间返回 STORING 任务，由原执行恢复，不重新生成。禁止把内部模型 SPI 返回值直接作为前端响应。

完整协议与验收见 `agentstart-context/agentstart-artifact/README.md`。
