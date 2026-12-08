# 工作台业务模块架构

本工作台采用“模块化业务系统 + 构建时注册”的方式。模块随主应用一起构建、发布，不涉及远程代码安装、iframe 子应用或微前端运行时。

## 当前实现

```text
src/
├── App.tsx                         # 装配入口
├── shell/
│   ├── registry.ts                 # 消费构建时模块清单、稳定的懒加载入口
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
  id: 'users',
  pages: [{
    id: 'users',
    path: '/identity/users',
    label: '用户管理',
    description: '管理成员与账户',
    icon: <TeamOutlined />,
    home: { order: 70 },
    load: () => import('./Page'),
  }],
} satisfies WorkspaceModule;
```

模块 `id` 必须与目录名一致（此例应使用 `users`）。Vite 自动发现 `src/modules/*/index.ts(x)` 的默认导出，无需修改外壳清单。开发服务监听模块入口的新增和删除，自动重新扫描并重启服务，使工作台和应用中心同步更新；普通页面、素材改动仍走原有热更新。默认导出使用对象字面量，可配合 `satisfies WorkspaceModule`；`dependsOn` 使用字符串数组字面量，供构建前校验。

## 首页内容注册

首页分为顶部推广图、推荐应用、分类样例三层。各业务模块通过自己的 `home.json` 定义数据，`home.ts` 解析配置、绑定本地图片，最后在模块默认导出中注册 `homeContent`。首页无需导入业务模块，也不内置模块内容。

```json
{
  "categories": [
    { "id": "recommended", "label": "推荐", "order": 0, "filter": "recommended" },
    { "id": "canvas", "label": "精选画布", "order": 10 }
  ],
  "banners": [{
    "id": "brand", "pageId": "users", "title": "团队协作，从这里开始",
    "description": "管理你的团队与成员", "image": "cover", "order": 10
  }],
  "recommendations": [{ "id": "users", "pageId": "users", "order": 20, "badge": "推荐" }],
  "items": [{
    "id": "sample", "pageId": "users", "title": "团队协作示例",
    "description": "查看团队管理的演示流程", "image": "cover",
    "category": "canvas", "recommended": true, "order": 10
  }]
}
```

```ts
// src/modules/users/home.ts
import { defineHomeContent } from '../../platform/home-content';
import config from './home.json';
import cover from './assets/cover.png';
export const homeContent = defineHomeContent(config, { cover });
```

在 `index.tsx` 中 `import { homeContent } from './home'`，并在默认导出的模块对象中加入 `homeContent`。参考 `src/modules/studio/home.json` 的完整创作示例。不推荐的模块可将 `recommendations` 配置为空数组；不会因为注册了页面而自动推荐。原 `page.home` 字段保留兼容导航排序，首页展示已由 `homeContent` 控制。

- `banners`：顶部横向图片推广卡，复用模块自己的图片素材。
- `recommendations`：推荐应用图标网格，名称、说明、图标从目标页面元数据读取。
- `items`：统一 **9:16** 竖屏封面，包含名称、文字描述、所属应用，点击打开样例预览。
- `categories`：模块注册的分类列表，`id` 为字母、数字、下划线或连字符，`label` 是显示名称，`order` 控制顺序。首页汇总所有已安装模块的分类，按 ID 去重并过滤没有可展示内容的分类。相同 ID 请保持同一名称和筛选规则；重复声明采用排序后第一项。
- `category`：样例关联的分类 ID，必须在本模块 `categories` 中声明。分类没有固定枚举，新增“声音创作”等分类只需修改模块 JSON，无需修改首页代码。
- 分类默认按 `item.category` 筛选。`filter: "recommended"` 表示汇总 `recommended: true` 的样例；“推荐”的 ID、名称、顺序也由模块注册，首页不会自动添加这个标签。
- `pageId`：本模块拥有的页面 ID；不允许配置运行脚本或随意跳往未安装模块。`search` 可携带提示词、画幅等字符串参数；创作模块已支持从 `prompt`、`ratio` 初始化编辑内容。
- `image`：模块本地图片的映射名，也支持 `/chat/...` 路径或 HTTP(S) 地址；图片通过 `src/modules/.../assets` 的静态导入参与构建，裁剪模块时一并排除。不要将可选模块的新图片放进 `public/`，Vite 会无条件复制 public 文件。
- `order`：升序排序；`label`：图片卡片标签；`position`：CSS object-position，调整封面裁切焦点。

图片是展示样例，分类名称不代表已接入相应生成服务。数字人分类已迁至独立 `digital-human` 模块，进入人物、口播、字幕和画面编辑器；本地预览和方案导出可用，口型驱动与云端生成后端尚未接入。

### 后续接入数据接口

`HomeCatalogProvider` 接受可选的 `load: HomeContentLoader`。返回 `{ moduleId, content }[]`，`content` 沿用上述 JSON 结构；后端图片使用实际可访问的 URL，不传本地映射名。

```tsx
const loadHomeContent: HomeContentLoader = async signal => {
  const response = await fetch('/api/workspace/home', { signal });
  if (!response.ok) throw new Error('首页内容加载失败');
  return response.json();
};
// 在 App 装配层传入；当前没有请求这个示例地址。
<HomeCatalogProvider load={loadHomeContent}>...</HomeCatalogProvider>
```

接口返回某模块时替换该模块的本地内容（返回空数组可以清空）；未返回模块继续使用本地配置。响应通过同一解析器校验，失败时保留本地内容。组件卸载或切换 loader 时会中止旧请求。已裁剪模块、无效目标页面、跨模块目标均在目录装配阶段过滤，不会产生死链。此过滤不代替服务端授权。

