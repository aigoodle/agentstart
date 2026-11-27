# 工作台业务模块架构

本工作台采用“模块化业务系统 + 构建时注册”的方式。模块随主应用一起构建、发布，不涉及远程代码安装、iframe 子应用或微前端运行时。

## 当前实现

```text
src/
├── App.tsx                         # 装配入口
├── shell/
│   ├── registry.ts                 # 安装模块的唯一清单、稳定的懒加载入口
│   ├── WorkbenchLayout.tsx         # 顶栏、导航、页面与插槽容器
│   ├── ModuleOutlet.tsx            # 按需加载、错误隔离
│   ├── useWorkspaceRouter.ts       # URL 导航和浏览器历史
│   └── WorkspaceServicesProvider.tsx # 现有服务的装配与适配
├── platform/
│   ├── modules.ts                  # 模块及页面契约、装配校验
│   ├── navigation.ts               # 业务页面使用的导航契约
│   ├── workspace.ts                # 现有任务、项目、成果的公开能力契约
│   ├── services.ts                 # 现有工作台能力的 React 接口
│   └── ui/                        # 现有工作台的共用展示组件
└── modules/
    ├── home/
    ├── tasks/
    ├── projects/
    ├── skills/
    ├── artifacts/
    └── chat/                       # 聊天页面、输入框、会话、顶栏动作
```

`components/` 中保留现有共用展示组件；`lib/` 中保留宿主通信、聊天传输、外观和本地存储适配器。Copilot 继续复用原有聊天传输。业务页面不直接引用这些内部适配器；目前只有聊天模块、能力模板有明确列出的兼容入口。

当前模块是源码模块，尚未拆成独立 workspace 包。所有页面继续使用同一套 React、Ant Design、样式入口和发布命令。后续有独立包需求时，可以保持公开入口不变，再迁移到 workspace 包，避免在静态页面阶段先引入包构建和发布流程。

## 新增一个业务模块

以用户管理为例，在 `src/modules/users/` 新建以下文件。

`Page.tsx`：

```tsx
export default function UsersPage() {
  return <section className="p-6"><h1>用户管理</h1></section>;
}
```

`index.tsx`：

```tsx
import { TeamOutlined } from '@ant-design/icons';
import type { WorkspaceModule } from '../../platform/modules';

export default {
  id: 'identity',
  pages: [{
    id: 'users',
    path: '/identity/users',
    label: '用户管理',
    description: '管理成员与账户',
    icon: <TeamOutlined />,
    load: () => import('./Page'),
  }],
} satisfies WorkspaceModule;
```

然后在 `src/shell/registry.ts` 中导入该模块，并加入 `createModuleRegistry([...])` 的模块清单。无需修改 `App.tsx`、布局或侧栏，也无需扩展固定的菜单枚举。

一个业务模块可以声明多页，例如 MES 可以注册 `/mes/orders`、`/mes/reporting`；其内部可以继续按 `pages/`、`components/`、`services/`、`hooks/`、`types/` 分目录。当前路由按注册的完整路径匹配，每个可直接访问的页面都应注册，不提供隐式嵌套路由或动态路由参数匹配。

## 模块契约

- `id`：模块或页面的稳定标识，分别全局唯一。
- `pages`：模块提供的页面；模块与菜单不是一一对应关系。
- `path`：唯一完整路径，不包含 query 或 hash。
- `menu: false`：可以访问，但不出现在导航菜单，例如聊天页面。
- `load`：懒加载页面，默认导出一个无必需 props 的 React 组件。
- `footer`、`actions`、`heading`：可选的懒加载插槽，分别用于底部区域、顶栏操作、顶栏标题。
- `dependsOn`：必需的其他模块 ID。装配时校验依赖存在且无循环；这不是自动安装或初始化顺序协议。
- `badge`：现有任务、项目、成果计数的可选展示标识，普通业务模块可以不使用。

组件身份在启动装配时创建，不能在渲染函数中重新调用 `lazy()`。页面或插槽异常由对应边界兜底，菜单仍可导航到其他板块；模块加载失败时可刷新重试。

## 依赖与状态

业务模块依赖 `platform` 的公开契约。新的 ERP/MES 页面不必使用现有任务、聊天或成果服务；它们可以只使用导航和自己的服务。`WorkspaceServices` 是现有工作台页面的能力集合，不是所有业务模块必须接入的全局业务状态。

跨模块代码引用只能走对方 `index.ts` / `index.tsx` 的公开入口，不能深入引用其内部页面、hooks、store。`platform` 不能反向引用 `modules`、`shell` 或 `lib`；模块不能引用 `shell`。

页面自己的弹窗、搜索、预览状态由页面持有，离开页面后销毁。需要分享、刷新恢复或跨页面传递的状态写入地址参数，例如项目进入任务中心：

```tsx
import { useWorkspaceNavigation } from '../../platform/navigation';

const { navigate, location } = useWorkspaceNavigation();
navigate('tasks', { project: projectId });
const projectIdFromUrl = location.search.get('project');
```

聊天会话、草稿和请求状态由聊天模块 Provider 持有，在菜单切换期间保留；刷新页面后的会话恢复仍遵循原有聊天逻辑，草稿没有新增持久化。任务搜索输入更新使用 replace，不为每次按键添加浏览器历史。

采用 hash 路由，例如 `/chat/?hostBridge=1#/tasks?project=xxx`。保留宿主 query 和 Vite base，静态服务器不需要配置业务路径回退。未知路径显示找不到页面，用户仍可使用导航。

项目和成果仍通过原有 localStorage 适配器保存；本次没有改成服务端存储。要接入后端，应实现 `WorkspaceRepository` 并在装配层替换，异步能力届时应显式调整契约与加载状态，不能假装同步保存已经成功。

## 与服务端、智能体的边界

本次落地范围是前端工作台，没有新增 ERP/MES 后端、工具执行服务或在线插件市场。

后续服务端建议按业务域组织模块，并由统一应用启动装配：

```text
业务页面 → 业务 API → 业务应用服务
智能体运行时 → 工具适配层 → 同一业务应用服务
```

业务模块拥有业务规则、数据访问、事务和明确的公开服务接口。工具适配层负责参数 schema、调用上下文、结果转换，不复制一套业务规则。权限、租户范围、校验和审计由服务端执行，前端菜单展示不能替代后端授权。提交排程等写操作沿用平台实际的审批规则。

工具不必与页面一一对应，也不强制为每个模块开启 AI 功能。当前只注册可信的本地代码；以后引入第三方可执行插件时，再设计进程隔离和插件权限边界。

## 验证

```sh
pnpm check:modules    # 检查模块、平台、外壳的导入方向和公开入口
pnpm test:modules     # 校验多页面扩展、冲突、依赖、地址编码
pnpm lint
pnpm build
```

边界检查覆盖静态 import/export 和字符串形式的动态 import。它不是沙箱，不提供第三方代码的安全隔离。新增模块需同时通过检查并人工审查 `dependsOn` 与业务边界。
