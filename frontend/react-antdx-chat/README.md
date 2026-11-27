# React Ant Design X Chat

## 工作台模块化开发

全屏工作台已拆分为 `shell`（外壳）、`platform`（公开契约）和 `modules`（业务模块）。各模块通过 `src/shell/registry.ts` 注册菜单、路由及懒加载入口，统一构建、部署。

新增用户管理、ERP、MES 或排程板块的示例与依赖规范见 [业务模块架构](docs/module-architecture.md)。当前阶段使用源码模块，不要求独立部署，也没有远程插件安装机制。

验证命令：`pnpm check:modules`、`pnpm test:modules`、`pnpm lint`、`pnpm build`。

## ERP 智能体工作台

新增多应用入口：`/chat/#/applications`。现有 ERP 加上创作工作室、MES、APS、CAD 报价与工艺，共 18 个业务场景，可搜索、收藏和切换。详细场景、产品参考、演示边界和扩展方式见 [多应用工作台说明](docs/application-scenarios.md)。新增规则测试：`pnpm test:scenarios`。

图纸制造智能体 `/chat/#/engineering` 已提供“图纸 → 特征复核 → 工艺 → 报价”的连续 AI 协作原型，支持对话调整批量/材料、图纸高亮、人工确认、停止重试、报价版本对比与 CSV 下载。仍为本地规则演示，详见 [模块说明](src/modules/engineering/README.md)；运行 `pnpm test:engineering` 验证流程约束。

侧栏「ERP 智能体」或 `/chat/#/erp` 可打开 ERP 模块，包含经营概览、库存、供应商、销售订单、采购订单和客户管理。业务记录支持搜索、状态筛选、详情及演示分析，可生成仅在当前会话中保留的建议草稿。

当前使用虚构数据和本地规则，不调用 JH_ERP 接口。源码结构、业务对照和后续接入边界见 [ERP 模块说明](src/modules/erp/README.md)。运行 `pnpm test:erp` 验证演示规则与筛选。

## 宿主项目接入

宿主只需引入 `public/chat-frame.js`。脚本加载后仅注册 `window.BootSchoolChat`，不会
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

公共样式 `src/styles/hud-panel.css` 和 `src/styles/border-flow.css` 已由入口加载。首页能力卡片和外观设置抽屉使用
同一套切角装饰；其他卡片、面板可直接复用：

```tsx
<section className="hud-panel">面板内容</section>
```

`hud-panel` 保留容器的背景、布局与间距，使用 `::before` 绘制静态四角和边线，
`::after` 绘制白亮光头、青紫拖尾的双束旋转流光；不要在同一容器复用这两个伪元素。
旧 `hud-frame` 类仍作为兼容别名。科技模式显示切角；暗黑科技模式默认每 5 秒循环一圈。
简约模式、明亮模式、设置中关闭「流光动效」或系统开启减少动态效果时不播放流光。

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
| 切角面板 | `src/ui/hud-panel.css` | `src/styles/hud-panel.css` |
| 边框流光 | `src/ui/border-flow.css` | `src/styles/border-flow.css` |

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

导航液态高光、选中标签、移动端导航与工作区布局由 `src/workspace.css` 管理；
菜单定义在 `src/lib/workspaceNavigation.tsx`，视图分别由 `WorkbenchSidebar` 和 `WorkbenchHub` 负责。
液态动效跟随科技模式、流光开关和系统减少动态效果设置；共享 HUD 样式仍由两个项目各自保存。

## 左下角账户气泡卡片

左下角用户入口由 `AccountMenu` 组合 Ant Design `Popover`、`Menu`、`Avatar`、`Tag` 和 `Modal` 实现，
外观设置使用居中显示的 Ant Design `Modal`。样式位于 `src/account-menu.css`。用户头像与昵称优先读取宿主上下文，
独立模式兼容本地登录快照；气泡卡片不显示 token 等登录凭据。

- 订阅计划：当前不伪造套餐或用量。嵌入模式点击管理入口向宿主发出 `account:open-subscription`。
- 记忆与进化：手动偏好记录保存于当前浏览器 `agentstart.workbench.memory.v1`；尚不自动注入对话。
- 设置：打开原有工作台外观面板，统一管理主题、科技切角与流光。
- 意见反馈：本地草稿使用 `agentstart.workbench.feedback.v1`，可导出 Markdown；尚未接入反馈提交接口。
- 退出登录：嵌入模式向宿主发送 `account:logout`，由宿主完成业务退出并调用 SDK 的 `logout()`；
  独立模式清除本地登录快照并刷新，保留项目、偏好和已保存成果。

两个宿主事件均沿用 `chat:event` 的 `{ name, data }` 信封，可在 SDK `onEvent` 中分发至平台账号服务。
未经宿主确认，界面只提示已发出请求，不声称订阅已变更或宿主账号已退出。

## 个人助理交互演示

工作台右上角机器人图标进入 `/chat/#/assistant`。首次进入显示演示消息气泡，助理页面的「模拟收到新任务」可再次触发新任务、未读计数和气泡。支持按状态筛选、搜索、接单、确认单据、填写解决方案、退回任务及查看协作时间线。移动端通过列表和详情切换查看。

数据为虚构演示，任务、草稿及处理记录保存在当前浏览器 `agentstart.assistant.demo.v1`，尚未接入跨人员任务分配、服务端推送或真实单据操作。浏览器存储不可用时会提示仅保留本次会话数据。入口位于 `src/shell/AssistantEntry.tsx`，页面位于 `src/modules/assistant/`，演示状态位于 `src/platform/assistant.ts`。
