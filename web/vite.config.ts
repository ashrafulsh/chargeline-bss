import react from '@vitejs/plugin-react'
import { defineConfig } from 'vitest/config'

export default defineConfig({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    port: 21040,
    strictPort: true,
    proxy: { '/api': 'http://127.0.0.1:21000' },
  },
  build: { chunkSizeWarningLimit: 1000 },
  test: {
    environment: 'jsdom',
    setupFiles: 'src/browser-parts.ts',
    coverage: {
      provider: 'v8',
      include: ['src/**'],
      exclude: ['src/generated/**', 'src/main.tsx', 'src/browser-parts.ts'],
      thresholds: { lines: 80 },
    },
  },
})
