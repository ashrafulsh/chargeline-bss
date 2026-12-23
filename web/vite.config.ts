import react from '@vitejs/plugin-react'
import type { BuildEnvironmentOptions } from 'vite'
import { defineConfig } from 'vitest/config'

const SAFE_PAGE = "default-src 'self'; style-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'; base-uri 'none'"

export const parted: BuildEnvironmentOptions = {
  manifest: true,
  chunkSizeWarningLimit: 1500,
  rolldownOptions: { output: { codeSplitting: { groups: [{ name: 'charts', test: /node_modules[\\/](echarts|zrender)[\\/]/ }] } } },
}

export default defineConfig(({ mode }) => ({
  plugins: [react()],
  server: {
    host: '127.0.0.1',
    port: 21040,
    strictPort: true,
    proxy: { '/api': 'http://127.0.0.1:21000', '/auth': 'http://127.0.0.1:21000' },
  },
  preview: { host: '127.0.0.1', port: 21040, strictPort: true, headers: { 'Content-Security-Policy': SAFE_PAGE } },
  build: { ...parted, outDir: mode === 'gallery' ? 'dist-gallery' : 'dist' },
  test: {
    projects: [
      { extends: true, test: { name: 'pages', environment: 'jsdom', include: ['src/**/*.test.{ts,tsx}'], setupFiles: 'src/browser-parts.ts', testTimeout: 20_000 } },
      { extends: true, test: { name: 'guards', environment: 'node', include: ['guards/**/*.test.ts'], testTimeout: 20_000 } },
    ],
    coverage: {
      provider: 'v8',
      include: ['src/**'],
      exclude: ['src/generated/**', 'src/main.tsx', 'src/browser-parts.ts'],
      thresholds: { lines: 80 },
    },
  },
}))
