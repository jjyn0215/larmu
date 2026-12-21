/*
 * Google Identity Services, stood in for in the e2e tests (caddy.spec.ts, landing.spec.ts): no call to Google from a test.
 * Answer https://accounts.google.com/** with [googleStandIn].
 */
import { expect, type Locator, type Route } from '@playwright/test';

/**
 * Google, stood in for (no call to Google from a test): its script draws as GIS does — a <style> element and style attributes in
 * the page, its frame under /gsi/ (sized only once it can be seen), a request to /gsi/ — so the policy is tried against what GIS
 * really writes, and the landing against how it draws.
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
      // As Google's: the frame starts 0 × 0 and gets its size only once it can be seen (a visibility: hidden place kept the
      // real one 0 × 0 for good, release 0.2.4).
      f.style.width = '0px'; f.style.height = '0px'; f.style.border = '0';
      el.firstChild.appendChild(f);
      const size = () => {
        if (!f.isConnected) return;
        if (getComputedStyle(f).visibility === 'visible' && f.getClientRects().length > 0) { f.style.width = o.width + 'px'; f.style.height = '44px'; }
        else setTimeout(size, 50);
      };
      setTimeout(size, 50);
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

/**
 * The landing's Google button block (`.lp-gsi`) shown — Google drew its button, the block is seen, announced and in reach — or
 * waiting in its place (transparent, `aria-hidden`, `inert`: site/landing/signIn.ts). Not toBeVisible/toBeHidden: the waiting
 * block is laid out, which Playwright counts as visible.
 */
export async function expectGoogleButton(gsi: Locator, shown: boolean) {
  if (shown) {
    await expect(gsi).not.toHaveAttribute('data-wait');
    await expect(gsi).not.toHaveAttribute('aria-hidden');
    await expect(gsi).not.toHaveAttribute('inert');
    await expect(gsi).toHaveCSS('opacity', '1');
  } else {
    await expect(gsi).toHaveAttribute('data-wait', '');
    await expect(gsi).toHaveAttribute('aria-hidden', 'true');
    await expect(gsi).toHaveAttribute('inert', '');
    await expect(gsi).toHaveCSS('opacity', '0');
  }
}