首页保持全宽布局，不再放大标题、任务起步区域或底部输入框；任务仍可从侧栏访问。小屏幕调整网格列数，分类支持键盘操作，搜索无结果和图片加载失败有对应状态。

## 按发布版本裁剪模块

默认打包全部模块，也可在 `.env.production`、`.env.<mode>` 或 CI 环境变量中配置：

```sh
# 保留应用中心和 ERP；home/chat 自动保留
WORKSPACE_MODULES=applications,erp pnpm build

# 完整版中去掉创作与制造演示
WORKSPACE_EXCLUDE_MODULES=studio,mes,aps,engineering pnpm build
```

白名单留空表示全部，排除清单在白名单之后生效。未知模块、排除核心模块、缺少依赖或循环依赖都会在 Vite 装配阶段报错。比如保留 `mes` 时必须同时保留 `aps`；移除 `tasks` 时必须同时移除依赖它的 `projects`、`artifacts`。

`build/workspace-modules.ts` 在构建前生成 `virtual:workspace-modules` 静态导入清单，被排除模块不会进入页面模块的构建依赖图，也不会贡献导航、首页入口或应用中心卡片。不要在外壳或其他模块中直接导入可选模块；必须有跨模块代码依赖时，同时通过 `dependsOn` 声明，构建产物审计会对意外导入已排除模块的情况报错，避免静默带入。

`home` 和 `chat` 是当前核心模块：全局会话 Provider、侧栏新建任务和任务服务仍由聊天模块提供，暂不支持移除。能力模板通过模块的 `templates` 字段贡献，裁剪 `skills` 不再影响外壳运行。TypeScript 仍检查全部源码，裁剪控制的是浏览器发布产物。

首页不再挂载聊天输入框，点击“开始新任务”进入聊天页输入；其他页面的 `footer` 插槽保持各自声明。共用 `PageFrame` 内容区取消最大宽度限制，保留响应式内边距。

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


## 动态应用菜单

业务应用页面（声明 `application` 的页面，以及除聊天外的隐藏页面）在实际打开后自动加入侧栏“已打开应用”。首页、应用中心、顶部切换器、应用内部跳转、直达 URL 均通过路由统一记录；重复打开只更新查询参数，不重复添加或改变菜单位置。ERP 这类应用不再同时占用固定导航位置；任务、项目、能力库等工作空间导航仍保持固定。

菜单独立于收藏和最近访问记录，保存在 `agentstart.applications.v1` 的 `opened` 字段，刷新后恢复；已裁剪模块的菜单不会显示。点击菜单会恢复该应用最近一次的地址查询参数。鼠标悬停或键盘焦点进入菜单项后，右上角显示红色圆形关闭按钮；触屏设备始终显示关闭按钮。

关闭非当前应用只移除菜单；关闭当前应用切换到右侧相邻应用，没有右侧时选左侧，全部关闭则返回工作台。关闭不会删除业务记录，之后从首页或应用中心打开时会重新加入菜单。


## 应用工具卡片封面

`/applications` 从模块页面注册的 `application` 元数据读取全部应用，不依赖首页的推荐名单。分类和数量由实际目录汇总；发布时裁剪模块后，该模块的应用及其封面也会排除。

模块可在 `application` 对象中声明 `cover`（静态导入的封面 URL）与可选的 `coverPosition`（CSS object-position）。封面置于卡片上方，`label` 为标题，`application.summary` 为下方描述，`application.category` 为分类；收藏按钮位于封面右上角。没有封面或加载失败时显示模块图标兜底。

创作、排产和图纸模块复用自身注册的本地图片；ERP、MES 的封面位于各自 `assets/cover.svg`。封面应归属模块源码目录，避免放进会被无条件复制的 public 目录。工具页沿用工作台主题变量和全宽布局，桌面按紧凑卡片排列，手机保持双列。


## 新建任务页

空白任务页按“标题 → 输入框 → 推荐应用 → 常用方案”的顺序展示，输入框随页面正常滚动。产生消息后切换到对话布局，继续使用原有底部回复框；同一时刻只挂载一个 Sender，共享会话草稿、深度思考、停止和审批能力。

各模块可在 `home.json` 的 `recommendations` 中设置可选 `taskOrder`，控制新建任务页推荐应用的优先级（不影响首页 `order`）。页面展示前六项，未配置时保持原推荐顺序。当前企业模块优先展示经营、图纸、生产和排产工具，不声称这是服务端使用量统计。

模块还可注册 `starters` 方案数组：每项包含 `id`、本模块的 `pageId`、`title`、`description`、`prompt`、可选 `order`。目录按排序汇总，任务页展示前四项；点击方案仅将 `prompt` 填入输入框并聚焦，由用户补充后发送，不会自动执行。接口响应使用同一格式，发布裁剪时方案跟随模块移除；没有注册方案时回退到已安装模块提供的能力模板。


## 数字人与图片/视频创作的边界

`digital-human` 和 `studio` 是平行的可选模块，均不声明对方为依赖。数字人模块独立提供角色、模板、口播文案、字幕、音频、画面与预览时间轴；studio 继续提供图片、视频、再创作和分镜。原 studio 中的数字人推广、分类及样例已迁入数字人模块，首页入口和应用菜单仍由注册机制装配。详情见 [数字人模块说明](../src/modules/digital-human/README.md)。
