# 公共组件外观

在 demo 的 `/ui` 可以交互预览表单、卡片、状态标签和嵌套弹窗。切换科技或普通风格后，检查浅色和深色下的悬停、选中、焦点、加载及禁用状态。

- `card-polish.css` 定义卡片和标签外观。调整圆角、内边距和阴影时使用 `--as-card-radius`、`--as-card-space` 和 `--as-card-shadow`。
- `controls.css` 为输入框、下拉框、按钮、页签和开关提供共用样式。使用 `--as-field-bg`、`--as-field-radius` 和 `--as-focus-ring` 调整控件。
- 内容面板切换使用 `Tabs`。目录筛选在 `as-management-toolbar` 中使用 `as-filter-tabs` 和带有 `aria-pressed` 的按钮。计数使用 `as-filter-count`。布局或风格等短选项使用 `Segmented` 或 `as-management-segments`。
- `management.css` 定义页面间距、网格与空状态。表格在窄屏改为目录卡片时可沿用同一组操作。

## 公共 Card 约定

业务目录卡片必须从 `src/ui` 导入公共 `Card`。它组合本地 shadcn-vue 的
`Card`、`CardHeader`、`CardTitle`、`CardDescription`、`CardContent`、`CardFooter`。
禁止在业务模块再次实现卡片外壳，或通过 `:deep` 覆盖公共 Card 的内部结构。

- `variant="management"`：应用、知识库、渠道、MCP、工具、技能、插件、连接器、模型等目录卡片。
- `variant="create"`：新建入口，通过 `title`、`subtitle`、`disabled` 和 `@click` 配置。
- `compact`：同一组件的紧凑密度，只适用于供应商等紧凑目录；不能在页面另写 padding/gap。
- `icon`、`title`、`subtitle`、`description`、默认插槽填充业务内容。
- `badge` 放状态或 shadcn DropdownMenu；`meta` 放底部元数据；`actions` 直接放公共 Button，不能另套 footer 或操作栏布局。

组件拥有边框、颜色、圆角、阴影、图标容器、标题字号、描述截断、间距、footer、换行和键盘激活。
页面只拥有网格布局、品牌图标和业务内容。颜色来自 shadcn 语义令牌，状态标签使用公共 Tag（shadcn Badge）。
业务信息较多时卡片可以自然增高，但不能使用独立外观或固定高度裁切按钮。

修改公共 Card 必须验证应用、knowledge、channels 和 MCP，并检查明暗模式及窄列。
`CardArchitecture.test.ts` 检查所有目录入口使用公共 Card，且没有重新覆盖内部布局。
专用表单选项、图表或编辑器面板可以直接组合 shadcn Card；它们不是目录卡片，不应复制目录卡片规范。

业务信息浮层统一使用 `shadcn/popover` 的 Popover/Trigger/Content，并添加 `as-info-popover`，由 Reka 管理定位、焦点和关闭行为；科技模式的边框装饰由主题样式提供。分页使用公共 `Pagination`（shadcn Select/Button），通过 `page-change`、`page-size-change` 更新业务数据。

交互主色约定：主要按钮使用 `--primary` / `--primary-foreground`，输入框边框使用 `--input`、焦点使用 `--ring`，菜单与选中项使用 `--accent` 或主色与语义表面的 color-mix。禁止在业务控件中写死紫色主色或浅色选中背景；类型、状态标签的语义颜色单独管理。

科技模式的 HUD 装饰统一由 `hud-frame.css` 提供：页面 `.hud-panel`、信息 `.as-info-popover`、抽屉 `.as-sheet-hud__chrome` 共用 `--as-frame-mask`。颜色从全局 `--primary` 派生，四角使用连续折线路径，将横边、斜边和竖边一起加粗，局部平行细线增强层次，不再另画整圈内边框。宿主样式应在旧 HUD 样式之后引入此文件，避免固定色或 `!important` 覆盖。

提示统一入口：浮动成功/错误/信息使用 `message`（shadcn Sonner）；页面内错误、警告和信息使用 `InlineNotice`（shadcn Alert/AlertDescription）。提示表面和正文遵循语义主题变量，不再使用页面自绘的浅色提示背景。

HUD 光效区分明暗：明亮科技模式加深主色并保持清晰边线；暗黑科技模式提亮四角、添加局部短距离光晕。悬停和 focus-within 适度提高轮廓亮度，普通模式不应用这套装饰。

边框流光由 `border-flow.css` 在 `hud-frame.css` 之后统一加载：暗黑科技模式自动增强
现有 HUD Panel、信息浮层和侧边抽屉。弹窗和全屏抽屉的装饰已在 `components/overlayHud.ts` 中注释，可分别恢复。新增面板优先复用 `.hud-panel`；
独立流光使用 `.as-border-flow`（占用 `::after`），配置变量见 `APPEARANCE.md`。
请勿在业务页面复制动画；`prefers-reduced-motion` 与 `data-border-flow="off"` 由公共样式处理。


通用切角与流光分别存放在 `hud-panel.css`、`border-flow.css`，与 React 项目的
`packages/ui/src/styles/` 对应文件保持完全一致，各项目本地加载。`hud-panel` 自带流光，
`as-border-flow` 可独立使用或与 `hud-panel` 组合。修改后同步两份文件，运行
`node scripts/check-hud-styles.mjs` 校验，详细维护约定见 `APPEARANCE.md`。
