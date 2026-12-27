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

## 接入聊天文件卡片

普通会话、Copilot、独立聊天窗口和人工表单续答共用 `@agentstart/ui/ArtifactMedia` 的组件映射。服务端归档文件后，将下面这样的短引用写入助手正文。流式传输期间，`artifact_progress` 事件的 `generating` 和 `finished` 状态只影响当前回合的加载提示。

```html
<agent-file data-ref-id="66b0c2e1-039a-4ee3-9719-feaf4fb6eb1a" title="入学安排" data-renderer="school-calendar" data-version="2" data-size="12345" data-mime="text/html"></agent-file>
```

宿主可以在聊天组件外层配置两个独立的 React Context。折叠时只读取展示选项。点击预览后，客户端带登录凭证请求 `/artifacts/chat/{refId}`，再用返回的 `artifactId` 读取正文。只有服务端确认的 `renderer` 能选中宿主注册的预览组件。

```tsx
import { ChatWindow } from '@agentstart/chat/components'
import { FileCardAppearance, FileCardRenderers, type BusinessCardData } from '@agentstart/ui/ArtifactMedia'
import '@agentstart/ui/style.css'
import '@agentstart/chat/style.css'

function CalendarPreview({ attributes, text, value }: BusinessCardData) {
  const term = value && typeof value === 'object' && 'term' in value && typeof value.term === 'string'
    ? value.term : text
  return <section><strong>{attributes.title || '校历'}</strong><p>{term}</p></section>
}

export function SchoolChat() {
  return (
    <FileCardAppearance.Provider value={{
      'school-calendar': { label: '校历', icon: 'calendar', tone: 'amber' }
    }}>
      <FileCardRenderers.Provider value={{ 'school-calendar': CalendarPreview }}>
        <ChatWindow />
      </FileCardRenderers.Provider>
    </FileCardAppearance.Provider>
  )
}
```

- `icon` 支持 `file`、`code`、`panel`、`table`、`calendar`，`tone` 支持 `blue`、`teal`、`violet`、`amber`。内置 `build-panel` 显示为业务卡片。
- 例如文件正文为 `<school-calendar title="入学安排" value='{"term":"秋季学期"}'>新生报到</school-calendar>` 时，组件收到 `attributes.title`、`text` 和解析后的 `value`。也支持把 JSON 写在标签正文中。所有数据均来自不可信内容，宿主应逐字段校验后用 React 文本插值展示。不要透传全部属性、直接注入 HTML 或根据模型内容执行操作。
- HTML 在禁用脚本、导航和外部请求的沙箱中预览。可切换源码、复制、下载和查看历史版本。在线文本预览上限 8 MiB。使用内置会话时，点击最新文本版本的「继续编辑」后，下一条消息通过 `data.attachments` 传递 `{refId, purpose: 'edit'}`，发送前可取消。编辑上限 2 MiB。
