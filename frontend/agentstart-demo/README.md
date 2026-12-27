# AgentStart Vue 管理基座

Vue 3、Vue Router、Pinia、TypeScript、Vite。工程带有 `vendor/` 组件包和锁文件，可以放在平台仓库外独立开发。以下命令已用 Node 24 和 pnpm 12 验证。

## 先运行，再改业务

在本项目或解压后的项目根目录执行。

```bash
pnpm install --frozen-lockfile
pnpm dev:mock
```

打开终端显示的地址，使用 **admin / 123456** 登录。Mock 模式默认端口为 5173。采购、库存、工单使用浏览器本地数据，无需业务服务器，刷新可恢复。三个示例彼此独立，采购验收入库只更新采购单状态。

点击左下角头像或姓名，选择「设置」打开工作台设置。移动端先展开左上角导航，再点击底部账号。明亮、暗黑、跟随系统、科技或普通风格、主题色与界面动效即时生效，保存在当前浏览器。账号菜单还提供退出确认。认证适配器可返回 `user.avatar`，无头像时显示姓名首字。

1. 在 `src/product/config.ts` 修改产品 `id`、名称、Logo、接口前缀和认证。给每个产品设置独立、稳定的 ID。
2. 在 `src/product/modules.ts` 导入并排列需要的模块。移除某个模块的导入和数组项后，它的菜单、路由、搜索和主面板入口会一起消失。
3. 在 `src/modules/` 编写业务。每个示例目录都包含页面、数据模型、测试和接入说明。用 `pnpm test` 运行测试，`pnpm build` 执行模块依赖检查、Vue 类型检查和生产构建。部署时为 HTML5 History 路由配置入口回退，保留 API 和聊天资源的代理规则。

## 选择一份模板

已经拿到独立工程的团队可跳过本节。持有平台源码时，从仓库根目录创建新项目，选择下面一条命令。目标目录应尚不存在。去掉 `--apply` 可以预览。

```bash
# 登录、主面板、菜单、搜索、主题与权限
node frontend/starter.mjs vue ../customer-admin --minimal --apply

# 只启用库存，可将 inventory 换成 procurement,inventory,tickets 或其中任意子集
node frontend/starter.mjs vue ../warehouse-admin --modules inventory --apply

# 完整版，包括三个业务示例、AI 管理、驾驶舱和 UI 组件页
node frontend/starter.mjs vue ../full-admin --apply
```

`--modules` 和 `--minimal` 仅用于首次创建，两者互斥。精简版和按需版保留官方 AI 和 UI 源码，可在模块清单中按需导入 `../builtin-modules/agentstart/module` 或 `../builtin-modules/ui`。

## 复制现成模块

将来源项目中所需目录整体复制到使用 **0.1.1 及以上同一 Vue 基座** 的目标项目，保持目录结构。已有同名目录时先合并自己的修改。

| 模块 ID | 复制的目录 | 路径 | 可直接体验 |
| --- | --- | --- | --- |
| `procurement` | `src/modules/example/` | `/procurement/orders` | 新建订单、确认到货、从主面板进入详情验收入库、按条件筛选 |
| `inventory` | `src/modules/inventory/` | `/inventory` | 查看低库存、登记出入库、核对库存水位和流水 |
| `tickets` | `src/modules/tickets/` | `/tickets` | 新建紧急工单、分派维修人员、提交处理结果 |

例如复制库存后，在目标项目的 `src/product/modules.ts` 加入导入语句，并将 `inventory` 添加到现有数组。空基座的完整清单如下。

```ts
import inventory from '../modules/inventory/module'

export const modules = [inventory]
```

新模块和原示例需要共存时，同步调整目录、模块 ID、路由名、路径、页面跳转、摘要引用和存储键。每个目录的 README 标明数据服务替换位置。接通真实业务接口后移除页面的 `demo` 标签。

## 从空白模块开始

```bash
pnpm module:new customers 客户档案
```

命令只新建 `src/modules/customers/`，包含 `module.ts`、`List.vue`、`Detail.vue`、`model.ts`。按终端提示在清单中导入 `customersModule` 并加入数组，访问 `/customers`，点击名称可进入 `/customers/1`。生成器拒绝覆盖同名目录。

```ts
import { defineModule } from '@shell'

export default defineModule({
  id: 'customers',
  pages: [
    { name: 'customers.list', path: '/customers', title: '客户档案', group: '业务管理',
      load: () => import('./List.vue') },
    { name: 'customers.detail', path: '/customers/:id', title: '客户详情', group: '业务管理',
      activeMenu: 'customers.list', load: () => import('./Detail.vue') },
  ],
  // 如需主面板摘要，在本目录创建 Widget.vue 并启用下一行
  // dashboard: { page: 'customers.list', load: () => import('./Widget.vue') },
})
```

- 通过 `@shell` 导入公开接口。业务目录可使用本目录文件和已安装的第三方包。运行 `pnpm check:modules` 检查静态和可识别的动态脚本引用，避免跨模块或直接引用基座内部实现。完全由变量拼出的路径需要自行检查。
- 页面用 `<ModulePage title="客户档案" description="…">`，右侧操作放入 `#actions` 插槽。表单和列表可复用 `biz-toolbar`、`biz-input`、`biz-button`、`biz-panel`、`biz-table-wrap`、`biz-table`、`biz-empty`。
- 页面可设 `permission`。详情通过 `activeMenu` 继承列表的权限与导航高亮，另设权限时两项都要满足。`hidden: true` 隐藏菜单入口，直达仍会校验权限。首页摘要绑定本模块可见页面，按权限懒加载，失败时可单独重试。
- 用 `useShell()` 获取当前用户、权限码、菜单、AI 客户端和退出方法。`can('customers.write')` 可控制操作按钮，`canOpen('customers.detail')` 可判断目标页面是否已注册且有权访问。跨模块链接优先用页面名，必要依赖通过 `dependsOn` 声明。
- `useModuleStorage(moduleId, key, seed, validate)` 共享响应式 JSON 数据，按产品、租户、用户、模块和键隔离。数据结构变化时更新版本键。浏览器禁止存储或空间不足时页面会提示。此功能仅用于非敏感的本地演示数据，退出后浏览器仍保留这些数据。
- 通过 `src/product/config.ts` 的 `overrides.home`、`overrides.login` 和 `overrides.sidebarFooter` 替换首页、登录页和侧栏底部。首页与登录页使用异步导入，登录组件接收 `product` 和异步 `login(username, password)`。

## 接后端与升级

`pnpm dev` 默认连接真实后端。`/api` 转到 18090 并移除前缀。会话相关接口为 `/api/auth/*`、`/api/user/info`，AI 请求走 `/api/agent-start/*`。AI 编辑器的聊天预览需要 5073 端口的 React 工作台。可将 `.env.example` 复制为 `.env.local` 调整目标和端口。原有的 `MOCK=true pnpm dev` 仍可用。

Mock 只用于本地开发，评测列表使用空数据。Java 演示服务可注入固定身份。正式上线前关闭服务端演示模式，将产品的 `demoAuth` 换成业务 `AuthAdapter`，并为各模块接入真实数据服务。由服务端校验身份、租户、权限和业务状态。

保留 `starter.lock.json`。平台升级会替换 `src/framework/`、`src/builtin-modules/`、`src/main.ts`、`vendor/` 和 `mock/`。产品定制和业务代码放在 `src/product/`、`src/modules/`。已有工程先用新版平台仓库的 `node frontend/starter.mjs vue <客户工程目录>` 预览，再按平台仓库 `frontend/STARTER.md` 执行更新。脚本、Vite 配置和业务示例由业务项目自行合并。
