# Office 办公模块

`@agentstart/module-office` 为文稿、PPT、Excel 提供模板、创作面板、聊天结果和本机文件管理。

## 精选模板

当前保留 12 套独立 HTML 版式，不再通过风格 × 场景组合生成换色副本。

| 类型 | 模板 |
| --- | --- |
| 文稿 | 年度经营报告、创意服务报价单、产品设计师履历、山野观察手记 |
| 演示 | 智能产品发布、增长投资提案、城市人文沙龙、海岸旅行分享 |
| 数据表 | 项目预算台账、交付项目追踪、活动效果复盘、四日旅行账本 |

每份模板包含完整示例正文或数据；示例企业、人物、指标与金额均为演示内容。文稿每份 4–5 个完整章节，演示每份 6 页，数据表含可编辑明细与求和公式。

## 模板目录与管理

- `src/templates/catalog.json`：唯一模板清单，包含 ID、类型、样例内容、数据、独立布局标识、来源、版本与预览画布尺寸。
- `src/templates/<id>.html`：独立完整 HTML 文件，包含文档声明、内联样式、具体布局、数据绑定位置与上游许可声明。
- `src/html-templates.ts`：显式 HTML 注册清单，使用静态 raw import，本地打包。
- `src/templates/sources.json`：固定上游提交、来源文件与许可证位置。
- `src/templates/upstream/`：用于审阅和追溯的原始源码与许可证，不在运行时加载。
- `THIRD_PARTY_NOTICES.md`：随包分发的第三方许可说明。

模板管理页可以查看来源、许可证、版本，打开完整预览并下载 HTML。来源包括 Sparksuite Invoice、Start Bootstrap Resume、Reveal.js 和 Tabler；模板经过本地化和版式改编，并非直接展示第三方演示网站。

新增模板时：建立独立 HTML，补齐 catalog 的内容、来源、版本及独立 layoutKey，在 html-templates 注册，保留上游许可并更新第三方说明，运行模块测试和构建。拒绝仅换色或复制标题的重复模板。

## HTML 渲染

模板卡片、创作面板、文件详情与聊天结果均通过 `renderOfficeHtml` 和 `TemplatePreview` 渲染同一套 HTML。预览使用按画布缩放的 sandbox iframe，样式不污染宿主。可编辑内容先转义再绑定；CSP 禁止脚本、外部请求、表单和字体下载。模板不依赖远程图片或 CDN。

`renderOfficeHtmlFile` / `downloadOfficeHtml` 输出独立可打开的 HTML；演示 HTML 包含所有页面，可纵向浏览或打印。原生 DOCX / PPTX / XLSX 根据结构化内容导出，可继续编辑，但不是 HTML 的逐像素转换。表格仅计算同列连续范围 `=SUM(B2:B5)`，不执行任意表达式。

## 组件复用

```tsx
import { TemplateGallery, TemplatePreview, OfficeWorkspace, OfficeEditor } from '@agentstart/module-office/components';
import { officeTemplates, createOfficeDraft } from '@agentstart/module-office/templates';
import '@agentstart/module-office/style.css';

<TemplateGallery onPreview={template => setPreview(template)} onCreate={template => setDraft(createOfficeDraft(template))} />
<TemplatePreview template={officeTemplates[0]} />
<OfficeWorkspace kind="document" onSubmit={submit} onOpenConversation={openConversation} />
```

还公开 `OfficeCreationDialog`、`OfficeFileDialog`、`OfficeFilePreview`、三种文件预览组件、`OfficeConversationResult`、HTML 渲染及下载函数。组件由宿主提供 React 和 Ant Design；聊天结果依赖工作台 SDK 上下文。

## 聊天与存储

模块注册 `office:creation` 会话渲染器。提交创建新会话，结果卡片支持查看完整内容、逐页演示、导出及换模板。仅换模板时保留原正文，用户消息为“切换为「模板名」模板”，追加到当前会话并沿用文件 ID，不修改旧消息或旧结果卡片。无关联会话的本机草稿会在首次提交时创建会话。

当前执行器创建完整示例内容的模板草稿，输入要求写入草稿，后续要求记录为章节或数据行；尚未调用文本模型自动撰写完整办公内容。面板关闭后在当前页面保留未提交输入，刷新前可保存草稿。

本机文件键为 `agentstart.office.drafts.v1`，不提供云同步。移除的 72 种旧模板 ID 仅作为兼容映射保留，不再出现在目录；历史草稿和聊天正文保留，使用对应的精选 HTML 版式预览。

```sh
pnpm --filter @agentstart/module-office dev
pnpm --filter @agentstart/module-office test
pnpm --filter @agentstart/module-office build
```

创作面板通过 `OfficeTemplatePicker` 展示同类模板的可视化预览卡片，可点击或用方向键切换。每张卡片预览当前正文，切换前后内容保持不变。

创作与文件预览窗口保持全屏高度，宽度根据文稿版式与正文密度、PPT 画布比例、表格列数与单元格文字长度自动调整。切换模板、修改内容或调整浏览器尺寸时重新计算，并保留左右边距；窄屏下创作面板改为上下排列。
