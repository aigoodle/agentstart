> 源码基座的产品配置、页面覆盖和本地模块示例见 [模块架构](docs/module-architecture.md)。精简版不含下文中的演示业务包。

> 项目已迁移为 pnpm workspace：应用入口位于 `apps/workbench`，业务包位于 `modules/*`，共享能力位于 `packages/*`。根目录 `pnpm dev` / `pnpm build` 继续可用。独立开发运行 `pnpm dev:module --module short-drama`。完整装配、组件嵌入、聊天窗口及包发布方式见 [模块架构](docs/module-architecture.md)。

# React Ant Design X Chat

## 工作台模块化开发

工作台应用位于 `apps/workbench`，SDK、UI、聊天和运行时分别位于 `packages/*`，业务模块位于 `modules/*`。产品通过 `apps/workbench/modules.json` 显式装配模块包，注册表和懒加载组件由 Provider 持有。模块通过 homeContent、agentSkills、creationModes、conversations 贡献入口与能力，支持构建裁剪、独立预览和 React 组件嵌入。

新增用户管理、ERP、MES 或排程板块的示例与依赖规范见 [业务模块架构](docs/module-architecture.md)。当前阶段使用源码模块，不要求独立部署，也没有远程插件安装机制。

验证命令：`pnpm check:modules`、`pnpm test:modules`、`pnpm lint`、`pnpm build`。

## ERP 智能体工作台

新增多应用入口：`/chat/#/applications`。现有 ERP 加上创作工作室、MES、APS、CAD 报价与工艺，共 18 个业务场景，可搜索、收藏和切换。详细场景、产品参考、演示边界和扩展方式见 [多应用工作台说明](docs/application-scenarios.md)。新增规则测试：`pnpm test:scenarios`。

图纸制造智能体 `/chat/#/engineering` 已提供“图纸 → 特征复核 → 工艺 → 报价”的连续 AI 协作原型，支持对话调整批量/材料、图纸高亮、人工确认、停止重试、报价版本对比与 CSV 下载。仍为本地规则演示，详见 [模块说明](modules/engineering/src/README.md)；运行 `pnpm test:engineering` 验证流程约束。

侧栏「ERP 智能体」或 `/chat/#/erp` 可打开 ERP 模块，包含经营概览、库存、供应商、销售订单、采购订单和客户管理。业务记录支持搜索、状态筛选、详情及演示分析，可生成仅在当前会话中保留的建议草稿。

当前使用虚构数据和本地规则，不调用 JH_ERP 接口。源码结构、业务对照和后续接入边界见 [ERP 模块说明](modules/erp/src/README.md)。运行 `pnpm test:erp` 验证演示规则与筛选。

## 宿主项目接入

宿主只需引入 `apps/workbench/public/chat-frame.js`。脚本加载后仅注册 `window.BootSchoolChat`，不会
创建按钮或 iframe，因此可以安全地写在 HTML 中；用户登录成功后调用 `login()` 才会
显示助手，退出登录调用 `logout()` 会完整移除 UI 并清理会话数据。

本地开发地址是 `http://localhost:5073/chat/chat-frame.js`。生产环境建议把 React
构建产物部署到宿主同域 `/chat/`，脚本地址保持为 `/chat/chat-frame.js`。

### 第一步：在 index.html 引入

```html
<script src="/chat/chat-frame.js"></script>
```

如需定制标题和空会话首页，请在 SDK 脚本之前声明配置：

```html
<script>
window.__AI_CHAT_CONFIG__ = {
  title: '智能 AI 助手',
  home: {
    title: '智能 AI 助手',
    subtitle: '7×24 智能陪伴 · 系统使用顾问',
    description: '您好! 我是您的 AI 助手……',
    capabilitiesTitle: 'AI 能力',
    capabilities: [
      { title: '系统使用', description: '菜单功能讲解', icon: 'help', color: 'sky', prompt: '请介绍系统菜单' },
    ],
    suggestionsTitle: '猜你想问',
    suggestions: ['日程冲突怎么自动检测和处理?'],
  },
}
</script>
<script src="/chat/chat-frame.js"></script>
```

页面加载后也可以调用 `window.BootSchoolChat.configure(nextConfig)`，iframe 会通过
既有 `postMessage` 通道立即刷新，无需重新创建。

### 第二步：登录后调用

