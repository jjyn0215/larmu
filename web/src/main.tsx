import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { App, type AppProps } from './app/App';
import { startScheme } from './theme/schemeCore';
import './generated/tokens.css';
import './theme/web.css';
import './theme/base.css';
import './layout/layout.css';
import './layout/public.css';
import './components/components.css';
import './schedules/schedules.css';
import './groups/groups.css';
import './devices/devices.css';
import './account/account.css';
import './session/qr.css';
import './ringing/ringing.css';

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
