import { defineConfig, devices } from '@playwright/test';

/**
 * Browser checks against the k3d demo stand (k8s/README.md) — no local Vite server, the stand serves the bundle:
 *   STAND_URL=http://app.nexlify.localhost:8880 corepack pnpm exec playwright test -c playwright.stand.config.ts
 * Chromium resolves *.localhost to the loopback itself, so no /etc/hosts entries are needed.
 */
export default defineConfig({
  testDir: './e2e',
  testMatch: /stand-.*\.spec\.ts/,
  retries: 0,
  reporter: 'list',
  use: { trace: 'retain-on-failure', screenshot: 'only-on-failure' },
  projects: [{ name: 'chromium', use: { ...devices['Desktop Chrome'] } }],
});
