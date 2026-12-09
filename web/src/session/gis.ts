/**
 * Google Identity Services on the public landing (user decision 2026-12-09): Google's own “Sign in with Google” button in the
 * hero's left column — personalised (“Continue as <name>”, the account's picture) where Google knows the person. Its button
 * flow goes through the browser's own account chooser (FedCM, `use_fedcm_for_button`: Chrome 125+ on desktop, 128+ on Android;
 * without third-party cookies the personalised button needs it), Google's popup elsewhere. One Tap is not used: under FedCM the
 * browser places it (desktop: top right) and the page cannot (`prompt_parent_id` has no say), so it cannot sit in the page.
 *
 * GIS hands over a Google ID token; the landing makes it a Firebase ID token (googleSignIn.ts `fromGoogle`) and then a session
 * (site/landing/signIn.ts). The script can only come from Google (https://accounts.google.com/gsi/client; deploy/Caddyfile allows
 * it on the public site's pages only, with the inline styles it writes) and loads only when the landing shows the button.
 *
 * Nonce: each button gets a random one; Google writes it into the ID token, and a credential is taken only when that claim is
 * this page's — and only once (a new one is drawn when the sign-in ends on this page). Firebase's Google credential does not
 * check it, so the web does.
 */
import type { Lang } from '../i18n/languages';

export interface GisButtonOptions {
  /** Google's white (`outline`) or black button. */
  theme: 'outline' | 'filled_black';
  lang: Lang;
  /** CSS pixels, 200–400 (Google's range). */
  width: number;
}

/** What the landing needs of GIS; tests and the development mock pass their own. */
export interface GisPort {
  /** Loads the script and starts GIS with [onCredential]; false when GIS cannot run here. */
  start(onCredential: (credential: string) => void): Promise<boolean>;
  /**
   * Draws Google's button into [el]; resolves whether it really showed (a sized frame) in time — an origin Google refuses or a
   * blocked frame leaves it empty, and the landing then shows no button (its sign-in links stay).
   */
  renderButton(el: HTMLElement, options: GisButtonOptions): Promise<boolean>;
  /**
   * The credential carries this button's nonce, unused so far; the nonce is spent at once, whatever the answer. A refused one
   * gets the button a new nonce at once (redrawn); a taken one does not — the page is on its way to the app or the sign-up step,
   * and [renew] gives the button a new one should the sign-in end here instead.
   */
  takeNonce(credential: string): boolean;
  /** After a sign-in that did not leave the page: a new nonce for the button (redrawn) once the last one was taken. */
  renew(): void;
}

const SCRIPT = 'https://accounts.google.com/gsi/client';
/** How long Google's script may take to load before the landing gives up on it (a later call tries again). */
export const LOAD_TIMEOUT_MS = 8_000;
/** How long Google's button may take to size its frame before the landing gives up on it. */
const RENDER_TIMEOUT_MS = 5_000;

/** Google's names for the site's languages (GIS `locale`). */
const GIS_LOCALE: Partial<Record<Lang, string>> = { 'zh-Hans': 'zh_CN', 'zh-Hant': 'zh_TW' };

interface GoogleIdApi {
  initialize(config: Record<string, unknown>): void;
  renderButton(el: HTMLElement, options: Record<string, unknown>): void;
}
type WithGoogle = { google?: { accounts?: { id?: GoogleIdApi } } };

const hex = (bytes: Uint8Array) => Array.from(bytes, (b) => b.toString(16).padStart(2, '0')).join('');
/** A fresh nonce: 32 random bytes as hex (Google takes it as it is; nothing needs it hashed). */
export const newNonce = () => hex(crypto.getRandomValues(new Uint8Array(32)));

/** The `nonce` claim of a Google ID token (a JWT), or null; nothing else of it is trusted here (Firebase checks the token). */
export function nonceOf(credential: string): string | null {
  try {
    const part = credential.split('.')[1] ?? '';
    const json = atob(part.replace(/-/g, '+').replace(/_/g, '/').padEnd(Math.ceil(part.length / 4) * 4, '='));
    const nonce = (JSON.parse(json) as { nonce?: unknown }).nonce;
    return typeof nonce === 'string' ? nonce : null;
  } catch {
    return null;
  }
}

