# 工单看板

将 `tickets/` 整个目录复制到 Vue 基座的 `src/modules/`，在 `src/product/modules.ts` 导入 `import tickets from '../modules/tickets/module'`，将 `tickets` 加入现有 `modules` 数组。登录后打开 `/tickets`。无需注册其他业务模块。

- 在 `module.ts` 设置菜单、路径与主面板摘要。仅需看板时可去掉 `dashboard`。
- 在 `model.ts` 修改维修班组、样例工单和状态规则。修改初始数据后，已有浏览器记录仍优先使用。修改数据结构时同步调整 `validTickets` 和 `store.ts` 的存储版本。
- 在 `Board.vue` 修改看板和表单，在 `Widget.vue` 修改主面板统计。页面支持检索、紧急筛选、新建、分派和完工登记。
- 演示数据仅存当前浏览器，按账号隔离。接真实业务时将 `store.ts` 换成业务数据服务，创建、分派和完工改由服务端校验权限与状态并保存。

在项目根目录执行 `node --test src/modules/tickets/model.test.mjs` 验证流程。
