# Vue Starter

Read README.md and ../STARTER.md (if present) before changing module boundaries.
The customer entry points are src/product/config.ts, src/product/modules.ts and src/modules/.
Use the public @shell interface for business modules. Keep menu and routing metadata in a single page declaration. Preserve the AI routes AgentChat, AgentApps and ModelList.
The application consumes a packed vue-agent-start library in vendor/. Run pnpm vendor:refresh in the platform checkout after library changes. The consumer should never need adjacent source directories.
Run pnpm test and pnpm build. Use MOCK=true pnpm dev for an offline session. The default development server proxies the real backend.
The platform maintains the upgrade snapshot. Customer projects retain the original starter.lock.json.
