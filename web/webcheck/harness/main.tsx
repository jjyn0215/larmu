// Web check entry (web/webcheck/README.md): src/main.tsx with the dev token source instead of Firebase. Not built by `pnpm build`.
import { StrictMode } from 'react';
import { createRoot } from 'react-dom/client';
import { App } from '../../src/app/App';
import { startScheme } from '../../src/theme/schemeCore';
import { devTokenSource } from './devTokenSource';
import '../../src/generated/tokens.css';
import '../../src/theme/web.css';
import '../../src/theme/base.css';
import '../../src/layout/layout.css';
import '../../src/layout/public.css';
import '../../src/components/components.css';
import '../../src/schedules/schedules.css';
import '../../src/groups/groups.css';
import '../../src/devices/devices.css';
import '../../src/account/account.css';
import '../../src/ringing/ringing.css';

startScheme();
createRoot(document.getElementById('root')!).render(
  <StrictMode>
    <App tokenSource={devTokenSource()} />
  </StrictMode>,
);
