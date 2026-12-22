# 图片生成插件与声明式工作流节点

`media.image/generate` 是普通 Java 插件 Action。前端从代码注册的插件 Action 元数据发现工作流节点（全部租户可用），使用 `CONNECTOR` 类型持久化和执行，无需为每个插件增加 NodeType 枚举或 Vue 节点组件。

## 使用

1. 构建并重启包含本模块的 `agentstart-server`（已加入依赖）。
2. 管理员同步模型目录：`POST /api/model-providers/catalog/sync`。存量供应商会补充 IMAGE 能力及 Seedream 4.0 / 4.5、Qwen-Image 2.0 / 2.0-pro 预设，不覆盖已配置凭证。该操作沿用项目的显式目录维护方式，不在启动时写库。
3. 模型管理中为火山方舟配置 API Key、启用 Seedream 图片模型；也可以注册类型为 IMAGE 的方舟模型/接入点 ID。
4. 在 `/plugins` 可直接查看和试运行“图片生成”，无需租户安装或启用。插件代码全局共享，模型、参数与凭证配置按租户独立保存；无需再为图片插件填写一份模型凭证。
5. 插件管理 → 图片生成 → 配置连接，可选择“默认图片模型”。工作流节点面板 → 插件节点 → 图片生成，可另选模型覆盖插件默认值；留空或点击“使用插件默认模型”则使用插件配置。两处都未配置时执行会明确报错。插件默认值在运行时读取，修改后无需重新保存工作流。连接表单留空会保留已保存的配置，选择新模型会覆盖，点击“清除默认模型”可移除。
   `generate` 通过 `metadata.useDefaultConnection: true` 声明自动读取当前租户该插件的唯一有效连接；存在多个有效配置时，需在工作流节点选择连接配置，避免任意挑选。
6. 文生图选择 `TEXT_TO_IMAGE`；图生图选择 `IMAGE_TO_IMAGE`，参考图片字段可以直接填写 HTTPS URL，或选择上游的文件对象、文件数组、URL、URL 数组。文件对象需要 `url` 或 `remoteUrl`，可使用 image Base64 data URL。仅本地文件 ID/路径、需要额外登录才能访问的地址，需要先由上游转换成供应商可访问的图片地址。
7. 下游可以引用 `{{#图片节点ID.result.data.imageUrl#}}`，或 `result.data.images` 中的全部图片；`result.data.usage` 为供应商返回的用量。

首个运行时适配为火山方舟 Seedream 4.x，使用 `images/generations` JSON 接口；参考图片由供应商获取。选择的图片模型名优先于供应商凭证中可能留存的聊天模型 endpointId。供应商输出 URL 可能过期，需要长期保存时应在下游接入文件存储。

生成是有费用的非幂等操作。后台读取注册 Action 的 `idempotent: false`，禁用自动重试和不确定状态下的自动恢复；显式填入 idempotencyKey 也不会改变这一点。已完成节点仍使用现有工作流检查点保留结果。请求中断后不要直接重跑整条工作流，应先核对供应商执行结果。

## 新插件注册节点

在普通插件 manifest 的 Action 上声明：

```yaml
metadata:
  workflowNode:
    title: 自定义节点
    description: 节点用途
  uiSchema:
    order: [model, prompt, referenceImages]
    fields:
      model: {widget: model-selector, modelType: IMAGE}
      prompt: {widget: prompt, allowVariable: true}
      referenceImages: {widget: file-reference}
```

`inputSchema` 定义字段与默认值，`outputSchema` 定义下游变量树；`uiSchema.fields.<field>.showIf` 可根据其他字段控制可见性。支持现有文本、枚举、数字、布尔、对象/数组，以及模型选择、提示词、文件变量组件。普通插件 Action 也可从连接器节点调用，节点目录只展示声明 `workflowNode` 的动作。节点面板重新打开时会刷新全局插件目录。运行时按当前租户解析配置、凭证与模型权限；旧的 installation 记录仅作为配置关联容器，其缺失或停用状态不影响插件可用性。工作流中遗留的 installationId 不参与配置选择，显式连接仍必须属于当前租户的对应插件。

