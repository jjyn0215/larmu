import { fileURLToPath } from 'node:url';
import { defineConfig } from 'vite';

// The web imports the shared UI contract from outside its root (ui-contract/i18n/strings.json, ui-contract/tokens.json).
// The dev server may read exactly that folder besides web/ itself; builds bundle the JSON.
const here = (path: string) => fileURLToPath(new URL(path, import.meta.url));

export default defineConfig({
  server: { fs: { allow: [here('.'), here('../ui-contract')] } },
});
