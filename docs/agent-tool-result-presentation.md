# Agent 工具结果呈现

工作流 Agent 节点 → 工具 → 参数，在弹窗底部配置「工具结果呈现」：

- 展示方式：由 Agent 自主组织，或图片预览（HTML 组件）。
- 结果补充提示词：可选，例如「先展示生成的图片，再用一句话说明尺寸和风格，不要只返回查看链接；多张图片逐张展示。」

参数预设用于生成插件入参；结果呈现用于指导 Agent 组织工具完成后的回复，两者单独存储。保存工具参数后，还需要保存工作流草稿，发布时使用发布版本。未配置此选项的工具保持原输出，不添加额外提示。

节点示例：

```json
{
  "name": "connector__plugin__media_image__generate",
  "enabled": true,
  "presetParameters": { "size": "2K" },
  "resultPresentation": {
    "format": "IMAGE_PREVIEW",
    "instructions": "先展示生成的图片，再简短说明风格和尺寸。"
  }
}
```

平台采用自己的 ToolResultPresentation 类型，通过 AgentDefinition 保存到执行及审批检查点；工具配置只绑定在本次执行视图中。resultPresentation 不合并到插件 arguments，不影响权限、超时、异步等待、费用或原始连接器结果。

普通插件结果在 AgentScope 工具适配层中增加模型可读的结果信封：

```json
{
  "data": { "imageUrl": "/agent-start/artifacts/<id>/content", "files": [] },
  "presentation": {
    "format": "IMAGE_PREVIEW",
    "instructions": "展示要求和配置的补充提示词",
    "component": "agent-image",
    "version": 1,
    "html": ["<agent-image src=\"/agent-start/artifacts/<id>/content\" alt=\"生成的图片\"></agent-image>"]
  }
}
```

图片片段从已完成的 imageUrl、images、files 中提取，优先保留平台成果 ID，去重并限制为最多八张；PENDING 或 FAILED 文件不会生成预览片段，不支持的地址不参与预览。普通字符串和无图片的工具结果仍原样放在 data 中，不虚构图片。MCP 保留 SDK 原生结构化内容、媒体块和结果状态，另追加展示指导文本。

Agent 利用正常的工具后回复阶段输出 HTML 组件标签，不为格式转换额外调用模型。应直接输出 presentation.html 中的片段，不加代码围栏，也不把整个标签转义成普通文本。属性值由平台做 HTML 实体转义，例如查询串中的 & 变为 &amp;，解析时恢复为原 URL。自定义提示词是自然语言要求，不是可执行模板；原始返回字段与展示说明一起供模型参考。模型是否遵循格式仍取决于其输出。

标签协议 v1 使用显式闭合的自定义 HTML 元素：

```html
<agent-image src="/agent-start/artifacts/<id>/content" alt="生成的图片"></agent-image>
```

src 是已完成图片的成果路径或有效 HTTP(S) 地址；alt 是替代文本；title 是可选标题。前端只读取已声明的属性，通过组件渲染，不把插件返回的任意 HTML 注入页面。增加新组件时注册新的标签和对应属性协议，例如后续的视频、图表组件。已保存的 IMAGE_PREVIEW 配置值保持兼容，新的执行返回 HTML 片段。

聊天端使用独立的 packages/ui/ArtifactMedia.tsx 图片组件，不依赖 modules/studio 的任务表单、生成流程或页面状态。XMarkdown 通过统一 ARTIFACT_MEDIA_COMPONENTS 注册表将 agent-image 映射到 ArtifactHtmlImage，普通聊天、Copilot 和人工表单回复共用该映射。流式输出标签闭合前显示占位，不开始解析图片访问地址；闭合后再展示图片，支持图片放大和成果下载；保留 img 映射，兼容历史 Markdown 图片。成果引用在展示时经鉴权接口解析访问地址；会话保存稳定成果路径，不保存临时访问票据。旧同站绝对 URL 和缺少 /chatapi 的成果路径也可解析；第三方同路径 URL 不会被当成本平台成果。

后端需重新编译并重启；前端生产环境需重新构建部署。开发环境配置弹窗已人工验证，可选择展示方式并填写补充提示词，未改动实际应用草稿，未重新调用付费图片服务。

此前 Markdown 协议版本验证（2026-12-09）：70 模块 Maven verify 成功，1172 项后端测试、0 失败/错误、18 跳过。前端相关 22 项 Vue 测试和 14 项图片生成/成果地址测试通过；Vue、React client/ui/chat 类型检查及 Vue、React 工作台生产构建通过。真实 AgentScope 工作流测试验证：预设参数 → 插件生成 → 成果转存等待 → 结果展示指导 → Markdown 回复 → END，模型请求仍为两次。首轮全量验证收到终止信号，重新运行后完整成功。

HTML 协议改造验证（2026-12-09）：4 项后端结果协议测试和 1 项实际工作流集成测试通过；70 模块离线 verify -DskipTests 构建通过。配置页相关 5 项测试、类型检查和构建通过；React 真实 XMarkdown Parser/Renderer/DOMPurify 的 6 项解析及渲染测试、UI/chat 类型检查、工作台构建通过。解析测试复用同仓库 Vue 已安装的 happy-dom，不新增生产依赖。未再次执行整套后端测试；Mockito 在沙箱内的动态 attach 受限，定向测试采用已有 Byte Buddy javaagent 启动后通过。未重启现有应用或重新生成图片。
