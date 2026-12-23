import { defineConfig, loadEnv } from 'vite'
import { fileURLToPath } from 'node:url'
const workspaceRoot = fileURLToPath(new URL('../../', import.meta.url))
import react from '@vitejs/plugin-react'
import tailwindcss from '@tailwindcss/vite'
import { Features } from 'lightningcss'
import { workspaceModules } from '../../tooling/module-build/workspace-modules'

export default defineConfig(({ mode }) => {
  const env = { ...loadEnv(mode, workspaceRoot, ''), ...process.env } as Record<string, string>

  // 端口优先级：CLI `--port` (Vite 自动透传) > VITE_PORT > PORT (云平台/容器约定) > 5173
  const port = Number(env.VITE_PORT || env.PORT) || 5073
  // VITE_HOST: 留空或 "true" → 监听 0.0.0.0（局域网可访问，Vite 会打印本机 IP）；
  // 也可以填具体地址，例如 127.0.0.1 仅本机访问。
  const rawHost = env.VITE_HOST?.trim()
  const host: string | boolean =
    !rawHost || rawHost === 'true' ? true : rawHost === 'false' ? false : rawHost
  const strictPort = env.VITE_STRICT_PORT === 'true'
  const apiTarget = env.VITE_AGENT_API_TARGET || 'http://127.0.0.1:18090'

  const rawBase = env.VITE_BASE?.trim() || '/chat/'
  const base = rawBase.endsWith('/') ? rawBase : `${rawBase}/`

  return {
    base,
    envDir: workspaceRoot,
    resolve: { conditions: ['source', 'module', 'browser', 'development|production'], dedupe: ['react', 'react-dom', '@agentstart/sdk'] },
    plugins: [workspaceModules(workspaceRoot, env), react(), tailwindcss()],
    // Tailwind 的开发输出包含原生 CSS 嵌套；旧 Chrome 会忽略其中的 dark:/hover:。
    // 开发与构建都转换为兼容选择器，并为现代颜色函数生成回退值。
    css: {
      transformer: 'lightningcss',
      lightningcss: {
        targets: { chrome: 100 << 16 },
        include: Features.Nesting,
      },
    },
    build: {
      cssTarget: 'chrome100',
      outDir: fileURLToPath(new URL('../../dist', import.meta.url)),
      emptyOutDir: true,
    },
    server: {
      watch: env.VITE_USE_POLLING === 'true' ? { usePolling: true, interval: 500 } : undefined,
      host,
      port,
      strictPort,
      proxy: {
        '/chatapi': {
          target: apiTarget,
          changeOrigin: true,
          rewrite: (p) => p.replace(/^\/chatapi/, ''),
        },
      },
    },
    preview: {
      host,
      port,
      strictPort,
    },
  }
})
