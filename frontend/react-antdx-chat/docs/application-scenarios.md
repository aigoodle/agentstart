# 多应用工作台演示

本轮在既有 ERP 应用之外增加 17 个场景，共 18 个应用入口。代码统一构建、部署；应用按业务域组织为源码模块，同一模块可提供多个场景页面，避免每个菜单都成为一个独立项目。

## 入口与可体验内容

应用中心 `/chat/#/applications` 自动读取模块页面的 `application` 元数据，提供分类、关键词搜索、收藏和最近使用；顶栏可搜索切换应用，侧栏仅保留常用导航及最近四项。收藏、最近使用存于浏览器 `agentstart.applications.v1`。

| 模块 | 场景 | 入口 |
| --- | --- | --- |
| ERP | 经营、库存、供应商、销售和采购等既有功能 | `/erp` |
| 创作工作室 | 文生图、自媒体封面、产品海报 | `/studio`、`/studio/cover`、`/studio/product` |
| 创作工作室 | 文生视频、图生视频、视频＋文字再创作、分镜 | `/studio/video`、`/studio/image-video`、`/studio/remix`、`/studio/storyboard` |
| MES | 生产驾驶舱、工单开工与报工、首件尺寸检验 | `/mes`、`/mes/orders`、`/mes/quality` |
| APS | 资源甘特图、急单插单、停机与设备负荷 | `/aps`、`/aps/urgent`、`/aps/capacity` |
| 工程技术 | 图纸特征、加工报价、工艺草案、装配 BOM | `/engineering`、`/engineering/quote`、`/engineering/process`、`/engineering/bom` |

表中应用路径均加 `/chat/#` 前缀。应用中心本身是导航入口，不计入 18 个业务场景。

图纸、工艺与报价现已升级为同一任务内的连续协作界面：AI 对话、执行进度、图纸定位、人工复核、工艺确认和报价版本联动。三个入口均进入完整任务，不能跳过前置确认。详细演示步骤与本地意图边界见 [图纸制造智能体](../src/modules/engineering/README.md)。

## 参考产品与设计取舍

参考公开产品工作流，未复制品牌或宣称具备对应产品的算法能力。

- [Runway Gen-4 Video](https://help.runwayml.com/hc/en-us/articles/37327109429011-Creating-with-Gen-4-Video)：参考素材与提示词、时长、作品预览和任务迭代的创作流程。视频再创作参考 [Runway 官方 Video to Video 教程](https://www.youtube.com/watch?v=B_RfJ1B5wME)。本项目将多种输入组织为独立场景。
- [Siemens Opcenter Scheduling](https://www.siemens.com/en-us/products/opcenter/scheduling-standard/)：参考交互计划板、有限资源约束和方案影响分析。实现设备泳道甘特图、调整前校验、急单及停机推演；本地试算使用确定性启发式规则，不承诺最优解。
- [Paperless Parts](https://www.paperlessparts.com/manufacturing-software/) 及其 [工艺配置说明](https://help.paperlessparts.com/s/article/processes)：参考几何信息、工艺与成本报价相连的工作流。将特征核对、成本假设、报价草稿和工艺规划放在同一工作区；明确展示样例和成本参数。

## 当前演示边界

- 所有新增业务功能均无接口请求，不调用模型、ERP/MES、CAD 解析器或生产设备。
- 创作提示词、上传参考素材及生成状态仅用于本地流程体验。结果为固定内置图片和样片，不随输入重新生成，也不会转换用户上传的视频。5/10 秒 MP4 由同一静帧制作镜头运动，支持实际播放、下载。分镜是预设规则内容。
- 内置图片为本轮 AI 生成的虚构柑橘饮品视觉，文件 `public/demo/citrus-campaign.png`；两个视频为其本地衍生物。没有外部品牌素材或远程媒体依赖。
- CAD/SolidWorks 上传只登记文件名和大小；始终展示标注清楚的 JX-2048-A 示例模型与预设特征，未解析上传文件。SVG 模型可旋转、切换尺寸视图和高亮特征；不是 CAD 内核。
- 报价按展示的材料、毛坯、工时、准备费、表面处理、检验和毛利假设计算，并导出 CSV 草稿。工艺和 BOM 为预设示例，不构成真实可制造性审核、刀路或生产指令。
- APS 校验设备适配、资源重叠、前后工序、释放时间、停机和时间边界。拖拽后打开确认表单；重新试算、确认方案都只影响本地状态。
- MES 报工约束整数数量及剩余可报数量；首件检验按上下公差判定。APS 与 MES 目前通过入口导航联系，未共享业务状态。离开模块或刷新后业务演示状态重置，只有收藏和最近使用持久化。

## 继续增加模块

沿用 [模块架构](module-architecture.md) 的依赖边界：业务只依赖 `platform` 公开契约，不导入其他业务模块内部实现。纯计算、演示数据在各模块 `model.ts`，界面在 `Page.tsx`，模块清单在 `index.tsx`。

在新模块页面上设置 `application: { category, summary, tags }`，并在 `src/shell/registry.ts` 加入该模块，就会自动进入应用中心、搜索切换器和最近使用。设置 `menu: false` 可以避免大量应用堆满侧栏。`load: () => import('./Page')` 保持页面懒加载。按业务域划分模块，同一模块多个入口可共用页面和模型。

后续服务端接入应在模块内新增服务适配层，替换本地任务生成、CAD 解析及业务持久化；统一处理鉴权、异步任务、取消、失败和审计，再连接真实 ERP/MES。不要把任意服务器代码当作前端运行时插件加载。

## 验证

`pnpm check:modules` 检查依赖边界；`pnpm test:modules`、`pnpm test:erp`、`pnpm test:scenarios` 验证注册、既有 ERP 规则以及排产约束、报工、公差、报价和输入筛选；`pnpm lint` 与 `pnpm build` 验证类型、规范和构建。

浏览器已验证应用搜索/收藏/切换、APS 冲突消解及非法设备拦截、报工数量联动、尺寸超差判定、报价批量成本及 CSV 下载、创作任务和 10 秒视频实际播放；另检查移动端导航与主要页面宽度。
