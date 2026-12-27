# 工作台 workspace 与业务包

## 源码基座 0.1.1

平台仓库的 `frontend/starter.mjs` 支持创建和升级。保留 `starter.lock.json`。更新单元为 `packages/`、`tooling/module-build/`、`apps/workbench/src/` 和 `apps/workbench/features.json`。客户代码放在 `apps/workbench/product/` 或根目录 `modules/`。应用装配清单 `apps/workbench/modules.json` 归客户维护。

在 `apps/workbench/product/config.tsx` 设置页面标题、品牌、Logo、侧栏底部和视图覆盖。例如 `pages: { home: () => import('./HomePage') }` 只替换首页视图，保留原页面 ID、路径、菜单与贡献。入口按 URL 选择工作台或 `?mode=Copilot`，受管 iframe 等宿主握手完成后再加载对应界面。只有工作台加载模块清单和侧栏。

简单项目可直接新增源码模块，无需创建 workspace 包。在 `apps/workbench/product/modules/orders/index.tsx` 声明模块，同目录创建默认导出 React 组件的 `Page.tsx`。

```tsx
import type { WorkspaceModule } from '@agentstart/sdk/modules'

export default {
  id: 'orders',
  pages: [{
    id: 'orders', path: '/orders', label: '订单管理', description: '浏览采购订单',
    icon: <span>订</span>, load: () => import('./Page'),
  }],
} satisfies WorkspaceModule
```

在 `apps/workbench/modules.json` 数组中追加 `{"id":"orders","entry":"./product/modules/orders/index.tsx"}`。目录名与 ID 保持一致，ID 使用小写字母开头，可带数字和连字符。需要其他模块时，在清单与声明中同步添加 `dependsOn`。本地模块也支持构建裁剪和独立预览。使用 `pnpm dev:module --module orders` 验证。文件监听额度不足时设置 `VITE_USE_POLLING=true`。

本地模块的相对导入应留在自己的目录内。使用工作台声明的 SDK、UI、Client 和聊天包公开入口。使用其他业务包的组件时，在工作台安装该包，并将它的模块 ID 加到 `dependsOn`。运行 `pnpm check:modules` 检查包和本地模块的导入边界。

精简版保留 chat 和七个基础功能。首次运行 `pnpm install --no-frozen-lockfile`，随后可执行 `pnpm test:modules`、`pnpm test` 和 `pnpm build`。没有业务应用时，应用中心提供能力库入口。没有模块技能时，能力库直接展示提示模板。下文中涉及演示业务的命令适用于完整工程。


前端采用 pnpm workspace。同一仓库中，工作台是装配应用；业务模块是可独立开发、构建和发布的 React 包。工作台统一部署，也支持在其他 React 应用中直接嵌入业务组件或聊天窗口。

## 目录与依赖方向

```text
react-antdx-chat/
├── apps/
│   ├── workbench/             # 正式入口、Vite 配置、public
│   │   ├── src/features/      # 首页、应用中心、能力库、任务、组织、项目、成果
│   │   ├── features.json      # 主应用内置功能清单
│   │   └── modules.json       # 可安装的业务包与共享聊天包
│   └── module-playground/     # 单模块开发与聊天组件接入预览
├── packages/
│   ├── sdk/                   # 模块协议、导航、Context、工作台公共 hooks
│   ├── client/                # Agent API、会话、宿主桥、现有存储适配
│   ├── ui/                    # 共用展示组件、主题、Tailwind 样式
│   ├── chat/                  # 聊天页面注册、输入框、消息面板、ChatWindow、Copilot
│   └── runtime/               # WorkspaceProvider、Workbench、注册表、布局和服务装配
├── modules/<name>/            # 每个业务模块自己的 package.json、tsconfig、src
├── tooling/module-build/      # 构建、发布裁剪、独立预览命令
└── scripts/                   # 现有领域测试、包边界检查和发布产物验证
```

依赖方向为 `sdk ← client ← ui/chat ← runtime`，具体依赖以包的 peerDependencies 为准。业务模块只引用 SDK、UI 或聊天的公开接口，不引用 runtime、应用入口、主应用 features 或其他包源码。首页、应用中心、能力库、任务、组织、项目和成果由主应用拥有，不是业务包的依赖。共用的任务服务、导航、会话和记录能力通过 SDK 接口提供。SDK 保留现有公共状态 hooks 和本地记录实现，后续可以在保持接口兼容的前提下替换存储。

React、React DOM 和跨包共享能力使用 peerDependencies，开发时用 workspace devDependencies 链接。库构建将 peers 外置，避免打包多份 React 或 Context。`exports` 明确列出公开入口，没有允许任意内部文件访问的通配符。

