import { saveScheme, shownScheme } from '../../theme/schemeCore';
import type { Lang } from '../../i18n/languages';
import { startSite } from '../common';

/*
 * The landing's script (design/web-v3/landing-motion/claude3, user decision 2026-12-02). Besides what every public page does
 * (site/common.ts): the bar, the moon button, the sky that changes with the sections, titles rising into place, smooth wheel
 * scrolling, and the 3D stage — three.js is its own chunk, loaded once the page is idle or on the first scroll, after the text
 * and the pre-rendered hero still have painted. Without WebGL or with reduced motion none of the motion starts: every section
 * keeps its own sky and shows its still beside the text (`.static`); a context lost later goes back to the stills the same way.
 */
const root = document.documentElement;
const reduce = matchMedia('(prefers-reduced-motion: reduce)');
const narrow = matchMedia('(max-aspect-ratio: 11/10)');
const systemDark = matchMedia('(prefers-color-scheme: dark)');

/** Whether WebGL works here; the probe's context is given back at once (browsers allow only a few at a time). */
function webgl(): boolean {
  try {
    const gl = document.createElement('canvas').getContext('webgl2') ?? document.createElement('canvas').getContext('webgl');
    gl?.getExtension('WEBGL_lose_context')?.loseContext();
    return !!gl;
  } catch {
    return false;
  }
}

const moving = !reduce.matches;
const threeD = moving && webgl();
root.classList.add(moving ? 'motion' : 'still', threeD ? 'has3d' : 'static');

/* The moon button: dark is the app's "always dark" (every section under the night sky), saved like the app's own choice;
   another tab's choice comes through the public pages' own listener (site/common.ts). */
const moon = document.querySelector<HTMLButtonElement>('.lp-moon');
const syncMoon = () => moon?.setAttribute('aria-pressed', String(shownScheme() === 'dark'));
// Before startSite: it may call googleButton at once (a browser it already knows is signed out), which reads this flag.
const LANDING_GIS = import.meta.env.VITE_LANDING_GIS === '1';
startSite({ onSchemeChange: () => { syncMoon(); bar(); }, onLandingStays: googleButton });

/*
 * Google's sign-in button under the hero's title (user decision 2026-12-09), once this browser is known not to be signed in (a
 * signed-in visitor goes to the app, as before). Only in a build with `VITE_LANDING_GIS=1` (the release build has it since the
 * privacy policy names what Google receives then, sections 2, 7 and 9: user decision 2026-12-09, deploy/README); without it
 * the landing asks Google for nothing (no script, frame or account lookup) and the build leaves the button's code out. Then
 * only with the build's client ID, in a secure context (Google refuses others) and outside an app's web view (Google refuses
 * its sign-in there; the sign-in page explains). Its code and Google's script load only then; the button shows only when Google
 * drew it. The dev server's mock (`?mock=`) stands in for Google and needs none of it.
 */
function googleButton(): void {
  const mock = import.meta.env.DEV ? new URLSearchParams(location.search).get('mock') : null;
  if (mock === null && !(LANDING_GIS && import.meta.env.VITE_GOOGLE_CLIENT_ID && window.isSecureContext)) return;
  const root = document.querySelector<HTMLElement>('.lp-gsi');
  if (!root) return;
  const lang = document.documentElement.lang as Lang;
  void (async () => {
    const [{ startGoogleButton }, { inAppBrowser }] = await Promise.all([import('./signIn'), import('../../platform/inAppBrowser')]);
    if (inAppBrowser()) return;
    if (import.meta.env.DEV && mock !== null) {
      await startGoogleButton(root, lang, (await import('../../dev/mockLanding')).mockLanding(mock));
      return;
    }
    const [{ googleIdentityServices }, { probeSession }] = await Promise.all([import('../../session/gis'), import('../signedIn')]);
    await startGoogleButton(root, lang, {
      gis: googleIdentityServices(),
      // Firebase (its own chunks) only once Google handed over a credential.
      fromGoogle: async (token) => (await import('../../session/googleSignIn')).firebaseIdTokenSource(undefined, null).fromGoogle!(token),
      probe: () => probeSession(fetch.bind(window)),
      go: (path) => location.replace(path),
    });
  })().catch(() => { root.hidden = true; });
}
if (moon) {
  moon.hidden = false;
  moon.addEventListener('click', () => { saveScheme(shownScheme() === 'dark' ? 'light' : 'dark'); syncMoon(); bar(); });
}
systemDark.addEventListener('change', () => { syncMoon(); bar(); });
syncMoon();

