# @agentstart/module-engineering

- 工作台注册：`import module from '@agentstart/module-engineering'`
- React 组件：`import { WorkflowPage, BomPage } from '@agentstart/module-engineering/components'`
- 开发预览：`pnpm --filter @agentstart/module-engineering dev`
- 检查：`pnpm --filter @agentstart/module-engineering typecheck` / `pnpm --filter @agentstart/module-engineering test`
- 构建（含依赖）：`pnpm --filter @agentstart/module-engineering... build`

业务组件所需 Provider、样式接入和发布流程见 [模块架构](../../docs/module-architecture.md)。
