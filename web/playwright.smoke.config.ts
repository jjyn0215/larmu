import { defineConfig } from '@playwright/test';

/*
 * The real-server smoke (docs/server-go-plan.md 3.4, smoke/server.spec.ts): the built web behind the deploy Caddyfile, the
 * server and PostgreSQL already running — started by .github/ci/server-e2e.sh (the deploy compose stack, the Kotlin server
 * or the Go server) — at LARMU_SMOKE_URL, the address WEB_ORIGINS allows. No dev server and no mock API: nothing here
 * starts anything. The installed Google Chrome, one worker, as playwright.config.ts.
 */
const url = process.env.LARMU_SMOKE_URL;
if (!url) throw new Error('LARMU_SMOKE_URL: the address of the running stack (e.g. http://localhost:8088)');
export default defineConfig({
  testDir: './smoke',
  workers: 1,
  fullyParallel: false,
  timeout: 180_000,
  expect: { timeout: 15_000 },
  reporter: [['list'], ['html', { open: 'never', outputFolder: 'playwright-report/smoke' }]],
  outputDir: './test-results/smoke',
  use: { channel: 'chrome', headless: true, locale: 'ko-KR', timezoneId: 'Asia/Seoul', baseURL: url, trace: 'retain-on-failure' },
});
