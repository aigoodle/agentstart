# 采购订单示例

整目录复制到使用同一 Vue 基座的项目。在 `src/product/modules.ts` 导入 `../modules/example/module` 的默认导出并加入 `modules` 数组，菜单、详情路由和首页待验收列表随模块启用。

- `module.ts` 定义列表和详情。若保留原模块再派生一份，统一替换目录中的 `procurement`，让模块 ID、路由名、路径、页面链接和存储各自独立。
- `model.ts` 放样例、字段校验、筛选和状态转换。金额以分存储。每单一种物料，按整单确认到货、验收入库。
- `useOrders.ts` 通过基座按产品、租户和用户共享浏览器本地数据。更改样例或数据结构后可更新 `orders-v1` 键。接入业务 API 时在这里封装查询、创建、到货和入库请求，把两个页面中的本地赋值换成对应调用，由服务端分配单号并校验状态。
- `Orders.vue` 和 `OrderDetail.vue` 负责列表、新建和详情，`Widget.vue` 展示最近两笔待验收订单。

在项目根目录执行 `node --test src/modules/example/model.test.mjs`。手动验证时，新建一笔订单、确认到货、从首页点进该订单并验收入库，刷新后按单号搜索应显示已入库。
