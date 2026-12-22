# 数字人创作模块

路由 `/digital-human`。模块通过 `@agentstart/client` 和 `@agentstart/sdk` 调用成果存储与工作流，独立于 studio。

- `Page.tsx`、`useEditor.ts`、`model.ts` 管理模板、人物、文案、长稿分段、时间轴、音色、字幕、本地草稿、撤销与重做。
- 编辑器的「表演提示词」选填，最多 500 字。每次生成所选片段时，台词通过 `query` 提交，非空提示词通过 `data.parameters.direction` 传给 `start.direction`。试读、分段和字幕只使用台词。提示词随方案和当次消息保存，聊天续写不自动沿用。本机 EchoMimic V3 Flash 以音频驱动口型，并参考表演提示词生成动作。Ditto 只按音频驱动口型，无法用提示词指定动作或运镜。
- `submission.ts` 在跳转前按消息保存本次创作设置和素材引用。`SubmissionCard.tsx` 与编辑器共用 `ProjectFrame.tsx`，可查看人物原图、画面设置、字幕、口播片段、完整原稿和当轮附件。卡片只读取该条消息，不随当前草稿或生成结果变化。
- `MaterialLibrary.tsx`、`materials.ts` 提供系统人物、个人素材、已有图片成果和上传入口。上传支持 5 MB 以内 JPG、PNG、WebP。移出素材库保留原图。
- `frame.ts` 生成编辑器人物首帧。`ChatMediaPanel.tsx` 和 `reference-media.ts` 处理文件、成果库与素材链接，提取视频关键帧。`creative-brief.ts` 仅整理同会话数据。
- `conversation.ts` 每轮生成按应用编码 `digital-human` 发起一次请求并接收 SSE。流程中的视觉节点、口播规划、素材核对、片段编辑和生成分支可在管理端通过 MCP 或设计器调整并发布。
- `video-export.ts` 在生成成功后自动提交标题和字幕给后端。成片写入 `files`，原片保留在 `original`；`captionMode: burned` 不再叠字。关闭文字时直接使用原片。合成失败和历史无字幕视频保留预览及独立合成入口，不重新调用生成模型。`ConversationResult.tsx` 使用通用播放器，更多操作中可下载原片、方案和 SRT。
- 编辑器、聊天首轮和续聊共用 `SpeakerPicker.tsx`。`speakers.json` 收录 [Qwen3-TTS-Flash 非实时音色](https://help.aliyun.com/zh/model-studio/qwen-tts-voice-list)，按使用场景分组。样音只在点击播放时从百炼文档域名加载，不合成用户文案。音色白名单来自 `VideoNarrator.voices()`。更改 Qwen 音色时同步更新 `QwenVideoNarrator` 和样音表，后端测试会比对两个集合。
- 新作品 `speaker` 默认 `auto`。AI 风格由 `model.ts` 中的 `aiStyles` 定义，编辑器和聊天分别传 `DIGITAL_HUMAN_AI` 和 `DIGITAL_HUMAN_CHAT_AI`，只传 `speechStyle`，不传固定音色或倍速。聊天成片的配音设计读取 `plan.delivery`。旧草稿保留指定音色，缺失字段时沿用 Cherry。
- 成片音色 `speaker` 和本机朗读 `voice` 分开。`videoModels.ts` 按已发布流程、配音方式和租户可用模型读取时长与音色。`videoModelId` 为空时跟随流程。切换模型后重新分段，长稿由用户选段逐次生成。提交前再次检查可用性，旧草稿中不可用的选项需要用户重新选择。停止等待不会取消供应商任务。

详见[数字人交付、部署与验收说明](../../../../../docs/digital-human.md)。

```sh
cd frontend/react-antdx-chat
pnpm test:digital-human
WORKSPACE_MODULES=digital-human pnpm build
```
