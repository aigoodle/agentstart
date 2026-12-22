# 视频生成插件

`media.video/generate` 通过插件目录声明 CONNECTOR 工作流节点，与图片生成共用模型选择器、提示词编辑器和只读“输出变量”组件。插件能力全租户可用，模型、凭证、默认配置及视频任务按租户隔离。

## 使用

1. 构建并重启 `agentstart-server`，更新前端包。节点面板重新打开后从插件目录读取“视频生成”。已有 VIDEO_GENERATION 节点仍可编辑和执行。
2. 在模型管理中配置 Qwen 凭证，启用 VIDEO 类型的 `wan2.6-t2v`（或已适配的 `wan2.6-t2v-us`）。API Key、模型和服务地址应属于同一地域。聊天用的 `/compatible-mode/v1` 地址会自动转换为原生 `/api/v1` 地址。
3. 可在插件管理中选择默认视频模型，也可在节点中选择模型覆盖默认值。节点只展示 VIDEO 模型。
4. 提示词使用统一 PromptEditor，点击“+变量”插入上游变量。运行时先读取所选模型的配置，再合并节点的 `parameters`，最后按模型支持的参数校验。
5. Wan 支持文生视频与首帧图生视频，提示词最多 1500 字符。`wan2.6-t2v` 时长支持 2–15 秒；尺寸采用明确的 `宽*高` 枚举。不要将生图的 2K/4K 直接当作视频尺寸。

## 单段数字人口播

### AI 智能配音

