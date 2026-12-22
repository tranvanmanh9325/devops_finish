import { readFileSync } from 'node:fs'
import { defineConfig } from '@playwright/test'

// The stack's own .env holds the demo password.
if (!process.env.SEED_USER_PASSWORD) {
  const line = readFileSync(new URL('../.env', import.meta.url), 'utf8').split(/\r?\n/).find((l) => l.startsWith('SEED_USER_PASSWORD='))
  process.env.SEED_USER_PASSWORD = line?.slice('SEED_USER_PASSWORD='.length)
}

export default defineConfig({
  testDir: './e2e',
  timeout: 180_000,
  expect: { timeout: 20_000 },
  workers: 1,
  use: {
    baseURL: process.env.PUBLIC_URL ?? 'http://localhost',
    permissions: ['camera', 'microphone'],
    launchOptions: { args: ['--use-fake-device-for-media-stream', '--use-fake-ui-for-media-stream'] },
    screenshot: 'only-on-failure',
  },
})
