import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vite';

// The web imports the shared UI contract from outside its root (ui-contract/i18n/strings.json, ui-contract/tokens.json).
// The dev server may read exactly that folder besides web/ itself; builds bundle the JSON.
const here = (path: string) => fileURLToPath(new URL(path, import.meta.url));

/** Libraries that change only with the lockfile get chunks of their own, cached across app deploys (W6). */
const VENDOR: [RegExp, string][] = [
  [/\/node_modules\/(?:\.pnpm\/[^/]+\/node_modules\/)?(?:react|react-dom|scheduler)\//, 'react'],
  [/\/node_modules\/(?:\.pnpm\/[^/]+\/node_modules\/)?zod\//, 'zod'],
];

export default defineConfig({
  server: { fs: { allow: [here('.'), here('../ui-contract')] } },
  build: { rollupOptions: { output: { manualChunks: (id) => VENDOR.find(([pattern]) => pattern.test(id))?.[1] } } },
});