## 使用命令

在 workspace 根目录执行：

```sh
pnpm install
pnpm dev                                  # 完整工作台；默认端口 5073
pnpm dev:module                           # 优先预览短剧，其次是首个业务模块，精简版回退到聊天
pnpm dev:module --module short-drama       # 只装配此业务模块、必需依赖和主应用基础功能
pnpm dev:module --module mes               # 自动装配 APS，可从 MES 内点击跳转
pnpm --filter @agentstart/module-erp dev   # 从业务包启动开发预览
pnpm --filter @agentstart/module-erp test
pnpm --filter @agentstart/module-erp typecheck
pnpm --filter @agentstart/module-erp build

pnpm check:modules                        # 导入方向、公开路径、声明依赖、循环依赖
pnpm test                                 # 领域模型与模块协议测试
pnpm lint
pnpm build                                # 全部类型检查 + 正式应用，产物仍为根 dist/
pnpm build:packages                       # 按依赖顺序生成所有包的 JS、声明、CSS
pnpm test:packages                        # 验证构建包在普通消费项目中的实际使用
```

单个包首次构建前，需要先生成它依赖的工作区包产物。例如 `pnpm --filter @agentstart/module-erp... build` 会连同依赖一起构建。共享包的修改在开发服务器中直接热更新，不要求先运行库构建。根目录 `.env`、`.env.<mode>`、现有 `/chat/` base 和 `/chatapi` 代理继续生效。

## 一个模块的组成

以短剧为例：

```text
modules/short-drama/
├── package.json               # @agentstart/module-short-drama
├── tsconfig.json
└── src/
    ├── index.tsx              # 工作台注册入口，页面仍然懒加载
    ├── components.ts          # 公开 React 组件入口
    ├── Page.tsx
    ├── model.ts
    ├── assets/
    └── style.css
```

现有文件名在迁移中保留，新增大型模块可继续按 pages、components、services、hooks、model 分目录。领域测试仍集中放在根 scripts，业务包的 test 命令选择相应测试；没有领域测试的展示包执行类型检查。

包的 `agentstart.id` 和 `agentstart.dependsOn` 定义模块身份和必需的业务模块依赖，注册入口从 package.json 读取，避免两套依赖声明漂移。`dependsOn` 也可以表示必须存在的目标页面，不等同于 JavaScript 包依赖。例如 MES 必需跳转到 APS，所以产品装配时仍要求安装 APS。真正引用其他包代码时，还必须声明相应 peerDependencies。

## 工作台装配

主应用通过 `features.json` 注册本地基础功能，通过自身 package.json 安装独立业务包。`apps/workbench/modules.json` 可以列出源码模块、已安装的包和共享聊天入口：

```json
[
  { "id": "chat", "package": "@agentstart/chat" },
  { "id": "erp", "package": "@agentstart/module-erp" }
]
```

完整版的 modules.json 默认包含全部业务包，features.json 的本地入口始终装配。工作台和独立预览都从 `apps/workbench` 解析安装包，只需在工作台声明业务依赖。编辑任一清单或模块 package.json 时重启发现流程，普通源码修改使用 HMR。模块仍贡献 `pages`、`homeContent`、`agentSkills`、`creationModes`、`conversations`、多页应用菜单和懒加载插槽。

预览与工作台复用 `WorkspaceProvider` 和 `WorkspaceOutlet`。预览启动时若 URL 没有 hash，会进入所选模块的第一个页面。已有深链、查询参数、前进后退和页面插槽均沿用工作台行为。失效链接可以返回预览起始页。右侧 ChatWindow 单独演示受控消息。

继续支持裁剪：

```sh
WORKSPACE_MODULES=chat pnpm build          # 只发布内置功能和聊天
WORKSPACE_MODULES=erp pnpm build
WORKSPACE_MODULES=mes,aps pnpm build
WORKSPACE_EXCLUDE_MODULES=studio,mes,aps,engineering pnpm build
```

home、applications、skills、tasks、organization、projects、artifacts 是主应用内置功能，构建时始终保留。chat 是必需的共享聊天包。正式构建需要显式列出业务依赖，例如只选 mes 会报告缺少 aps。未知模块、循环依赖、同时选中和排除同一模块、直接带入已排除包都会报错。根类型检查仍覆盖所有包。Tailwind 扫描跳过被排除模块的目录。图片和视频放在业务包 assets 中，以静态 import 参与构建，随模块一同裁剪。

## 主应用与可复用运行时

主应用入口消费构建插件合并后的清单，包含本地基础功能和已选择的业务包：

```tsx
import { Workbench } from '@agentstart/runtime';
import modules from 'virtual:workspace-modules';

<Workbench modules={modules} />
```

