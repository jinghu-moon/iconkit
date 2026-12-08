import { defineConfig } from '@playwright/test'

const publishedCatalog = process.env.ICONKIT_PICKER_PUBLISHED === 'true'

export default defineConfig({
  testDir: './e2e',
  reporter: 'list',
  workers: 1,
  timeout: publishedCatalog ? 75_000 : 30_000,
  expect: { timeout: publishedCatalog ? 25_000 : 5_000 },
  use: {
    browserName: 'chromium',
    actionTimeout: publishedCatalog ? 25_000 : 5_000,
    baseURL: process.env.ICONKIT_PICKER_URL,
    permissions: ['clipboard-read', 'clipboard-write'],
    viewport: { width: 1280, height: 800 },
    trace: 'retain-on-failure',
  },
})
