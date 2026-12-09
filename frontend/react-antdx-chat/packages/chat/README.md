# @agentstart/chat

- 工作台注册：`import module from '@agentstart/chat'`
- React 组件：`import { ChatWindow } from '@agentstart/chat/components'`
- 开发预览：`pnpm --filter @agentstart/chat dev`
- 检查：`pnpm --filter @agentstart/chat typecheck` / `pnpm --filter @agentstart/chat test`
- 构建（含依赖）：`pnpm --filter @agentstart/chat... build`

业务组件所需 Provider、样式接入和发布流程见 [模块架构](../../docs/module-architecture.md)。

## 统一聊天输入

所有聊天入口通过 `BusinessComposer → ConversationInput → Sender` 渲染。
`BusinessComposer` 负责空输入检查、业务校验、提交互斥、错误提示和成功后的草稿清理。
`ConversationInput` 只负责 Ant Design X 输入框和插槽布局。

业务通过 `@agentstart/sdk/composer` 的 `ComposerExtension<TValues>` 接入，提供稳定的业务 `id`、
`placeholder`、可选的 `Toolbar` / `Context` / `validate` 和 `submit`。
沿用模块注册表选择扩展，无需在公共输入框里增加业务类型判断。
`CreationSlotProps` 和 `ConversationToolbarProps` 均使用同一泛型 `ComposerControls<TValues>` 协议。
首次创建的字符串参数与继续会话的领域快照，由业务模块内部适配；公共组件不解析字段。

```tsx
import { BusinessComposer } from '@agentstart/chat/components';
import type { ComposerExtension } from '@agentstart/sdk/composer';

const extension: ComposerExtension<{ ratio: string }> = {
  id: 'my-module:image',
  placeholder: '描述想生成的画面…',
  Toolbar: ImageOptions,
  validate: (draft, values) => values.ratio ? undefined : '请选择画幅',
  submit: (draft, values) => sendImageRequest(draft, values),
};

<BusinessComposer
  key={sessionId}
  extension={extension}
  draft={draft}
  onDraftChange={setDraft}
  values={values}
  onValuesChange={setValues}
  loading={running}
  onCancel={cancelImageRequest}
/>
```

草稿和参数由宿主受控保存；不同会话使用不同 `key`，多模式页面按业务 ID 保存各自草稿。
`submit` 返回 `false` 代表传输层未接受消息，保留草稿；抛错也保留草稿并显示错误。
异步准备期间禁止重复发送，完成时仅清理未被用户修改的草稿。
首次创建后跳转的入口可设置 `clearOnSubmit={false}`。
长任务的执行、取消和结果持久化由现有会话服务负责，通过 `loading` / `onCancel` 连接公共组件。
业务工具栏读取 `disabled` 避免执行期间修改参数。

每条用户消息分别保存 `content`（正文）和 `data`（结构化参数）。扩展通过 `buildData(values)` 提供业务字段，
默认完整复制受控参数；`describe(values)` 仅提供可选显示标签。`submit(draft, values, data)` 接收同一份发送快照。

```json
{
  "role": "user",
  "content": "生成一张产品图片",
  "data": {
    "version": 1,
    "businessId": "studio-image",
    "parameters": { "ratio": "16:9", "style": "商业摄影", "count": 2 },
    "skills": [{ "id": "studio:image-edit", "label": "图片编辑" }],
    "tools": [{ "id": "media.image.generate", "label": "图像生成" }],
    "attachments": []
  }
}
```

HTTP 请求沿用 `messages` 存正文、顶层 `data` 存参数的协议。技能与工具保存稳定 ID、名称及可选参数；
布尔、数字、数组和嵌套对象保持 JSON 类型。后端将本轮数据存入用户消息元数据，历史接口返回 `data` 对象。
新记录只保存这一份结构化数据；旧 `submission` 记录兼容读取。每次发送独立复制，历史展示不读取当前工具栏。
`display.tags` 是可选展示信息，缺失时从参数、技能和工具字段生成标签，不通过标签文本反推参数。
标签分为 `parameter`（蓝）、`skill`（紫）、`tool`（橙）和 `mode`（青）。

公共输入框支持剪贴板图片，预览位于输入框上方，可移除。每条最多 4 张，单张不超过 10 MB，支持 PNG、JPEG、WebP、GIF。
图片发送前通过文件存储保存，`data.attachments` 只保留持久引用；上传失败保留草稿和预览，可重试或取消。仅图片也可发送。
当前文本聊天协议不接受 OpenAI 多模态 content 数组，业务应用应按需读取 `attachments`，图片理解能力由具体运行时或工作流提供。