/** Google's script being loaded: one at a time, shared by the callers meanwhile; once settled, a later call starts afresh. */
let loading: Promise<GoogleIdApi | null> | null = null;
function loadScript(doc: Document = document): Promise<GoogleIdApi | null> {
  const ready = () => (window as unknown as WithGoogle).google?.accounts?.id ?? null;
  if (ready()) return Promise.resolve(ready());
  loading ??= new Promise<GoogleIdApi | null>((resolve) => {
    const script = doc.createElement('script');
    script.src = SCRIPT;
    script.async = true;
    // Blocked, offline or too slow: null, and the element goes (a later call adds its own).
    const failed = () => { clearTimeout(timer); script.remove(); resolve(null); };
    const timer = setTimeout(failed, LOAD_TIMEOUT_MS);
    // Loaded without the API (a page or proxy answered instead): the same as failed, so a later call tries afresh.
    script.onload = () => { const api = ready(); if (api) { clearTimeout(timer); resolve(api); } else failed(); };
    script.onerror = failed;
    doc.head.append(script);
  }).finally(() => { loading = null; });
  return loading;
}

/** Whether Google's button frame has a size (it sizes itself once Google accepted the page), polled until [timeoutMs]. */
function shows(el: HTMLElement, timeoutMs: number): Promise<boolean> {
  const sized = () => [...el.querySelectorAll('iframe')].some((f) => f.offsetHeight >= 20 && f.offsetWidth >= 20);
  return new Promise((resolve) => {
    const started = Date.now();
    const check = () => {
      if (!el.isConnected) { resolve(false); return; }
      if (sized()) { resolve(true); return; }
      if (Date.now() - started >= timeoutMs) { resolve(false); return; }
      setTimeout(check, 100);
    };
    check();
  });
}

/** The real GIS, or null without a client ID (the build's `VITE_GOOGLE_CLIENT_ID`). */
export function googleIdentityServices(clientId: string | undefined = import.meta.env.VITE_GOOGLE_CLIENT_ID,
  { renderTimeoutMs = RENDER_TIMEOUT_MS }: { renderTimeoutMs?: number } = {}): GisPort | null {
  if (!clientId) return null;
  let api: GoogleIdApi | null = null;
  let callback: ((credential: string) => void) | null = null;
  let nonce = '';
  let rendered: { el: HTMLElement; options: GisButtonOptions } | null = null;
  const configure = () => {
    nonce = newNonce();
    api!.initialize({
      client_id: clientId,
      callback: (response: { credential?: string }) => { if (response.credential) callback?.(response.credential); },
      nonce,
      context: 'signin',
      ux_mode: 'popup',
      auto_select: false,
      // The browser's own account chooser on the button where it has one (FedCM button flow); never signed in without a press.
      use_fedcm_for_button: true,
      button_auto_select: false,
    });
  };
  const draw = () => {
    // The page may have moved on while a nonce was renewed: nothing to draw into then.
    if (!api || !rendered || !rendered.el.isConnected) return;
    const { el, options } = rendered;
    el.replaceChildren();
    api.renderButton(el, {
      type: 'standard', size: 'large', text: 'continue_with', shape: 'pill', logo_alignment: 'left', theme: options.theme,
      locale: GIS_LOCALE[options.lang] ?? options.lang.split('-')[0], width: Math.round(Math.min(400, Math.max(200, options.width))),
    });
  };
  return {
    async start(onCredential) {
      callback = onCredential;
      try {
        api = await loadScript();
        if (!api) return false;
        configure();
        return true;
      } catch {
        api = null;
        return false;
      }
    },
    renderButton(el, options) {
      rendered = { el, options };
      draw();
      return api ? shows(el, renderTimeoutMs) : Promise.resolve(false);
    },
    takeNonce(credential) {
      const ok = nonce !== '' && nonceOf(credential) === nonce;
      nonce = ''; // spent before anything else can run: a second credential never matches
      if (!ok && api) { configure(); draw(); }
      return ok;
    },
    renew() {
      if (nonce === '' && api) { configure(); draw(); }
    },
  };
}
