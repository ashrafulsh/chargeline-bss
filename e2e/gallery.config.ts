import { defineConfig, devices } from '@playwright/test'

const address = 'http://127.0.0.1:21040'

export default defineConfig({
  testDir: 'tests',
  testMatch: 'gallery.spec.ts',
  outputDir: 'test-results/gallery',
  forbidOnly: Boolean(process.env['CI']),
  fullyParallel: true,
  retries: 0,
  timeout: 30_000,
  workers: 4,
  reporter: 'list',
  snapshotPathTemplate: '../docs/gallery/{arg}{ext}',
  expect: { toHaveScreenshot: { maxDiffPixels: 50 } },
  use: { ...devices['Desktop Chrome'], baseURL: address, reducedMotion: 'reduce' },
  webServer: {
    command: 'node node_modules/vite/bin/vite.js preview --outDir dist-gallery --configLoader native',
    cwd: '../web',
    url: address,
  },
})
