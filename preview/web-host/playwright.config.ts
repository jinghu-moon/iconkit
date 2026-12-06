import { defineConfig } from '@playwright/test'

export default defineConfig({
  testDir: './e2e',
  reporter: 'list',
  workers: 1,
  use: {
    browserName: 'chromium',
    actionTimeout: 5_000,
    baseURL: process.env.ICONKIT_PICKER_URL,
    permissions: ['clipboard-read', 'clipboard-write'],
    viewport: { width: 1280, height: 800 },
    trace: 'retain-on-failure',
  },
})
