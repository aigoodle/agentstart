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
