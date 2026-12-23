# AgentStart Vue 管理基座

以 Vue 3、Vue Router、Pinia 和 Vite 构建。直接复制本工程或使用平台仓库的 `frontend/starter.mjs`。本地组件包随 `vendor/` 交付。无需相邻的组件库源码。

```bash
pnpm install --frozen-lockfile
pnpm dev
# 离线开发使用 MOCK=true pnpm dev
```

默认使用 5173 端口，`/api` 转到 18090 并移除前缀。登录和用户接口走 `/api/auth/*`、`/api/user/info`，AI 请求走 `/api/agent-start/*`。编辑器的聊天预览需要另行启动 5073 端口的 React 工作台。环境变量支持 `VITE_PORT`、`VITE_AGENT_API_TARGET`、`VITE_CHAT_IFRAME_DEV_TARGET`。

Mock 用户名为 `admin`，密码为 `123456`。Mock 为本地开发提供登录和页面预览，评测列表使用空数据，实际实验需要后端。默认 Java 演示服务注入固定身份。正式环境要关闭服务端演示模式，替换 `src/product/config.ts` 中的 `AuthAdapter`，由后端校验身份、权限和租户。

## 添加业务模块

修改 `src/product/config.ts` 设置产品名称、Logo、认证和可选的 `overrides.home`、`overrides.login` 懒加载组件，以及 `overrides.sidebarFooter` 组件。自定义登录页接收 `product` 和异步 `login(username, password)`。放在 `src/product/` 的定制文件在更新时保留。

在 `src/modules/orders/module.ts` 编写声明，创建同目录的页面文件。

```ts
import { defineModule } from '@shell'

export default defineModule({
  id: 'orders',
  pages: [
    { name: 'orders.list', path: '/orders', title: '订单列表', group: '销售管理',
      load: () => import('./List.vue') },
    { name: 'orders.detail', path: '/orders/:id', title: '订单详情', group: '销售管理',
      activeMenu: 'orders.list', load: () => import('./Detail.vue') },
  ],
})
```

在 `src/product/modules.ts` 中显式导入并加入 `modules` 数组。完整模板的采购示例位于 `src/modules/example`。精简工程可以从 `../builtin-modules/agentstart/module` 重新引入 AI 管理模块。

- 侧栏、搜索、主面板、路由和面包屑共享页面声明，按清单顺序排列。使用 `hidden: true` 隐藏直达页面，`activeMenu` 让详情页继承上级菜单权限与高亮。页面可指定 `permission`，模块可指定 `dependsOn`。
- 业务组件通过 `useShell()` 获取用户、权限码、菜单、AI 客户端和退出方法。独立业务后端应通过自己的 API 层访问。
- `/workspace` 是主面板。完整模板保留 `/overview` 总览驾驶舱、`/ui` 组件验证页及原有 AI 路由。
- `src/framework/`、`src/builtin-modules/`、`src/main.ts`、`mock/`、`vendor/` 会随平台更新。不要将客户代码放入其中。保留 `starter.lock.json`。
- 使用 `pnpm test` 验证注册规则，`pnpm build` 检查类型并生成生产构建。部署需支持 HTML5 History 路由回退。