```js
window.BootSchoolChat.login({
  apiKey: 'app-xxx',
  context: {
    token: 'Bearer xxx',
    user: { userId: '1', realName: '管理员', roles: ['admin'] },
    theme: 'light',
    locale: 'zh-CN',
    path: '/dashboard',
    platform: 'admin',
  },
  onEvent(event) {
    if (event.name === 'openRoute') router.push(event.data.path)
    if (event.name === 'buildPanel') applyAiData(event.data)
  },
})
```

上下文变化时更新，退出登录时销毁：

```js
window.BootSchoolChat.updateContext(nextContext)
window.BootSchoolChat.logout()
```

### Vue 3 最小示例

```vue
<script setup>
import { watch } from 'vue'

watch(
  () => authStore.token,
  (token) => {
    if (!token) return window.BootSchoolChat?.logout()

    window.BootSchoolChat?.login({
      context: {
        token: `Bearer ${token}`,
        user: authStore.user,
        theme: 'light',
        locale: 'zh-CN',
        path: route.fullPath,
        platform: 'admin',
      },
      onEvent: (event) => console.log('AI 业务事件', event),
    })
  },
  { immediate: true },
)
</script>
```

### 全局 API

- `login({ context, apiKey?, onEvent? })`：登录后挂载助手并注入上下文。
- `configure(config)`：动态更新助手标题、欢迎区、能力卡片和推荐问题。
- `updateContext(context)`：用户、主题、语言或路由变化后更新上下文。
- `logout()`：退出登录，移除 UI，清理 `boot-school-ai-session` 和 `bus_data`。
- `open()` / `close()`：主动打开或关闭面板。
- `postToChat(type, payload)`：向 iframe 发送自定义指令。
- `on(type, handler)`：监听 iframe 消息，返回取消监听函数。
- `storage.get/set/remove/merge`：统一管理同源共享数据。
- `tip(text, options)` / `hideTip()`：显示或隐藏助手气泡提示。

底层消息信封为 `{ channel: 'boot-school-chat', type, payload }`。iframe 发出
`chat:ready`、`chat:close`、`chat:event`，装载器下发 `host:context`、`host:open`、
`host:close`、`host:dock`、`host:command`。一般接入方只使用上面的全局 API，无需直接
处理 `postMessage`。

# React + TypeScript + Vite

This template provides a minimal setup to get React working in Vite with HMR and some ESLint rules.

Currently, two official plugins are available:

