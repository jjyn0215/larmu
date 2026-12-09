/*
 * Google Identity Services, stood in for in the e2e tests (caddy.spec.ts, landing.spec.ts): no call to Google from a test.
 * Answer https://accounts.google.com/** with [googleStandIn].
 */
import type { Route } from '@playwright/test';

/**
 * Google, stood in for (no call to Google from a test): its script draws as GIS does — a <style> element and style attributes in
 * the page, its frame under /gsi/, a request to /gsi/ — so the policy is tried against what GIS really writes.
 */
export const GIS_STUB = `(() => {
  if (!document.getElementById('googleidentityservice_button_styles')) {
    const st = document.createElement('style'); st.id = 'googleidentityservice_button_styles'; st.textContent = '.nsm7Bb-HzV7m-LgbsSe{display:block}';
    document.head.appendChild(st);
  }
  window.google = { accounts: { id: {
    initialize(c) { window.__gisConfig = c; },
    renderButton(el, o) {
      el.innerHTML = '<div class="nsm7Bb-HzV7m-LgbsSe" style="width:' + o.width + 'px; max-width:400px; min-width:min-content;"><svg viewBox="0 0 48 48"><g style="clip-path: path(\\'M0,0h48v48h-48z\\')"></g></svg></div>';
      const f = document.createElement('iframe');
      f.src = 'https://accounts.google.com/gsi/button?client_id=' + encodeURIComponent(window.__gisConfig.client_id);
      f.title = 'Sign in with Google';
      f.style.width = o.width + 'px'; f.style.height = '44px'; f.style.border = '0';
      el.firstChild.appendChild(f);
      fetch('https://accounts.google.com/gsi/status?client_id=x').catch(() => {});
    },
  } } };
})();`;

/** Google's sources as the stand-in answers them: the script above, its stylesheet, its button frame, JSON for the rest. */
export function googleStandIn(route: Route) {
  const url = new URL(route.request().url());
  const cors = { 'access-control-allow-origin': '*' };
  if (url.pathname === '/gsi/client') return route.fulfill({ contentType: 'application/javascript', headers: cors, body: GIS_STUB });
  if (url.pathname === '/gsi/style') return route.fulfill({ contentType: 'text/css', headers: cors, body: '#credential_picker_container{border:none}' });
  if (url.pathname === '/gsi/button') return route.fulfill({ contentType: 'text/html', body: '<!doctype html><button>Sign in with Google</button>' });
  return route.fulfill({ contentType: 'application/json', headers: cors, body: '{}' });
}
