import { defineConfig, devices } from '@playwright/test'
import { API_URL, DASHBOARD_URL } from './e2e/support/env.ts'

const ci = Boolean(process.env.CI)

/**
 * End-to-end tests: the built dashboard, in a real browser, against a real backend
 * (docker compose, or any TPS given by TPS_API_URL). Nothing is mocked: the browser
 * calls the API across origins, so CORS is exercised too. See docs/frontend.md.
 */
export default defineConfig({
  testDir: 'e2e',
  // One flow after another: they share the backend and its demo users.
  workers: 1,
  // A pending payment is completed by the backend's worker, in seconds.
  timeout: 120_000,
  expect: { timeout: 15_000 },
  forbidOnly: ci,
  retries: ci ? 1 : 0,
  reporter: ci ? [['list'], ['html', { open: 'never' }]] : [['list']],
  globalSetup: './e2e/support/global-setup.ts',
  use: {
    baseURL: DASHBOARD_URL,
    trace: 'retain-on-failure',
    screenshot: 'only-on-failure',
  },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
  // The production build, served as Vercel would serve it, pointed at the API.
  webServer: {
    command: 'npx vite build && npx vite preview',
    url: DASHBOARD_URL,
    reuseExistingServer: false,
    timeout: 180_000,
    env: { VITE_API_BASE_URL: API_URL },
  },
})