- [@vitejs/plugin-react](https://github.com/vitejs/vite-plugin-react/blob/main/packages/plugin-react) uses [Oxc](https://oxc.rs)
- [@vitejs/plugin-react-swc](https://github.com/vitejs/vite-plugin-react/blob/main/packages/plugin-react-swc) uses [SWC](https://swc.rs/)

## React Compiler

The React Compiler is not enabled on this template because of its impact on dev & build performances. To add it, see [this documentation](https://react.dev/learn/react-compiler/installation).

## Expanding the ESLint configuration

If you are developing a production application, we recommend updating the configuration to enable type-aware lint rules:

```js
export default defineConfig([
  globalIgnores(['dist']),
  {
    files: ['**/*.{ts,tsx}'],
    extends: [
      // Other configs...

      // Remove tseslint.configs.recommended and replace with this
      tseslint.configs.recommendedTypeChecked,
      // Alternatively, use this for stricter rules
      tseslint.configs.strictTypeChecked,
      // Optionally, add this for stylistic rules
      tseslint.configs.stylisticTypeChecked,

      // Other configs...
    ],
    languageOptions: {
      parserOptions: {
        project: ['./tsconfig.node.json', './tsconfig.app.json'],
        tsconfigRootDir: import.meta.dirname,
      },
      // other options...
    },
  },
])
```

You can also install [eslint-plugin-react-x](https://github.com/Rel1cx/eslint-react/tree/main/packages/plugins/eslint-plugin-react-x) and [eslint-plugin-react-dom](https://github.com/Rel1cx/eslint-react/tree/main/packages/plugins/eslint-plugin-react-dom) for React-specific lint rules:

```js
// eslint.config.js
import reactX from 'eslint-plugin-react-x'
import reactDom from 'eslint-plugin-react-dom'

export default defineConfig([
  globalIgnores(['dist']),
  {
    files: ['**/*.{ts,tsx}'],
    extends: [
      // Other configs...
      // Enable lint rules for React
      reactX.configs['recommended-typescript'],
      // Enable lint rules for React DOM
      reactDom.configs.recommended,
    ],
    languageOptions: {
      parserOptions: {
        project: ['./tsconfig.node.json', './tsconfig.app.json'],
        tsconfigRootDir: import.meta.dirname,
      },
      // other options...
    },
  },
])
```


## 切角面板与边框流光

公共样式 `packages/ui/src/styles/hud-panel.css` 和 `packages/ui/src/styles/border-flow.css` 已由入口加载。工作台设置弹窗默认使用圆角细边框。恢复切角时，在 `packages/runtime/src/components/AppearanceSettings.tsx` 中取消 `classNames` 和「面板风格」区域的注释。其他面板可直接使用 `hud-panel`。

```tsx
<section className="hud-panel">面板内容</section>
```

`hud-panel` 保留容器的背景、布局与间距，使用 `::before` 绘制静态四角和边线，
`::after` 绘制白亮光头、青紫拖尾的双束旋转流光；不要在同一容器复用这两个伪元素。
旧 `hud-frame` 类仍作为兼容别名。科技模式显示切角；暗黑科技模式默认每 5 秒循环一圈。
简约模式、明亮模式、设置中关闭「界面动效」或系统开启减少动态效果时不播放流光。

主题色跟随工作台设置的 `--wb-accent`。也可以在面板上覆盖以下变量：

```css
.my-panel {
  --as-border-flow-duration: 7s;
  --as-border-flow-color: #83f5ff;
  --as-border-flow-accent: #b69aff;
  --as-border-flow-head: #ffffff;
  --as-border-flow-width: 3px;
}
```

在面板或祖先设置 `data-border-flow="off"` 可仅关闭该区域的流光，保留静态边框。


## 双项目 HUD 样式维护约定

两个项目各自存放完整 CSS，不跨项目导入，构建和部署互相独立：

| 样式 | Vue 本地文件 | React 本地文件 |
| --- | --- | --- |
| 切角面板 | `src/ui/hud-panel.css` | `packages/ui/src/styles/hud-panel.css` |
| 边框流光 | `src/ui/border-flow.css` | `packages/ui/src/styles/border-flow.css` |

这两对文件保持内容完全一致。修改任一效果时同步修改另一项目的对应文件；
在任一项目运行 `node scripts/check-hud-styles.mjs` 检查是否一致。
按 `hud-panel.css` → `border-flow.css` 顺序加载，项目入口已接入。
主题色优先使用 `--as-hud-primary`，默认兼容 Vue 的 `--primary` 和 React 的 `--wb-accent`。

两边使用方式相同：

```html
<!-- 完整切角面板，自带流光 -->
<section class="hud-panel">内容</section>
<!-- 只增加流光，保留自己的表面样式 -->
<section class="as-border-flow" style="--as-border-flow-cut: 14px">内容</section>
<!-- 可组合使用，只绘制一层流光 -->
<section class="hud-panel as-border-flow">内容</section>
```

React JSX 中使用 `className`。`hud-panel` 占用两个伪元素，`as-border-flow` 占用 `::after`。
两边都支持 `--as-border-flow-duration/color/accent/head/width/cut/state`，
以及面板或祖先的 `data-border-flow="off"`、全局 `data-motion="off"` 和系统减少动态效果。
流光仅在暗黑科技模式下启用；默认双束青紫拖尾、白色光头、5 秒一圈。

## 智能体工作空间

全屏入口采用任务工作台布局，左侧保留最近任务，并提供五个功能入口：

- 工作台：快捷能力入口与最近任务，可直接输入新目标。
- 任务中心：沿用现有会话接口，支持按名称搜索、归入项目、项目筛选、继续对话和删除。
- 项目空间：创建和删除项目，组织相关任务；删除项目不会删除其中的会话。
- 能力库：将现有提示整理为可搜索、可分类的模板，点击后填入输入框，编辑确认后发送。
- 成果库：在对话中保存最新的已完成回答，支持搜索、预览、导出 Markdown 和删除。

项目、归组关系和保存的成果存放于当前浏览器的 `agentstart.workbench.v1`，不代表后端项目或文件管理服务。
会话列表与历史仍需原有宿主的 `appId` 和认证上下文。Copilot 嵌入入口保持原有聊天布局。

导航液态高光、选中标签、移动端导航与工作区布局由 `packages/runtime/src/styles/workspace.css` 管理；
菜单由模块注册信息和应用目录生成，视图由运行时的 `WorkbenchSidebar`、`OpenApplications` 和模块页面负责。
侧栏动效跟随「界面动效」和系统减少动态效果设置。共享 HUD 样式仍由两个项目各自保存。

## 左下角账户气泡卡片

左下角用户入口由 `AccountMenu` 组合 Ant Design `Popover`、`Menu`、`Avatar`、`Tag` 和 `Modal` 实现，
外观设置使用居中显示的 Ant Design `Modal`。样式位于 `packages/runtime/src/styles/account-menu.css`。用户头像与昵称优先读取宿主上下文，
独立模式兼容本地登录快照；气泡卡片不显示 token 等登录凭据。

- 订阅计划：当前不伪造套餐或用量。嵌入模式点击管理入口向宿主发出 `account:open-subscription`。
- 记忆与进化：手动偏好记录保存于当前浏览器 `agentstart.workbench.memory.v1`；尚不自动注入对话。
- 设置面板提供颜色模式、主题色和界面动效选项。
- 意见反馈：本地草稿使用 `agentstart.workbench.feedback.v1`，可导出 Markdown；尚未接入反馈提交接口。
- 退出登录：嵌入模式向宿主发送 `account:logout`，由宿主完成业务退出并调用 SDK 的 `logout()`；
  独立模式清除本地登录快照并刷新，保留项目、偏好和已保存成果。

两个宿主事件均沿用 `chat:event` 的 `{ name, data }` 信封，可在 SDK `onEvent` 中分发至平台账号服务。
未经宿主确认，界面只提示已发出请求，不声称订阅已变更或宿主账号已退出。

## 智能组织

工作台通过 `/chat/#/organization` 进入消息、待办、通讯录和个人智能体设置。旧个人助理链接会自动定位到组织待办。使用宿主登录身份连接组织后端，消息、任务、草稿与授权在服务端保存。详见[智能组织集成说明](apps/workbench/src/features/organization/README.md)。

### 新建任务的创作类型与组件插槽

`WorkspaceModule.creationModes` 注册 `/chat` 空白任务页的创作类型；Agent 固定排在首位，其他标签完全来自启用的模块。模块可注册多个类型（例如 studio 的图片与视频）。注册表拒绝重复 ID、保留 ID `agent` 和跨模块页面目标。

```tsx
creationModes: [{
  id: 'my-module-create', label: '我的创作', title: '从想法开始',
  placeholder: '描述需求…', icon: <MyIcon />, order: 40,
  pageId: 'my-module-page', actionLabel: '进入创作',
  defaults: { ratio: '9:16' },
  toolbar: () => import('./CreationToolbar'),
  suggestions: () => import('./CreationSuggestions'), // 可选：输入框下方插槽
  buildSearch: ({ draft, values }) => ({ prompt: draft, ...values }),
}]
```

两个插槽均接收 `CreationSlotProps`：`draft`、`setDraft`、`values`、`setValue(key, value)`。类型定义见 `packages/sdk/src/creation.ts`。插槽由壳层创建稳定的懒加载组件，任务页负责加载状态与错误隔离。操作栏中的非提交按钮须声明 `type="button"`。不要在注册文件静态导入大型编辑器或控制面板。

任务页按类型分别保存本次页面中的草稿和参数，切换标签不会互相覆盖。页面下方分类、样例、常用方案复用模块的 `homeContent`，无需在任务页添加分类判断。`buildSearch` 将输入和参数传给模块页面；目标页应验证 URL 参数。不要把敏感信息或大文件放入 URL，附件接入时应另行使用上传服务和文件 ID。

当前图片/视频入口携带描述、比例、风格和时长直接提交创作会话；数字人入口携带口播、模板和比例提交方案会话，各入口也提供完整编辑器。它们沿用现有模块能力，不在入口模拟调用未接入的生成模型。发布时 `WORKSPACE_MODULES` / `WORKSPACE_EXCLUDE_MODULES` 同时裁剪模块的标签、插槽及代码。

### Agent 模块技能注册

Agent 输入框的“技能”来自各模块 `WorkspaceModule.agentSkills`，独立于首页推荐应用、常用方案与创作标签。每个模块维护自己的 `agent-skills.json`，在 `index.tsx` 导入并设置 `agentSkills` 即可。现已接入 MES、APS、ERP、工程、图片视频工作室和数字人的细分技能。

每项技能提供 `id`、`title`、`description`、`category`、`instructions`（处理方式）、`inputHint`（所需资料）、`pageId`，可选 `order`。`pageId` 必须属于注册模块；ID 在模块内唯一，汇总后的标识为 `模块ID:技能ID`。分类从注册数据生成，模块裁剪会同步删除技能与分类。

技能选择支持搜索、查看详情、多选、取消与清空，选择按会话隔离。发送时通过现有 ChatInput.inputs → provider.data.selected_skills 传递所选技能的标识、来源及说明，用户原始消息保持独立。服务端需消费该上下文才能据此执行；这些前端描述不是服务端 Skill 实体或可执行工具的自动注册，生产系统的工具绑定、数据访问和写入权限仍由后端配置控制。

### 工作台页面视觉规范

任务、项目、成果与能力库使用 `PageFrame` 和 `packages/ui/src/collection-pages.css`：页面标题、说明和主操作置于页头，分类标签、搜索筛选、结果数量与内容区依次排列。列表页区分“尚无内容”和“筛选无结果”，后者提供清空条件的操作。明亮主题保留白色页面画布，辅助容器用中性浅灰；暗黑主题继续使用原有配色变量。

业务模块页面使用 `business-page`，页头使用 `DemoHeading` / `business-heading`，面板与控件使用 `demo-styles.ts`，保持统一的间距、边框、圆角与全宽布局。表格、甘特图和编辑器保留各自的信息密度。能力库直接读取已启用模块的技能，详情页通过公共 `AgentSkillActionsContext` 创建带有所选技能的新任务，不依赖 chat 模块内部组件。

### Studio 创作工作室

`modules/studio/src/Page.tsx` 使用 Ant Design 的 Form、Input.TextArea、Tabs、Segmented、Select、Upload、Button 和 Modal 构建统一的图片 / 视频 / 分镜创作界面。标题与说明合并为紧凑单行，桌面展示参数与大幅预览双栏；窄屏通过“创作设置 / 作品预览”切换工作区。

效果参考由同模块 `references.ts` 维护，包含图片、分类、构图位置、比例、风格和提示词。点击参考会带入相应创作参数，图生视频也会设置参考首帧。提交创作后进入共用会话，可在会话中取消执行、继续修改或恢复旧版本参数；历史记录保留当次参数和参考样片，可回看、放大并下载原始样片。自定义素材通过 Ant Design Upload 在本地预览，不会发起上传请求。当前模块仍是演示模式，不会调用生成模型；页面裁切与滤镜不会写入下载的原始文件。


### 应用分层菜单与操作记录

模块可声明 `applicationGroup: { label: '应用名称' }`，左侧只出现一个应用父菜单，其下自动列出模块的功能页面。首次打开任一功能会加入应用菜单；关闭父菜单会关闭该应用的全部入口，保留任务记录。多个功能共用一个页面时，可声明 `functions: [{ id: 'inventory', label: '库存管理', pageId: 'erp', search: { view: 'inventory' } }]`，功能目标必须属于当前模块。未发布的模块不贡献菜单。

模块通过 `packages/sdk/src/operation-history.ts` 的 `useModuleHistory(moduleId, pageId)` 接入统一记录：异步操作调用 `start` 后用 `complete` / `fail` / `cancel` 结束；同步操作可调用 `record`。仅在提交、生成、试算、确认、导出等实际操作时记录，切换菜单、筛选和编辑草稿不会刷屏。现已接入工作室预览、APS 排产、MES 执行与检验、ERP 分析与草稿、工程分析与报价及数字人导出。记录包含输入、结果、状态与时间，与服务端聊天会话合并展示在最近任务和任务中心。

应用操作记录目前保存在当前浏览器的 localStorage，最多保留最近 100 项、每项最近 60 条消息与小型参数快照；总量约 2 MB，超过时淘汰最旧记录。存储不可用时仅保留在本次会话并提示。聊天记录继续使用现有服务端会话；本次没有新增操作历史后端或跨设备同步。页面刷新后未完成的本地操作标记为已中断。

支持恢复的模块提供 `snapshot` 并声明 `resumable: true`，从记录页“继续操作”通过 `record` 查询参数恢复输入，在同一记录追加后续输入与结果。目前工作室、APS、ERP 分析及使用内置形象的数字人项目支持恢复；业务写入不会自动重放，其他记录提供“打开应用”。数字人的自定义上传图片不写入操作快照。模块被裁剪后，历史文本仍可查看，原应用入口不可用。新模块无需直接引用壳层、聊天模块或其他业务模块。


### 创作会话与模块消息组件

新建任务入口为 `/#/chat`。Agent 发送、图片/视频/数字人提交和任务列表统一进入 `/#/conversation`：Agent 使用 `task` 参数，应用操作使用 `record` 参数。旧的 `/#/chat?record=…`、`/#/tasks/record?id=…` 自动替换跳转到新地址。所有会话只由 `modules/chat/ConversationPage.tsx` 渲染整页布局，底层复用 `ConversationPanel.tsx` 的 Ant Design X Bubble 列表和 XMarkdown 文本渲染。Agent 继续使用原有服务端传输，创作会话目前使用浏览器操作记录适配器。每轮结果保存独立的结构化消息块，继续修改只追加新一轮，不覆盖旧结果。支持取消、失败后重试、刷新恢复、编辑旧版本与沿用旧参数；离开编辑器不会中断已提交的会话任务，刷新后未完成的本地任务标记为中断，不会自动重放。

模块在 `WorkspaceModule.conversations` 中注册 `{ id, pageIds, load }`。ID 自动命名为 `模块ID:扩展ID`，目标页面必须属于当前模块；`load` 懒加载 `ConversationRuntime`，包含可选 `Result`（特殊结果组件）、可选 `Toolbar`（输入框底部参数插槽）、`placeholder` 和 `execute`。`execute({ input, snapshot, pageId, initial, signal })` 返回 `{ text, snapshot, data }`。接真实模型时应在模块内替换 execute，并响应 AbortSignal；共用聊天壳层不引入业务模块代码。结果块当前协议为 `{ renderer: 'studio:creation', version: 1, data: {...} }`；持久化仅保存可序列化参数和素材标识，不保存组件函数、上传文件或临时 URL。结果组件须验证数据并兼容旧版本。

表单通过 `useCreationConversation(moduleId, pageId)(title, input, snapshot)` 提交并跳转。新建任务的动态标签可注册 `CreationMode.conversation: { id, buildSnapshot }`，直接生成会话，同时保留完整编辑器入口。会话内的参数变更保留在输入栏，提交后才形成新一轮；点击结果卡“编辑这一版”恢复该版本快照，“沿用这一版参数”只切换下一轮参数，均不会执行业务操作。数字人口播在会话里按完整文案替换，图片视频的修改描述追加为下一轮要求。生图、生视频和数字人调用已配置的应用；未接入的演示场景保留样片提示。

Agent 消息渲染也支持内容对象 `{ text, blocks: [{ renderer, version, data }] }`，便于后续服务端结构化消息适配。只加载已安装模块注册的渲染器；消息正文中的 HTML 或组件名称不会执行任意业务组件。现有服务端流仍沿用原有文本协议，此次没有改造其传输端点。模块被裁剪后，文字历史仍可查看，缺失组件不会导致整个面板崩溃。模块组件加载和渲染失败有独立降级；运行时加载失败可在下一次提交时重试。


统一会话页使用同一个标题区、消息滚动容器和底部悬浮输入区。`ConversationInput.tsx` 是唯一的 Sender 外观组件，`Composer.tsx` 和 `CreationComposer.tsx` 仅适配 Agent / 模块参数及提交方式，不各自维护页面。悬浮区无横向分隔线，使用 ResizeObserver 根据输入框实际高度给消息区留出滚动空间，展开输入或模块工具栏不会遮住末条消息。Agent 首次生成服务端会话 ID 后，地址自动转为可刷新恢复的 ID，保留当前 SDK 会话以避免中断流式请求。

图片和视频共用 `@agentstart/ui/ArtifactMedia` 的 `MediaResult`。普通插件返回 `data.files: [{ artifactId, kind, url }]` 即可，不必注册 `Result`。自定义交互可通过 `onEdit`、`onReuse` 和 `actions` 增加底部操作。进度使用 `onProgress` 或 `task_card` / `task_status`；不要把进度、参数面板或临时资源写入回答正文。数字人标题与字幕由后端合成，原片和 SRT 在更多操作中下载。