选择支持首帧与原生语音的模型。使用 `videoModelId` 引用工作流输入可允许用户在当前租户的模型中切换，省略时沿用节点配置。可用模式和时长由 `VideoModel.digitalHuman()` 声明。适配器负责将输入转换为[万相](https://help.aliyun.com/zh/model-studio/image-to-video-guide)或[火山方舟](https://api.volcengine.com/api-docs/view?action=CreateContentsGenerationsTasks&serviceCode=ark&version=2024-01-01)的请求。不同供应商共用节点时，请避免填写某一家专属的参数。

Seedance 支持 1.5 Pro、2.0 和 2.0 Fast。若方舟接入点使用 `ep-…` 形式的名称，请先核对实际版本，在模型端点属性中配置 `seedanceProfile`，例如 `doubao-seedance-1-5-pro`。未识别版本的接入点不会自动开放口播。

把声音风格、表情、重音和停顿放在节点提示词，插件会在末尾追加引号转义后的台词。此模式不调用 TTS，也不接受 `narration` 或 `audio_url`。人物图片的所有权、格式和大小限制与指定音色相同。

```json
{
  "img_url": { "artifactId": "{{#start.portraitId#}}" },
  "videoModelId": "{{#start.videoModelId#}}",
  "nativeSpeech": { "text": "{{#start.query#}}" },
  "watermark": true
}
```

`nativeSpeech.targetSeconds` 省略或填 0 时，按每秒约 4 个字符加半秒余量估算视频时长，时长范围与字数上限由所选模型决定。12 秒上限对应 46 个字符，15 秒对应 58 个字符。聊天可传入模型建议的总秒数，局部重拍使用替换区间时长，按最近整数秒提交。插件按适配器配置时长、音频开关和首帧参数。需核对实际读音、台词和字幕。

### 指定音色

选择支持外部音轨的模型和已适配的语音模型，例如 `wan2.6-i2v` 与 `qwen3-tts-flash`。不兼容时会在合成前拒绝提交。节点的 `model.modelId` 选视频模型，`parameters.narration.modelId` 填语音合成模型 ID。可参考[数字人流程](../../../docs/digital-human-workflow.json)配置输入。

```json
{
  "img_url": { "artifactId": "{{#start.portraitId#}}" },
  "narration": {
    "modelId": "<已配置的 TTS 模型 ID>",
    "text": "{{#start.query#}}",
    "voice": "Cherry",
    "rate": 1
  },
  "watermark": true
}
```

- 人物图片必须是当前用户有权读取、已就绪且不超过 5 MiB 的 JPEG、PNG 或 WebP 成果。服务端从存储中读取，提交视频任务时才将首帧编码为 data URL。请确保图片的宽和高分别在 240～8000 像素之间，并避免透明通道。
- 单段文案最多 200 字符，实际时长以合成结果为准。支持 [Qwen3-TTS-Flash 非实时合成的 48 款音色](https://help.aliyun.com/zh/model-studio/qwen-tts-voice-list)，省略 `voice` 时默认 `Cherry`。使用原始音色 ID，保留大小写和空格，例如 `Kiki`、`Neil`、`Eldric Sage`。常速 `rate` 填 1 或省略。编辑器中的本机试听设置不影响成片。
- 语音和视频共用一次持久化提交预约。语音合成后，服务端通过 HTTPS 读取百炼 `dashscope-result-*.oss-*.aliyuncs.com` 的临时 WAV 并按采样帧数计算时长。实测时长须符合模型限制，当前组合为 3～15 秒，视频时长向上取整。过短、过长或校验失败均终止流程，此时可能已产生语音费用。流程不能直接传入 `audio_url`。
- 视频模型根据首帧、提示词和音频生成画面，口型效果取决于生成模型。字幕需由播放器或后续处理叠加。

接口参考 [Qwen-TTS](https://help.aliyun.com/zh/model-studio/qwen-tts-api)、[万相首帧图生视频](https://help.aliyun.com/zh/model-studio/legacy-image-to-video-api-reference/)。

## 工作流内剪辑

同步动作 `media.compose/compose` 接收 `mode`、`baseId`、可选 `insertId` 和以秒为单位的 `start`、`end`。所有文件均为当前租户和用户已归档的成果，原始文件保持不变。成功后按视频生成的相同契约返回 `text` 和 `files`。运行时从 `DIGITAL_HUMAN_FFMPEG`、`.local/bin/ffmpeg`、`agentstart-server/.local/bin/ffmpeg` 或 PATH 选择支持 H.264 和 AAC 编码的 FFmpeg。

| mode | 操作 | insertId |
| --- | --- | --- |
| SHOWCASE | 全程在画面下方叠加商品，保留主讲人声音 | 图片或视频 |
| OVERLAY | 仅在指定区间叠加，保留原声 | 图片或视频 |
| REPLACE | 将插入视频适配到目标区间并替换音画 | 视频 |
| TRIM | 只保留指定区间 | 无 |
| CUT | 删除指定区间 | 无 |

原片和插入视频支持 MP4、WebM、MOV，最大 100 MiB、120 秒。替换时长比需在 0.5 到 2 倍之间，无声素材补静音。短商品视频结束后保持最后一帧。图片最大 20 MiB。剪辑由设计器中可见的连接器节点执行，客户端只发起应用调用。

## 执行与输出

提交前持久化唯一执行标识，提交后保存供应商 task_id；后续仅查询同一任务，不重复提交生成。原始模型端点和凭证加密保存，用于重启后的任务恢复。明确拒绝的请求保存为 FAILED；响应不确定的提交保存为 UNKNOWN，禁止自动重新生成。Wan 不提供任务取消接口，取消流程不会虚报云端任务已停止。

工作流生成期间进入等待状态，完成后通过 `{{#视频节点ID.result.success#}}` 读取状态，`{{#视频节点ID.result.data.text#}}` 获取说明，`{{#视频节点ID.result.data.files#}}` 获取已存储视频。

插件中心的“试运行”会自动查询异步结果。查询网络异常仅重试查询，不重新提交生成；关闭面板停止前端查询，后台任务继续。管理查询接口校验当前租户、当前用户与原执行任务的归属。

## 后端心跳与流式进度

供应商任务只由视频后台恢复任务查询（默认每 5 秒扫描），连接器的 query 读取本地持久化状态。工作流节点进入持久化 WAITING，按约 2 秒的唤醒间隔检查同一任务，成功后恢复下游；失败或超时结束本次运行。等待期间不占用工作流执行租约，不重复提交生成请求。

WORKFLOW 和 CHATFLOW App 的流式请求、编排调试 SSE 都会保持订阅，每秒读取本地快照，发送 `node_progress`（`run_id`、`node_id`、`task_id`、`status`、`message`、`updated_at`、`poll_attempts`）。状态包括提交中、排队和生成中；供应商未返回百分比时不虚构百分比。最终按正常 `node_finished` / `workflow_finished` 和答案事件返回输出变量。

关闭前端只结束状态订阅，后台任务和工作流恢复继续运行。`GET /workflow-runs/{runId}/stream` 可重新订阅当前租户、原执行用户的已有运行；该接口只读取快照，不会重新生成。重连可以获取已完成节点和最终结果，同进程在线订阅还会继续接收后续节点的文本分片。历史运行状态随后台恢复更新，不依赖页面在线。

## 验证

包含 Wan 与 Seedance 原生 HTTP 请求/响应契约、H2 持久化任务生命周期、服务重建后恢复同一任务、默认模型及参数、跨租户/用户隔离、失败分类、工作流等待和最终输出，以及节点表单和管理试运行轮询测试。测试使用本地 HTTP 服务，未调用真实付费云端生成。

协议依据：[Wan 文生视频官方 API](https://www.alibabacloud.com/help/en/model-studio/legacy-wan-text-to-video-api-reference)。

## 成果文件输出协议

流程、Agent 和管理 API 通过统一插件执行入口调用；供应商结果只在内部处理。执行入口持久化生成回执并等待文件 READY 后，才输出 `files` 和规范的媒体字段。每个文件包含 `artifactId`、`kind` 和 `url`，浏览器可用成果 ID 解析受控预览和下载地址。存储等待期间返回 STORING 任务，由原执行恢复，不重新生成。禁止把内部模型 SPI 返回值直接作为前端响应。

完整协议与验收见 `agentstart-context/agentstart-artifact/README.md`。


## 多轮 Chat、图生视频与进度接入

完整链路、模型参数区别、首帧来源和部署验证见 [视频 Chat 工作流](../../../docs/video-chat-workflow.md)。
