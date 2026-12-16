import { defineConfig } from '@playwright/test'

const banco = process.env.E2E_DB_URL ?? 'jdbc:postgresql://127.0.0.1:55443/casa_e2e'

export default defineConfig({
  testDir: './e2e',
  workers: 1,
  use: {
    baseURL: 'http://127.0.0.1:5173',
    channel: process.env.PLAYWRIGHT_CHANNEL || undefined,
    trace: 'retain-on-failure',
  },
  webServer: [
    {
      command: 'java -jar ../backend/target/casa-das-molduras.jar',
      url: 'http://127.0.0.1:8080/health',
      reuseExistingServer: false,
      env: {
        DB_URL: banco,
        DB_USER: process.env.E2E_DB_USER ?? 'ecommerce_app',
        DB_PASSWORD: process.env.E2E_DB_PASSWORD ?? 'e2e',
        MAIL_TRANSPORT: 'outbox',
        MAIL_OUTBOX_DIR: 'test-results/outbox',
      },
    },
    {
      command: 'node node_modules/vite/bin/vite.js',
      url: 'http://127.0.0.1:5173',
      reuseExistingServer: false,
    },
  ],
})