`virtual:workspace-modules` 属于本项目的 Vite 装配入口，不是公共 npm 包。其他业务包不导入主应用的 features。需要在外部 React 应用里嵌入业务页面或聊天窗口时，使用下面的公共包接口；需要完整工作台时，使用本主应用，或在自己的宿主中注册基础页面。

运行时包继续公开 Workbench 和 WorkspaceProvider，但不持有本项目的首页、任务中心等业务页面。它负责布局、导航和服务装配，基础页面由宿主选择。

有样式的共享包和业务包导出 `style.css`；消费发布包时导入对应 CSS。工作区开发使用 source 条件；pnpm pack/publish 通过 publishConfig.exports 移除 source 条件，只暴露 dist 中的 ESM、声明和 CSS，见 [pnpm 文档](https://pnpm.io/package_json#publishconfig)。UI 样式包已生成工作区使用的 Tailwind 工具类；全局基础样式和 reset 由宿主统一安排。

## 直接嵌入业务组件

```tsx
import { ConfigProvider } from 'antd';
import { WorkspaceProvider } from '@agentstart/runtime';
import shortDrama from '@agentstart/module-short-drama';
import { Page as ShortDramaPage } from '@agentstart/module-short-drama/components';
import { ChatWindow } from '@agentstart/chat/components';
import '@agentstart/ui/style.css';
import '@agentstart/chat/style.css';
import '@agentstart/module-short-drama/style.css';

const modules = [shortDrama];
export default function EmbeddedEditor() {
  return <ConfigProvider><WorkspaceProvider modules={modules}>
    <ShortDramaPage />
    <div style={{ height: 500 }}><ChatWindow /></div>
  </WorkspaceProvider></ConfigProvider>;
}
```

WorkspaceProvider 提供导航、目录、会话、任务和生成服务，不渲染侧栏或工作台布局。业务页面内部的导航目标必须包含在所提供的模块列表中；需要完整返回首页、任务和聊天页面时，由宿主提供这些基础页面，并安装 chat 及其他必需业务包。主应用已内置这些基础页面。当前导航继续使用 URL hash，嵌入已有路由的应用时需要协调 hash 所有权。

`generateText` 可注入业务使用的文本生成函数，`loadHomeContent` 可替换首页目录接口。具体授权、租户和业务校验仍由服务端执行。

## 聊天窗口作为组件使用

```tsx
import { ChatWindow } from '@agentstart/chat/components';
// 也可使用更聚焦的入口：import ChatWindow from '@agentstart/chat/ChatWindow';

<ChatWindow />
```

放在 WorkspaceProvider 或 AgentSessionProvider 内时，ChatWindow 自动复用同一会话；其他位置则创建自己的 Agent 会话，沿用现有 `/chatapi/agent-start` 传输、URL appId/appCode、宿主桥和认证规则。它不要求工作台导航。容器需要给出可用高度。

希望由业务完全管理消息、后端和请求状态时，使用受控模式：

```tsx
const [messages, setMessages] = useState<ThreadMessage[]>([]);
<ChatWindow
  messages={messages}
  loading={requesting}
  onSend={text => sendToBusinessBackend(text)}
  onCancel={cancelRequest}
  toolbar={<YourBusinessToolbar />}
/>
```

`messages` 与 `onSend` 必须一起提供。受控模式不会创建内置 Agent 传输；流式更新、错误消息和请求取消由宿主维护。`dark` 可显式指定外观，不传时继承外层 Ant Design 主题。

更细粒度组件也从 `@agentstart/chat/components` 导出：ConversationInput、ConversationPanel、ConversationPage、Copilot、AgentSessionProvider 和 useAgentSession。ConversationInput 是纯输入组件；ConversationPanel/ConversationPage 使用导航及业务结果扩展，应放在 WorkspaceProvider 内。ChatWindow 提供通用文本与 Markdown；业务结构化结果的继续编辑/复用仍通过 ConversationPanel/ConversationPage 处理。

## 新增与发布模块

1. 在 modules 下建立独立包，声明 package.json、tsconfig 和 SDK/UI peers，开发依赖使用 workspace 协议。
2. 注册入口只包含元数据和懒加载页面；components 入口导出需要复用的组件。不要向外暴露 store、内部 model 或任意源码路径。
3. 在工作台应用声明包依赖，在 modules.json 中登记安装信息，运行 pnpm install。
4. 运行包测试、边界检查、完整构建和裁剪构建。
5. 需要 npm 分发时先构建依赖，再在业务包目录运行 pnpm pack；prepack 会重新构建当前包。确认产物后再发布到实际使用的私有 registry。

本次没有执行 npm 发布，也没有引入远程模块安装或独立部署运行时。
