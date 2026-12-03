import { defineConfig } from '@playwright/test';

/*
 * Web check against the real local stack (README: stack.sh up, Caddy on WEBCHECK_BASE). No web server of its own: the app is
 * the one Caddy serves. One worker; flows run one after another (they share one database and real time).
 */
const RUN = process.env.WEBCHECK_RUN ?? `${process.env.HOME}/device-runs/web-check`;
export default defineConfig({
  testDir: './flows',
  workers: 1,
  fullyParallel: false,
  timeout: 900_000,
  expect: { timeout: 10_000 },
  reporter: [['list'], ['json', { outputFile: `${RUN}/playwright-report.json` }]],
  outputDir: `${RUN}/pw-results`,
  use: {
    channel: 'chrome', headless: true, locale: 'ko-KR', timezoneId: 'Asia/Seoul',
    baseURL: process.env.WEBCHECK_BASE ?? 'http://localhost:18090',
    trace: 'retain-on-failure', screenshot: 'only-on-failure', actionTimeout: 15_000,
  },
});
