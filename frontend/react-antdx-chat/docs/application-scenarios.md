# 多应用工作台演示

完整版默认启用 10 个业务模块，共 26 个应用入口。一个模块可提供多个场景页面，随工作台统一构建和部署。

## 入口与可体验内容

应用中心 `/chat/#/applications` 自动读取模块页面的 `application` 元数据，提供分类、关键词搜索、收藏和最近使用。有可用应用时，可以从侧栏或通过 Ctrl+K / ⌘K 切换应用。收藏、最近使用存于浏览器 `agentstart.applications.v1`。

| 模块 | 场景 | 入口 |
| --- | --- | --- |
| ERP | 经营、库存、供应商、销售和采购等既有功能 | `/erp` |
| 创作工作室 | 文生图、自媒体封面、产品海报 | `/studio`、`/studio/cover`、`/studio/product` |
| 创作工作室 | 文生视频、图生视频、视频＋文字再创作、分镜 | `/studio/video`、`/studio/image-video`、`/studio/remix`、`/studio/storyboard` |
| MES | 生产驾驶舱、工单开工与报工、首件尺寸检验 | `/mes`、`/mes/orders`、`/mes/quality` |
| APS | 资源甘特图、急单插单、停机与设备负荷 | `/aps`、`/aps/urgent`、`/aps/capacity` |
| 工程技术 | 图纸特征、加工报价、工艺草案、装配 BOM | `/engineering`、`/engineering/quote`、`/engineering/process`、`/engineering/bom` |
| 数字人创作 | 形象、口播与视频 | `/digital-human` |
| 短剧工坊 | 剧集、分镜与制作交付 | `/short-drama` |
| Office 办公 | 模板中心、文稿、PPT、表格 | `/office`、`/office/documents`、`/office/presentations`、`/office/spreadsheets` |
| 我的办公 | 待办、申请、抄送与日程 | `/oa` |
| AI SOP | 视频拆解、素材与训练、终端检测 | `/ai-sop` |

默认部署时，表中应用路径均加 `/chat/#` 前缀。应用中心本身属于工作台内置功能。

图纸、工艺与报价三个入口均进入同一任务内的连续协作界面，不能跳过前置确认。详细演示步骤与本地意图边界见 [图纸制造智能体](../modules/engineering/src/README.md)。

## 参考产品与设计取舍

参考公开产品工作流，未复制品牌或宣称具备对应产品的算法能力。

- [Runway Gen-4 Video](https://help.runwayml.com/hc/en-us/articles/37327109429011-Creating-with-Gen-4-Video)：参考素材与提示词、时长、作品预览和任务迭代的创作流程。视频再创作参考 [Runway 官方 Video to Video 教程](https://www.youtube.com/watch?v=B_RfJ1B5wME)。本项目将多种输入组织为独立场景。
- [Siemens Opcenter Scheduling](https://www.siemens.com/en-us/products/opcenter/scheduling-standard/)：参考交互计划板、有限资源约束和方案影响分析。实现设备泳道甘特图、调整前校验、急单及停机推演；本地试算使用确定性启发式规则，不承诺最优解。
- [Paperless Parts](https://www.paperlessparts.com/manufacturing-software/) 及其 [工艺配置说明](https://help.paperlessparts.com/s/article/processes)：参考几何信息、工艺与成本报价相连的工作流。将特征核对、成本假设、报价草稿和工艺规划放在同一工作区；明确展示样例和成本参数。

## 当前演示边界

- ERP、MES、APS 和图纸制造提供本地规则演示。图片、视频和数字人生成等功能可调用已配置的后端应用。
- Studio 的内置预览图 `modules/studio/src/assets/citrus-campaign.png` 和两段 5 秒、10 秒的衍生样片由模块打包。裁剪 Studio 时不携带这些媒体。
- CAD/SolidWorks 上传只登记文件名和大小；始终展示标注清楚的 JX-2048-A 示例模型与预设特征，未解析上传文件。SVG 模型可旋转、切换尺寸视图和高亮特征；不是 CAD 内核。
- 报价按展示的材料、毛坯、工时、准备费、表面处理、检验和毛利假设计算，并导出 CSV 草稿。工艺和 BOM 为预设示例，不构成真实可制造性审核、刀路或生产指令。
- APS 校验设备适配、资源重叠、前后工序、释放时间、停机和时间边界。拖拽后打开确认表单；重新试算、确认方案都只影响本地状态。
- MES 报工约束整数数量及剩余可报数量；首件检验按上下公差判定。APS 与 MES 目前通过入口导航联系，未共享业务状态。离开模块或刷新后业务演示状态重置，只有收藏和最近使用持久化。

## 继续增加模块

沿用 [模块架构](module-architecture.md) 的依赖边界，业务通过 `@agentstart/sdk` 等公开接口接入。纯计算、演示数据通常在各模块 `model.ts`，界面在 `Page.tsx`，模块清单在 `index.tsx`。

在新模块页面上设置 `application: { category, summary, tags }`，在 `apps/workbench/modules.json` 注册后就会进入应用中心、搜索切换器和最近使用。独立包还需在 `apps/workbench/package.json` 声明依赖。用 `load: () => import('./Page')` 保持页面懒加载。

后续服务端接入应在模块内新增服务适配层，替换本地任务生成、CAD 解析及业务持久化；统一处理鉴权、异步任务、取消、失败和审计，再连接真实 ERP/MES。不要把任意服务器代码当作前端运行时插件加载。

## 验证

`pnpm check:modules` 检查依赖边界；`pnpm test:modules`、`pnpm test:erp`、`pnpm test:scenarios` 验证注册、既有 ERP 规则以及排产约束、报工、公差、报价和输入筛选；`pnpm lint` 与 `pnpm build` 验证类型、规范和构建。

浏览器已验证应用搜索/收藏/切换、APS 冲突消解及非法设备拦截、报工数量联动、尺寸超差判定、报价批量成本及 CSV 下载、创作任务和 10 秒视频实际播放；另检查移动端导航与主要页面宽度。
