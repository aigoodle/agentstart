# 外观与主题配置

`vue-agent-start` 的基础样式、明暗主题和 Drawer HUD 边框均随组件库发布，不依赖演示项目。宿主项目只负责选择外观参数，也可以覆盖公开的 CSS 变量。

## 必须加载样式

无论使用根入口还是子路径入口，都建议显式加载发布后的样式文件：

```ts
import { AgentStartPlugin } from 'vue-agent-start';
import 'vue-agent-start/style.css';
```

Vite 的 library mode 会把源码中的 CSS 提取为独立文件，因此仅导入 JavaScript 不能保证样式被加载。

## 启动时配置

```ts
app.use(AgentStartPlugin, {
  apiBase: '/api',
  appearance: {
    theme: 'dark',          // 'light' | 'dark'
    visual: 'tech',         // 'normal' | 'tech'
    primaryColor: '#00ccff',
  },
});
```

- `theme` 控制明亮或暗黑配色，同时同步 `<html data-theme>` 和兼容 Tailwind 的 `.dark` class。
- `visual: 'normal'` 使用普通产品界面，`visual: 'tech'` 为侧边抽屉、HUD 面板和信息浮层启用装饰。弹窗和全屏抽屉在两种模式下都保持简洁。
- `primaryColor` 接受任意有效 CSS 颜色，并同步按钮、知识库强调色及 HUD 线条颜色。

## 运行时切换

```ts
import { setAgentStartAppearance } from 'vue-agent-start';

setAgentStartAppearance({ theme: 'light' });
setAgentStartAppearance({ visual: 'normal' });
setAgentStartAppearance({ primaryColor: '#722ed1' });
```

每次调用只修改已传入的字段，因此可以分别保存和切换三个设置。Drawer 和 Modal 会 Teleport 到 `body`，默认把参数写到 `document.documentElement` 才能让弹层继承主题。

如果是不会 Teleport 的局部嵌入界面，可以传入第二个参数：

```ts
setAgentStartAppearance(
  { theme: 'dark', visual: 'tech', primaryColor: '#13c2c2' },
  document.querySelector('#agent-start-zone') as HTMLElement,
);
```

## 直接使用 HTML 属性

不使用插件参数时，也可以沿用稳定的 HTML 约定：

```html
<html class="dark" data-theme="dark" data-visual="tech">
```

```css
:root {
  --color-as-primary: #00ccff;
  --primary: #00ccff;
}
```

## Drawer HUD 自定义变量

弹窗使用圆角细边框。宽度设为 `100vw`、`100dvw` 或 `100%` 的全屏抽屉贴齐屏幕，普通侧边抽屉保留原有切角。需要恢复装饰时，在 `src/ui/components/overlayHud.ts` 中取消 `modal` 或 `fullscreenDrawer` 对应行的注释。原有样式仍包含在 `vue-agent-start/style.css` 中。

可按需覆盖：

```css
:root {
  --as-hud-surface: #07192b;
  --as-hud-line: rgb(0 204 255 / 72%);
  --as-hud-hot: #8ff3ff;
  --as-hud-glow: rgb(0 204 255 / 48%);
}
```

建议宿主优先设置 `primaryColor` 或 `--primary`，只有需要精确设计系统对齐时才分别覆盖 HUD 变量。

## 通用 HUD Panel

组件库内部的工作流配置面板、模型选择器、Prompt 面板等会直接使用公共 `.hud-panel`。宿主自己的区域也可以使用同一个工具类：

```html
<section class="hud-panel">
  <!-- 内容 -->
</section>
```

如果外部装饰线允许略微超出容器，可同时添加 `hud-embed`：

```html
<section class="hud-panel hud-embed"></section>
```

在 `visual: 'tech'` 下显示切角与发光边框，切换为 `visual: 'normal'` 后自动变成普通圆角边框。

## 样式职责

- 组件库负责组件布局、普通模式、科技模式、明暗基础令牌和 HUD 边框。
- 宿主负责选择参数、保存用户偏好，以及按品牌需要覆盖公开变量。
- 演示项目仅展示设置面板和偏好持久化，不是组件库的运行依赖。

## shadcn 语义令牌规范

所有 shadcn 组件从同一组令牌读取颜色，不按页面分别写配色：

