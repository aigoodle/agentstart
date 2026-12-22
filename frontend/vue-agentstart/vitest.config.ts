import { fileURLToPath, URL } from 'node:url';

import vue from '@vitejs/plugin-vue';
import { defineConfig } from 'vitest/config';

export default defineConfig({
  plugins: [vue()],
  server: {
    fs: { allow: ['.', fileURLToPath(new URL('../../docs/evaluation-center', import.meta.url))] },
  },
  resolve: {
    alias: {
      '@': fileURLToPath(new URL('./src/agent-flow', import.meta.url)),
    },
  },
  test: {
    environment: 'happy-dom',
    include: ['src/**/*.test.ts'],
  },
});