/* The bar: clear over the top of the page, the app's glass tab bar once the page moves, in the theme of the section under it. */
const barEl = document.querySelector<HTMLElement>('.lp-bar')!;
const sections = [...document.querySelectorAll<HTMLElement>('.lp-section[data-sky]')];
function bar(): void {
  barEl.toggleAttribute('data-scrolled', window.scrollY > 24);
  const under = sections.find((el) => { const r = el.getBoundingClientRect(); return r.top <= 40 && r.bottom > 40; });
  const theme = under?.dataset.theme ?? 'dark';
  if (barEl.dataset.theme !== theme) barEl.dataset.theme = theme;
}

/*
 * The sky: as a section comes up, the fixed sky cross-fades from the stage before it to its own (the upper layer's opacity
 * only; a layer's stage changes only when the pair does). The fade runs while the section's top crosses the middle band of the
 * screen, where the texts of both sections are mostly out of view. The upper layer is drawn only during a fade.
 */
const skyA = document.querySelector<HTMLElement>('.lp-sky-a');
const skyB = document.querySelector<HTMLElement>('.lp-sky-b');
let skyKey = '';
function sky(): void {
  if (!moving || !skyA || !skyB) return;
  const vh = window.innerHeight;
  const [from, to] = narrow.matches ? [0.85, 0.5] : [0.68, 0.34];
  let i = 0;
  for (let j = 1; j < sections.length; j++) if (sections[j].getBoundingClientRect().top <= from * vh) i = j;
  const cur = sections[i], prev = sections[Math.max(0, i - 1)];
  const k = i === 0 ? 1 : Math.min(1, Math.max(0, (from * vh - cur.getBoundingClientRect().top) / ((from - to) * vh)));
  const e = k * k * (3 - 2 * k);
  const b = cur.dataset.sky!, a = e >= 1 ? b : prev.dataset.sky!;
  const fading = a !== b && e > 0;
  const key = `${a}|${b}|${fading ? e.toFixed(3) : 0}`;
  if (key === skyKey) return;
  skyKey = key;
  if (skyA.dataset.sky !== a) skyA.dataset.sky = a;
  if (skyB.dataset.sky !== b) skyB.dataset.sky = b;
  skyB.style.opacity = fading ? e.toFixed(3) : '0';
  skyB.style.display = fading ? 'block' : 'none';
}

bar();
sky();
window.addEventListener('scroll', () => { bar(); sky(); }, { passive: true });
window.addEventListener('resize', () => { bar(); skyKey = ''; sky(); });

/* Titles rise into place the first time they are seen. */
const titles = document.querySelectorAll('.lp-rise');
if (!moving) titles.forEach((el) => el.classList.add('in'));
else {
  const io = new IntersectionObserver((entries) => {
    for (const e of entries) if (e.isIntersecting) { e.target.classList.add('in'); io.unobserve(e.target); }
  }, { rootMargin: '0px 0px -18% 0px' });
  titles.forEach((el) => io.observe(el));
}

/* A little inertia on wheels and trackpads (touch keeps the native scroll), so the scrubbed 3D follows the hand evenly. Its
   own chunk, fetched only with motion. */
if (moving) void import('lenis').then(({ default: Lenis }) => new Lenis({ lerp: 0.11, wheelMultiplier: 0.9, anchors: true, autoRaf: true }));

if (threeD) {
  let started = false;
  const start = () => {
    if (started) return;
    started = true;
    const canvas = document.querySelector<HTMLCanvasElement>('.lp-gl');
    const story = document.querySelector<HTMLElement>('.lp-story');
    if (!canvas || !story) return;
    // No 3D after all (a failed chunk or capture, a context lost now or later): the stills, as without WebGL.
    const stills = () => { root.classList.remove('gl-ready'); root.classList.replace('has3d', 'static'); };
    // The schedule screen is pictured in ko and en: every other language shows en's.
    void import('./stage')
      .then(({ startStage }) => startStage(canvas, story, root.lang === 'ko' ? 'ko' : 'en', { onLost: stills }))
      .then(() => root.classList.add('gl-ready'))
      .catch(stills);
  };
  const idle = () => (typeof window.requestIdleCallback === 'function' ? window.requestIdleCallback(start, { timeout: 2500 }) : setTimeout(start, 600));
  if (document.readyState === 'complete') idle();
  else window.addEventListener('load', idle, { once: true });
  window.addEventListener('scroll', start, { once: true, passive: true });
}
reduce.addEventListener('change', () => location.reload());
