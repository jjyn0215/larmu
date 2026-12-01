/**
 * Google Identity Services (user decision 2026-12-02): the “Sign in with Google” button drawn by Google in the page and One
 * Tap (through the browser's FedCM), instead of opening Firebase's popup window. GIS hands over a Google ID token; the session
 * turns it into a Firebase ID token (googleSignIn.ts `fromGoogle`) and goes on as before (`POST /sessions/web`). The script
 * can only come from Google (https://accounts.google.com/gsi/client; deploy/Caddyfile allows exactly that), loaded when a
 * sign-in page shows. Without a client ID or when the script cannot load, the caller falls back to the popup.
 *
 * Nonce: every page gets a random one; GIS puts its SHA-256 (hex) into the ID token, and a credential is taken only when that
 * claim is this page's — and only once (then a new one). Firebase's Google credential has no nonce parameter and does not
 * check it, so this check is the web's.
 */
import type { Lang } from '../i18n/strings';

export interface GisButtonOptions {
  theme: 'light' | 'dark';
  locale: Lang;
  /** CSS pixels, 200–400 (Google's range). */
  width: number;
}

/** What a sign-in page needs of GIS; tests and the development mock pass their own. */
export interface GisPort {
  /** Loads the script and starts GIS with [onCredential]; false when GIS cannot run here. */
  start(onCredential: (credential: string) => void): Promise<boolean>;
  /**
   * Draws Google's button into [el]; resolves whether it really showed (a sized frame) in time — an origin Google refuses or a
   * blocked frame leaves it empty, and the caller falls back to the popup.
   */
  renderButton(el: HTMLElement, options: GisButtonOptions): Promise<boolean>;
  /** One Tap (FedCM where the browser has it). Google keeps its own cool-down after a person closes it. */
  prompt(): void;
  cancel(): void;
  /** The credential carries this page's nonce, unused so far; the nonce is spent at once, whatever the answer. */
  takeNonce(credential: string): Promise<boolean>;
  /** Signed out: GIS must not sign this browser straight back in (google.accounts.id.disableAutoSelect). */
  disableAutoSelect(): void;
}

const SCRIPT = 'https://accounts.google.com/gsi/client';
const LOAD_TIMEOUT_MS = 8_000;
/** How long Google's button may take to size its frame before the popup takes over. */
const RENDER_TIMEOUT_MS = 5_000;

interface GoogleIdApi {
  initialize(config: Record<string, unknown>): void;
  renderButton(el: HTMLElement, options: Record<string, unknown>): void;
  prompt(): void;
  cancel(): void;
  disableAutoSelect?(): void;
}
type WithGoogle = { google?: { accounts?: { id?: GoogleIdApi } } };

const hex = (bytes: ArrayBuffer | Uint8Array) => Array.from(new Uint8Array(bytes), (b) => b.toString(16).padStart(2, '0')).join('');

export async function sha256Hex(text: string): Promise<string> {
  return hex(await crypto.subtle.digest('SHA-256', new TextEncoder().encode(text)));
}

/** The `nonce` claim of a Google ID token (a JWT), or null; nothing else of it is trusted here (the server checks the token). */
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

let loading: Promise<GoogleIdApi | null> | null = null;
function loadScript(doc: Document = document): Promise<GoogleIdApi | null> {
  const ready = () => (window as unknown as WithGoogle).google?.accounts?.id ?? null;
  if (ready()) return Promise.resolve(ready());
  loading ??= new Promise<GoogleIdApi | null>((resolve) => {
    const script = doc.createElement('script');
    script.src = SCRIPT;
    script.async = true;
    const timer = setTimeout(() => resolve(null), LOAD_TIMEOUT_MS);
    script.onload = () => { clearTimeout(timer); resolve(ready()); };
    script.onerror = () => { clearTimeout(timer); resolve(null); };
    doc.head.append(script);
  }).then((api) => {
    if (!api) loading = null; // blocked or offline: a later page may try again
    return api;
  });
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
  const configure = async () => {
    const raw = hex(crypto.getRandomValues(new Uint8Array(32)));
    nonce = await sha256Hex(raw);
    api!.initialize({
      client_id: clientId,
      callback: (response: { credential?: string }) => { if (response.credential) callback?.(response.credential); },
      nonce,
      auto_select: false,
      cancel_on_tap_outside: true,
      context: 'signin',
      ux_mode: 'popup',
      itp_support: true,
      use_fedcm_for_prompt: true,
    });
  };
  const draw = () => {
    // The page may have moved on (signed in, another route) while a nonce was renewed: nothing to draw into then.
    if (!api || !rendered || !rendered.el.isConnected) return;
    const { el, options } = rendered;
    el.replaceChildren();
    api.renderButton(el, {
      type: 'standard', size: 'large', text: 'signin_with', shape: 'rectangular', logo_alignment: 'left',
      theme: options.theme === 'dark' ? 'filled_black' : 'outline', locale: options.locale,
      width: Math.round(Math.min(400, Math.max(200, options.width))),
    });
  };
  return {
    async start(onCredential) {
      callback = onCredential;
      // No Web Crypto digest outside a secure context (the Tailscale HTTP address): no nonce, so no GIS — the popup instead.
      if (!globalThis.crypto?.subtle) return false;
      try {
        api = await loadScript();
        if (!api) return false;
        await configure();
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
    prompt() { api?.prompt(); },
    cancel() { api?.cancel(); },
    async takeNonce(credential) {
      const ok = nonce !== '' && nonceOf(credential) === nonce;
      nonce = ''; // spent before anything else can run: a second credential (One Tap and the button at once) never matches
      if (api) { await configure(); draw(); }
      return ok;
    },
    disableAutoSelect() {
      (api ?? (window as unknown as WithGoogle).google?.accounts?.id)?.disableAutoSelect?.();
    },
  };
}
