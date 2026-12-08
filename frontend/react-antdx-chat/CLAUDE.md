# Workspace architecture

This project is a pnpm workspace. Read `docs/module-architecture.md` before changing package boundaries. Apps own entrypoints and product module installations; packages own SDK/client/UI/chat/runtime; modules own independent business packages. Home, applications, skills, tasks, assistant, projects and artifacts are host-owned features under apps/workbench/src/features, with metadata in apps/workbench/features.json. Business packages must not import their implementations. Import other packages only through declared exports. React and shared workspace packages are peers, with local workspace devDependencies. Never introduce reverse dependencies from SDK or business modules to runtime.

Root commands: `pnpm dev`, `pnpm dev:module --module short-drama`, `pnpm typecheck`, `pnpm check:modules`, `pnpm test`, `pnpm lint`, `pnpm build`, `pnpm build:packages`, `pnpm test:packages`. Application output remains root `dist/`. Package output is each package's `dist/`. Build dependency packages before a single package, e.g. `pnpm --filter @agentstart/module-erp... build`.

`ChatWindow` from `@agentstart/chat/components` supports controlled messages/onSend, a shared AgentSessionProvider session, or its own Agent session. Business components use WorkspaceProvider when they need SDK contexts. Runtime registries are provider-local, never module-level product singletons. Product installations are explicitly configured in `apps/workbench/modules.json`; business module identity/dependencies come from package.json `agentstart` metadata; host features use features.json instead of standalone package manifests.

## 宿主集成（使用 iframe 气泡嵌入）

本应用可被任意宿主后台以 `<iframe src="/chat/">` 形式嵌入右下角悬浮气泡。开发环境可将 `/chat` 代理到本项目的 5073 端口；SDK 也支持跨域接入。

- **通讯桥**：`packages/client/src/host-bridge.ts`（逻辑层）+ `packages/client/src/useHostBridge.ts`（React hooks）。`apps/workbench/src/main.tsx` 启动时调用 `initHostBridge()` 发送 `chat:ready` 并接收宿主上下文；当前用 `useHostContext()` 的 `theme` 跟随宿主深/浅色（外层 `ConfigProvider`）。
- **postMessage 协议**（信封 `{ channel:'boot-school-chat', type, payload }`，收消息用 `event.source === window.parent` 校验）：
  - 子→父：`chat:ready`、`chat:close`（请求关闭气泡，调 `requestClose()`）、`chat:dock`（侧边停靠/还原，调 `requestDock(next)`）、`chat:event`（业务通知，调 `notifyHost(name,data)`）。
  - 父→子：`host:context`（`{token,user,theme,locale}`）、`host:open`/`host:close`（气泡开合，`useHostOpen()`）、`host:dock`（停靠回执，`useHostDock()`）、`host:command`（通用指令，`useHostCommand()`）。
- **侧边停靠**：`Copilot.tsx` 头部的停靠按钮(`LayoutOutlined`,仅 `isEmbedded` 显示)调 `requestDock(!docked)`,宿主据此压缩主应用并把本面板固定到右侧满高;按钮高亮由 `useHostDock()` 跟随宿主回执。
- 宿主侧需要实现对应的接入逻辑，SDK 实现在本项目 `apps/workbench/public/chat-frame.js`。修改协议时需同步更新宿主应用。
- 独立打开 `/chat/`（非 iframe）时 `isEmbedded=false`，通讯能力自动退化为空操作，不影响本地开发。

This React project is independent from the host application and does not share its build, lint, or routing configuration.

## Build and development

Use pnpm only. Root TypeScript config covers apps, packages and modules with the `source` condition. Application Vite config is `apps/workbench/vite.config.ts`; it reads environment files from the workspace root. Library builds externalize peers and generate ESM plus declarations and CSS. `pnpm test:packages` needs `pnpm build:packages` first and checks the default dist exports without source aliases.

Keep the existing Tailwind and CSS conventions when moving components; share theme tokens through UI and Ant Design. Business assets belong inside the owning package. Module index metadata must come from package.json agentstart metadata. Keep Copilot, iframe bridge, hash navigation and the `/chatapi` proxy compatible. Do not publish packages as part of ordinary source changes.

## Agent integration

`packages/client/src/useChat.ts` owns existing SDK chat state, `provider.ts` owns the Agent API adapter. UI components use official @ant-design/x primitives; SDK hooks and transport are from @ant-design/x-sdk; Markdown is from @ant-design/x-markdown. XMarkdown light/dark CSS must be imported by the consuming app.

Host authentication is refreshed for each request. Managed iframes wait for host:context before mounting the application. Preserve query appId/appCode/debug/workflowId routing and existing approvals/cancellation behavior. The public ChatWindow supports controlled mode without mounting built-in transport; shared mode reuses the enclosing AgentSessionProvider.
