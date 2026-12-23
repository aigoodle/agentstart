# AgentStart 源码基座 0.1.0

Vue 管理应用和 React 工作台都支持一次复制、按目录更新。以下命令从仓库根目录执行。本次验证使用 Node 24 和 pnpm 12。目标项目应与基座工程放在彼此独立的目录。首次创建时指定尚不存在的目录，其父目录应已存在。

## 创建项目

```bash
# 精简 Vue 管理后台
node frontend/starter.mjs vue ../customer-admin --minimal --apply
(cd ../customer-admin && pnpm install --frozen-lockfile && MOCK=true pnpm dev)

# 精简 React 工作台
node frontend/starter.mjs react ../customer-chat --minimal --apply
(cd ../customer-chat && pnpm install --no-frozen-lockfile && pnpm dev)
```

省略 `--minimal` 得到带演示模块的完整工程。省略 `--apply` 只预览。导出会跳过依赖目录、构建产物、编辑器缓存和实际环境配置。请在客户工程自行维护 `.env.local`。精简 React 项目首次安装时需重新生成裁剪后的锁文件并提交，之后可用冻结安装。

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

## 平台团队发布

1. 更新官方代码。若改了 Vue 组件库，先在 `frontend/vue-agentstart` 安装开发依赖，在 `frontend/agentstart-demo` 运行 `pnpm vendor:refresh`。核对并清理过期归档，提交新的 tgz 和依赖锁。
2. 分别在对应工程执行类型检查、测试和构建。在仓库根运行 `node frontend/starter.mjs vue --record 0.1.1` 或 `node frontend/starter.mjs react --record 0.1.1`，按实际发版号更新摘要。
3. 运行 `node --test frontend/starter.test.mjs`，验证首次导出、预览、升级、定制保留和冲突中止。再在旧模板副本上升级并回归测试，发布时同时交付工具、项目目录与变更说明。
