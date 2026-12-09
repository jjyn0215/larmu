/**
 * Web check build (README): only the app page, from harness/app.html, into WEBCHECK_OUT. `assemble.sh` lays it over a normal
 * `pnpm build` (the public site and assets stay those of the production build).
 */
import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vite';

const here = (path: string) => fileURLToPath(new URL(path, import.meta.url));
const VENDOR: [RegExp, string][] = [
  [/\/node_modules\/(?:\.pnpm\/[^/]+\/node_modules\/)?(?:react|react-dom|scheduler)\//, 'react'],
  [/\/node_modules\/(?:\.pnpm\/[^/]+\/node_modules\/)?zod\//, 'zod'],
];

export default defineConfig({
  root: here('harness'),
  envDir: here('..'),
  publicDir: false,
  build: {
    outDir: process.env.WEBCHECK_OUT ?? here('../../../webcheck-dist-harness'),
    emptyOutDir: true,
    rollupOptions: {
      input: { app: here('harness/app.html') },
      output: { manualChunks: (id) => VENDOR.find(([pattern]) => pattern.test(id))?.[1] },
    },
  },
});
