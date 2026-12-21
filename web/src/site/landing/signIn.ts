import type { ApiClient, WebSession } from '../../api';
import type { Lang } from '../../i18n/languages';
import type { StringKey } from '../../i18n/strings';
import { suggestedDisplayName, validDisplayName } from '../../session/displayName';
import type { GisPort } from '../../session/gis';
import type { GoogleAccount, SignInFailure } from '../../session/googleSignIn';
import { PRIVACY_VERSION, TERMS_VERSION } from '../../session/policy';
import { setSessionHint } from '../../session/sessionHint';
import { shownScheme } from '../../theme/schemeCore';

/**
 * The Google button's place waiting (`data-wait`, from the page's markup) or shown: while waiting it is laid out but transparent
 * (landing.css), unannounced (`aria-hidden`) and out of reach of pointer and keyboard (`inert`) — not `visibility: hidden`, which
 * keeps Google from sizing its button's frame (release 0.2.4).
 */
export function setGsiWaiting(root: HTMLElement, waiting: boolean): void {
  root.toggleAttribute('data-wait', waiting);
  if (waiting) root.setAttribute('aria-hidden', 'true'); else root.removeAttribute('aria-hidden');
  root.toggleAttribute('inert', waiting);
}

/*
 * The landing's Google button (user decision 2026-12-09): Google draws it under the hero's title (GIS, session/gis.ts) — the
 * personalised “Continue as …” where Google knows the person — and hands over a Google ID token. Here it becomes a Firebase ID
 * token (in memory, signed out at once: googleSignIn.ts) and `POST /sessions/web`, as on the sign-in page; then the app opens.
 * A Google account without a Larmu account gets the sign-up step in a dialog on this page (the app's fields and words), and
 * the token waits in this page's memory for it only; the button rests until the dialog closes. Nothing is stored but what the
 * app is told (webSignIn.ts handOverSignIn: the browsers this sign-in signed out, whether it made the account) and the session
 * hint every sign-in writes. As the tab that made the sign-in, this page also drops what other accounts left in this browser
 * (welcomeAccount, W13) before the app opens — whether or not the app gets the hand-over. The API client and its schemas load
 * when Google hands over a credential, not with the button.
 */
export interface LandingSignInDeps {
  gis: GisPort | null;
  /** Google's ID token made a Firebase sign-in (googleSignIn.ts `fromGoogle`). */
  fromGoogle(googleIdToken: string): Promise<GoogleAccount>;
  /** Whether this browser has a session now (signedIn.ts `probeSession`): signed in meanwhile in another tab, nothing is made. */
  probe(): Promise<'in' | 'out' | 'unknown'>;
  /** Opens the app (location.replace). */
  go(path: string): void;
  fetch?: typeof fetch;
  /** The other tabs (W13): `larmu:session`; null in tests. */
  channel?: () => { postMessage(message: unknown): void; close(): void } | null;
}

/** The app's page once signed in here (the landing's own check sends a signed-in visitor there too). */
export const APP_HOME = '/schedules';

const FAILURE: Record<SignInFailure, StringKey | null> = {
  cancelled: null, popupBlocked: 'web.popupBlocked', network: 'offline.login', unavailable: 'web.signInUnavailable', failed: 'web.signInFailed',
  noChooser: null,
};
const PROBLEMS = new Set<StringKey>(['web.signInFailed', 'offline.login', 'web.deletionPending', 'web.signInUnavailable', 'web.popupBlocked', 'web.signup.expired']);
const online = () => typeof navigator === 'undefined' || navigator.onLine !== false;

const defaultChannel = () => (typeof BroadcastChannel === 'undefined' ? null : new BroadcastChannel('larmu:session'));

/** What making the session needs, loaded on the first credential. */
type Exchange = { api: ApiClient; web: typeof import('../../session/webSignIn'); deviceName: string | null;
  welcome: (userId: string) => Promise<void> };
const loadExchange = (fetcher: typeof fetch | undefined): Promise<Exchange> =>
  Promise.all([import('../../api'), import('../../app/config'), import('../../session/webSignIn'), import('../../platform/browserName'),
    import('../../session/welcomeAccount')])
    .then(([api, config, web, browser, welcome]) => ({ api: new api.ApiClient({ baseUrl: config.apiBaseUrl, fetch: fetcher }), web,
      deviceName: browser.browserDeviceName(), welcome: welcome.welcomeAccount }));