后台复用 `ConnectorNodeExecutor` 和插件 Gateway，整个字段只含一个变量引用时保留原始对象/数组/数字类型，混合文本继续插值成字符串。插件 `timeout`（当前支持 PT整数S 格式）初始化节点超时时间。异步 Action 仍需实现 `AsyncPlugin` 及幂等提交，目录不在嵌套迭代中展示异步节点；持久化等待机制沿用现有插件执行框架。

新增供应商时实现 `ModelProvider.createImageModel`，返回 `ImageModel`，并声明 IMAGE 模型能力；凭证始终由 `ImageModelService` 根据当前租户解析。

## 验证

包含图片供应商本地 HTTP 契约测试、插件文生图/图生图测试、租户模型访问校验，以及工作流文件变量类型和非幂等恢复策略回归测试。前端覆盖目录注册、默认值、输出字段、模型筛选和图生图字段显示。

接口参考：[火山方舟图片生成](https://www.volcengine.com/docs/82379/1541523)。

## 模型类型限制

插件默认模型和工作流节点模型都通过 `modelTypes: [IMAGE]` 仅展示图片类型。视觉理解（VISION / LLM）与视频（VIDEO）模型不用于生图。

后端同时校验持久化模型与运行端点的实际类型，旧工作流或旧插件配置中保存的视觉、视频模型会提示重新选择图片模型，不会自动转换类型。供应商仍需实现 `createImageModel` 生图适配；当前已适配火山方舟 Seedream 与阿里百炼 Qwen-Image 2.0 / 3.0（含 pro 及日期版本）图片模型。

## Qwen-Image 2.0 / 3.0

选择 `qwen` 供应商的 IMAGE 模型 `qwen-image-2.0`、`qwen-image-2.0-pro`、`qwen-image-3.0` 或 `qwen-image-3.0-pro`，配置使用同一地域的百炼 API Key 和地址。适配使用 DashScope 同步接口 `/api/v1/services/aigc/multimodal-generation/generation`；现有 `/compatible-mode/v1` 聊天地址会自动转换，保留域名、地域和网关前缀。无需更改聊天模型配置。

文生图使用单个 text 消息，图生图按顺序传入 1–3 张 URL / Base64 参考图片。输出统一为 `imageUrl`、`images`、`usage`。尺寸 `1K` 转为 `1024*1024`，`2K` 转为 `2048*2048`，也接受 `1536x1024` 或 `1536*1024`；4K 会在提交前明确拒绝。共享随机种子 `-1` 会转换为不传 seed。保持非幂等、无自动重试的执行策略。

参考：[Qwen 文生图](https://help.aliyun.com/zh/model-studio/qwen-image-api)、[Qwen 图生图](https://www.alibabacloud.com/help/en/model-studio/qwen-image-edit-api)。本地 HTTP 契约测试覆盖以上请求和响应；真实云端生成仍取决于租户凭证、模型开通状态及地域。

## 成果文件输出协议

流程、Agent 和管理 API 通过统一插件执行入口调用；供应商结果只在内部处理。执行入口持久化生成回执并等待文件 READY 后，才输出 `files` 和规范的媒体字段。每个文件包含 artifactId、filename、kind、mimeType、byteSize、status、url、previewUrl、downloadUrl；所有对外地址都是成果模块路径。存储等待期间返回 STORING 任务，由原执行恢复，不重新生成。禁止把内部模型 SPI 返回值直接作为前端响应。

完整协议与验收见 `agentstart-context/agentstart-artifact/README.md`。

### 生图超时

图片生成节点的「生成超时（秒）」可设置 1–600 秒，默认 150 秒。
该值控制 Qwen、Seedream 的 HTTP 请求等待时间，不会传入供应商的业务参数。
节点执行时限会为模型请求额外预留 30 秒；工作流默认时限为配置的生图节点预留总预算和 120 秒的前后处理时间。
创作页面调用图片应用最多等待 15 分钟。显式传入的工作流运行时限仍由调用方控制。
