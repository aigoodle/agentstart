import { fileURLToPath, URL } from 'node:url'

import vue from '@vitejs/plugin-vue'
import tailwindcss from '@tailwindcss/vite'
import { defineConfig, loadEnv } from 'vite'

import { agentStartMock } from './mock/plugin.js'

// https://vite.dev/config/
export default defineConfig(({ mode }) => {
  const env = loadEnv(mode, process.cwd(), '')
  // 默认连接真实后端，pnpm dev:mock 也能在 Windows 上直接运行。
  const useMock = mode === 'mock' || env.MOCK === 'true'
  const apiTarget = env.VITE_AGENT_API_TARGET || 'http://localhost:18090'
  const chatIframeTarget = env.VITE_CHAT_IFRAME_DEV_TARGET || 'http://localhost:5073'
  const devPort = Number(env.VITE_PORT) || 5173

  return {
    plugins: [
      tailwindcss(),
      vue(),
      ...(useMock ? [agentStartMock()] : []),
    ],
    define: {
      __USE_MOCK__: JSON.stringify(useMock),
    },
    resolve: {
      alias: { '@shell': fileURLToPath(new URL('./src/framework/public.ts', import.meta.url)) },
      dedupe: ['vue', 'pinia', 'vue-router'],
    },
    server: {
      // 监听所有网卡地址，便于通过局域网 IP 访问；仍可用 --port 自定义启动端口。
      host: '0.0.0.0',
      port: devPort,
      watch: { usePolling: true, interval: 500 },
      proxy: useMock
        ? undefined
        : {
            '/api': {
              target: apiTarget,
              changeOrigin: true,
              rewrite: (path) => path.replace(/^\/api/, ''),
              ws: true,
            },
            // react-antdx-chat 使用 /chat/ 作为 Vite base；保留前缀转发，
            // 这样 iframe 内的 JS/CSS 资源也会继续命中聊天项目。
            '/chat/': {
              target: chatIframeTarget,
              changeOrigin: true,
              ws: true,
            },
            // 聊天项目固定通过 /chatapi/agent-start 访问 Agent 后端。
            '/chatapi': {
              target: apiTarget,
              changeOrigin: true,
              rewrite: (path) => path.replace(/^\/chatapi/, ''),
              ws: true,
            },
          },
    },
  }
})