| 令牌 | 用途 | 兼容变量 |
| --- | --- | --- |
| `--background` / `--foreground` | 表面与正文 | `--as-bg` / `--as-text` |
| `--card` / `--card-foreground` | 卡片 | `--as-card-bg` / `--as-text` |
| `--popover` / `--popover-foreground` | 下拉、菜单、提示浮层 | `--as-bg` / `--as-text` |
| `--primary` / `--primary-foreground` | 主要操作及文字 | `--as-primary` / `--as-primary-foreground` |
| `--muted` / `--muted-foreground` | 次级表面与说明文字 | `--as-bg-layout` / `--as-text-secondary` |
| `--border` / `--input` / `--ring` | 分隔线、控件边框、焦点环 | `--as-border-secondary` / `--as-border` / `--as-primary` |
| `--destructive` | 危险操作 | `--as-danger` |

令牌使用完整 CSS 颜色（例如 `#ffffff`、`oklch(...)`），不使用旧版 `hsl` 分量格式。
主色通过 API 设置为 hex 时，保留色相并在必要时降低亮度，使白色按钮文字达到至少 4.7:1 对比度。演示主题选择器使用同一转换；自定义 CSS 主色时需同步设置 `--primary-foreground`。
字号、间距和圆角由 shadcn 基础组件统一控制；页面 CSS 只承担业务布局。
HUD 四角和导轨属于 `visual` 皮肤，不改变 Dialog/Sheet 的焦点约束和 Escape 行为。

明亮／暗黑模式同时更新 `data-theme`、`.dark` 和 `color-scheme`。
宿主负责保存 `light | dark | system` 偏好；`system` 通过 `matchMedia('(prefers-color-scheme: dark)')` 实时解析后传给 `setAgentStartAppearance`。
Dialog 与 Sheet 共用按打开顺序递增的层级；Select/Popover/Dropdown/Tooltip 弹层位于它们之上。

演示项目的 Tailwind Vite 插件直接编译链接库的源码样式，修改样式即可 HMR，无需先构建 dist。
发布包仍提供编译完成的 `style.css`，接入方无需 Tailwind，也不会加载 Preflight。

主题颜色由 `src/ui/shadcn.css` 的 `:root` / `.dark` 语义变量定义。
`theme-compat.css` 将旧 as / kh 变量映射到这些变量，旧变量不再决定 shadcn 的颜色。
演示主色选择器仅更新 `--primary`、`--primary-foreground` 和 `--ring`，不再生成按页面覆盖的 CSS。

暗黑科技模式（`.dark[data-visual="tech"]`）使用深蓝背景 `#0d192b`、卡片 `#101f34`、浮层 `#132640` 和下沉区域 `#080f1e`。科技模式在页头留白处展示电路插图，窄屏自动隐藏。普通模式使用中性色和简洁边框。两种风格都支持独立切换明暗主题。

演示项目在顶栏提供风格和明暗切换，并在本地保存偏好。组件库的列表页共用 `--as-page-space`（页面内边距）、`--as-catalog-gap`（卡片间距）和 `--as-catalog-columns`（网格列宽）。宿主可在容器上覆盖这些变量。

## 切角边框流光

`border-flow.css` 已包含在公共样式入口中。在暗黑科技模式下，启用 HUD 的弹层、
`.hud-panel` 和 `.as-info-popover` 自动显示沿边框循环移动的主题色流光，
保留静态切角线条与导轨。明亮模式、普通模式保持原有外观；系统开启减少动态效果时停止流光。

新的卡片或面板可直接复用切角外观：

```html
<section class="hud-panel">卡片内容</section>
```

只需流光、不需要 HUD 装饰的矩形或切角容器，可以使用独立工具类。
该类占用容器的 `::after`；容器自身的切角裁剪可按设计另行设置：

```html
<section class="as-border-flow" style="--as-border-flow-cut: 14px">
  卡片内容
</section>
```

流光变量支持全局设置，也可在单个面板上覆盖：

```css
.my-panel {
  --as-border-flow-duration: 10s; /* 一圈耗时，默认 5s */
  --as-border-flow-color: #83f5ff; /* 主色，默认跟随主题混合青色 */
  --as-border-flow-accent: #b69aff; /* 拖尾色 */
  --as-border-flow-head: #ffffff; /* 光头高亮色 */
  --as-border-flow-width: 3px; /* 流光线宽，默认 3px */
  --as-border-flow-cut: 14px; /* 独立工具类的切角，默认 0px */
  --as-border-flow-state: paused; /* 暂停于当前帧，默认 running */
}
```

在面板或其祖先添加 `data-border-flow="off"` 可关闭该区域流光并保留原有静态边框。
Modal 和 Drawer 可直接传入这个属性，无需修改组件内部结构。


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