/** How long the app waits for other accounts' round ledgers to go (their settings go at once); the app repeats it if cut short. */
export const WELCOME_WAIT_MS = 1_500;

/**
 * Shows Google's button in [root] (the landing's `.lp-gsi`) once GIS starts and Google drew it; resolves whether it shows.
 * [root]'s place is laid out from the first paint, waiting (`data-wait`, [setGsiWaiting]): showing it moves nothing, and when
 * Google never draws the button it stays waiting, unseen in its place (release 0.2.4). The caller starts this only for a browser that is not
 * signed in (site/common.ts).
 */
export async function startGoogleButton(root: HTMLElement, lang: Lang, deps: LandingSignInDeps): Promise<boolean> {
  const gis = deps.gis;
  const slot = root.querySelector<HTMLElement>('.lp-gsi-slot');
  if (!gis || !slot) return false;
  const word = (key: StringKey) => root.querySelector<HTMLTemplateElement>('.lp-gsi-words')?.content.querySelector(`[data-key="${key}"]`)?.textContent ?? '';
  let loading: Promise<Exchange> | null = null;
  const exchange = () => {
    loading ??= loadExchange(deps.fetch);
    loading.catch(() => { loading = null; });
    return loading;
  };
  let busy = false;

  /** One line under the button: a problem (alert), a note (status), or none. */
  const say = (key: StringKey | null) => {
    const old = root.querySelector('.lp-gsi-note');
    const note = document.createElement('p');
    note.className = 'lp-gsi-note';
    if (key) {
      note.textContent = word(key);
      note.setAttribute('role', PROBLEMS.has(key) ? 'alert' : 'status');
    } else {
      note.setAttribute('aria-live', 'polite');
    }
    if (old) old.replaceWith(note); else root.append(note);
  };
  /** Busy while a sign-in runs here (one at a time); resting again, the button gets a new nonce if the last one was taken. */
  const rest = (on: boolean) => {
    busy = on;
    root.toggleAttribute('data-busy', on);
    slot.toggleAttribute('inert', on);
    if (!on) gis.renew();
  };

  /** Signed in: every tab told, other accounts' data here dropped, the app told what only this answer knows, then the app. */
  const signedIn = async ({ web, welcome }: Exchange, session: WebSession, signedUp: boolean) => {
    setSessionHint('in');
    try {
      const channel = (deps.channel ?? defaultChannel)();
      channel?.postMessage({ type: 'signedIn', userId: session.userId });
      channel?.close();
    } catch { /* the other tabs ask the cookie when they next need it */ }
    web.handOverSignIn({ userId: session.userId, replaced: web.replacedOf(session), signedUp });
    let timer: ReturnType<typeof setTimeout> | undefined;
    await Promise.race([welcome(session.userId).catch(() => {}), new Promise((r) => { timer = setTimeout(r, WELCOME_WAIT_MS); })]);
    clearTimeout(timer);
    deps.go(APP_HOME);
  };

  const onCredential = async (credential: string) => {
    if (busy) return; // one sign-in at a time (a second press while this one is answered)
    if (!gis.takeNonce(credential)) { say('web.signInFailed'); return; }
    if (!online()) { gis.renew(); say('offline.login'); return; }
    rest(true);
    say('web.signingIn');
    let account: GoogleAccount;
    let made: Exchange;
    try {
      [account, made] = await Promise.all([deps.fromGoogle(credential), exchange()]);
    } catch (error) {
      rest(false);
      const reason = (error as { reason?: SignInFailure } | null)?.reason;
      say(reason && reason in FAILURE ? FAILURE[reason] : 'web.signInFailed');
      return;
    }
    try {
      // Signed in meanwhile (another tab): that session — a new one would sign it out (free plan: one web sign-in).
      if ((await deps.probe()) === 'in') { deps.go(APP_HOME); return; }
      const session = await made.api.signIn(account.idToken, made.deviceName);
      if (session.ok) { await signedIn(made, session.value, false); return; }
      // No Larmu account yet: the sign-up dialog, the button resting until it closes.
      if (session.code === 'ENROLLMENT_REQUIRED') { say(null); signUp(made, account); return; }
      rest(false);
      say(made.web.signInNotice(session.code));
    } catch {
      rest(false);
      say('web.signInFailed');
    }
  };

  /** The sign-up step (PRD FR-026): the name, then the account and the session with the same token. Cancel forgets the token. */
  const signUp = (made: Exchange, account: GoogleAccount) => {
    const { api, web } = made;
    const dialog = root.querySelector<HTMLTemplateElement>('.lp-gsi-signup')?.content.firstElementChild?.cloneNode(true) as HTMLDialogElement | undefined;
    if (!dialog) { rest(false); say('web.signInFailed'); return; }
    let idToken: string | null = account.idToken;
    const form = dialog.querySelector('form')!;
    const field = dialog.querySelector<HTMLInputElement>('input')!;
    const error = dialog.querySelector<HTMLElement>('.lp-signup-error')!;
    const create = dialog.querySelector<HTMLButtonElement>('.lp-signup-create')!;
    const cancel = dialog.querySelector<HTMLButtonElement>('.lp-signup-cancel')!;
    field.value = suggestedDisplayName(account.displayName);
    /** ARIA's true or nothing (a bare attribute is not `true` for aria-invalid and aria-busy). */
    const flag = (el: HTMLElement, name: string, on: boolean) => { if (on) el.setAttribute(name, 'true'); else el.removeAttribute(name); };
    const shout = (key: StringKey | null) => {
      error.hidden = key === null;
      error.textContent = key ? word(key) : '';
      flag(field, 'aria-invalid', key !== null);
    };
    const working = (on: boolean) => {
      create.disabled = on;
      cancel.disabled = on;
      flag(create, 'aria-busy', on);
      create.textContent = word(on ? 'web.signup.creating' : 'web.signup.create');
    };
    /** The dialog goes with the token; the button is free again. */
    const close = (after: StringKey | null) => {
      idToken = null;
      if (dialog.open && typeof dialog.close === 'function') dialog.close();
      dialog.remove();
      rest(false);
      say(after);
    };
    field.addEventListener('input', () => shout(null));
    cancel.addEventListener('click', () => close(null));
    dialog.addEventListener('cancel', (e) => { e.preventDefault(); if (!create.disabled) close(null); }); // Escape, unless working
    form.addEventListener('submit', (e) => {
      e.preventDefault();
      void (async () => {
        if (!idToken || create.disabled) return;
        if (!field.value.trim()) { shout('inv.needName'); field.focus(); return; }
        const name = validDisplayName(field.value);
        if (!name) { shout('web.signup.nameRule'); field.focus(); return; }
        if (!online()) { shout('offline.login'); return; }
        shout(null);
        working(true);
        try {
          const enrolled = await api.enroll({ idToken, termsVersion: TERMS_VERSION, privacyVersion: PRIVACY_VERSION, displayName: name, ...web.browserPreferences(lang) });
          if (!enrolled.ok) {
            working(false);
            const why = web.enrollNotice(enrolled);
            if (why === 'web.signup.nameRule') { shout(why); field.focus(); } else close(why);
            return;
          }
          const session = await api.signIn(idToken, made.deviceName);
          if (!session.ok) { working(false); close(web.signInNotice(session.code)); return; }
          idToken = null;
          await signedIn(made, session.value, true);
        } catch {
          working(false);
          close('web.signInFailed');
        }
      })();
    });
    dialog.dataset.theme = shownScheme(); // the page's light or dark (the dialog sits outside the sections' themes)
    document.body.append(dialog);
    if (typeof dialog.showModal === 'function') dialog.showModal(); else dialog.setAttribute('open', '');
    dialog.querySelector<HTMLElement>('h2')?.focus();
  };

  if (!(await gis.start((credential) => { void onCredential(credential); }))) return false;
  // Google's white button on the hero's night sky, as wide as the column allows (Google's 200–400 px), drawn in its transparent
  // place — Google sizes its frame only where it can be seen — then shown, in reach and announced.
  const shown = await gis.renderButton(slot, { theme: 'outline', lang, width: Math.min(400, slot.clientWidth || 400) });
  if (shown) setGsiWaiting(root, false);
  return shown;
}
