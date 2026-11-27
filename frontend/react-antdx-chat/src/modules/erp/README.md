# ERP 智能体模块

前端静态工作台，以 JH_ERP 的进销存业务结构为参考。所有企业名称、商品、单据和金额均为虚构演示数据，不读取或修改 JH_ERP 的实际记录。

## 入口和交互

- 注册入口：`index.tsx`，在工作台模块清单中安装一次，侧栏自动出现“ERP 智能体”。
- 地址：`#/erp`；内部功能通过 `?view=inventory|suppliers|sales|purchases|customers` 切换，可直接访问及刷新恢复。
- 经营概览：缺料与交期提醒、可点击指标、库存异常、采购逾期、销售趋势、业务流转入口。
- 业务分区：搜索、状态筛选、空结果、记录详情、针对选中记录的演示分析。
- 智能体：预设场景及文本输入，展示关联事实、处理建议与演示草稿。草稿能重新打开，切换 ERP 分区时保留；离开整个模块或刷新页面会清空。
- 所有草稿只供预览，不会创建真实采购单、执行审批、发消息或写入 ERP。

## 目录职责

```text
index.tsx                模块声明与菜单入口
Page.tsx                 模块内导航、会话状态和组件装配
types.ts                 数据及分析结果类型
components/              概览、业务表格、智能体、详情/草稿抽屉
services/demo-data.ts     虚构数据
services/catalog.ts       分区列定义、数据投影和筛选
services/demo-agent.ts    可替换的本地规则分析器
```

本模块只依赖平台的导航契约，不依赖聊天模块、工作台内部 hooks 或 JH_ERP 的 Vue 代码。样式使用 Tailwind 和平台主题变量，跟随明亮/暗黑外观；业务表格在窄屏内部横向滚动。

## JH_ERP 对照

| 当前分区 | 参考源码（相对于 JH_ERP/jshERP-web/src/views）                                           |
| -------- | ---------------------------------------------------------------------------------------- |
| 库存     | `report/MaterialStock.vue`、`report/StockWarningReport.vue`、`material/MaterialList.vue` |
| 供应商   | `system/VendorList.vue`                                                                  |
| 销售订单 | `bill/SaleOrderList.vue`                                                                 |
| 采购订单 | `bill/PurchaseOrderList.vue`                                                             |
| 客户     | `system/CustomerList.vue`                                                                |

仅借鉴业务边界与名称，没有复制外部项目组件或引入跨项目源码依赖。

## 演示规则和后续接入

可用库存 = 现存量 − 已占用量；低于安全库存触发预警。演示补货目标是安全库存的两倍，建议追加量 = max(0, 目标 − 可用量 − 未到货采购量)。这个目标只是演示规则，实际接入时应由业务配置或需求预测确定。

未到货数量不能保证交期，因此计划同时提示核实实际到货日期；应收余额也不直接标记为逾期。明确的商品、单据和用户意图优先于当前分区，不跨场景误用分析模板。

后续用业务 API 的数据适配器替换演示数据，再把 `buildDemoPlan` 替换为服务端智能体调用，保持视图所使用的类型边界。鉴权、租户隔离和真实写操作校验均由服务端实现。

验证：`pnpm test:erp`、`pnpm check:modules`、`pnpm lint`、`pnpm build`。
