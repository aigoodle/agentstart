# 库存管理

把本目录复制到 Vue 基座的 `src/modules/inventory/`，在 `src/product/modules.ts` 导入 `import inventory from '../modules/inventory/module'`，将 `inventory` 加入 `modules` 数组。无需安装额外业务包。访问 `/inventory`，筛选「待补货」，给光电传感器入库 16 只。达到安全量后，该行移出待补货列表，主面板和出入库流水同步更新。

- `module.ts` 定义页面与主面板摘要。修改模块 ID 时同步调整 `stock.ts` 的存储命名空间。
- `model.ts` 提供虚构物料、库存校验和流水规则。库存以整数计量，保留最近 100 笔变动。运行 `node --test src/modules/inventory/model.test.mjs` 验证。
- `stock.ts` 使用基座按用户保存演示数据。调整数据结构时更新 `stock-v1` 版本键。接入真实仓储接口时，在这里读取库存并提交变动，由服务端核验权限、处理并发并持久化库存和流水。
- `Inventory.vue` 负责列表和登记表单，`Widget.vue` 仅展示缺口比例最高的三种物料。中央竖线为安全量，达到安全量两倍时水位条满格。
