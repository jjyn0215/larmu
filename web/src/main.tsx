import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { App, type AppProps } from './app/App';
import { startScheme } from './theme/schemeCore';
// The app's stylesheets (the generated tokens first) in the `legacy` cascade layer (web v4 V2): the v4 screens' B2 rules stay apart from them.
import './theme/legacy.css';

async function start() {
  // Light or dark: the saved choice again (should /scheme.js not have loaded) and other tabs' changes from now on.
  startScheme();
  let props: AppProps = {};
  // Development only: `?mock` runs against sample data (src/dev/mockApi.ts); production builds drop this branch.
  if (import.meta.env.DEV) {
    const mode = new URLSearchParams(window.location.search).get('mock');
    if (mode !== null) props = (await import('./dev/mockApi')).mockApi(mode);
  }
  createRoot(document.getElementById('root')!).render(
    <StrictMode>
      <App {...props} />
    </StrictMode>,
  );
}

void start();
