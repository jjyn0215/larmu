import { fileURLToPath } from 'node:url';
import { defineConfig, loadEnv, type ProxyOptions } from 'vite';
import { SITE_PAGES, sitePages } from './scripts/site-pages.mjs';
import { thirdPartyNotices } from './scripts/third-party.mjs';

// The web imports the shared UI contract from outside its root (ui-contract/i18n/strings.json, ui-contract/tokens.json), and the
// policies' effective dates (docs/legal/effective.json: the policy versions, src/session/policy.ts). The dev server may read
// exactly those besides web/ itself; builds bundle the JSON.
const here = (path: string) => fileURLToPath(new URL(path, import.meta.url));

/** Libraries that change only with the lockfile get chunks of their own, cached across app deploys (W6). */
const VENDOR: [RegExp, string][] = [
  [/\/node_modules\/(?:\.pnpm\/[^/]+\/node_modules\/)?(?:react|react-dom|scheduler)\//, 'react'],
  [/\/node_modules\/(?:\.pnpm\/[^/]+\/node_modules\/)?zod\//, 'zod'],
  // The landing's 3D (loaded after the page is idle) and its smooth scrolling.
  [/\/node_modules\/(?:\.pnpm\/[^/]+\/node_modules\/)?three\//, 'three'],
  [/\/node_modules\/(?:\.pnpm\/[^/]+\/node_modules\/)?lenis\//, 'lenis'],
];

/**
 * Two kinds of page (web v2 step 2): the public site — landing and policy pages, plain HTML with its own small script and
 * stylesheet (scripts/site-pages.mjs) — and the app (app.html), which answers every other address (Caddy `try_files`, and
 * this dev server through the same plugin). `appType: 'mpa'`: no fallback to index.html, which is the landing now.
 */
/**
 * Google sign-in with the auth domain on this server (deploy/Caddyfile does the same on larmu.app, Firebase “redirect best
 * practices” option 3): with `VITE_FIREBASE_AUTH_UPSTREAM` (the project's <project>.firebaseapp.com) the dev server and the
 * preview proxy Firebase's /__/auth and /__/firebase there — as that host, without our cookies — so
 * `VITE_FIREBASE_AUTH_DOMAIN=localhost:<port>` works locally (that origin's handler URL must be an authorized redirect URI).
 */
function firebaseAuthProxy(upstream: string | undefined): Record<string, ProxyOptions> | undefined {
  if (!upstream) return undefined;
  const to: ProxyOptions = {
    target: `https://${upstream}`, changeOrigin: true, secure: true,
    configure: (proxy) => proxy.on('proxyReq', (req) => { req.removeHeader('cookie'); }),
  };
  return { '/__/auth': to, '/__/firebase': to };
}

export default defineConfig(({ mode }) => ({
  appType: 'mpa',
  plugins: [sitePages(), thirdPartyNotices()],
  // The dev server's dependency scan reads the HTML entries' scripts, but the site's entry files hold only a marker (the plugin
  // writes their scripts in): name the site's scripts too, or the landing's own packages (lenis, three) are found on its first
  // load and the dev server reloads the page under a test (a new checkout's first e2e run).
  // react/jsx-dev-runtime too: the scan compiles JSX as a build does (react/jsx-runtime), but the dev server's JSX imports the dev
  // runtime, found only on the first page load; the dev server then optimized again and reloaded under the first e2e test of a
  // fresh server, which sometimes got two copies of React ("Invalid hook call", the responsive.spec.ts timeouts in CI, 2026-12).
  optimizeDeps: { entries: ['app.html', 'src/site/site.ts', 'src/site/landing/landing.ts'], include: ['react/jsx-dev-runtime'] },
  server: { fs: { allow: [here('.'), here('../ui-contract'), here('../docs/legal/effective.json')] }, proxy: firebaseAuthProxy(loadEnv(mode, here('.'), 'VITE_').VITE_FIREBASE_AUTH_UPSTREAM) },
  preview: { proxy: firebaseAuthProxy(loadEnv(mode, here('.'), 'VITE_').VITE_FIREBASE_AUTH_UPSTREAM) },
  build: {
    rollupOptions: {
      input: { app: here('app.html'), ...Object.fromEntries(SITE_PAGES.map((p) => [p.file.replace(/\.html$/, ''), here(p.file)])) },
      output: { manualChunks: (id) => VENDOR.find(([pattern]) => pattern.test(id))?.[1] },
    },
  },
}));
