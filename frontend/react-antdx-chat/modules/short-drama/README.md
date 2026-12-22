# @agentstart/module-short-drama

- 工作台注册：`import module from '@agentstart/module-short-drama'`
- React 组件：`import { Page } from '@agentstart/module-short-drama/components'`
- 开发预览：`pnpm --filter @agentstart/module-short-drama dev`
- 检查：`pnpm --filter @agentstart/module-short-drama typecheck` / `pnpm --filter @agentstart/module-short-drama test`
- 构建（含依赖）：`pnpm --filter @agentstart/module-short-drama... build`

业务组件所需 Provider、样式接入和发布流程见 [模块架构](../../docs/module-architecture.md)。

制片台为默认入口，支持本机拆镜与预览、素材上传、智能拆镜和按时间轴合成。服务端依赖、COS 接入和流程发布见[短剧工坊部署与使用](../../../../docs/short-drama.md)。
