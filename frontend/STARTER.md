# AgentStart 源码基座

当前 Vue 源码基座为 0.1.2，React 为 0.1.1。各自的版本与文件摘要记录在项目根目录的 `starter.lock.json`。

Vue 管理应用和 React 工作台都支持一次复制、按目录更新。以下命令从仓库根目录执行。本次验证使用 Node 24 和 pnpm 12。目标项目应与基座工程放在彼此独立的目录。首次创建时指定尚不存在的目录，其父目录应已存在。

## 创建项目

```bash
# 精简 Vue 管理后台
node frontend/starter.mjs vue ../customer-admin --minimal --apply
(cd ../customer-admin && pnpm install --frozen-lockfile && pnpm dev:mock)

# 按需复制 Vue 业务示例，逗号分隔，可选一个或多个
node frontend/starter.mjs vue ../factory-admin --modules procurement,inventory,tickets --apply
(cd ../factory-admin && pnpm install --frozen-lockfile && pnpm dev:mock)

# 精简 React 工作台
node frontend/starter.mjs react ../customer-chat --minimal --apply
(cd ../customer-chat && pnpm install --no-frozen-lockfile && pnpm dev)
```

省略 `--minimal` 和 `--modules` 得到带演示模块的完整工程。省略 `--apply` 只预览。导出会跳过依赖目录、构建产物、编辑器缓存和实际环境配置。请在客户工程自行维护 `.env.local`。精简 React 项目首次安装时需重新生成裁剪后的锁文件并提交，之后可用冻结安装。

Vue 的 `--modules` 只用于创建，不能和 `--minimal` 一起使用。按指定顺序复制和注册采购订单、库存管理、工单看板中的选定模块，保留官方 AI 和 UI 源码，默认不注册。已有项目可按 [Vue 模块复制说明](agentstart-demo/README.md) 手动加入模块。

| 工程 | 官方维护，工具按单元替换 | 客户维护，升级时保留 |
| --- | --- | --- |
| Vue | `src/framework/`、`src/builtin-modules/`、`src/main.ts`、`vendor/`、`mock/` | `src/product/`、`src/modules/`、`public/`、环境与 Vite 配置 |
| React | `packages/`、`tooling/module-build/`、`apps/workbench/src/`、`apps/workbench/features.json` | `apps/workbench/product/`、`apps/workbench/modules.json`、`modules/`、应用 public、环境与 Vite 配置 |

Vue 精简版默认只显示登录和主面板，保留可重新注册的官方 AI 模块。React 精简版保留聊天和七项内置能力，移除十个示例业务包、对应应用依赖和演示媒体。两端均采用静态装配、页面懒加载。业务模块与主应用一起构建和发布。

## 业务开发

- [Vue 开发入口](agentstart-demo/README.md)说明认证适配、页面与菜单注册。自定义首页、登录页、侧栏底部放在 `src/product/`。使用 `@shell` 公开接口。
- [React 模块说明](react-antdx-chat/docs/module-architecture.md)区分应用内轻量模块和 workspace 独立包。自定义品牌、Logo、侧栏底部和页面实现放在 `apps/workbench/product/`。使用 `@agentstart/sdk` 公开接口。
- 只替换自己需要的视图。被替换的视图由客户维护，默认视图的视觉更新不会自动合入自定义实现。官方页面 ID、路径和模块声明保持稳定。

## 已有客户项目升级

取得新版本基座，保留客户项目的 `starter.lock.json`，停止目标项目的开发服务器，在客户仓库提交当前工作或做好备份。从新版本仓库执行以下命令。

```bash
node frontend/starter.mjs react ../customer-chat
node frontend/starter.mjs react ../customer-chat --apply
(cd ../customer-chat && pnpm install && pnpm test && pnpm build)
```

Vue 项目将命令中的 react 和路径改为 vue 和对应的管理后台目录。工具检查新版本和客户项目的官方文件摘要。版本基线缺失或本地改过官方源码时会停止。旧项目首次迁移应先导出新工程，迁入业务模块与产品定制。不要在客户工程重建基线来绕过差异检查。

替换单元会整体移到目标同级的 `项目名.backup-*` 目录，因此旧版删除的文件不会残留。源码替换或摘要校验失败时工具恢复原单元。安装、编译和上线由项目独立执行，构建失败时可从备份恢复原单元和基线，恢复依赖锁后重新安装。升级前后应复查自定义首页、登录和核心业务路径。

工具会检查根依赖及 React 工作台依赖声明，客户附加依赖保留。Vue 仅自动同步官方本地组件包文件引用。其余声明冲突需先人工核对。工具不合并根构建配置、业务依赖、宿主桥文件或 CI 脚本，升级时应查看变更说明。摘要用于发现改动，交付源需可信。

### Vue 0.1.1 升到 0.1.2

升级工具更新 `src/framework/`，原有产品和业务模块无需改动。点击左下角用户名打开设置或退出登录，移动端入口位于导航抽屉底部。工作台设置保留原有主题、风格和颜色偏好，新增动效开关。`overrides.sidebarFooter` 仍显示在桌面账户入口上方。

### Vue 0.1.0 升到 0.1.1

升级工具更新 `src/framework/`，保留原有品牌、模块清单和业务目录。原有模块可继续使用。新项目配置了稳定的 `product.id`，旧项目缺省时用产品名隔离本地数据。

- 如需示例，从新版复制选定模块到 `src/modules/` 并注册。原采购示例仍在 `example/`，如已有定制请先合并差异。
- 如需生成器、依赖检查和测试，请对照新版合并 `scripts/new-module.mjs`、`scripts/check-modules.mjs`、`tests/` 和 `package.json` 中的脚本。使用 `pnpm dev:mock` 还需合并 `vite.config.ts` 的 mock 模式判断。未合并时仍可运行 `MOCK=true pnpm dev`。

### React 0.1.0 升到 0.1.1

升级工具会更新工作台入口、运行时、内置功能与模块构建工具。以下文件由项目自行维护，按需要对照新版合并。

- 使用独立预览的项目应同步 `apps/module-playground/src/main.tsx`，让预览随页面跳转。业务依赖只在 `apps/workbench/package.json` 安装，可移除预览应用中重复的业务包声明。
- 使用本地模块的项目可同步 `scripts/check-module-boundaries.mjs`、`scripts/workspace-boundaries.test.mjs` 和 `scripts/workspace-preview.test.mjs`，并将 `test:modules` 设为 `node --test scripts/workspace-*.test.mjs`。
- 使用 Studio 的项目如需裁剪演示媒体，请一起迁移 `modules/studio/src/assets.ts` 和三份 `citrus-*` 文件。先核对旧的 `public/demo/` 直链引用，再清理旧文件。历史样片继续按样片 ID 和时长恢复。

## 平台团队发布

1. 更新官方代码。若改了 Vue 组件库，先在 `frontend/vue-agentstart` 安装开发依赖，在 `frontend/agentstart-demo` 运行 `pnpm vendor:refresh`。核对并清理过期归档，提交新的 tgz 和依赖锁。
2. 分别在对应工程执行类型检查、测试和构建。在仓库根运行 `node frontend/starter.mjs vue --record 0.1.2` 或 `node frontend/starter.mjs react --record 0.1.1`，按实际发版号更新摘要。
3. 运行 `node --test frontend/starter.test.mjs`，验证首次导出、预览、升级、定制保留和冲突中止。再在旧模板副本上升级并回归测试，发布时同时交付工具、项目目录与变更说明。
