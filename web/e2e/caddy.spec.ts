import { spawn, type ChildProcess } from 'node:child_process';
import { createHash } from 'node:crypto';
import { existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, renameSync, rmSync, writeFileSync } from 'node:fs';
import { createServer, request as httpRequest, type Server } from 'node:http';
import type { AddressInfo } from 'node:net';
import { tmpdir } from 'node:os';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { expect, test } from '@playwright/test';

/*
 * W13: the deploy Caddyfile's headers on the built app, served by a real Caddy (`LARMU_CADDY` = path to a caddy binary, the
 * same version as deploy/compose.yaml; skipped without it). Run `pnpm build` first. Caddy runs as this test's own process on
 * 127.0.0.1:5197 (the Tailscale `:80` site) and 127.0.0.1:5198 (the Cloudflare Tunnel `:8081` site, I4) with the Caddyfile's
 * site addresses and root swapped for it. The API upstream is this test's own stub on a free 127.0.0.1 port: `/api/__echo` reflects the
 * client-address headers it received (I4), every other API path is 502 as if the server were down (the app then shows its
 * sign-in page). The Linux repositories (/apt, /rpm, /updates) are a small stand-in folder laid out as
 * deploy/linux-repo/publish.sh makes it.
 */
const CADDY = process.env.LARMU_CADDY;
const PORT = 5197;
const TUNNEL_PORT = 5198;
const BASE = `http://127.0.0.1:${PORT}`;
const TUNNEL = `http://127.0.0.1:${TUNNEL_PORT}`;

const AUTH_DOMAIN = 'example-project.firebaseapp.com';
/** Cloudflare Web Analytics' beacon script, the one source the public site's pages add (deploy/Caddyfile site_headers). */
const BEACON = 'https://static.cloudflareinsights.com/beacon.min.js/';
const web = fileURLToPath(new URL('..', import.meta.url));
const dist = join(web, 'dist');

/** A GET with the path exactly as given (no URL clean-up on our side), its status, body and headers. */
function raw(base: string, path: string, headers: Record<string, string> = {}): Promise<{ status: number; body: string }> {
  const { hostname, port } = new URL(base);
  return new Promise((resolve, reject) => {
    const req = httpRequest({ host: hostname, port: Number(port), path, headers }, (res) => {
      let body = '';
      res.setEncoding('utf8');
      res.on('data', (c: string) => { body += c; });
      res.on('end', () => resolve({ status: res.statusCode ?? 0, body }));
    });
    req.on('error', reject);
    req.end();
  });
}

