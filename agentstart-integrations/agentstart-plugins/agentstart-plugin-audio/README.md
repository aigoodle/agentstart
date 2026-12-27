# 音频插件 media.audio

一个插件提供两个独立的工作流节点和两个 Agent 工具。插件只接收模型引用、文本和文件 ID。密钥由模型管理保存，语音请求会把文本或录音发送给选中的供应商。

## 首次配置

1. 在模型管理中点击「同步预置目录」，为所需供应商配置凭证并启用模型。已有部署也可使用此操作补齐新模型。
2. 在「系统默认模型」设置语音合成和识别模型，或在「插件管理 → 语音合成与转写」设置插件默认值。两种能力可以使用不同供应商。
3. 打开插件调试，合成一段短文本，试听或下载 WAV。转写时上传文件或者输入当前用户的音频成果 ID。模型管理中的语音测试仅校验本地配置，调试动作会发起真实请求，可能计费。
4. 工作流设计器中可直接添加「文字转语音」和「语音转文字」。Agent 按需选择下表中的工具。两个动作都标记为非幂等写操作。

| 入口 | Agent 工具名 | 必填参数 | 输出 |
| --- | --- | --- | --- |
| 文字转语音 | `connector__plugin__media_audio__synthesize` | `text` | `files` 中的音频文件，`text` 为结果说明 |
| 语音转文字 | `connector__plugin__media_audio__transcribe` | `audio` | `text` 为转写原文，`files` 默认包含 UTF-8 文本文件 |

## 模型与限制

| 供应商 | 语音合成 TTS | 语音识别 SPEECH2TEXT |
| --- | --- | --- |
| 微软 Azure Speech | `azure-neural-tts`，默认音色 `zh-CN-XiaoxiaoNeural` | `azure-speech-to-text`，默认 `zh-CN` |
| OpenAI | `gpt-4o-mini-tts`，默认音色 `alloy` | `gpt-4o-mini-transcribe`、`gpt-4o-transcribe`、`whisper-1` |
| 自定义 OpenAI 兼容接口 | 使用网关实际提供的模型名 | 使用网关实际提供的模型名 |
| 阿里百炼 | `qwen3-tts-flash`，默认 Cherry，仅 WAV、常速 | 未接入 |
| 本地 vLLM / Omni | `qwen3-tts`，默认 Serena，仅 WAV | 未接入 |

- Azure 需要 Speech 资源密钥和实际区域代码，例如 `eastasia`。F0 每月包含 50 万神经语音合成字符与 5 小时实时转写，开通条件与额度以 [Azure Speech 定价](https://azure.microsoft.com/en-us/pricing/details/speech/) 为准。插件不会创建云资源或保证免费。
- Azure [语音合成](https://learn.microsoft.com/en-us/azure/ai-services/speech-service/rest-text-to-speech) 将用户文本转义后发往区域端点。当前[短音频转写](https://learn.microsoft.com/en-us/azure/ai-services/speech-service/rest-speech-to-text-short)仅接受时长不超过 60 秒、16 kHz、16 位、单声道 PCM WAV，提交前校验音频块。没有自动转码、分段或长录音批处理。
- OpenAI 兼容服务需实现 [语音合成](https://developers.openai.com/api/docs/guides/text-to-speech) 或[语音转写](https://developers.openai.com/api/docs/guides/speech-to-text)协议。填写密钥和 API 基础地址，只有域名时自动追加 `/v1`。自定义路径请填到版本号一级。兼容性以网关实现为准。

## 编排示例

将合成节点 ID 设为 `say`，转写节点 ID 设为 `hear`。先用短文本验证文件传递。

```json
{
  "text": "欢迎使用语音工作流。",
  "voice": "zh-CN-XiaoxiaoNeural",
  "format": "wav",
  "speed": 1
}
```

```json
{
  "audio": "{{#say.files#}}",
  "language": "zh-CN",
  "export": "txt"
}
```

在下游引用 `{{#hear.result.data.text#}}` 获取文字，引用 `{{#hear.files#}}` 获取文件列表。每个文件含 `artifactId`、`kind` 和 `url`。不要将临时访问票据写回流程。

- 合成接收 1 至 4096 个字符，`speed` 取 0.5 至 1.5，`format` 可选 `wav` 或 `mp3`。音色留空时取供应商默认值。`instructions` 只用于支持朗读指令的模型。
- 转写支持单个成果 ID、带 `artifactId` 的对象或仅含该对象的列表。可上传 WAV、MP3、FLAC、M4A、WebM，最大 20 MiB，受服务端上传与存储限额约束。服务端检查容器签名，最终可解码格式由模型决定。禁止直接提供下载链接。
- `language` 留空时 OpenAI 自动识别，Azure 使用中文。导出选 `txt`、`md` 或 `none`，最后一种只返回文字和空文件列表。
- 模型选择顺序为调用参数 `model`、插件配置 `ttsModel` 或 `sttModel`、租户默认解析规则。租户没有显式默认项时，平台可能选择已启用的模型。涉及敏感内容时请明确指定模型。工作流也可使用开始节点提供的同类型候选模型。

## 开发扩展

[插件清单](src/main/resources/plugins/audio/manifest.yaml) 一次声明动作、节点、工具参数与前端控件。扩展同协议供应商时，先尝试在模型中心配置兼容接口。新协议通过 `ModelProvider.createSpeechModel` 实现 `SpeechModel`，注册支持的类型和凭证字段。插件无需了解供应商的 SDK 或认证协议。

上传接口 `POST /agent-start/audio-files` 使用 `application/octet-stream` 原始文件体。请求继承宿主登录身份。通过 `GET /agent-start/artifacts/{id}/url?download=true` 取得下载地址。上传、转写与成果管理沿用现有租户和所有者隔离。
