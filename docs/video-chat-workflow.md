# 视频生成应用：多轮编排与 Chat 接入

## 本机已发布版本

[文生视频](http://localhost:5073/chat/#/studio/video)和[图生视频](http://localhost:5073/chat/#/studio/image-video)共用 `text2video` 应用。2026-12-16 已发布版本 `2133074543499919362`，包含 16 个节点。5 个生成分支都使用本机 vLLM-Omni 的 `wan2.2-ti2v-5b`，未配置云端推理回退。安装、显存和首帧限制见[本机模型说明](../scripts/local-models/README.md#本地视频生成)。

- 工作室提交时直接读取提示词、风格、时长和画幅。有首帧时走图生视频，优先保留原图比例。自由对话先由本地 `qwen3-vl-4b` 识别意图，可引用本轮上传、历史上传、历史生成图或已有图片成果 ID。外部图片请先上传。
- 每个视频生成连接器都须传入非空的 `inputs.prompt`。旧版节点 `CONNECTOR_114267075` 漏传该字段，触发插件必填项校验。当前流程在提交前校验提示词、单张首帧与 1 至 10 秒的时长。
- 模型在本机生成无音轨的 MP4，成果沿用应用原有的 COS 存储。图生视频实测 10 秒，416×928、160 帧。文生视频通过原报错节点实测 2 秒，576×320、32 帧。两段视频均为 16 fps，归档文件与各自网关原件的 SHA-256 一致。带文字的拼图在运动时会产生变形，建议使用单张原图。

### 排查提示词缺失

工作室通过 `POST /agent-start/internal/apps/by-code/text2video/chat/completions` 调用已发布版本。检查流中 `workflow_started.workflow_id` 与应用绑定的版本是否一致。草稿调试记录不能代替这一步。浏览器会保留历史失败消息，发布后不会自动重跑或改写旧记录。

旧快照 `58b03c653e5e6776c2f5419a4179fd73` 只有三个节点，编译时即可复现缺少 `inputs.prompt`。当前版本的文生视频节点 `CONNECTOR_114267075` 引用 `{{#LOCAL_VIDEO.plan.prompt#}}`，工作室上传首帧则进入 `CONNECTOR_VIDEO_CURRENT`。两条路径均已通过工作室代理实测，收到 `workflow_finished` 成功事件和可读取的 `READY` 视频。排查时先核对运行记录和成果库再决定是否重新提交。

## 旧版云端调用链

下文保留 Wan 2.6 的参数、编排和验证记录供维护旧版本时参考。

```mermaid
flowchart LR
  UI[Chat 文生视频 / 图生视频] -->|同一 conversation_id| Chat[text2video 应用]
  Chat --> LLM[多轮意图和参数梳理]
  LLM --> Route{生成 / 追问 / 聊天 / 进度咨询}
  Route -->|文生视频| T2V[Wan 2.6 T2V]
  Route -->|首帧图片| I2V[Wan 2.6 I2V]
  T2V --> Task[持久化视频任务]
  I2V --> Task
  Task --> Poll[后台每约5秒查询供应商]
  Poll --> Resume[工作流检查点恢复]
  Resume --> Store[成果存储 READY]
  Store --> Reply[返回视频 files 和资源ID]
  Reply --> UI
  Route -->|非生成意图| Text[文字回答，不提交任务]
```

创作工作室两种入口都调用原 `text2video` 应用，由流程根据意图和附件选择模型。图片先存入成果服务，浏览器 blob URL 不进入模型请求。每次明确修改都会重新生成一个版本，旧成果保留。旧版使用的 Wan 2.6 T2V/I2V 不提供已有视频像素编辑、直接延长原片或完全一致性保证。

## 后台任务与进度

- 插件提交保留执行幂等键、请求散列和加密后的模型端点，供应商提交不自动重试。
- 服务器默认约每5秒扫描到期任务；数据库租约避免多个实例重复查询同一任务，查询失败会退避。
- 工作流约每2秒唤醒检查持久化任务，Chat 的 `node_progress` 订阅约每秒读取本地状态，不直接轮询供应商。
- 排队、生成和成果转存分别展示；供应商没有百分比时不虚构进度百分比。
- 前端视频订阅期限改为65分钟，覆盖后台1小时任务期限和处理余量。连接断开只停止等待，不会自动重提任务。用户取消页面等待不代表供应商任务已取消。
- 成功只返回已存储成果 `files`，不会把临时供应商URL包装成最终成功。

## 旧版云端模型与参数

原文生视频模型 `qwen / wan2.6-t2v` 保留；新增 `qwen / wan2.6-i2v`，复用现有视频模型的共享凭证引用，不复制或暴露密钥。

| 类型 | 模型参数 | 实际供应商请求 |
| --- | --- | --- |
| 文生视频 | duration、size、watermark、prompt_extend | prompt 放 input；其余放 parameters |
| 图生视频 | img_url、resolution、duration、negative_prompt 等 | img_url 与 negative_prompt 放 input；其余放 parameters |

`img_url` 可以在流程中是 `{artifactId: "真实资源ID"}`。插件在可信边界检查资源权限，并解析成供应商可访问的地址。工作流的 videoReferenceSource 还可选择 CURRENT_UPLOAD、HISTORY_UPLOAD、HISTORY_GENERATED；不存在可用参考图片时直接失败，不静默改为文生视频。图生视频的实际比例尽量跟随首帧，编辑器的比例值不保证裁切原图。

协议依据：[Wan 首帧图生视频官方 API](https://www.alibabacloud.com/help/en/model-studio/legacy-image-to-video-api-reference)。

## 旧版编排与多轮行为

“视频生成”应用草稿包含16个节点，原开始、连接器、回复节点ID保留。LLM 使用已有 Qwen 语言模型和40条历史消息窗口，输出结构化意图、首帧来源、提示词、时长、分辨率、画幅和回复。

分支覆盖：文生视频、本轮上传首帧、历史上传首帧、历史生成图片、明确图片资源ID、明确图片URL；其他意图进入文字回复。生成节点只提交一次异步任务，成果回复记录到对话记忆。STATUS 只是解释如何查看任务卡片，不能替用户取消供应商任务，也不重新生成。

同一会话的示例：

1. 文生视频：“生成5秒产品广告，镜头缓慢推进。”
2. 连续修改：“保留主体，换成夜景，改为10秒。”
3. 图生视频：上传一张图片，“以这张图为首帧，镜头缓慢环绕。”
4. 继续修改：“沿用上传的原图，减少镜头晃动。”
5. 闲聊：“图生视频如何上传首帧？”——只回答，不提交生成任务。

## 旧版发布与运行

源代码变更需要更新/重启后端以加载新的模型能力声明和 videoReferenceSource 处理，再部署前端构建产物。工作流通过 MCP 保存为草稿；正式 Chat 读取已发布快照，切换时必须发布该草稿。

发布前检查 `POST /agent-start/video-models/capabilities`：

- wan2.6-t2v 应返回 operations=[TEXT_TO_VIDEO]。
- wan2.6-i2v 应返回 operations=[IMAGE_TO_VIDEO]，参数 schema 必须要求 img_url。

若图生视频 schema 已更新但 operations 仍为 TEXT_TO_VIDEO，表示运行中的核心服务仍是旧版本，需要整体重启，不能只替换一个模型模块。

## 验证

- Wan 原生 HTTP 契约：图生视频首帧/负面要求正确进入 input，缺图或非法地址不请求供应商。
- 插件 H2 集成测试：持久化提交、轮询、重建服务后的恢复、租约、失败与取消、成果公开契约。
- 连接器测试：本轮首帧传递、缺图阻止提交、原有图片/消息连接器回归。
- 工作流离线检查：11种场景，覆盖6种生成来源、缺图/聊天/澄清/进度不提交、异步 WAITING。
- Chat 测试：首帧上传后才提交、同会话连续修改、流式进度、分片UTF-8和CRLF、错误和断线不重提、澄清不显示演示视频、成果文件校验。
- 草稿 Chat 的操作咨询返回 CHAT 意图和文字回复，没有执行视频连接器。切换到本机模型前，另用 Wan 2.6 图生视频完成了一次 10 秒生成测试。

```bash
mvn -pl agentstart-foundation/agentstart-model-provider/agentstart-model-qwen,agentstart-integrations/agentstart-plugins/agentstart-plugin-video,agentstart-engine/agentstart-workflow -am test \
  -Dtest=WanVideoModelTest,VideoTaskServiceTest,ConnectorNodeExecutorTest -Dsurefire.failIfNoSpecifiedTests=false

cd frontend/react-antdx-chat
node --test scripts/studio-image-generation.test.mjs scripts/conversation-execution.test.mjs scripts/operation-history.test.mjs
pnpm build
```

本次环境的原始草稿、已保存流程和离线验证记录位于仓库忽略目录 `output/video-workflow-mcp-20261214/`，用于核对或回退。