test.describe('deploy Caddyfile on the built app', () => {
  test.skip(!CADDY || !existsSync(join(dist, 'index.html')), 'needs LARMU_CADDY and a build (pnpm build)');
  let caddy: ChildProcess | null = null;
  let upstream: Server | null = null;
  /** The project's Firebase Hosting stand-in behind /__/auth and /__/firebase, and what reached it. */
  let firebase: Server | null = null;
  let firebaseHost = '';
  const firebaseSeen: { url: string; headers: Record<string, string | string[] | undefined> }[] = [];
  let dir = '';
  /** The Linux repository folder (compose /linux-repo): the files publish.sh writes, with stand-in contents. */
  let repo = '';
  const HASH = 'a'.repeat(64);
  const REPO_FILES: Record<string, string> = {
    'apt/pool/main/l/larmu/larmu_0.1.0-1_amd64.deb': '!<arch>\ndebian-binary',
    'apt/dists/stable/InRelease': '-----BEGIN PGP SIGNED MESSAGE-----\nOrigin: Larmu\n',
    'apt/dists/stable/Release': 'Origin: Larmu\nAcquire-By-Hash: yes\n',
    'apt/dists/stable/Release.gpg': '-----BEGIN PGP SIGNATURE-----\n',
    'apt/dists/stable/main/binary-amd64/Packages': 'Package: larmu\n',
    'apt/dists/stable/main/binary-amd64/Packages.gz': '\x1f\x8b',
    [`apt/dists/stable/main/binary-amd64/by-hash/SHA256/${'b'.repeat(64)}`]: 'Package: larmu\n',
    'apt/larmu.gpg': 'key', 'apt/larmu.asc': '-----BEGIN PGP PUBLIC KEY BLOCK-----\n',
    'rpm/packages/larmu-0.1.0-1.x86_64.rpm': '\xed\xab\xee\xdb',
    'rpm/repodata/repomd.xml': '<repomd/>', 'rpm/repodata/repomd.xml.asc': '-----BEGIN PGP SIGNATURE-----\n',
    [`rpm/repodata/${HASH}-primary.xml.gz`]: '\x1f\x8b', 'rpm/larmu.asc': '-----BEGIN PGP PUBLIC KEY BLOCK-----\n',
    'rpm/larmu.repo': '[larmu]\n', 'updates/linux.json': '{"version":"0.1.1"}\n',
  };

  test.beforeAll(async () => {
    upstream = createServer((req, res) => {
      if (req.url !== '/api/__echo') { res.writeHead(502).end(); return; }
      res.writeHead(200, { 'content-type': 'application/json' })
        .end(JSON.stringify({ xff: req.headers['x-forwarded-for'] ?? null, cf: req.headers['cf-connecting-ip'] ?? null }));
    });
    await new Promise<void>((resolve) => upstream!.listen(0, '127.0.0.1', resolve));
    const upstreamPort = (upstream.address() as AddressInfo).port;
    firebase = createServer((req, res) => {
      firebaseSeen.push({ url: req.url ?? '', headers: req.headers });
      res.writeHead(200, { 'content-type': req.url?.endsWith('.json') ? 'application/json' : 'text/html', 'cache-control': 'public, max-age=1800', 'x-upstream': 'firebase' })
        .end(req.url?.endsWith('.json') ? '{"projectId":"example-project"}' : '<html><script src="/__/auth/handler.js"></script></html>');
    });
    await new Promise<void>((resolve) => firebase!.listen(0, '127.0.0.1', resolve));
    firebaseHost = `127.0.0.1:${(firebase.address() as AddressInfo).port}`;
    dir = mkdtempSync(join(tmpdir(), 'larmu-caddy-'));
    repo = join(dir, 'linux-repo');
    for (const [path, body] of Object.entries(REPO_FILES)) {
      mkdirSync(join(repo, dirname(path)), { recursive: true });
      writeFileSync(join(repo, path), body);
    }
    const config = readFileSync(join(web, '../deploy/Caddyfile'), 'utf8').replace('\n:80 {', `\nhttp://127.0.0.1:${PORT} {`)
      .replaceAll('root * /linux-repo', `root * ${repo}`)
      .replace('reverse_proxy server:{$SERVER_PORT:8080}', 'reverse_proxy 127.0.0.1:{$SERVER_PORT:8080}')
      .replace('\n:8081 {', `\nhttp://127.0.0.1:${TUNNEL_PORT} {`).replace('servers :8081 {', `servers :${TUNNEL_PORT} {`).replaceAll('root * /srv', `root * ${dist}`)
      .replaceAll('root /srv', `root ${dist}`) // the site pages' matcher (file { root … })
      // The Firebase Hosting upstream is HTTPS in production; here the stand-in speaks plain HTTP.
      .replace('reverse_proxy https://{$LARMU_FIREBASE_AUTH_UPSTREAM}', `reverse_proxy http://${firebaseHost}`);
    writeFileSync(join(dir, 'Caddyfile'), config);
    caddy = spawn(CADDY!, ['run', '--config', join(dir, 'Caddyfile'), '--adapter', 'caddyfile'],
      { env: { ...process.env, LARMU_FIREBASE_AUTH_DOMAIN: AUTH_DOMAIN, LARMU_FIREBASE_AUTH_UPSTREAM: 'example-project.firebaseapp.com', SERVER_PORT: String(upstreamPort), XDG_DATA_HOME: dir, XDG_CONFIG_HOME: dir }, stdio: 'ignore' });
    for (let k = 0; k < 50; k++) {
      try { if ((await fetch(BASE + '/')).ok) return; } catch { /* starting */ }
      await new Promise((r) => setTimeout(r, 200));
    }
    throw new Error('caddy did not start');
  });
  test.afterAll(() => {
    caddy?.kill(); // this test's own process only
    upstream?.close();
    firebase?.close();
    rmSync(dir, { recursive: true, force: true });
  });

  test('headers: CSP (worker-src, the auth domain frame), no-referrer, nosniff; the page no-cache, hashed assets immutable; missing files 404', async ({ request }) => {
    // The app's page (the public site's pages add the analytics beacon: the Cloudflare Web Analytics tests).
    const page = await request.get(BASE + '/schedules');
    const csp = page.headers()['content-security-policy'];
    expect(csp).toContain("default-src 'self'");
    // Firebase's sign-in (to Google and back, or its popup): Google's API script, the auth domain's frame, its two endpoints.
    expect(csp).toContain("script-src 'self' https://apis.google.com;");
    expect(csp).toContain("style-src 'self';");
    expect(csp).toContain("connect-src 'self' https://identitytoolkit.googleapis.com https://securetoken.googleapis.com;");
    expect(csp).toContain(`frame-src https://${AUTH_DOMAIN};`);
    expect(csp).not.toContain('accounts.google.com'); // Google Identity Services is gone (user decision 2026-12-02)
    expect(csp).toContain("worker-src 'self'");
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
    // The light/dark choice every page reads in <head>: a versioned address, cached for a year (no check on every navigation);
    // missing, a 404 — never the app's page in a script tag (Gemini review of the dark mode).
    const scheme = await request.get(BASE + '/scheme.js?v=1');
    expect(scheme.status()).toBe(200);
    expect(scheme.headers()['content-type']).toContain('javascript');
    expect(scheme.headers()['cache-control']).toBe('public, max-age=31536000, immutable');
    expect(scheme.headers()['content-security-policy']).toBeTruthy();
    renameSync(join(dist, 'scheme.js'), join(dist, 'scheme.js.off'));
    try {
      const gone = await request.get(BASE + '/scheme.js?v=1');
      expect(gone.status()).toBe(404);
      expect(await gone.text()).not.toContain('<div id="root">');
    } finally {
      renameSync(join(dist, 'scheme.js.off'), join(dist, 'scheme.js'));
    }
  });

  test('Google sign-in on our domain: /__/auth and /__/firebase go to the Firebase upstream as its own host, with nothing of ours', async ({ request }) => {
    firebaseSeen.length = 0;
    const sent = { Cookie: 'larmu_session=secret-session', 'CF-Connecting-IP': '203.0.113.9', 'X-Forwarded-For': '198.51.100.7' };
    const handler = await request.get(BASE + '/__/auth/handler?apiKey=k&appName=%5BDEFAULT%5D', { headers: sent });
    expect(handler.status()).toBe(200);
    expect(await handler.text()).toContain('/__/auth/handler.js'); // the upstream's page, not the app's
    expect(handler.headers()['x-upstream']).toBe('firebase');
    expect(handler.headers()['content-security-policy']).toBeUndefined(); // our CSP would break the handler's own scripts
    expect(handler.headers()['cache-control']).toBe('public, max-age=1800'); // the upstream's caching, not our no-cache
    const init = await request.get(BASE + '/__/firebase/init.json');
    expect(await init.json()).toEqual({ projectId: 'example-project' });
    expect(firebaseSeen.map((r) => r.url)).toEqual(['/__/auth/handler?apiKey=k&appName=%5BDEFAULT%5D', '/__/firebase/init.json']);
    const first = firebaseSeen[0]!.headers;
    expect(first.host).toBe(firebaseHost); // the upstream's own host name (Firebase Hosting routes on it)
    expect(first.cookie).toBeUndefined(); // our session never leaves for Google's hosting
    for (const h of ['cf-connecting-ip', 'x-forwarded-for', 'x-forwarded-host', 'x-forwarded-proto', 'forwarded']) expect(first[h], h).toBeUndefined();
    expect(handler.headers()['x-content-type-options']).toBe('nosniff');
    // On the tunnel listener the answer still gets HSTS, and nothing else of ours.
    const tunnel = await request.get(TUNNEL + '/__/auth/iframe');
    expect(tunnel.headers()['strict-transport-security']).toBe('max-age=31536000');
    expect(tunnel.headers()['content-security-policy']).toBeUndefined();
    // A path that climbs out of /__/auth with `..` (raw, as a client may send it) never reaches Firebase as such: whatever it
    // becomes is not a Firebase path carrying our cookie.
    firebaseSeen.length = 0;
    // (Caddy routes on the cleaned path: such a request may land on /api — whose stub here answers only its own exact path — but
    // never on the Firebase proxy as a path outside it.)
    for (const sneaky of ['/__/auth/../api/__echo', '/__/auth/%2e%2e/api/__echo', '/__/firebase/..%2fapi/__echo', '/__/auth/./../../api/__echo']) {
      const answer = await raw(BASE, sneaky, { cookie: 'larmu_session=secret-session' });
      expect(answer.status, sneaky).toBeGreaterThan(0);
    }
    for (const r of firebaseSeen) {
      expect(r.url, r.url).toMatch(/^\/__\/(auth|firebase)\//);
      expect(decodeURIComponent(r.url).split(/[/?]/)).not.toContain('..');
      expect(r.headers.cookie).toBeUndefined();
    }
    // Everything else is unchanged: the app's page with our CSP, a path merely starting alike is the app.
    const page = await request.get(BASE + '/__/other');
    expect(await page.text()).toContain('<div id="root">');
    expect(page.headers()['content-security-policy']).toContain(`https://${AUTH_DOMAIN};`);
  });

  test('web v2: the public site answers with its own pages, every other address with the app (noindex)', async ({ request }) => {
    for (const [path, marker] of [['/', 'data-site="landing"'], ['/en/', '<html lang="en"'], ['/en', '<html lang="en"'], ['/privacy', 'data-site="privacy"'],
      ['/terms/', 'data-site="terms"'], ['/en/support', 'data-site="support"']]) {
      const r = await request.get(BASE + path);
      expect(r.status(), path).toBe(200);
      const body = await r.text();
      expect(body, path).toContain(marker);
      expect(body, path).not.toContain('<div id="root">');
      expect(r.headers()['cache-control'], path).toBe('no-cache');
      expect(r.headers()['content-security-policy'], path).toContain("default-src 'self'");
    }
    for (const path of ['/login', '/login?lang=en', '/schedules', '/invite']) {
      const body = await (await request.get(BASE + path)).text();
      expect(body, path).toContain('<div id="root">');
      expect(body, path).toContain('<meta name="robots" content="noindex">');
    }
    const image = await request.get(BASE + '/site/sched-ko-640.avif');
    expect(image.status()).toBe(200);
    expect(image.headers()['content-type']).toContain('image/avif');
    expect(image.headers()['cache-control']).toBe('no-cache');
    // The licences of what the site ships, written by the build (scripts/third-party.mjs) and linked from every public page.
    const notices = await request.get(BASE + '/third-party-notices.txt');
    expect(notices.status()).toBe(200);
    expect(notices.headers()['content-type']).toMatch(/^text\/plain/);
    expect(await notices.text()).toMatch(/^three \S+ \(MIT\)$[\s\S]*^lenis \S+ \(MIT\)$|^lenis \S+ \(MIT\)$[\s\S]*^three \S+ \(MIT\)$/m);
    const missing = await request.get(BASE + '/site/missing-0000.webp');
    expect(missing.status()).toBe(404);
    expect(await missing.text()).not.toContain('<div id="root">');
    expect((await request.get(BASE + '/login/')).status()).toBe(200);
  });

  test('web v2: the landing runs under the CSP and loads none of the app (no React, no Firebase, no app chunk)', async ({ page }) => {
    const seen: string[] = [];
    page.on('request', (r) => seen.push(new URL(r.url()).pathname));
    await page.addInitScript(() => {
      const found: string[] = [];
      (window as unknown as { __csp: string[] }).__csp = found;
      document.addEventListener('securitypolicyviolation', (e) => found.push(`${e.violatedDirective} ${e.blockedURI}`));
    });
    await page.goto(BASE + '/');
    await expect(page.getByRole('heading', { level: 1 })).toBeVisible();
    await page.waitForLoadState('networkidle');
    expect(await page.evaluate(() => (window as unknown as { __csp: string[] }).__csp)).toEqual([]);
    const scripts = seen.filter((p) => p.endsWith('.js'));
    expect(scripts.length).toBeGreaterThan(0);
    // The landing's own bundle (landing, the start it shares with the policy pages, Lenis; the 3D stage and three.js once idle,
    // all from this origin); the light/dark module it shares with the app (schemeCore: no React, a few hundred bytes); and
    // /scheme.js (this browser's choice before the first paint; not inline, for the CSP).
    expect(scripts.filter((p) => !/^\/assets\/(landing|common|lenis|stage|three|preload-helper|schemeCore|modulepreload-polyfill)-[\w-]+\.js$|^\/scheme\.js$/.test(p))).toEqual([]);
    expect(scripts.some((p) => /^\/assets\/landing-/.test(p))).toBe(true);
    expect(seen.some((p) => p.startsWith('/api/'))).toBe(true); // the signed-in check (the stub answers 502: it stays)
    await expect(page).toHaveURL(BASE + '/');
    // Scrolled, the 3D stage (three.js, its textures and canvas-drawn screens) runs under the same CSP.
    await page.mouse.wheel(0, 900);
    await expect(page.locator('html')).toHaveClass(/\bgl-ready\b/, { timeout: 20_000 });
    await page.waitForLoadState('networkidle');
    expect(seen.some((p) => /^\/assets\/three-[\w-]+\.js$/.test(p))).toBe(true);
    expect(await page.evaluate(() => (window as unknown as { __csp: string[] }).__csp)).toEqual([]);
  });

  test('Cloudflare Web Analytics: the public site pages add its beacon script and nothing else; the app and its files do not', async ({ request }) => {
    const app = (await request.get(BASE + '/schedules')).headers()['content-security-policy'];
    expect(app).toContain("script-src 'self' https://apis.google.com;");
    expect(app).not.toContain('cloudflareinsights');
    // The app's policy with one script source: the beacon's path, not its host; connect-src unchanged (on a site proxied through
    // Cloudflare the beacon reports to this origin's /cdn-cgi/rum, which 'self' covers).
    const site = app.replace("script-src 'self' https://apis.google.com;", `script-src 'self' https://apis.google.com ${BEACON};`);
    for (const base of [BASE, TUNNEL]) {
      for (const path of ['/', '/en/', '/en', '/ja/', '/privacy', '/privacy/', '/terms/', '/en/privacy/', '/en/terms', '/support/', '/en/support', '/ja/support/']) {
        const r = await request.get(base + path);
        expect(r.status(), path).toBe(200);
        expect(await r.text(), path).toContain('data-site=');
        expect(r.headers()['content-security-policy'], `${base}${path}`).toBe(site);
        expect(r.headers()['cache-control'], path).toBe('no-cache');
      }
      const asset = readdirSync(join(dist, 'assets')).find((f) => f.endsWith('.js'))!;
      for (const path of ['/login', '/login?lang=en', '/invite', '/pair', '/schedules', '/groups?g=x', '/en/schedules', `/assets/${asset}`, '/scheme.js?v=1',
        '/site/sched-ko-640.avif', '/fonts/pretendard/PretendardVariable.subset.0.woff2']) {
        const r = await request.get(base + path);
        expect(r.status(), path).toBe(200);
        expect(r.headers()['content-security-policy'], `${base}${path}`).toBe(app);
      }
    }
  });

  test('Cloudflare Web Analytics: the beacon as the Cloudflare edge injects it runs on the public site and is refused in the app', async ({ page }) => {
    // The beacon stand-in: notes that it ran and reports like the real one (a POST to this origin's /cdn-cgi/rum).
    const beacon = "window.__beacon = location.pathname; fetch('/cdn-cgi/rum', { method: 'POST', body: '{}', keepalive: true }).catch(() => {});";
    const other = 'window.__other = 1;';
    const sri = (code: string) => `sha512-${createHash('sha512').update(code).digest('base64')}`;
    // As Cloudflare's automatic setup writes it (versioned path, its own SRI hash, a module), and one more script of the same host.
    const tags = `<script type="module" src="${BEACON}vTEST" integrity="${sri(beacon)}" data-cf-beacon='{"version":"2024.11.0","token":"t","r":1,"spa":2}' crossorigin="anonymous"></script>` +
      `<script type="module" src="https://static.cloudflareinsights.com/other.js" integrity="${sri(other)}" crossorigin="anonymous"></script>`;
    await page.route('https://static.cloudflareinsights.com/**', (route) => route.fulfill({
      contentType: 'application/javascript', headers: { 'access-control-allow-origin': '*' },
      body: new URL(route.request().url()).pathname === '/other.js' ? other : beacon,
    }));
    await page.route(`${TUNNEL}/**`, async (route) => {
      if (route.request().resourceType() !== 'document') return route.continue();
      const response = await route.fetch();
      await route.fulfill({ response, body: (await response.text()).replace('</body>', `${tags}</body>`) });
    });
    await page.addInitScript(() => {
      const found: string[] = [];
      (window as unknown as { __csp: string[] }).__csp = found;
      document.addEventListener('securitypolicyviolation', (e) => found.push(`${e.violatedDirective} ${e.blockedURI}`));
    });
    type Seen = { __beacon?: string; __other?: number; __csp: string[] };
    const seen = () => page.evaluate(() => { const w = window as unknown as Seen; return { beacon: w.__beacon, other: w.__other, csp: w.__csp }; });
    for (const path of ['/', '/privacy/', '/en/terms/', '/ja/support/']) {
      await page.goto(TUNNEL + path);
      await expect.poll(async () => (await seen()).beacon, path).toBe(path);
      await expect.poll(async () => (await seen()).csp, path).toEqual(['script-src-elem https://static.cloudflareinsights.com/other.js']);
      expect((await seen()).other, path).toBeUndefined();
    }
    for (const path of ['/schedules', '/invite', '/login']) {
      await page.goto(TUNNEL + path);
      await expect.poll(async () => [...(await seen()).csp].sort(), path)
        .toEqual([`script-src-elem ${BEACON}vTEST`, 'script-src-elem https://static.cloudflareinsights.com/other.js']);
      expect(await seen(), path).toMatchObject({ beacon: undefined, other: undefined });
    }
  });

  test('Linux repositories: /apt, /rpm and /updates are the folder\'s files, typed and cached by kind; never the app page or a listing', async ({ request }) => {
    const YEAR = 'public, max-age=31536000, immutable';
    const served: [string, string, string][] = [
      // Named by their version or content, never rewritten: a year.
      ['apt/pool/main/l/larmu/larmu_0.1.0-1_amd64.deb', 'application/vnd.debian.binary-package', YEAR],
      [`apt/dists/stable/main/binary-amd64/by-hash/SHA256/${'b'.repeat(64)}`, 'application/octet-stream', YEAR],
      ['rpm/packages/larmu-0.1.0-1.x86_64.rpm', 'application/x-rpm', YEAR],
      [`rpm/repodata/${HASH}-primary.xml.gz`, 'application/gzip', YEAR],
      // The entry points naming them, their signatures, the keys and the app's version file: checked every time.
      ['apt/dists/stable/InRelease', 'text/plain; charset=utf-8', 'no-cache'],
      ['apt/dists/stable/Release', 'text/plain; charset=utf-8', 'no-cache'],
      ['apt/dists/stable/Release.gpg', 'application/pgp-signature', 'no-cache'],
      ['apt/dists/stable/main/binary-amd64/Packages', 'text/plain; charset=utf-8', 'no-cache'],
      ['apt/dists/stable/main/binary-amd64/Packages.gz', 'application/gzip', 'no-cache'],
      ['apt/larmu.gpg', 'application/pgp-keys', 'no-cache'],
      ['apt/larmu.asc', 'application/pgp-keys', 'no-cache'],
      ['rpm/repodata/repomd.xml', 'application/xml', 'no-cache'],
      ['rpm/repodata/repomd.xml.asc', 'application/pgp-signature', 'no-cache'],
      ['rpm/larmu.asc', 'application/pgp-keys', 'no-cache'],
      ['rpm/larmu.repo', 'text/plain; charset=utf-8', 'no-cache'],
      ['updates/linux.json', 'application/json', 'no-cache'],
    ];
    for (const base of [BASE, TUNNEL]) {
      for (const [path, type, cache] of served) {
        const r = await request.get(`${base}/${path}`);
        expect(r.status(), path).toBe(200);
        expect(r.headers()['content-type'], path).toBe(type);
        expect(r.headers()['cache-control'], path).toBe(cache);
        expect(r.headers()['x-content-type-options'], path).toBe('nosniff');
        expect(r.headers()['content-security-policy'], path).toBeUndefined(); // files, not the app's pages
        expect((await r.body()).equals(readFileSync(join(repo, path))), path).toBe(true);
      }
      // No listing and no app page: a directory, a root or a missing file is 404.
      for (const path of ['/apt', '/apt/', '/apt/dists/', '/apt/pool/main/l/larmu/', '/rpm', '/rpm/repodata/', '/rpm/packages/', '/updates', '/updates/',
        '/apt/pool/main/l/larmu/larmu_9.9.9-1_amd64.deb', '/apt/dists/stable/main/binary-amd64/by-hash/SHA256/0000', '/rpm/packages/missing.rpm',
        `/rpm/repodata/${'c'.repeat(64)}-primary.xml.gz`, '/updates/windows.json']) {
        const r = await request.get(base + path);
        expect(r.status(), `${base}${path}`).toBe(404);
        expect(await r.text(), path).not.toContain('<div id="root">');
        // Never a cached 404: a file published later under that name must be seen (review M1).
        expect(r.headers()['cache-control'], path).toBe('no-cache');
        expect(r.headers()['cache-control'], path).not.toContain('immutable');
      }
    }
    // apt resumes a cut download with a range.
    const part = await request.get(`${BASE}/apt/pool/main/l/larmu/larmu_0.1.0-1_amd64.deb`, { headers: { Range: 'bytes=0-6' } });
    expect(part.status()).toBe(206);
    expect(await part.text()).toBe('!<arch>');
    expect((await request.get(`${TUNNEL}/updates/linux.json`)).headers()['strict-transport-security']).toBe('max-age=31536000');
    expect((await request.get(`${BASE}/updates/linux.json`)).headers()['strict-transport-security']).toBeUndefined();
    // The app's own pages are unchanged around them.
    expect(await (await request.get(BASE + '/apt-guide')).text()).toContain('<div id="root">');
  });

  test('I4: the tunnel site is the same app with HSTS; the Tailscale HTTP site has none; well-known files are never the app page', async ({ request }) => {
    const tunnel = await request.get(TUNNEL + '/schedules');
    expect(tunnel.status()).toBe(200);
    expect(await tunnel.text()).toContain('<div id="root">');
    expect(tunnel.headers()['strict-transport-security']).toBe('max-age=31536000');
    expect(tunnel.headers()['content-security-policy']).toContain("default-src 'self'");
    expect((await request.get(BASE + '/schedules')).headers()['strict-transport-security']).toBeUndefined();
    for (const base of [BASE, TUNNEL]) expect((await request.get(base + '/.well-known/missing.json')).status()).toBe(404);
  });

  test('App Links: assetlinks.json is served as JSON on both sites for the release and debug packages', async ({ request }) => {
    for (const base of [BASE, TUNNEL]) {
      const res = await request.get(base + '/.well-known/assetlinks.json');
      expect(res.status()).toBe(200);
      expect(res.headers()['content-type']).toMatch(/^application\/json\b/);
      expect(res.headers()['location']).toBeUndefined(); // Android's verifier does not follow redirects
      const statements = (await res.json()) as { relation: string[]; target: { namespace: string; package_name: string; sha256_cert_fingerprints: string[] } }[];
      expect(statements.map((s) => s.target.package_name).sort()).toEqual(['app.larmu', 'app.larmu.debug']);
      for (const s of statements) {
        expect(s.relation).toEqual(['delegate_permission/common.handle_all_urls']);
        expect(s.target.namespace).toBe('android_app');
        expect(s.target.sha256_cert_fingerprints.every((f) => /^([0-9A-F]{2}:){31}[0-9A-F]{2}$/.test(f))).toBe(true);
      }
    }
  });

  test('I4: the API gets one client address — CF-Connecting-IP on the tunnel site, the peer on :80 — and never the CF header itself', async ({ request }) => {
    const spoofed = { 'CF-Connecting-IP': '203.0.113.5', 'X-Forwarded-For': '198.51.100.1' };
    const echo = async (base: string, headers: Record<string, string> = {}) => (await request.get(base + '/api/__echo', { headers })).json();
    expect(await echo(TUNNEL, spoofed)).toEqual({ xff: '203.0.113.5', cf: null });
    expect(await echo(TUNNEL, { 'CF-Connecting-IP': '2001:db8::1' })).toEqual({ xff: '2001:db8::1', cf: null });
    expect(await echo(TUNNEL)).toEqual({ xff: '127.0.0.1', cf: null }); // no header: the peer
    expect(await echo(TUNNEL, { 'CF-Connecting-IP': 'not-an-ip' })).toEqual({ xff: '127.0.0.1', cf: null });
    expect(await echo(BASE, spoofed)).toEqual({ xff: '127.0.0.1', cf: null }); // :80 believes neither header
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
