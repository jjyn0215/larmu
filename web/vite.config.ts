import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vite';
import { SITE_PAGES, sitePages } from './scripts/site-pages.mjs';

// The web imports the shared UI contract from outside its root (ui-contract/i18n/strings.json, ui-contract/tokens.json).
// The dev server may read exactly that folder besides web/ itself; builds bundle the JSON.
const here = (path: string) => fileURLToPath(new URL(path, import.meta.url));

/** Libraries that change only with the lockfile get chunks of their own, cached across app deploys (W6). */
const VENDOR: [RegExp, string][] = [
  [/\/node_modules\/(?:\.pnpm\/[^/]+\/node_modules\/)?(?:react|react-dom|scheduler)\//, 'react'],
  [/\/node_modules\/(?:\.pnpm\/[^/]+\/node_modules\/)?zod\//, 'zod'],
];

/**
 * Two kinds of page (web v2 step 2): the public site — landing and policy pages, plain HTML with its own small script and
 * stylesheet (scripts/site-pages.mjs) — and the app (app.html), which answers every other address (Caddy `try_files`, and
 * this dev server through the same plugin). `appType: 'mpa'`: no fallback to index.html, which is the landing now.
 */
export default defineConfig({
  appType: 'mpa',
  plugins: [sitePages()],
  server: { fs: { allow: [here('.'), here('../ui-contract')] } },
  build: {
    rollupOptions: {
      input: { app: here('app.html'), ...Object.fromEntries(SITE_PAGES.map((p) => [p.file.replace(/\.html$/, ''), here(p.file)])) },
      output: { manualChunks: (id) => VENDOR.find(([pattern]) => pattern.test(id))?.[1] },
    },
  },
});
