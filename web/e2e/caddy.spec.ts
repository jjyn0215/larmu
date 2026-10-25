import { spawn, type ChildProcess } from 'node:child_process';
import { existsSync, mkdtempSync, readdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs';
import { tmpdir } from 'node:os';
import { join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { expect, test } from '@playwright/test';

/*
 * W13: the deploy Caddyfile's headers on the built app, served by a real Caddy (`LARMU_CADDY` = path to a caddy binary, the
 * same version as deploy/compose.yaml; skipped without it). Run `pnpm build` first. Caddy runs as this test's own process on
 * 127.0.0.1:5197 (the Tailscale `:80` site) and 127.0.0.1:5198 (the Cloudflare Tunnel `:8081` site, I4) with the Caddyfile's
 * site addresses and root swapped for it; the API upstream is unreachable on purpose (the app then shows its sign-in page).
 */
const CADDY = process.env.LARMU_CADDY;
const PORT = 5197;
const TUNNEL_PORT = 5198;
const BASE = `http://127.0.0.1:${PORT}`;
const TUNNEL = `http://127.0.0.1:${TUNNEL_PORT}`;
const AUTH_DOMAIN = 'example-project.firebaseapp.com';
const web = fileURLToPath(new URL('..', import.meta.url));
const dist = join(web, 'dist');

test.describe('deploy Caddyfile on the built app', () => {
  test.skip(!CADDY || !existsSync(join(dist, 'index.html')), 'needs LARMU_CADDY and a build (pnpm build)');
  let caddy: ChildProcess | null = null;
  let dir = '';

  test.beforeAll(async () => {
    dir = mkdtempSync(join(tmpdir(), 'larmu-caddy-'));
    const config = readFileSync(join(web, '../deploy/Caddyfile'), 'utf8').replace('\n:80 {', `\nhttp://127.0.0.1:${PORT} {`)
      .replace('\n:8081 {', `\nhttp://127.0.0.1:${TUNNEL_PORT} {`).replace('servers :8081 {', `servers :${TUNNEL_PORT} {`).replaceAll('root * /srv', `root * ${dist}`);
    writeFileSync(join(dir, 'Caddyfile'), config);
    caddy = spawn(CADDY!, ['run', '--config', join(dir, 'Caddyfile'), '--adapter', 'caddyfile'],
      { env: { ...process.env, LARMU_FIREBASE_AUTH_DOMAIN: AUTH_DOMAIN, SERVER_PORT: '1', XDG_DATA_HOME: dir, XDG_CONFIG_HOME: dir }, stdio: 'ignore' });
    for (let k = 0; k < 50; k++) {
      try { if ((await fetch(BASE + '/')).ok) return; } catch { /* starting */ }
      await new Promise((r) => setTimeout(r, 200));
    }
    throw new Error('caddy did not start');
  });
  test.afterAll(() => {
    caddy?.kill(); // this test's own process only
    rmSync(dir, { recursive: true, force: true });
  });

  test('headers: CSP (worker-src, the auth domain frame), no-referrer, nosniff; the page no-cache, hashed assets immutable; missing files 404', async ({ request }) => {
    const page = await request.get(BASE + '/');
    const csp = page.headers()['content-security-policy'];
    expect(csp).toContain("default-src 'self'");
    expect(csp).toContain("script-src 'self' https://apis.google.com");
    expect(csp).toContain("worker-src 'self'");
    expect(csp).toContain(`frame-src https://${AUTH_DOMAIN}`);
    expect(csp).toContain("frame-ancestors 'none'");
    expect(page.headers()['referrer-policy']).toBe('no-referrer');
    expect(page.headers()['x-content-type-options']).toBe('nosniff');
    expect(page.headers()['cache-control']).toBe('no-cache');
    const route = await request.get(BASE + '/groups?g=x');
    expect(route.status()).toBe(200);
    expect(await route.text()).toContain('<div id="root">');
    const asset = readdirSync(join(dist, 'assets')).find((f) => f.endsWith('.js'))!;
    const hashed = await request.get(`${BASE}/assets/${asset}`);
    expect(hashed.headers()['cache-control']).toBe('public, max-age=31536000, immutable');
    expect(hashed.headers()['content-security-policy']).toBeTruthy();
    expect((await request.get(BASE + '/assets/missing-0000.js')).status()).toBe(404);
    const font = await request.get(BASE + '/fonts/pretendard/PretendardVariable.subset.0.woff2');
    expect(font.status()).toBe(200);
    expect(font.headers()['cache-control']).toBe('public, max-age=2592000');
    expect((await request.get(BASE + '/fonts/missing.woff2')).status()).toBe(404);
  });

  test('I4: the tunnel site is the same app with HSTS; the Tailscale HTTP site has none; well-known files are never the app page', async ({ request }) => {
    const tunnel = await request.get(TUNNEL + '/schedules');
    expect(tunnel.status()).toBe(200);
    expect(await tunnel.text()).toContain('<div id="root">');
    expect(tunnel.headers()['strict-transport-security']).toBe('max-age=31536000');
    expect(tunnel.headers()['content-security-policy']).toContain("default-src 'self'");
    expect((await request.get(BASE + '/schedules')).headers()['strict-transport-security']).toBeUndefined();
    for (const base of [BASE, TUNNEL]) expect((await request.get(base + '/.well-known/assetlinks.json')).status()).toBe(404);
  });

  test('the app runs under the CSP: no violation loading it or starting the ring timer Worker; an inline script is refused', async ({ page }) => {
    await page.addInitScript(() => {
      const seen: string[] = [];
      (window as unknown as { __csp: string[] }).__csp = seen;
      document.addEventListener('securitypolicyviolation', (e) => seen.push(`${e.violatedDirective} ${e.blockedURI}`));
    });
    await page.goto(BASE + '/schedules');
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
    const worker = readdirSync(join(dist, 'assets')).find((f) => f.startsWith('ringTimer.worker'))!;
    const started = await page.evaluate(async (url) => {
      const w = new Worker(url, { type: 'module' });
      const ok = await new Promise<boolean>((resolve) => {
        w.onerror = () => resolve(false);
        w.postMessage({ type: 'arm', at: Date.now() + 50 });
        w.onmessage = (event) => { if ((event.data as { type: string }).type === 'due') resolve(true); };
        setTimeout(() => resolve(false), 3_000);
      });
      w.terminate();
      return ok;
    }, `/assets/${worker}`);
    expect(started).toBe(true);
    expect(await page.evaluate(() => (window as unknown as { __csp: string[] }).__csp)).toEqual([]);
    // The CSP is really applied: an inline script is refused.
    await page.evaluate(() => { const s = document.createElement('script'); s.textContent = 'window.__inline = 1'; document.body.append(s); });
    await expect.poll(() => page.evaluate(() => (window as unknown as { __csp: string[] }).__csp)).toEqual([expect.stringContaining('script-src')]);
    expect(await page.evaluate(() => (window as unknown as { __inline?: number }).__inline)).toBeUndefined();
  });
});
