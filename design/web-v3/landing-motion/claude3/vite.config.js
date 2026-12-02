// Relative base: dist/ opens under any path (the preview server serves design/web-v3 at its root).
// The sky and text colours come from ui-contract/tokens.json through sky-tokens.mjs (`import 'virtual:sky.css'`).
import { defineConfig } from 'vite';
import { skyTokens } from './sky-tokens.mjs';

export default defineConfig({
  base: './',
  plugins: [skyTokens()],
  server: { fs: { allow: ['.', '../../../../ui-contract'] } },
  build: { outDir: 'dist', emptyOutDir: true, assetsInlineLimit: 0, target: 'es2022', chunkSizeWarningLimit: 900 },
});
