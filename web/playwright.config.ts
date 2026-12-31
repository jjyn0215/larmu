import { defineConfig } from '@playwright/test';

/*
 * Browser tests of what jsdom cannot show (W11 review 2026-10-24): real Web Locks (steal, abort), `storage` events between
 * tabs, IndexedDB commits across a reload, a frozen page (CDP). The installed Google Chrome is used (`channel: 'chrome'`) —
 * nothing is downloaded. The app runs on Vite's dev server against the mock API (`?mock=e2e&ringAt=…`). Run through
 * `larmu-heavy pnpm -C web test:e2e`; one worker, tests one after another.
 */
const PORT = 5199;
/**
 * Opt-in GPU (`LARMU_E2E_GPU=1`): headless Chrome draws with SwiftShader (CPU) by default; ANGLE over Vulkan uses the machine's
 * GPU instead (measured on this LXC: Radeon 780M, no errors, no difference in test time) — so the default stays as it is.
 */
const GPU_ARGS = process.env.LARMU_E2E_GPU === '1' ? ['--use-gl=angle', '--use-angle=vulkan'] : [];
/**
 * Web v4 is the default from V8 (docs/web-v4-plan.md 3.2, app/uiFlag.ts buildDefaultV4). The old screens' specs keep running
 * the old screens until V9 deletes them: their browsers start with the kept choice `"v4": false` (as `?ui=v3` leaves it; an
 * address's `?ui=v4` still wins). The v4 specs and responsive.spec.ts (the 6.1 checks on the v4 default) start empty.
 */
const OLD_SCREENS = {
  cookies: [],
  origins: [{ origin: `http://127.0.0.1:${PORT}`, localStorage: [{ name: 'larmu.web.ui', value: JSON.stringify({ v4: false }) }] }],
};
export default defineConfig({
  testDir: './e2e',
  workers: 1,
  fullyParallel: false,
  timeout: 60_000,
  reporter: 'list',
  outputDir: './test-results',
  use: { channel: 'chrome', headless: true, locale: 'ko-KR', baseURL: `http://127.0.0.1:${PORT}`, launchOptions: { args: GPU_ARGS } },
  projects: [
    { name: 'v4', testMatch: ['v4/**/*.spec.ts', 'responsive.spec.ts'] },
    { name: 'v3', testIgnore: ['v4/**', 'responsive.spec.ts'], use: { storageState: OLD_SCREENS } },
  ],
  webServer: {
    // The tokens CSS and the languages' dictionaries (drafts and en-XA too, as `pnpm dev`) are generated (not in git): make them first.
    command: `node scripts/gen-tokens-css.mjs && node scripts/gen-strings.mjs --drafts && pnpm exec vite --host 127.0.0.1 --port ${PORT} --strictPort`,
    url: `http://127.0.0.1:${PORT}`,
    reuseExistingServer: false,
    timeout: 60_000,
    // e2e/plain-http.spec.ts asks for it as http://larmu.test (a plain-HTTP origin, mapped to loopback in its browser).
    // A Google client ID (made up: nothing reaches Google). The landing's Google button is off unless the run asks for it
    // (`VITE_LANDING_GIS=1 pnpm test:e2e`, as the release build has it: deploy/README): e2e/landing.spec.ts checks the landing
    // then asks Google for nothing (off) or only for Google's button, stood in for (on). The mocks (`?mock=`) stand in either way.
    env: {
      __VITE_ADDITIONAL_SERVER_ALLOWED_HOSTS: 'larmu.test', VITE_GOOGLE_CLIENT_ID: 'e2e-client.apps.googleusercontent.com',
      VITE_LANDING_GIS: process.env.VITE_LANDING_GIS === '1' ? '1' : '',
    },
  },
});
